package local.adb.manager;

import android.app.*;
import android.content.*;
import android.net.nsd.*;
import android.os.*;
import android.text.InputType;
import android.widget.*;
import java.net.*;
import java.util.concurrent.*;

final class BridgeLink {
    private final Activity activity;
    private final SharedPreferences prefs;
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final TextView status;
    private final NsdManager nsd;
    private NsdManager.DiscoveryListener discovery;
    private BridgeSocket socket;
    private volatile int generation;
    private boolean closed, online, resolving;
    private String id,ip;
    private int port;
    private ScheduledFuture<?> task;
    private RustStyleInputView controller;
    private boolean input,clipboard;
    private String pcName="PC";
    private int filePort,mediaPort;
    private String liveTicket,preferred;
    private String[] monitors;
    boolean devicesFocused(){return activity.hasWindowFocus()&&controller==null;}
    void viewer(){viewer(false);}
    void viewer(boolean settings){
        if(!ready()||liveTicket==null||monitors==null||monitors.length==0){
            Toast.makeText(activity,"Autoriza Ver pantalla PC en Capturas y grabaciones de Bridge y reconecta desde Vínculo.",Toast.LENGTH_LONG).show();
            return;
        }
        new PcViewer(activity,this,id,ip,port,liveTicket).choose(monitors,preferred,settings);
    }
    FileApi media(){
        if(!online||mediaPort<=0||mediaPort>65535)return null;
        return new FileApi(id,ip,mediaPort,pcName);
    }
    void capture(String type,java.util.function.Consumer<org.json.JSONObject> callback,Object... fields){
        int g=generation;
        BridgeSocket current=socket;
        if(media()==null){callback.accept(null);return;}
        worker.execute(()->{
            try{
                if(g!=generation||!current.exchange(type,fields))throw new java.io.IOException();
                org.json.JSONObject reply=current.response;
                ui.post(()->callback.accept(g==generation?reply:null));
            }catch(Exception failure){
                ui.post(()->callback.accept(null));
            }
        });
    }
    FileApi files(){
        if(!online || filePort<=0 || filePort>65535)return null;
        return new FileApi(id,ip,filePort,pcName);
    }
    private volatile int epoch;
    private final java.util.concurrent.atomic.AtomicInteger pending=new java.util.concurrent.atomic.AtomicInteger();

    Runnable changed;
    private boolean manual;
    boolean connected(){return online;}
    boolean paired(){return !id.isEmpty();}
    void reconnect(){
        if(id.isEmpty()){prompt(true);return;}
        start(id,ip,port,"");
    }
    void disconnect(){
        manual=true;resumeLink=false;
        stop();
        PhoneReceiver.off(activity);
        show("Desconectado");
    }
    String name(){return prefs.getString("alias."+id,pcName);}
    String address(){return paired()?ip+":"+port:"";}
    void edit(String alias,String host,int number){
        if(!paired()||!local(host))return;
        boolean moved=!ip.equals(host)||port!=number;
        ip=host;port=number;
        prefs.edit().putString("alias."+id,alias).putString("ip",ip).putInt("port",port).apply();
        if(moved)reconnect();else show(online?"Disponible":"Guardado");
    }
    void search(){
        if(!paired()){reconnect();return;}
        start(id,ip,port,"");
        discover(generation);
    }
    boolean supportsClipboard(){return clipboard;}
    boolean ready(){return online && input;}
    void attach(RustStyleInputView view){controller=view;}
    void detach(RustStyleInputView view){if(controller==view)controller=null;}

    void send(String type,Object... fields) {
        if(!ready())return;
        int g=generation;
        BridgeSocket s=socket;
        if(type.equals("input.releaseAll")) epoch++;
        else if(pending.get()>32) {
            stop(); show("Sesión cerrada por congestión"); return;
        }
        int batch=epoch;
        boolean release=type.equals("input.releaseAll");
        boolean probe=type.equals("pointer.move") && fields.length==6 && "probe".equals(fields[4]);
        long start=SystemClock.elapsedRealtimeNanos();
        pending.incrementAndGet();
        worker.execute(()->{
            try {
                if(g!=generation || (!release && batch!=epoch))return;
                if(!s.exchange(type,fields))throw new java.io.IOException();
                String result=s.response.optString("text","");
                boolean error=!s.response.isNull("error");
                s.response=null;
                double elapsed=(SystemClock.elapsedRealtimeNanos()-start)/1e6;
                ui.post(()->{
                    if(g==generation && batch==epoch && controller!=null)
                        controller.ack(probe?"probe":type,error,result,elapsed);
                });
            } catch(Exception e) {
                s.close();
                ui.post(()->{if(g==generation)start(id,ip,port,"");});
            } finally { pending.decrementAndGet(); }
        });
    }

    BridgeLink(Activity activity,LinearLayout parent) {
        this.activity=activity;
        prefs=activity.getSharedPreferences("bridge191",Context.MODE_PRIVATE);
        nsd=activity.getSystemService(NsdManager.class);
        id=prefs.getString("id","");
        ip=prefs.getString("ip","");
        port=prefs.getInt("port",41791);
        status=new TextView(activity);
        status.setPadding(20,12,20,12);
        parent.addView(status);
        button(parent,"Añadir móvil al PC · Pegar código",()->prompt(true));
        button(parent,"Buscar PC",this::search);
        button(parent,"Reconectar · IP y puerto",()->prompt(false));
        button(parent,"Desconectar",this::disconnect);
        button(parent,"Olvidar PC",this::forget);
        if(id.isEmpty()) show("Sin vincular");
        else start(id,ip,port,"");
    }
    void forget(){
        new AlertDialog.Builder(activity)
            .setMessage("¿Olvidar esta identidad y borrar la clave del móvil? Para revocar el acceso en Windows, usa Revocar en la bandeja.")
            .setPositiveButton("Olvidar",(d,i)->{
                stop();
                PhoneReceiver.off(activity);
                prefs.edit().clear().apply();
                id=ip="";pcName="PC";
                worker.execute(()->{
                    try { BridgeSocket.keys().deleteEntry(BridgeSocket.KEY); }
                    catch(Exception e) { ui.post(()->show("Error al borrar la clave local")); }
                });
                show("Sin vincular");
            }).setNegativeButton("Cancelar",null).show();
    }

    private void button(LinearLayout box,String label,Runnable run) {
        Button b=new Button(activity);
        Style.button(activity,b);
        b.setText(label);
        b.setOnClickListener(v->run.run());
        box.addView(b);
    }
    private void show(String state) {
        if(changed!=null)changed.run();
        status.setText("Windows · "+(id.isEmpty()?"":"Vinculado · "+id.substring(0,12)+"\n"+ip+":"+port+" · ")+state);
    }
    private void prompt(boolean pair) {
        if(!pair && id.isEmpty()){show("Primero pega el código del PC");return;}
        EditText field=new EditText(activity);
        field.setSingleLine();
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS |
            (pair?InputType.TYPE_TEXT_VARIATION_PASSWORD:0));
        if(!pair)field.setText(ip+":"+port);
        field.setHint(pair?"ADB1:…":"192.168.1.10:41791");
        new AlertDialog.Builder(activity).setTitle(pair?"Código de Añadir móvil":"Dirección del PC vinculado")
            .setView(field).setNegativeButton("Cancelar",null)
            .setPositiveButton(pair?"Vincular":"Reconectar",(d,i)->{
                try {
                    String value=field.getText().toString().trim();
                    String[] a=value.split(":",-1);
                    if(pair) {
                        if(a.length!=6 || !a[0].equals("ADB1") || !a[1].matches("[A-F0-9]{64}") ||
                            !a[5].matches("[A-F0-9]{48}") || Long.parseLong(a[4])<=System.currentTimeMillis()/1000)
                            throw new IllegalArgumentException();
                        if(!id.isEmpty() && !id.equals(a[1])) {show("Identidad distinta. Olvida primero el PC anterior.");return;}
                        start(a[1],a[3],Integer.parseInt(a[2]),a[5]);
                    } else if(a.length==2) start(id,a[0],Integer.parseInt(a[1]),"");
                    else throw new IllegalArgumentException();
                } catch(Exception e) { show("Datos inválidos o código caducado"); }
            }).show();
    }

    static boolean local(String address) {
        if(!address.matches("[0-9]{1,3}([.][0-9]{1,3}){3}"))return false;
        try {
            InetAddress a=InetAddress.getByName(address);
            return a.isSiteLocalAddress() || a.isLoopbackAddress();
        } catch(Exception e){return false;}
    }

    private void start(String pin,String addresses,int p,String token) {
        if(closed)return;
        if(p<1 || p>65535 || addresses.length()>512)throw new IllegalArgumentException();
        for(String a:addresses.split(",",-1)) if(!local(a))throw new IllegalArgumentException();
        stop();
        manual=false;
        show("Conectando…");
        int g=generation;
        if(token.isEmpty()&&addresses.equals(ip)&&p==port)probeLan(g);
        task=worker.schedule(()->connect(g,pin,addresses,p,token),0,TimeUnit.SECONDS);
    }

    private void connect(int g,String pin,String addresses,int p,String token) {
        for(String address:addresses.split(",")) {
            if(g!=generation)return;
            BridgeSocket s=new BridgeSocket(pin);
            try {
                s.connect(address,p,!token.isEmpty());
                if(g!=generation){s.close();return;}
                boolean ok=s.exchange("session.open","name",Build.MODEL,"token",token,
                    "capabilities",new org.json.JSONArray().put("input").put("clipboard").put("files").put("capture").put("recording").put("receiver").put("live"),"receiver",PhoneReceiver.state());
                int https=s.response.optInt("filePort",0);
                java.util.Set<String> caps=new java.util.HashSet<>();
                org.json.JSONArray list=s.response.optJSONArray("capabilities");
                if(list!=null)for(int i=0;i<list.length();i++)caps.add(list.getString(i));
                String ticket=s.response.optString("liveTicket","");
                String defaultScreen=s.response.optString("preferred","");
                org.json.JSONArray screens=s.response.optJSONArray("monitors");
                String[] names=new String[screens==null?0:screens.length()];
                for(int i=0;i<names.length;i++)names[i]=screens.getString(i);
                String alias=s.response.optString("name","PC");
                ui.post(()->{
                    if(g!=generation){s.close();return;}
                    if(!ok){s.close();stop();show("Rechazado/Revocado · vuelve a vincular");return;}
                    id=pin; ip=address; port=p;
                    prefs.edit().putString("id",id).putString("ip",ip).putInt("port",port).apply();
                    socket=s; online=true;
                    input=caps.contains("input"); clipboard=caps.contains("clipboard");
                    filePort=caps.contains("files")?https:0;
                    mediaPort=caps.contains("capture")&&caps.contains("recording")?https:0;
                    liveTicket=caps.contains("live")&&ticket.matches("[0-9a-f]{32}")?ticket:null;
                    preferred=defaultScreen;monitors=names;
                    pcName=alias;
                    show("Disponible · "+pcName+(input?"":" · actualiza Bridge"));
                    task=worker.scheduleWithFixedDelay(()->{
                        try { if(s.exchange("heartbeat","receiver",PhoneReceiver.state()))return; } catch(Exception ignored){}
                        s.close();
                        ui.post(()->{if(g==generation)start(id,ip,port,"");});
                    },2,2,TimeUnit.SECONDS);
                });
                return;
            } catch(Exception e) {
                s.close();
                if(s.changed&&!token.isEmpty()) {
                    ui.post(()->{if(g==generation){stop();show("Rechazado · identidad distinta. Requiere nueva vinculación");}});
                    return;
                }
            }
        }
        ui.post(()->{
            if(g!=generation)return;
            show("Sin respuesta");
            if(token.isEmpty()) {
                if(addresses.equals(ip)&&p==port){probeGeneration=-1;if(probe!=null)probe.close();discover(g);}
                task=worker.schedule(()->ui.post(()->{if(g==generation)start(id,ip,port,"");}),20,TimeUnit.SECONDS);
            }
        });
    }

    private int probeGeneration=-1;
    private PcDiscovery probe;
    PcDiscovery scan(java.util.function.Consumer<String> display){
        int g=generation;
        return new PcDiscovery((pcId,name,hosts,p)->{
            boolean known=paired()&&pcId.equalsIgnoreCase(id);
            String source=hosts.split(",")[0];
            display.accept("PC · "+name+" · "+source+":"+p+(known?" · Vinculado":" · Sin vincular"));
            if(known&&g==generation&&!online&&(!source.equals(ip)||port!=p||hosts.contains(",")||manual))
                start(id,hosts,p,"");
        });
    }
    private void probeLan(int g){
        if(g==probeGeneration||!paired())return;
        probeGeneration=g;
        probe=scan(ignored->{});
    }

    private void discover(int g) {
        probeLan(g);
        if(nsd==null||discovery!=null)return;
        discovery=new NsdManager.DiscoveryListener() {
            public void onDiscoveryStarted(String t){}
            public void onDiscoveryStopped(String t){}
            public void onStartDiscoveryFailed(String t,int code){}
            public void onStopDiscoveryFailed(String t,int code){}
            public void onServiceLost(NsdServiceInfo info){}
            public void onServiceFound(NsdServiceInfo info) {
                ui.post(()->{
                    if(g!=generation || resolving || !info.getServiceName().equalsIgnoreCase("ADB-"+id.substring(0,12)))return;
                    resolving=true;
                    try { nsd.resolveService(info,new NsdManager.ResolveListener() {
                        public void onResolveFailed(NsdServiceInfo s,int code){ui.post(()->resolving=false);}
                        public void onServiceResolved(NsdServiceInfo s) {
                            ui.post(()->{
                                resolving=false;
                                if(g!=generation || online || s.getHost()==null)return;
                                String host=s.getHost().getHostAddress();
                                if(local(host) && s.getPort()>0 && s.getPort()<=65535 && (!host.equals(ip)||port!=s.getPort()))
                                    start(id,host,s.getPort(),"");
                            });
                        }
                    }); } catch(RuntimeException ignored){resolving=false;}
                });
            }
        };
        try {nsd.discoverServices("_adbkike._tcp.",NsdManager.PROTOCOL_DNS_SD,discovery);}
        catch(RuntimeException ignored){discovery=null;}
    }

    private boolean resumeLink;
    void pause(){
        resumeLink=!manual&&(online||task!=null&&!id.isEmpty()&&!task.isCancelled());
        if(resumeLink){stop();show("En pausa");}
    }
    void resume(){
        if(resumeLink&&!id.isEmpty())start(id,ip,port,"");
        resumeLink=false;
    }
    private void stop() {
        if(controller!=null)controller.lost();
        generation++;
        if(probe!=null){probe.close();probe=null;}
        online=resolving=false;
        if(task!=null)task.cancel(false);
        task=null;
        if(discovery!=null)try {nsd.stopServiceDiscovery(discovery);} catch(RuntimeException ignored){}
        discovery=null;
        BridgeSocket current=socket;
        socket=null;
        boolean release=input;
        input=clipboard=false;
        liveTicket=null;monitors=null;
        filePort=mediaPort=0;
        if(current!=null)worker.execute(()->{
            if(release)try {current.exchange("input.releaseAll");} catch(Exception ignored){}
            try {current.exchange("session.close");} catch(Exception ignored){}
            current.close();
        });
    }
    void close() {closed=true;stop();worker.shutdown();}
}

