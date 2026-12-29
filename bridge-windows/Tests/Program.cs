using Kike;
using System.Net;
using System.Net.WebSockets;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text.Json;

class Tests
{
    static void TestDiscovery(){
        var route=new LanDiscovery.Route(IPAddress.Parse("192.168.5.8"),IPAddress.Parse("255.255.252.0"),4);
        if(route.Broadcast.ToString()!="192.168.7.255"||
           !route.Accepts(IPAddress.Parse("192.168.4.9"),4)||
           route.Accepts(IPAddress.Parse("192.168.8.9"),4)||
           route.Accepts(IPAddress.Parse("192.168.5.9"),5)||
           route.Accepts(IPAddress.Loopback,4)||route.Accepts(IPAddress.Parse("169.254.1.1"),4))
            throw new Exception("LAN scope");
        if(!LanDiscovery.Request("NEXO_DISCOVER_V1"u8)||LanDiscovery.Request("NEXO_DISCOVER_V1 extra"u8))
            throw new Exception("UDP request");
        string id=new string('A',64);
        using var doc=JsonDocument.Parse(LanDiscovery.Metadata(id,41888,[route]));
        var obj=doc.RootElement;
        if(obj.EnumerateObject().Count()!=7||obj.GetProperty("type").GetString()!="nexo-pc"||
           obj.GetProperty("protocolVersion").GetInt32()!=1||obj.GetProperty("pcId").GetString()!=id||
           obj.GetProperty("hostname").GetString()!=Environment.MachineName||
           obj.GetProperty("os").GetString()!="Windows"||obj.GetProperty("tcpPort").GetInt32()!=41888||
           obj.GetProperty("ips")[0].GetString()!="192.168.5.8")throw new Exception("Discovery metadata");
        Console.WriteLine("PASS LAN subnet, adapter, request and public metadata");
    }
    static X509Certificate2 Identity()
    {
        using var ec=ECDsa.Create(ECCurve.NamedCurves.nistP256);
        using var tmp=new CertificateRequest("CN=BridgeTest",ec,HashAlgorithmName.SHA256)
            .CreateSelfSigned(DateTimeOffset.UtcNow.AddMinutes(-5),DateTimeOffset.UtcNow.AddDays(1));
        return new X509Certificate2(tmp.Export(X509ContentType.Pfx));
    }

    [System.Runtime.CompilerServices.MethodImpl(System.Runtime.CompilerServices.MethodImplOptions.NoInlining)]
    static WeakReference TestManagement(Trust trust,bool render){
        var view=new ManageWindow(trust,()=>trust.Invite(["127.0.0.1"],41792),"127.0.0.1:41792",trust.Folder){
            ShowInTaskbar=false,WindowStartupLocation=System.Windows.WindowStartupLocation.Manual,Left=-32000,Top=-32000};
        ((IManagement)view).Show();
        foreach(var section in new[]{"Dispositivos","Pantalla","Archivos","Capturas y grabaciones","Aplicaciones","Terminal","Red y vínculo"}){
            view.SelectPage(section);
            view.UpdateLayout();
            if(render){
                var surface=new System.Windows.Media.Imaging.RenderTargetBitmap(1180,780,96,96,System.Windows.Media.PixelFormats.Pbgra32);
                surface.Render(view);
                var png=new System.Windows.Media.Imaging.PngBitmapEncoder();
                png.Frames.Add(System.Windows.Media.Imaging.BitmapFrame.Create(surface));
                using var file=File.Create("build/wpf-"+section+".png");
                png.Save(file);
            }
        }
        view.GenerateCode();
        if(!trust.Pending)throw new Exception("QR");
        view.Close();
        if(view.IsVisible||trust.Pending)throw new Exception("UI cleanup");
        Console.WriteLine("PASS NEXO WPF navigation, QR and close");
        if(ManageWindow.Describe("POCO · Android 16 · 78% · 2048 MiB libres",true)!=("POCO","16","78%")||
           ManageWindow.Describe("TV\r\n12\r\n  level: 93\r\n",false)!=("TV","12","93%"))
            throw new Exception("device card");
        Console.WriteLine("PASS NEXO device info mTLS and ADB");
        return new WeakReference(view);
    }
    [STAThread]
    static void Main(string[] args)
    {
        if(args.Contains("--discovery-test")){TestDiscovery();return;}
        if(args.Contains("--utf8-test")){
            Console.OpenStandardOutput().Write("Mañana, café y ñ"u8);
            Console.OpenStandardError().Write("Conexión"u8);
            return;
        }
        if(args.Length==3&&args[0]=="--adb-info"){
            using var adb=new AndroidAdb(args[1],args[2]);
            using var timeout=new CancellationTokenSource(15000);
            adb.Open(timeout.Token).GetAwaiter().GetResult();
            adb.Connect(timeout.Token).GetAwaiter().GetResult();
            Console.WriteLine("ADB model: "+adb.Shell(timeout.Token,"getprop ro.product.model").GetAwaiter().GetResult());
            return;
        }
        if(args.Length==4&&args[0]=="--media"){
            using var frame=new Bitmap(640,360);
            using(var g=Graphics.FromImage(frame))g.Clear(Color.Teal);
            Environment.ExitCode=DesktopWorker.Run(args[1],args[2],int.Parse(args[3]),frame);
            return;
        }
        if(args.Contains("--codec")){
            using var image=new Bitmap(640,360);
            using var graphics=Graphics.FromImage(image);
            graphics.Clear(Color.Teal);
            foreach(int seconds in new[]{15,30,45,60}){
                string name=Path.GetFullPath(args[1]+"-"+seconds+".mp4");
                using(var writer=new Mp4()){
                    writer.Open(name,640,360);
                    for(int i=0;i<seconds*10;i++)writer.Write(image,i,1);
                    writer.Finish();
                }
                using var file=File.OpenRead(name);
                Captures.ValidateMp4(file);
                var bytes=File.ReadAllBytes(name);
                var text=System.Text.Encoding.ASCII.GetString(bytes);
                int at=text.IndexOf("mvhd",StringComparison.Ordinal);
                int Field(int pos)=>System.Buffers.Binary.BinaryPrimitives.ReadInt32BigEndian(bytes.AsSpan(at+pos));
                if(at<0||Field(20)!=seconds*Field(16)||!text.Contains("avc1")||text.Contains("soun"))throw new InvalidDataException();
                Console.WriteLine($"PASS H.264 synthetic {seconds}s, silent");
            }
            if(args.Contains("--dxgi"))DesktopWorker.Probe(Screen.PrimaryScreen!.DeviceName);
            return;
        }
        if(args.Contains("--profiles")) {
            foreach(var p in Tray.Profiles())
                Console.WriteLine("Category="+p.Category+" matched="+System.Net.NetworkInformation.NetworkInterface.GetAllNetworkInterfaces().Any(n=>Guid.TryParse(n.Id,out var id) && id==p.Id));
            return;
        }
        var root=Directory.CreateTempSubdirectory("bridge-test-");
        using var cert=Identity();
        var trust=new Trust(root.FullName,cert);
        var previousContext=SynchronizationContext.Current;
        var closedWindow=TestManagement(trust,args.Contains("--layout"));
        for(int i=0;i<6&&closedWindow.IsAlive;i++){
            System.Windows.Threading.Dispatcher.CurrentDispatcher.Invoke(()=>{},System.Windows.Threading.DispatcherPriority.ApplicationIdle);
            GC.Collect();GC.WaitForPendingFinalizers();GC.Collect();
        }
        if(closedWindow.IsAlive)throw new Exception("WPF window retained");
        Console.WriteLine("PASS WPF window released");
        SynchronizationContext.SetSynchronizationContext(previousContext);
        var probe=AndroidAdb.Utf8Process(Environment.ProcessPath!);
        probe.ArgumentList.Add("--utf8-test");
        using(var child=System.Diagnostics.Process.Start(probe)!){
            if(!child.WaitForExit(5000)||child.StandardOutput.ReadToEnd()!="Mañana, café y ñ"||
                child.StandardError.ReadToEnd()!="Conexión")throw new Exception("UTF-8");
            Console.WriteLine("PASS NEXO UTF-8 stdout and stderr");
        }
        using(var source=new MemoryStream(new byte[150001]))
        using(var target=new MemoryStream()){
            var counts=new List<long>();
            TransferMeter.Copy(source,target,150000,CancellationToken.None,(n,total)=>counts.Add(n)).GetAwaiter().GetResult();
            if(!counts.SequenceEqual(new long[]{0,65536,131072,150000})||source.Position!=150000||
                !TransferMeter.Format(500000,1000000,500).StartsWith("50%"))throw new Exception("progress");
            Console.WriteLine("PASS NEXO transfer counts and frame boundary");
        }
        if(args.Length==2 && args[0] is "--usb" or "--wifi" or "--files") {
            // Isolated tray instance. No access to production identities or peers.
            bool usb=args[0]=="--usb";
            DirectoryInfo? testFolder=null;
            if(args[0]=="--files"){
                testFolder=Directory.CreateTempSubdirectory("adbkike-probe-");
                trust.Shares.Toggle(trust.Shares.Add(testFolder.FullName));
                trust.Changed+=()=>{
                    foreach(var peer in trust.List())trust.Shares.Grant(peer.Key,true);
                };
            }
            using var tray=new Tray(trust,41792,usb);
            string path=Path.GetFullPath(args[1]);
            var timer=new System.Windows.Forms.Timer {Interval=500};
            string previous="";
            timer.Tick+=(_,_)=>{
                if(!File.Exists(path)) return;
                var op=File.ReadAllText(path).Trim();
                if(op==previous)return;
                previous=op;
                if(op.StartsWith("invite-")) {
                    var code=tray.AddPhone();
                    File.WriteAllText(path+".code",usb?code.Replace(":41792:",":41791:"):code);
                }
                if(op=="revoke") foreach(var peer in trust.List()) tray.Revoke(peer.Key);
                if(op=="exit") tray.ExitThread();
            };
            trust.Changed+=()=>Console.WriteLine("Peers="+trust.List().Length);
            timer.Start();
            Application.Run(tray);
            timer.Dispose();
            if(testFolder!=null&&!testFolder.EnumerateFileSystemInfos().Any())testFolder.Delete();
        } else Run(trust,root.FullName).GetAwaiter().GetResult();
        File.Delete(Path.Combine(root.FullName,"phones.json"));
        File.Delete(Path.Combine(root.FullName,"shares.json"));
        File.Delete(Path.Combine(root.FullName,"captures.json"));
        File.Delete(Path.Combine(root.FullName,"live.json"));
        var pending=Path.Combine(root.FullName,"pending");
        if(Directory.Exists(pending))Directory.Delete(pending);
        root.Delete();
        Application.ExitThread();
        Console.WriteLine("Profiles closed");
    }

    static async Task Run(Trust trust,string path)
    {
        InputTests.Run();
        var packets=new System.Collections.Concurrent.ConcurrentQueue<NativeInput.Input>();
        using var server=new Server(trust,packets.Enqueue);
        const int port=41793;
        server.Listen(IPAddress.Loopback,port);
        server.Listen(IPAddress.Parse("127.0.0.2"),port);
        using var phone=Identity();
        using var other=Identity();
        using var timeout=new CancellationTokenSource(TimeSpan.FromSeconds(25));
        var ct=timeout.Token;
        async Task<bool> Open(X509Certificate2 client,string token,string ip="127.0.0.1",string? pin=null)
        {
            using var ws=new ClientWebSocket();
            ws.Options.ClientCertificates.Add(client);
            ws.Options.RemoteCertificateValidationCallback=(_,c,_,_)=>c?.GetCertHashString(HashAlgorithmName.SHA256)==(pin??trust.Id);
            await ws.ConnectAsync(new Uri($"wss://{ip}:{port}/v1"),ct);
            long seq=0;
            var session=Guid.NewGuid().ToString();
            foreach(var type in new[]{"session.open","heartbeat","session.close"}) {
                seq++;
                var request=JsonSerializer.SerializeToUtf8Bytes(new {v=1,session,seq,target=trust.Id,type,payload=new {token,name="test"}});
                await ws.SendAsync(request.AsMemory(),WebSocketMessageType.Text,true,ct);
                byte[] data=new byte[4096];
                var reply=await ws.ReceiveAsync(data.AsMemory(),ct);
                using var json=JsonDocument.Parse(data.AsMemory(0,reply.Count));
                var m=json.RootElement;
                if(m.GetProperty("seq").GetInt64()!=seq || m.GetProperty("session").GetString()!=session ||
                    m.GetProperty("type").GetString()!=type || m.GetProperty("v").GetInt32()!=1 ||
                    m.GetProperty("target").GetString()!=trust.Id)throw new InvalidDataException();
                if(!m.GetProperty("payload").GetProperty("ok").GetBoolean())return false;
            }
            return true;
        }
        void Check(bool ok,string name) {
            if(!ok)throw new Exception(name);
            Console.WriteLine("PASS "+name);
        }
        string Issue(int ttl=120)=>trust.Invite(["127.0.0.1"],port,ttl).Split(':')[5];
        Check(!await Open(other,""),"unknown peer");
        if(Environment.GetEnvironmentVariable("ADBK_TEST_STORED")=="1") {
            var saved=new Trust(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"ADBkikeBridge"));
            using var persistedServer=new Server(saved);
            persistedServer.Listen(IPAddress.Loopback,41794);
            using var ws=new ClientWebSocket();
            ws.Options.ClientCertificates.Add(other);
            ws.Options.RemoteCertificateValidationCallback=(_,c,_,_)=>c?.GetCertHashString(HashAlgorithmName.SHA256)==saved.Id;
            await ws.ConnectAsync(new Uri("wss://127.0.0.1:41794/v1"),ct);
            Check(ws.State==WebSocketState.Open,"stored CNG identity TLS");
        }
        Check(!await Open(other,Issue(-1)),"expiry");
        var token=Issue();
        Check(await Open(phone,token),"pair + heartbeat + close");
        Check(!await Open(other,token),"single use");
        Check(await Open(phone,"","127.0.0.2"),"changed IP with same certificate");
        Check(new Trust(path,trust.Certificate).List().Length==1,"persisted trust");
        await InputTests.Timeout(trust,phone,packets,ct);
        try {await Open(phone,"",pin:"wrong");throw new Exception("pin accepted");}
        catch(WebSocketException) {Console.WriteLine("PASS pin mismatch");}
        await LiveTests.Run(trust,phone);
        await MediaTests.Run(trust,phone,path);
        await AndroidTests.Run(trust,phone,other);
        await FileTests.Run(trust,phone,other);
        Check(!await Open(phone,""),"revoked");
        await AndroidTests.Denied(trust,phone);
    }
}

