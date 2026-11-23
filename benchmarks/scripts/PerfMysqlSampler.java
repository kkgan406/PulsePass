import java.sql.*;
import java.nio.file.*;
import java.io.*;
import java.time.Instant;
import java.util.*;

/** Read-only observer for the isolated local perf server. */
public class PerfMysqlSampler {
 static String url=System.getenv("PERF_DB_URL");
 static Connection connect() throws Exception {
  if(url==null || !url.matches("jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/pulsepass_perf(?:\\?.*)?")) throw new IllegalArgumentException("isolated perf URL required");
  Connection c=DriverManager.getConnection(url,System.getenv("PERF_DIAG_USERNAME"),System.getenv("PERF_DIAG_PASSWORD"));
  try(var s=c.createStatement();var r=s.executeQuery("SELECT DATABASE(), VERSION()")){if(!r.next() || !"pulsepass_perf".equals(r.getString(1)) || !r.getString(2).startsWith("8.4.7"))throw new IllegalStateException("wrong database");}return c;
 }
 static String query(Connection c,String q) throws SQLException {try(var s=c.createStatement();var r=s.executeQuery(q)){StringBuilder b=new StringBuilder();int n=r.getMetaData().getColumnCount();while(r.next()){if(b.length()>0)b.append(";");for(int i=1;i<=n;i++){if(i>1)b.append("|");b.append(Objects.toString(r.getObject(i),"NULL").replace('\t',' ').replace('\n',' '));}}return b.toString();}}
 static void log(PrintWriter out,String type,String value){out.println(Instant.now()+"\t"+type+"\t"+value);out.flush();}
 static void digest(Connection c,PrintWriter out,String phase) throws SQLException {
  try(var s=c.createStatement();var r=s.executeQuery("SELECT DIGEST, DIGEST_TEXT, COUNT_STAR, SUM_TIMER_WAIT FROM performance_schema.events_statements_summary_by_digest WHERE SCHEMA_NAME='pulsepass_perf'")) {
   while(r.next())log(out,"DIGEST_"+phase,r.getString(1)+"|"+r.getLong(3)+"|"+r.getLong(4)+"|"+r.getString(2).replace('\n',' '));
  }
 }
 public static void main(String[] args) throws Exception {
  Path outFile=Path.of(args[0]),stop=Path.of(args[1]);
  try(Connection c=connect();PrintWriter out=new PrintWriter(Files.newBufferedWriter(outFile))) {
   log(out,"CONFIG",query(c,"SELECT @@version,@@transaction_isolation,@@max_connections,@@innodb_lock_wait_timeout,@@performance_schema"));
   log(out,"STATUS_BEFORE",query(c,"SHOW GLOBAL STATUS WHERE Variable_name IN ('Threads_connected','Innodb_row_lock_waits','Innodb_row_lock_time','Innodb_deadlocks')"));
   digest(c,out,"BEFORE");
   while(!Files.exists(stop)) {
    try {
     String data=query(c,"SELECT (SELECT COUNT(*) FROM performance_schema.data_lock_waits), (SELECT COUNT(*) FROM information_schema.innodb_trx), (SELECT COUNT(*) FROM information_schema.innodb_trx WHERE trx_state='LOCK WAIT'), (SELECT COUNT(*) FROM performance_schema.data_locks WHERE OBJECT_SCHEMA='pulsepass_perf' AND OBJECT_NAME='inventories')");
     log(out,"SAMPLE",data);
     String waits=query(c,"SELECT r.OBJECT_SCHEMA,r.OBJECT_NAME,r.INDEX_NAME,r.LOCK_MODE,b.LOCK_MODE FROM performance_schema.data_lock_waits w JOIN performance_schema.data_locks r ON r.ENGINE_LOCK_ID=w.REQUESTING_ENGINE_LOCK_ID JOIN performance_schema.data_locks b ON b.ENGINE_LOCK_ID=w.BLOCKING_ENGINE_LOCK_ID");
     if(!waits.isEmpty())log(out,"WAIT",waits);
    }catch(SQLException e){log(out,"ERROR",e.getErrorCode()+"|"+e.getSQLState()+"|"+e.getMessage());}
    Thread.sleep(500);
   }
   digest(c,out,"AFTER");log(out,"STATUS_AFTER",query(c,"SHOW GLOBAL STATUS WHERE Variable_name IN ('Threads_connected','Innodb_row_lock_waits','Innodb_row_lock_time','Innodb_deadlocks')"));
  }
 }
}
