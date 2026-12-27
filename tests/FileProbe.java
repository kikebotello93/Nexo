package local.adb.manager;
import android.app.Instrumentation;
import android.os.Bundle;
import java.io.*;
import java.util.*;
import org.json.*;

public final class FileProbe extends Instrumentation implements TransferIO.Progress{
    String invitation;
    boolean interrupt;
    public void check(){}
    public void update(long n,long total){
        if(interrupt&&n>=1048576)throw new java.util.concurrent.CancellationException();
    }
    public void onCreate(Bundle b){super.onCreate(b);invitation=b.getString("code");start();}
    public void onStart(){
        Bundle result=new Bundle();
        String stage="parse";
        try{
            String[] parts=invitation.split(":");
            String ip=parts[3].split(",")[0];
            stage="pair";
            try(BridgeSocket s=new BridgeSocket(parts[1])){
                s.connect(ip,Integer.parseInt(parts[2]),true);
                if(!s.exchange("session.open","token",parts[5],"name","FileProbe","capabilities",new JSONArray().put("files")))
                    throw new AssertionError();
                int port=s.response.getInt("filePort");
                if(port==0)throw new AssertionError();
                FileApi api=new FileApi(parts[1],ip,port,"PC");
                stage="roots";
                String root=api.list("").getJSONArray("items").getJSONObject(0).getString("id");
                String path=root+"/Mañana.txt";
                stage="stat absent";
                if(api.stat(path)!=null)throw new AssertionError();
                File src=new File(getContext().getCacheDir(),"source");
                File dst=new File(getContext().getCacheDir(),"dest");
                try(FileOutputStream out=new FileOutputStream(src)){
                    byte[] block=new byte[65536];new Random(193).nextBytes(block);
                    for(int i=0;i<128;i++)out.write(block);
                }
                String hash=TransferIO.hash(src,this);
                stage="cancel upload";
                interrupt=true;
                try{api.upload(path,src,src.length(),hash,false,this);throw new AssertionError();}
                catch(java.util.concurrent.CancellationException expected){}
                Thread.sleep(600);
                stage="offset";
                long offset=api.call("GET /offset",path,"X-Size: "+src.length()+"\r\nX-Sha256: "+hash+"\r\n").getLong("offset");
                if(offset<=0||offset>=src.length()||api.stat(path)!=null)throw new AssertionError();
                result.putLong("resumeBytes",offset);
                stage="resume upload";interrupt=false;
                api.upload(path,src,src.length(),hash,false,this);
                stage="etag";
                String tag=api.stat(path).getString("tag");
                if(!hash.equals(api.call("GET /hash",path,FileApi.match(tag)).getString("hash")))throw new AssertionError();
                stage="cancel download";interrupt=true;
                try{api.download(path,dst,src.length(),tag,this);throw new AssertionError();}
                catch(java.util.concurrent.CancellationException expected){}
                stage="range";interrupt=false;
                api.download(path,dst,src.length(),tag,this);
                TransferIO.verify(dst,src.length(),hash,this);
                stage="remove verified sample";
                api.call("DELETE /item",path,FileApi.match(tag)+"X-Sha256: "+hash+"\r\n");
                if(api.list(root).getJSONArray("items").length()!=0)throw new AssertionError();
                stage="move both directions";
                ExplorerStore local=new ExplorerStore(api,true,getContext().getCacheDir());
                ExplorerStore pc=new ExplorerStore(api,false);
                FileJobs jobs=new FileJobs(null,()->{});
                try{
                    jobs.enqueue(local,pc,local.stat("source"),root,true);
                    await(jobs);
                    if(src.exists()||pc.stat(root+"/source")==null)throw new AssertionError();
                    jobs.enqueue(pc,local,pc.stat(root+"/source"),"",true);
                    await(jobs);
                    TransferIO.verify(src,dst.length(),hash,this);
                    if(pc.stat(root+"/source")!=null)throw new AssertionError();
                    stage="delete guard";
                    api.upload(path,src,src.length(),hash,false,this);
                    try{
                        api.call("DELETE /item",path,"X-Sha256: "+new String(new char[64]).replace('\0','0')+"\r\n");
                        throw new AssertionError();
                    }catch(FileApi.Status expected){if(expected.code!=409)throw expected;}
                    if(!src.exists()||pc.stat(path)==null)throw new AssertionError();
                    pc.delete(pc.stat(path),hash);
                }finally{jobs.close();}
                result.putString("checks","PASS 8 MiB WSS + HTTPS upload / download + two interruptions + verified delete + queue moves both ways + preserved copies after refused delete");
            }
        }catch(Throwable error){
            result.putString("stage",stage);
            result.putString("failure",error.getClass().getSimpleName()+" at "+error.getStackTrace()[0]);
        }
        finish(0,result);
    }
    void await(FileJobs jobs)throws Exception{
        long deadline=android.os.SystemClock.elapsedRealtime()+120000;
        while(jobs.active()&&android.os.SystemClock.elapsedRealtime()<deadline)Thread.sleep(100);
        if(jobs.attention())throw new AssertionError();
    }
}
