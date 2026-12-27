package local.adb.manager;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.View;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

final class PcCaptures {
    private final Activity a;
    private final BridgeLink link;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final FileApi.Cancel cancel=new FileApi.Cancel();
    private final LinearLayout box,items;
    private final Spinner monitor;
    private final CheckBox auto,keep;
    private final RadioGroup duration;
    private final TextView message,state;
    private final Button png,record,stop,abort,open,refresh;
    private final List<String> screens=new ArrayList<>();
    private String active="",automatic="",mime;
    private Uri saved;
    private boolean closed,loading,sending,downloading,again,canStop;
    private final Runnable poll=this::reload;

    PcCaptures(Activity activity,BridgeLink bridge){
        a=activity;link=bridge;
        box=column();box.setBackgroundColor(Style.BASE);box.setPadding(24,18,24,18);
        state=label("Consultando el PC…",Style.ACCENT);
        monitor=new Spinner(a);
        box.addView(monitor);
        png=button(box,"Capturar pantalla · PNG",()->start(false));
        duration=new RadioGroup(a);
        duration.setOrientation(LinearLayout.HORIZONTAL);
        for(int seconds:new int[]{15,30,45,60}){
            RadioButton option=new RadioButton(a);
            option.setText(seconds+" s");option.setTextColor(Style.TEXT);option.setId(seconds);
            duration.addView(option,new RadioGroup.LayoutParams(0,-2,1));
        }
        duration.check(15);box.addView(duration);
        record=button(box,"Iniciar grabación · MP4 sin audio",()->start(true));
        LinearLayout row=new LinearLayout(a);
        box.addView(row);
        stop=button(row,"Detener",()->send("recording.stop","id",active));
        abort=button(row,"Cancelar tarea",()->send("capture.cancel","id",active));
        auto=check("Descargar al finalizar",true);
        keep=check("Conservar copia en PC",false);
        message=label("El contenido protegido puede aparecer negro incluso si el archivo tiene datos.",Style.SECONDARY);
        open=button(box,"Abrir en el visor",this::view);
        open.setVisibility(View.GONE);
        refresh=button(box,"Actualizar pendientes",this::reload);
        items=column();box.addView(items);
        controls();
    }
    void open(){
        ScrollView scroll=new ScrollView(a);scroll.addView(box);
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle("Capturas · "+link.name()).setView(scroll)
            .setNegativeButton("Cerrar",null).create();
        dialog.setOnDismissListener(d->{
            closed=true;ui.removeCallbacksAndMessages(null);cancel.cancel();io.shutdownNow();
        });
        dialog.show();reload();
    }
    private LinearLayout column(){
        LinearLayout v=new LinearLayout(a);v.setOrientation(LinearLayout.VERTICAL);return v;
    }
    private TextView label(String text,int color){
        TextView t=new TextView(a);t.setTextColor(color);t.setText(text);t.setPadding(8,12,8,12);box.addView(t);return t;
    }
    private Button button(LinearLayout parent,String title,Runnable action){
        Button b=new Button(a);b.setAllCaps(false);b.setText(title);b.setOnClickListener(v->action.run());parent.addView(b);return b;
    }
    private CheckBox check(String label,boolean value){
        CheckBox c=new CheckBox(a);c.setText(label);c.setChecked(value);c.setTextColor(Style.TEXT);box.addView(c);return c;
    }
    private void resetTask(){
        active="";automatic="";canStop=false;
    }
    private void controls(){
        boolean ready=!loading&&!sending&&!downloading&&active.isEmpty()&&!screens.isEmpty()&&link.media()!=null;
        png.setEnabled(ready);record.setEnabled(ready);monitor.setEnabled(ready);
        stop.setVisibility(active.isEmpty()?View.GONE:View.VISIBLE);
        abort.setVisibility(stop.getVisibility());stop.setEnabled(!sending&&canStop);abort.setEnabled(!sending);
        refresh.setEnabled(!downloading&&!loading);
    }
    private void start(boolean video){
        Object screen=monitor.getSelectedItem();
        if(screen==null)return;
        if(video)send("recording.start","monitor",screen,"keep",keep.isChecked(),"seconds",duration.getCheckedRadioButtonId());
        else send("capture.png","monitor",screen,"keep",keep.isChecked());
    }
    private void send(String op,Object... fields){
        if(op.equals("capture.png")||op.equals("recording.start"))resetTask();
        sending=true;controls();message.setText("Solicitud enviada…");
        boolean download=auto.isChecked();
        link.capture(op,reply->{
            if(closed)return;
            sending=false;
            if(reply==null)message.setText("Sin respuesta. Revisa los pendientes al reconectar.");
            else if(!reply.isNull("error"))message.setText(reply.optString("error"));
            else{
                if(op.equals("capture.png")||op.equals("recording.start")){
                    active=reply.optString("id");automatic=download?active:"";
                }
                message.setText("El contenido protegido puede aparecer negro.");
            }
            controls();reload();
        },fields);
    }
    private void reload(){
        ui.removeCallbacks(poll);
        if(closed||downloading)return;
        if(loading){again=true;return;}
        FileApi api=link.media();
        if(api==null){offline();return;}
        loading=true;controls();
        io.execute(()->{
            try{
                api.bind(cancel);
                JSONObject data=api.call("GET /media","","");
                ui.post(()->{
                    if(closed)return;
                    loading=false;
                    if(again){again=false;reload();return;}
                    try{render(data);}catch(Exception e){resetTask();state.setText("Listado inválido");controls();}
                });
            }catch(Exception e){ui.post(()->{if(!closed){loading=false;offline();}});}
        });
    }
    private void offline(){
        resetTask();again=false;
        state.setText("Sin conexión o permiso. Comprueba Bridge y vuelve a conectar.");
        items.removeAllViews();monitor.setAdapter(null);screens.clear();controls();ui.postDelayed(poll,5000);
    }
    private void render(JSONObject data)throws Exception{
        JSONArray names=data.getJSONArray("monitors");
        List<String> current=new ArrayList<>();
        for(int i=0;i<names.length();i++)current.add(names.getString(i));
        if(!screens.equals(current)){
            screens.clear();screens.addAll(current);
            monitor.setAdapter(new ArrayAdapter<>(a,android.R.layout.simple_spinner_dropdown_item,screens));
            monitor.setSelection(Math.max(0,screens.indexOf(data.optString("preferred"))));
            monitor.setVisibility(screens.size()>1?View.VISIBLE:View.GONE);
        }
        items.removeAllViews();
        active="";canStop=false;
        String summary=screens.isEmpty()?"Monitor no disponible":"Disponible · temporales "+data.getInt("hours")+" h";
        JSONArray jobs=data.getJSONArray("jobs");
        JSONObject next=null;
        boolean busy=false;
        for(int i=0;i<jobs.length();i++){
            JSONObject job=jobs.getJSONObject(i);
            String id=job.getString("id"),status=job.getString("state");
            int seconds=job.getInt("seconds");
            switch(status){
                case "ready":
                    if(id.equals(automatic))next=job;
                    button(items,String.format(Locale.ROOT,"Descargar %s · %.2f MiB\n%s",seconds==0?"PNG":"MP4",
                        job.getLong("size")/1048576.0,job.getString("created")),()->download(job));
                    break;
                case "error":case "cancelled":
                    if(i==0)summary=status.equals("error")?"Error · "+job.optString("error"):"Cancelado";
                    if(id.equals(automatic))automatic="";
                    break;
                case "transferring":busy=true;summary="Transfiriendo…";break;
                default:
                    active=id;busy=true;
                    summary=status.equals("recording")?"Grabando · "+job.optInt("elapsed")+" / "+seconds+" s":
                        status.equals("finalizing")?"Finalizando…":"Solicitado…";
                    canStop=seconds>0&&status.equals("recording");
            }
        }
        if(!busy&&next==null)resetTask();
        state.setText(summary);controls();
        if(next!=null&&!sending&&active.isEmpty())download(next);
        else if(busy)ui.postDelayed(poll,1000);
    }
    private void download(JSONObject job){
        if(downloading||closed||sending||loading)return;
        if(!active.isEmpty()){message.setText("Espera a que termine la tarea actual.");return;}
        FileApi api=link.media();
        if(api==null){offline();return;}
        automatic="";downloading=true;controls();items.removeAllViews();
        ui.removeCallbacks(poll);state.setText("Descargando…");
        io.execute(()->{
            ContentResolver resolver=a.getContentResolver();
            Uri pending=null;
            boolean published=false;
            try{
                api.bind(cancel);
                String id=job.getString("id");
                MediaCheck.header(id);
                boolean video=job.getInt("seconds")!=0;
                String type=video?"video/mp4":"image/png";
                long size=job.getLong("size");
                if(size<=0||new StatFs(Environment.getExternalStorageDirectory().getAbsolutePath()).getAvailableBytes()<size)
                    throw new IOException("Falta espacio en el móvil");
                ContentValues values=new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME,"ADB-"+id+(video?".mp4":".png"));
                values.put(MediaStore.MediaColumns.MIME_TYPE,type);
                values.put(MediaStore.MediaColumns.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/Herramientas ADB");
                values.put(MediaStore.MediaColumns.IS_PENDING,1);
                pending=resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
                if(pending==null)throw new IOException("Comprueba el acceso a Descargas");
                TransferIO.Progress progress=new TransferIO.Progress(){
                    int last=-1;
                    public void check()throws IOException{cancel.check();}
                    public void update(long n,long total){
                        int percent=(int)(100*n/total);
                        if(last!=percent){last=percent;ui.post(()->state.setText("Descargando · "+percent+" %"));}
                    }
                };
                try(OutputStream out=resolver.openOutputStream(pending)){
                    if(out==null)throw new IOException("Sin acceso a Descargas");
                    api.downloadMedia(id,size,out,progress);
                }
                ui.post(()->state.setText("Verificando SHA-256…"));
                String headers;
                try(InputStream in=resolver.openInputStream(pending)){
                    headers=MediaCheck.confirmation(id,in,size,job.getString("hash"),progress);
                }
                cancel.check();
                values.clear();values.put(MediaStore.MediaColumns.IS_PENDING,0);
                if(resolver.update(pending,values,null,null)!=1)throw new IOException("No se pudo publicar en Descargas");
                published=true;
                Uri result=pending;
                ui.post(()->{saved=result;mime=type;open.setVisibility(View.VISIBLE);});
                api.call("POST /media/confirm","",headers+"Content-Length: 0\r\n");
                ui.post(()->message.setText("Verificado · Descargas/Herramientas ADB\nADB-"+id+(video?".mp4":".png")));
            }catch(Exception e){
                if(!published&&pending!=null)try{resolver.delete(pending,null,null);}catch(Exception ignored){}
                String info=published?"Verificado en Descargas. No se confirmó la limpieza. Actualiza pendientes.":
                    e instanceof SecurityException?"Sin permiso para guardar en Descargas":
                    "Error de descarga. Reintenta desde pendientes. "+e.getMessage();
                ui.post(()->message.setText(info));
            }finally{ui.post(()->{if(!closed){downloading=false;resetTask();controls();reload();}});}
        });
    }
    private void view(){
        try{a.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(saved,mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));}
        catch(Exception e){message.setText("No hay visor disponible. Abre Descargas/Herramientas ADB.");}
    }
}
