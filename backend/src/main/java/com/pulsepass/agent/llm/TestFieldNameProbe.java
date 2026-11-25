package com.pulsepass.agent.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Explicit test hook: bounded names only; no response values or arbitrary field paths. */
final class TestFieldNameProbe {
    private static final int LIMIT=8;
    static String extract(ObjectMapper strict,byte[] body,String provider) throws Exception {
        JsonNode root=strict.readTree(body), choices=root.path("choices");
        if(!choices.isArray() || choices.size()!=1) return "{\"status\":\"UNAVAILABLE\"}";
        JsonNode calls=choices.get(0).path("message").path("tool_calls");
        if(!calls.isArray() || calls.size()!=1) return "{\"status\":\"UNAVAILABLE\"}";
        JsonNode call=calls.get(0),fn=call.path("function");
        var names=new ArrayList<Map<String,String>>();boolean truncated=append(names,call,ToolCallFields.callFields(provider),"CALL_OBJECT");
        truncated|=append(names,fn,ToolCallFields.FUNCTION,"FUNCTION_OBJECT");
        return strict.writeValueAsString(Map.of("fields",names,"truncated",truncated));
    }
    private static boolean append(List<Map<String,String>> out,JsonNode node,Set<String> allowed,String location) {
        boolean truncated=false;var it=node.fieldNames();
        while(it.hasNext()) {
            String key=it.next();if(allowed.contains(key))continue;
            if(out.size()>=LIMIT){truncated=true;continue;}
            boolean safe=key.matches("[A-Za-z_][A-Za-z0-9_]{0,63}") && !key.matches("(?i).*(secret|password|token|credential|authorization|sentinel|sensitive|api_?key).*");
            out.add(Map.of("location",location,"name",safe?key:"REDACTED"));
        }
        return truncated;
    }
}
