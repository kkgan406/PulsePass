package com.pulsepass.agent.llm;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Set;

/** Only the DeepSeek single-call zero index is accepted as extra metadata. */
final class ToolCallFields {
    static final Set<String> CALL=Set.of("id","type","function");
    static final Set<String> DEEPSEEK_CALL=Set.of("id","type","function","index");
    static final Set<String> FUNCTION=Set.of("name","arguments");
    static boolean only(JsonNode node,Set<String> allowed) { var it=node.fieldNames();while(it.hasNext())if(!allowed.contains(it.next()))return false;return true; }
    static boolean validIndex(JsonNode call,String provider) { return validIndex(call,provider,0); }
    static boolean validIndex(JsonNode call,String provider,int position) {
        if(!call.has("index")) return true;
        JsonNode value=call.get("index");
        return "deepseek".equals(provider) && value.isIntegralNumber() && value.canConvertToInt() && value.intValue()==position;
    }
    static Set<String> callFields(String provider) { return "deepseek".equals(provider)?DEEPSEEK_CALL:CALL; }
}
