package com.pulsepass.agent.llm;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulsepass.agent.ToolRegistry;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/** Fixed-shape, non-authoritative diagnostics. Never returns raw upstream data. */
final class ResponseDiagnostics {
    enum Reason { NONE, INVALID_JSON, DUPLICATE_JSON_FIELD, TRAILING_JSON_DATA, ROOT_INVALID, UPSTREAM_ERROR_OBJECT,
        CHOICES_COUNT_INVALID, MESSAGE_INVALID, UNSUPPORTED_SERVER_TOOL, UNSUPPORTED_CALL_MODE,
        FINISH_REASON_MISMATCH, TOOL_CALLS_TYPE_INVALID, TOOL_CALL_COUNT_INVALID, TOOL_CALL_INVALID,
        TOOL_CALL_TYPE_INVALID, FUNCTION_INVALID, UNEXPECTED_CALL_FIELDS, INDEX_INVALID, TOOL_CALL_ID_INVALID,
        FUNCTION_NAME_INVALID, ARGUMENTS_TYPE_INVALID, ARGUMENTS_SIZE_INVALID, CONTENT_TYPE_INVALID,
        CONTENT_EMPTY, MODEL_INVALID, FINISH_REASON_INVALID, UNSUPPORTED_FINISH, USAGE_INVALID, DIAGNOSTIC_FAILURE }
    enum NodeType { MISSING, NULL, OBJECT, ARRAY, STRING, NUMBER, BOOLEAN, OTHER }
    enum Count { NONE, ONE, MULTIPLE, NOT_ARRAY }
    enum Length { MISSING, EMPTY, WITHIN_LIMIT, OVER_LIMIT, NOT_STRING }
    enum Finish { MISSING, STOP, LENGTH, TOOL_CALLS, OTHER }
    enum Name { MISSING, KNOWN, UNKNOWN, NOT_STRING }
    enum Presence { MISSING, NULL, PRESENT }
    enum IndexCategory { MISSING, NULL, ZERO, NONZERO, INVALID_TYPE }
    enum ExtraLocation { NONE, CALL_OBJECT, FUNCTION_OBJECT, BOTH }
    enum Path { ROOT, CHOICES, MESSAGE, CONTENT, FINISH_REASON, TOOL_CALLS, TOOL_CALL, TOOL_CALL_ID, TOOL_CALL_TYPE, FUNCTION, FUNCTION_NAME, ARGUMENTS, MODEL, USAGE, SERVER_TOOL, NONE }
    record Shape(int httpStatus, String provider, int responseBytes, Count choices, boolean messageObject,
                 NodeType contentType, Length contentLength, Finish finish, NodeType toolCallsType,
                 Count toolCallsCount, Length callIdLength, Name functionName, NodeType argumentsType,
                 Length argumentsLength, NodeType usageType, NodeType promptTokensType, NodeType completionTokensType,
                 NodeType totalTokensType, Presence reasoningContent, boolean serverExecutionStructure,
                 boolean indexPresent, NodeType indexNodeType, IndexCategory indexCategory, ExtraLocation extraLocation,
                 Count unexpectedFieldCountBucket, Reason reason, Path path) { }
    private final ObjectMapper json;
    ResponseDiagnostics(ObjectMapper mapper) {
        json=mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).disable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }
    Shape inspect(byte[] bytes,int httpStatus,String configuredProvider,LlmRequest.Mode mode) {
        String provider="deepseek".equals(configuredProvider)?"deepseek":"openai_compatible";
        JsonNode root=null;Reason reason=null;
        try (JsonParser parser=json.getFactory().createParser(bytes)) {
            root=json.readTree(parser);
            if(parser.nextToken()!=null) reason=Reason.TRAILING_JSON_DATA;
        } catch(JsonProcessingException e) {
            String message=e.getOriginalMessage();
            reason=message!=null && message.startsWith("Duplicate field")?Reason.DUPLICATE_JSON_FIELD:Reason.INVALID_JSON;
        } catch(Exception e) { reason=Reason.INVALID_JSON; }
        if(reason!=null) return empty(httpStatus,provider,bytes.length,reason);
        try {
            if(root==null || !root.isObject()) return empty(httpStatus,provider,bytes.length,Reason.ROOT_INVALID);
            JsonNode choices=root.path("choices"), choice=choices.isArray() && !choices.isEmpty()?choices.get(0):json.missingNode();
            JsonNode message=choice.path("message"), content=message.path("content"), calls=message.path("tool_calls");
            JsonNode call=calls.isArray() && !calls.isEmpty()?calls.get(0):json.missingNode(), fn=call.path("function"), usage=root.path("usage");
            boolean server=message.has("tool_results") || message.has("server_tool_calls") || root.has("tool_results") || root.has("server_tool_calls");
            reason=classify(root,choices,choice,message,calls,call,fn,usage,server,mode,configuredProvider);
            int callExtra=extras(call,ToolCallFields.callFields(configuredProvider)), functionExtra=extras(fn,ToolCallFields.FUNCTION);
            return new Shape(httpStatus,provider,bytes.length,count(choices),message.isObject(),type(content),length(content,8192),finish(choice.path("finish_reason")),
                    type(calls),count(calls),length(call.path("id"),128),name(fn.path("name")),type(fn.path("arguments")),lengthBytes(fn.path("arguments"),8192),
                    type(usage),type(usage.path("prompt_tokens")),type(usage.path("completion_tokens")),type(usage.path("total_tokens")),presence(message.path("reasoning_content")),server,
                    call.has("index"),type(call.path("index")),index(call.path("index")),location(callExtra,functionExtra),bucket(callExtra+functionExtra),reason,path(reason));
        } catch(RuntimeException e) { return empty(httpStatus,provider,bytes.length,Reason.DIAGNOSTIC_FAILURE); }
    }
    private Reason classify(JsonNode root,JsonNode choices,JsonNode choice,JsonNode message,JsonNode calls,JsonNode call,JsonNode fn,JsonNode usage,boolean server,LlmRequest.Mode mode,String provider) {
        if(root.hasNonNull("error"))return Reason.UPSTREAM_ERROR_OBJECT;
        if(!choices.isArray() || choices.size()!=1)return Reason.CHOICES_COUNT_INVALID;
        if(!message.isObject() || !"assistant".equals(message.path("role").asText()) || message.hasNonNull("function_call"))return Reason.MESSAGE_INVALID;
        if(server)return Reason.UNSUPPORTED_SERVER_TOOL;
        if(message.hasNonNull("tool_calls")) {
            if(mode!=LlmRequest.Mode.TOOL_CALLING && mode!=LlmRequest.Mode.MULTI_ROUND && mode!=LlmRequest.Mode.AGENT_BATCH && mode!=LlmRequest.Mode.GROUNDED_SELECT)return Reason.UNSUPPORTED_CALL_MODE;
            if(!"tool_calls".equals(choice.path("finish_reason").asText()))return Reason.FINISH_REASON_MISMATCH;
            if(!calls.isArray())return Reason.TOOL_CALLS_TYPE_INVALID;
            if(calls.isEmpty() || calls.size()>((mode==LlmRequest.Mode.AGENT_BATCH || mode==LlmRequest.Mode.GROUNDED_SELECT)?2:1))return Reason.TOOL_CALL_COUNT_INVALID;
            var ids=new java.util.HashSet<String>();
            for(int i=0;i<calls.size();i++) {
            call=calls.get(i);fn=call.path("function");
            if(!call.isObject())return Reason.TOOL_CALL_INVALID;
            if(!"function".equals(call.path("type").asText()))return Reason.TOOL_CALL_TYPE_INVALID;
            if(!fn.isObject())return Reason.FUNCTION_INVALID;
            if(!ToolCallFields.only(call,ToolCallFields.callFields(provider)) || !ToolCallFields.only(fn,ToolCallFields.FUNCTION))return Reason.UNEXPECTED_CALL_FIELDS;
            if(!ToolCallFields.validIndex(call,provider,i))return Reason.INDEX_INVALID;
            if(!call.path("id").isTextual() || !call.path("id").asText().matches("[A-Za-z0-9_-]{1,128}"))return Reason.TOOL_CALL_ID_INVALID;
            if(!ids.add(call.path("id").asText()))return Reason.TOOL_CALL_ID_INVALID;
            if(!fn.path("name").isTextual() || !fn.path("name").asText().matches("[A-Za-z0-9_]{1,128}"))return Reason.FUNCTION_NAME_INVALID;
            if(!fn.path("arguments").isTextual())return Reason.ARGUMENTS_TYPE_INVALID;
            if(fn.path("arguments").asText().getBytes(StandardCharsets.UTF_8).length>8192)return Reason.ARGUMENTS_SIZE_INVALID;
            }
            if(!message.has("content") || (message.hasNonNull("content") && !message.path("content").isTextual()))return Reason.CONTENT_TYPE_INVALID;
        } else {
            if(!message.path("content").isTextual())return Reason.CONTENT_TYPE_INVALID;
            if(message.path("content").asText().isBlank())return Reason.CONTENT_EMPTY;
        }
        if(!root.path("model").isTextual() || root.path("model").asText().isBlank())return Reason.MODEL_INVALID;
        if(!message.hasNonNull("tool_calls")) {
            if(!choice.path("finish_reason").isTextual())return Reason.FINISH_REASON_INVALID;
            String finish=choice.path("finish_reason").asText();if(!finish.equals("stop") && !finish.equals("length"))return Reason.UNSUPPORTED_FINISH;
        }
        if(!validUsage(usage))return Reason.USAGE_INVALID;
        return Reason.NONE;
    }
    private static boolean validUsage(JsonNode n) {
        if(n.isMissingNode() || n.isNull())return true;if(!n.isObject())return false;
        for(String key:ListHolder.TOKENS){JsonNode v=n.path(key);if(!v.isMissingNode() && !v.isNull() && (!v.isIntegralNumber() || !v.canConvertToLong() || v.longValue()<0))return false;}
        return true;
    }
    private static final class ListHolder { static final java.util.List<String> TOKENS=java.util.List.of("prompt_tokens","completion_tokens","total_tokens"); }
    private static int extras(JsonNode node,Set<String> fields){int count=0;var i=node.fieldNames();while(i.hasNext())if(!fields.contains(i.next()))count++;return count;}
    private static Count bucket(int n){return n==0?Count.NONE:n==1?Count.ONE:Count.MULTIPLE;}
    private static ExtraLocation location(int call,int fn){return call>0?(fn>0?ExtraLocation.BOTH:ExtraLocation.CALL_OBJECT):(fn>0?ExtraLocation.FUNCTION_OBJECT:ExtraLocation.NONE);}
    private static IndexCategory index(JsonNode n){if(n.isMissingNode())return IndexCategory.MISSING;if(n.isNull())return IndexCategory.NULL;if(!n.isIntegralNumber())return IndexCategory.INVALID_TYPE;return n.canConvertToInt() && n.intValue()==0?IndexCategory.ZERO:IndexCategory.NONZERO;}
    private static NodeType type(JsonNode n){if(n.isMissingNode())return NodeType.MISSING;if(n.isNull())return NodeType.NULL;if(n.isObject())return NodeType.OBJECT;if(n.isArray())return NodeType.ARRAY;if(n.isTextual())return NodeType.STRING;if(n.isNumber())return NodeType.NUMBER;if(n.isBoolean())return NodeType.BOOLEAN;return NodeType.OTHER;}
    private static Count count(JsonNode n){return !n.isArray()?Count.NOT_ARRAY:n.isEmpty()?Count.NONE:n.size()==1?Count.ONE:Count.MULTIPLE;}
    private static Length length(JsonNode n,int max){if(n.isMissingNode()||n.isNull())return Length.MISSING;if(!n.isTextual())return Length.NOT_STRING;int len=n.textValue().length();return len==0?Length.EMPTY:len<=max?Length.WITHIN_LIMIT:Length.OVER_LIMIT;}
    private static Length lengthBytes(JsonNode n,int max){if(!n.isTextual())return length(n,max);int len=n.textValue().getBytes(StandardCharsets.UTF_8).length;return len==0?Length.EMPTY:len<=max?Length.WITHIN_LIMIT:Length.OVER_LIMIT;}
    private static Finish finish(JsonNode n){if(!n.isTextual())return n.isMissingNode()||n.isNull()?Finish.MISSING:Finish.OTHER;return switch(n.textValue()){case "stop"->Finish.STOP;case "length"->Finish.LENGTH;case "tool_calls"->Finish.TOOL_CALLS;default->Finish.OTHER;};}
    private static Name name(JsonNode n){if(n.isMissingNode()||n.isNull())return Name.MISSING;if(!n.isTextual())return Name.NOT_STRING;return ToolRegistry.ALLOWED.contains(n.textValue())?Name.KNOWN:Name.UNKNOWN;}
    private static Presence presence(JsonNode n){return n.isMissingNode()?Presence.MISSING:n.isNull()?Presence.NULL:Presence.PRESENT;}
    private static Path path(Reason r){return switch(r){
        case NONE -> Path.NONE;
        case CHOICES_COUNT_INVALID -> Path.CHOICES;
        case MESSAGE_INVALID -> Path.MESSAGE;
        case CONTENT_TYPE_INVALID, CONTENT_EMPTY -> Path.CONTENT;
        case FINISH_REASON_MISMATCH, FINISH_REASON_INVALID, UNSUPPORTED_FINISH -> Path.FINISH_REASON;
        case TOOL_CALLS_TYPE_INVALID, TOOL_CALL_COUNT_INVALID, UNSUPPORTED_CALL_MODE -> Path.TOOL_CALLS;
        case TOOL_CALL_INVALID, UNEXPECTED_CALL_FIELDS, INDEX_INVALID -> Path.TOOL_CALL;
        case TOOL_CALL_ID_INVALID -> Path.TOOL_CALL_ID;
        case TOOL_CALL_TYPE_INVALID -> Path.TOOL_CALL_TYPE;
        case FUNCTION_INVALID -> Path.FUNCTION;
        case FUNCTION_NAME_INVALID -> Path.FUNCTION_NAME;
        case ARGUMENTS_TYPE_INVALID, ARGUMENTS_SIZE_INVALID -> Path.ARGUMENTS;
        case MODEL_INVALID -> Path.MODEL;
        case USAGE_INVALID -> Path.USAGE;
        case UNSUPPORTED_SERVER_TOOL -> Path.SERVER_TOOL;
        default -> Path.ROOT;
    };}
    private static Shape empty(int status,String provider,int size,Reason reason){return new Shape(status,provider,size,Count.NOT_ARRAY,false,NodeType.MISSING,Length.MISSING,Finish.MISSING,NodeType.MISSING,Count.NOT_ARRAY,Length.MISSING,Name.MISSING,NodeType.MISSING,Length.MISSING,NodeType.MISSING,NodeType.MISSING,NodeType.MISSING,NodeType.MISSING,Presence.MISSING,false,false,NodeType.MISSING,IndexCategory.MISSING,ExtraLocation.NONE,Count.NONE,reason,path(reason));}
}
