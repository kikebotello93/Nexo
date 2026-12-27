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
        if(prefs.contains("host"))saved.add(prefs.getString("host","")+":"+prefs.getString("port","5555"));
        saved.removeIf(key->!key.matches("[0-9.]+:[0-9]{1,5}"));
    }
    List<String> addresses(){return new ArrayList<>(saved);}
    String label(String key){return AdbIdentity.label(prefs.getString("model."+key,""),key);}
    String icon(String key){return prefs.getString("icon."+key,"plug");}
    boolean connected(String key){return online.contains(key);}
    void track(String key,AdbClient client){
        client.onConnected(()->ui.post(()->{
            if(threads.isShutdown()||sessions.containsKey(key))return;
            sessions.put(key,client);
            if(saved.add(key))prefs.edit().putStringSet("tvList",new TreeSet<>(saved)).apply();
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
                watch.listen((model,features)->ui.post(()->{
                    if(watches.get(key)!=watch)return;
                    online.add(key);
                    prefs.edit().putString("model."+key,model)
                        .putString("icon."+key,AdbIdentity.icon(model,features)).apply();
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
