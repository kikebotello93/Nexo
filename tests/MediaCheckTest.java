package local.adb.manager;

import java.io.*;
import java.security.MessageDigest;
import java.util.*;

public class MediaCheckTest {
    public static void main(String[] args)throws Exception{
        byte[] data=new byte[TransferIO.BLOCK*3+27];
        new Random(194).nextBytes(data);
        String hash=TransferIO.hex(MessageDigest.getInstance("SHA-256").digest(data));
        TransferIO.Progress p=new TransferIO.Progress(){
            public void check(){}
            public void update(long n,long total){}
        };
        String id="abcdef1234567890abcdef1234567890";
        String ok=MediaCheck.confirmation(id,new ByteArrayInputStream(data),data.length,hash,p);
        if(!ok.equals("X-Id: "+id+"\r\nX-Sha256: "+hash+"\r\n"))throw new AssertionError();
        try{MediaCheck.header(id+"\r\n");throw new AssertionError();}catch(IOException expected){}
        try{MediaCheck.confirmation(id,new ByteArrayInputStream(data),data.length+1,hash,p);throw new AssertionError();}catch(IOException expected){}
        data[1]^=1;
        try{MediaCheck.confirmation(id,new ByteArrayInputStream(data),data.length,hash,p);throw new AssertionError();}catch(IOException expected){}
        System.out.println("MediaCheck OK: headers, size, SHA-256, corruption");
    }
}
