using System.Buffers.Binary;
using System.Text;
using System.Text.Json;
namespace Kike;

// Dedicated reverse mTLS channel. Only Windows initiates operations after upgrade.
// Frames: uint32 big-endian + UTF-8 JSON, followed by exactly size bytes for get/put.
internal sealed class PhoneHub
{
    readonly Trust trust;
    readonly Dictionary<string,Channel> live=new();
    readonly HashSet<string> off=new();
    internal readonly HashSet<string> Revoked=new();
    internal PhoneHub(Trust trust){
        this.trust=trust;
        trust.Revoked+=peer=>{lock(this){
            Revoked.Add(peer);off.Remove(peer);
            if(live.Remove(peer,out var ch))ch.Close();
        }};
    }
    internal void Off(string peer){lock(this)if(trust.Known(peer))off.Add(peer);}
    internal string State(string peer){
        lock(this)return !trust.Known(peer)?"Revocado":live.ContainsKey(peer)?"Disponible":
            off.Contains(peer)?"Receptor apagado":"Sin respuesta";
    }
    internal async Task Serve(string peer,Stream stream,CancellationToken ct){
        if(!trust.Known(peer))throw new UnauthorizedAccessException();
        var channel=new Channel(stream,ct);
        try{
            using var init=CancellationTokenSource.CreateLinkedTokenSource(ct);
            init.CancelAfter(6000);
            await stream.WriteAsync("HTTP/1.1 101 Switching Protocols\r\nConnection: Upgrade\r\nUpgrade: adbkike-receiver-v1\r\n\r\n"u8.ToArray(),init.Token);
            await channel.Call("ping","",null,false,init.Token);
            lock(this){
                if(!trust.Known(peer))throw new UnauthorizedAccessException();
                if(live.TryGetValue(peer,out var old))old.Close();
                live[peer]=channel;off.Remove(peer);Revoked.Remove(peer);
            }
            while(true){
                await Task.Delay(3000,channel.Token);
                await channel.Call("ping","",null,false,channel.Token);
            }
        }finally{
            channel.Close();
            lock(this)if(live.GetValueOrDefault(peer)==channel)live.Remove(peer);
        }
    }
    internal Task<JsonElement> Call(string peer,string op,string name,Stream? file,bool replace,CancellationToken ct,Action<long,long>? progress=null){
        lock(this){
            if(!trust.Known(peer))throw new UnauthorizedAccessException();
            if(!live.TryGetValue(peer,out var ch))throw new IOException(State(peer));
            if(op is "get" or "put" or "delete")SafePath.Name(name);
            return ch.Call(op,name,file,replace,ct,progress);
        }
    }
    sealed class Channel(Stream stream,CancellationToken parent)
    {
        readonly SemaphoreSlim gate=new(1,1);
        readonly CancellationTokenSource closed=CancellationTokenSource.CreateLinkedTokenSource(parent);
        internal CancellationToken Token=>closed.Token;
        internal void Close()=>closed.Cancel();
        internal async Task<JsonElement> Call(string op,string name,Stream? file,bool replace,CancellationToken ct,Action<long,long>? progress=null){
            using var timeout=CancellationTokenSource.CreateLinkedTokenSource(ct,Token);
            var token=timeout.Token;
            await gate.WaitAsync(token);
            bool synced=false;
            try{
                timeout.CancelAfter(op=="ping"?6000:300000);
                var bytes=JsonSerializer.SerializeToUtf8Bytes(new {v=1,op,name,replace,size=op=="put"?file!.Length:0});
                var prefix=new byte[4];
                BinaryPrimitives.WriteInt32BigEndian(prefix,bytes.Length);
                await stream.WriteAsync(prefix,token);
                await stream.WriteAsync(bytes,token);
                async Task<JsonElement> Reply(){
                    await stream.ReadExactlyAsync(prefix,token);
                    int n=BinaryPrimitives.ReadInt32BigEndian(prefix);
                    if(n is <2 or >1048576)throw new InvalidDataException();
                    byte[] data=new byte[n];
                    await stream.ReadExactlyAsync(data,token);
                    var reply=JsonSerializer.Deserialize<JsonElement>(data);
                    if(!reply.GetProperty("ok").GetBoolean()){
                        synced=true;throw new IOException("Operación rechazada. Comprueba permisos, nombre, conflicto o espacio.");
                    }
                    return reply;
                }
                var result=await Reply();
                if(op=="put"){
                    await TransferMeter.Copy(file!,stream,file!.Length,token,progress);
                    result=await Reply();
                }else if(op=="get"){
                    long left=result.GetProperty("size").GetInt64();
                    if(left<0)throw new InvalidDataException();
                    await TransferMeter.Copy(stream,file!,left,token,progress);
                }
                synced=true;return result;
            }finally{if(!synced)Close();gate.Release();}
        }
    }
}

