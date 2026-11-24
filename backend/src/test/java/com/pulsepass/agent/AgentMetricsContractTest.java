package com.pulsepass.agent;

import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentMetricsContractTest {
    static Stream<Arguments> gaugeCases(){return Stream.of(
        Arguments.of("all_valid",1.0,true,ToolStatus.OK),Arguments.of("missing",null,true,ToolStatus.PARTIAL),
        Arguments.of("nan",Double.NaN,true,ToolStatus.PARTIAL),Arguments.of("positive_infinity",Double.POSITIVE_INFINITY,true,ToolStatus.PARTIAL),
        Arguments.of("negative_infinity",Double.NEGATIVE_INFINITY,true,ToolStatus.PARTIAL),Arguments.of("negative",-1.0,true,ToolStatus.PARTIAL),
        Arguments.of("wrong_pool",1.0,false,ToolStatus.PARTIAL));}
    @ParameterizedTest(name="{0}") @MethodSource("gaugeCases")
    void gaugeValuesAreNotInvented(String label,Double active,boolean rightPool,ToolStatus expected){
        var registry=new SimpleMeterRegistry();var business=mock(HikariDataSource.class);when(business.getPoolName()).thenReturn("business");
        for(String field:new String[]{"idle","pending","max","total"}){
            String name=field.equals("total")?"hikaricp.connections":"hikaricp.connections."+field;
            Gauge.builder(name,()->2.0).tag("pool","business").register(registry);
        }
        if(active!=null)Gauge.builder("hikaricp.connections.active",active,Double::doubleValue).tag("pool",rightPool?"business":"other").register(registry);
        var result=new OperationalDiagnosticService(business,null,registry).pool(new ToolContext(UUID.randomUUID(),null,System.nanoTime()+5_000_000_000L));
        assertEquals(expected,result.status());var values=(Map<?,?>)result.data();
        if(label.equals("all_valid"))assertEquals(1.0,values.get("active"));else assertNull(values.get("active"));
        assertEquals(2.0,values.get("max"));System.out.printf("PHASE50R1 GAUGE case=%s status=%s active=%s%n",label,result.status(),values.get("active"));
    }
    @org.junit.jupiter.api.Test void missingMultipleAndAllGaugesRemainNull(){
        var registry=new SimpleMeterRegistry();var business=mock(HikariDataSource.class);when(business.getPoolName()).thenReturn("business");
        var service=new OperationalDiagnosticService(business,null,registry);var context=new ToolContext(UUID.randomUUID(),null,System.nanoTime()+5_000_000_000L);
        var none=service.pool(context);assertEquals(ToolStatus.UNAVAILABLE,none.status());assertTrue(((Map<?,?>)none.data()).values().stream().allMatch(java.util.Objects::isNull));
        Gauge.builder("hikaricp.connections.max",()->5.0).tag("pool","business").register(registry);
        var partial=service.pool(context);assertEquals(ToolStatus.PARTIAL,partial.status());assertEquals(5.0,((Map<?,?>)partial.data()).get("max"));
        assertEquals(1,registry.getMeters().size());
    }
}
