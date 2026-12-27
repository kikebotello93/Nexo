using System.Diagnostics;
using System.Net;
using System.Net.Sockets;
using System.Text.RegularExpressions;
namespace Kike;

// One private loopback server per operation. Never kill the user's adb server.
internal sealed class AndroidAdb(string exe,string endpoint):IDisposable
{
    Process? daemon;
    int port;
    CancellationTokenRegistration killServer;
    internal static string Address(string input){
        var parts=input.Split(':');
        if(parts.Length!=2||!IPAddress.TryParse(parts[0],out var ip)||ip.AddressFamily!=AddressFamily.InterNetwork||
            ip.ToString()!=parts[0]||!ushort.TryParse(parts[1],out var p)||p==0||p.ToString()!=parts[1])throw new ArgumentException("Usa IPv4 privada:puerto");
        var b=ip.GetAddressBytes();
        if(!(b[0]==10||b[0]==192&&b[1]==168||b[0]==172&&b[1]>=16&&b[1]<=31))throw new ArgumentException("Solo LAN privada");
        return input;
    }
    internal static string Package(string name)=>Regex.IsMatch(name,@"\A[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+\z")?
        name:throw new ArgumentException("Paquete inválido");
    internal static string Remote(string name){
        SafePath.Name(name);
        if(!Regex.IsMatch(name,@"\A[\p{L}\p{N}_ .()\-]+\z"))throw new ArgumentException("Nombre incompatible con ADB");
        return "/sdcard/Download/"+name;
    }
    internal static string CaptureCommand(int seconds,string temp){
        if(!Regex.IsMatch(temp,@"\A/data/local/tmp/adbkike-[0-9a-f]{32}\.(png|mp4)\z"))throw new ArgumentException();
        if(seconds==0&&temp.EndsWith(".png"))return "screencap -p "+temp;
        if(!Captures.Duration(seconds)||!temp.EndsWith(".mp4"))throw new ArgumentException("Duración inválida");
        return $"screenrecord --time-limit {seconds} {temp}";
    }
    internal static ProcessStartInfo Utf8Process(string path)=>new(path){UseShellExecute=false,CreateNoWindow=true,
            StandardOutputEncoding=System.Text.Encoding.UTF8,StandardErrorEncoding=System.Text.Encoding.UTF8,
            StandardInputEncoding=new System.Text.UTF8Encoding(false),RedirectStandardInput=true,RedirectStandardOutput=true,RedirectStandardError=true};
    Process Start(params string[] args){
        var start=Utf8Process(exe);
        foreach(var key in new[]{"ADB_SERVER_SOCKET","ANDROID_ADB_SERVER_PORT","ANDROID_SERIAL","ANDROID_ADB_SERVER_ADDRESS"})
            start.Environment.Remove(key);
        start.Environment["ADB_MDNS_AUTO_CONNECT"]="";
        foreach(var arg in args)start.ArgumentList.Add(arg);
        return Process.Start(start)??throw new IOException("No se pudo iniciar adb.exe");
    }
    static void End(Process p){
        if(!p.HasExited){try{p.Kill(true);}catch(InvalidOperationException){}p.WaitForExit(3000);}
    }
    public void Dispose(){killServer.Dispose();if(daemon!=null){End(daemon);daemon.Dispose();daemon=null;}}
    internal async Task Open(CancellationToken ct){
        Address(endpoint);
        if(!Path.IsPathFullyQualified(exe)||!File.Exists(exe)||!Path.GetFileName(exe).Equals("adb.exe",StringComparison.OrdinalIgnoreCase))
            throw new IOException("Selecciona adb.exe de Platform Tools");
        using(var listener=new TcpListener(IPAddress.Loopback,0)){
            listener.Start();port=((IPEndPoint)listener.LocalEndpoint).Port;
        }
        daemon=Start("-P",port.ToString(),"--one-device","ADBkikeLAN","server","nodaemon");
        _=daemon.StandardError.BaseStream.CopyToAsync(Stream.Null);
        _=daemon.StandardOutput.BaseStream.CopyToAsync(Stream.Null);
        for(int i=0;i<60;i++){
            ct.ThrowIfCancellationRequested();
            if(daemon.HasExited)break;
            using var sock=new TcpClient();
            try{await sock.ConnectAsync(IPAddress.Loopback,port,ct);return;}
            catch(SocketException){await Task.Delay(80,ct);}
        }
        throw new IOException("Comprueba la ruta y versión de Platform Tools");
    }
    internal void GuardViewer(CancellationToken ct){
        var process=daemon??throw new InvalidOperationException();
        killServer=ct.Register(()=>End(process));
    }
    internal void EnvironmentForViewer(ProcessStartInfo start){
        start.Environment["ADB"]=exe;
        start.Environment["ADB_SERVER_SOCKET"]="tcp:127.0.0.1:"+port;
        start.Environment["ANDROID_ADB_SERVER_PORT"]=port.ToString();
        start.Environment.Remove("ANDROID_SERIAL");
        start.Environment.Remove("ANDROID_ADB_SERVER_ADDRESS");
    }
    internal static async Task<string> Read(StreamReader reader){
        var buffer=new char[4096];var result=new System.Text.StringBuilder();
        int n;
        while((n=await reader.ReadAsync(buffer))>0)
            if(result.Length<524288)result.Append(buffer,0,n);
        return result.ToString().Trim();
    }
    async Task<string> Run(CancellationToken ct,string? code,params string[] args){
        ct.ThrowIfCancellationRequested();
        if(daemon==null||daemon.HasExited)throw new IOException("Servidor ADB cerrado");
        using var process=Start(["-H","127.0.0.1","-P",port.ToString(),..args]);
        using var timeout=CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeout.CancelAfter(TimeSpan.FromSeconds(120));
        try{
            var stdout=Read(process.StandardOutput);var stderr=Read(process.StandardError);
            if(code!=null)await process.StandardInput.WriteLineAsync(code);
            process.StandardInput.Close();
            await process.WaitForExitAsync(timeout.Token);
            var text=await stdout;var err=await stderr;
            if(process.ExitCode!=0)throw new IOException(code==null?("ADB: "+err+" "+text).Trim():"Error de emparejamiento");
            return text;
        }finally{End(process);}
    }
    internal async Task<string> Pair(string code,CancellationToken ct){
        if(!Regex.IsMatch(code,@"\A[0-9]{6}\z"))throw new ArgumentException("Código de seis dígitos");
        string response=await Run(ct,code,"pair",Address(endpoint));
        return response.Contains("Successfully paired")?"Vinculado. Cambia al puerto de conexión.":"No se pudo vincular";
    }
    internal async Task Connect(CancellationToken ct){
        var text=await Run(ct,null,"connect",Address(endpoint));
        try{
            if(await Device(ct,"get-state")=="device")return;
        }catch(IOException){}
        throw new IOException(text+"\nComprueba la IP, el puerto de conexión, el emparejamiento y el diálogo RSA de Android.");
    }
    internal Task<string> Device(CancellationToken ct,params string[] args)=>Run(ct,null,["-s",Address(endpoint),..args]);
    internal Task<string> Shell(CancellationToken ct,string command)=>Device(ct,"shell",command);
    internal async Task<string[]> List(CancellationToken ct){
        var text=await Shell(ct,"cd /sdcard/Download && for f in ./*; do if [ -f \"$f\" ] && [ ! -L \"$f\" ]; then printf '%s\\0' \"${f#./}\"; fi; done");
        return text.Split('\0',StringSplitOptions.RemoveEmptyEntries).Where(n=>{try{Remote(n);return true;}catch{return false;}}).ToArray();
    }
    // Keep ADB sync and its exit status authoritative. Only sample the temporary destination.
    internal Action<long,long>? Progress {get;set;}
    async Task<long> Size(string path,CancellationToken ct){
        using var limit=CancellationTokenSource.CreateLinkedTokenSource(ct);
        limit.CancelAfter(1200);
        try{
            string size=await Shell(limit.Token,$"stat -c %s '{path}'");
            return long.TryParse(size,out long n)?n:-1;
        }catch(Exception e) when(e is IOException or OperationCanceledException){return -1;}
    }
    internal async Task Transfer(bool push,string local,string remote,CancellationToken ct){
        long total=push?new FileInfo(local).Length:await Size(remote,ct);
        Progress?.Invoke(0,total);
        var transfer=push?Device(ct,"push",local,remote):Device(ct,"pull",remote,local);
        while(!transfer.IsCompleted&&await Task.WhenAny(transfer,Task.Delay(450))!=transfer){
            try{
                long n=push?await Size(remote,ct):new FileInfo(local).Length;
                if(n>=0&&!transfer.IsCompleted)Progress?.Invoke(n,total);
            }catch(IOException){} // The temporary file may not exist yet.
        }
        await transfer;
        long done=push?total:new FileInfo(local).Length;
        if(total>=0&&total!=done)throw new IOException("El tamaño recibido no coincide con el original.");
        Progress?.Invoke(done,done);
    }
    internal async Task Put(string file,string name,bool replace,CancellationToken ct){
        var dest=Remote(name);
        var tmp="/sdcard/Download/.adbkike-"+Guid.NewGuid().ToString("N");
        await WithTemp(async()=>{
            await Transfer(true,file,tmp,ct);
            await Shell(ct,$"test ! -d '{dest}' && test ! -L '{dest}' && mv {(replace?"-f":"-n")} '{tmp}' '{dest}' && test ! -e '{tmp}'");
        },()=>Clean(tmp));
    }
    async Task Clean(string path){
        using var timeout=new CancellationTokenSource(6000);
        try{await Shell(timeout.Token,"rm -f '"+path+"'");}
        catch{throw new IOException("No se pudo confirmar la limpieza en Android. Revisar "+path);}
    }
    internal static async Task WithTemp(Func<Task> action,Func<Task> cleanup){
        try{await action();}finally{await cleanup();}
    }
    internal async Task Capture(int seconds,string local,CancellationToken ct){
        var tmp="/data/local/tmp/adbkike-"+Guid.NewGuid().ToString("N")+(seconds==0?".png":".mp4");
        var command=CaptureCommand(seconds,tmp);
        await WithTemp(async()=>{
            await Shell(ct,command+" && test -s "+tmp);
            await Transfer(false,local,tmp,ct);
            if(new FileInfo(local).Length==0)throw new IOException("Descarga vacía");
        },()=>Clean(tmp));
    }
}

