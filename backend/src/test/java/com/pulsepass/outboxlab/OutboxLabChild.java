package com.pulsepass.outboxlab;

public class OutboxLabChild {
    public static void main(String[] args) throws Exception {
        OutboxLab.init();var lab=new OutboxLab(args[0]);String mode=args[1];
        if(mode.equals("claim")) {var claim=lab.claim();if(claim==null)throw new IllegalStateException("no claim");System.out.println("READY CLAIM event="+claim.eventId());System.out.flush();System.in.read();return;}
        if(mode.equals("publish")){System.out.println("RESULT PUBLISH "+lab.publish(5673,false));return;}
        var hook=new OutboxLab.Hook(){
            @Override public void beforeCommit() throws Exception {if(mode.equals("before")){System.out.println("READY BEFORE_COMMIT");System.out.flush();System.in.read();}}
            @Override public void afterCommit() throws Exception {if(mode.equals("after")){System.out.println("READY AFTER_COMMIT");System.out.flush();System.in.read();}}
        };
        System.out.println("RESULT CONSUME "+lab.consume("audit-v1",hook,false,false));
    }
}
