package local.adb.manager;

import java.util.*;

public class AndroidToolsTest {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        Set<String> user=new HashSet<>(Arrays.asList("org.example.tv","com.google.android.gms","com.vendor.updated","org.other"));
        Set<String> system=Collections.singleton("com.vendor.updated");
        String ps="UID PID RSS STAT NAME\n10001 2 500 S org.example.tv\n10001 3 200 R org.example.tv:worker\n"
            +"10002 4 256 S com.vendor.updated\n1000 5 400 S system_server\n10003 6 10 S com.google.android.gms\n"
            +"110001 7 128 S org.other\n0 1 12 S init";
        RunningApps result=new RunningApps("0",user,system,ps,
            "Total RSS by OOM adjustment:\n  9,000K: org.example.tv (pid 2)\nTotal PSS by OOM adjustment:\n"
            +"  1,024K: org.example.tv (pid 2 / activities)\n  50K: org.example.tv:worker (pid 3)");
        check(result.system.size()==2&&result.apps.size()==2);
        check(RunningApps.critical("com.google.android.gms"));
        Collections.reverse(result.apps);
        check(result.apps.get(0).pss==1074&&result.apps.get(0).states.size()==2);
        check(result.system.get(0).memory().endsWith("RSS"));
        check(CacheAudit.idle("Active install sessions:\n  \nFinalized install sessions:"));
        check(!CacheAudit.idle("Active install sessions:\n Session 4\nFinalized install sessions:"));
        check(!CacheAudit.idle("Permission denied"));
        check(CacheAudit.safeTemp("adb-manager-12345678-1234-1234-1234-123456789abc.apk"));
        check(!CacheAudit.safeTemp("private.apk")&&!CacheAudit.safeTemp("../downloads/app.apk"));
        CacheAudit audit=new CacheAudit("10","12345678-1234-1234-1234-123456789abc");
        check(!new CacheAudit("0","Permission denied").verified());
        for(boolean outside:new boolean[]{true,false}){
            String command=audit.clearCache("org.example.tv",outside);
            check(command.contains(outside?"/storage/emulated/10/Android/data/org.example.tv/cache":"/data/user/10/org.example.tv/cache"));
            check(!command.contains("pm clear")&&!command.contains("trim-caches")&&!command.contains("rm -"));
            check(command.contains("pwd -P")&&command.contains("-xdev -type f")&&command.contains("realpath"));
            for(String invalid:new String[]{"a/../files","x; id","a*","","../shared_prefs","a b"}){
                try{audit.clearCache(invalid,outside);throw new AssertionError();}
                catch(IllegalArgumentException expected){}
            }
        }
        System.out.println("PASS process grouping, user isolation, PSS/RSS, system protections and cache boundaries");
    }
}
