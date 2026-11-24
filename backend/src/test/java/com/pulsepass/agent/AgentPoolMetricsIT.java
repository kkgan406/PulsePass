package com.pulsepass.agent;

import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class AgentPoolMetricsIT {
    @DynamicPropertySource static void database(DynamicPropertyRegistry r) {
        String url=System.getenv("TEST_DB_URL");
        if(url==null || !url.matches("jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/pulsepass_test(?:\\?.*)?")) throw new IllegalStateException("Isolated database required");
        r.add("spring.datasource.url",()->url);r.add("spring.datasource.username",()->System.getenv("TEST_DB_USERNAME"));r.add("spring.datasource.password",()->System.getenv("TEST_DB_PASSWORD"));
        r.add("pulsepass.agent.readonly.url",()->url);r.add("pulsepass.agent.readonly.username",()->System.getenv("PHASE5_RO_USER"));r.add("pulsepass.agent.readonly.password",()->System.getenv("PHASE5_RO_PASSWORD"));
        r.add("pulsepass.agent.order-max-window",()->"2h");
    }
    @Autowired DataSource business;
    @Autowired AgentToolConfiguration.ReadOnlyPool readonly;
    @Autowired MeterRegistry meters;
    @Autowired OperationalDiagnosticService service;
    @Autowired ToolRegistry registry;
    @Test void bothRealPoolsExposeDistinctTagsAndToolUsesBusiness() throws Exception {
        var primary=(HikariDataSource)business;String businessName=primary.getPoolName(), readonlyName=readonly.pool.getPoolName();assertNotEquals(businessName,readonlyName);
        try(var a=primary.getConnection();var b=readonly.pool.getConnection()) {
            for(String field:new String[]{"active","idle","pending","max","total"}) {
                String name=field.equals("total")?"hikaricp.connections":"hikaricp.connections."+field;
                var bg=meters.find(name).tag("pool",businessName).gauge();var rg=meters.find(name).tag("pool",readonlyName).gauge();
                assertNotNull(bg,"business "+name);assertNotNull(rg,"readonly "+name);
                var result=service.pool(new ToolContext(UUID.randomUUID(),null,System.nanoTime()+5_000_000_000L));
                assertEquals(bg.value(),((java.util.Map<?,?>)result.data()).get(field));
                System.out.printf("PHASE50R1 POOL field=%s business_pool=%s business=%.0f readonly_pool=%s readonly=%.0f%n",field,businessName,bg.value(),readonlyName,rg.value());
            }
        }
    }
    @Test void actualRegistryEnforcesNonDefaultWindow()throws Exception{
        var json=new com.fasterxml.jackson.databind.ObjectMapper();var tool=registry.find("get_order_statistics");
        assertNotNull(tool.parseArguments(json.readTree("{\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-01T02:00:00Z\"}")));
        assertThrows(IllegalArgumentException.class,()->tool.parseArguments(json.readTree("{\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-01T02:00:00.001Z\"}")));
        System.out.println("PHASE50R1 nondefault_window=2h exact=accepted over=denied");
    }
}
