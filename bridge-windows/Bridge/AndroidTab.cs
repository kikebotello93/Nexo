namespace Kike;

using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Input;
using System.Windows.Threading;
using Microsoft.Win32;
using System.IO;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Windows.Media.Imaging;

internal sealed partial class ManageWindow
{
    record Config(string Exe,List<string> Hosts,string? Viewer=null,bool TurnScreenOff=false);
    record Target(string Key,bool Phone,string Label){
        public override string ToString()=>Label;
    }
    readonly ComboBox devices=new(),packages=new(),conflict=new(){Width=164},duration=new(){Width=94};
    readonly TextBox address=new(){Width=220},command=new(),localPath=new(),remotePath=new(){IsReadOnly=true};
    readonly ListBox local=new(){Height=224},files=new(){Height=224};
    readonly TextBox terminal=new(){Height=250,IsReadOnly=true,FontFamily=new FontFamily("Consolas"),
        VerticalContentAlignment=VerticalAlignment.Top,VerticalScrollBarVisibility=ScrollBarVisibility.Auto,HorizontalScrollBarVisibility=ScrollBarVisibility.Auto};
    readonly List<FrameworkElement> onlyAdb=new();
    readonly List<FrameworkElement> notices=new();
    readonly TextBlock model=new(),version=new(),battery=new(),state=new();
    readonly Border targetBar=new();
    string config="";
    Config settings=null!;
    string folder=System.IO.Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile),"Downloads");
    Target? Selected=>devices.SelectedItem as Target;
    CancellationTokenSource? current;
    TransferMeter? meter;
    bool refreshing;
    Button AdbButton(string text,Action action,bool primary=false){
        var b=ActionButton(text,action,primary);onlyAdb.Add(b);return b;
    }
    FrameworkElement Notice(){
        var hint=Row(Label("Selecciona un destino ADB autorizado para usar esta función."),
            ActionButton("Configurar ADB",()=>SelectPage("Dispositivos")));
        notices.Add(hint);return hint;
    }
    void BuildAndroid(DockPanel content){
        config=Path.Combine(trust.Folder,"android.json");
        string sdk=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"Android","Sdk","platform-tools","adb.exe");
        var path=(Environment.GetEnvironmentVariable("PATH")??"").Split(';').Where(Path.IsPathFullyQualified)
            .Select(dir=>Path.Combine(dir,"adb.exe")).FirstOrDefault(File.Exists);
        settings=new(File.Exists(sdk)?sdk:path??"",[]);
        try{if(File.Exists(config))settings=JsonSerializer.Deserialize<Config>(File.ReadAllText(config))??settings;}
        catch(Exception e){Result(e.Message,true);}
        var header=new DockPanel{Margin=new Thickness(0,0,12,14)};
        var cancel=ActionButton("Cancelar",()=>current?.Cancel());
        cancelButton=cancel;infoButton=ActionButton("Información",Info,true);
        Dock(header,cancel,System.Windows.Controls.Dock.Right);
        Dock(header,infoButton,System.Windows.Controls.Dock.Right);
        var label=Label("Destino",14);label.VerticalAlignment=VerticalAlignment.Center;
        Dock(header,label,System.Windows.Controls.Dock.Left);header.Children.Add(devices);
        targetBar.Child=header;Dock(content,targetBar,System.Windows.Controls.Dock.Top);
        devices.SelectionChanged+=(_,_)=>{if(!refreshing)ChangedTarget();};
        StackPanel Metric(string title,TextBlock value){
            value.FontSize=16;value.FontWeight=FontWeights.SemiBold;value.TextWrapping=TextWrapping.Wrap;
            value.Margin=new Thickness(0,2,10,2);
            return Column(Label(title),value);
        }
        var code=new PasswordBox{MaxLength=6,Width=205};
        sections[names[0]]=Column(
            Card(Columns(Metric("Modelo",model),Metric("Android",version),Metric("Batería",battery),Metric("Estado",state))),
            Card(Heading("Conexión ADB"),Label("IP y puerto de conexión del móvil o TV"),
                Row(address,ActionButton("Añadir",()=>SaveHost(false),true),AdbButton("Editar",()=>SaveHost(true)),
                    AdbButton("Quitar",()=>{
                        if(Selected is {Phone:false} t&&Confirm("¿Quitar "+t.Key+" de la lista?")){
                            settings.Hosts.Remove(t.Key);Save();
                        }
                    }))),
            Card(Heading("Depuración inalámbrica"),
                Label("En Android 11 o posterior, abre Depuración inalámbrica → Vincular con código. Escribe arriba la IP y el puerto de vinculación. Al terminar, cambia al puerto de conexión y pulsa Añadir."),
                Label("Código de vinculación",14,"Ink"),Row(code,ActionButton("Emparejar",()=>{
                    var secret=code.Password;code.Clear();
                    var endpoint=AndroidAdb.Address(address.Text.Trim());
                    Run(async(_,_,ct)=>{
                        using var pair=new AndroidAdb(settings.Exe,endpoint);
                        await pair.Open(ct);return await pair.Pair(secret,ct);
                    },new Target(endpoint,false,""),false);
                },true))),
            Card(WithAction(Label("Activa «Permitir acceso desde PC» en NEXO para usar archivos e información por mTLS."),
                ActionButton("Red y vínculo",()=>SelectPage(names[6])))));
        var adb=new TextBox{IsReadOnly=true,Text=settings.Exe};
        var viewer=new TextBox{IsReadOnly=true,Text=settings.Viewer??Scrcpy.Find(Environment.GetEnvironmentVariable("PATH"))};
        bool Pick(TextBox box,string exe){
            var picker=new OpenFileDialog{Filter=exe+"|"+exe};
            if(picker.ShowDialog(this)!=true)return false;
            box.Text=picker.FileName;
            settings=box==adb?settings with{Exe=box.Text}:settings with{Viewer=box.Text};Save();return true;
        }
        var screenOff=new CheckBox{Content="Abrir con pantalla apagada",IsChecked=settings.TurnScreenOff};
        screenOff.Click+=(_,_)=>{
            settings=settings with{TurnScreenOff=screenOff.IsChecked==true};
            try{Save();}catch(Exception e){Result(e.Message,true);}
        };
        sections[names[1]]=Column(Card(Heading("Pantalla de Android"),Notice(),
            Label("scrcpy sin audio. ADB clásico puede transmitir sin cifrar. Usa una LAN privada de confianza."),
            Row(AdbButton("Ver pantalla (scrcpy)",()=>{
                if(!File.Exists(viewer.Text)){
                    Result("No se encontró scrcpy. Elige scrcpy.exe.",true);
                    if(!Pick(viewer,"scrcpy.exe"))return;
                }
                string exe=viewer.Text;bool off=screenOff.IsChecked==true;
                Run(async(t,_,ct)=>{
                    using var session=new AndroidAdb(settings.Exe,t.Key);
                    await session.Open(ct);
                    return await Scrcpy.Launch(exe,session,t.Key,off,ct);
                },Selected,false);
            },true),screenOff),Label("Para detenerlo, cierra el visor o pulsa Cancelar.")),
            Card(Heading("Herramientas locales"),Label("Android Platform Tools"),WithAction(adb,ActionButton("Elegir adb.exe",()=>Pick(adb,"adb.exe"))),
                Label("scrcpy"),WithAction(viewer,ActionButton("Elegir scrcpy.exe",()=>Pick(viewer,"scrcpy.exe")))));
        BuildFiles();
        sections[names[4]]=Card(Heading("Aplicaciones instaladas"),Notice(),
            Row(AdbButton("Usuario",()=>Apps(false)),AdbButton("Sistema",()=>Apps(true))),packages,
            Row(AdbButton("Instalar APK…",Install,true),AdbButton("Desinstalar…",Uninstall)));
        void Execute(){
            if(current!=null||Selected is not {Phone:false})return;
            string cmd=command.Text;
            if(!string.IsNullOrWhiteSpace(cmd)){command.Clear();Run((_,a,ct)=>a!.Shell(ct,cmd));}
        }
        command.FontFamily=new FontFamily("Consolas");
        command.KeyDown+=(_,e)=>{if(e.Key==Key.Enter)Execute();};
        sections[names[5]]=Card(Heading("Terminal ADB"),Notice(),Label("El comando se ejecuta en el destino Android seleccionado."),
            WithAction(command,AdbButton("Ejecutar",Execute,true)),Label("Salida · UTF-8"),terminal);
        onlyAdb.AddRange([command,packages,duration]);
        RefreshTargets();ChangedTarget();
    }
    static DockPanel WithAction(FrameworkElement field,Button action){
        var line=new DockPanel();Dock(line,action,System.Windows.Controls.Dock.Right);line.Children.Add(field);return line;
    }
    void BuildFiles(){
        conflict.ItemsSource=new[]{"Omitir","Renombrar","Reemplazar"};conflict.SelectedIndex=0;
        localPath.Text=folder;localPath.TextChanged+=(_,_)=>local.ItemsSource=null;
        localPath.KeyDown+=(_,e)=>{if(e.Key==Key.Enter)TryLocal();};
        local.MouseDoubleClick+=(_,_)=>{
            if(local.SelectedItem is LocalEntry item&&item.Directory){
                localPath.Text=Path.Combine(folder,item.Name);TryLocal();
            }
        };
        sections[names[2]]=Column(Columns(
            Card(Heading("Este PC"),localPath,Row(ActionButton("↑ Subir",()=>{
                localPath.Text=Directory.GetParent(folder)?.FullName??folder;TryLocal();
            }),ActionButton("Cambiar carpeta…",()=>{
                var picker=new OpenFolderDialog{InitialDirectory=folder};
                if(picker.ShowDialog(this)==true){localPath.Text=picker.FolderName;TryLocal();}
            })),local,ActionButton("Enviar PC → Android",Upload,true)),
            Card(Heading("Android"),remotePath,Row(ActionButton("Listar archivos",ListFiles),ActionButton("Borrar",Delete)),
                files,ActionButton("Descargar Android → PC",Download,true))),
            Card(Row(Label("Conflicto en destino",14,"Ink"),conflict),Label("La carpeta de Android es fija. En el PC pulsa Intro tras editar la ruta.")));
    }
    Button infoButton=null!,cancelButton=null!;
    void ChangedTarget(){
        files.Items.Clear();packages.Items.Clear();log.Clear();terminal.Clear();progress.Text="";
        address.Text=Selected is {Phone:false} t?t.Key:"";
        model.Text=version.Text=battery.Text="—";
        state.Text=Selected is {Phone:true} p?trust.Phones.State(p.Key):Selected==null?"Sin destino":"Sin verificar";
        state.Foreground=Paint(state.Text=="Disponible"?"Mint":"Muted");
        status.Text=Selected==null?"Añade o vincula un dispositivo":"Pulsa Información para consultar el dispositivo";
        status.Foreground=Paint("Muted");
        Enable();
    }
    void Enable(){
        devices.IsEnabled=pages.IsEnabled=current==null;
        cancelButton.IsEnabled=current!=null;infoButton.IsEnabled=current==null&&Selected!=null;
        bool adb=Selected is {Phone:false};
        foreach(var view in onlyAdb)view.IsEnabled=adb;
        foreach(var view in notices)view.Visibility=adb?Visibility.Collapsed:Visibility.Visible;
        remotePath.Text=Selected==null?"Sin destino":adb?"ADB · /sdcard/Download":"mTLS · Intercambio";
    }
    record LocalEntry(string Name,bool Directory){
        public override string ToString()=>Directory?"[Carpeta]  "+Name:Name;
    }
    string LocalFolder(){
        var path=localPath.Text.Trim().Trim('"');
        if(!Path.IsPathFullyQualified(path)||!Directory.Exists(path))throw new IOException("Indica una carpeta existente del PC.");
        return Path.GetFullPath(path);
    }
    void LoadLocal(){
        folder=LocalFolder();localPath.Text=folder;
        var entries=new DirectoryInfo(folder).EnumerateFileSystemInfos()
            .Select(f=>new LocalEntry(f.Name,f is DirectoryInfo)).OrderByDescending(f=>f.Directory).ThenBy(f=>f.Name).ToArray();
        local.ItemsSource=entries;
    }
    void TryLocal(){
        try{LoadLocal();}catch(Exception ex){local.ItemsSource=null;Result(ex.Message,true);}
    }
    void RefreshTargets(string? key=null){
        if(current!=null)return;
        var entries=trust.List().Select(p=>new Target(p.Key,true,"mTLS · "+p.Value+" · "+p.Key[..8]+" · "+trust.Phones.State(p.Key))).ToList();
        lock(trust.Phones)foreach(var id in trust.Phones.Revoked)
            if(!trust.Known(id))entries.Add(new Target(id,true,"mTLS · "+id[..8]+" · Revocado"));
        entries.AddRange(settings.Hosts.Select(ip=>new Target(ip,false,"ADB · "+ip)));
        if(key==null&&entries.SequenceEqual(devices.Items.Cast<Target>()))return;
        string? old=Selected?.Key;
        refreshing=true;devices.Items.Clear();foreach(var target in entries)devices.Items.Add(target);
        if(entries.Count>0)devices.SelectedIndex=Math.Max(0,entries.FindIndex(t=>t.Key==(key??old)));
        refreshing=false;
        if(old!=Selected?.Key)ChangedTarget();
        else if(Selected is {Phone:true} p){
            state.Text=trust.Phones.State(p.Key);state.Foreground=Paint(state.Text=="Disponible"?"Mint":"Muted");
        }
        Enable();
    }
    void Save(string? key=null){
        File.WriteAllText(config+".tmp",JsonSerializer.Serialize(settings));File.Move(config+".tmp",config,true);
        RefreshTargets(key);
    }
    void SaveHost(bool edit){
        if(current!=null)return;
        string host=AndroidAdb.Address(address.Text.Trim());
        if(edit&&Selected is {Phone:false} t)settings.Hosts.Remove(t.Key);
        if(!settings.Hosts.Contains(host))settings.Hosts.Add(host);
        Save(host);
    }
    bool Confirm(string text)=>MessageBox.Show(this,text,"NEXO Bridge",MessageBoxButton.YesNo,MessageBoxImage.Warning,MessageBoxResult.No)==MessageBoxResult.Yes;
    async void Run(Func<Target,AndroidAdb?,CancellationToken,Task<string>> work,Target? target=null,bool connect=true,string? summary=null){
        if(current!=null)return;
        var t=target??Selected;
        if(t==null){Result("Selecciona un dispositivo",true);return;}
        using var cancel=current=new CancellationTokenSource(!connect&&target==Selected?Timeout.InfiniteTimeSpan:TimeSpan.FromMinutes(5));
        Enable();status.Text="Procesando…";progress.Text="";log.Clear();
        meter=new TransferMeter(value=>{
            if(!IsDisposed&&current==cancel)progress.Text=value;
        });
        try{
            using var a=t.Phone||!connect?null:new AndroidAdb(settings.Exe,t.Key);
            if(a!=null){a.Progress=meter.Report;await a.Open(cancel.Token);await a.Connect(cancel.Token);}
            var text=await work(t,a,cancel.Token);
            if(!IsDisposed)Result(string.IsNullOrEmpty(text)?"Completado":text,false,summary);
        }catch(Exception e){if(!IsDisposed){
            if(summary!=null){state.Text="Sin verificar";state.Foreground=Paint("Muted");}
            Result(e is OperationCanceledException?"Cancelado o tiempo agotado":e.Message,true);
        }}
        finally{current=null;if(!IsDisposed)Enable();}
    }
    internal static (string Model,string Version,string Battery) Describe(string raw,bool phone){
        var parts=phone?raw.Split('·'):raw.ReplaceLineEndings("\n").Split('\n');
        var level=Regex.Match(raw,phone?@"(\d{1,3})\s*%":@"(?m)^\s*level:\s*(\d{1,3})");
        string os=parts.Length<2?"—":parts[1].Trim().Replace("Android ","");
        return (parts[0].Trim(),os,level.Success&&int.Parse(level.Groups[1].Value)<=100?level.Groups[1].Value+"%":"—");
    }
    void Info()=>Run(async(t,a,ct)=>{
        var raw=t.Phone?(await trust.Phones.Call(t.Key,"info","",null,false,ct)).GetProperty("info").GetString()!:
            await a!.Shell(ct,"getprop ro.product.model; getprop ro.build.version.release; dumpsys battery | grep level; df -h /data");
        (model.Text,version.Text,battery.Text)=Describe(raw,t.Phone);
        state.Text=t.Phone?"Disponible":"ADB autorizado";state.Foreground=Paint("Mint");
        return raw;
    },summary:"Información actualizada");
    async Task<string[]> Names(Target t,AndroidAdb? a,CancellationToken ct){
        if(!t.Phone)return await a!.List(ct);
        return (await trust.Phones.Call(t.Key,"list","",null,false,ct)).GetProperty("files").Deserialize<string[]>()!;
    }
    static void Fill(ComboBox box,string[] entries){
        box.Items.Clear();foreach(var entry in entries)box.Items.Add(entry);if(entries.Length>0)box.SelectedIndex=0;
    }
    static void Fill(ListBox list,string[] entries){
        list.Items.Clear();foreach(var entry in entries)list.Items.Add(entry);
    }
    void ListFiles()=>Run(async(t,a,ct)=>{
        string[] names=await Names(t,a,ct);Fill(files,names);return names.Length+" archivos";
    });
    string FileName(){
        var name=files.SelectedItem as string??throw new ArgumentException("Lista y selecciona un archivo");
        SafePath.Name(name);return name;
    }
    string? ResolveName(string name,Func<string,bool> exists){
        SafePath.Name(name);
        if(!exists(name))return name;
        if(conflict.SelectedIndex==2)return name;
        if(conflict.SelectedIndex==0)return null;
        for(int n=1;n<=10000;n++){
            string alt=Path.GetFileNameWithoutExtension(name)+" ("+n+")"+Path.GetExtension(name);
            if(!exists(alt))return alt;
        }
        throw new IOException("Demasiadas copias");
    }
    void Upload(){
        if(local.SelectedItem is not LocalEntry item||item.Directory)throw new IOException("Selecciona un archivo del PC a la izquierda.");
        string source=Path.Combine(LocalFolder(),item.Name);
        Run(async(t,a,ct)=>{
            var names=await Names(t,a,ct);
            var name=ResolveName(Path.GetFileName(source),n=>names.Contains(n,StringComparer.OrdinalIgnoreCase));
            if(name==null)return "Envío omitido · Android ya contiene "+item.Name;
            bool replace=names.Contains(name,StringComparer.OrdinalIgnoreCase);
            if(t.Phone){
                using var f=File.OpenRead(source);
                await trust.Phones.Call(t.Key,"put",name,f,replace,ct,meter!.Report);
            }else await a!.Put(source,name,replace,ct);
            Fill(files,replace?names:[..names,name]);
            return "Enviado a Android: "+(t.Phone?"Intercambio/":"/sdcard/Download/")+name+"\r\nOrigen en PC: "+source;
        });
    }
    void Download()=>Receive(FileName(),null);
    void SaveCapture(int seconds)=>Receive("ADB-"+Guid.NewGuid().ToString("N")+(seconds==0?".png":".mp4"),seconds);
    void Receive(string original,int? seconds){
        string folder;
        if(seconds.HasValue){
            var picker=new OpenFolderDialog();
            if(picker.ShowDialog(this)!=true)return;
            folder=picker.FolderName;
        }else folder=LocalFolder();
        bool existed=File.Exists(Path.Combine(folder,original));
        var name=ResolveName(original,n=>n==original?existed:File.Exists(Path.Combine(folder,n)));
        if(name==null){Result("Descarga omitida · Ya existe en PC: "+Path.Combine(folder,original));return;}
        string dest=Path.Combine(folder,name);
        bool replace=existed&&name==original&&conflict.SelectedIndex==2;
        Run(async(t,a,ct)=>{
            string tmp=Path.Combine(folder,".adbkike-"+Guid.NewGuid().ToString("N"));
            try{
                if(seconds.HasValue)await a!.Capture(seconds.Value,tmp,ct);
                else if(t.Phone){
                    using var f=new FileStream(tmp,FileMode.CreateNew,FileAccess.Write);
                    await trust.Phones.Call(t.Key,"get",original,f,false,ct,meter!.Report);
                }else{
                    string path=AndroidAdb.Remote(original);
                    await a!.Shell(ct,$"test -f '{path}' && test ! -L '{path}'");
                    await a.Transfer(false,tmp,path,ct);
                }
                ct.ThrowIfCancellationRequested();File.Move(tmp,dest,replace);
                if(!seconds.HasValue&&!IsDisposed)TryLocal();
                return seconds.HasValue?"Captura guardada en PC: "+dest:"Descargado en PC: "+dest+
                    "\r\nOrigen en Android: "+(t.Phone?"Intercambio/":"/sdcard/Download/")+original;
            }finally{File.Delete(tmp);}
        });
    }
    void Delete(){
        var name=FileName();
        Run(async(t,a,ct)=>{
            if(t.Phone)await trust.Phones.Call(t.Key,"delete",name,null,false,ct);
            else{
                var path=AndroidAdb.Remote(name);
                await a!.Shell(ct,$"test -f '{path}' && test ! -L '{path}' && rm '{path}'");
            }
            Fill(files,await Names(t,a,ct));return "Eliminado";
        });
    }
    void Apps(bool system)=>Run(async(_,a,ct)=>{
        var text=await a!.Shell(ct,"pm list packages "+(system?"-s":"-3"));
        Fill(packages,text.Split('\n').Where(n=>n.StartsWith("package:")).Select(n=>n[8..].Trim()).Order().ToArray());
        return packages.Items.Count+" paquetes";
    });
    void Install(){
        var picker=new OpenFileDialog{Filter="Android|*.apk"};
        if(picker.ShowDialog(this)!=true||!Confirm("¿Instalar "+picker.SafeFileName+" en "+Selected?.Key+"?"))return;
        var path=picker.FileName;
        Run(async(_,a,ct)=>Verified(await a!.Device(ct,"install","-r",path)));
    }
    static string Verified(string result)=>result.Split('\n').Any(s=>s.Trim()=="Success")?"Operación completada":throw new IOException("ADB no confirmó el resultado: "+result);
    void Uninstall(){
        string pkg=AndroidAdb.Package(packages.Text);
        if(Confirm("¿Desinstalar "+pkg+" y sus datos de "+Selected?.Key+"?"))
            Run(async(_,a,ct)=>Verified(await a!.Device(ct,"uninstall",pkg)));
    }
}


