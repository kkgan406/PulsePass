package com.pulsepass.security;

import java.io.Console;
import java.sql.DriverManager;
import java.util.Arrays;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** Local operator command, not an HTTP endpoint. Creates credentials for an existing user. */
public final class LocalAccountProvisioner {
    private LocalAccountProvisioner() {}
    public static void main(String[] args) throws Exception {
        if(args.length!=3 || !args[1].matches("[A-Za-z0-9_.-]{1,64}") || !(args[2].equals("USER")||args[2].equals("ADMIN"))) throw new IllegalArgumentException("Usage: <existing-user-id> <username> <USER|ADMIN>");
        long id=Long.parseLong(args[0]);if(id<=0)throw new IllegalArgumentException("invalid user id");
        String url=System.getenv("DB_URL"), name=System.getenv("DB_USERNAME"), password=System.getenv("DB_PASSWORD");
        if(url==null || !url.matches("jdbc:mysql://(localhost|127\\.0\\.0\\.1):[0-9]+/[A-Za-z0-9_]+(?:\\?.*)?") || name==null || password==null)throw new IllegalStateException("Local DB_URL, DB_USERNAME and DB_PASSWORD are required");
        Console console=System.console();if(console==null)throw new IllegalStateException("Interactive console required");
        char[] first=console.readPassword("Account password (at least 12 characters): "),second=console.readPassword("Repeat password: ");
        try {
            if(first==null || second==null || first.length<12 || !Arrays.equals(first,second))throw new IllegalArgumentException("Password mismatch or too short");
            String hash="{bcrypt}"+new BCryptPasswordEncoder().encode(new String(first));
            try(var c=DriverManager.getConnection(url,name,password);var p=c.prepareStatement("INSERT INTO user_credentials(user_id,username,password_hash,role) VALUES (?,?,?,?)")) {
                p.setLong(1,id);p.setString(2,args[1]);p.setString(3,hash);p.setString(4,args[2]);p.executeUpdate();
            }
            console.printf("Created local credentials for user %d%n",id);
        } finally {if(first!=null)Arrays.fill(first,'\0');if(second!=null)Arrays.fill(second,'\0');}
    }
}
