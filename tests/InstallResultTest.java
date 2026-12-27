package local.adb.manager;

import java.io.IOException;

public class InstallResultTest {
    private static final String EXIT="__ADB_MANAGER_EXIT__";
    private static void failure(String report,String expected) throws Exception{
        try{
            InstallResult.confirmed(InstallResult.exit(report,EXIT));
            throw new AssertionError("Falso éxito: "+report);
        }catch(IOException error){
            if(!expected.equals(error.getMessage()))throw new AssertionError(error);
        }
    }
    public static void main(String[] args)throws Exception{
        String failure="Failure [INSTALL_FAILED_NO_MATCHING_ABIS: versión incompatible]";
        failure(failure+"\r\n"+EXIT+"1",failure);
        failure(failure+"\n"+EXIT+"0",failure);
        failure(failure,failure);
        failure("Success\n"+failure+"\n"+EXIT+"0","Success\n"+failure);
        failure(EXIT+"0","Android no confirmó la instalación.");
        InstallResult.confirmed(InstallResult.exit("Success\r\n"+EXIT+"0\r\n",EXIT));
        InstallResult.confirmed("Success: created install session [123]");
        InstallResult.confirmed("Success: streamed 654321 bytes");
        if(InstallResult.percent(0,-1)!=-1||InstallResult.percent(5,10)!=50||
                InstallResult.percent(4000000000L,5000000000L)!=80||InstallResult.percent(10,10)!=100)
            throw new AssertionError("Progreso");
        System.out.println("PASS instalación: errores ADB, salida, confirmación, bytes y porcentaje");
    }
}
