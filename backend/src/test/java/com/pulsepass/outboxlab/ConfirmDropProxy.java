package com.pulsepass.outboxlab;

import java.io.*;
import java.net.*;
import java.util.concurrent.*;

/** Loopback-only AMQP relay which drops a broker basic.ack confirmation frame. */
final class ConfirmDropProxy implements AutoCloseable {
    final ServerSocket listen;final ExecutorService threads=Executors.newFixedThreadPool(3);final CountDownLatch dropped=new CountDownLatch(1);
    volatile Socket client,server;volatile Throwable failure;
    ConfirmDropProxy() throws IOException {
        listen=new ServerSocket(0,1,InetAddress.getLoopbackAddress());
        threads.submit(()->{try{client=listen.accept();server=new Socket(InetAddress.getLoopbackAddress(),5673);threads.submit(()->up());threads.submit(()->down());}catch(Exception e){if(!listen.isClosed())failure=e;}});
    }
    int port(){return listen.getLocalPort();}
    void up(){try{client.getInputStream().transferTo(server.getOutputStream());}catch(IOException ignored){}}
    void down(){try{InputStream in=server.getInputStream();OutputStream out=client.getOutputStream();while(true){
        byte[] h=in.readNBytes(7);if(h.length==0)return;if(h.length!=7)throw new EOFException();int n=((h[3]&255)<<24)|((h[4]&255)<<16)|((h[5]&255)<<8)|(h[6]&255);if(n<0||n>16_777_216)throw new IOException("invalid frame");byte[] frame=in.readNBytes(n+1);if(frame.length!=n+1)throw new EOFException();
        if((h[0]&255)==1 && n>=4 && (frame[0]&255)==0 && (frame[1]&255)==60 && (frame[2]&255)==0 && (frame[3]&255)==80){dropped.countDown();client.setSoLinger(true,0);client.close();server.close();return;}
        out.write(h);out.write(frame);out.flush();
    }}catch(Exception e){if(dropped.getCount()!=0&&!listen.isClosed())failure=e;}}
    public void close()throws Exception{listen.close();if(client!=null)client.close();if(server!=null)server.close();threads.shutdownNow();threads.awaitTermination(5,TimeUnit.SECONDS);}
}
