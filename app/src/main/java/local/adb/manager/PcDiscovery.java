package local.adb.manager;

import android.os.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.json.*;

final class PcDiscovery {
    interface Listener { void found(String id,String name,String hosts,int port); }
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final Set<DatagramSocket> sockets=ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    PcDiscovery(Listener listener){
        new Thread(()->{
            try{
                for(NetworkInterface nic:Collections.list(NetworkInterface.getNetworkInterfaces())){
                    if(closed)return;
                    if(!nic.isUp()||nic.isLoopback())continue;
                    for(InterfaceAddress subnet:nic.getInterfaceAddresses()){
                        InetAddress local=subnet.getAddress();
                        if(local instanceof Inet4Address&&local.isSiteLocalAddress()&&subnet.getBroadcast()!=null)
                            new Thread(()->query(subnet,listener),"NEXO UDP").start();
                    }
                }
            }catch(Exception ignored){ /* The saved endpoint and mDNS are independent. */ }
        },"NEXO LAN").start();
    }

    private static int bits(InetAddress ip){return ByteBuffer.wrap(ip.getAddress()).getInt();}
    private void query(InterfaceAddress subnet,Listener listener){
        int prefix=subnet.getNetworkPrefixLength();
        if(prefix<1||prefix>30||closed)return;
        int mask=-1<<(32-prefix);
        InetAddress local=subnet.getAddress();
        int network=bits(local)&mask;
        byte[] request="NEXO_DISCOVER_V1".getBytes(StandardCharsets.US_ASCII);
        try(DatagramSocket socket=new DatagramSocket(new InetSocketAddress(local,0))){
            sockets.add(socket);
            try{
                socket.setBroadcast(true);
                byte[] data=new byte[4096];
                Set<String> seen=new HashSet<>();
                for(int attempt=0;attempt<3&&!closed;attempt++){
                    socket.send(new DatagramPacket(request,request.length,subnet.getBroadcast(),41792));
                    long end=SystemClock.elapsedRealtime()+600;
                    while(!closed&&SystemClock.elapsedRealtime()<end){
                        DatagramPacket packet=new DatagramPacket(data,data.length);
                        socket.setSoTimeout((int)Math.max(1,end-SystemClock.elapsedRealtime()));
                        try{socket.receive(packet);}catch(SocketTimeoutException timeout){break;}
                        InetAddress peer=packet.getAddress();
                        if(packet.getPort()!=41792||!(peer instanceof Inet4Address)||!peer.isSiteLocalAddress()
                            ||(bits(peer)&mask)!=network||peer.equals(subnet.getBroadcast()))continue;
                        try{
                            JSONObject msg=new JSONObject(new String(data,0,packet.getLength(),StandardCharsets.UTF_8));
                            String id=msg.getString("pcId"),name=msg.optString("hostname","PC");
                            int port=msg.getInt("tcpPort");
                            if(!"nexo-pc".equals(msg.optString("type"))||msg.optInt("protocolVersion")!=1
                                ||!id.matches("[a-fA-F0-9]{64}")||port<1||port>65535||seen.size()>=64||!seen.add(id))continue;
                            Set<String> hosts=new LinkedHashSet<>();
                            hosts.add(peer.getHostAddress());
                            JSONArray ips=msg.optJSONArray("ips");
                            for(int i=0;ips!=null&&i<ips.length()&&hosts.size()<4;i++){
                                String ip=ips.optString(i);
                                if(!BridgeLink.local(ip))continue;
                                InetAddress alt=InetAddress.getByName(ip);
                                if(alt.isSiteLocalAddress()&&(bits(alt)&mask)==network&&!alt.equals(subnet.getBroadcast()))
                                    hosts.add(alt.getHostAddress());
                            }
                            ui.post(()->{if(!closed)listener.found(id,name,String.join(",",hosts),port);});
                        }catch(JSONException ignored){}
                    }
                }
            }finally{sockets.remove(socket);}
        }catch(Exception ignored){}
    }
    void close(){closed=true;for(DatagramSocket socket:sockets)socket.close();}
}
