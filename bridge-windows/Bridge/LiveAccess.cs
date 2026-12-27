using System.Diagnostics;
using System.Text.Json;
using System.Buffers.Binary;
using System.Net;
using System.Text;
namespace Kike;

internal sealed class LiveAccess
{
    internal const int MaxFrame=4*1024*1024;
    internal static bool Valid(int h,int fps)=>h is 720 or 1080 && fps is 15 or 30;
    readonly Trust trust;
    readonly string path;
    HashSet<string> grants;
    internal sealed record Session(string Peer,Action Release,CancellationToken Closed);
    readonly Dictionary<string,Session> tickets=[];
    CancellationTokenSource? active;
    Session? owner;
    internal LiveAccess(Trust trust){
        this.trust=trust;path=Path.Combine(trust.Folder,"live.json");
        grants=File.Exists(path)?JsonSerializer.Deserialize<HashSet<string>>(File.ReadAllText(path))!:[];
    }
    internal bool Allowed(string peer){lock(this)return trust.Known(peer)&&grants.Contains(peer);}
    internal void Grant(string peer,bool enable){
        lock(this){
            if(enable&&!trust.Known(peer))throw new UnauthorizedAccessException();
            if(!enable&&owner?.Peer==peer)active?.Cancel();
            if(grants.Contains(peer)==enable)return;
            HashSet<string> next=[..grants];
            if(enable)next.Add(peer);else next.Remove(peer);
            File.WriteAllText(path+".tmp",JsonSerializer.Serialize(next));
            File.Move(path+".tmp",path,true);grants=next;
        }
    }
    internal string Register(string peer,Action release,CancellationToken closed){
        lock(this){
            if(!Allowed(peer))throw new UnauthorizedAccessException();
            string ticket=Guid.NewGuid().ToString("N");
            tickets[ticket]=new Session(peer,release,closed);
            return ticket;
        }
    }
    internal void Remove(string? ticket){
        if(ticket==null)return;
        lock(this)if(tickets.Remove(ticket,out var session)&&owner==session)active?.Cancel();
    }
    internal void Stop(){lock(this)active?.Cancel();}
    internal static int Size(byte[] header){
        int size=BinaryPrimitives.ReadInt32BigEndian(header);
        return size is >=0 and <=MaxFrame?size:throw new InvalidDataException();
    }
    internal static async Task Pump(Stream requests,Stream frames,Stream client,CancellationTokenSource timeout,Func<bool> allowed){
        var ct=timeout.Token;
        byte[] next=new byte[1],header=new byte[12],block=new byte[65536];
        timeout.CancelAfter(5000);
        while(true){
            await client.ReadExactlyAsync(next,ct);
            if(next[0]!=1||!allowed())return;
            timeout.CancelAfter(5000);
            await requests.WriteAsync(next,ct);await requests.FlushAsync(ct);
            await frames.ReadExactlyAsync(header,ct);
            int left=Size(header);
            await client.WriteAsync(header,ct);
            while(left>0){
                int n=await frames.ReadAsync(block.AsMemory(0,Math.Min(block.Length,left)),ct);
                if(n==0)throw new EndOfStreamException();
                await client.WriteAsync(block.AsMemory(0,n),ct);left-=n;
            }
            await client.FlushAsync(ct);
        }
    }
    internal async Task View(string peer,Stream tls,string[] lines,IPAddress source,IPAddress remote,CancellationToken ct){
        string Field(string name)=>lines.Single(l=>l.StartsWith(name+": ",StringComparison.Ordinal))[(name.Length+2)..];
        var ticket=Field("X-Session");
        int height=int.Parse(Field("X-Height")),fps=int.Parse(Field("X-Fps"));
        var monitor=Encoding.UTF8.GetString(Convert.FromBase64String(Field("X-Monitor")));
        Task Reply(int code)=>tls.WriteAsync(Encoding.ASCII.GetBytes($"HTTP/1.1 {code} Live\r\n\r\n"),ct).AsTask();
        if(!Valid(height,fps)||!Captures.Monitors().Contains(monitor)){await Reply(422);return;}
        if(!Tray.PrivateRoute(source,remote)){await Reply(403);return;}
        Session? session;
        lock(this)tickets.TryGetValue(ticket,out session);
        if(session==null||session.Peer!=peer||!Allowed(peer)){await Reply(403);return;}
        if(!trust.Media.BeginView()){await Reply(409);return;}
        using var timeout=CancellationTokenSource.CreateLinkedTokenSource(ct,session.Closed);
        timeout.CancelAfter(5000);
        try{
            lock(this){
                if(!Allowed(peer)||!tickets.ContainsKey(ticket)||timeout.IsCancellationRequested)return;
                owner=session;active=timeout;
            }
            using var worker=new Process{StartInfo=new ProcessStartInfo(Environment.ProcessPath!){
                UseShellExecute=false,CreateNoWindow=true,RedirectStandardInput=true,RedirectStandardOutput=true,
                ArgumentList={"--live",monitor,height.ToString(),fps.ToString()}}};
            worker.Start();
            void Kill(){try{if(!worker.HasExited)worker.Kill(true);}catch(InvalidOperationException){}}
            try{
                using var kill=timeout.Token.Register(Kill);
                await Reply(101);
                var route=Stopwatch.StartNew();
                bool Check(){
                    if(!Allowed(peer))return false;
                    if(route.ElapsedMilliseconds<2000)return true;
                    route.Restart();return Tray.PrivateRoute(source,remote);
                }
                await Pump(worker.StandardInput.BaseStream,worker.StandardOutput.BaseStream,tls,timeout,Check);
            }finally{Kill();await worker.WaitForExitAsync();}
        }finally{
            lock(this){owner=null;active=null;}
            trust.Media.EndView();
            session.Release();
        }
    }
}
