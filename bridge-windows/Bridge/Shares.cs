using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using Microsoft.Win32.SafeHandles;

namespace Kike;

internal record Share(string Id,string Path,bool Write)
{
    public override string ToString()=> (Write?"Lectura y escritura":"Solo lectura")+"   ·   "+Path;
}

internal sealed class Shares(string folder)
{
    record Config(List<Share> Roots,HashSet<string> Access);
    readonly string file=Path.Combine(folder,"shares.json");
    Config config=Load(Path.Combine(folder,"shares.json"));
    static Config Load(string file)=>File.Exists(file)?JsonSerializer.Deserialize<Config>(File.ReadAllText(file))!:new([],[]);
    public event Action? Changed;
    public Share[] Roots(){lock(this)return config.Roots.ToArray();}
    public bool Allowed(string peer){lock(this)return config.Access.Contains(peer);}
    void Mutate(Action<Config> change){
        lock(this){
            var next=new Config([..config.Roots],[..config.Access]);
            change(next);
            File.WriteAllText(file+".tmp",JsonSerializer.Serialize(next));
            File.Move(file+".tmp",file,true);
            config=next;
        }
        Changed?.Invoke();
    }
    public void Grant(string peer,bool value)=>Mutate(c=>{
        if(value)c.Access.Add(peer);else c.Access.Remove(peer);
    });
    public void Remove(Share share)=>Mutate(c=>c.Roots.RemoveAll(r=>r.Id==share.Id));
    public void Toggle(Share share)=>Mutate(c=>{
        int i=c.Roots.FindIndex(r=>r.Id==share.Id);
        if(i>=0)c.Roots[i]=share with {Write=!share.Write};
    });
    public Share Add(string path){
        var full=Path.TrimEndingDirectorySeparator(Path.GetFullPath(path));
        if(!Directory.Exists(full)||Path.GetPathRoot(full)==full||full.StartsWith(@"\\")||Overlap(full,folder))
            throw new UnauthorizedAccessException();
        using var check=new SafePath(full,"");
        var share=new Share(Guid.NewGuid().ToString("N"),full,false);
        Mutate(c=>{
            if(c.Roots.Any(r=>Overlap(r.Path,full)))throw new UnauthorizedAccessException();
            c.Roots.Add(share);
        });
        return share;
    }
    static bool Overlap(string a,string b)=>(a+"\\").StartsWith(b+"\\",StringComparison.OrdinalIgnoreCase)
        ||(b+"\\").StartsWith(a+"\\",StringComparison.OrdinalIgnoreCase);
}

// Hold each ancestor without FILE_SHARE_DELETE until the operation ends.
// Never follow a reparse point, including an alias of the root itself.
internal sealed class SafePath : IDisposable
{
    [DllImport("kernel32.dll",CharSet=CharSet.Unicode,SetLastError=true)]
    static extern SafeFileHandle CreateFileW(string name,uint access,uint share,IntPtr sa,uint disposition,uint flags,IntPtr template);
    [DllImport("kernel32.dll",CharSet=CharSet.Unicode)]
    static extern uint GetFinalPathNameByHandleW(SafeFileHandle handle,StringBuilder path,uint size,uint flags);
    [StructLayout(LayoutKind.Sequential)]
    struct FileInfoNative {public uint Attributes,CL,CH,AL,AH,WL,WH,Volume,SizeH,SizeL,Links,IndexH,IndexL;}
    [DllImport("kernel32.dll")]
    static extern bool GetFileInformationByHandle(SafeFileHandle h,out FileInfoNative info);
    readonly List<SafeFileHandle> parents=[];
    public readonly string Full;
    public const string Prefix=".adbkike-";
    public static void Name(string name){
        string stem=name.Split('.')[0].TrimEnd().ToUpperInvariant();
        if(name.Length is 0 or >255 || name.EndsWith('.') || name.EndsWith(' ') ||
            name.IndexOfAny(Path.GetInvalidFileNameChars())>=0 || name.StartsWith(Prefix,StringComparison.OrdinalIgnoreCase)
            || stem is "CON" or "PRN" or "AUX" or "NUL" or "CONIN$" or "CONOUT$" ||
            (stem.Length==4 && (stem.StartsWith("COM")||stem.StartsWith("LPT")) && "0123456789¹²³".Contains(stem[3])))
            throw new UnauthorizedAccessException();
    }
    public SafePath(string root,string relative){
        try {
            if(relative!="")foreach(var segment in relative.Split('/'))Name(segment);
            Full=Path.GetFullPath(Path.Combine(root,relative));
            string prefix=Path.EndsInDirectorySeparator(root)?root:root+"\\";
            if(!Full.Equals(root,StringComparison.OrdinalIgnoreCase)&&!Full.StartsWith(prefix,StringComparison.OrdinalIgnoreCase))throw new UnauthorizedAccessException();
            string current=Path.GetPathRoot(Full)!;
            foreach(var part in Full[current.Length..].Split('\\',StringSplitOptions.RemoveEmptyEntries)){
                current=Path.Combine(current,part);
                bool leaf=current==Full && relative!="";
                var handle=Open(current,leaf);
                if(leaf)handle?.Dispose();
                else if(handle!=null)parents.Add(handle);
            }
        } catch {Dispose();throw;}
    }
    public static SafeFileHandle? Open(string path,bool leaf){
        var handle=CreateFileW(path,0,leaf?7u:3u,IntPtr.Zero,3,0x02200000,IntPtr.Zero);
        if(handle.IsInvalid){
            int err=Marshal.GetLastWin32Error();
            handle.Dispose();
            if(leaf && err==2)return null;
            throw new UnauthorizedAccessException();
        }
        try {Validate(handle,path);return handle;}
        catch {handle.Dispose();throw;}
    }
    public static void Validate(SafeFileHandle handle,string path){
        var actual=new StringBuilder(Math.Max(512,path.Length+8));
        if(!GetFileInformationByHandle(handle,out var info) || (info.Attributes&0x400)!=0 ||
            ((info.Attributes&16)==0 && info.Links!=1) ||
            GetFinalPathNameByHandleW(handle,actual,(uint)actual.Capacity,0)==0 ||
            !actual.ToString().Equals(@"\\?\"+path,StringComparison.OrdinalIgnoreCase)){
            throw new UnauthorizedAccessException();
        }
    }
    public void Dispose(){foreach(var handle in parents)handle.Dispose();}
}
