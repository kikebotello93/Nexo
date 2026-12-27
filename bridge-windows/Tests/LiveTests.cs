using System.Buffers.Binary;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using Kike;

internal static class LiveTests
{
    // One ACK followed by a silent client. Writes must not cause further reads from the worker.
    sealed class SlowClient:MemoryStream{
        int calls;
        public override async ValueTask<int> ReadAsync(Memory<byte> buffer,CancellationToken ct=default){
            if(calls++==0){buffer.Span[0]=1;return 1;}
            await Task.Delay(Timeout.Infinite,ct);
            return 0;
        }
    }
    internal static async Task Run(Trust trust,X509Certificate2 phone){
        static void Check(bool ok,string label){
            if(!ok)throw new Exception(label);
            Console.WriteLine("PASS live "+label);
        }
        var pin=phone.GetCertHashString(HashAlgorithmName.SHA256);
        Check(!trust.Live.Allowed(pin),"off by default");
        try{trust.Live.Register(pin,()=>{},default);throw new Exception("no grant");}catch(UnauthorizedAccessException){}
        trust.Live.Grant(pin,true);
        Check(trust.Live.Allowed(pin)&&!trust.Media.Allowed(pin)&&!trust.CanFiles(pin),"independent permission");
        Check(trust.Media.BeginView()&&!trust.Media.BeginView(),"exclusive resource");trust.Media.EndView();
        trust.Live.Grant(pin,false);
        Check(!trust.Live.Allowed(pin),"withdrawal");
        Check(LiveAccess.Valid(720,15)&&LiveAccess.Valid(1080,30)&&!LiveAccess.Valid(2160,30)&&!LiveAccess.Valid(720,60),"limits");
        var header=new byte[12];
        BinaryPrimitives.WriteInt32BigEndian(header,LiveAccess.MaxFrame+1);
        try{LiveAccess.Size(header);throw new Exception("too large");}catch(InvalidDataException){}
        BinaryPrimitives.WriteInt32BigEndian(header,-1);
        try{LiveAccess.Size(header);throw new Exception("negative");}catch(InvalidDataException){}
        Check(LiveAccess.MaxFrame==4194304,"frame bound");
        using var source=new MemoryStream(new byte[24]);
        using var request=new MemoryStream();
        using var peer=new SlowClient();
        using var timeout=new CancellationTokenSource();
        var pumping=LiveAccess.Pump(request,source,peer,timeout,()=>true);
        await Task.Delay(80);
        Check(source.Position==12&&peer.Length==12&&request.Length==1,"backpressure one frame");
        timeout.Cancel();
        try{await pumping;throw new Exception("still reading");}catch(OperationCanceledException){}
        Check(pumping.IsCanceled,"cancel pending read");
        Check(Scrcpy.Find("")==""&&Scrcpy.Find(trust.Folder)=="","missing scrcpy");
        string marker=Path.Combine(trust.Folder,"scrcpy.exe");
        File.WriteAllBytes(marker,[]);
        try{Check(Scrcpy.Find(trust.Folder)==marker,"local PATH discovery without launching");}
        finally{File.Delete(marker);}
        string ip="192.168.1.5:5555";
        var args=Scrcpy.Arguments("scrcpy 3.2","  -s, --serial=serial\n    --no-audio\n",ip);
        Check(args.SequenceEqual(new[]{"-s",ip,"--no-audio"}),"serial + supported mute");
        const string help="  -s, --serial=serial\r\n    --no-audio\r\n  -S, --turn-screen-off\r\n";
        Check(Scrcpy.Arguments("scrcpy 3.2",help,ip).SequenceEqual(args),"scrcpy screen off disabled by default");
        Check(Scrcpy.Arguments("scrcpy 3.2",help,ip,true).SequenceEqual(args.Append("--turn-screen-off")),"scrcpy screen off supported");
        try{
            Scrcpy.Arguments("scrcpy 3.2",help.Replace("--turn-screen-off","--turn-screen-off-extra"),ip,true);
            throw new Exception("unsupported screen off accepted");
        }catch(InvalidDataException e){
            Check(e.Message.Contains("Desmarca «Abrir con pantalla apagada»"),"scrcpy screen off unsupported");
        }
        Check(Scrcpy.Arguments("scrcpy 1.24"," -s serial",ip).Length==2,"legacy silent");
        try{Scrcpy.Arguments("scrcpy 2.4","-s serial",ip);throw new Exception("audio risk");}catch(InvalidDataException){}
        Check(true,"refuse unverifiable audio");
    }
}
