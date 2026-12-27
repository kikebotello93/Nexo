package local.adb.manager;

import java.io.*;
import java.security.*;
import java.util.Locale;

final class TransferIO {
    interface Progress {
        void check() throws IOException;
        void update(long bytes,long total);
    }
    static final int BLOCK=65536;
    static String name(String name) throws IOException {
        if(name.isEmpty()||name.length()>255||name.endsWith(".")||name.endsWith(" ")||
            name.matches(".*[\\\\/:*?\"<>|\\p{Cntrl}].*")||name.contains("\n")||name.contains("\r")||
            name.toLowerCase(Locale.ROOT).startsWith(".adbkike-")||
            name.split("\\.",-1)[0].trim().toUpperCase(Locale.ROOT).matches("CON|NUL|PRN|AUX|CONIN\\$|CONOUT\\$|(?:LPT|COM)[0-9¹²³]"))
            throw new IOException("Nombre no válido");
        return name;
    }
    static String hex(byte[] data){
        final String alphabet="0123456789ABCDEF";
        StringBuilder s=new StringBuilder();
        for(byte b:data)s.append(alphabet.charAt((b&255)>>4)).append(alphabet.charAt(b&15));
        return s.toString();
    }
    static String hash(File file,Progress progress) throws Exception {
        MessageDigest md=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(file)){
            byte[] buf=new byte[BLOCK];
            for(int n;(n=in.read(buf))!=-1;){
                progress.check();md.update(buf,0,n);
            }
        }
        return hex(md.digest());
    }
    static void pump(InputStream in,OutputStream out,long offset,long size,Progress p) throws IOException {
        if(offset<0||size<offset)throw new IOException("Offset inválido");
        byte[] buf=new byte[BLOCK];
        p.update(offset,size);
        while(offset<size){
            p.check();
            int n=in.read(buf,0,(int)Math.min(size-offset,BLOCK));
            if(n<0)throw new EOFException("Transferencia incompleta");
            out.write(buf,0,n);
            offset+=n;p.update(offset,size);
        }
        out.flush();p.check();
    }
    static void verify(File file,long size,String sha,Progress p)throws Exception{
        if(file.length()!=size||!hash(file,p).equalsIgnoreCase(sha))
            throw new IOException("El tamaño o SHA-256 no coincide");
    }
}
