package com.pulsepass.agent.calling;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
class RealRequestBudgetTest {
 @TempDir Path dir;
 @Test void persistsAndNeverExceeds56()throws Exception {var path=dir.resolve("ledger");var a=new RealRequestBudget(path,"campaign_1");for(int i=0;i<56;i++)assertTrue(a.reserve());assertFalse(new RealRequestBudget(path,"campaign_1").reserve());assertTrue(Files.readString(path).startsWith("PULSEPASS-EVAL-V1|campaign_1|56\n"));assertThrows(java.io.IOException.class,()->new RealRequestBudget(path,"other").reserve());}
 @Test void emptyOrMalformedLedgerFailsClosed()throws Exception {var path=dir.resolve("ledger");Files.writeString(path,"");assertThrows(java.io.IOException.class,()->new RealRequestBudget(path).reserve());Files.writeString(path,"invalid");assertThrows(java.io.IOException.class,()->new RealRequestBudget(path).reserve());}
 @Test void twoIndependentJvmsCompeteForLastReservation()throws Exception {
  var path=dir.resolve("ledger");var budget=new RealRequestBudget(path,"race");for(int i=0;i<55;i++)assertTrue(budget.reserve());
  String javaExe=Path.of(System.getProperty("java.home"),"bin","java.exe").toString();String cp=System.getProperty("surefire.test.class.path",System.getProperty("java.class.path"));
  var one=new ProcessBuilder(javaExe,"-cp",cp,BudgetProcess.class.getName(),path.toString(),"race").redirectErrorStream(true).start();var two=new ProcessBuilder(javaExe,"-cp",cp,BudgetProcess.class.getName(),path.toString(),"race").redirectErrorStream(true).start();
  assertTrue(one.waitFor(20,TimeUnit.SECONDS));assertTrue(two.waitFor(20,TimeUnit.SECONDS));String x=new String(one.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).trim(),y=new String(two.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).trim();assertEquals(0,one.exitValue());assertEquals(0,two.exitValue());assertEquals(java.util.Set.of("RESERVED","FULL"),java.util.Set.of(x,y));assertFalse(new RealRequestBudget(path,"race").reserve());
 }
}
