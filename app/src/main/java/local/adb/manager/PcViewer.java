package local.adb.manager;

import android.app.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.*;
import javax.net.ssl.SSLSocket;

// One request, one bounded reply and a UI acknowledgement before the next request.
final class PcViewer implements Application.ActivityLifecycleCallbacks {
    private final Activity a;
    private final BridgeLink link;
    private final String ip,ticket;
    private final int port;
    private final BridgeSocket socket;
    private RustStyleInputView controls;
    private Dialog dialog;
    private PictureView screen;
    private volatile boolean closed;
    private Thread reader;
    private String[] monitors;
    private String preferred;
    private AlertDialog quality;
    PcViewer(Activity a,BridgeLink link,String id,String ip,int port,String ticket){
        this.a=a;this.link=link;this.ip=ip;this.port=port;this.ticket=ticket;
        socket=new BridgeSocket(id);
    }
    private Spinner choices(LinearLayout parent,String... options){
        Spinner s=new Spinner(a);
        s.setAdapter(new ArrayAdapter<>(a,android.R.layout.simple_spinner_dropdown_item,options));
        parent.addView(s);return s;
    }
    void choose(String[] names,String preferred,boolean settings){
        this.monitors=names;this.preferred=preferred;
        android.content.SharedPreferences prefs=a.getSharedPreferences("viewer196",Activity.MODE_PRIVATE);
        int index=Arrays.asList(names).indexOf(prefs.getString("screen",preferred));
        if(index<0)index=Math.max(0,Arrays.asList(names).indexOf(preferred));
        int h=prefs.getInt("height",720),fps=prefs.getInt("rate",15);
        if(!settings){start(names[index],h,fps);return;}
        LinearLayout box=new LinearLayout(a);box.setOrientation(LinearLayout.VERTICAL);
        int p=Style.dp(a,16);box.setPadding(p,0,p,0);
        Spinner monitor=choices(box,names);
        monitor.setSelection(index);
        Spinner resolution=choices(box,"720p · menor consumo","1080p · más detalle");
        Spinner rate=choices(box,"15 fps","30 fps");
        resolution.setSelection(h==1080?1:0);rate.setSelection(fps==30?1:0);
        quality=new AlertDialog.Builder(a).setTitle("Ver pantalla PC · "+link.name()).setView(box)
            .setNeutralButton(dialog==null?null:"Ajustar",(d,i)->controls.fit())
            .setNegativeButton("Cancelar",null).setPositiveButton(dialog==null?"Ver pantalla":"Aplicar",(d,i)->{
                String selected=(String)monitor.getSelectedItem();
                int height=resolution.getSelectedItemPosition()==0?720:1080;
                int limit=rate.getSelectedItemPosition()==0?15:30;
                prefs.edit().putString("screen",selected).putInt("height",height).putInt("rate",limit).apply();
                if(!link.ready())return;
                if(dialog==null){start(selected,height,limit);return;}
                finish();
                a.getWindow().getDecorView().postDelayed(()->{
                    if(!a.isFinishing()&&!a.isDestroyed()&&link.devicesFocused()&&link.ready())link.viewer();
                },400);
            }).show();
    }
    private void start(String monitor,int height,int fps){
        dialog=new Dialog(a,android.R.style.Theme_Material_NoActionBar){
            @Override protected void onStop(){shutdown();super.onStop();}

        };
        controls=new RustStyleInputView(a,link,dialog::dismiss);
        screen=new PictureView();
        controls.showVideo(screen,monitor,()->choose(monitors,preferred,true));
        dialog.setContentView(controls);
        a.getApplication().registerActivityLifecycleCallbacks(this);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.setOnDismissListener(d->shutdown());
        dialog.show();
        dialog.getWindow().setLayout(-1,-1);
        reader=new Thread(()->receive(monitor,height,fps),"PC-LAN");
        reader.start();
    }
    @Override public void onActivityStopped(Activity activity){
        if(activity==a&&!activity.isChangingConfigurations())finish();
    }
    @Override public void onActivityDestroyed(Activity activity){if(activity==a)finish();}
    @Override public void onActivityCreated(Activity activity,Bundle bundle){}
    @Override public void onActivityStarted(Activity activity){}
    @Override public void onActivityResumed(Activity activity){}
    @Override public void onActivityPaused(Activity activity){}
    @Override public void onActivitySaveInstanceState(Activity activity,Bundle bundle){}
    private void finish(){
        shutdown();
        if(dialog.isShowing())dialog.dismiss();
    }
    private void shutdown(){
        if(closed)return;
        closed=true;
        if(quality!=null)quality.dismiss();
        a.getApplication().unregisterActivityLifecycleCallbacks(this);
        controls.endVideo();
        if(reader!=null)reader.interrupt();
        socket.close();
        screen.image=null;
        controls.setVideoArea(null);
    }
    private void receive(String monitor,int height,int fps){
        String reason="Visor cerrado · comprueba la LAN, el monitor y el permiso del PC";
        try{
            if(!PhoneFiles.lan(ip)||closed)return;
            try(SSLSocket tls=socket.openTls(ip,port,false)){
                tls.setSoTimeout(5000);
                DataInputStream in=new DataInputStream(new BufferedInputStream(tls.getInputStream(),65536));
                DataOutputStream out=new DataOutputStream(tls.getOutputStream());
                out.writeBytes("GET /live HTTP/1.1\r\nHost: "+ip+"\r\nConnection: Upgrade\r\nUpgrade: adbkike-live-v1\r\n"+
                    "X-Session: "+ticket+"\r\nX-Monitor: "+BridgeSocket.b64(monitor.getBytes(StandardCharsets.UTF_8))+
                    "\r\nX-Height: "+height+"\r\nX-Fps: "+fps+"\r\n\r\n");
                out.flush();
                String reply=FileApi.line(in);
                if(reply.startsWith("HTTP/1.1 409 "))reason="PC ocupado · hay una captura, grabación o visor activo";
                if(reply.startsWith("HTTP/1.1 403 "))reason="Acceso denegado · revisa permiso, sesión y LAN privada";
                if(reply.startsWith("HTTP/1.1 422 "))reason="Monitor no disponible · vuelve a conectar";
                if(!reply.startsWith("HTTP/1.1 101 ")||!FileApi.line(in).isEmpty())throw new IOException();
                byte[] bytes=new byte[LiveFrame.MAX];
                BitmapFactory.Options opt=new BitmapFactory.Options();
                opt.inMutable=true;opt.inPreferredConfig=Bitmap.Config.RGB_565;
                Bitmap[] back=new Bitmap[1];
                while(!closed){
                    out.writeByte(1);out.flush();
                    int size=LiveFrame.size(in.readInt()),x=in.readInt(),y=in.readInt();
                    Bitmap decoded=null;
                    if(size>0){
                        in.readFully(bytes,0,size);
                        opt.inJustDecodeBounds=true;opt.inBitmap=null;
                        BitmapFactory.decodeByteArray(bytes,0,size,opt);
                        LiveFrame.dimensions(opt.outWidth,opt.outHeight,height);
                        opt.inJustDecodeBounds=false;opt.inBitmap=back[0];
                        decoded=BitmapFactory.decodeByteArray(bytes,0,size,opt);
                        if(decoded==null)throw new IOException();
                    }
                    Bitmap frame=decoded;
                    CountDownLatch displayed=new CountDownLatch(1);
                    a.runOnUiThread(()->{
                        if(!closed){
                            if(frame!=null){back[0]=screen.image;screen.image=frame;}
                            if(frame!=null||x!=screen.px||y!=screen.py){
                                screen.px=x;screen.py=y;screen.invalidate();
                            }
                        }
                        displayed.countDown();
                    });
                    if(!displayed.await(4,TimeUnit.SECONDS))throw new IOException();
                }
            }
        }catch(Exception error){
            String message=reason;
            a.runOnUiThread(()->{
                if(!closed){dialog.dismiss();Toast.makeText(a,message,Toast.LENGTH_LONG).show();}
            });
        }finally{socket.close();}
    }
    private final class PictureView extends View {
        Bitmap image;
        int px=-1,py=-1;
        final RectF area=new RectF();
        final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG|Paint.ANTI_ALIAS_FLAG);
        PictureView(){super(a);setLayerType(LAYER_TYPE_SOFTWARE,null);}
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
            super.onSizeChanged(w,h,oldW,oldH);
            controls.setVideoArea(null);
            invalidate();
        }
        protected void onDraw(Canvas canvas){
            if(image==null){
                paint.setColor(Style.ACCENT);paint.setTextSize(Style.dp(a,15));
                canvas.drawText("Conectando…",24,getHeight()/2f,paint);return;
            }
            controls.imageBounds(area,image.getWidth(),image.getHeight());
            float x=area.left,y=area.top;
            canvas.drawBitmap(image,null,area,paint);
            if(px>=0&&py>=0){
                float cx=x+area.width()*px/65535f,cy=y+area.height()*py/65535f;
                paint.setColor(Color.BLACK);canvas.drawCircle(cx,cy,Style.dp(a,6),paint);
                paint.setColor(Style.ACCENT);canvas.drawCircle(cx,cy,Style.dp(a,4),paint);
            }
        }
    }
}
