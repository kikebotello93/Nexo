using System.Net;
using System.Net.Sockets;
using System.Text.Json;

namespace Kike;

internal sealed class LanDiscovery : IDisposable
{
    internal const int Port=41792;
    internal record Route(IPAddress Address,IPAddress Mask,int Index)
    {
        internal IPAddress Broadcast => new(Address.GetAddressBytes()
            .Zip(Mask.GetAddressBytes(),(a,m)=>(byte)(a|~m)).ToArray());
        internal bool Accepts(IPAddress source,int index) =>
            index==Index && !source.Equals(Address) && !source.Equals(Broadcast)
            && Tray.IsLocal(source) && Tray.SameSubnet(Address,source,Mask);
    }

    readonly Socket socket=new(AddressFamily.InterNetwork,SocketType.Dgram,ProtocolType.Udp);
    readonly CancellationTokenSource stop=new();
    readonly Route[] routes;
    readonly byte[] message;
    internal static byte[] Metadata(string pcId,int tcpPort,Route[] routes) =>
        JsonSerializer.SerializeToUtf8Bytes(new {
            type="nexo-pc",protocolVersion=1,pcId,hostname=Environment.MachineName,
            os="Windows",tcpPort,ips=routes.Select(r=>r.Address.ToString()).Distinct().ToArray()
        });

    internal LanDiscovery(string id,int tcpPort,Route[] routes)
    {
        this.routes=routes;
        message=Metadata(id,tcpPort,routes);
        try {
            socket.ExclusiveAddressUse=true;
            socket.EnableBroadcast=true;
            socket.SetSocketOption(SocketOptionLevel.IP,SocketOptionName.PacketInformation,true);
            socket.SetSocketOption(SocketOptionLevel.IP,SocketOptionName.IpTimeToLive,1);
            // Windows can report ICMP errors from earlier UDP sends on the next receive.
            if(OperatingSystem.IsWindows())socket.IOControl(unchecked((int)0x9800000C),new byte[4],null);
            socket.Bind(new IPEndPoint(IPAddress.Any,Port));
            _=Receive(stop.Token);
            _=Announce(stop.Token);
        } catch { Dispose();throw; }
    }

    internal static bool Request(ReadOnlySpan<byte> bytes)=>bytes.SequenceEqual("NEXO_DISCOVER_V1"u8);

    async Task Receive(CancellationToken ct)
    {
        byte[] buffer=new byte[256];
        EndPoint any=new IPEndPoint(IPAddress.Any,0);
        long reset=0;
        int budget=0;
        while(!ct.IsCancellationRequested){
            try {
                var packet=await socket.ReceiveMessageFromAsync(buffer,SocketFlags.None,any,ct);
                var peer=(IPEndPoint)packet.RemoteEndPoint;
                if(!Request(buffer.AsSpan(0,packet.ReceivedBytes)) ||
                   !routes.Any(r=>r.Accepts(peer.Address,packet.PacketInformation.Interface)))continue;
                long now=Environment.TickCount64;
                if(now>=reset){reset=now+1000;budget=20;}
                if(budget<=0)continue;
                budget--;
                await socket.SendToAsync(message,SocketFlags.None,peer,ct);
            } catch(OperationCanceledException){return;}
              catch(ObjectDisposedException){return;}
              catch(SocketException){await Task.Delay(50);}
        }
    }

    async Task Announce(CancellationToken ct)
    {
        using var timer=new PeriodicTimer(TimeSpan.FromSeconds(3));
        try {
            do {
                foreach(var route in routes){
                    try {
                        using var sender=new UdpClient(new IPEndPoint(route.Address,0)){EnableBroadcast=true,Ttl=1};
                        await sender.SendAsync(message,new IPEndPoint(route.Broadcast,Port),ct);
                    } catch(SocketException){ /* One lost adapter must not suppress other LANs. */ }
                }
            } while(await timer.WaitForNextTickAsync(ct));
        } catch(OperationCanceledException){}
    }

    public void Dispose(){
        stop.Cancel();
        socket.Dispose();
        stop.Dispose();
    }
}
