package local.adb.manager;

import java.util.*;
import java.io.IOException;
import org.json.JSONArray;

// Only typed, validated targets can produce a deletion command. Never use a path
// returned by diskstats, du or a remote directory listing as a command argument.
final class CacheAudit {
    static final String TMP="/data/local/tmp/";
    static final String IDENTITY="cat /proc/sys/kernel/random/boot_id";
    static final String SESSIONS="dumpsys package | sed -n '/^Active install sessions:/,/^Finalized install sessions:/p' | head -4";
    static final String OLD=" -maxdepth 1 -type f -mtime +0 ";
    static final class App {
        final String pkg;
        long reported=-1,external=-1,internal=-1;
        App(String pkg){this.pkg=pkg;}
        long total(){return Math.max(0,external)+Math.max(0,internal);}
        long rank(){return Math.max(reported,total());}
    }
    final List<App> apps=new ArrayList<>();
    final Map<String,Long> temporary=new TreeMap<>();
    final String user,boot;
    boolean idle;
    String issue="";
    CacheAudit(String user,String boot){
        if(!user.matches("[0-9]{1,9}"))throw new IllegalArgumentException();
        this.user=user;this.boot=boot;
    }
    static boolean valid(String pkg){return pkg.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*");}
    static boolean safeTemp(String name){
        return name.matches("adb-manager-[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}\\.(apk|tmp)");
    }
    String root(boolean external){
        return external?"/storage/emulated/"+user+"/Android/data/":"/data/user/"+user+"/";
    }
    String path(String pkg,boolean external){
        if(!valid(pkg))throw new IllegalArgumentException();
        return root(external)+pkg+"/cache";
    }
    static boolean idle(String report){
        return report.matches("Active install sessions:\\s*Finalized install sessions:");
    }
    private static String guard(String d){
        return "[ -d "+d+" ] && [ ! -L "+d+" ] && [ \"$(realpath "+d+")\" = "+d+" ] && [ -w "+d+" ]";
    }
    private void sizes(AdbClient client,Map<String,App> index,boolean external)throws Exception{
        String root=root(external);
        String script="for d in "+root+"*/cache; do "+guard("\"$d\"")+" && du -sk \"$d\"; done";
        String output=client.shell(script,45000);
        for(String line:output.split("\\r?\\n")){
            String[] fields=line.split("\\s+",2);
            if(fields.length!=2||!fields[0].matches("\\d+")||!fields[1].startsWith(root)||!fields[1].endsWith("/cache"))continue;
            String pkg=fields[1].substring(root.length(),fields[1].length()-6);
            App app=index.get(pkg);
            if(app==null)continue;
            long bytes=Long.parseLong(fields[0])*1024;
            if(external)app.external=bytes;else app.internal=bytes;
        }
        if(output.contains("Permission denied"))issue+="\nHay carpetas sin permiso de lectura.";
    }
    static CacheAudit read(AdbClient client,String user,Set<String> packages)throws Exception{
        CacheAudit audit=new CacheAudit(user,client.shell(IDENTITY,5000));
        Map<String,App> index=new TreeMap<>();
        for(String pkg:packages)if(valid(pkg))index.put(pkg,new App(pkg));
        try{
            JSONArray names=null,sizes=null;
            for(String line:client.shell("dumpsys diskstats",15000).split("\\r?\\n")){
                if(line.startsWith("Package Names: "))names=new JSONArray(line.substring(15));
                if(line.startsWith("Cache Sizes: "))sizes=new JSONArray(line.substring(13));
            }
            if(!user.equals("0")||names==null||sizes==null||names.length()!=sizes.length())throw new IOException();
            for(int i=0;i<names.length();i++){
                App app=index.get(names.optString(i));
                if(app!=null)app.reported=sizes.optLong(i,-1);
            }
        }catch(Exception missing){audit.issue="Android no ofrece un desglose fiable para este perfil.";}
        audit.sizes(client,index,false);
        audit.sizes(client,index,true);
        for(App app:index.values())if(app.rank()>0)audit.apps.add(app);
        audit.apps.sort((a,b)->Long.compare(b.rank(),a.rank()));
        audit.idle=idle(client.shell(SESSIONS,20000));
        if(audit.idle){
            String output=client.shell("find /data/local/tmp"+OLD+"-name 'adb-manager-*' -exec du -k {} \\;",15000);
            for(String line:output.split("\\r?\\n")){
                String[] fields=line.split("\\s+",2);
                if(fields.length!=2||!fields[0].matches("\\d+")||!fields[1].startsWith(TMP))continue;
                String name=fields[1].substring(TMP.length());
                if(safeTemp(name))audit.temporary.put(name,Long.parseLong(fields[0])*1024);
            }
        }
        return audit;
    }
    boolean verified(){return boot.matches("[a-fA-F0-9-]{36}");}
    private String binding(){
        return "[ \"$(am get-current-user)\" = "+user+" ] && [ \"$(cat /proc/sys/kernel/random/boot_id)\" = "+boot+" ]";
    }
    String clearCache(String pkg,boolean external){
        if(!verified())throw new IllegalStateException();
        String d=path(pkg,external);
        return binding()+" && "+guard(d)+" && cd "+d+" && [ \"$(pwd -P)\" = "+d+" ] && "+
            "find . -xdev -type f ! -iname '*.db' ! -iname '*.sqlite*' ! -iname '*.apk' ! -iname '*.zip' "+
            "! -iname '*.xml' ! -iname '*.json' ! -ipath '*repo*' ! -ipath '*extension*' ! -ipath '*plugin*' ! -ipath '*account*' ! -ipath '*session*' ! -ipath '*config*' ! -ipath '*shared_prefs*' ! -ipath '*database*' ! -ipath '*download*' -delete";
    }
    private long measured(AdbClient client,Collection<String> targets){
        long total=0;
        try{
            for(String target:targets){
                String out=client.shell("du -sk "+target,12000);
                String[] parts=out.split("\\s+",2);
                if(parts.length!=2||!parts[1].equals(target)||!parts[0].matches("[0-9]+"))return -1;
                total+=Long.parseLong(parts[0])*1024;
            }
        }catch(Exception e){return -1;}
        return total;
    }
    private long free(AdbClient client)throws Exception{
        String value=client.shell("df -k /data | tail -1",8000);
        String[] f=value.split("\\s+");
        return f.length>=5&&f[3].matches("\\d+")?Long.parseLong(f[3])*1024:-1;
    }
    String clean(AdbClient client,Set<String> selected,boolean internal,boolean external,Set<String> temps)throws Exception{
        if(!verified()||!boot.equals(client.shell(IDENTITY,5000))||!user.equals(client.shell("am get-current-user",5000)))
            throw new IOException("Cambió el equipo o el perfil. Repite la auditoría.");
        Map<String,String> jobs=new LinkedHashMap<>();
        List<String> folders=new ArrayList<>();
        for(App app:apps)if(selected.contains(app.pkg)){
            if(internal&&app.internal>0)folders.add(path(app.pkg,false));
            if(external&&app.external>0)folders.add(path(app.pkg,true));
            if(internal&&app.internal>0)jobs.put(app.pkg+" · interna",clearCache(app.pkg,false));
            if(external&&app.external>0)jobs.put(app.pkg+" · externa",clearCache(app.pkg,true));
        }
        StringBuilder report=new StringBuilder();
        long cacheBefore=measured(client,folders),removedTmp=0;
        long before=free(client);
        int completed=0;
        for(String name:temporary.keySet())if(temps.contains(name)&&safeTemp(name)){
            String file=TMP+name;
            jobs.put(name,binding()+" && [ -f "+file+" ] && [ ! -L "+file+" ] && "+
                "[ \"$(find "+file+OLD+"-print)\" = "+file+" ] && du -k "+file+" && rm "+file);
        }
        for(Map.Entry<String,String> job:jobs.entrySet()){
            try{
                if(safeTemp(job.getKey())&&!idle(client.shell(SESSIONS,20000))){
                    report.append("\nInstalación activa o no verificable · ").append(job.getKey());continue;
                }
                String result=client.shell(job.getValue()+" && echo NEXO_OK",45000);
                if(safeTemp(job.getKey())&&result.endsWith("\nNEXO_OK")){
                    removedTmp+=Long.parseLong(result.split("\\s+",2)[0])*1024;
                    completed++;
                }else if(result.equals("NEXO_OK"))completed++;
                else report.append("\n").append(job.getKey()).append(" · ").append(result.isEmpty()?"Sin permiso o ruta modificada":result.substring(0,Math.min(150,result.length())));
            }catch(Exception e){report.append("\n").append(job.getKey()).append(" · ").append(e.getMessage());}
        }
        long after=-1;
        try{after=free(client);}catch(Exception ignored){}
        String delta=after<0||before<0?"Espacio no verificable":String.format(Locale.getDefault(),"Cambio neto libre en /data: %+,d bytes",after-before);
        long cacheAfter=measured(client,folders);
        String measured=cacheAfter<0||cacheBefore<0?"No se pudo medir la selección":
            String.format(Locale.getDefault(),"Reducción en cachés: %,d bytes",cacheBefore-cacheAfter);
        return measured+"\nTemporales retirados: "+removedTmp+" bytes\n"+delta+"\nIncluye actividad simultánea del equipo.\nOperaciones completadas: "+completed+" de "+jobs.size()+report;
    }
}
