using Kike;
using System.Net;
using System.Net.Http;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text.Json;
using System.Net.WebSockets;

static class MediaTests {
    internal static async Task Run(Trust trust,X509Certificate2 phone,string path){
        var m=trust.Media;
        string peer=phone.GetCertHashString(HashAlgorithmName.SHA256);
        void Check(bool valid,string test){
            if(!valid)throw new Exception(test);
            Console.WriteLine("PASS media "+test);
        }
        var monitor=Captures.Monitors().First();
        var payload=new {monitor,keep=false};
        string Start()=>m.Command(peer,"capture.png",JsonSerializer.SerializeToElement(payload));
        Check(new[]{15,30,45,60}.All(Captures.Duration)&&!Captures.Duration(35),"15/30/45/60, no 35");
        try{Start();throw new Exception();}catch(UnauthorizedAccessException){Check(true,"off by default");}
        m.Grant(peer,true);
        using var server=new FileServer(trust);
        server.Listen(IPAddress.Loopback,41896);
        using var control=new Server(trust){FilePort=41896};
        control.Listen(IPAddress.Loopback,41796);
        var handler=new HttpClientHandler{UseProxy=false,ServerCertificateCustomValidationCallback=(_,c,_,_)=>c?.GetCertHashString(HashAlgorithmName.SHA256)==trust.Id};
        handler.ClientCertificates.Add(phone);
        using var client=new HttpClient(handler){BaseAddress=new Uri("https://127.0.0.1:41896/")};
        using var ws=new ClientWebSocket();
        ws.Options.ClientCertificates.Add(phone);
        ws.Options.RemoteCertificateValidationCallback=(_,c,_,_)=>c?.GetCertHashString(HashAlgorithmName.SHA256)==trust.Id;
        using var timeout=new CancellationTokenSource(15000);
        var ct=timeout.Token;
        await ws.ConnectAsync(new Uri("wss://127.0.0.1:41796/v1"),ct);
        int seq=0;
        async Task<JsonElement> Send(string type,object args){
            var data=JsonSerializer.SerializeToUtf8Bytes(new {v=1,session="clip",target=trust.Id,seq=++seq,type,payload=args});
            await ws.SendAsync(data.AsMemory(),WebSocketMessageType.Text,true,ct);
            byte[] buf=new byte[4096];
            var reply=await ws.ReceiveAsync(buf.AsMemory(),ct);
            return JsonSerializer.Deserialize<JsonElement>(buf.AsSpan(0,reply.Count)).GetProperty("payload");
        }
        var hello=await Send("session.open",new {capabilities=new[]{"capture","recording","files"}});
        Check(hello.GetProperty("capabilities").GetArrayLength()==2&&hello.GetProperty("filePort").GetInt32()==41896,"WSS isolated negotiation");
        Check((await client.GetAsync("roots")).StatusCode==HttpStatusCode.Forbidden,"media does not grant roots");
        Check((await Send("recording.start",new {monitor,keep=false,seconds=35})).GetProperty("error").ValueKind==JsonValueKind.String,"35 rejected on wire");
        var bytes=RandomNumberGenerator.GetBytes(4*1048576);
        var gate=new TaskCompletionSource();
        m.TestProducer=async(j,file)=>{await gate.Task;await File.WriteAllBytesAsync(file,bytes);};
        string id=(await Send("capture.png",payload)).GetProperty("id").GetString()!;
        var job=m.List().Single();
        Check(job.State=="requested","requested");
        Check(!m.BeginView(),"viewer refused during capture");
        gate.SetResult();
        async Task Wait(Captures.Job j,string state){
            while(j.State!=state)await Task.Delay(20,ct);
        }
        await Wait(job,"ready");
        Check(new Trust(path,trust.Certificate).Media.List().Single().Id==id,"ready survives restart");
        async Task<HttpResponseMessage> Request(string? hash=null){
            using var r=new HttpRequestMessage(hash==null?HttpMethod.Get:HttpMethod.Post,hash==null?"media/download":"media/confirm");
            r.Headers.Add("X-Id",id);
            if(hash!=null)r.Headers.Add("X-Sha256",hash);
            return await client.SendAsync(r,HttpCompletionOption.ResponseHeadersRead,ct);
        }
        Check((await Request(job.Hash)).StatusCode==HttpStatusCode.UnprocessableEntity,"no premature ack");
        using(var partial=await Request()){partial.EnsureSuccessStatusCode();(await partial.Content.ReadAsStreamAsync()).ReadByte();}
        await Wait(job,"ready");
        Check((await client.GetStringAsync("media")).Contains(id),"interrupted transfer retained");
        using var download=await Request();
        string hash=Convert.ToHexString(SHA256.HashData(await download.Content.ReadAsByteArrayAsync()));
        Check(hash==job.Hash&&hash==Convert.ToHexString(SHA256.HashData(bytes)),"HTTPS SHA256");
        Check((await Request("bad")).StatusCode==HttpStatusCode.UnprocessableEntity&&File.Exists(m.PathOf(job)),"bad digest retained");
        Check((await Request(hash)).IsSuccessStatusCode&&job.State=="cleanup"&&!File.Exists(m.PathOf(job)),"verified cleanup");
        m.Configure(m.Options with {MiB=1});
        Start();job=m.List().Single();await Wait(job,"error");
        Check(job.Error.Contains("Cuota")&&!File.Exists(m.PathOf(job)),"quota");
        m.Sweep(true);m.Configure(m.Options with {MiB=512});
        Start();job=m.List().Single();await Wait(job,"ready");job.Created=DateTime.UtcNow.AddDays(-2);m.Sweep();
        Check(!File.Exists(m.PathOf(job)),"expiry");
        m.TestProducer=null;
        var clip=new {monitor,keep=true,seconds=15};
        string recording=m.Command(peer,"recording.start",JsonSerializer.SerializeToElement(clip));
        var session=m.List().Single();
        await Wait(session,"recording");
        await Task.Delay(600);
        m.Command(peer,"recording.stop",JsonSerializer.SerializeToElement(new{id=recording}));
        await Wait(session,"ready");
        var copy=Path.Combine(m.Options.Output,session.Name);
        Check(File.Exists(copy)&&File.ReadAllBytes(copy).SequenceEqual(File.ReadAllBytes(m.PathOf(session))),"manual stop + MP4 copy");
        m.Sweep(true);Check(File.Exists(copy),"cleanup preserves copy");
        File.Delete(copy);Directory.Delete(m.Options.Output);
        recording=m.Command(peer,"recording.start",JsonSerializer.SerializeToElement(clip));
        session=m.List().Single();
        await Wait(session,"recording");
        m.Command(peer,"capture.cancel",JsonSerializer.SerializeToElement(new{id=recording}));
        await Wait(session,"cancelled");
        Check(!File.Exists(m.PathOf(session)),"cancel discards partial");
        m.Sweep(true);
        var names=new HashSet<string>();
        for(int i=1;i<=2;i++){
            id=(await Send("capture.png",payload)).GetProperty("id").GetString()!;
            session=m.List().Single();
            await Wait(session,"ready");
            using var png=await Request();
            var encoded=await png.Content.ReadAsByteArrayAsync();
            using var image=new Bitmap(new MemoryStream(encoded));
            Check(image.Width==640&&image.Height==360&&session.Size==encoded.Length&&encoded.Length>8
                &&encoded.AsSpan(0,8).SequenceEqual(new byte[]{137,80,78,71,13,10,26,10})&&names.Add(session.Name),
                $"PNG {i} valid and unique");
            var digest=Convert.ToHexString(SHA256.HashData(encoded));
            Check((await Request(digest)).IsSuccessStatusCode&&m.List().Length==0,$"PNG {i} acknowledged and released");
        }
        m.Grant(peer,false);
        Check((await Send("capture.png",payload)).GetProperty("error").GetString()=="Sin permiso","permission removed during session");
        try{Check(!(await client.GetAsync("media")).IsSuccessStatusCode,"HTTPS denied");}
        catch(HttpRequestException){Check(true,"HTTPS denied");}
    }
}
