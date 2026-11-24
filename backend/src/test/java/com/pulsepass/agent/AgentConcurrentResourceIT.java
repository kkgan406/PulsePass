package com.pulsepass.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AgentConcurrentResourceIT {
    @Test void threeRoundsOfConcurrentJdbcTimeoutsReleaseWorkersAndServerQueries()throws Exception{
        String url=System.getenv("TEST_DB_URL"),user=System.getenv("PHASE5_RO_USER"),password=System.getenv("PHASE5_RO_PASSWORD");
        if(!"jdbc:mysql://127.0.0.1:3308/pulsepass_test".equals(url))throw new IllegalStateException("isolated test database required");
        var config=new HikariConfig();config.setJdbcUrl(url);config.setUsername(user);config.setPassword(password);config.setMaximumPoolSize(2);config.setMinimumIdle(0);config.setConnectionTimeout(1000);config.setValidationTimeout(1000);config.setReadOnly(true);config.addDataSourceProperty("socketTimeout","1500");
        try(var pool=new HikariDataSource(config)){
            for(int round=1;round<=3;round++){
                var started=new CountDownLatch(2);var calls=new AtomicInteger();var jdbcTimes=new java.util.concurrent.CopyOnWriteArrayList<Long>();
                AgentTool<Void> slow=new AgentTool<>(){
                    public ToolDefinition definition(){return new ToolDefinition("get_order_statistics","isolated slow JDBC test",Map.of(),Duration.ofMillis(1800),true);}
                    public Void parseArguments(JsonNode node){return null;}
                    public ToolResult execute(Void unused,ToolContext context){
                        calls.incrementAndGet();long begin=System.nanoTime();try(var c=pool.getConnection();var s=c.prepareStatement("SELECT SLEEP(5) /* phase50r2_concurrent_probe */")){
                            context.requireTimeRemaining();s.setQueryTimeout(1);started.countDown();s.executeQuery();return ToolResult.error(context.executionId(),definition().name(),ToolStatus.ERROR,"UNEXPECTED");
                        }catch(SQLException e){return ToolResult.error(context.executionId(),definition().name(),ToolStatus.UNAVAILABLE,"QUERY_TIMEOUT");}
                        finally{jdbcTimes.add(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-begin));}
                    }
                };
                try(var executor=new ToolExecutor(new ToolRegistry(List.of(slow)),()->true,2,2)){
                    var callers=Executors.newFixedThreadPool(3);try{
                        var begin=System.nanoTime();var futures=new ArrayList<java.util.concurrent.Future<ToolResult>>();
                        for(int i=0;i<2;i++)futures.add(callers.submit(()->executor.execute("get_order_statistics",new ObjectMapper().createObjectNode(),null)));
                        assertTrue(started.await(5,TimeUnit.SECONDS));futures.add(callers.submit(()->executor.execute("get_order_statistics",new ObjectMapper().createObjectNode(),null)));
                        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);while(executor.queuedTasks()<1 && System.nanoTime()<end)Thread.onSpinWait();assertEquals(1,executor.queuedTasks());
                        int active=executor.activeWorkers(),queued=executor.queuedTasks(),hikariActive=pool.getHikariPoolMXBean().getActiveConnections(),hikariPending=pool.getHikariPoolMXBean().getThreadsAwaitingConnection();assertEquals(2,active);assertEquals(2,hikariActive);
                        int observedServerQueries=serverQueries(url,user,password);assertTrue(observedServerQueries>=2,"two server-side test queries should be visible");
                        var responses=new ArrayList<ToolStatus>();for(var f:futures){var response=f.get(5,TimeUnit.SECONDS);responses.add(response.status());assertTrue(List.of(ToolStatus.UNAVAILABLE,ToolStatus.TIMEOUT).contains(response.status()));}
                        long recoveryStart=System.nanoTime(),deadline=recoveryStart+TimeUnit.SECONDS.toNanos(10);int serverQueries;
                        do{serverQueries=serverQueries(url,user,password);if(executor.activeWorkers()==0 && executor.queuedTasks()==0 && pool.getHikariPoolMXBean().getActiveConnections()==0 && pool.getHikariPoolMXBean().getThreadsAwaitingConnection()==0 && serverQueries==0)break;Thread.sleep(100);}while(System.nanoTime()<deadline);
                        assertEquals(0,serverQueries);assertEquals(0,executor.activeWorkers());assertEquals(0,executor.queuedTasks());assertEquals(0,pool.getHikariPoolMXBean().getActiveConnections());assertEquals(0,pool.getHikariPoolMXBean().getThreadsAwaitingConnection());
                        try(var c=pool.getConnection()){assertTrue(c.isValid(1));}
                        System.out.printf("PHASE50R2 CONCURRENT round=%d initial_workers=%d initial_queue=%d initial_pool_active=%d initial_pool_pending=%d server_queries_initial=%d calls=%d tool_statuses=%s jdbc_elapsed_ms=%s elapsed_ms=%d recovery_ms=%d server_queries=%d pool_pending=0%n",round,active,queued,hikariActive,hikariPending,observedServerQueries,calls.get(),responses,jdbcTimes,TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-begin),TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-recoveryStart),serverQueries);
                    }finally{callers.shutdownNow();callers.awaitTermination(5,TimeUnit.SECONDS);}
                }
            }
        }
    }
    private int serverQueries(String url,String user,String password)throws Exception{
        int count=0;try(var c=DriverManager.getConnection(url,user,password);var s=c.createStatement();var rows=s.executeQuery("SHOW FULL PROCESSLIST")){
            while(rows.next()){String sql=rows.getString("Info");if(sql!=null && sql.contains("phase50r2_concurrent_probe"))count++;}
        }return count;
    }
    @Test void realJdbcAuthenticationFailureDoesNotLogTestPassword()throws Exception{
        String url=System.getenv("TEST_DB_URL"),user=System.getenv("PHASE5_RO_USER"),sentinel="r2-jdbc-test-"+java.util.UUID.randomUUID();
        var config=new HikariConfig();config.setJdbcUrl(url);config.setUsername(user);config.setPassword(sentinel);config.setMaximumPoolSize(1);config.setMinimumIdle(0);config.setConnectionTimeout(1000);config.setValidationTimeout(1000);config.setInitializationFailTimeout(-1);
        var root=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);var appender=new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();appender.start();root.addAppender(appender);
        try(var pool=new HikariDataSource(config)){
            var result=new OperationalDiagnosticService(null,pool,new io.micrometer.core.instrument.simple.SimpleMeterRegistry()).health(new ToolContext(java.util.UUID.randomUUID(),null,System.nanoTime()+TimeUnit.SECONDS.toNanos(5)));
            assertEquals(ToolStatus.UNAVAILABLE,result.status());assertFalse(new ObjectMapper().findAndRegisterModules().writeValueAsString(result).contains(sentinel));
            assertFalse(appender.list.stream().anyMatch(e->(e.getFormattedMessage()+(e.getThrowableProxy()==null?"":ch.qos.logback.classic.spi.ThrowableProxyUtil.asString(e.getThrowableProxy()))).contains(sentinel)));System.out.println("PHASE50R2 REAL_JDBC_BAD_PASSWORD sentinel_log_hits=0 sentinel_result_hits=0");
        }finally{root.detachAppender(appender);appender.stop();}
    }
}
