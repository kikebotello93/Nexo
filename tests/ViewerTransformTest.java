package local.adb.manager;

public class ViewerTransformTest {
    static void near(float a,float b){
        if(Math.abs(a-b)>.001f||!Float.isFinite(a))throw new AssertionError(a+" != "+b);
    }
    public static void main(String[] args){
        ViewerTransform t=new ViewerTransform();
        t.layout(900,1600,1600,900);
        near(t.width,900);near(t.left,0);
        t.change(225,800,300,760,2);
        near((300-t.left)/t.width,.25f);near((760-t.top)/t.height,.5f);
        t.change(300,760,450,800,1);
        t.layout(1600,900,1600,900);
        near((800-t.left)/t.width,.25f);near((450-t.top)/t.height,.5f);
        t.change(800,450,800,450,100);
        near(t.width,19200);
        t.change(800,450,800,450,.0001f);
        near(t.width,192);
        t.fit();near(t.left,0);near(t.top,0);near(t.width,1600);
        System.out.println("ViewerTransform OK");
    }
}
