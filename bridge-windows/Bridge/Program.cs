using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using Makaretu.Dns;
using QRCoder;
using System.Runtime.InteropServices;

namespace Kike;

internal static class Program
{
    [STAThread]
    static void Main(string[] args)
    {
        if(args.Length==4&&args[0]=="--live"){
            ApplicationConfiguration.Initialize();
            Environment.ExitCode=DesktopWorker.Live(args[1],int.Parse(args[2]),int.Parse(args[3]));
            return;
        }
        if(args.Length==4 && args[0]=="--media"){
            ApplicationConfiguration.Initialize();
            Environment.ExitCode=DesktopWorker.Run(args[1],args[2],int.Parse(args[3]));
            return;
        }
        using var single=new Mutex(true,@"Local\ADBkikeBridge-191",out var first);
        if(!first) return;
        ApplicationConfiguration.Initialize();
        try {
            var trust=new Trust(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"ADBkikeBridge")){PersonalDrives=true};
            using var tray=new Tray(trust);
            if(args.Contains("--measure-qr"))tray.WarmupQr();
            Application.Run(tray);
        } catch(Exception e) { MessageBox.Show(e.Message,"NEXO Bridge"); }
    }
}

internal sealed class Tray : ApplicationContext
{
    readonly ushort Port;
    readonly bool loopbackOnly;
    readonly Trust trust;
    readonly NotifyIcon icon=new() { Text="NEXO Bridge", Icon=Icon.ExtractAssociatedIcon(Application.ExecutablePath)??SystemIcons.Application };
    readonly List<IPAddress> addresses=new();
    Server? server;
    FileServer? files;
    MulticastService? multicast;
    ServiceDiscovery? discovery;
    LanDiscovery? udp;
    string udpState="sin LAN privada";
    IManagement? window;
    readonly Control dispatcher=new();
    readonly System.Windows.Forms.Timer timer=new() { Interval=30000 };
    string network="";

    public Tray(Trust trust,ushort port=41791,bool loopbackOnly=false)
    {
        this.Port=port;
        this.loopbackOnly=loopbackOnly;
        this.trust=trust;
        dispatcher.CreateControl();
        var menu=new ContextMenuStrip();
        menu.Items.Add("Gestionar",null,(_,_)=>Manage());
        menu.Items.Add("Diagnóstico LAN",null,(_,_)=>{
            RefreshNetwork();
            MessageBox.Show($"IPv4 LAN: {(addresses.Count==0?"ninguna":string.Join(", ",addresses))}\nTCP: {Port}\nUDP: {LanDiscovery.Port} · {udpState}\npcId: {trust.Id}","NEXO Bridge");
        });
        menu.Items.Add("Salir",null,(_,_)=>ExitThread());
        icon.ContextMenuStrip=menu;
        icon.DoubleClick+=(_,_)=>Manage();
        RefreshNetwork();
        Microsoft.Win32.SystemEvents.SessionSwitch+=SessionChange;
        timer.Tick+=(_,_)=>{RefreshNetwork();trust.Media.Sweep();};
        timer.Start();
        NetworkChange.NetworkAddressChanged+=OnChange;
        icon.Visible=true;
    }

    void SessionChange(object sender,Microsoft.Win32.SessionSwitchEventArgs e){
        if(e.Reason is Microsoft.Win32.SessionSwitchReason.SessionLock or Microsoft.Win32.SessionSwitchReason.ConsoleDisconnect or Microsoft.Win32.SessionSwitchReason.RemoteDisconnect){
            trust.Live.Stop();
            Scrcpy.Stop();
        }
    }
    void OnChange(object? sender,EventArgs e) => dispatcher.BeginInvoke(RefreshNetwork);

    // netlistmgr.h: GetAdapterId returns a GUID that IDispatch cannot marshal by name.
    [ComImport, Guid("DCB00005-570F-4A9B-8D69-199FDBA5723B"), InterfaceType(ComInterfaceType.InterfaceIsDual)]
    interface INetworkConnection
    {
        [return:MarshalAs(UnmanagedType.Interface)] object GetNetwork();
        bool IsConnectedToInternet();
        bool IsConnected();
        int GetConnectivity();
        Guid GetConnectionId();
        Guid GetAdapterId();
    }

    internal static IEnumerable<(Guid Id,int Category)> Profiles()
    {
        dynamic manager=Activator.CreateInstance(Type.GetTypeFromCLSID(new Guid("DCB00C01-570F-4A9B-8D69-199FDBA5723B"))!)!;
        foreach(INetworkConnection connection in manager.GetNetworkConnections())
            yield return (connection.GetAdapterId(),(int)((dynamic)connection.GetNetwork()).GetCategory());
    }
    static HashSet<Guid> PrivateAdapters()
    {
        var ids=new HashSet<Guid>();
        try {
            foreach(var profile in Profiles())
                if(profile.Category==1) ids.Add(profile.Id);
        } catch { ids.Clear(); }
        return ids;
    }
    void RefreshNetwork()
    {
        var ids=loopbackOnly ? new HashSet<Guid>() : PrivateAdapters();
        bool Allowed(NetworkInterface nic) => nic.OperationalStatus==OperationalStatus.Up &&
            nic.NetworkInterfaceType!=NetworkInterfaceType.Loopback && Guid.TryParse(nic.Id,out var id) && ids.Contains(id);
        var routes=new List<LanDiscovery.Route>();
        foreach(var nic in NetworkInterface.GetAllNetworkInterfaces().Where(Allowed)){
            try {
                var props=nic.GetIPProperties();
                foreach(var a in props.UnicastAddresses)
                    if(a.Address.AddressFamily==AddressFamily.InterNetwork && IsLocal(a.Address))
                        routes.Add(new(a.Address,a.IPv4Mask,props.GetIPv4Properties().Index));
            } catch(NetworkInformationException){ }
        }
        var ips=routes.Select(r=>r.Address).Distinct().ToList();
        var key=string.Join(",",routes.Select(r=>r.ToString()).Order());
        void StartUdp(){
            if(udp!=null||addresses.Count==0)return;
            var active=routes.Where(r=>addresses.Contains(r.Address) &&
                !r.Mask.Equals(IPAddress.Any) && !r.Mask.Equals(IPAddress.Broadcast) &&
                !r.Mask.Equals(IPAddress.Parse("255.255.255.254"))).ToArray();
            if(active.Length==0){udpState="sin subred con broadcast";return;}
            try {udp=new LanDiscovery(trust.Id,Port,active);udpState="activo";}
            catch(Exception ex){udpState="no disponible · "+ex.Message;}
        }
        if(server!=null && network==key){StartUdp();return;}
        window?.Close();
        StopNetwork();
        network=key;
        files=new FileServer(trust);
        int filePort=Port+100;
        try {files.Listen(IPAddress.Loopback,filePort);}
        catch(SocketException){filePort=0;}
        server=new Server(trust){FilePort=filePort};
        server.Listen(IPAddress.Loopback,Port);
        addresses.Clear();
        foreach(var ip in ips) {
            try { server.Listen(ip,Port); addresses.Add(ip); } catch(SocketException) { }
            if(filePort!=0)try {files.Listen(ip,filePort);} catch(SocketException){icon.Text="ADBkike · HTTPS no disponible";}
        }
        if(addresses.Count==0) return;
        StartUdp();
        try {
            multicast=new MulticastService(nics=>nics.Where(Allowed));
            discovery=new ServiceDiscovery(multicast);
            discovery.Advertise(new ServiceProfile("ADB-"+trust.Id[..12],"_adbkike._tcp",Port,addresses));
            multicast.Start();
            discovery.Advertise(new ServiceProfile("NEXO-"+trust.Id[..12],"_nexo-pc._tcp",Port,addresses));
        } catch { icon.Text="NEXO Bridge · mDNS limitado"; }
    }
    internal static bool PrivateRoute(IPAddress source,IPAddress peer){
        if(!IsLocal(source)||!IsLocal(peer))return false;
        var ids=PrivateAdapters();
        return NetworkInterface.GetAllNetworkInterfaces().Any(n=>Guid.TryParse(n.Id,out var id)&&ids.Contains(id)
            && n.GetIPProperties().UnicastAddresses.Any(a=>a.Address.Equals(source)&&
                a.PrefixLength>0 && SameSubnet(source,peer,a.IPv4Mask)));
    }
    internal static bool SameSubnet(IPAddress a,IPAddress b,IPAddress mask){
        var x=a.GetAddressBytes();var y=b.GetAddressBytes();var m=mask.GetAddressBytes();
        return Enumerable.Range(0,4).All(i=>(x[i]&m[i])==(y[i]&m[i]));
    }
    internal static bool IsLocal(IPAddress ip)
    {
        var b=ip.GetAddressBytes();
        return b[0]==10 || b[0]==192 && b[1]==168 || b[0]==172 && b[1]>=16 && b[1]<=31;
    }
    void StopNetwork()
    {
        udp?.Dispose();udp=null;udpState="sin LAN privada";
        server?.Dispose();
        files?.Dispose();
        discovery?.Dispose(); discovery=null;
        multicast?.Dispose(); multicast=null;
        trust.Cancel();
    }
    internal string AddPhone() => trust.Invite(addresses.Select(a=>a.ToString()).DefaultIfEmpty("127.0.0.1"),Port);
    internal void Revoke(string peer) => trust.Revoke(peer);

    internal void WarmupQr()
    {
        if(addresses.Count==0 || multicast==null || discovery==null)
            throw new InvalidOperationException("mDNS inactivo");
        Manage();
        window!.GenerateCode();
        if(!trust.Pending)throw new InvalidOperationException("QR no generado");
        window.Close();
    }

    void Manage(){
        if(window!=null){window.Activate();return;}
        RefreshNetwork();
        var dialog=window=new ManageWindow(trust,AddPhone,addresses.Count==0?"":string.Join(", ",addresses)+":"+Port);
        dialog.Closed+=(_,_)=>window=null;
        dialog.Show();
    }

    protected override void ExitThreadCore()
    {
        Microsoft.Win32.SystemEvents.SessionSwitch-=SessionChange;
        trust.Live.Stop();Scrcpy.Stop();
        NetworkChange.NetworkAddressChanged-=OnChange;
        timer.Dispose(); window?.Close(); StopNetwork(); icon.Dispose(); dispatcher.Dispose();
        base.ExitThreadCore();
    }
}



internal interface IManagement
{
    event EventHandler? Closed;
    void Show();
    void Activate();
    void Close();
    void GenerateCode();
}
