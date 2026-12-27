package local.adb.manager;

import java.io.*;
import java.security.MessageDigest;

final class MediaCheck {
    static String header(String id)throws IOException{
        if(!id.matches("[a-f0-9]{32}"))throw new IOException("ID inválido");
        return "X-Id: "+id+"\r\n";
    }
    static String confirmation(String id,InputStream in,long size,String hash,TransferIO.Progress progress)throws Exception{
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        byte[] block=new byte[TransferIO.BLOCK];
        long total=0;
        for(int n;(n=in.read(block))!=-1;){
            progress.check();
            digest.update(block,0,n);
            total+=n;
        }
        if(total!=size||size<=0||!TransferIO.hex(digest.digest()).equalsIgnoreCase(hash))
            throw new IOException("Falló la verificación SHA-256 o el tamaño");
        return header(id)+"X-Sha256: "+hash+"\r\n";
    }
}
