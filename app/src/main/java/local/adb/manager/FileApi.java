package local.adb.manager;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.net.ssl.SSLSocket;
import org.json.*;

// One bounded HTTP/1.1 request per pinned mutual TLS connection. No WSS worker.
final class FileApi {
    final String id,ip,alias;
    final int port;
    FileApi(String id,String ip,int port,String alias){this.id=id;this.ip=ip;this.port=port;this.alias=alias;}
    static class Status extends IOException {
        final int code;
        Status(int code){
            super(code==403?"Sin permiso":code==404?"No encontrado":code==409?"Conflicto en destino":
                code==412?"El origen cambió":code==422?"Datos o hash inválidos":"HTTPS "+code);
            this.code=code;
        }
    }
    static String encode(String s){return BridgeSocket.b64(s.getBytes(StandardCharsets.UTF_8));}
    static String line(InputStream in)throws IOException{
        StringBuilder b=new StringBuilder();
        while(b.length()<4096){
            int c=in.read();if(c<0)throw new EOFException("Conexión cerrada");
            if(c==10)return b.toString();
            if(c!=13)b.append((char)c);
        }
        throw new IOException("Cabecera excesiva");
    }
    static final class Response {
        final int code;
        final Map<String,String> fields=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Response(InputStream in)throws IOException{
            String[] tokens=line(in).split(" ");
            if(tokens.length<2||!"HTTP/1.1".equals(tokens[0]))throw new IOException("HTTP inválido");
            code=Integer.parseInt(tokens[1]);
            for(int i=0;i<40;i++){
                String field=line(in);if(field.isEmpty())return;
                int n=field.indexOf(':');if(n<=0)throw new IOException("Cabecera inválida");
                fields.put(field.substring(0,n),field.substring(n+1).trim());
            }
            throw new IOException("Demasiadas cabeceras");
        }
        long length()throws IOException{
            if(code!=200&&code!=206)throw new Status(code);
            return Long.parseLong(fields.get("Content-Length"));
        }
    }
    static class Cancel {
        volatile boolean cancelled;
        volatile BridgeSocket current;
        void cancel(){cancelled=true;BridgeSocket s=current;if(s!=null)s.close();}
        void check()throws IOException{if(cancelled||Thread.currentThread().isInterrupted())throw new InterruptedIOException("Cancelado");}
    }
    private final ThreadLocal<Cancel> task=new ThreadLocal<>();
    void bind(Cancel job){task.set(job);}
    private interface Exchange<T>{T run(InputStream in,OutputStream out)throws Exception;}
    private <T>T request(String route,String path,String headers,Exchange<T> action)throws Exception{
        Cancel c=task.get();
        try(BridgeSocket bridge=new BridgeSocket(id)){
            if(c!=null){c.current=bridge;c.check();}
            try(SSLSocket socket=bridge.openTls(ip,port,false)){
                socket.setSoTimeout(route.contains("/hash")||route.contains("/upload")||route.contains("/item")?1800000:60000);
                InputStream in=new BufferedInputStream(socket.getInputStream(),TransferIO.BLOCK);
                OutputStream out=socket.getOutputStream();
                String req=route+" HTTP/1.1\r\nHost: "+ip+":"+port+"\r\nConnection: close\r\nX-Path: "+
                    encode(path)+"\r\n"+headers+"\r\n";
                out.write(req.getBytes(StandardCharsets.US_ASCII));out.flush();
                return action.run(in,out);
            }
        } finally {if(c!=null)c.current=null;}
    }
    private JSONObject json(InputStream in)throws Exception{
        long n=new Response(in).length();
        if(n<0||n>16*1024*1024)throw new IOException("Listado excesivo");
        byte[] bytes=new byte[(int)n];new DataInputStream(in).readFully(bytes);
        return new JSONObject(new String(bytes,StandardCharsets.UTF_8));
    }
    JSONObject call(String route,String path,String headers)throws Exception{
        return request(route,path,headers,(in,out)->json(in));
    }
    void downloadMedia(String id,long size,OutputStream dest,TransferIO.Progress progress)throws Exception{
        request("GET /media/download","",MediaCheck.header(id),(in,out)->{
            Response response=new Response(in);
            if(response.length()!=size||response.code!=200)throw new IOException("Tamaño incorrecto");
            TransferIO.pump(in,dest,0,size,progress);
            return null;
        });
    }
    JSONObject list(String path)throws Exception{
        return call(path.isEmpty()?"GET /roots":"GET /list",path,"");
    }
    JSONObject stat(String path)throws Exception{
        try{return call("GET /stat",path,"");}
        catch(Status s){if(s.code==404)return null;throw s;}
    }
    static String match(String tag){return "If-Match: \""+tag+"\"\r\n";}
    void download(String path,File part,long total,String tag,TransferIO.Progress p)throws Exception{
        long start=part.length();
        if(start==total&&part.exists())return;
        String range=start>0?"Range: bytes="+start+"-\r\n":"";
        request("GET /download",path,match(tag)+range,(in,out)->{
            Response resp=new Response(in);
            if(resp.length()!=total-start || resp.code!=(start>0?206:200) ||
                !("\""+tag+"\"").equals(resp.fields.get("ETag")) ||
                start>0&&!("bytes "+start+"-"+(total-1)+"/"+total).equals(resp.fields.get("Content-Range")))
                throw new IOException("Origen o intervalo distinto");
            try(FileOutputStream target=new FileOutputStream(part,start>0)){
                TransferIO.pump(in,target,start,total,p);
                target.getFD().sync();
            }
            return null;
        });
    }
    void upload(String path,File src,long total,String sha,boolean replace,TransferIO.Progress p)throws Exception{
        String h="X-Size: "+total+"\r\nX-Sha256: "+sha+"\r\n";
        long start=call("GET /offset",path,h).getLong("offset");
        if(start<0||start>total)throw new IOException("Temporal inválido");
        request("PUT /upload",path,h+"X-Offset: "+start+"\r\nX-Replace: "+(replace?1:0)+
            "\r\nContent-Length: "+(total-start)+"\r\nExpect: 100-continue\r\n",(in,out)->{
            Response response=new Response(in);
            if(response.code!=100)throw new Status(response.code);
            try(FileInputStream source=new FileInputStream(src)){
                source.getChannel().position(start);
                TransferIO.pump(source,out,start,total,p);
            }
            JSONObject done=json(in);
            if(done.getLong("size")!=total||!sha.equals(done.getString("hash")))throw new IOException("Error de integridad");
            return null;
        });
    }
}
