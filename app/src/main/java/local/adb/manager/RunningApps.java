package local.adb.manager;

import java.util.*;
import java.util.regex.*;

final class RunningApps {
    static final class Entry {
        final String pkg;
        final boolean system;
        final List<String> states=new ArrayList<>();
        long rss,pss;
        boolean complete=true;
        Entry(String pkg,boolean system){this.pkg=pkg;this.system=system;}
        String memory(){return String.format(Locale.getDefault(),"%.1f MiB %s",(complete?pss:rss)/1024.0,complete?"PSS":"RSS");}
    }
    static boolean critical(String pkg){
        return pkg.equals("android")||pkg.equals("com.android.systemui")||pkg.equals("com.android.settings")
            ||pkg.equals("com.android.phone")||pkg.equals("com.google.android.gms")
            ||pkg.equals("com.google.android.gsf")||pkg.equals("com.google.android.tvlauncher")
            ||pkg.equals("com.google.android.apps.tv.launcherx");
    }
    final String user;
    final List<Entry> apps=new ArrayList<>(),system=new ArrayList<>();
    RunningApps(String user,Set<String> third,Set<String> builtIn,String ps,String mem){
        this.user=user;
        Map<String,Long> pss=new HashMap<>();
        Pattern usage=Pattern.compile("^\\s*([0-9,.]+)K: .*?\\(pid (\\d+)[ )]");
        boolean reading=false;
        for(String line:mem.split("\\r?\\n")){
            if(line.startsWith("Total "))reading=line.startsWith("Total PSS by");
            if(!reading)continue;
            Matcher match=usage.matcher(line);
            if(match.find())pss.put(match.group(2),Long.parseLong(match.group(1).replaceAll("[,.]","")));
        }
        Map<String,Entry> entries=new TreeMap<>();
        for(String line:ps.split("\\r?\\n")){
            String[] f=line.trim().split("\\s+",5);
            if(f.length!=5||!f[0].matches("\\d+")||!f[1].matches("\\d+")||!f[2].matches("\\d+"))continue;
            long uid=Long.parseLong(f[0]);
            if(uid/100000!=Long.parseLong(user)&&uid>=10000)continue;
            String pkg=f[4].split(":",2)[0];
            if(pkg.equals("system_server"))pkg="android";
            boolean systemApp=builtIn.contains(pkg)||pkg.equals("android");
            if(!systemApp&&!third.contains(pkg))continue;
            Entry entry=entries.computeIfAbsent(pkg,k->new Entry(k,systemApp));
            entry.rss+=Long.parseLong(f[2]);
            if(pss.containsKey(f[1]))entry.pss+=pss.get(f[1]);else entry.complete=false;
            entry.states.add(f[1]+" ("+f[3]+")");
        }
        for(Entry entry:entries.values())(entry.system?system:apps).add(entry);
    }
}
