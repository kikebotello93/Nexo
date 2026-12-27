using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text.Json;

namespace Kike;

internal sealed class Trust
{
    readonly string file;
    readonly Dictionary<string,string> peers;
    string? secret;
    DateTime expires;
    public readonly X509Certificate2 Certificate;
    public readonly Shares Shares;
    public readonly PhoneHub Phones;
    public readonly LiveAccess Live;
    public readonly string Folder;
    public readonly Captures Media;
    public bool PersonalDrives {get;init;}
    public bool CanFiles(string peer)=>Known(peer)&&(PersonalDrives||Shares.Allowed(peer));
    public Share[] FileRoots(){
        if(!PersonalDrives)return Shares.Roots();
        return DriveInfo.GetDrives().Where(d=>d.DriveType!=DriveType.Network&&d.IsReady)
            .Select(d=>new Share("drive-"+d.Name[0],d.Name,d.DriveType!=DriveType.CDRom)).ToArray();
    }
    internal bool PrivatePath(string path){
        string prefix=Path.TrimEndingDirectorySeparator(Folder);
        return path.Equals(prefix,StringComparison.OrdinalIgnoreCase)||
            path.StartsWith(prefix+Path.DirectorySeparatorChar,StringComparison.OrdinalIgnoreCase);
    }
    public string Id => Certificate.GetCertHashString(HashAlgorithmName.SHA256);
    public event Action? Changed;
    public event Action<string>? Revoked;

    public Trust(string folder, X509Certificate2? testIdentity = null)
    {
        Folder=folder;
        Phones=new PhoneHub(this);
        Directory.CreateDirectory(folder);
        Shares=new Shares(folder);
        Media=new Captures(this,folder);
        Live=new LiveAccess(this);
        file = Path.Combine(folder, "phones.json");
        Certificate = testIdentity ?? Identity(Path.Combine(folder, "identity.txt"));
        peers = File.Exists(file) ? JsonSerializer.Deserialize<Dictionary<string,string>>(File.ReadAllText(file))! : new();
    }

    static X509Certificate2 Identity(string path)
    {
        using var store = new X509Store(StoreName.My, StoreLocation.CurrentUser);
        store.Open(OpenFlags.ReadWrite);
        if (File.Exists(path))
        {
            var cert = store.Certificates.Cast<X509Certificate2>().FirstOrDefault(c =>
                c.HasPrivateKey && c.GetCertHashString(HashAlgorithmName.SHA256) == File.ReadAllText(path));
            return cert ?? throw new InvalidOperationException("Identidad ausente en Certificados del usuario.");
        }
        using var key = CngKey.Create(CngAlgorithm.ECDsaP256, "ADBkike-"+Guid.NewGuid());
        using var ec = new ECDsaCng(key);
        var request = new CertificateRequest("CN=ADBkike Bridge", ec, HashAlgorithmName.SHA256);
        request.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature,true));
        var created = request.CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-1), DateTimeOffset.UtcNow.AddYears(10));
        store.Add(created);
        File.WriteAllText(path, created.GetCertHashString(HashAlgorithmName.SHA256));
        return created;
    }

    public string Invite(IEnumerable<string> addresses, int port, int seconds=120)
    {
        lock (peers)
        {
            secret = Convert.ToHexString(RandomNumberGenerator.GetBytes(24));
            expires = DateTime.UtcNow.AddSeconds(seconds);
            return $"ADB1:{Id}:{port}:{string.Join(",",addresses)}:{new DateTimeOffset(expires).ToUnixTimeSeconds()}:{secret}";
        }
    }
    public void Cancel() { lock(peers) secret=null; }
    public bool Pending { get { lock(peers) return secret!=null && DateTime.UtcNow < expires; } }
    public KeyValuePair<string,string>[] List() { lock(peers) return peers.ToArray(); }
    public bool Known(string id) { lock(peers) return peers.ContainsKey(id); }
    public bool Authorize(string id, string token, string name)
    {
        lock(peers)
        {
            if (token.Length==0) return peers.ContainsKey(id);
            if (!Pending || token!=secret || name.Length is <1 or >80) return false;
            secret=null;
            peers[id]=name;
            try { Save(); } catch { peers.Remove(id); throw; }
        }
        Changed?.Invoke();
        return true;
    }
    void Save()
    {
        File.WriteAllText(file+".tmp",JsonSerializer.Serialize(peers));
        File.Move(file+".tmp",file,true);
    }
    public void Revoke(string id)
    {
        lock(peers)
        {
            secret=null;
            if (!peers.Remove(id,out var old)) return;
            try { Save(); } catch { peers[id]=old; throw; }
        }
        Revoked?.Invoke(id);
        Live.Grant(id,false);
        if(Media.Options.Phones.Contains(id))Media.Grant(id,false);
        if(Shares.Allowed(id))Shares.Grant(id,false);
        Changed?.Invoke();
    }
}
