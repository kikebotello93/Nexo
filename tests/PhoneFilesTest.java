package local.adb.manager;
import java.io.*;
import java.nio.file.*;

public class PhoneFilesTest {
    public static void main(String[] args)throws Exception{
        File root=Files.createTempDirectory("phone195").toFile().getCanonicalFile();
        try{
            if(!PhoneFiles.lan("192.168.1.8")||PhoneFiles.lan("8.8.8.8")||PhoneFiles.lan("localhost"))throw new AssertionError();
            if(!PhoneFiles.resolve(root,"café 1.txt").getParentFile().equals(root))throw new AssertionError();
            for(String n:new String[]{"../sub","a/b","a\\b","NUL","a\nb",".adbkike-tmp","x:y",".."}){
                try{PhoneFiles.resolve(root,n);throw new AssertionError(n);}catch(IOException expected){}
            }
            System.out.println("PASS PhoneFiles LAN and canonical paths");
        }finally{root.delete();}
    }
}
