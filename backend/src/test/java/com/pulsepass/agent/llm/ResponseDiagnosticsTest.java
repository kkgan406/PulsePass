package com.pulsepass.agent.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ResponseDiagnosticsTest {
    private final ObjectMapper json=new ObjectMapper();
    private final ResponseDiagnostics diagnostics=new ResponseDiagnostics(json);
    private static final String TEXT="{\"model\":\"stub\",\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\",\"content\":\"synthetic\"}}]}";
    private static final String TOOL="{\"model\":\"stub\",\"choices\":[{\"finish_reason\":\"tool_calls\",\"message\":{\"role\":\"assistant\",\"content\":null,\"tool_calls\":[{\"id\":\"call_1\",\"type\":\"function\",\"function\":{\"name\":\"get_system_health\",\"arguments\":\"{}\"}}]}}]}";
    private ResponseDiagnostics.Shape inspect(String body,LlmRequest.Mode mode){return diagnostics.inspect(body.getBytes(StandardCharsets.UTF_8),200,"deepseek",mode);}
    @Test void legalTextAndToolShapesContainOnlySafeCategories() {
        assertEquals(ResponseDiagnostics.Reason.NONE,inspect(TEXT,LlmRequest.Mode.TEXT_ONLY).reason());
        var tool=inspect(TOOL,LlmRequest.Mode.TOOL_CALLING);assertEquals(ResponseDiagnostics.Reason.NONE,tool.reason());
        assertEquals(ResponseDiagnostics.NodeType.NULL,tool.contentType());assertEquals(ResponseDiagnostics.Name.KNOWN,tool.functionName());
        assertEquals(ResponseDiagnostics.Reason.NONE,inspect(TOOL.replace("\"content\":null","\"content\":\"\""),LlmRequest.Mode.TOOL_CALLING).reason());
        assertEquals(ResponseDiagnostics.Reason.NONE,inspect(TOOL.replace("\"model\":\"stub\"","\"model\":\"stub\",\"system_fingerprint\":\"extension\""),LlmRequest.Mode.TOOL_CALLING).reason());
        assertEquals(ResponseDiagnostics.Reason.UNSUPPORTED_CALL_MODE,inspect(TOOL,LlmRequest.Mode.TEXT_ONLY).reason());
        assertEquals(ResponseDiagnostics.Reason.UNSUPPORTED_CALL_MODE,inspect(TOOL,LlmRequest.Mode.TOOL_RESULT).reason());
    }
    @Test void rejectsAreClassifiedWithoutChangingTheParser() {
        var samples=Map.ofEntries(
            Map.entry("not-json",ResponseDiagnostics.Reason.INVALID_JSON),
            Map.entry("{\"choices\":[],\"choices\":[]}",ResponseDiagnostics.Reason.DUPLICATE_JSON_FIELD),
            Map.entry(TEXT+" {}",ResponseDiagnostics.Reason.TRAILING_JSON_DATA),
            Map.entry(TEXT.replace("\"model\":\"stub\"","\"model\":\"stub\",\"error\":{}"),ResponseDiagnostics.Reason.UPSTREAM_ERROR_OBJECT),
            Map.entry(TEXT.replace("\"choices\":[{", "\"choices\":[{}, {"),ResponseDiagnostics.Reason.CHOICES_COUNT_INVALID),
            Map.entry(TOOL.replace("\"finish_reason\":\"tool_calls\"","\"finish_reason\":\"stop\""),ResponseDiagnostics.Reason.FINISH_REASON_MISMATCH),
            Map.entry(TOOL.replace("\"tool_calls\":[{", "\"tool_calls\":[{}, {"),ResponseDiagnostics.Reason.TOOL_CALL_COUNT_INVALID),
            Map.entry(TOOL.replace("\"arguments\":\"{}\"","\"arguments\":{}"),ResponseDiagnostics.Reason.ARGUMENTS_TYPE_INVALID),
            Map.entry(TOOL.replace("\"role\":\"assistant\"","\"role\":\"assistant\",\"server_tool_calls\":[]"),ResponseDiagnostics.Reason.UNSUPPORTED_SERVER_TOOL),
            Map.entry(TEXT.replace("\"model\":\"stub\"","\"model\":\"stub\",\"usage\":{\"prompt_tokens\":-1}"),ResponseDiagnostics.Reason.USAGE_INVALID),
            Map.entry(TEXT.replace("\"finish_reason\":\"stop\"","\"finish_reason\":\"secret-other\""),ResponseDiagnostics.Reason.UNSUPPORTED_FINISH));
        samples.forEach((body,reason)->assertEquals(reason,inspect(body,LlmRequest.Mode.TOOL_CALLING).reason()));
    }
    @Test void sentinelValuesNeverAppearInShape() {
        String secret="sentinel-"+java.util.UUID.randomUUID();
        String body=TOOL.replace("get_system_health",secret).replace("call_1",secret).replace("{}",secret).replace("\"content\":null","\"content\":\""+secret+"\",\"reasoning_content\":\""+secret+"\"");
        var shape=inspect(body,LlmRequest.Mode.TOOL_CALLING);assertEquals(ResponseDiagnostics.Name.UNKNOWN,shape.functionName());
        assertFalse(shape.toString().contains(secret));assertEquals(ResponseDiagnostics.Presence.PRESENT,shape.reasoningContent());
    }
    @Test void indexAndExtraFieldsAreClassifiedWithoutValues() throws Exception {
        var zero=inspect(TOOL.replace("\"id\":\"call_1\"","\"index\":0,\"id\":\"call_1\""),LlmRequest.Mode.TOOL_CALLING);
        assertEquals(ResponseDiagnostics.Reason.NONE,zero.reason());assertTrue(zero.indexPresent());assertEquals(ResponseDiagnostics.IndexCategory.ZERO,zero.indexCategory());
        assertEquals(ResponseDiagnostics.Reason.INDEX_INVALID,inspect(TOOL.replace("\"id\":\"call_1\"","\"index\":null,\"id\":\"call_1\""),LlmRequest.Mode.TOOL_CALLING).reason());
        var call=inspect(TOOL.replace("\"id\":\"call_1\"","\"vendor_field\":\"secret-sentinel\",\"id\":\"call_1\""),LlmRequest.Mode.TOOL_CALLING);
        assertEquals(ResponseDiagnostics.ExtraLocation.CALL_OBJECT,call.extraLocation());assertEquals(ResponseDiagnostics.Count.ONE,call.unexpectedFieldCountBucket());
        var fn=inspect(TOOL.replace("\"name\":\"get_system_health\"","\"index\":0,\"name\":\"get_system_health\""),LlmRequest.Mode.TOOL_CALLING);
        assertEquals(ResponseDiagnostics.ExtraLocation.FUNCTION_OBJECT,fn.extraLocation());assertEquals(ResponseDiagnostics.Reason.UNEXPECTED_CALL_FIELDS,fn.reason());
        String body=TOOL.replace("\"id\":\"call_1\"","\"vendor_field\":\"secret-sentinel\",\"sensitive_sentinel\":1,\"bad-name\":2,\"id\":\"call_1\"");
        var strict=json.copy().enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        String names=TestFieldNameProbe.extract(strict,body.getBytes(StandardCharsets.UTF_8),"deepseek");
        assertTrue(names.contains("vendor_field"));assertTrue(names.contains("REDACTED"));assertFalse(names.contains("secret-sentinel"));assertFalse(names.contains("sensitive_sentinel"));assertFalse(names.contains("bad-name"));
    }
}
