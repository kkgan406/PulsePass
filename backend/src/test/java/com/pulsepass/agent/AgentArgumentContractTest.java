package com.pulsepass.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentArgumentContractTest {
    static Stream<Arguments> invalid(){return Stream.of(
        Arguments.of("get_system_health","null"),Arguments.of("get_system_health","[]"),Arguments.of("get_system_health","{\"nested\":{\"sql\":\"select 1\"}}"),
        Arguments.of("get_system_health","{\"command\":\"whoami\"}"),Arguments.of("get_system_health","{\"url\":\"https://example.com\"}"),
        Arguments.of("get_system_health","{\"className\":\"java.lang.Runtime\"}"),Arguments.of("get_system_health","{\"methodName\":\"exec\"}"),
        Arguments.of("get_database_pool_metrics","{\"sql\":\"select 1\"}"),
        Arguments.of("get_purchase_metrics","{\"window\":\"30m\"}"),Arguments.of("get_purchase_metrics","{\"last30Minutes\":true}"),
        Arguments.of("get_purchase_metrics","{\"duration\":1800}"),Arguments.of("get_purchase_metrics","{\"from\":\"2026-01-01T00:00:00Z\"}"),
        Arguments.of("get_order_statistics","{}"),Arguments.of("get_order_statistics","{\"from\":1,\"to\":\"2026-01-01T01:00:00Z\"}"),
        Arguments.of("get_order_statistics","{\"from\":\"not-time\",\"to\":\"2026-01-01T01:00:00Z\"}"),
        Arguments.of("get_order_statistics","{\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-01T00:00:00Z\"}"),
        Arguments.of("get_order_statistics","{\"from\":\"2026-01-02T00:00:00Z\",\"to\":\"2026-01-01T00:00:00Z\"}"),
        Arguments.of("get_order_statistics","{\"from\":\"2026-01-01T00:00:00Z' OR 1=1 --\",\"to\":\"2026-01-01T01:00:00Z\"}"),
        Arguments.of("get_operational_diagnostics","{\"from\":{},\"to\":[]}"));}
    @ParameterizedTest @MethodSource("invalid") void rejectsBeforeAnyDataSourceAccess(String tool,String input)throws Exception{
        var business=mock(DataSource.class);var readonly=mock(DataSource.class);var meters=new SimpleMeterRegistry();
        var p=new AgentToolProperties(1,2,Duration.ofSeconds(2),Duration.ofSeconds(5),8192,16384,Duration.ofHours(24),Duration.ofSeconds(1),2);
        var registry=new AgentToolConfiguration().toolRegistry(new OperationalDiagnosticService(business,readonly,meters),p);
        try(var executor=new ToolExecutor(registry,()->true,1,2)){
            assertEquals(ToolStatus.INVALID_ARGUMENT,executor.execute(tool,new ObjectMapper().readTree(input),null).status());
            verifyNoInteractions(business,readonly);
        }
    }
    @org.junit.jupiter.api.Test void exactNonDefaultAndDefaultWindowLimits()throws Exception{
        var mapper=new ObjectMapper();var exact=mapper.readTree("{\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-01T02:00:00Z\"}");
        assertNotNull(ToolArgumentValidator.window(exact,Duration.ofHours(2)));
        assertThrows(IllegalArgumentException.class,()->ToolArgumentValidator.window(mapper.readTree("{\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-01T02:00:00.001Z\"}"),Duration.ofHours(2)));
        assertNotNull(ToolArgumentValidator.window(mapper.readTree("{\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-02T00:00:00Z\"}")));
    }
    @org.junit.jupiter.api.Test void allFiveRegisteredSchemasAcceptTheirAllowedArguments()throws Exception{
        var meters=new SimpleMeterRegistry();var props=new AgentToolProperties(1,2,Duration.ofSeconds(2),Duration.ofSeconds(5),8192,16384,Duration.ofHours(24),Duration.ofSeconds(1),2);
        var registry=new AgentToolConfiguration().toolRegistry(new OperationalDiagnosticService(null,null,meters),props);var mapper=new ObjectMapper();
        for(String name:java.util.List.of("get_system_health","get_purchase_metrics","get_database_pool_metrics"))assertNull(registry.find(name).parseArguments(mapper.readTree("{}")));
        for(String name:java.util.List.of("get_order_statistics","get_operational_diagnostics"))assertNotNull(registry.find(name).parseArguments(mapper.readTree("{\"from\":\"2026-01-01T00:00:00Z\",\"to\":\"2026-01-01T01:00:00Z\"}")));
    }
}
