using System.Diagnostics;
using System.Security.Cryptography;
using System.Text.Json;
namespace Kike;

internal sealed class Captures
{
    internal record Settings(string Monitor,string Output,int MiB,int Hours,HashSet<string> Phones);
    internal sealed class Job {
        public string Id {get;init;}=Guid.NewGuid().ToString("N");
        public string Owner {get;init;}="";
        public string Monitor {get;init;}="";
        public int Seconds {get;init;}
        public bool Keep {get;init;}
        public DateTime Created {get;set;}=DateTime.UtcNow;
        public string Hash {get;set;}="";
        public long Size {get;set;}
        public string State {get;set;}="requested";
        public string Error {get;set;}="";
        public string Name=>"ADB-"+Id+(Seconds==0?".png":".mp4");
        internal volatile bool Stop,Cancel;
        internal bool Delivered;
        internal DateTime Start;
        public override string ToString()=>$"{Created.ToLocalTime():g} · {Name} · {Size/1048576.0:F2} MiB · {State} {Error}";
    }
    readonly Trust trust;
    readonly string config,folder;
    readonly List<Job> jobs=[];
    Job? active;
    internal bool Viewing {get;private set;}
    internal bool BeginView(){
        lock(this){
            if(active!=null||Viewing)return false;
            return Viewing=true;
        }
    }
    internal void EndView(){lock(this)Viewing=false;}
    public Settings Options {get;private set;}
    internal string PathOf(Job j)=>Path.Combine(folder,j.Name);
    public Captures(Trust trust,string root){
        this.trust=trust;
        config=Path.Combine(root,"captures.json");
        folder=Path.Combine(root,"pending");
        Options=File.Exists(config)?JsonSerializer.Deserialize<Settings>(File.ReadAllText(config))!:
            new("",Path.Combine(root,"saved"),512,24,[]);
        if(!Directory.Exists(folder))return;
        using var guard=new SafePath(folder,"");
        foreach(var meta in Directory.GetFiles(folder,"ADB-*.json")){
            try{
                var j=JsonSerializer.Deserialize<Job>(File.ReadAllText(meta))!;
                if(Guid.TryParseExact(j.Id,"N",out _) && meta==PathOf(j)+".json" && File.Exists(PathOf(j))){
                    j.State="ready";jobs.Add(j);
                }
            }catch{}
        }
        foreach(var f in Directory.GetFiles(folder,"ADB-*")){
            var name=Path.GetFileName(f);
            if(name.Length>36 && Guid.TryParseExact(name.Substring(4,32),"N",out _) &&
                name[36..] is ".partial.png" or ".partial.mp4")try{File.Delete(f);}catch{}
        }
        Sweep();
    }
    public bool Allowed(string peer){lock(this)return trust.Known(peer)&&Options.Phones.Contains(peer);}
    void Guard(string peer){if(!Allowed(peer))throw new UnauthorizedAccessException();}
    static void Save(string file,object data){
        File.WriteAllText(file+".tmp",JsonSerializer.Serialize(data));
        File.Move(file+".tmp",file,true);
    }
    public void Configure(Settings next){
        lock(this){
            if(next.MiB is <1 or >16384 || next.Hours is <1 or >720)throw new ArgumentException();
            Save(config,next);Options=next;
            if(active!=null&&!Allowed(active.Owner))active.Cancel=true;
        }
    }
    public void Grant(string peer,bool allow){
        lock(this){
            var next=Options with {Phones=[..Options.Phones]};
            if(allow && trust.Known(peer))next.Phones.Add(peer);else next.Phones.Remove(peer);
            Configure(next);
        }
    }
    public Job[] List(){lock(this)return jobs.ToArray();}
    public void Sweep(bool clear=false){
        lock(this){
            foreach(var j in jobs.ToArray()){
                if(j==active||j.State=="transferring")continue;
                if(clear||j.Created.AddHours(Options.Hours)<=DateTime.UtcNow)
                    try{Remove(j);}catch{}
            }
        }
    }
    void Remove(Job j){
        File.Delete(PathOf(j));File.Delete(PathOf(j)+".json");
        j.State="cleanup";jobs.Remove(j);
    }
    long Remaining=>Options.MiB*1048576L-jobs.Sum(j=>j.Size);
    internal static bool Duration(int seconds)=>seconds is 15 or 30 or 45 or 60;
    internal static string[] Monitors()=>Screen.AllScreens.OrderByDescending(s=>s.Primary).Select(s=>s.DeviceName).ToArray();
    public object Status(string peer){
        lock(this){
            Guard(peer);Sweep();
            return new {monitors=Monitors(),preferred=Options.Monitor, hours=Options.Hours,
                jobs=jobs.Where(j=>j.Owner==peer).Reverse().Select(j=>new {id=j.Id,name=j.Name,state=j.State,
                    size=j.Size,hash=j.Hash,error=j.Error,seconds=j.Seconds,created=j.Created,
                    elapsed=j.State=="recording"?(int)(DateTime.UtcNow-j.Start).TotalSeconds:0}).ToArray()};
        }
    }
    public string Command(string peer,string type,JsonElement p){
        lock(this){
            Guard(peer);
            if(type is "recording.stop" or "capture.cancel"){
                if(active==null||active.Owner!=peer||active.Id!=p.GetProperty("id").GetString())throw new InvalidDataException("Tarea no activa");
                if(type=="capture.cancel")active.Cancel=true;else active.Stop=true;
                return active.Id;
            }
            int seconds=type=="recording.start"?p.GetProperty("seconds").GetInt32():0;
            if(type!="capture.png" && (type!="recording.start"||!Duration(seconds)))throw new InvalidDataException("Duración inválida");
            string monitor=p.GetProperty("monitor").GetString()!;
            if(!Monitors().Contains(monitor))throw new InvalidDataException("Monitor no disponible");
            Sweep();
            if(Viewing)throw new InvalidDataException("Detén el visor en vivo antes de capturar");
            if(active!=null)throw new InvalidDataException("PC ocupado");
            if(Remaining<=0||jobs.Count>=256)throw new InvalidDataException("Cuota agotada. Limpia temporales");
            Directory.CreateDirectory(folder);
            var j=new Job{Owner=peer,Monitor=monitor,Seconds=seconds,Keep=p.GetProperty("keep").GetBoolean()};
            jobs.Add(j);active=j;
            _=Task.Run(()=>Produce(j));
            return j.Id;
        }
    }
    internal Func<Job,string,Task>? TestProducer {get;set;}
    async Task Produce(Job j){
        try{await ProduceFile(j);}
        finally{
            // A completed task may already have been replaced by the next request.
            lock(this)if(ReferenceEquals(active,j))active=null;
        }
    }
    async Task ProduceFile(Job j){
        string file=Path.ChangeExtension(PathOf(j),j.Seconds==0?"partial.png":"partial.mp4");
        string? copy=null;
        try{
            using var guard=new SafePath(folder,"");
            Guard(j.Owner);
            if(new DriveInfo(Path.GetPathRoot(folder)!).AvailableFreeSpace<10485760)throw new InvalidDataException("Falta espacio");
            if(TestProducer!=null)await TestProducer(j,file);
            else await Worker(j,file);
            lock(this)j.State="finalizing";
            using(var input=File.OpenRead(file)){
                if(input.Length<=0)throw new InvalidDataException("Archivo vacío");
                if(j.Seconds>0)ValidateMp4(input);
                input.Position=0;
                j.Hash=Convert.ToHexString(await SHA256.HashDataAsync(input));
                lock(this){
                    Guard(j.Owner);
                    if(j.Cancel)throw new OperationCanceledException();
                    if(input.Length>Remaining)throw new InvalidDataException("Cuota agotada");
                    j.Size=input.Length;
                }
            }
            if(j.Keep){
                Guard(j.Owner);
                string output=Options.Output;
                if(output.Equals(folder,StringComparison.OrdinalIgnoreCase))throw new InvalidDataException("Elige otra carpeta de copias");
                Directory.CreateDirectory(output);
                using var target=new SafePath(output,j.Name);
                File.Copy(file,target.Full);
                copy=target.Full;
            }
            lock(this){
                Guard(j.Owner);
                if(j.Cancel)throw new OperationCanceledException();
                j.State="ready";j.Created=DateTime.UtcNow;
                File.Move(file,PathOf(j));
                try{Save(PathOf(j)+".json",j);}catch{File.Delete(PathOf(j));throw;}
                active=null;
            }
        }catch(Exception e){
            try{File.Delete(file);}catch{}
            if(copy!=null)try{File.Delete(copy);}catch{}
            lock(this){
                j.Size=0;j.State=j.Cancel?"cancelled":"error";
                j.Error=j.Cancel?"":e is InvalidDataException?e.Message:e is UnauthorizedAccessException?"Acceso denegado":"Comprueba espacio y carpeta de salida";
                active=null;
            }
        }
    }
    internal static void ValidateMp4(Stream s){
        byte[] header=new byte[8];
        bool movie=false,data=false;
        while(s.Position<s.Length){
            s.ReadExactly(header);
            long n=System.Buffers.Binary.BinaryPrimitives.ReadUInt32BigEndian(header);
            if(n<8||n-8>s.Length-s.Position)throw new InvalidDataException("MP4 incompleto");
            movie|=n>8&&header.AsSpan(4).SequenceEqual("moov"u8);
            data|=n>8&&header.AsSpan(4).SequenceEqual("mdat"u8);
            s.Position+=n-8;
        }
        if(!movie||!data)throw new InvalidDataException("MP4 sin finalizar");
    }
    async Task Worker(Job j,string file){
        using var process=new Process{StartInfo=new ProcessStartInfo(Environment.ProcessPath!){
            UseShellExecute=false,CreateNoWindow=true,RedirectStandardInput=true,RedirectStandardOutput=true,
            ArgumentList={"--media",file,j.Monitor,j.Seconds.ToString()}}};
        process.Start();
        try{
            var elapsed=Stopwatch.StartNew();
            bool sent=false;
            var line=process.StandardOutput.ReadLineAsync();
            while(!process.HasExited){
                if(j.Cancel||!Allowed(j.Owner))throw new OperationCanceledException();
                if(elapsed.Elapsed.TotalSeconds>j.Seconds+30)throw new InvalidDataException("Tiempo agotado");
                if(line.IsCompletedSuccessfully&&line.Result!=null){
                    lock(this){j.State=line.Result;j.Start=DateTime.UtcNow;}
                    line=process.StandardOutput.ReadLineAsync();
                }
                if(j.Stop&&!sent){process.StandardInput.WriteLine("stop");sent=true;}
                var info=new FileInfo(file);
                long remaining;
                lock(this)remaining=Remaining;
                if(info.Exists&&info.Length>remaining)throw new InvalidDataException("Cuota agotada");
                await Task.Delay(100);
            }
            if(process.ExitCode!=0)throw new InvalidDataException(process.ExitCode switch{
                4=>"Falta espacio",5=>"El monitor no presentó una imagen. Vuelve a capturar.",
                _=>"Monitor, escritorio seguro o codificador no disponible"});
        }finally{if(!process.HasExited){process.Kill();await process.WaitForExitAsync();}}
    }
    Job Ready(string peer,string id){
        Guard(peer);Sweep();
        return jobs.SingleOrDefault(j=>j.Owner==peer&&j.Id==id&&j.State=="ready")??throw new FileNotFoundException();
    }
    public async Task Download(string peer,string id,Stream io,Func<long,Task> header,CancellationToken ct){
        Job j;
        lock(this){j=Ready(peer,id);j.State="transferring";}
        try{
            using var guard=new SafePath(folder,j.Name);
            using var file=File.OpenRead(guard.Full);
            SafePath.Validate(file.SafeFileHandle,guard.Full);
            if(file.Length!=j.Size)throw new InvalidDataException();
            await header(j.Size);
            byte[] buf=new byte[65536];int n;
            while((n=await file.ReadAsync(buf,ct))>0){
                Guard(peer);await io.WriteAsync(buf.AsMemory(0,n),ct);
            }
            await io.FlushAsync(ct);
            lock(this)j.Delivered=true;
        }finally{lock(this)j.State="ready";}
    }
    public void Confirm(string peer,string id,string hash){
        lock(this){
            var j=Ready(peer,id);
            if(!j.Delivered||j.Hash!=hash)throw new InvalidDataException();
            j.State="verified";
            try{Remove(j);}catch{j.State="ready";throw;}
        }
    }
}
