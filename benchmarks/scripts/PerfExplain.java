import java.sql.*;
import java.nio.file.*;
import java.util.*;
import java.io.*;

/** EXPLAIN only, against the isolated performance database and run manifest. */
public class PerfExplain {
 public static void main(String[] args) throws Exception {
  String url=System.getenv("PERF_DB_URL");
  if(url==null || !url.matches("jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/pulsepass_perf(?:\\?.*)?"))throw new IllegalArgumentException("isolated perf URL required");
  Properties p=new Properties();try(var in=Files.newInputStream(Path.of(args[0],"manifest.properties"))){p.load(in);}
  long a=Long.parseLong(p.getProperty("activity")),t=Long.parseLong(p.getProperty("ticket")),u=Long.parseLong(p.getProperty("users").split(",")[0]);
  try(var c=DriverManager.getConnection(url,System.getenv("PERF_DIAG_USERNAME"),System.getenv("PERF_DIAG_PASSWORD"));var s=c.createStatement()) {
   try(var r=s.executeQuery("SELECT DATABASE(),VERSION()")){if(!r.next()||!"pulsepass_perf".equals(r.getString(1))||!r.getString(2).startsWith("8.4.7"))throw new IllegalStateException("unexpected DB");}
   long order; try(var r=s.executeQuery("SELECT id FROM orders WHERE user_id="+u+" AND activity_id="+a+" LIMIT 1")){if(!r.next())throw new IllegalStateException("order missing"); order=r.getLong(1);}
   String[] queries={"SELECT EXISTS(SELECT 1 FROM users WHERE id="+u+")", "SELECT activity_id FROM ticket_types WHERE id="+t, "SELECT id,status,sale_starts_at,sale_ends_at FROM activities WHERE id="+a+" FOR SHARE", "SELECT activity_id,status,price FROM ticket_types WHERE id="+t+" FOR SHARE", "SELECT UTC_TIMESTAMP(3)", "SELECT EXISTS(SELECT 1 FROM orders WHERE user_id="+u+" AND activity_id="+a+" AND active_order_marker=1)", "UPDATE inventories SET available=available-1 WHERE ticket_type_id="+t+" AND available>0", "SELECT id,user_id,activity_id,ticket_type_id,status,price_snapshot,created_at FROM orders WHERE id="+order};
   for(int i=0;i<queries.length;i++){System.out.println("PLAN "+(i+1)+" "+queries[i]);try(var r=s.executeQuery("EXPLAIN "+queries[i])){var md=r.getMetaData();while(r.next()){for(int j=1;j<=md.getColumnCount();j++)System.out.print(md.getColumnLabel(j)+"="+Objects.toString(r.getObject(j),"NULL")+"\t");System.out.println();}}}
  }
 }
}
