package local.adb.manager;
import java.io.IOException;
public class LiveFrameTest{
    public static void main(String[] args)throws Exception{
        for(int n:new int[]{0,1,4194304})if(LiveFrame.size(n)!=n)throw new AssertionError();
        for(int n:new int[]{-1,4194305,Integer.MAX_VALUE})try{LiveFrame.size(n);throw new AssertionError();}catch(IOException expected){}
        LiveFrame.dimensions(1280,720,720);LiveFrame.dimensions(1920,1080,1080);
        for(int w:new int[]{-1,0,1281})try{LiveFrame.dimensions(w,720,720);throw new AssertionError();}catch(IOException expected){}
        System.out.println("PASS live frame and resolution bounds");
    }
}
