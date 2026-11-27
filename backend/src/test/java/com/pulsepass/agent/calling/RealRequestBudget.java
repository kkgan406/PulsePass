package com.pulsepass.agent.calling;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Test-only campaign ledger; a reservation is durable before transmission is allowed. */
final class RealRequestBudget {
    static final int LIMIT=56;
    private final Path path;private final String header;
    RealRequestBudget(Path path){this(path,"phase52-test");}
    RealRequestBudget(Path path,String campaign){
        if(path==null || campaign==null || !campaign.matches("[A-Za-z0-9_-]{1,64}"))throw new IllegalArgumentException("Invalid campaign");
        this.path=path;this.header="PULSEPASS-EVAL-V1|"+campaign+"|"+LIMIT+"\n";
    }
    boolean reserve() throws IOException {
        boolean created=false;
        try{Files.createFile(path);created=true;}catch(java.nio.file.FileAlreadyExistsException ignored){}
        try(var channel=FileChannel.open(path,StandardOpenOption.READ,StandardOpenOption.WRITE);var lock=channel.lock()) {
            long size=channel.size();if(size>header.length()+2L*LIMIT)throw new IOException("Invalid budget ledger");
            if(size==0 && !created)throw new IOException("Uninitialized budget ledger");
            var bytes=ByteBuffer.allocate((int)size);while(bytes.hasRemaining()){if(channel.read(bytes)<0)throw new IOException("Truncated budget ledger");}bytes.flip();String raw=StandardCharsets.US_ASCII.decode(bytes).toString();
            if(created && size==0){write(channel,header);channel.force(true);raw=header;}
            if(!raw.startsWith(header))throw new IOException("Wrong campaign or corrupt ledger");
            String entries=raw.substring(header.length());if(!entries.matches("(?:1\\n)*"))throw new IOException("Invalid budget ledger");
            int used=entries.length()/2;if(used>LIMIT)throw new IOException("Invalid budget ledger");if(used==LIMIT)return false;
            channel.position(channel.size());write(channel,"1\n");channel.force(true);return true;
        }
    }
    private static void write(FileChannel channel,String text)throws IOException {var b=ByteBuffer.wrap(text.getBytes(StandardCharsets.US_ASCII));while(b.hasRemaining())channel.write(b);}
}
