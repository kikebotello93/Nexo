using System.Net;
using System.Net.Http;
using System.Net.Sockets;
using System.Net.Security;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.Json;
using Kike;

static class FileTests
{
    public static async Task Run(Trust trust,X509Certificate2 phone,X509Certificate2 other)
    {
        const int port=41895;
        var root=Directory.CreateTempSubdirectory("share-test-");
        var outside=Directory.CreateTempSubdirectory("outside-test-");
        string id=phone.GetCertHashString(HashAlgorithmName.SHA256);
        using var server=new FileServer(trust);
        server.Listen(IPAddress.Loopback,port);
        var personal=new Trust(trust.Folder,trust.Certificate){PersonalDrives=true};
        if(!personal.CanFiles(id)||personal.CanFiles("unknown"))throw new Exception("drive access");
        var drive=personal.FileRoots().Single(s=>s.Path==Path.GetPathRoot(root.FullName));
        using(var dir=new SafePath(drive.Path,Path.GetRelativePath(drive.Path,root.FullName).Replace('\\','/'))){
            if(dir.Full!=root.FullName||!drive.Write||!personal.PrivatePath(Path.Combine(trust.Folder,"phones.json")))
                throw new Exception("drive root");
        }
        Console.WriteLine("PASS paired local drives, profile exclusion and root containment");
        var share=trust.Shares.Add(root.FullName);
        static string B(string value)=>Convert.ToBase64String(Encoding.UTF8.GetBytes(value));
        void Assert(bool pass,string name){
            if(!pass)throw new Exception("FAIL "+name);
            Console.WriteLine("PASS HTTPS "+name);
        }
        HttpClient Client(X509Certificate2 cert){
            var handler=new HttpClientHandler{UseProxy=false,AllowAutoRedirect=false,
                ServerCertificateCustomValidationCallback=(_,c,_,_)=>c?.GetCertHashString(HashAlgorithmName.SHA256)==trust.Id};
            handler.ClientCertificates.Add(cert);
            return new HttpClient(handler){BaseAddress=new Uri($"https://127.0.0.1:{port}/"),Timeout=TimeSpan.FromSeconds(15)};
        }
        using var known=Client(phone);
        using var unknown=Client(other);
        using(var drives=new FileServer(personal)){
            drives.Listen(IPAddress.Loopback,41897);
            using var mobile=Client(phone);
            mobile.BaseAddress=new Uri("https://127.0.0.1:41897/");
            var roots=JsonSerializer.Deserialize<JsonElement>(await mobile.GetByteArrayAsync("roots"));
            Assert(roots.GetProperty("items").EnumerateArray().Any(x=>x.GetProperty("name").GetString()==drive.Path),"drive visible");
            string key=drive.Id+"/"+Path.GetRelativePath(drive.Path,root.FullName).Replace('\\','/');
            async Task<HttpResponseMessage> SendDrive(HttpMethod method,string operation,string path){
                using var request=new HttpRequestMessage(method,operation);
                request.Headers.Add("X-Path",B(path));
                return await mobile.SendAsync(request);
            }
            Assert((await SendDrive(HttpMethod.Get,"list",drive.Id)).IsSuccessStatusCode,"drive root listing");
            Assert((await SendDrive(HttpMethod.Post,"mkdir",key+"/folder")).IsSuccessStatusCode&&Directory.Exists(Path.Combine(root.FullName,"folder")),"create in temp via drive");
            Assert((await SendDrive(HttpMethod.Delete,"item",key+"/folder")).IsSuccessStatusCode,"delete temp via drive");
            Assert((await SendDrive(HttpMethod.Get,"list",drive.Id+"/..")).StatusCode==HttpStatusCode.Forbidden,"drive traversal denied");
            var privateKey=drive.Id+"/"+Path.GetRelativePath(drive.Path,trust.Folder).Replace('\\','/');
            Assert((await SendDrive(HttpMethod.Get,"list",privateKey)).StatusCode==HttpStatusCode.Forbidden,"trust directory denied");
        }
        async Task Denied(HttpClient c,string label){
            try{using var resp=await c.GetAsync("roots");Assert(!resp.IsSuccessStatusCode,label);}
            catch(HttpRequestException){Assert(true,label);}
        }
        byte[] data=new byte[3*1024*1024+13];
        RandomNumberGenerator.Fill(data);
        string hash=Convert.ToHexString(SHA256.HashData(data));
        async Task<HttpResponseMessage> Request(string route,string name="",int start=0,string? digest=null,string? tag=null,bool replace=false){
            var method=route switch{"upload"=>HttpMethod.Put,"item"=>HttpMethod.Delete,"rename" or "mkdir"=>HttpMethod.Post,_=>HttpMethod.Get};
            using var req=new HttpRequestMessage(method,route);
            req.Headers.Add("X-Path",B(share.Id+(name==""?"":"/"+name)));
            if(route=="rename")req.Headers.Add("X-Name",B("new"));
            if(route is "upload" or "offset"){
                req.Headers.Add("X-Size",data.Length.ToString());req.Headers.Add("X-Sha256",digest??hash);
                req.Headers.Add("X-Offset",start.ToString());
                if(replace)req.Headers.Add("X-Replace","1");
                if(route=="upload"){
                    req.Headers.ExpectContinue=true;
                    req.Content=new StreamContent(new MemoryStream(data,start,data.Length-start,false));
                }
            }
            if(start>0&&route=="download")req.Headers.Range=new System.Net.Http.Headers.RangeHeaderValue(start,null);
            if(tag!=null)req.Headers.Add("If-Match","\""+tag+"\"");
            return await known.SendAsync(req);
        }
        async Task<JsonElement> Read(string route,string name=""){
            using var response=await Request(route,name);
            response.EnsureSuccessStatusCode();
            return JsonSerializer.Deserialize<JsonElement>(await response.Content.ReadAsByteArrayAsync());
        }
        await Denied(unknown,"unknown");
        await Denied(known,"paired without file grant");
        trust.Shares.Grant(id,true);
        Assert((await Read("roots")).GetProperty("items").GetArrayLength()==1,"roots");
        Assert((await Request("mkdir","private")).StatusCode==HttpStatusCode.Forbidden,"read-only");
        trust.Shares.Toggle(share);
        foreach(var bad in new[]{"../x","NUL.txt","AUX","file:ads","a\\b","/outside","bad."})
            Assert((await Request("stat",bad)).StatusCode==HttpStatusCode.Forbidden,"invalid path "+bad);
        string junction=Path.Combine(root.FullName,"outside");
        var pi=new System.Diagnostics.ProcessStartInfo("cmd.exe"){UseShellExecute=false,CreateNoWindow=true};
        pi.ArgumentList.Add("/d");pi.ArgumentList.Add("/c");pi.ArgumentList.Add("mklink");
        pi.ArgumentList.Add("/J");pi.ArgumentList.Add(junction);pi.ArgumentList.Add(outside.FullName);
        using(var proc=System.Diagnostics.Process.Start(pi)!){
            await proc.WaitForExitAsync();
            if(proc.ExitCode!=0)throw new Exception("junction setup");
        }
        Assert((await Request("list","outside")).StatusCode==HttpStatusCode.Forbidden,"junction escape");
        Directory.Delete(junction);
        outside.Delete();
        Assert((await Request("mkdir","sub")).IsSuccessStatusCode && (await Request("rename","sub")).IsSuccessStatusCode &&
            (await Request("item","new")).IsSuccessStatusCode,"mkdir rename delete");
        const string file="café.txt";
        string target=Path.Combine(root.FullName,file);
        using(var tcp=new TcpClient("127.0.0.1",port)){
            using var ssl=new SslStream(tcp.GetStream(),false,(_,c,_,_)=>c?.GetCertHashString(HashAlgorithmName.SHA256)==trust.Id);
            await ssl.AuthenticateAsClientAsync(new SslClientAuthenticationOptions{
                TargetHost="127.0.0.1",ClientCertificates=new X509CertificateCollection{phone}});
            await ssl.WriteAsync(Encoding.ASCII.GetBytes($"PUT /upload HTTP/1.1\r\nHost: localhost\r\nX-Path: {B(share.Id+"/"+file)}\r\nX-Size: {data.Length}\r\nX-Sha256: {hash}\r\nX-Offset: 0\r\nContent-Length: {data.Length}\r\n\r\n"));
            await ssl.WriteAsync(data.AsMemory(0,200000));
            await ssl.FlushAsync();
        }
        await Task.Delay(400);
        int offset=(await Read("offset",file)).GetProperty("offset").GetInt32();
        Assert(offset>0&&offset<data.Length&&!File.Exists(target),"cancel keeps part only");
        Assert((await Read("list")).GetProperty("items").GetArrayLength()==0,"hidden temp");
        Assert((await Request("upload",file,offset)).IsSuccessStatusCode,"resume stream");
        var meta=await Read("hash",file);
        string tag=meta.GetProperty("tag").GetString()!;
        Assert(meta.GetProperty("hash").GetString()==hash,"SHA-256");
        Assert((await Read("list")).GetProperty("items")[0].GetProperty("name").GetString()==file,"listing");
        using var range=await Request("download",file,12345,tag:tag);
        Assert(range.StatusCode==HttpStatusCode.PartialContent && (await range.Content.ReadAsByteArrayAsync()).AsSpan().SequenceEqual(data.AsSpan(12345)),"Range");
        Assert((await Request("download",file,2,tag:"bad")).StatusCode==HttpStatusCode.PreconditionFailed,"stale tag");
        Assert((await Request("upload",file)).StatusCode==HttpStatusCode.Conflict,"conflict");
        Assert((await Request("upload",file,digest:new string('0',64),replace:true)).StatusCode==HttpStatusCode.UnprocessableEntity &&
            File.ReadAllBytes(target).SequenceEqual(data),"bad hash preserves destination");
        Assert((await Request("upload",file,replace:true)).IsSuccessStatusCode,"replace");
        Assert((await Request("item",file)).IsSuccessStatusCode,"delete");
        root.Delete();
        trust.Shares.Remove(share);
        trust.Revoke(id);
        await Denied(known,"revoked");
    }
}
