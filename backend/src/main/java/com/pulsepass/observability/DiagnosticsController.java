package com.pulsepass.observability;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Admin-only snapshot. No query input, SQL execution, or mutation endpoints. */
@RestController
public class DiagnosticsController {
    private final MeterRegistry registry;
    private final HealthEndpoint health;
    public DiagnosticsController(MeterRegistry registry,HealthEndpoint health){this.registry=registry;this.health=health;}
    record Value(boolean available,Double value,String unit,String source) {}
    @GetMapping("/api/v1/admin/diagnostics/summary")
    public Map<String,Object> summary(){
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("observedAt",Instant.now());out.put("health",Map.of("status",health.health().getStatus().getCode(),"source","actuator_snapshot"));
        Map<String,Double> purchase=new LinkedHashMap<>();
        for(var result:OperationalMetrics.Purchase.values()){
            String tag=result.name().toLowerCase(java.util.Locale.ROOT);var c=registry.find("pulsepass.purchase.results").tag("result",tag).counter();
            if(c!=null)purchase.put(tag,c.count());
        }
        out.put("purchase",Map.of("values",purchase,"source","process_micrometer","window","since_process_start","authoritative",false));
        var timers=registry.find("http.server.requests").timers();
        if(timers.isEmpty()) out.put("http",Map.of("available",false,"reason","no_http_timer_observed","window","since_process_start"));
        else {
            long count=0;double seconds=0;for(Timer t:timers){count+=t.count();seconds+=t.totalTime(java.util.concurrent.TimeUnit.SECONDS);}
            out.put("http",Map.of("available",true,"requests",count,"durationSecondsTotal",seconds,"source","http.server.requests","window","since_process_start"));
        }
        Map<String,Value> pool=new LinkedHashMap<>();
        for(String name:new String[]{"active","idle","pending","max"})pool.put(name,gauge("hikaricp.connections."+name));
        out.put("hikari",pool);
        out.put("historicalWindow",Map.of("available",false,"reason","no_historical_store"));
        out.put("databaseOrderTotals",Map.of("available",false,"reason","not_queried_by_snapshot"));
        return out;
    }
    private Value gauge(String name){
        var all=registry.find(name).gauges();if(all.size()!=1)return new Value(false,null,"connections",name);
        double value=all.iterator().next().value();return Double.isFinite(value)?new Value(true,value,"connections",name):new Value(false,null,"connections",name);
    }
}
