package local.adb.manager;

import android.content.Context;
import android.net.*;
import android.net.nsd.*;
import android.os.Handler;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

final class LanScanner {
    interface Result { void found(String ip,int port,String service,String description); }
    private final Handler ui=new Handler();
    private final ExecutorService pool=Executors.newFixedThreadPool(24);
    private final List<NsdManager.DiscoveryListener> listeners=new ArrayList<>();
    private final Queue<NsdServiceInfo> pending=new ArrayDeque<>();
    private final NsdManager nsd;
    private final Result result;
    private boolean resolving;
    private volatile boolean closed;

    LanScanner(Context context,Result result){
        this.result=result;
        nsd=context.getSystemService(NsdManager.class);
        for(String type:new String[]{"_adb-tls-connect._tcp.","_adb._tcp.","_googlecast._tcp."}){
            NsdManager.DiscoveryListener listener=new NsdManager.DiscoveryListener(){
                public void onDiscoveryStarted(String t){}
                public void onDiscoveryStopped(String t){}
                public void onStartDiscoveryFailed(String t,int error){}
                public void onStopDiscoveryFailed(String t,int error){}
                public void onServiceLost(NsdServiceInfo s){}
                public void onServiceFound(NsdServiceInfo s){
                    ui.post(()->{if(!closed){pending.add(s);resolve();}});
                }
            };
            try{
                nsd.discoverServices(type,NsdManager.PROTOCOL_DNS_SD,listener);
                listeners.add(listener);
            }catch(RuntimeException ignored){}
        }
        ConnectivityManager cm=context.getSystemService(ConnectivityManager.class);
        for(Network network:cm.getAllNetworks()){
            NetworkCapabilities caps=cm.getNetworkCapabilities(network);
            LinkProperties props=cm.getLinkProperties(network);
            if(caps==null||props==null||!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))continue;
            for(LinkAddress a:props.getLinkAddresses()){
                if(a.getAddress() instanceof Inet4Address&&a.getAddress().isSiteLocalAddress()){
                    sweep(network,a);
                    return;
                }
            }
        }
    }
    private void sweep(Network network,LinkAddress link){
        int self=ByteBuffer.wrap(link.getAddress().getAddress()).getInt();
        int mask=-1 << (32-Math.max(20,link.getPrefixLength()));
        for(int n=(self&mask)+1;n<(self|~mask);n++){
            if(n==self)continue;
            byte[] bytes=ByteBuffer.allocate(4).putInt(n).array();
            pool.execute(()->{
                if(closed)return;
                try(Socket socket=new Socket()){
                    network.bindSocket(socket);
                    InetAddress address=InetAddress.getByAddress(bytes);
                    socket.connect(new InetSocketAddress(address,5555),350);
                    ui.post(()->{if(!closed)result.found(address.getHostAddress(),5555,"","");});
                }catch(Exception ignored){}
            });
        }
    }
    private static String txt(NsdServiceInfo s,String key){
        byte[] data=s.getAttributes().get(key);
        return data==null?"":new String(data,StandardCharsets.UTF_8);
    }
    private void resolve(){
        if(resolving||closed||pending.isEmpty())return;
        resolving=true;
        try{
            nsd.resolveService(pending.remove(),new NsdManager.ResolveListener(){
                public void onResolveFailed(NsdServiceInfo s,int error){ui.post(()->next());}
                public void onServiceResolved(NsdServiceInfo s){
                    ui.post(()->{
                        next();
                        if(closed||!(s.getHost() instanceof Inet4Address)||!s.getHost().isSiteLocalAddress())return;
                        boolean cast=s.getServiceType().contains("googlecast");
                        result.found(s.getHost().getHostAddress(),cast?0:s.getPort(),s.getServiceName(),
                            cast?(txt(s,"fn")+" "+txt(s,"md")).trim():"");
                    });
                }
            });
        }catch(RuntimeException ignored){ui.post(this::next);}
    }
    private void next(){resolving=false;resolve();}
    void close(){
        closed=true;
        pool.shutdownNow();
        pending.clear();
        for(NsdManager.DiscoveryListener listener:listeners)
            try{nsd.stopServiceDiscovery(listener);}catch(RuntimeException ignored){}
        listeners.clear();
    }
}
