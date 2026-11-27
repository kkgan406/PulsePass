package com.pulsepass.agent.calling;
import java.nio.file.Path;
/** Subprocess for cross-JVM ledger contention tests; never performs network access. */
public final class BudgetProcess {
 public static void main(String[] args)throws Exception{System.out.println(new RealRequestBudget(Path.of(args[0]),args[1]).reserve()?"RESERVED":"FULL");}
}
