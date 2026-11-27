package com.pulsepass.agent.calling;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class CampaignJournalTest {
 @TempDir Path dir;
 private static final String HASH = "a".repeat(64);
 @Test void persistsTerminalStatesAndInterruptsStarted() throws Exception {
  Path path=dir.resolve("journal");
  try(var j=new CampaignJournal(path,"campaign",HASH,HASH)) {
   assertEquals(CampaignJournal.State.NOT_STARTED,j.state("R01",EvalRunner.Strategy.LLM_ONLY));
   j.start("R01",EvalRunner.Strategy.LLM_ONLY,"run1",0);
   j.finish("R01",EvalRunner.Strategy.LLM_ONLY,"run1",CampaignJournal.State.COMPLETED,1,"result1");
   j.start("R02",EvalRunner.Strategy.SINGLE_ROUND,"run2",1);
   j.finish("R02",EvalRunner.Strategy.SINGLE_ROUND,"run2",CampaignJournal.State.FAILED,2,"result2");
   j.start("R03",EvalRunner.Strategy.GROUNDED_AGENT,"run3",2);
  }
  try(var j=new CampaignJournal(path,"campaign",HASH,HASH)) {
   assertEquals(CampaignJournal.State.COMPLETED,j.state("R01",EvalRunner.Strategy.LLM_ONLY));
   assertEquals(CampaignJournal.State.FAILED,j.state("R02",EvalRunner.Strategy.SINGLE_ROUND));
   assertEquals(CampaignJournal.State.INTERRUPTED,j.state("R03",EvalRunner.Strategy.GROUNDED_AGENT));
   assertThrows(IllegalStateException.class,()->j.start("R03",EvalRunner.Strategy.GROUNDED_AGENT,"again",2));
   assertThrows(IllegalStateException.class,()->j.start("R01",EvalRunner.Strategy.LLM_ONLY,"again",2));
  }
  assertThrows(Exception.class,()->new CampaignJournal(path,"other",HASH,HASH));
  assertThrows(Exception.class,()->new CampaignJournal(path,"campaign","b".repeat(64),HASH));
  Files.writeString(path,"broken",java.nio.file.StandardOpenOption.APPEND);
  assertThrows(Exception.class,()->new CampaignJournal(path,"campaign",HASH,HASH));
 }
 @Test void exclusiveLockPreventsConcurrentCampaign() throws Exception {
  Path path=dir.resolve("journal");
  try(var j=new CampaignJournal(path,"campaign",HASH,HASH)) {
   assertThrows(Exception.class,()->new CampaignJournal(path,"campaign",HASH,HASH));
  }
 }
}
