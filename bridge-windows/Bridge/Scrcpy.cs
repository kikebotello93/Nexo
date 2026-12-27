using System.Diagnostics;
using System.Net;
using System.Net.Sockets;
using System.Text.RegularExpressions;

namespace Kike;
internal static class Scrcpy
{
    static CancellationTokenSource? active;
    internal static string Find(string? path){
        return (path??"").Split(';').Select(s=>s.Trim('"')).Where(Path.IsPathFullyQualified)
            .Select(d=>Path.Combine(d,"scrcpy.exe")).FirstOrDefault(File.Exists)??"";
    }
    internal static string[] Arguments(string version,string help,string endpoint,bool turnScreenOff=false){
        var match=Regex.Match(version,@"(?im)^scrcpy\s+(\d+)\.");
        if(!match.Success||!Regex.IsMatch(help,@"(?m)^\s*-s[ ,=]"))
            throw new InvalidDataException("La versión o el selector de destino de scrcpy no son compatibles.");
        var args=new List<string>{"-s",AndroidAdb.Address(endpoint)};
        if(Regex.IsMatch(help,@"(?m)^\s*--no-audio(?:\s|,|$)"))args.Add("--no-audio");
        else if(int.Parse(match.Groups[1].Value)>=2)throw new InvalidDataException("Esta versión no confirma cómo desactivar el audio.");
        if(turnScreenOff){
            if(!Regex.IsMatch(help,@"(?m)^[ \t]*(?:-S,[ \t]*)?--turn-screen-off(?:\s|,|$)"))
                throw new InvalidDataException("Este scrcpy no anuncia --turn-screen-off. Desmarca «Abrir con pantalla apagada» o elige una versión compatible.");
            args.Add("--turn-screen-off");
        }
        return args.ToArray();
    }
    internal static void Stop(){try{Volatile.Read(ref active)?.Cancel();}catch(ObjectDisposedException){}}
    static bool Private(IPAddress ip){
        using var route=new Socket(AddressFamily.InterNetwork,SocketType.Dgram,ProtocolType.Udp);
        route.Connect(ip,9);
        return Tray.PrivateRoute(((IPEndPoint)route.LocalEndPoint!).Address,ip);
    }
    internal static async Task<string> Launch(string exe,AndroidAdb adb,string endpoint,bool turnScreenOff,CancellationToken ct){
        if(!Path.IsPathFullyQualified(exe)||!File.Exists(exe)||!Path.GetFileName(exe).Equals("scrcpy.exe",StringComparison.OrdinalIgnoreCase))
            throw new IOException("Selecciona scrcpy.exe en Conexión.");
        var ip=IPAddress.Parse(AndroidAdb.Address(endpoint).Split(':')[0]);
        if(!Private(ip))throw new IOException("Se requiere una LAN privada en la misma subred.");
        using var stop=CancellationTokenSource.CreateLinkedTokenSource(ct);
        if(Interlocked.CompareExchange(ref active,stop,null)!=null)throw new IOException("Ya hay un visor abierto.");
        async Task<string> Execute(bool probe,params string[] args){
            var start=new ProcessStartInfo(exe){WorkingDirectory=Path.GetDirectoryName(exe)!,UseShellExecute=false,
                RedirectStandardOutput=true,RedirectStandardError=true,CreateNoWindow=true};
            adb.EnvironmentForViewer(start);
            foreach(string argument in args)start.ArgumentList.Add(argument);
            using var p=Process.Start(start)??throw new IOException("No se pudo abrir scrcpy");
            void Kill(){try{if(!p.HasExited)p.Kill(true);}catch(InvalidOperationException){}}
            using var deadline=CancellationTokenSource.CreateLinkedTokenSource(stop.Token);
            if(probe)deadline.CancelAfter(5000);
            using var kill=deadline.Token.Register(Kill);
            try{
                var output=AndroidAdb.Read(p.StandardOutput);var err=AndroidAdb.Read(p.StandardError);
                var exit=p.WaitForExitAsync(deadline.Token);
                while(!exit.IsCompleted){
                    if(await Task.WhenAny(exit,Task.Delay(1500,deadline.Token))==exit)break;
                    deadline.Token.ThrowIfCancellationRequested();
                    if(!Private(ip)||p.MainWindowHandle!=IntPtr.Zero&&IsIconic(p.MainWindowHandle))
                        throw new IOException("Visor cerrado por cambio de red o minimización.");
                    p.Refresh();
                }
                await exit;
                deadline.Token.ThrowIfCancellationRequested();
                if(p.ExitCode!=0)throw new IOException("scrcpy no pudo iniciar. Comprueba el destino y los archivos de la instalación.");
                return (await output)+"\n"+(await err);
            }finally{Kill();}
        }
        try{
            adb.GuardViewer(stop.Token);
            var args=Arguments(await Execute(true,"--version"),await Execute(true,"--help"),endpoint,turnScreenOff);
            await adb.Connect(stop.Token);
            await Execute(false,args);
            return "Visor cerrado";
        }finally{Interlocked.CompareExchange(ref active,null,stop);}
    }
    [System.Runtime.InteropServices.DllImport("user32.dll")]static extern bool IsIconic(IntPtr hWnd);
}
