package local.adb.manager;
import java.io.*;
import java.util.*;

public final class TransferIOTest implements TransferIO.Progress {
    long bytes;
    boolean cancel;
    public void check()throws IOException{if(cancel)throw new InterruptedIOException();}
    public void update(long n,long total){bytes=n;}
    public static void main(String[] args)throws Exception{
        TransferIOTest t=new TransferIOTest();
        for(String n:new String[]{"..","../x","NUL.txt","CON","a\\b","file:ads","COM1","bad."}){
            try{TransferIO.name(n);throw new AssertionError(n);}catch(IOException expected){}
        }
        if(!TransferIO.name("Mañana.txt").equals("Mañana.txt"))throw new AssertionError();
        byte[] source=new byte[TransferIO.BLOCK*3+17];
        new Random(193).nextBytes(source);
        File temp=File.createTempFile("lot193-", ".part");
        try{
            try(FileOutputStream out=new FileOutputStream(temp)){
                out.write(source,0,421);
                TransferIO.pump(new ByteArrayInputStream(source,421,source.length-421),out,421,source.length,t);
            }
            if(t.bytes!=source.length)throw new AssertionError();
            String sha=TransferIO.hex(java.security.MessageDigest.getInstance("SHA-256").digest(source));
            TransferIO.verify(temp,source.length,sha,t);
            try{TransferIO.verify(temp,source.length,"bad",t);throw new AssertionError();}catch(IOException expected){}
            long offset=4L*1024*1024*1024;
            TransferIO.pump(new ByteArrayInputStream(source),new ByteArrayOutputStream(),offset,offset+7,t);
            if(t.bytes!=offset+7)throw new AssertionError();
            try{TransferIO.pump(new ByteArrayInputStream(source),new ByteArrayOutputStream(),0,source.length+1,t);throw new AssertionError();}
            catch(EOFException expected){}
            t.cancel=true;
            try{TransferIO.hash(temp,t);throw new AssertionError();}catch(InterruptedIOException expected){}
            System.out.println("PASS Java names, SHA-256, resume, long offset, premature EOF and cancellation");
        }finally{temp.delete();}
    }
}
