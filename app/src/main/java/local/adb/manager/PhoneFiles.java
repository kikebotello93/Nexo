package local.adb.manager;

import java.io.*;
import java.net.InetAddress;
import java.nio.file.Files;

final class PhoneFiles {
    static boolean lan(String ip)throws Exception{
        return ip.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}") && InetAddress.getByName(ip).isSiteLocalAddress();
    }
    static File resolve(File root,String name)throws IOException{
        File file=new File(root,TransferIO.name(name));
        if(!root.getAbsoluteFile().equals(root.getCanonicalFile())||!file.equals(file.getCanonicalFile())
            ||Files.isSymbolicLink(file.toPath())||file.exists()&&!file.isFile())
            throw new IOException("Ruta no permitida");
        return file;
    }
}
