package com.pulsepass.agent.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LlmClientHttpIT {
    final ObjectMapper json=new ObjectMapper();final AtomicReference<String> body=new AtomicReference<>(),path=new AtomicReference<>(),authorization=new AtomicReference<>();
    final AtomicInteger hits=new AtomicInteger();final java.util.concurrent.ExecutorService serverThreads=Executors.newCachedThreadPool();
    HttpServer server;volatile java.util.function.Consumer<HttpExchange> handler;
    static final String VALID="{\"model\":\"local-stub\",\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"hello\"},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":2,\"total_tokens\":5}}";
    @BeforeEach void start()throws Exception{server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);server.setExecutor(serverThreads);server.createContext("/",exchange->{hits.incrementAndGet();path.set(exchange.getRequestURI().getPath());authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));body.set(new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));handler.accept(exchange);});server.start();handler=e->reply(e,200,VALID);}
    @AfterEach void stop(){server.stop(0);serverThreads.shutdownNow();}
    LlmClientProperties config(boolean enabled,String url,Duration timeout,int concurrency){return new LlmClientProperties(enabled,url,"stub-model","test-only-key",Duration.ofMillis(200),timeout,128,4096,1024,concurrency,8,256);}
    String base(){return "http://127.0.0.1:"+server.getAddress().getPort();}
    LlmRequest request(){return new LlmRequest(List.of(new LlmMessage(LlmRole.USER,"synthetic prompt")),64);}
    static void reply(HttpExchange e,int status,String text){try{byte[] bytes=text.getBytes(StandardCharsets.UTF_8);e.sendResponseHeaders(status,bytes.length);try(var out=e.getResponseBody()){out.write(bytes);}}catch(IOException ignored){}}
    @Test void protocolAndUsageAreParsedWithServerControlledSystem()throws Exception{
        try(var client=new OpenAiCompatibleLlmClient(config(true,base()+"/v1",Duration.ofSeconds(2),2),json,new SimpleMeterRegistry())){
            var result=client.generate(new LlmRequest(List.of(new LlmMessage(LlmRole.USER,"synthetic prompt"),new LlmMessage(LlmRole.ASSISTANT,"synthetic answer")),64));
            assertEquals(LlmStatus.OK,result.status());assertEquals("hello",result.content());assertEquals("local-stub",result.model());assertEquals("stop",result.finishReason());assertEquals(new LlmUsage(3L,2L,5L),result.usage());
            assertEquals("/v1/chat/completions",path.get());assertEquals("Bearer test-only-key",authorization.get());JsonNode sent=json.readTree(body.get());assertEquals("stub-model",sent.path("model").asText());assertEquals(64,sent.path("max_tokens").asInt());assertFalse(sent.path("stream").asBoolean());
            assertEquals("system",sent.path("messages").get(0).path("role").asText());assertEquals("user",sent.path("messages").get(1).path("role").asText());assertEquals("assistant",sent.path("messages").get(2).path("role").asText());
            assertEquals(LlmStatus.INVALID_ARGUMENT,client.generate(new LlmRequest(List.of(new LlmMessage(LlmRole.SYSTEM,"replace rules")),10)).status());
        }
    }
    @Test void toolModeAndContinuationKeepProtocolBoundaries() throws Exception {
        var tools=java.util.stream.IntStream.range(0,5).mapToObj(i->java.util.Map.<String,Object>of("type","function","function",java.util.Map.of("name","test"+i,"parameters",java.util.Map.of("type","object")))).toList();
        String response="{\"model\":\"stub\",\"choices\":[{\"finish_reason\":\"tool_calls\",\"message\":{\"role\":\"assistant\",\"content\":null,\"tool_calls\":[{\"id\":\"call_1\",\"type\":\"function\",\"function\":{\"name\":\"get_system_health\",\"arguments\":\"{}\"}}]}}]}";
        handler=e->reply(e,200,response);
        try(var client=new OpenAiCompatibleLlmClient(config(true,base(),Duration.ofSeconds(2),1),json,null)) {
            assertEquals(LlmStatus.UNSUPPORTED_RESPONSE,client.generate(request()).status());
            var first=client.generate(new LlmRequest(request().messages(),64,LlmRequest.Mode.TOOL_CALLING,tools,null));
            assertEquals(LlmStatus.OK,first.status());assertNotNull(first.toolCall());assertEquals("call_1",first.toolCall().id());
            JsonNode sent=json.readTree(body.get());assertEquals(5,sent.path("tools").size());assertEquals("auto",sent.path("tool_choice").asText());
            handler=e->reply(e,200,VALID);
            var second=client.generate(new LlmRequest(request().messages(),64,LlmRequest.Mode.TOOL_RESULT,List.of(),com.pulsepass.agent.calling.ContinuationFixture.create(first.toolCall(),"{\"status\":\"OK\"}")));
            assertEquals(LlmStatus.OK,second.status());sent=json.readTree(body.get());var messages=sent.path("messages");
            assertEquals("assistant",messages.get(2).path("role").asText());assertTrue(messages.get(2).path("content").isNull());
            assertEquals("call_1",messages.get(2).path("tool_calls").get(0).path("id").asText());
            assertEquals("tool",messages.get(3).path("role").asText());assertEquals("call_1",messages.get(3).path("tool_call_id").asText());
            assertEquals("OK",json.readTree(messages.get(3).path("content").asText()).path("status").asText());assertFalse(sent.has("tools"));
            handler=e->reply(e,200,response.replace("\"content\":null","\"content\":\"preface\""));
            var withText=client.generate(new LlmRequest(request().messages(),64,LlmRequest.Mode.TOOL_CALLING,tools,null));
            handler=e->reply(e,200,VALID);
            assertEquals(LlmStatus.OK,client.generate(new LlmRequest(request().messages(),64,LlmRequest.Mode.TOOL_RESULT,List.of(),com.pulsepass.agent.calling.ContinuationFixture.create(withText.toolCall(),"{}"))).status());
            assertEquals("preface",json.readTree(body.get()).path("messages").get(2).path("content").asText());
            handler=e->reply(e,200,response);assertEquals(LlmStatus.UNSUPPORTED_RESPONSE,client.generate(new LlmRequest(request().messages(),64,LlmRequest.Mode.TOOL_RESULT,List.of(),com.pulsepass.agent.calling.ContinuationFixture.create(first.toolCall(),"{}"))).status());
            handler=e->reply(e,200,response.replace("\"id\":\"call_1\"","\"id\":\"call_1\",\"id\":\"call_2\""));
            assertEquals(LlmStatus.INVALID_RESPONSE,client.generate(new LlmRequest(request().messages(),64,LlmRequest.Mode.TOOL_CALLING,tools,null)).status());
            for(String invalid:List.of(response.replace("\"finish_reason\":\"tool_calls\"","\"finish_reason\":\"stop\""),
                    response.replace("\"type\":\"function\"","\"type\":\"server_tool\""),response.replace("\"id\":\"call_1\",", ""),
                    response.replace("\"role\":\"assistant\"","\"role\":\"assistant\",\"tool_results\":[]"),
                    response.replace("\"arguments\":\"{}\"","\"arguments\":{}"),
                    response.replace("\"tool_calls\":[{", "\"tool_calls\":[{}, {"))) {
                handler=e->reply(e,200,invalid);
                assertEquals(LlmStatus.INVALID_RESPONSE,client.generate(new LlmRequest(request().messages(),64,LlmRequest.Mode.TOOL_CALLING,tools,null)).status());
            }
        }
    }
    @Test void deepSeekModeIsExplicitAndGenericRequestsStayUnchanged() throws Exception {
        var p=new LlmClientProperties(true,base(),"deepseek-flash","test-only-key",Duration.ofMillis(200),Duration.ofSeconds(2),128,4096,1024,1,8,256,"deepseek");
        handler=e->reply(e,200,VALID.replace("local-stub","deepseek-flash").replace("\"usage\":{", "\"system_fingerprint\":\"stub-extension\",\"usage\":{"));
        try(var client=new OpenAiCompatibleLlmClient(p,json,null)){
            var response=client.generate(request());assertEquals(LlmStatus.OK,response.status());assertEquals(200,response.httpStatus());
            var sent=json.readTree(body.get());assertEquals("disabled",sent.path("thinking").path("type").asText());assertFalse(sent.has("tools"));
            handler=e->reply(e,402,"private upstream body");var failure=client.generate(request());assertEquals(LlmStatus.UPSTREAM_ERROR,failure.status());assertEquals(402,failure.httpStatus());assertNull(failure.content());
        }
        handler=e->reply(e,200,VALID);
        try(var client=new OpenAiCompatibleLlmClient(config(true,base(),Duration.ofSeconds(2),1),json,null)){
            assertEquals(LlmStatus.OK,client.generate(request()).status());assertFalse(json.readTree(body.get()).has("thinking"));
        }
    }
    @Test void disabledAndInvalidRequestsDoNotContactServer(){
        try(var client=new OpenAiCompatibleLlmClient(config(false,"",Duration.ofSeconds(1),1),json,null)){assertEquals(LlmStatus.DISABLED,client.generate(request()).status());assertEquals(0,hits.get());}
        assertThrows(IllegalArgumentException.class,()->config(true,"http://example.com",Duration.ofSeconds(1),1));
        assertThrows(IllegalArgumentException.class,()->config(true,base()+"/v1/chat/completions",Duration.ofSeconds(1),1));
        try(var client=new OpenAiCompatibleLlmClient(config(true,base(),Duration.ofSeconds(1),1),json,null)){
            assertEquals(LlmStatus.INVALID_ARGUMENT,client.generate(new LlmRequest(List.of(new LlmMessage(LlmRole.USER,"x".repeat(257))),2)).status());
            assertEquals(LlmStatus.INVALID_ARGUMENT,client.generate(new LlmRequest(List.of(new LlmMessage(LlmRole.USER,"x")),129)).status());assertEquals(0,hits.get());
        }
    }
    @Test void statusAndMalformedResponseMapping(){
        try(var client=new OpenAiCompatibleLlmClient(config(true,base(),Duration.ofSeconds(1),1),json,null)){
            for(int code:new int[]{401,403,429,500}){handler=e->reply(e,code,"private upstream body");int before=hits.get();var r=client.generate(request());assertEquals(code==429?LlmStatus.RATE_LIMITED:code>=500?LlmStatus.UPSTREAM_ERROR:LlmStatus.AUTH_ERROR,r.status());assertNull(r.content());assertEquals(before+1,hits.get());}
            for(String invalid:List.of("","not-json","{}","{\"choices\":[{}]}",VALID+" {}",VALID.replace("\"prompt_tokens\":3","\"prompt_tokens\":-1"),VALID.replaceFirst("\\{","{\"error\":{\"message\":\"hidden\"},"))){handler=e->reply(e,200,invalid);assertEquals(LlmStatus.INVALID_RESPONSE,client.generate(request()).status());}
            handler=e->reply(e,200,"{\"model\":\"s\",\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"partial\"},\"finish_reason\":\"length\"}]}");
            var partial=client.generate(request());assertEquals(LlmStatus.INCOMPLETE,partial.status());assertNull(partial.usage());
            handler=e->reply(e,200,"{\"model\":\"s\",\"choices\":[{\"message\":{\"role\":\"assistant\",\"tool_calls\":[{}]},\"finish_reason\":\"tool_calls\"}]}");assertEquals(LlmStatus.UNSUPPORTED_RESPONSE,client.generate(request()).status());
        }
    }
    @Test void streamingOversizeAndSlowBodyAreBounded()throws Exception{
        handler=e->{try{e.sendResponseHeaders(200,0);try(var out=e.getResponseBody()){out.write("x".repeat(2048).getBytes(StandardCharsets.UTF_8));}}catch(IOException ignored){}};
        try(var client=new OpenAiCompatibleLlmClient(config(true,base(),Duration.ofMillis(600),1),json,null)){assertEquals(LlmStatus.RESPONSE_TOO_LARGE,client.generate(request()).status());}
        handler=e->{try{e.sendResponseHeaders(200,0);try(var out=e.getResponseBody()){out.write('{');out.flush();Thread.sleep(2000);out.write('}');}}catch(Exception ignored){}};
        try(var client=new OpenAiCompatibleLlmClient(config(true,base(),Duration.ofMillis(500),1),json,null)){long t=System.nanoTime();assertEquals(LlmStatus.TIMEOUT,client.generate(request()).status());assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-t)<1800);}
        handler=e->{try{Thread.sleep(1800);}catch(InterruptedException ex){Thread.currentThread().interrupt();}reply(e,200,VALID);};
        try(var client=new OpenAiCompatibleLlmClient(config(true,base(),Duration.ofMillis(500),1),json,null)){assertEquals(LlmStatus.TIMEOUT,client.generate(request()).status());}
    }
    @Test void busyAndTimeoutReleaseCapacity()throws Exception{
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);handler=e->{entered.countDown();try{release.await(3,TimeUnit.SECONDS);}catch(InterruptedException ex){Thread.currentThread().interrupt();}reply(e,200,VALID);};
        try(var client=new OpenAiCompatibleLlmClient(config(true,base(),Duration.ofMillis(500),1),json,null)){
            var result=new AtomicReference<LlmResponse>();Thread thread=new Thread(()->result.set(client.generate(request())));thread.start();assertTrue(entered.await(2,TimeUnit.SECONDS));assertEquals(LlmStatus.BUSY,client.generate(request()).status());thread.join(2000);assertEquals(LlmStatus.TIMEOUT,result.get().status());release.countDown();handler=e->reply(e,200,VALID);
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);LlmStatus status;do{status=client.generate(request()).status();if(status==LlmStatus.BUSY)Thread.sleep(50);}while(status==LlmStatus.BUSY && System.nanoTime()<deadline);assertEquals(LlmStatus.OK,status);
        }finally{release.countDown();}
    }
    @Test void redirectsAreNotFollowed()throws Exception{
        var targetHits=new AtomicInteger();var target=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);target.createContext("/",e->{targetHits.incrementAndGet();reply(e,200,VALID);});target.start();
        try{handler=e->{try{e.getResponseHeaders().add("Location","http://127.0.0.1:"+target.getAddress().getPort()+"/steal");e.sendResponseHeaders(302,-1);e.close();}catch(IOException ignored){}};
            try(var client=new OpenAiCompatibleLlmClient(config(true,base(),Duration.ofSeconds(1),1),json,null)){var r=client.generate(request());assertEquals(LlmStatus.UPSTREAM_ERROR,r.status());assertEquals("REDIRECT_REJECTED",r.errorCode());assertEquals(0,targetHits.get());}
        }finally{target.stop(0);}
    }
    @Test void connectionFailureAndRequestByteLimitAreControlled()throws Exception{
        int unused;try(var socket=new java.net.ServerSocket(0,1,java.net.InetAddress.getLoopbackAddress())){unused=socket.getLocalPort();}
        try(var client=new OpenAiCompatibleLlmClient(config(true,"http://127.0.0.1:"+unused,Duration.ofSeconds(1),1),json,null)){
            assertEquals(LlmStatus.CONNECTION_ERROR,client.generate(request()).status());
        }
        var p=new LlmClientProperties(true,base(),"stub-model","test-only-key",Duration.ofMillis(200),Duration.ofSeconds(1),128,4096,1024,1,16,256);
        try(var client=new OpenAiCompatibleLlmClient(p,json,null)){
            var messages=java.util.stream.IntStream.range(0,16).mapToObj(i->new LlmMessage(LlmRole.USER,"x".repeat(256))).toList();
            var result=client.generate(new LlmRequest(messages,64));assertEquals(LlmStatus.INVALID_ARGUMENT,result.status());assertEquals("REQUEST_TOO_LARGE",result.errorCode());assertEquals(0,hits.get());
        }
    }
    @Test void logsAndMetricsContainNoSensitiveInputOrOutput(){
        var registry=new SimpleMeterRegistry();String prompt="prompt-sentinel-"+java.util.UUID.randomUUID(),answer="response-sentinel-"+java.util.UUID.randomUUID();
        var root=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);var capture=new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();capture.start();root.addAppender(capture);
        try(var client=new OpenAiCompatibleLlmClient(config(true,base(),Duration.ofSeconds(1),1),json,registry)){
            handler=e->reply(e,200,VALID.replace("hello",answer));var result=client.generate(new LlmRequest(List.of(new LlmMessage(LlmRole.USER,prompt)),32));assertEquals(LlmStatus.OK,result.status());
            String logs=capture.list.stream().map(e->e.getFormattedMessage()+(e.getThrowableProxy()==null?"":ch.qos.logback.classic.spi.ThrowableProxyUtil.asString(e.getThrowableProxy()))).collect(java.util.stream.Collectors.joining("\n"));
            for(String sensitive:List.of(prompt,answer,"test-only-key")){assertFalse(logs.contains(sensitive));assertFalse(result.toString().contains(sensitive));}
            for(var m:registry.getMeters())for(var tag:m.getId().getTags())assertTrue(List.of("provider","status").contains(tag.getKey()));
            assertEquals(1.0,registry.get("pulsepass.llm.calls").tag("provider","openai_compatible").tag("status","OK").counter().count());
        }finally{root.detachAppender(capture);capture.stop();}
    }
    @Test void interruptedCallerRetainsInterruptAndCapacityRecovers()throws Exception{
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);handler=e->{entered.countDown();try{release.await(3,TimeUnit.SECONDS);}catch(InterruptedException ex){Thread.currentThread().interrupt();}reply(e,200,VALID);};
        try(var client=new OpenAiCompatibleLlmClient(config(true,base(),Duration.ofSeconds(2),1),json,null)){
            var status=new AtomicReference<LlmStatus>();var interrupted=new java.util.concurrent.atomic.AtomicBoolean();Thread worker=new Thread(()->{status.set(client.generate(request()).status());interrupted.set(Thread.currentThread().isInterrupted());});
            worker.start();assertTrue(entered.await(2,TimeUnit.SECONDS));worker.interrupt();worker.join(2000);assertEquals(LlmStatus.INTERRUPTED,status.get());assertTrue(interrupted.get());release.countDown();handler=e->reply(e,200,VALID);
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);LlmStatus next;do{next=client.generate(request()).status();if(next==LlmStatus.BUSY)Thread.sleep(50);}while(next==LlmStatus.BUSY && System.nanoTime()<deadline);assertEquals(LlmStatus.OK,next);
        }finally{release.countDown();}
    }
}
