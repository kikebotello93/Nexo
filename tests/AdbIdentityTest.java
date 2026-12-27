package local.adb.manager;

public class AdbIdentityTest {
    static void expect(String expected,String actual){
        if(!expected.equals(actual))throw new AssertionError(expected+" != "+actual);
    }
    public static void main(String[] args){
        expect("tv",AdbIdentity.icon("G13_2K_GB","tv,nosdcard"));
        expect("tv",AdbIdentity.icon("BRAVIA 4K",""));
        expect("phone",AdbIdentity.icon("2311DRK48G","phone"));
        expect("plug",AdbIdentity.icon("",""));
        expect("192.168.1.5:5555",AdbIdentity.label("","192.168.1.5:5555"));
        expect("Sala",AdbIdentity.label(" Sala ","192.168.1.5:5555"));
        System.out.println("PASS ADB identity, model, TV, phone and legacy address");
    }
}
