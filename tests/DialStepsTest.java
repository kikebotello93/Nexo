package local.adb.manager;

public final class DialStepsTest {
    static void check(int actual,int expected){
        if(actual!=expected)throw new AssertionError(actual+" != "+expected);
    }
    public static void main(String[] args){
        DialSteps d=new DialSteps();
        for(int direction:new int[]{1,-1}){
            d.reset();
            check(d.update(Math.toRadians(direction==1?340:20)),0);
            check(d.update(Math.toRadians(direction==1?350:10)),0);
            check(d.update(Math.toRadians(direction==1?10:350)),-direction);
            d.reset();
            check(d.update(Math.toRadians(direction==1?350:10)),0);
            check(d.update(Math.toRadians(direction==1?10:350)),0);
            check(d.update(Math.toRadians(direction==1?20:340)),-direction);
            d.reset();
            int total=0;
            for(int i=0;i<=1080;i+=5)
                total+=d.update(Math.toRadians((direction*i+1440)%360));
            check(total,-36*direction);
        }
        System.out.println("PASS dial: both crossings, fractional steps and three turns each way");
    }
}
