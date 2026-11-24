package com.pulsepass.agent;

import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OperationalDiagnosticServiceTest {
    private ToolContext context() { return new ToolContext(UUID.randomUUID(), null, System.nanoTime() + 5_000_000_000L); }
    @Test void missingAndInvalidMetersRemainUnknown() {
        var registry = new SimpleMeterRegistry();
        HikariDataSource dataSource = mock(HikariDataSource.class);
        when(dataSource.getPoolName()).thenReturn("business");
        Gauge.builder("hikaricp.connections.active", () -> Double.NaN).tag("pool", "business").register(registry);
        Gauge.builder("hikaricp.connections.max", () -> 10).tag("pool", "other").register(registry);
        var service = new OperationalDiagnosticService(dataSource, null, registry);
        var pool = service.pool(context());
        assertEquals(ToolStatus.UNAVAILABLE, pool.status());
        assertNull(((Map<?, ?>) pool.data()).get("active"));
        assertNull(((Map<?, ?>) pool.data()).get("max"));
        assertEquals(ToolStatus.UNAVAILABLE, service.purchases(context()).status());
        assertEquals(ToolStatus.UNAVAILABLE, service.orders(new ToolArgumentValidator.Window(Instant.EPOCH, Instant.EPOCH.plusSeconds(1)), context()).status());
    }
    @Test void registeredCountersHaveProcessScopeAndPartialState() {
        var registry = new SimpleMeterRegistry();
        registry.counter("pulsepass.purchase.results", "result", "sold_out").increment();
        var service = new OperationalDiagnosticService(mock(DataSource.class), null, registry);
        ToolResult result = service.purchases(context());
        assertEquals(ToolStatus.PARTIAL, result.status());
        assertEquals("current_process_since_start", result.scope());
        assertEquals(1.0, ((Map<?, ?>) result.data()).get("sold_out"));
        assertNull(((Map<?, ?>) result.data()).get("replay"));
    }
    @Test void diagnosticsReferenceActualEvidenceAndDoNotAssertRootCause() throws Exception {
        var registry = new SimpleMeterRegistry();
        registry.counter("pulsepass.purchase.results", "result", "sold_out").increment();
        registry.counter("pulsepass.purchase.results", "result", "replay").increment();
        HikariDataSource business = mock(HikariDataSource.class);
        when(business.getPoolName()).thenReturn("business");
        when(business.getConnection()).thenThrow(new java.sql.SQLException("injected failure"));
        Gauge.builder("hikaricp.connections.active", () -> 2).tag("pool", "business").register(registry);
        Gauge.builder("hikaricp.connections.max", () -> 2).tag("pool", "business").register(registry);
        Gauge.builder("hikaricp.connections.pending", () -> 1).tag("pool", "business").register(registry);
        var result = new OperationalDiagnosticService(business, business, registry).diagnostics(
                new ToolArgumentValidator.Window(Instant.EPOCH, Instant.EPOCH.plusSeconds(1)), context());
        assertEquals(ToolStatus.PARTIAL, result.status());
        var data = (Map<?, ?>) result.data();
        var findings = (List<?>) data.get("findings");
        var rules = findings.stream().map(x -> ((Map<?, ?>) x).get("rule")).toList();
        assertTrue(rules.containsAll(List.of("SOLD_OUT_SINCE_START", "REPLAY_SINCE_START", "POOL_SATURATED_WITH_WAITERS", "EVIDENCE_INCOMPLETE")));
        for (Object f : findings) {
            var finding = (Map<?, ?>) f;
            assertNotNull(finding.get("executionId")); assertNotNull(finding.get("source")); assertNotNull(finding.get("observedAt")); assertNotNull(finding.get("value"));
        }
        assertTrue(((List<?>) data.get("hypotheses")).isEmpty());
    }
    @Test void noSourcesProduceUnavailableRatherThanInventedFacts(){
        var registry=new SimpleMeterRegistry();
        var result=new OperationalDiagnosticService(null,null,registry).diagnostics(new ToolArgumentValidator.Window(Instant.EPOCH,Instant.EPOCH.plusSeconds(1)),context());
        assertEquals(ToolStatus.UNAVAILABLE,result.status());var data=(Map<?,?>)result.data();
        for(Object fact:(List<?>)data.get("facts"))assertEquals(ToolStatus.UNAVAILABLE,((ToolResult)fact).status());
    }
    @Test void normalAndDownRulesUseObservedEvidence()throws Exception{
        var meters=new SimpleMeterRegistry();for(String n:List.of("created","replay","sold_out","active_order","key_conflict","unknown","recovered"))meters.counter("pulsepass.purchase.results","result",n);
        var business=mock(HikariDataSource.class);when(business.getPoolName()).thenReturn("business");
        for(String field:List.of("active","idle","pending","max","total"))Gauge.builder(field.equals("total")?"hikaricp.connections":"hikaricp.connections."+field,()->field.equals("max")?5.0:0.0).tag("pool","business").register(meters);
        var db=mock(DataSource.class);var connection=mock(java.sql.Connection.class);var statement=mock(java.sql.PreparedStatement.class);var rows=mock(java.sql.ResultSet.class);
        when(db.getConnection()).thenReturn(connection);when(connection.isValid(1)).thenReturn(true,false);when(connection.prepareStatement(anyString())).thenReturn(statement);when(statement.executeQuery()).thenReturn(rows);
        var service=new OperationalDiagnosticService(business,db,meters);var window=new ToolArgumentValidator.Window(Instant.EPOCH,Instant.EPOCH.plusSeconds(1));
        var ok=service.diagnostics(window,context());assertEquals(ToolStatus.OK,ok.status());assertTrue(((List<?>)((Map<?,?>)ok.data()).get("findings")).isEmpty());
        var down=service.diagnostics(window,context());assertEquals(ToolStatus.OK,down.status());
        var findings=(List<?>)((Map<?,?>)down.data()).get("findings");var finding=(Map<?,?>)findings.getFirst();
        assertEquals("MYSQL_DOWN",finding.get("rule"));assertEquals("DOWN",finding.get("value"));assertNotNull(finding.get("executionId"));assertNotNull(finding.get("observedAt"));assertNotNull(finding.get("source"));
    }
}
