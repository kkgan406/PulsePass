import java.sql.*;
import java.nio.file.*;
import java.util.*;
import java.io.*;

/** Operates only on an explicitly named local pulsepass_perf database. */
public class PerfData {
 static Connection db() throws Exception {
  String url=System.getenv("PERF_DB_URL"), user=System.getenv("PERF_DB_USERNAME"), pass=System.getenv("PERF_DB_PASSWORD");
  if(url==null || !url.matches("jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/pulsepass_perf(?:\\?.*)?") || user==null || pass==null) throw new IllegalArgumentException("local pulsepass_perf credentials required");
  Connection c=DriverManager.getConnection(url,user,pass);
  try(Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT DATABASE(), VERSION()")){if(!r.next() || !"pulsepass_perf".equals(r.getString(1)) || !r.getString(2).startsWith("8.4.7")) throw new IllegalStateException("unexpected database/version");}
  return c;
 }
 static long insert(Connection c,String sql,Object... args) throws Exception {try(PreparedStatement s=c.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS)){for(int i=0;i<args.length;i++) s.setObject(i+1,args[i]);s.executeUpdate();try(ResultSet r=s.getGeneratedKeys()){if(!r.next())throw new IllegalStateException("missing id");return r.getLong(1);}}}
 static long query(Connection c,String sql,Object... args) throws Exception {try(PreparedStatement s=c.prepareStatement(sql)){for(int i=0;i<args.length;i++) s.setObject(i+1,args[i]);try(ResultSet r=s.executeQuery()){if(!r.next())throw new IllegalStateException("missing row");return r.getLong(1);}}}
 static void update(Connection c,String sql,Object... args) throws Exception {try(PreparedStatement s=c.prepareStatement(sql)){for(int i=0;i<args.length;i++)s.setObject(i+1,args[i]);s.executeUpdate();}}
 public static void main(String[] args) throws Exception {
  if(args.length<2)throw new IllegalArgumentException("prepare <dir> <users> <stock> | audit <dir> <http-success> <unknown> | cleanup <dir>");
  Path dir=Path.of(args[1]);
  if(args[0].equals("prepare")) {
   int n=Integer.parseInt(args[2]),stock=Integer.parseInt(args[3]);if(n<1||n>20000||stock<1)throw new IllegalArgumentException("invalid size");
   Files.createDirectories(dir);Path file=dir.resolve("manifest.properties");if(Files.exists(file))throw new IllegalStateException("manifest exists");
   String run=UUID.randomUUID().toString(); List<Long> users=new ArrayList<>();
   try(Connection c=db()) {c.setAutoCommit(false);try {
    long a=insert(c,"INSERT INTO activities(name,starts_at,sale_starts_at,sale_ends_at,status) VALUES (?,DATE_ADD(UTC_TIMESTAMP(3), INTERVAL 2 DAY),DATE_SUB(UTC_TIMESTAMP(3), INTERVAL 1 HOUR),DATE_ADD(UTC_TIMESTAMP(3), INTERVAL 1 DAY),'ON_SALE')","perf-"+run);
    long t=insert(c,"INSERT INTO ticket_types(activity_id,name,price,status) VALUES (?,'perf',10,'ON_SALE')",a);
    update(c,"INSERT INTO inventories(ticket_type_id,total,available) VALUES (?,?,?)",t,stock,stock);
    for(int i=0;i<n;i++)users.add(insert(c,"INSERT INTO users(created_at) VALUES (UTC_TIMESTAMP(3))"));
    Properties p=new Properties();p.setProperty("run",run);p.setProperty("activity",Long.toString(a));p.setProperty("ticket",Long.toString(t));p.setProperty("stock",Integer.toString(stock));p.setProperty("users",String.join(",",users.stream().map(Object::toString).toList()));
    // Persist the manifest before commit; a failed commit is not eligible for load.
    try(OutputStream out=Files.newOutputStream(file,StandardOpenOption.CREATE_NEW)){p.store(out,"isolated run");}
    Files.writeString(dir.resolve("data.json"),"{\"run\":\""+run+"\",\"activity\":"+a+",\"ticket\":"+t+",\"users\":["+p.getProperty("users")+"]}");
    c.commit(); System.out.printf("PREP run=%s activity=%d ticket=%d users=%d stock=%d verified=%d%n",run,a,t,n,stock,query(c,"SELECT COUNT(*) FROM inventories WHERE ticket_type_id=? AND total=? AND available=?",t,stock,stock));
   }catch(Exception e){c.rollback();throw e;}}
  } else {
   Properties p=new Properties();try(InputStream in=Files.newInputStream(dir.resolve("manifest.properties"))){p.load(in);}
   String run=p.getProperty("run");UUID.fromString(run);long a=Long.parseLong(p.getProperty("activity")), t=Long.parseLong(p.getProperty("ticket"));int stock=Integer.parseInt(p.getProperty("stock"));String[] users=p.getProperty("users").split(",");
   try(Connection c=db()) {
    if(query(c,"SELECT COUNT(*) FROM activities WHERE id=? AND name=?",a,"perf-"+run)!=1 || query(c,"SELECT COUNT(*) FROM ticket_types WHERE id=? AND activity_id=?",t,a)!=1) throw new IllegalStateException("run ownership mismatch");
    if(args[0].equals("audit")) {
     long available=query(c,"SELECT available FROM inventories WHERE ticket_type_id=?",t),total=query(c,"SELECT total FROM inventories WHERE ticket_type_id=?",t),confirmed=query(c,"SELECT COUNT(*) FROM orders WHERE activity_id=? AND status='CONFIRMED'",a),cancelled=query(c,"SELECT COUNT(*) FROM orders WHERE activity_id=? AND status='CANCELLED'",a),dupes=query(c,"SELECT COUNT(*) FROM (SELECT user_id FROM orders WHERE activity_id=? AND status='CONFIRMED' GROUP BY user_id HAVING COUNT(*)>1) d",a);
     long http=Long.parseLong(args[2]), unknown=Long.parseLong(args[3]);boolean pass=total==stock && available>=0 && available<=total && stock==available+confirmed && dupes==0 && cancelled==0 && unknown==0 && http==confirmed;
     String output=String.format("AUDIT run=%s initial=%d total=%d available=%d confirmed=%d cancelled=%d duplicate_groups=%d http_success=%d unknown=%d conserved=%s bounds=%s pass=%s%n",run,stock,total,available,confirmed,cancelled,dupes,http,unknown,stock==available+confirmed,available>=0&&available<=total,pass);
     Files.writeString(dir.resolve("audit.txt"),output);System.out.print(output);if(!pass)System.exit(2);
    } else if(args[0].equals("cleanup")) {
     if(!Files.exists(dir.resolve("audit.txt")))throw new IllegalStateException("audit required before cleanup");
     c.setAutoCommit(false); try {
      update(c,"DELETE FROM orders WHERE activity_id=?",a);update(c,"DELETE FROM inventories WHERE ticket_type_id=?",t);update(c,"DELETE FROM ticket_types WHERE id=? AND activity_id=?",t,a);update(c,"DELETE FROM activities WHERE id=? AND name=?",a,"perf-"+run);
      for(String u:users)update(c,"DELETE FROM users WHERE id=?",Long.parseLong(u));c.commit();System.out.println("CLEANUP run="+run+" completed");
     }catch(Exception e){c.rollback();throw e;}
    } else throw new IllegalArgumentException("unknown command");
   }
  }
 }
}
