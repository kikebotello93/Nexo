package local.adb.manager;

import android.app.*;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import javax.net.ssl.SSLSocket;
import org.json.*;

public final class PhoneReceiver extends Service implements TransferIO.Progress {
    static volatile boolean running;
    static volatile String status="Apagado";
    private volatile boolean stopped;
    private volatile BridgeSocket socket;
    private String pin,ip;
    private int port;
    private File folder;
    private static final String CHANNEL="receiver195";
    static String state(){return running?"on":"off";}
    static void off(Context c){c.stopService(new Intent(c,PhoneReceiver.class));}
    static File root(Context c){
        boolean shared=Build.VERSION.SDK_INT>=30&&Environment.isExternalStorageManager();
        File base=shared?new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),"Herramientas ADB"):
            c.getExternalFilesDir(null);
        if(base==null)base=c.getFilesDir();
        return new File(base,"Intercambio");
    }
    static String debug(Context c){
        return "USB "+setting(c,Settings.Global.ADB_ENABLED)+" · Wi-Fi "+setting(c,"adb_wifi_enabled");
    }
    private static String setting(Context c,String key){
        try{return Settings.Global.getInt(c.getContentResolver(),key)==1?"activa":"apagada";}
        catch(Exception e){return "consultar en Ajustes";}
    }
    public IBinder onBind(Intent i){return null;}
    private Notification notice(){
        PendingIntent turnOff=PendingIntent.getService(this,195,new Intent(this,PhoneReceiver.class).setAction("off"),PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("ADBkike · Receptor activo").setContentText(status+" · Solo PC vinculado")
            .setOngoing(true).addAction(new Notification.Action.Builder(null,"Apagar",turnOff).build()).build();
    }
    public int onStartCommand(Intent intent,int flags,int startId){
        if(intent==null||"off".equals(intent.getAction())){stopSelf();return START_NOT_STICKY;}
        if(running)return START_NOT_STICKY;
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,"Acceso desde PC",NotificationManager.IMPORTANCE_LOW));
        status="Conectando";
        startForeground(195,notice());
        SharedPreferences p=getSharedPreferences("bridge191",MODE_PRIVATE);
        pin=p.getString("id","");ip=p.getString("ip","");port=p.getInt("port",41791);
        folder=root(this);
        if(!nm.areNotificationsEnabled()||nm.getNotificationChannel(CHANNEL).getImportance()==0||pin.isEmpty()){
            stopSelf();return START_NOT_STICKY;
        }
        running=true;
        new Thread(()->{
            try{
                if(!PhoneFiles.lan(ip))throw new IOException();
                BridgeSocket s=socket=new BridgeSocket(pin);
                check();
                try(SSLSocket tls=s.openTls(ip,port,false)){
                    DataInputStream input=new DataInputStream(new BufferedInputStream(tls.getInputStream(),65536));
                    DataOutputStream output=new DataOutputStream(tls.getOutputStream());
                    output.writeBytes("GET /receiver HTTP/1.1\r\nHost: "+ip+"\r\nConnection: Upgrade\r\nUpgrade: adbkike-receiver-v1\r\n\r\n");
                    output.flush();
                    if(!FileApi.line(input).startsWith("HTTP/1.1 101 ")||!"Connection: Upgrade".equals(FileApi.line(input))
                        ||!"Upgrade: adbkike-receiver-v1".equals(FileApi.line(input))||!FileApi.line(input).isEmpty())throw new IOException();
                    tls.setSoTimeout(12000);
                    check();status="Encendido";nm.notify(195,notice());
                    while(!stopped){
                        int n=input.readInt();
                        if(n<1||n>4096)throw new IOException();
                        byte[] data=new byte[n];input.readFully(data);check();
                        JSONObject req=new JSONObject(new String(data,StandardCharsets.UTF_8));
                        if(req.getInt("v")!=1)throw new IOException();
                        handle(req,input,output);
                    }
                }
            }catch(Exception ignored){
                if(!stopped)stopSelf();
            }finally{if(socket!=null)socket.close();}
        },"Receiver195").start();
        return START_NOT_STICKY;
    }
    public void onDestroy(){
        stopped=true;running=false;status="Apagado";
        if(socket!=null)socket.close();
        stopForeground(STOP_FOREGROUND_REMOVE);
        if(pin!=null&&!pin.isEmpty())new Thread(()->{
            try(BridgeSocket s=new BridgeSocket(pin)){
                if(!PhoneFiles.lan(ip)||running)return;
                s.connect(ip,port,false);
                if(!running&&s.exchange("session.open","receiver","off"))s.exchange("session.close");
            }catch(Exception ignored){}
        },"ReceiverOff").start();
        super.onDestroy();
    }
    public void check()throws IOException{if(stopped)throw new InterruptedIOException();}
    public void update(long bytes,long total){}
    private void reply(DataOutputStream out,JSONObject obj)throws Exception{
        byte[] bytes=obj.toString().getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);out.write(bytes);out.flush();
    }
    private void handle(JSONObject q,DataInputStream in,DataOutputStream out)throws Exception{
        JSONObject ok=new JSONObject().put("ok",true);
        boolean streaming=false;
        try{
            String op=q.getString("op");
            if("ping".equals(op)){reply(out,ok);return;}
            if("info".equals(op)){
                reply(out,ok.put("info",Build.MODEL+" · Android "+Build.VERSION.RELEASE+" · "+
                    getSystemService(BatteryManager.class).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)+
                    "% · "+new StatFs(Environment.getExternalStorageDirectory().getPath()).getAvailableBytes()/1048576+
                    " MiB libres · "+debug(this)+"\n"+folder));return;
            }
            if(!folder.equals(folder.getCanonicalFile())||!folder.isDirectory()&&!folder.mkdirs())throw new IOException();
            if("list".equals(op)){
                JSONArray files=new JSONArray();
                File[] list=folder.listFiles();
                if(list==null)throw new IOException();
                for(File f:list){
                    if(files.length()>=1000)throw new IOException();
                    if(f.isFile())try{files.put(PhoneFiles.resolve(folder,f.getName()).getName());}catch(IOException ignored){}
                }
                reply(out,ok.put("files",files));return;
            }
            String name=q.getString("name");
            File f=PhoneFiles.resolve(folder,name);
            if("get".equals(op)){
                try(FileInputStream src=new FileInputStream(f)){
                    long size=src.getChannel().size();
                    streaming=true;reply(out,ok.put("size",size));
                    TransferIO.pump(src,out,0,size,this);
                }
            }else if("put".equals(op)){
                boolean replace=q.getBoolean("replace");
                long n=q.getLong("size");
                if(n<0||n>folder.getUsableSpace()||f.exists()&&!replace)throw new IOException();
                File tmp=File.createTempFile(".adbkike-",".part",folder);
                try{
                    streaming=true;reply(out,ok);
                    try(FileOutputStream dest=new FileOutputStream(tmp)){TransferIO.pump(in,dest,0,n,this);}
                    streaming=false;check();
                    File target=PhoneFiles.resolve(folder,name);
                    if(replace)Files.move(tmp.toPath(),target.toPath(),StandardCopyOption.REPLACE_EXISTING);
                    else Files.move(tmp.toPath(),target.toPath());
                    reply(out,ok);
                }finally{tmp.delete();}
            }else if("delete".equals(op)&&f.delete())reply(out,ok);
            else throw new IOException();
        }catch(Exception e){
            if(streaming)throw e;
            reply(out,new JSONObject().put("ok",false));
        }
    }
}
