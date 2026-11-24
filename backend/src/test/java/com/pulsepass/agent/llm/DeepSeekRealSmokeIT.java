package com.pulsepass.agent.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;

/** Explicit, opt-in, paid network smoke test. Never selected by ordinary Maven test discovery. */
class DeepSeekRealSmokeIT {
    @Test void oneAuthorizedSyntheticRequest() {
        assumeTrue(Boolean.getBoolean("pulsepass.deepseek.smoke"), "Explicit smoke opt-in required");
        String key=System.getenv("PULSEPASS_LLM_API_KEY");
        assumeTrue(key!=null && !key.isBlank(), "Authorized API key missing");
        String configuredUrl=System.getenv("PULSEPASS_LLM_BASE_URL"), configuredModel=System.getenv("PULSEPASS_LLM_MODEL");
        assertTrue("true".equalsIgnoreCase(System.getenv("PULSEPASS_LLM_ENABLED")), "LLM must be enabled");
        assertTrue("https://api.deepseek.com".equals(configuredUrl) || "https://api.deepseek.com/".equals(configuredUrl), "Official endpoint required");
        assertEquals("deepseek-flash",configuredModel,"Expected model required");
        var p=new LlmClientProperties(true,configuredUrl,configuredModel,key,Duration.ofSeconds(3),Duration.ofSeconds(20),512,32768,65536,2,16,8192,"deepseek");
        try(var client=new OpenAiCompatibleLlmClient(p,new ObjectMapper(),null)) {
            var result=client.generate(new LlmRequest(List.of(new LlmMessage(LlmRole.USER,"In fewer than 60 words, explain what a database connection pool is.")),128));
            System.out.println("SMOKE provider=deepseek request_model=deepseek-flash requests=1 http_status="+result.httpStatus()+" status="+result.status()+" response_model="+result.model()+" finish_reason="+result.finishReason()+" elapsed_ms="+result.elapsedMillis()+" error_code="+result.errorCode()+" usage="+result.usage());
            if(result.content()!=null) System.out.println("SMOKE_RESPONSE "+result.content().replace(key,"[REDACTED]").replaceAll("[\\r\\n]+"," "));
            assertEquals(LlmStatus.OK,result.status(),"Model call did not produce complete valid text");
            assertEquals(200,result.httpStatus());assertEquals("stop",result.finishReason());assertNotNull(result.content());assertFalse(result.content().isBlank());
        }
    }
}
