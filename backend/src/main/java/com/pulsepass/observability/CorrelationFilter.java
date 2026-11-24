package com.pulsepass.observability;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component @Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationFilter extends OncePerRequestFilter {
    private static final Logger log=LoggerFactory.getLogger(CorrelationFilter.class);
    private static final Set<String> METHODS=Set.of("GET","POST","PUT","PATCH","DELETE","HEAD","OPTIONS");
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws ServletException,IOException {
        String supplied=request.getHeader("X-Correlation-ID");
        String id=supplied!=null && supplied.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[1-8][0-9a-fA-F]{3}-[89aAbB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}")?supplied:UUID.randomUUID().toString();
        String method=METHODS.contains(request.getMethod())?request.getMethod():"OTHER";
        long start=System.nanoTime();MDC.put("correlation_id",id);response.setHeader("X-Correlation-ID",id);
        boolean failed=false;
        try {chain.doFilter(request,response);}
        catch(IOException | ServletException | RuntimeException | Error e){failed=true;throw e;}
        finally {
            String result=failed?"exception":response.getStatus()>=500?"server_error":response.getStatus()>=400?"client_error":"success";
            try {log.info("event=http_complete correlation_id={} method={} status={} result={} elapsed_ms={}",id,method,response.getStatus(),result,(System.nanoTime()-start)/1_000_000);}
            catch(RuntimeException ignored){/* Logging must not alter the HTTP result. */}
            finally {MDC.remove("correlation_id");}
        }
    }
}
