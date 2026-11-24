package com.pulsepass.agent.llm;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("pulsepass.llm")
public record LlmClientProperties(@DefaultValue("false") boolean enabled,
        @DefaultValue("") String baseUrl, @DefaultValue("") String model, @DefaultValue("") String apiKey,
        @DefaultValue("3s") Duration connectTimeout, @DefaultValue("20s") Duration requestTimeout,
        @DefaultValue("512") int maxOutputTokens, @DefaultValue("32768") int maxRequestBytes,
        @DefaultValue("65536") int maxResponseBytes, @DefaultValue("2") int maxConcurrentRequests,
        @DefaultValue("16") int maxMessages, @DefaultValue("8192") int maxMessageChars,
        @DefaultValue("openai-compatible") String provider) {
    @org.springframework.boot.context.properties.bind.ConstructorBinding
    public LlmClientProperties {
        if (!"openai-compatible".equals(provider) && !"deepseek".equals(provider)) throw new IllegalArgumentException("Invalid LLM provider");
        if (!between(connectTimeout,Duration.ofMillis(100),Duration.ofSeconds(30)) || !between(requestTimeout,connectTimeout,Duration.ofSeconds(120))
                || maxOutputTokens<1 || maxOutputTokens>4096 || maxRequestBytes<1024 || maxRequestBytes>262144
                || maxResponseBytes<1024 || maxResponseBytes>1048576 || maxConcurrentRequests<1 || maxConcurrentRequests>8
                || maxMessages<1 || maxMessages>64 || maxMessageChars<1 || maxMessageChars>32768) throw new IllegalArgumentException("Invalid LLM limits");
        if (enabled) {
            if (model==null || model.isBlank() || model.length()>128 || model.chars().anyMatch(Character::isISOControl)
                    || apiKey==null || apiKey.isBlank() || apiKey.length()>4096 || apiKey.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("LLM credentials and model required");
            endpoint(baseUrl);
        }
    }
    public LlmClientProperties(boolean enabled, String baseUrl, String model, String apiKey, Duration connectTimeout,
            Duration requestTimeout, int maxOutputTokens, int maxRequestBytes, int maxResponseBytes,
            int maxConcurrentRequests, int maxMessages, int maxMessageChars) {
        this(enabled,baseUrl,model,apiKey,connectTimeout,requestTimeout,maxOutputTokens,maxRequestBytes,maxResponseBytes,maxConcurrentRequests,maxMessages,maxMessageChars,"openai-compatible");
    }
    private static boolean between(Duration v,Duration low,Duration high){return v!=null && low!=null && high!=null && v.compareTo(low)>=0 && v.compareTo(high)<=0;}
    static URI endpoint(String base) {
        try {
            URI uri=URI.create(base);String scheme=uri.getScheme(),host=uri.getHost(),path=uri.getPath();
            boolean local="http".equalsIgnoreCase(scheme) && ("127.0.0.1".equals(host) || "[::1]".equals(host) || "::1".equals(host));
            if (host==null || uri.getPort()==0 || uri.getPort()>65535 || uri.getUserInfo()!=null || uri.getRawQuery()!=null || uri.getRawFragment()!=null || !("https".equalsIgnoreCase(scheme)||local)
                    || !(path==null || path.isEmpty() || path.equals("/") || path.equals("/v1") || path.equals("/v1/"))) throw new IllegalArgumentException();
            String prefix=path!=null && path.startsWith("/v1")?"/v1/chat/completions":"/v1/chat/completions";
            return new URI(scheme,null,host,uri.getPort(),prefix,null,null);
        } catch (Exception e) { throw new IllegalArgumentException("Invalid LLM endpoint"); }
    }
    @Override public String toString(){return "LlmClientProperties[enabled="+enabled+", endpoint=REDACTED, model="+(enabled?"configured":"disabled")+", apiKey=REDACTED]";}
}
