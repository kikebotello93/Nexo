using Kike;
using System.Net;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Buffers.Binary;

internal static class AndroidTests
{
    static void Check(bool pass,string message){
        if(!pass)throw new Exception(message);
        Console.WriteLine("PASS Android "+message);
    }
    static async Task<SslStream> Open(Trust trust,X509Certificate2 cert,int port,CancellationToken ct){
        var tcp=new TcpClient();
        await tcp.ConnectAsync(IPAddress.Loopback,port,ct);
        var tls=new SslStream(tcp.GetStream(),false,(_,c,_,_)=>c?.GetCertHashString(HashAlgorithmName.SHA256)==trust.Id);
        await tls.AuthenticateAsClientAsync(new SslClientAuthenticationOptions{
            TargetHost="localhost",ClientCertificates=new X509CertificateCollection{cert},AllowTlsResume=false
        },ct);
        await tls.WriteAsync("GET /receiver HTTP/1.1\r\nConnection: Upgrade\r\nUpgrade: adbkike-receiver-v1\r\n\r\n"u8.ToArray(),ct);
        return tls;
    }
    internal static async Task Denied(Trust trust,X509Certificate2 cert){
        using var server=new Server(trust);
        server.Listen(IPAddress.Loopback,41798);
        using var timer=new CancellationTokenSource(5000);
        using var tls=await Open(trust,cert,41798,timer.Token);
        int n;
        try{n=await tls.ReadAsync(new byte[1],timer.Token);}catch(IOException){n=0;}
        Check(n==0,"refused unknown/revoked receiver");
    }
    internal static async Task Run(Trust trust,X509Certificate2 phone,X509Certificate2 unknown){
        await Denied(trust,unknown);
        string peer=phone.GetCertHashString(HashAlgorithmName.SHA256);
        Check(trust.Phones.State(peer)=="Sin respuesta","no contact");
        trust.Phones.Off(peer);
        Check(trust.Phones.State(peer)=="Receptor apagado","explicit off");
        using var server=new Server(trust);
        server.Listen(IPAddress.Loopback,41797);
        using var timer=new CancellationTokenSource(7000);
        var ct=timer.Token;
        using(var tls=await Open(trust,phone,41797,ct)){
            var head=new byte["HTTP/1.1 101 Switching Protocols\r\nConnection: Upgrade\r\nUpgrade: adbkike-receiver-v1\r\n\r\n"u8.Length];
            await tls.ReadExactlyAsync(head,ct);
            async Task Reply(string json){
                var size=new byte[4];await tls.ReadExactlyAsync(size,ct);
                await tls.ReadExactlyAsync(new byte[BinaryPrimitives.ReadInt32BigEndian(size)],ct);
                var data=System.Text.Encoding.UTF8.GetBytes(json);
                BinaryPrimitives.WriteInt32BigEndian(size,data.Length);
                await tls.WriteAsync(size,ct);await tls.WriteAsync(data,ct);
            }
            await Reply("{\"ok\":true}");
            while(trust.Phones.State(peer)!="Disponible")await Task.Delay(10,ct);
            var call=trust.Phones.Call(peer,"info","",null,false,ct);
            await Reply("{\"ok\":true,\"info\":\"test\"}");
            Check((await call).GetProperty("info").GetString()=="test","pinned receiver online + info");
            using var output=new MemoryStream();
            var read=trust.Phones.Call(peer,"get","demo.txt",output,false,ct);
            await Reply("{\"ok\":true,\"size\":3}");await tls.WriteAsync("abc"u8.ToArray(),ct);
            await read;
            Check(output.ToArray().AsSpan().SequenceEqual("abc"u8),"stream");
        }
        void Reject(Action a){
            try{a();}catch(ArgumentException){return;}catch(UnauthorizedAccessException){return;}
            throw new Exception("unexpected argument");
        }
        foreach(string host in new[]{"8.8.8.8:5555","127.0.0.1:1234","10.1.2.3:5555 shell","10.1.2.3:0"})Reject(()=>AndroidAdb.Address(host));
        foreach(string name in new[]{"..","a/b","a\\b","x';id","a$(id)","foo\nbar","--;rm"})Reject(()=>AndroidAdb.Remote(name));
        Reject(()=>AndroidAdb.Package("foo.bar;id"));
        Check(AndroidAdb.Address("192.168.1.5:5555")=="192.168.1.5:5555"&&AndroidAdb.Remote("café 1.txt").EndsWith("café 1.txt"),"LAN + argument and path checks");
        string tmp="/data/local/tmp/adbkike-"+Guid.NewGuid().ToString("N")+".mp4";
        foreach(int s in new[]{-1,0,1,35,61})Reject(()=>AndroidAdb.CaptureCommand(s,tmp));
        Check(new[]{15,30,45,60}.All(s=>AndroidAdb.CaptureCommand(s,tmp).Contains($" {s} ")),"recording durations");
        int cleaned=0;
        foreach(bool fail in new[]{false,true}){
            try{await AndroidAdb.WithTemp(()=>fail?Task.FromException(new IOException()):Task.CompletedTask,()=>{cleaned++;return Task.CompletedTask;});}
            catch(IOException)when(fail){}
        }
        Check(cleaned==2,"cleanup on success and failure");
    }
}
