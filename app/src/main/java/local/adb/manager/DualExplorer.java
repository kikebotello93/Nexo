package local.adb.manager;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.*;
import java.util.*;
import java.util.concurrent.*;
import static local.adb.manager.ExplorerStore.*;

final class DualExplorer {
    private final Activity a;
    private final FileApi api;

    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ExecutorService reads=Executors.newFixedThreadPool(2);
    private final SharedPreferences prefs;
    private final FileJobs jobs;
    private final boolean wide;
    private final LinearLayout root,foot;
    private final Panel phone,pc;
    private Panel active;
    private Button queue,select;
    private EditText search;
    private boolean closed;
    private final DateFormat date=new SimpleDateFormat("dd/MM/yy HH:mm",Locale.getDefault());

    DualExplorer(Activity a,FileApi api){
        this.a=a;this.api=api;
        prefs=a.getSharedPreferences("explorer193",Context.MODE_PRIVATE);

        wide=a.getResources().getConfiguration().screenWidthDp>=600 ||
            a.getResources().getConfiguration().orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        root=column();foot=column();phone=new Panel(true);pc=new Panel(false);active=phone;
        jobs=new FileJobs(a,this::refresh);
    }
    int dp(int n){return Style.dp(a,n);}
    LinearLayout column(){LinearLayout c=new LinearLayout(a);c.setOrientation(LinearLayout.VERTICAL);return c;}
    LinearLayout row(LinearLayout p){
        LinearLayout r=new LinearLayout(a);r.setGravity(Gravity.CENTER_VERTICAL);
        p.addView(r,new LinearLayout.LayoutParams(-1,-2));return r;
    }
    TextView text(LinearLayout p,String value,int size,int color){
        TextView v=new TextView(a);v.setText(value);v.setTextSize(size);v.setTextColor(color);
        v.setSingleLine();v.setEllipsize(TextUtils.TruncateAt.MIDDLE);v.setPadding(dp(6),dp(3),dp(6),dp(3));
        p.addView(v);return v;
    }
    LinearLayout.LayoutParams weight(float w,int height){return new LinearLayout.LayoutParams(0,height,w);}
    Button button(LinearLayout p,String name,int width,Runnable action){
        Button b=new Button(a);b.setAllCaps(false);b.setText(name);b.setTextColor(Style.TEXT);
        b.setBackground(Style.control(a,Style.SURFACE,8));b.setSingleLine();b.setPadding(dp(2),0,dp(2),0);
        b.setAutoSizeTextTypeUniformWithConfiguration(9,width<=48?19:13,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        b.setOnClickListener(v->action.run());
        p.addView(b,width>0?new LinearLayout.LayoutParams(dp(width),dp(43)):weight(1,dp(43)));
        return b;
    }
    void toast(String msg){if(!closed)Toast.makeText(a,msg,Toast.LENGTH_LONG).show();}
    void confirm(String message,String action,Runnable run){
        new AlertDialog.Builder(a).setMessage(message).setNegativeButton("Cancelar",null)
            .setPositiveButton(action,(d,i)->run.run()).show();
    }
    boolean jobsActive(){return jobs.active();}
    void open(){
        root.setBackgroundColor(Style.BASE);root.setPadding(dp(6),dp(4),dp(6),dp(5));
        LinearLayout head=row(root);
        text(head,"Este equipo ⇄ PC",15,Style.TEXT).setLayoutParams(weight(1,-2));
        queue=button(head,"Cola",82,this::showQueue);
        LinearLayout cards=row(root);
        cards.addView(phone.card,weight(1,-2));
        button(cards,"⇄",38,()->activate(other()));
        cards.addView(pc.card,weight(1,-2));
        LinearLayout tools=row(root);
        button(tools,"↑",40,()->active.load(parent(active.path),false)).setContentDescription("Subir carpeta");
        search=new EditText(a);search.setSingleLine();search.setHint("Buscar");search.setTextSize(13);
        search.setTextColor(Style.TEXT);search.setHintTextColor(Style.SECONDARY);
        tools.addView(search,weight(1,dp(44)));
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable s){active.filter=s.toString();active.render();}
        });
        button(tools,"A↕",42,this::sort).setContentDescription("Ordenar");
        select=button(tools,"☑",42,()->{active.multi=!active.multi;active.selected.clear();active.render();});
        select.setContentDescription("Selección múltiple");
        button(tools,"↻",40,this::refresh).setContentDescription("Actualizar");
        button(tools,"⋮",34,this::menu).setContentDescription("Opciones de carpeta");
        LinearLayout lists=row(root);lists.setLayoutParams(new LinearLayout.LayoutParams(-1,0,1));
        lists.addView(phone.list,weight(1,-1));lists.addView(pc.list,weight(1,-1));
        root.addView(foot);
        ((Main)a).mountTool(root,()->{closed=true;jobs.close();reads.shutdownNow();ui.removeCallbacksAndMessages(null);});
        activate(phone);
        phone.load(prefs.getString(phone.key,Environment.DIRECTORY_DOWNLOADS),true);
        pc.load(prefs.getString(pc.key,""),true);
        if(Build.VERSION.SDK_INT>=30&&!Environment.isExternalStorageManager()){
            confirm("Para ver Descargas y copiar archivos, permite el acceso a todos los archivos. Al volver pulsa ↻.",
                "Ajustes",()->{
                    try{a.startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:"+a.getPackageName())));}
                    catch(ActivityNotFoundException e){toast("Abre los permisos de archivos en Ajustes");}
                });
        }
    }
    Panel other(){return active==phone?pc:phone;}
    void activate(Panel p){
        active=p;
        for(Panel panel:new Panel[]{phone,pc}){
            panel.list.setVisibility(wide||panel==p?View.VISIBLE:View.GONE);
            panel.card.setBackground(Style.panel(a,panel==p?Style.SELECTED:Style.SURFACE,
                panel==p?Style.ACCENT:Style.DIVIDER,9));
        }
        if(!search.getText().toString().equals(p.filter))search.setText(p.filter);
        footer();
    }
    void refresh(){
        if(closed)return;
        phone.load(phone.path,true);pc.load(pc.path,true);footer();
    }
    void sort(){
        Panel p=active;
        new AlertDialog.Builder(a).setTitle("Ordenar").setSingleChoiceItems(
            new String[]{"Nombre A-Z","Nombre Z-A","Fecha reciente","Tamaño mayor"},p.order,
            (d,i)->{p.order=i;p.render();d.dismiss();}).show();
    }
    void menu(){
        Panel p=active;
        new AlertDialog.Builder(a).setItems(new String[]{"Nueva carpeta","Espacio libre / detalles"},(d,i)->{
            if(i==0)name(p,null);
            else new AlertDialog.Builder(a).setMessage(p.store.label+" · "+p.route()+"\n"+p.summary()+
                "\n"+(p.data.write?"Lectura y escritura":"Solo lectura")).setPositiveButton("Aceptar",null).show();
        }).show();
    }
    interface Work{void run()throws Exception;}
    void async(Work job){
        reads.execute(()->{
            try{job.run();ui.post(this::refresh);}
            catch(Exception e){ui.post(()->toast("Operación incompleta · "+e.getMessage()));}
        });
    }
    void name(Panel p,Item item){
        if(!p.ready||!p.data.write){toast("Carpeta sin permiso de escritura");return;}
        String parent=p.path;
        EditText field=new EditText(a);field.setSingleLine();
        if(item!=null){field.setText(item.name);field.selectAll();}
        new AlertDialog.Builder(a).setTitle(item==null?"Nueva carpeta":"Renombrar").setView(field)
            .setNegativeButton("Cancelar",null).setPositiveButton("Aceptar",(d,i)->{
                String n=field.getText().toString();
                async(()->{if(item==null)p.store.mkdir(join(parent,n));else p.store.rename(item,n);});
            }).show();
    }
    void delete(ExplorerStore store,Item item)throws Exception{
        if(item.dir)for(Item child:store.list(item.path).entries)delete(store,child);
        store.delete(item,null);
    }
    void remove(){
        Panel p=active;
        if(!p.ready||!p.data.write){toast("Solo lectura");return;}
        List<Item> items=new ArrayList<>(p.selected);
        async(()->{for(Item item:items)delete(p.store,item);});
    }
    void send(boolean move){
        Panel p=active,q=other();
        if(!p.ready||!q.ready){toast("Espera a que se carguen ambos paneles");return;}
        if(!q.store.local&&q.path.isEmpty()){toast("Abre primero una unidad del PC");return;}
        if(!q.data.write||move&&!p.data.write){toast("Sin permiso de escritura");return;}
        String dest=q.path;
        List<Item> items=new ArrayList<>(p.selected);
        FileJobs.Batch batch=new FileJobs.Batch();
        for(Item f:items)jobs.enqueue(p.store,q.store,f,dest,move,batch);
        p.selected.clear();p.multi=false;p.render();footer();
    }
    String bytes(long n){return android.text.format.Formatter.formatShortFileSize(a,n);}
    void footer(){
        queue.setText(jobs.attention()?"Cola ●":"Cola");
        queue.setTextColor(jobs.attention()?Style.ACCENT:Style.TEXT);
        select.setTextColor(active.multi?Style.ACCENT:Style.TEXT);
        foot.removeAllViews();
        if(active.selected.isEmpty()){
            text(foot,active.ready?active.summary():active.state,12,Style.SECONDARY).setMinHeight(dp(38));return;
        }
        LinearLayout actions=row(foot);
        String target=other().store.local?"Móvil":"PC";
        button(actions,"Copiar → "+target,0,()->send(false)).setTextColor(Style.ACCENT);
        button(actions,"Mover → "+target,0,()->send(true));
        if(active.selected.size()==1)button(actions,"Renombrar",0,()->name(active,active.selected.iterator().next()));
        button(actions,"Eliminar",0,this::remove).setTextColor(Style.DANGER);
    }
    void showQueue(){
        LinearLayout box=column();ScrollView scroll=new ScrollView(a);scroll.addView(box);
        AlertDialog q=new AlertDialog.Builder(a).setTitle("Cola de transferencias").setView(scroll)
            .setPositiveButton("Cerrar",null).show();
        if(jobs.jobs.isEmpty())text(box,"Sin transferencias",14,Style.SECONDARY);
        ArrayList<Runnable> updates=new ArrayList<>();
        for(FileJobs.Job j:jobs.jobs){
            text(box,j.src.label+" → "+j.dst.label+" · "+j.item.name,14,Style.TEXT);
            TextView state=text(box,"",12,Style.ACCENT);state.setSingleLine(false);
            ProgressBar bar=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);
            box.addView(bar);
            LinearLayout row=row(box);
            TextView count=text(row,"",11,Style.SECONDARY);count.setLayoutParams(weight(1,-2));
            Button b=button(row,"Cancelar",88,()->{
                if(j.active)j.cancel();else if(j.failed&&!j.duplicate)j.start();
                footer();
            });
            updates.add(()->{
                state.setText(j.state+" · "+j.current);
                state.setTextColor(j.failed?Style.DANGER:Style.ACCENT);
                bar.setProgress(j.total>0?(int)(100.0*j.bytes/j.total):j.active?0:100);
                count.setSingleLine(false);
                count.setText(String.format(Locale.getDefault(),"%d%% · %d / %d bytes\n%.2f MB/s",bar.getProgress(),j.bytes,j.total,j.speed/1e6));
                b.setVisibility(j.active||j.failed&&!j.duplicate?View.VISIBLE:View.GONE);
                b.setText(j.active?"Cancelar":"Reintentar");
            });
        }
        ui.post(new Runnable(){public void run(){
            if(closed||!q.isShowing())return;
            for(Runnable r:updates)r.run();
            ui.postDelayed(this,300);
        }});
    }
    final class Panel {
        final ExplorerStore store;
        final String key;
        final LinearLayout card=column();
        final TextView pathView;
        final ListView list=new ListView(a);
        final Set<Item> selected=new LinkedHashSet<>();
        final List<Item> shown=new ArrayList<>();
        final Map<String,String> roots=new HashMap<>();
        Listing data=new Listing();
        String path="",filter="",state="Cargando…";
        int order,version;
        boolean multi,ready;
        Panel(boolean local){
            store=new ExplorerStore(api,local);key=local?"mobile":api.id;
            text(card,store.label,14,Style.TEXT).setTypeface(Style.SEMIBOLD);
            pathView=text(card,"/",11,Style.ACCENT);
            card.setOnClickListener(v->activate(this));
            list.setDividerHeight(1);
            list.setAdapter(new Rows());
            list.setOnItemClickListener((l,v,i,id)->{
                if(active!=this)activate(this);
                Item item=shown.get(i);
                if(multi)toggle(item);
                else if(item.dir)load(item.path,false);
                else details(item);
            });
            list.setOnItemLongClickListener((l,v,i,id)->{
                activate(this);multi=true;toggle(shown.get(i));return true;
            });
        }
        void details(Item item){
            AlertDialog.Builder info=new AlertDialog.Builder(a).setTitle(item.name).setMessage(store.label+" · "+route()+"\n"+
                item.size+" bytes · "+date.format(new Date(item.time))).setPositiveButton("Aceptar",null)
                .setNeutralButton("Seleccionar",(d,i)->{multi=true;toggle(item);});
            if(item.size<=65536&&item.name.toLowerCase(Locale.ROOT).matches(".*[.](txt|md|csv|json|xml|log)"))
                info.setNegativeButton("Ver texto",(d,i)->reads.execute(()->{
                    try{
                        String content=store.preview(item);
                        ui.post(()->{if(!closed)new AlertDialog.Builder(a).setTitle(item.name).setMessage(content)
                            .setPositiveButton("Cerrar",null).show();});
                    }catch(Exception e){ui.post(()->toast("No se pudo leer como texto UTF-8"));}
                }));
            info.show();
        }
        String summary(){
            if(!store.local&&path.isEmpty()&&data.entries.isEmpty())return "Sin unidades disponibles · pulsa ↻";
            return shown.size()+" elementos · "+(data.free<0?"espacio no disponible":bytes(data.free)+" libres")+
                (!data.write&&!path.isEmpty()?" · Solo lectura":"");
        }
        String route(){
            if(store.local||path.isEmpty())return "/"+path;
            String[] s=path.split("/",2);
            String name=roots.getOrDefault(s[0],"PC");
            if(name.endsWith("\\"))return name+(s.length>1?s[1].replace('/','\\'):"");
            return "/"+name+(s.length>1?"/"+s[1]:"");
        }
        void toggle(Item it){
            if(!selected.remove(it))selected.add(it);
            render();
        }
        void load(String requested,boolean fallback){
            int token=++version;
            ready=false;state="Cargando…";selected.clear();multi=false;list.setEnabled(false);
            if(this==active)footer();
            reads.execute(()->{
                try{
                    Map<String,String> aliases=new HashMap<>();
                    Listing shared=store.local?null:store.list("");
                    if(shared!=null)for(Item it:shared.entries)aliases.put(it.path,it.name);
                    String next=requested;Listing listing;
                    try{listing=shared!=null&&next.isEmpty()?shared:store.list(next);}
                    catch(Exception e){if(!fallback||next.isEmpty())throw e;next="";listing=shared!=null?shared:store.list("");}
                    Listing value=listing;String valid=next;
                    ui.post(()->{
                        if(token!=version||closed)return;
                        roots.clear();roots.putAll(aliases);
                        boolean changed=!valid.equals(path);
                        path=valid;pathView.setText(route());data=value;
                        prefs.edit().putString(key,path).apply();
                        ready=true;list.setEnabled(true);
                        if(changed){filter="";if(active==this)search.setText("");list.setSelection(0);}
                        render();
                    });
                }catch(Exception e){ui.post(()->{
                    if(token!=version||closed)return;
                    state="Sin acceso · pulsa ↻";toast(state+" · "+e.getMessage());
                    data=new Listing();render();
                });}
            });
        }
        void render(){
            shown.clear();
            for(Item it:data.entries)if(it.name.toLowerCase(Locale.ROOT).contains(filter.toLowerCase(Locale.ROOT)))shown.add(it);
            Comparator<Item> names=Comparator.comparing(x->x.name,String.CASE_INSENSITIVE_ORDER);
            Comparator<Item> by=order==1?names.reversed():order==2?Comparator.comparingLong((Item x)->x.time).reversed():
                order==3?Comparator.comparingLong((Item x)->x.size).reversed():names;
            shown.sort(Comparator.comparing((Item x)->!x.dir).thenComparing(by).thenComparing(names));
            ((Rows)list.getAdapter()).notifyDataSetChanged();
            if(active==this)footer();
        }
        class Rows extends BaseAdapter {
            public int getCount(){return shown.size();}
            public Item getItem(int i){return shown.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View old,ViewGroup parent){
                LinearLayout r=(LinearLayout)old;
                if(r==null){
                    r=new LinearLayout(a);r.setGravity(Gravity.CENTER_VERTICAL);r.setMinimumHeight(dp(55));
                    text(r,"",18,Style.TEXT).setWidth(dp(44));
                    LinearLayout meta=column();r.addView(meta,weight(1,-2));
                    text(meta,"",14,Style.TEXT);text(meta,"",11,Style.SECONDARY);
                    text(r,"",18,Style.ACCENT);
                }
                Item item=getItem(i);String n=item.name.toLowerCase(Locale.ROOT);
                TextView icon=(TextView)r.getChildAt(0);
                icon.setText(item.dir?"📁":n.matches(".*[.](jpg|jpeg|gif|png|webp)")?"▧":
                    n.matches(".*[.](mp4|mkv|avi|webm)")?"▶":n.endsWith(".apk")?"◈":"▤");
                icon.setTextColor(item.dir?Style.FILE_FOLDER:Style.FILE_IMAGE);
                LinearLayout meta=(LinearLayout)r.getChildAt(1);
                ((TextView)meta.getChildAt(0)).setText(item.name);
                ((TextView)meta.getChildAt(1)).setText(!store.local&&path.isEmpty()?
                    (item.writable?"Lectura y escritura":"Solo lectura")+(item.free>=0?" · "+bytes(item.free)+" libres":""):
                    (item.dir?"Carpeta":bytes(item.size))+" · "+date.format(new Date(item.time)));
                ((TextView)r.getChildAt(2)).setText(multi?(selected.contains(item)?"☑":"☐"):item.dir?"›":"");
                r.setBackgroundColor(selected.contains(item)?Style.SELECTED:Style.SURFACE);
                return r;
            }
        }
    }
}

