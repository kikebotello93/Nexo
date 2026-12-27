package local.adb.manager;

import android.os.Environment;
import android.system.Os;
import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.json.*;

final class ExplorerStore {
    final FileApi api;
    final File root;
    final boolean local;
    final String label;
    ExplorerStore(FileApi api,boolean local){
        this(api,local,Environment.getExternalStorageDirectory());
    }
    ExplorerStore(FileApi api,boolean local,File root){
        this.root=root;
        this.api=api;this.local=local;label=local?"Móvil":api.alias;
    }
    static class Item {
        final String path,name,tag;
        final boolean dir;
        final boolean writable;
        final long free;
        final long size,time;
        Item(String path,File f){
            this.path=path;name=f.getName();dir=f.isDirectory();
            writable=false;free=-1;
            size=dir?0:f.length();time=f.lastModified();tag=size+"-"+time;
        }
        Item(String path,JSONObject o)throws Exception{
            this.path=path;name=o.getString("name");tag=o.optString("tag","");
            writable=o.optBoolean("write");free=o.optLong("free",-1);
            dir=o.optBoolean("dir");size=o.optLong("size");time=o.optLong("mtime");
        }
    }
    static class Listing {
        final List<Item> entries=new ArrayList<>();
        long free=-1;
        boolean write;
    }
    static String join(String base,String name)throws IOException{
        return (base.isEmpty()?"":base+"/")+TransferIO.name(name);
    }
    static String parent(String path){int i=path.lastIndexOf('/');return i<0?"":path.substring(0,i);}
    File file(String path)throws IOException{
        // Android can expose the trusted storage root through an OS alias.
        // Resolve that alias first, then reject aliases below it.
        File result=root.getCanonicalFile();
        if(!path.isEmpty())for(String part:path.split("/",-1)){
            if(part.isEmpty()||part.equals(".")||part.equals("..")||part.startsWith(".adbkike-"))
                throw new IOException("Ruta no válida");
            result=new File(result,part);
        }
        if(!result.getCanonicalFile().equals(result.getAbsoluteFile()))throw new IOException("Enlace no permitido");
        return result;
    }
    Listing list(String path)throws Exception{
        Listing l=new Listing();
        if(local){
            File dir=file(path);
            File[] files=dir.listFiles();
            if(files==null)throw new IOException("Carpeta inaccesible");
            l.free=dir.getUsableSpace();l.write=dir.canWrite();
            for(File f:files){
                if(f.getName().startsWith(".adbkike-")||!f.getAbsoluteFile().equals(f.getCanonicalFile()))continue;
                l.entries.add(new Item(path.isEmpty()?f.getName():path+"/"+f.getName(),f));
            }
        }else{
            JSONObject o=api.list(path);JSONArray arr=o.getJSONArray("items");
            l.write=o.optBoolean("write");l.free=o.optLong("free",-1);
            for(int i=0;i<arr.length();i++){
                JSONObject data=arr.getJSONObject(i);
                String child=path.isEmpty()?data.getString("id"):join(path,data.getString("name"));
                l.entries.add(new Item(child,data));
            }
        }
        return l;
    }
    Item stat(String path)throws Exception{
        if(local){File f=file(path);return f.exists()?new Item(path,f):null;}
        JSONObject o=api.stat(path);return o==null?null:new Item(path,o);
    }
    void mkdir(String path)throws Exception{
        if(local){if(!file(path).mkdir())throw new IOException("No se pudo crear la carpeta");}
        else api.call("POST /mkdir",path,"");
    }
    void rename(Item item,String name)throws Exception{
        String dest=join(parent(item.path),name);
        if(local){
            if(file(dest).exists()||!file(item.path).renameTo(file(dest)))throw new IOException("No se pudo renombrar");
        } else api.call("POST /rename",item.path,"X-Name: "+FileApi.encode(name)+"\r\n");
    }
    void delete(Item item,String sha)throws Exception{
        if(local){
            File f=file(item.path);
            if(!item.dir&&!item.tag.equals(new Item(item.path,f).tag))throw new IOException("Origen modificado");
            if(!f.delete())throw new IOException("No se pudo eliminar o carpeta no vacía");
        }else api.call("DELETE /item",item.path,(item.dir?"":FileApi.match(item.tag))+
            (sha==null?"":"X-Sha256: "+sha+"\r\n"));
    }
    String preview(Item item)throws Exception{
        if(item.size>65536)throw new IOException("Vista previa limitada a 64 KiB");
        File temp=local?file(item.path):File.createTempFile("preview-", ".txt");
        try {
            if(!local)api.download(item.path,temp,item.size,item.tag,new TransferIO.Progress(){
                public void check()throws IOException{if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();}
                public void update(long n,long total){}
            });
            byte[] b=new byte[(int)item.size];
            try(DataInputStream in=new DataInputStream(new FileInputStream(temp))){in.readFully(b);}
            return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString();
        } finally {if(!local)temp.delete();}
    }
    String transfer(Item item,ExplorerStore target,String dest,boolean replace,TransferIO.Progress progress)throws Exception{
        if(local){
            File src=file(item.path);
            String hash=TransferIO.hash(src,progress);
            if(!item.tag.equals(new Item(item.path,src).tag))throw new IOException("Origen modificado");
            api.upload(dest,src,item.size,hash,replace,progress);
            return hash;
        }
        JSONObject meta=api.call("GET /hash",item.path,FileApi.match(item.tag));
        String hash=meta.getString("hash");
        File output=target.file(dest);
        String key=api.id+"|"+item.path+"|"+dest+"|"+item.tag+"|"+hash;
        String suffix=TransferIO.hex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        File part=new File(output.getParentFile(),".adbkike-"+suffix+".part");
        if(!part.getCanonicalFile().equals(part.getAbsoluteFile()))throw new IOException("Temporal inválido");
        api.download(item.path,part,item.size,item.tag,progress);
        try{TransferIO.verify(part,item.size,hash,progress);}
        catch(InterruptedIOException e){throw e;}
        catch(IOException e){part.delete();throw e;}
        progress.check();
        if(output.exists()&&!replace)throw new IOException("El destino ya existe");
        Os.rename(part.getPath(),output.getPath());
        return hash;
    }
}
