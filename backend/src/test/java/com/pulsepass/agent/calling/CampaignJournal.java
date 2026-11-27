package com.pulsepass.agent.calling;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Evaluation-only durable state. A campaign owner holds the file lock for its lifetime. */
final class CampaignJournal implements AutoCloseable {
 enum State { NOT_STARTED, STARTED, COMPLETED, FAILED, INTERRUPTED }
 private record Entry(State state,String runId,int used) { }
 private final FileChannel channel;
 private final FileLock lock;
 private final Map<String,Entry> entries=new HashMap<>();
 private final Set<String> runIds=new HashSet<>();
 private int lastUsed;

 CampaignJournal(Path path,String campaign,String casesHash,String configHash) throws IOException {
  if(path==null || !validId(campaign) || !validHash(casesHash) || !validHash(configHash))throw new IllegalArgumentException("Invalid journal configuration");
  String header="PULSEPASS-CAMPAIGN-V1|"+campaign+"|"+casesHash+"|"+configHash+"|56\n";
  boolean created=false;
  try { Files.createFile(path);created=true; } catch(java.nio.file.FileAlreadyExistsException ignored) { }
  FileChannel opened=FileChannel.open(path,StandardOpenOption.READ,StandardOpenOption.WRITE);
  FileLock acquired=null;
  try {
   acquired=opened.tryLock();if(acquired==null)throw new IOException("Campaign already running");
   if(opened.size()>128*1024)throw new IOException("Invalid journal size");
   ByteBuffer bytes=ByteBuffer.allocate((int)opened.size());while(bytes.hasRemaining())if(opened.read(bytes)<0)throw new IOException("Truncated journal");
   bytes.flip();String raw=StandardCharsets.US_ASCII.decode(bytes).toString();
   if(created && raw.isEmpty()){opened.position(0);write(opened,header);opened.force(true);raw=header;}
   if(!raw.startsWith(header) || !raw.endsWith("\n"))throw new IOException("Wrong campaign or corrupt journal");
   for(String line:raw.substring(header.length()).split("\n"))if(!line.isEmpty())parse(line);
   this.channel=opened;this.lock=acquired;
   for(var item:Map.copyOf(entries).entrySet())if(item.getValue().state()==State.STARTED){
    var parts=item.getKey().split("\\|");append(parts[0],EvalRunner.Strategy.valueOf(parts[1]),item.getValue().runId(),State.INTERRUPTED,lastUsed,"-");
   }
  } catch(Exception e) {
   if(acquired!=null)acquired.close();opened.close();
   if(e instanceof IOException io)throw io;throw new IOException("Invalid or locked campaign journal",e);
  }
 }
 State state(String caseId,EvalRunner.Strategy strategy){return entries.getOrDefault(key(caseId,strategy),new Entry(State.NOT_STARTED,"",0)).state();}
 void start(String caseId,EvalRunner.Strategy strategy,String runId,int used)throws IOException {
  if(state(caseId,strategy)!=State.NOT_STARTED || runIds.contains(runId))throw new IllegalStateException("Run already started");
  append(caseId,strategy,runId,State.STARTED,used,"-");
 }
 void finish(String caseId,EvalRunner.Strategy strategy,String runId,State state,int used,String resultId)throws IOException {
  Entry current=entries.get(key(caseId,strategy));
  if(current==null || current.state()!=State.STARTED || !current.runId().equals(runId) || (state!=State.COMPLETED && state!=State.FAILED))throw new IllegalStateException("Invalid transition");
  append(caseId,strategy,runId,state,used,resultId);
 }
 private void append(String c,EvalRunner.Strategy s,String id,State state,int used,String result)throws IOException {
  String line=c+"|"+s.name()+"|"+id+"|"+state.name()+"|"+used+"|"+result;
  parse(line);channel.position(channel.size());write(channel,line+"\n");channel.force(true);
 }
 private void parse(String line)throws IOException {
  String[] p=line.split("\\|",-1);if(p.length!=6 || !p[0].matches("R0[1-8]") || !validId(p[2]) || !(validId(p[5]) || p[5].equals("-")))throw new IOException("Corrupt entry");
  try {
   var strategy=EvalRunner.Strategy.valueOf(p[1]);var state=State.valueOf(p[3]);int used=Integer.parseInt(p[4]);
   if(used<lastUsed || used>RealRequestBudget.LIMIT || used<0 || state==State.NOT_STARTED)throw new IOException("Invalid budget or state");
   String key=key(p[0],strategy);Entry old=entries.get(key);
   if(state==State.STARTED){if(old!=null || !runIds.add(p[2]) || !p[5].equals("-"))throw new IOException("Duplicate run");}
   else if(old==null || old.state()!=State.STARTED || !old.runId().equals(p[2]) || (state==State.INTERRUPTED && !p[5].equals("-")) || (state!=State.INTERRUPTED && p[5].equals("-")))throw new IOException("Invalid transition");
   entries.put(key,new Entry(state,p[2],used));lastUsed=used;
  } catch(IllegalArgumentException e){throw new IOException("Corrupt entry",e);}
 }
 private static String key(String c,EvalRunner.Strategy s){if(c==null || !c.matches("R0[1-8]") || s==null)throw new IllegalArgumentException("Invalid task");return c+"|"+s.name();}
 private static boolean validId(String v){return v!=null && v.matches("[A-Za-z0-9_-]{1,64}");}
 private static boolean validHash(String v){return v!=null && v.matches("[0-9a-f]{64}");}
 private static void write(FileChannel c,String s)throws IOException {ByteBuffer b=StandardCharsets.US_ASCII.encode(s);while(b.hasRemaining())c.write(b);}
 @Override public void close()throws IOException {try{lock.close();}finally{channel.close();}}
}
