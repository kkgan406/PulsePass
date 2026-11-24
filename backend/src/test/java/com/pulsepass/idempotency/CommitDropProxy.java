package com.pulsepass.idempotency;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** One-connection, loopback-only MySQL packet relay. Drops the server COMMIT response. */
public final class CommitDropProxy implements AutoCloseable {
    private final boolean beforeCommit;
    final ServerSocket listener;
    final ExecutorService executor=Executors.newFixedThreadPool(3);
    final CountDownLatch dropped=new CountDownLatch(1);
    final AtomicBoolean commitForwarded=new AtomicBoolean();
    volatile Socket client, server;
    volatile Throwable failure;
    CommitDropProxy(int mysqlPort) throws IOException { this(mysqlPort,false); }
    public CommitDropProxy(int mysqlPort,boolean beforeCommit) throws IOException {
        this.beforeCommit=beforeCommit;
        listener=new ServerSocket(0,1,InetAddress.getLoopbackAddress());
        executor.submit(()->{
            try {
                client=listener.accept(); server=new Socket(InetAddress.getLoopbackAddress(),mysqlPort);
                executor.submit(()->relay(client,server,true));
                executor.submit(()->relay(server,client,false));
            } catch(Exception e) { if(!listener.isClosed()) failure=e; }
        });
    }
    public int port(){return listener.getLocalPort();}
    public boolean awaitDrop() throws InterruptedException {return dropped.await(5,TimeUnit.SECONDS);}
    public boolean forwarded(){return commitForwarded.get();}
    private void relay(Socket from,Socket to,boolean upstream) {
        try {
            InputStream in=from.getInputStream(); OutputStream out=to.getOutputStream();
            while(true) {
                byte[] header=in.readNBytes(4); if(header.length==0)return; if(header.length!=4)throw new EOFException("packet header");
                int length=(header[0]&255)|((header[1]&255)<<8)|((header[2]&255)<<16);
                byte[] body=in.readNBytes(length); if(body.length!=length)throw new EOFException("packet body");
                if(upstream && length>1 && body[0]==3 && new String(body,1,length-1,StandardCharsets.UTF_8).trim().equalsIgnoreCase("commit")) {
                    if(beforeCommit) { dropped.countDown(); client.setSoLinger(true,0);client.close();server.close();return; }
                    commitForwarded.set(true);
                }
                if(!upstream && commitForwarded.get()) {
                    if(length==0 || body[0]!=0) throw new IOException("COMMIT response was not OK");
                    dropped.countDown(); client.setSoLinger(true,0); client.close(); server.close(); return;
                }
                out.write(header);out.write(body);out.flush();
            }
        } catch(Exception e) { if(!commitForwarded.get() && !listener.isClosed()) failure=e; }
    }
    public void close() throws Exception { listener.close();if(client!=null)client.close();if(server!=null)server.close();executor.shutdownNow();executor.awaitTermination(5,TimeUnit.SECONDS); }
}
