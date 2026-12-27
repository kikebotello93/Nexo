package local.adb.manager;

import android.app.*;
import android.os.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static local.adb.manager.ExplorerStore.*;

final class FileJobs {
    final List<Job> jobs=new ArrayList<>();
    final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    final Activity activity;
    final Runnable changed;
    volatile boolean closed;
    FileJobs(Activity a,Runnable changed){activity=a;this.changed=changed;}
    void close(){
        closed=true;
        for(Job j:jobs)if(j.active)j.cancel();
        worker.shutdownNow();
    }
    boolean active(){for(Job j:jobs)if(j.active)return true;return false;}
    boolean attention(){for(Job j:jobs)if(j.active||j.failed)return true;return false;}
    void enqueue(ExplorerStore src,ExplorerStore dst,Item item,String folder,boolean move){
        enqueue(src,dst,item,folder,move,new Batch());
    }
    static final class Batch {
        int fileChoice=-1,folderChoice=-1;
    }
    void enqueue(ExplorerStore src,ExplorerStore dst,Item item,String folder,boolean move,Batch batch){
        Job job=new Job(src,dst,item,folder,move,batch);
        jobs.add(job);job.start();
    }
    final class Job implements TransferIO.Progress {
        final ExplorerStore src,dst;
        final Batch batch;
        final Item item;
        final String folder;
        final boolean move;
        final Set<String> completed=new HashSet<>();
        final Map<String,String> directories=new HashMap<>();
        volatile boolean active,failed,duplicate;
        volatile String state="En cola",current="";
        volatile long bytes,total,speed;
        volatile FileApi.Cancel control;
        long base,began;
        boolean skipped;
        int count;
        Job(ExplorerStore s,ExplorerStore d,Item i,String folder,boolean move,Batch batch){
            this.batch=batch;
            src=s;dst=d;item=i;this.folder=folder;this.move=move;
        }
        void cancel(){control.cancel();}
        public void check()throws IOException{control.check();}
        public void update(long n,long size){
            long now=SystemClock.elapsedRealtime();
            if(began==0){began=now;base=n;}
            bytes=n;total=size;speed=1000*(n-base)/Math.max(1,now-began);
        }
        void start(){
            if(active||closed||duplicate)return;
            active=true;failed=false;skipped=false;state="En cola";
            control=new FileApi.Cancel();
            worker.execute(()->{
                src.api.bind(control);
                try {
                    check();copy(item,folder);
                    state=skipped?"Finalizada con omisiones":"Completada · "+count+" archivos";
                }catch(Exception e){
                    failed=true;
                    state=duplicate?"Hay dos copias. No se pudo retirar el original":
                        control.cancelled?"Cancelada · se conserva el origen":
                        "Error · "+(e.getMessage()==null?"Comprueba la conexión y permisos":e.getMessage());
                }finally{
                    src.api.bind(null);speed=0;active=false;
                    ui.post(()->{if(!closed)changed.run();});
                }
            });
        }
        int conflict(Item source,Item old)throws Exception{
            boolean directory=old.dir||source.dir;
            int decision=directory?batch.folderChoice:batch.fileChoice;
            if(decision>=0)return decision;
            state="Esperando decisión";
            CompletableFuture<Integer> answer=new CompletableFuture<>();
            ui.post(()->{
                if(closed||control.cancelled){answer.complete(0);return;}
                String[] choices=old.dir||source.dir?new String[]{"Omitir","Renombrar"}:
                    new String[]{"Omitir","Renombrar","Reemplazar"};
                new AlertDialog.Builder(activity).setTitle("Ya existe "+old.name+" en "+dst.label+
                    "\nAplicar a todos los conflictos de "+(directory?"carpeta":"archivo")+" de este envío")
                    .setItems(choices,(d,i)->answer.complete(i)).setOnCancelListener(d->answer.complete(0)).show();
            });
            while(true){
                check();
                try{
                    int selected=answer.get(200,TimeUnit.MILLISECONDS);
                    if(directory)batch.folderChoice=selected;else batch.fileChoice=selected;
                    return selected;
                }catch(TimeoutException wait){}
            }
        }
        void copy(Item source,String parent)throws Exception{
            check();
            if(completed.contains(source.path))return;
            current=source.name;state="Comprobando";bytes=speed=began=0;total=source.size;
            String dest=join(parent,source.name);
            boolean replace=false;
            String created=directories.get(source.path);
            if(created!=null)dest=created;
            else {
                Item existing=dst.stat(dest);
                if(existing!=null){
                    int action=conflict(source,existing);
                    if(action==0){skipped=true;return;}
                    if(action==1){
                        for(int i=1;;i++){
                            check();dest=join(parent,"("+i+") "+source.name);
                            if(dst.stat(dest)==null)break;
                        }
                    }else replace=true;
                }
            }
            check();
            if(source.dir){
                if(created==null){dst.mkdir(dest);directories.put(source.path,dest);}
                for(Item child:src.list(source.path).entries)copy(child,dest);
                if(move&&!skipped){check();src.delete(source,null);}
            }else{
                state="Verificando y transfiriendo";
                String sha=src.transfer(source,dst,dest,replace,this);
                count++;
                if(move){
                    state="Verificando origen";
                    try{
                        check();
                        if(src.local&&!TransferIO.hash(src.file(source.path),this).equals(sha))
                            throw new IOException("Origen modificado");
                        check();
                        src.delete(source,sha);
                    }catch(Exception e){duplicate=true;throw e;}
                }
            }
            completed.add(source.path);
        }
    }
}
