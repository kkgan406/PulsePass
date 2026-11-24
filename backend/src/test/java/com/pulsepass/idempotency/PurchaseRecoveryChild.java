package com.pulsepass.idempotency;

import java.sql.*;

/** Separate JVM invoked by the recovery integration test; credentials remain in environment. */
public class PurchaseRecoveryChild {
    public static void main(String[] args) throws Exception {
        var r=new PurchaseLab.Request(Long.parseLong(args[0]),args[1],Long.parseLong(args[2]),Long.parseLong(args[3]),1);
        var hook=new PurchaseLab.Hook() {
            @Override public void beforeCommit(Connection c) throws Exception {
                if(args[4].equals("pause")) {
                    try(var s=c.createStatement();var rows=s.executeQuery("SELECT CONNECTION_ID()")){rows.next();System.out.println("READY connection="+rows.getLong(1));System.out.flush();}
                    if(System.in.read()!=1) throw new IllegalStateException("barrier closed");
                }
            }
        };
        var lab=new PurchaseLab(System.getenv("BENCH_DB_URL"),System.getenv("BENCH_DB_USERNAME"),System.getenv("BENCH_DB_PASSWORD"),hook);
        var result=lab.purchase(r,PurchaseLab.Fault.NONE);
        System.out.println("RESULT "+result.status()+" "+result.orderId()+" "+result.snapshot());
    }
}
