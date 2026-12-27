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
    readonly StackPanel grants=new();
    readonly ListBox jobs=new(){Height=120},roots=new(){Height=160},peers=new(){Height=132};
    readonly Image qr=new(){Width=228,Height=228,Margin=new Thickness(0,10,0,10)};
    readonly TextBox backup=new(){IsReadOnly=true,TextWrapping=TextWrapping.Wrap,MaxHeight=105,VerticalScrollBarVisibility=ScrollBarVisibility.Auto};
    readonly TextBlock noPeers=new(){Text="Sin móviles vinculados"};
    void BuildMedia(){
        var media=trust.Media;
        var options=media.Options;
        duration.ItemsSource=new[]{"15","30","45","60"};duration.SelectedIndex=0;
        var screens=new ComboBox{ItemsSource=Captures.Monitors(),SelectedItem=options.Monitor};
        if(screens.SelectedIndex<0&&screens.Items.Count>0)screens.SelectedIndex=0;
        var path=new TextBox{Text=options.Output,IsReadOnly=true};
        var quota=new TextBox{Text=options.MiB.ToString()};
        var ttl=new TextBox{Text=options.Hours.ToString()};
        void Pick(){
            var dialog=new OpenFolderDialog();
            if(dialog.ShowDialog(this)!=true)return;
            var dir=dialog.FolderName;
            if(dir.StartsWith(@"\\")||new DriveInfo(Path.GetPathRoot(dir)!).DriveType!=DriveType.Fixed)
                throw new IOException("Elige una carpeta local sin enlaces.");
            using var guard=new SafePath(dir,"");
            path.Text=dir;
        }
        void Update(){
            if(!int.TryParse(quota.Text,out int limit)||limit is <1 or >16384||
                !int.TryParse(ttl.Text,out int hours)||hours is <1 or >720)
                throw new IOException("Usa una cuota de 1 a 16384 MiB y una caducidad de 1 a 720 horas.");
            media.Configure(media.Options with{Output=path.Text,Monitor=screens.Text,MiB=limit,Hours=hours});
            media.Sweep();Result("Ajustes guardados");
        }
        sections[names[3]]=Column(
            Card(Heading("Capturar en Android"),Notice(),Row(AdbButton("Capturar PNG…",()=>SaveCapture(0),true),
                Label("Duración (s)"),duration,AdbButton("Grabar MP4…",()=>SaveCapture(int.Parse(duration.Text))))),
            Card(Heading("Permisos por móvil · pantalla del PC"),grants,
                Label("Reconecta el móvil al autorizar. Desmarcar la pantalla en vivo detiene el visor. Sin audio.")),
            Card(Heading("Captura del PC"),Label("Monitor predeterminado"),screens,
                Label("Carpeta de copias conservadas en el PC"),WithAction(path,ActionButton("Elegir…",Pick)),
                Columns(Column(Label("Cuota temporal (MiB)"),quota),Column(Label("Caducidad (horas)"),ttl)),
                ActionButton("Guardar ajustes",Update,true)),
            Card(Heading("Temporales de todos los móviles"),jobs,ActionButton("Limpiar temporales",()=>{
                if(Confirm("¿Eliminar los temporales inactivos de todos los móviles?")){media.Sweep(true);RefreshJobs();}
            })));
    }
    void RefreshMedia(){
        grants.Children.Clear();
        foreach(var p in trust.List()){
            CheckBox Grant(string label,bool enabled,Action<bool> apply){
                var box=new CheckBox{Content=label,IsChecked=enabled};
                box.Click+=(_,_)=>{
                    try{apply(box.IsChecked==true);Result("Permiso actualizado");}
                    catch(Exception e){box.IsChecked=box.IsChecked!=true;Result(e.Message,true);}
                };
                return box;
            }
            grants.Children.Add(Columns(Label(p.Value+" · "+p.Key[..8],14,"Ink"),
                Grant("PNG y clips",trust.Media.Allowed(p.Key),v=>trust.Media.Grant(p.Key,v)),
                Grant("Pantalla en vivo",trust.Live.Allowed(p.Key),v=>trust.Live.Grant(p.Key,v))));
        }
        if(grants.Children.Count==0)grants.Children.Add(Label("Añade un móvil en Red y vínculo."));
        RefreshJobs();
    }
    void RefreshJobs(){
        var items=trust.Media.List().Select(j=>j.ToString()).ToArray();
        if(!items.SequenceEqual(jobs.Items.Cast<string>()))jobs.ItemsSource=items;
    }
    void BuildNetwork(){
        peers.DisplayMemberPath="Value";
        ClearCode();
        sections[names[6]]=Column(Card(Heading("Red privada · mTLS"),
            Label(network.Length==0?"Solo local · se requiere una red privada para Wi-Fi":network,15,"Mint"),
            Label("Huella SHA-256"),new TextBox{Text=trust.Id,IsReadOnly=true,TextWrapping=TextWrapping.Wrap}),
            Columns(Card(Heading("Móviles vinculados"),noPeers,peers,
                Row(ActionButton("Añadir móvil",()=>{
                    if(network.Length!=0||Confirm("Sin red privada. El código solo funcionará con un túnel USB local. ¿Continuar?"))GenerateCode();
                },true),ActionButton("Revocar",()=>{
                    if(peers.SelectedItem is KeyValuePair<string,string> p&&Confirm("¿Revocar "+p.Value+"?"))trust.Revoke(p.Key);
                })),qr,backup),
            Column(Card(Heading("Unidades del PC"),roots,Label("Acceso con los permisos del usuario. Se excluyen los enlaces y el perfil de confianza de Bridge.")),
                Card(Heading("Permisos"),Label("Revocar el vínculo retira el acceso del móvil."),
                    ActionButton("Permisos de captura y visor",()=>SelectPage(names[3]))))));
    }
    void RefreshNetwork(){
        peers.ItemsSource=trust.List().Select(p=>new KeyValuePair<string,string>(p.Key,p.Value+" · "+p.Key[..12])).ToArray();
        noPeers.Visibility=peers.Items.Count==0?Visibility.Visible:Visibility.Collapsed;
        roots.ItemsSource=trust.FileRoots().ToArray();
    }
    void ClearCode(){
        qr.Source=null;backup.Clear();qr.Visibility=backup.Visibility=Visibility.Collapsed;
    }
    public void GenerateCode(){
        ClearCode();
        backup.Text=invite();
        using var data=QRCoder.QRCodeGenerator.GenerateQrCode(backup.Text,QRCoder.QRCodeGenerator.ECCLevel.M);
        using var image=new QRCoder.PngByteQRCode(data);
        using var stream=new MemoryStream(image.GetGraphic(5));
        var bitmap=new BitmapImage();
        bitmap.BeginInit();bitmap.CacheOption=BitmapCacheOption.OnLoad;bitmap.StreamSource=stream;bitmap.EndInit();
        bitmap.Freeze();qr.Source=bitmap;
        qr.Visibility=backup.Visibility=Visibility.Visible;
        backup.Focus();backup.SelectAll();
    }
}
