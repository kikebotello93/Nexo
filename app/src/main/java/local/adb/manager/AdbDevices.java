package local.adb.manager;

import android.content.SharedPreferences;
import android.os.Handler;
import java.util.*;
import java.util.concurrent.*;

// All endpoint state belongs to the UI thread. A new watch invalidates late replies by identity.
final class AdbDevices {
    private final SharedPreferences prefs;
    private final Handler ui;
    private final Runnable changed;
    private final ExecutorService threads=Executors.newCachedThreadPool();
    private final Map<String,AdbClient> sessions=new LinkedHashMap<>();
    private final Map<String,AdbClient.Watch> watches=new HashMap<>();
    private final Set<String> online=new HashSet<>();
    private final Set<String> saved;
    private boolean foreground;

    AdbDevices(SharedPreferences prefs,Handler ui,Runnable changed){
        this.prefs=prefs;this.ui=ui;this.changed=changed;
        saved=new TreeSet<>(prefs.getStringSet("tvList",Collections.emptySet()));
        if(!prefs.contains("tvList")&&prefs.contains("host"))saved.add(prefs.getString("host","")+":"+prefs.getString("port","5555"));
        saved.removeIf(key->!key.matches("[0-9.]+:[0-9]{1,5}"));
    }
    List<String> addresses(){return new ArrayList<>(saved);}
    private String id(String key){return prefs.getString("device."+key,key);}
    private String field(String key,String name){return prefs.getString(name+"."+id(key),"");}
    String alias(String key){return field(key,"alias");}
    String label(String key){return alias(key).isEmpty()?AdbIdentity.label(field(key,"model"),key):alias(key);}
    String icon(String key){return prefs.getString("icon."+id(key),"plug");}
    String details(String key){
        Set<String> info=new LinkedHashSet<>();
        info.add((field(key,"brand")+" "+field(key,"model")).trim());
        info.add(field(key,"name"));
        String version=field(key,"version");
        if(!version.isEmpty())info.add("Android "+version);
        info.remove("");info.remove(label(key));
        return String.join(" · ",info);
    }
    String match(String service){
        for(String key:saved){
            String serial=field(key,"serial");
            if(!serial.isEmpty()&&(serial.equals(service)||service.startsWith("adb-"+serial+"-")))return key;
        }
        return null;
    }
    private static final String[] FIELDS={"model","icon","serial","brand","name","version","alias"};
    void remove(String key){
        mismatched.remove(key);
        saved.remove(key);
        SharedPreferences.Editor e=prefs.edit().remove("device."+key);
        for(String name:FIELDS)e.remove(name+"."+id(key));
        if(key.equals(prefs.getString("host","")+":"+prefs.getString("port","5555")))e.remove("host").remove("port");
        e.putStringSet("tvList",new TreeSet<>(saved)).apply();
        disconnect(key);
    }
    void save(String old,String key,String alias){
        String uid=id(old);
        SharedPreferences.Editor e=prefs.edit().remove("device."+old);
        if(uid.equals(old)){
            uid=UUID.randomUUID().toString();
            for(String name:FIELDS){
                String value=field(old,name);
                if(!value.isEmpty())e.putString(name+"."+uid,value);
                e.remove(name+"."+old);
            }
        }
        if(!old.equals(key))mismatched.remove(old);
        saved.remove(old);saved.add(key);
        e.putString("device."+key,uid).putString("alias."+uid,alias)
            .putStringSet("tvList",new TreeSet<>(saved)).apply();
        if(!old.equals(key))disconnect(old);else changed.run();
    }
    private final Set<String> mismatched=new HashSet<>();
    boolean conflict(String key){return mismatched.contains(key);}
    boolean connected(String key){return online.contains(key);}
    void track(String key,AdbClient client){
        client.onConnected(()->ui.post(()->{
            if(threads.isShutdown()||sessions.containsKey(key))return;
            sessions.put(key,client);
            if(id(key).equals(key))save(key,key,alias(key));
            if(foreground){online.add(key);start(key);}
            changed.run();
        }));
    }
    private void start(String key){
        if(watches.containsKey(key))return;
        AdbClient.Watch watch=sessions.get(key).new Watch();
        watches.put(key,watch);
        threads.execute(()->{
            try{
                watch.listen(fields->ui.post(()->{
                    if(watches.get(key)!=watch)return;
                    online.add(key);
                    String serial=fields[2];
                    String old=match(serial);
                    if(!serial.isEmpty()&&!field(key,"serial").isEmpty()&&!serial.equals(field(key,"serial"))){
                        mismatched.add(key);
                        disconnect(key);
                        return;
                    }
                    if(!serial.isEmpty())mismatched.remove(key);
                    if(old!=null&&!old.equals(key)){
                        String alias=alias(old).isEmpty()?alias(key):alias(old);
                        String temporary=id(key);
                        save(old,key,alias);
                        SharedPreferences.Editor cleanup=prefs.edit();
                        for(String name:FIELDS)cleanup.remove(name+"."+temporary);
                        cleanup.apply();
                    }
                    fields[1]=AdbIdentity.icon(fields[0],fields[1]);
                    SharedPreferences.Editor e=prefs.edit();
                    for(int i=0;i<6;i++)if(!fields[i].isEmpty())e.putString(FIELDS[i]+"."+id(key),fields[i]);
                    e.apply();
                    changed.run();
                }));
            }catch(Exception lost){/* EOF and a silent Wi-Fi timeout both end this watch. */}
            finally{ui.post(()->{if(watches.get(key)==watch)disconnect(key);});}
        });
    }
    void disconnect(String key){
        AdbClient.Watch old=watches.remove(key);
        if(old!=null)old.close();
        sessions.remove(key);online.remove(key);changed.run();
    }
    void resume(){
        foreground=true;
        for(String key:sessions.keySet())start(key);
    }
    void pause(){
        foreground=false;
        for(AdbClient.Watch watch:watches.values())watch.close();
        watches.clear();online.clear();
    }
    void close(){pause();sessions.clear();threads.shutdownNow();}
}
