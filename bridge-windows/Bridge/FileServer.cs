using System.Net;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace Kike;

internal sealed class FileServer(Trust trust):IDisposable
{
    readonly CancellationTokenSource stop=new();
    readonly SemaphoreSlim slots=new(6);
    public void Dispose()=>stop.Cancel();
    public void Listen(IPAddress address,int port){
        var listener=new TcpListener(address,port);
        listener.Start();
        stop.Token.Register(listener.Stop);
        _=Accept(listener);
    }
    async Task Accept(TcpListener listener){
        while(!stop.IsCancellationRequested){
            try{
                var c=await listener.AcceptTcpClientAsync(stop.Token).ConfigureAwait(false);
                if(!slots.Wait(0)){c.Dispose();continue;}
                _=Task.Run(()=>Serve(c));
            }catch when(stop.IsCancellationRequested){return;}
        }
    }
    async Task Serve(TcpClient client){
        using var lifetime=CancellationTokenSource.CreateLinkedTokenSource(stop.Token);
        lifetime.CancelAfter(12000);
        string peer="";
        void Check(string id){if(id==peer)client.Dispose();}
        void ShareChanged()=>client.Dispose();
        using var kill=lifetime.Token.Register(client.Dispose);
        try {
            using var tls=new SslStream(client.GetStream(),false,(_,cert,_,_)=>{
                if(cert==null)return false;
                peer=cert.GetCertHashString(HashAlgorithmName.SHA256);
                return trust.CanFiles(peer)||trust.Media.Allowed(peer);
            });
            await tls.AuthenticateAsServerAsync(new SslServerAuthenticationOptions{
                ServerCertificate=trust.Certificate,ClientCertificateRequired=true,AllowRenegotiation=false,
                AllowTlsResume=false,EnabledSslProtocols=SslProtocols.Tls12|SslProtocols.Tls13
            },lifetime.Token);
            if(!tls.IsMutuallyAuthenticated||!trust.Known(peer))return;
            trust.Revoked+=Check;
            trust.Shares.Changed+=ShareChanged;
            using var buffer=new BufferedStream(tls,65536);
            var request=new Request(trust,peer,buffer,lifetime);
            await request.Run();
        } catch(Exception) { /* No request paths, contents or tokens in logs. */ }
        finally {trust.Revoked-=Check;trust.Shares.Changed-=ShareChanged;client.Dispose();slots.Release();}
    }

    sealed class Request(Trust trust,string peer,Stream io,CancellationTokenSource lifetime)
    {
        readonly Dictionary<string,string> headers=new(StringComparer.OrdinalIgnoreCase);
        bool sent;
        CancellationToken Ct=>lifetime.Token;
        string H(string name)=>headers.GetValueOrDefault(name,"");
        string Text(string name)=>new UTF8Encoding(false,true).GetString(Convert.FromBase64String(H(name)));
        static string Hex(byte[] bytes)=>Convert.ToHexString(SHA256.HashData(bytes));
        static string Tag(FileInfo f)=>$"{f.Length:X}-{f.LastWriteTimeUtc.Ticks:X}";
        void Guard(Share? share=null){
            Ct.ThrowIfCancellationRequested();
            if(!trust.CanFiles(peer)||share!=null&&!trust.FileRoots().Contains(share))throw new UnauthorizedAccessException();
        }
        async Task Header(int code,long length,string fields=""){
            sent=true;
            await io.WriteAsync(Encoding.ASCII.GetBytes($"HTTP/1.1 {code} Response\r\nConnection: close\r\nContent-Length: {length}\r\n{fields}\r\n"),Ct);
        }
        async Task Json(object obj,int status=200){
            var bytes=JsonSerializer.SerializeToUtf8Bytes(obj);
            await Header(status,bytes.Length,"Content-Type: application/json\r\n");
            await io.WriteAsync(bytes,Ct);
        }
        public async Task Run(){
            try{
                var sb=new StringBuilder();
                while(sb.Length<16384){
                    int ch=io.ReadByte();
                    if(ch<0)return;
                    sb.Append((char)ch);
                    if(ch==10&&sb.Length>=4&&sb[^2]==13&&sb[^3]==10&&sb[^4]==13)break;
                }
                if(sb.Length>=16384)throw new InvalidDataException();
                var lines=sb.ToString().Split("\r\n",StringSplitOptions.RemoveEmptyEntries);
                foreach(var line in lines.Skip(1)){
                    var args=line.Split(':',2);
                    headers.Add(args[0],args[1].Trim());
                }
                if(headers.ContainsKey("Transfer-Encoding"))throw new InvalidDataException();
                lifetime.CancelAfter(60000);
                switch(lines[0]){
                    case "GET /media HTTP/1.1":
                        await Json(trust.Media.Status(peer));break;
                    case "GET /media/download HTTP/1.1":
                        await trust.Media.Download(peer,H("X-Id"),io,n=>Header(200,n),Ct);break;
                    case "POST /media/confirm HTTP/1.1":
                        trust.Media.Confirm(peer,H("X-Id"),H("X-Sha256"));
                        await Json(new{ok=true});break;
                    default: Guard();await Execute(lines[0]);break;
                }
            }catch(Exception e) when(!sent && !Ct.IsCancellationRequested){
                int status=e switch{
                    UnauthorizedAccessException=>403, FileNotFoundException or DirectoryNotFoundException=>404,
                    InvalidDataException=>422, IOException=>409,_=>400
                };
                await Json(new{ok=false},status);
            }
            await io.FlushAsync(Ct);
        }
        static long Free(string path){
            try{return new DriveInfo(Path.GetPathRoot(path)!).AvailableFreeSpace;}catch{return -1;}
        }
        static object Item(FileSystemInfo f)=>new {name=f.Name,dir=f is DirectoryInfo,
            size=f is FileInfo fi?fi.Length:0,mtime=new DateTimeOffset(f.LastWriteTimeUtc).ToUnixTimeMilliseconds(),
            tag=f is FileInfo file?Tag(file):""};
        async Task Execute(string route){
            var shares=trust.FileRoots();
            if(route=="GET /roots HTTP/1.1"){
                var roots=new List<object>();
                foreach(var s in shares){
                    try{
                        using var held=new SafePath(s.Path,"");
                        roots.Add(new{id=s.Id,name=Path.EndsInDirectorySeparator(s.Path)?s.Path:Path.GetFileName(s.Path),dir=true,write=s.Write,free=Free(s.Path)});
                    }catch(UnauthorizedAccessException){ /* unavailable root */ }
                }
                await Json(new {items=roots});
                return;
            }
            var key=Text("X-Path").Split('/',2);
            var share=shares.SingleOrDefault(r=>r.Id==key[0])??throw new UnauthorizedAccessException();
            string rel=key.Length==1?"":key[1];
            using var path=new SafePath(share.Path,rel);
            string full=path.Full;
            if(trust.PrivatePath(full))throw new UnauthorizedAccessException();
            if(route=="GET /list HTTP/1.1"){
                using var held=SafePath.Open(full,false);
                var items=new List<object>();
                foreach(var f in new DirectoryInfo(full).EnumerateFileSystemInfos()){
                    if(trust.PrivatePath(f.FullName)||(f.Attributes&FileAttributes.ReparsePoint)!=0)continue;
                    try{SafePath.Name(f.Name);items.Add(Item(f));}catch(UnauthorizedAccessException){}
                    if(items.Count>20000)throw new InvalidDataException();
                }
                await Json(new{items,free=Free(full),write=share.Write});return;
            }
            if(rel=="")throw new UnauthorizedAccessException();
            if(route=="GET /stat HTTP/1.1"){
                if(Directory.Exists(full)){await Json(Item(new DirectoryInfo(full)));return;}
                var f=new FileInfo(full);
                if(!f.Exists)throw new FileNotFoundException();
                await Json(Item(f));return;
            }
            if(route is "GET /download HTTP/1.1" or "GET /hash HTTP/1.1"){
                using var file=new FileStream(full,FileMode.Open,FileAccess.Read,FileShare.Read,65536,true);
                SafePath.Validate(file.SafeFileHandle,full);
                var tag=Tag(new FileInfo(full));
                if(H("If-Match")!="" && H("If-Match")!=$"\"{tag}\""){await Json(new{},412);return;}
                if(route.Contains("/hash")){
                    lifetime.CancelAfter(TimeSpan.FromMinutes(30));
                    string hash=Convert.ToHexString(await SHA256.HashDataAsync(file,Ct));
                    await Json(new{hash,tag,size=file.Length});return;
                }
                long offset=0;
                string fields=$"ETag: \"{tag}\"\r\nAccept-Ranges: bytes\r\n";
                if(H("Range") is {Length:>0} range){
                    if(!range.StartsWith("bytes=")||!range.EndsWith('-')||!long.TryParse(range[6..^1],out offset)
                        ||offset<0||offset>=file.Length||H("If-Match")==""){await Json(new{},416);return;}
                    fields+=$"Content-Range: bytes {offset}-{file.Length-1}/{file.Length}\r\n";
                }
                file.Position=offset;
                await Header(offset==0&&H("Range")==""?200:206,file.Length-offset,fields);
                await Pump(file,io,file.Length-offset);return;
            }
            if(!share.Write)throw new UnauthorizedAccessException();
            Guard(share);
            switch(route){
                case "POST /mkdir HTTP/1.1":
                    if(Directory.Exists(full)||File.Exists(full))throw new IOException();
                    Directory.CreateDirectory(full);break;
                case "POST /rename HTTP/1.1":
                    string name=Text("X-Name");
                    SafePath.Name(name);
                    string dest=Path.Combine(Path.GetDirectoryName(full)!,name);
                    if(trust.PrivatePath(dest))throw new UnauthorizedAccessException();
                    if(Directory.Exists(full))Directory.Move(full,dest);else File.Move(full,dest);
                    break;
                case "DELETE /item HTTP/1.1":
                    if(Directory.Exists(full)){
                        if(H("If-Match")!="")throw new IOException();
                        Directory.Delete(full,false);
                    }else{
                        if(H("If-Match")!="" && H("If-Match")!=$"\"{Tag(new FileInfo(full))}\"")throw new IOException();
                        if(H("X-Sha256")!=""){
                            lifetime.CancelAfter(TimeSpan.FromMinutes(30));
                            using var source=new FileStream(full,FileMode.Open,FileAccess.Read,FileShare.Read|FileShare.Delete,65536,true);
                            SafePath.Validate(source.SafeFileHandle,full);
                            if(Convert.ToHexString(await SHA256.HashDataAsync(source,Ct))!=H("X-Sha256"))throw new IOException();
                            Guard(share);
                            File.Delete(full);
                        }else File.Delete(full);
                    }
                    break;
                case "GET /offset HTTP/1.1":case "PUT /upload HTTP/1.1":
                    await Upload(route,share,full);return;
                default:throw new InvalidDataException();
            }
            await Json(new{ok=true});
        }
        async Task Pump(Stream source,Stream target,long left){
            var buf=new byte[65536];
            while(left>0){
                lifetime.CancelAfter(60000);
                int n=await source.ReadAsync(buf.AsMemory(0,(int)Math.Min(buf.Length,left)),Ct);
                if(n==0)throw new EndOfStreamException();
                await target.WriteAsync(buf.AsMemory(0,n),Ct);left-=n;
            }
        }
        async Task Upload(string route,Share share,string full){
            string sha=H("X-Sha256");
            if(sha.Length!=64||!sha.All(Uri.IsHexDigit)||!long.TryParse(H("X-Size"),out long size)||size<0)
                throw new InvalidDataException();
            string identity=Hex(Encoding.UTF8.GetBytes($"{peer}|{full}|{size}|{sha}"));
            string temp=Path.Combine(Path.GetDirectoryName(full)!,SafePath.Prefix+identity+".part");
            using var existing=SafePath.Open(temp,true);
            long offset=existing==null?0:new FileInfo(temp).Length;
            if(route.StartsWith("GET")){await Json(new{offset});return;}
            if(!long.TryParse(H("X-Offset"),out long start)||start!=offset||offset>size||
                !long.TryParse(H("Content-Length"),out long count)||count!=size-start)throw new IOException();
            bool replace=H("X-Replace")=="1";
            if(!replace && File.Exists(full))throw new IOException();
            string actual;
            using(var output=new FileStream(temp,existing==null?FileMode.CreateNew:FileMode.Open,
                    FileAccess.ReadWrite,FileShare.None,65536,true)){
                if(output.Length!=start)throw new IOException();
                SafePath.Validate(output.SafeFileHandle,temp);
                output.Position=start;
                if(H("Expect").Equals("100-continue",StringComparison.OrdinalIgnoreCase)){
                    await io.WriteAsync("HTTP/1.1 100 Continue\r\n\r\n"u8.ToArray(),Ct);
                    await io.FlushAsync(Ct);
                }
                await Pump(io,output,count);
                await output.FlushAsync(Ct);
                if(output.Length!=size)throw new IOException();
                output.Position=0;
                lifetime.CancelAfter(TimeSpan.FromMinutes(30));
                actual=Convert.ToHexString(await SHA256.HashDataAsync(output,Ct));
            }
            Guard(share);
            if(!actual.Equals(sha,StringComparison.OrdinalIgnoreCase)){File.Delete(temp);throw new InvalidDataException();}
            using var verified=SafePath.Open(temp,true)??throw new IOException();
            File.Move(temp,full,replace);
            await Json(new{size,hash=actual});
        }
    }
}
