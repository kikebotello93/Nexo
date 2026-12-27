using System.Net;
using System.Net.Security;
using System.Net.Sockets;
using System.Net.WebSockets;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace Kike;

internal sealed class Server(Trust trust, Action<NativeInput.Input>? emit=null) : IDisposable
{
    readonly CancellationTokenSource stop = new();
    public int FilePort {get;init;}
    readonly SemaphoreSlim limit = new(12);
    public void Dispose() => stop.Cancel();

    public void Listen(IPAddress address, int port)
    {
        var listener = new TcpListener(address,port);
        listener.Start();
        stop.Token.Register(listener.Stop);
        _ = Accept(listener);
    }

    async Task Accept(TcpListener listener)
    {
        while (!stop.IsCancellationRequested)
        {
            try {
                var client = await listener.AcceptTcpClientAsync(stop.Token).ConfigureAwait(false);
                if (!limit.Wait(0)) { client.Dispose(); continue; }
                _ = Serve(client);
            } catch when (stop.IsCancellationRequested) { return; }
        }
    }

    async Task Serve(TcpClient client)
    {
        client.NoDelay=true;
        InputQueue? input=null;
        bool controls=false, clipboard=false, media=false;
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(stop.Token);
        timeout.CancelAfter(10000);
        var ct=timeout.Token;
        string peer="";
        string? ticket=null;
        void Release()=>Interlocked.Exchange(ref input,null)?.Dispose();
        void Drop(string id) { if(id==peer) { timeout.Cancel(); client.Dispose(); } }
        using var cancel=ct.Register(()=>input?.Dispose());
        try
        {
            using var tls = new SslStream(client.GetStream(),false,(_,cert,_,_) => {
                if(cert==null) return false;
                peer=cert.GetCertHashString(HashAlgorithmName.SHA256);
                // TLS proves private key possession. No operation before the pin/token check.
                return true;
            });
            await tls.AuthenticateAsServerAsync(new SslServerAuthenticationOptions {
                ServerCertificate=trust.Certificate, ClientCertificateRequired=true,
                AllowRenegotiation=false, AllowTlsResume=false,
                EnabledSslProtocols=SslProtocols.Tls12 | SslProtocols.Tls13
            },ct);
            if (!tls.IsMutuallyAuthenticated || peer.Length==0) return;
            var upgrade=await Upgrade(tls,ct);
            if(upgrade!=null){
                if(!trust.Known(peer))return;
                trust.Revoked+=Drop;
                timeout.CancelAfter(Timeout.Infinite);
                if(upgrade[0]=="GET /live HTTP/1.1"){
                    await trust.Live.View(peer,tls,upgrade,((IPEndPoint)client.Client.LocalEndPoint!).Address,
                        ((IPEndPoint)client.Client.RemoteEndPoint!).Address,ct);
                }else await trust.Phones.Serve(peer,tls,ct);
                return;
            }
            using var socket=WebSocket.CreateFromStream(tls,true,null,Timeout.InfiniteTimeSpan);
            trust.Revoked+=Drop;
            string? session=null;
            long seq=0;
            byte[] data=new byte[4096];
            while(!ct.IsCancellationRequested)
            {
                var result=await socket.ReceiveAsync(data.AsMemory(),ct);
                if (!result.EndOfMessage || result.MessageType!=WebSocketMessageType.Text) return;
                using var doc=JsonDocument.Parse(data.AsMemory(0,result.Count));
                var m=doc.RootElement;
                var sid=m.GetProperty("session").GetString();
                var type=m.GetProperty("type").GetString();
                var p=m.GetProperty("payload");
                if(m.GetProperty("v").GetInt32()!=1 || m.GetProperty("target").GetString()!=trust.Id ||
                   m.GetProperty("seq").GetInt64()!=++seq || string.IsNullOrWhiteSpace(sid) || sid.Length>96 ||
                   p.ValueKind!=JsonValueKind.Object || session!=null && session!=sid) return;
                bool ok;
                string? text=null, error=null;
                object? mediaReply=null;
                if(session==null) {
                    if(type!="session.open") return;
                    session=sid;
                    ok=trust.Authorize(peer,p.TryGetProperty("token",out var t)?t.GetString()!:"",
                        p.TryGetProperty("name",out var n)?n.GetString()!:"Android");
                    controls=ok && p.TryGetProperty("capabilities",out var caps) &&
                        caps.EnumerateArray().Any(c=>c.GetString()=="input");
                    clipboard=controls && p.GetProperty("capabilities").EnumerateArray().Any(c=>c.GetString()=="clipboard");
                } else {
                    ok=trust.Known(peer);
                    if(ok && type is "capture.png" or "recording.start" or "recording.stop" or "capture.cancel"){
                        try{
                            if(!media)throw new UnauthorizedAccessException();
                            text=trust.Media.Command(peer,type,p);
                        }catch(Exception ex){
                            error=ex is InvalidDataException?ex.Message:ex is UnauthorizedAccessException?"Sin permiso":"Solicitud inválida o falta espacio";
                        }
                        mediaReply=new {ok,id=text,error,seconds=p.TryGetProperty("seconds",out var seconds)?seconds:(JsonElement?)null};
                    }else if(ok && type is not ("heartbeat" or "session.close")) {
                        if(!controls || type==null || ct.IsCancellationRequested)return;
                        if(type.StartsWith("clipboard.") && !clipboard)return;
                        if(type!="input.releaseAll") input??=new InputQueue(emit);
                        if(input!=null) {
                            ct.ThrowIfCancellationRequested();
                            try { text=await input.Dispatch(type,p); }
                            catch {error="input_failed";}
                            if(type=="input.releaseAll")Release();
                        }
                    }
                }
                if(ok && type is "heartbeat" or "session.open" &&
                    p.TryGetProperty("receiver",out var state)&&state.GetString()=="off")trust.Phones.Off(peer);
                object payload=mediaReply??new {ok,text,error};
                if(type=="session.open" && ok){
                    List<string> capabilities=[];
                    if(p.TryGetProperty("capabilities",out var rc)&&rc.EnumerateArray().Any(c=>c.GetString()=="receiver"))capabilities.Add("receiver");
                    if(controls)capabilities.Add("input");
                    if(clipboard)capabilities.Add("clipboard");
                    if(FilePort>0 && trust.CanFiles(peer) && p.TryGetProperty("capabilities",out var requested)
                        && requested.EnumerateArray().Any(c=>c.GetString()=="files"))capabilities.Add("files");
                    if(FilePort>0 && trust.Media.Allowed(peer) && p.TryGetProperty("capabilities",out var wanted)){
                        var names=wanted.EnumerateArray().Select(x=>x.GetString()).ToArray();
                        media=names.Contains("capture")&&names.Contains("recording");
                        if(media)capabilities.AddRange(["capture","recording"]);
                    }
                    if(controls&&trust.Live.Allowed(peer)&&p.GetProperty("capabilities").EnumerateArray().Any(c=>c.GetString()=="live")){
                        ticket=trust.Live.Register(peer,Release,ct);
                        capabilities.Add("live");
                    }
                    payload=new {ok,capabilities,liveTicket=ticket,monitors=ticket==null?null:Captures.Monitors(),preferred=ticket==null?null:trust.Media.Options.Monitor,name=Environment.MachineName,filePort=media||capabilities.Contains("files")?FilePort:0};
                }
                var reply=JsonSerializer.SerializeToUtf8Bytes(new { v=1,session,seq,target=trust.Id,type,payload });
                await socket.SendAsync(reply.AsMemory(),WebSocketMessageType.Text,true,ct);
                if (!ok || type=="session.close") {
                    await socket.CloseOutputAsync(WebSocketCloseStatus.NormalClosure,"",ct);
                    return;
                }
                timeout.CancelAfter(controls?5000:45000);
            }
        }
        catch(Exception ex) { System.Diagnostics.Debug.WriteLine(ex.GetType().Name); }
        finally { trust.Revoked-=Drop; trust.Live.Remove(ticket); Release(); client.Dispose(); limit.Release(); }
    }

    static async Task<string[]?> Upgrade(Stream tls,CancellationToken ct)
    {
        byte[] buf=new byte[8192];
        int i=0;
        do {
            await tls.ReadExactlyAsync(buf.AsMemory(i++,1),ct);
        } while (i<4 || !buf.AsSpan(i-4,4).SequenceEqual("\r\n\r\n"u8));
        var lines=Encoding.ASCII.GetString(buf,0,i).Split("\r\n",StringSplitOptions.RemoveEmptyEntries);
        if(lines[0]=="GET /receiver HTTP/1.1" && lines.Contains("Upgrade: adbkike-receiver-v1"))return lines;
        if(lines[0]=="GET /live HTTP/1.1" && lines.Contains("Upgrade: adbkike-live-v1"))return lines;
        var h=lines.Skip(1).Select(l=>l.Split(':',2)).ToDictionary(a=>a[0],a=>a[1].Trim(),StringComparer.OrdinalIgnoreCase);
        if(lines[0]!="GET /v1 HTTP/1.1" || h["Sec-WebSocket-Version"]!="13" ||
            !h["Upgrade"].Equals("websocket",StringComparison.OrdinalIgnoreCase) ||
            !h["Connection"].Split(',').Any(v=>v.Trim().Equals("Upgrade",StringComparison.OrdinalIgnoreCase)) ||
            Convert.FromBase64String(h["Sec-WebSocket-Key"]).Length!=16) throw new InvalidDataException();
        string accept=Convert.ToBase64String(SHA1.HashData(Encoding.ASCII.GetBytes(
            h["Sec-WebSocket-Key"]+"258EAFA5-E914-47DA-95CA-C5AB0DC85B11")));
        await tls.WriteAsync(Encoding.ASCII.GetBytes("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: "+accept+"\r\n\r\n"),ct);
        return null;
    }
}
