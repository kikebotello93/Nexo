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
using System.Windows.Forms.Integration;

internal sealed partial class ManageWindow : Window, IManagement
{
    readonly Trust trust;
    readonly Func<string> invite;
    readonly string network;
    readonly DispatcherTimer timer=new(){Interval=TimeSpan.FromSeconds(1.5)};
    readonly Dictionary<string,Button> nav=new();
    readonly Dictionary<string,FrameworkElement> sections=new();
    readonly StackPanel pages=new();
    readonly TextBlock title=new(),status=new(),progress=new();
    readonly TextBox log=new(){IsReadOnly=true,TextWrapping=TextWrapping.Wrap,VerticalScrollBarVisibility=ScrollBarVisibility.Auto,
        FontFamily=new FontFamily("Consolas"),Height=124,VerticalContentAlignment=VerticalAlignment.Top};
    readonly ScrollViewer scroll=new(){VerticalScrollBarVisibility=ScrollBarVisibility.Auto};
    readonly string[] names=["Dispositivos","Pantalla","Archivos","Capturas y grabaciones","Aplicaciones","Terminal","Red y vínculo"];
    readonly string[] paths=[
        "M2 4H22V17H2Z M8 21H16 M12 17V21",
        "M3 3H21V21H3Z M10 8L16 12 10 16Z",
        "M2 6Q2 4 4 4H10L13 7H20Q22 7 22 9V19H2Z",
        "M2 7H7L9 4H15L17 7H22V20H2Z M16 13A4 4 0 1 1 8 13A4 4 0 1 1 16 13",
        "M3 3H10V10H3Z M14 3H21V10H14Z M3 14H10V21H3Z M14 14H21V21H14Z",
        "M2 4H22V20H2Z M6 9L9 12 6 15 M12 15H17",
        "M10 14L14 10 M13 6L16 3A4 4 0 0 1 22 9L18 13 M11 18L8 21A4 4 0 0 1 2 15L6 11"];
    bool IsDisposed;
    string selected="";
    Brush Paint(string name)=>(Brush)Resources[name];
    static T Add<T>(T pane,params UIElement[] items) where T:Panel{
        foreach(var item in items)pane.Children.Add(item);
        return pane;
    }
    static StackPanel Column(params UIElement[] items)=>Add(new StackPanel(),items);
    static WrapPanel Row(params UIElement[] items)=>Add(new WrapPanel(),items);
    static Grid Columns(params UIElement[] items){
        var grid=new Grid();
        foreach(var item in items){
            Grid.SetColumn(item,grid.ColumnDefinitions.Count);
            grid.ColumnDefinitions.Add(new ColumnDefinition());
            grid.Children.Add(item);
        }
        return grid;
    }
    TextBlock Label(string text,int size=13,string color="Muted")=>new(){
        Text=text,Foreground=Paint(color),FontSize=size,TextWrapping=TextWrapping.Wrap,Margin=new Thickness(0,3,6,5)};
    TextBlock Heading(string text){
        var h=Label(text,16,"Ink");h.FontWeight=FontWeights.SemiBold;h.Margin=new Thickness(0,0,0,10);return h;
    }
    Border Card(params UIElement[] items)=>new(){
        Background=Paint("Card"),BorderBrush=Paint("Line"),BorderThickness=new Thickness(1),
        CornerRadius=new CornerRadius(12),Padding=new Thickness(18,15,14,15),Margin=new Thickness(0,0,12,14),Child=Column(items)};
    Button ActionButton(string text,Action run,bool primary=false){
        var b=new Button{Content=text};
        if(primary)b.Background=Paint("Blue");
        b.Click+=(_,_)=>{try{run();}catch(Exception e){Result(e.Message,true);}};
        return b;
    }
    System.Windows.Shapes.Path IconPath(string data,double size,string color="Muted")=>new(){
        Data=Geometry.Parse(data),Width=size,Height=size,Stretch=Stretch.Uniform,
        StrokeThickness=1.65,Stroke=Paint(color),StrokeLineJoin=PenLineJoin.Round,
        StrokeStartLineCap=PenLineCap.Round,StrokeEndLineCap=PenLineCap.Round};
    static void Dock(DockPanel parent,UIElement element,Dock side){
        DockPanel.SetDock(element,side);parent.Children.Add(element);
    }
    internal ManageWindow(Trust trust,Func<string> invite,string network,string? initialFolder=null){
        if(initialFolder!=null)folder=initialFolder;
        this.trust=trust;this.invite=invite;this.network=network;
        Resources=new ResourceDictionary{Source=new Uri("/NEXOBridge;component/Dark.xaml",UriKind.Relative)};
        Title="NEXO Bridge";Width=1180;Height=780;MinWidth=965;MinHeight=620;
        WindowStartupLocation=WindowStartupLocation.CenterScreen;
        FontFamily=new FontFamily("Segoe UI Variable Text, Segoe UI");FontSize=14;
        Background=Paint("Bg");Foreground=Paint("Ink");UseLayoutRounding=true;
        var chrome=new System.Windows.Shell.WindowChrome{CaptionHeight=42,GlassFrameThickness=new Thickness(0),
            ResizeBorderThickness=new Thickness(6),CornerRadius=new CornerRadius(0),UseAeroCaptionButtons=false};
        System.Windows.Shell.WindowChrome.SetWindowChrome(this,chrome);
        var shell=new DockPanel();
        Content=shell;
        var bar=new DockPanel{Height=44,Background=Paint("Rail")};
        Dock(shell,bar,System.Windows.Controls.Dock.Top);
        var brand=Label("NEXO Bridge",14,"Ink");brand.FontWeight=FontWeights.SemiBold;brand.VerticalAlignment=VerticalAlignment.Center;
        Icon=BitmapFrame.Create(new Uri("pack://application:,,,/NEXOBridge;component/Brand/nexo.ico"));
        Dock(bar,new Image{Source=Icon,Width=24,Height=24,Margin=new Thickness(20,0,10,0)},System.Windows.Controls.Dock.Left);
        void CaptionButton(string text,string path,Action click){
            var button=ActionButton(text,click);
            button.ToolTip=text;button.Width=48;button.Margin=new Thickness(0);button.Background=Brushes.Transparent;
            button.Content=IconPath(path,13,"Ink");
            System.Windows.Shell.WindowChrome.SetIsHitTestVisibleInChrome(button,true);
            Dock(bar,button,System.Windows.Controls.Dock.Right);
        }
        CaptionButton("Cerrar","M1 1L13 13 M1 13L13 1",Close);
        CaptionButton("Maximizar o restaurar","M1 1H13V13H1Z",()=>WindowState=WindowState==WindowState.Maximized?WindowState.Normal:WindowState.Maximized);
        CaptionButton("Enviar a la bandeja","M1 7H13",Close);
        bar.Children.Add(brand);
        StateChanged+=(_,_)=>{
            if(WindowState==WindowState.Minimized)Dispatcher.InvokeAsync(Close);
            shell.Margin=new Thickness(WindowState==WindowState.Maximized?8:0);
        };
        var rail=new DockPanel{Background=Paint("Rail"),Width=252};
        Dock(shell,rail,System.Windows.Controls.Dock.Left);
        var menu=new StackPanel{Margin=new Thickness(12,28,12,12)};
        for(int i=0;i<names.Length;i++){
            var name=names[i];
            var b=ActionButton(name,()=>SelectPage(name));
            b.HorizontalContentAlignment=HorizontalAlignment.Stretch;
            b.Padding=new Thickness(12,12,7,12);b.Margin=new Thickness(0,2,0,2);
            var line=new DockPanel();var glyph=IconPath(paths[i],18,"Ink");
            glyph.Margin=new Thickness(0,0,12,0);Dock(line,glyph,System.Windows.Controls.Dock.Left);
            line.Children.Add(new TextBlock{Text=name,TextWrapping=TextWrapping.Wrap,FontWeight=FontWeights.Medium});
            b.Content=line;nav.Add(name,b);menu.Children.Add(b);
        }
        var lan=Label(network.Length>0?"●   LAN privada":"●   Solo equipo local",13,network.Length>0?"Mint":"Muted");
        lan.Margin=new Thickness(26,0,0,22);
        Dock(rail,lan,System.Windows.Controls.Dock.Bottom);rail.Children.Add(menu);
        var content=new DockPanel{Margin=new Thickness(28,18,14,16)};
        shell.Children.Add(content);
        title.FontSize=25;title.FontWeight=FontWeights.SemiBold;title.Margin=new Thickness(0,0,0,16);
        Dock(content,title,System.Windows.Controls.Dock.Top);
        var details=ActionButton("Mostrar registro",()=>{
            log.Visibility=log.Visibility==Visibility.Visible?Visibility.Collapsed:Visibility.Visible;
        });
        log.Visibility=Visibility.Collapsed;
        log.IsVisibleChanged+=(_,_)=>details.Content=log.IsVisible?"Ocultar registro":"Mostrar registro";
        var footer=new DockPanel{Margin=new Thickness(0,0,10,0)};
        Dock(footer,details,System.Windows.Controls.Dock.Right);
        status.VerticalAlignment=VerticalAlignment.Center;status.TextTrimming=TextTrimming.CharacterEllipsis;
        status.Foreground=Paint("Muted");status.Text="Sin operaciones pendientes";
        footer.Children.Add(status);progress.Foreground=Paint("Mint");
        Dock(content,Column(progress,footer,log),System.Windows.Controls.Dock.Bottom);
        BuildAndroid(content);
        BuildMedia();
        BuildNetwork();
        Enable();
        content.Children.Add(scroll);scroll.Content=pages;
        SelectPage(names[0]);
        trust.Changed+=TrustChanged;
        timer.Tick+=Tick;
        Loaded+=(_,_)=>timer.Start();
        Closed+=(_,_)=>{
            IsDisposed=true;timer.Stop();timer.Tick-=Tick;trust.Changed-=TrustChanged;
            current?.Cancel();Scrcpy.Stop();trust.Cancel();ClearCode();
            Content=null;
        };
    }
    void IManagement.Show(){
        ElementHost.EnableModelessKeyboardInterop(this);
        Show();
    }
    void IManagement.Activate()=>Activate();
    internal void SelectPage(string name){
        selected=name;title.Text=name;
        foreach(var (key,b) in nav)b.Background=key==name?Paint("Blue"):Brushes.Transparent;
        pages.Children.Clear();pages.Children.Add(sections[name]);scroll.ScrollToTop();
        targetBar.Visibility=name==names[6]?Visibility.Collapsed:Visibility.Visible;
        if(name=="Archivos"&&current==null)TryLocal();
        if(name==names[3])RefreshMedia();
        if(name==names[6])RefreshNetwork();
        if(name=="Terminal")command.Focus();
    }
    void Result(string text,bool error=false,string? summary=null){
        if(IsDisposed)return;
        log.Text=text.ReplaceLineEndings();
        status.Text=summary??text.Split('\n')[0].Trim();
        status.ToolTip=status.Text;status.Foreground=error?Brushes.LightSalmon:Paint("Mint");
        if(selected=="Terminal")terminal.Text=log.Text;
    }
    void Tick(object? sender,EventArgs e){
        RefreshTargets();
        if(!trust.Pending&&qr.Source!=null)ClearCode();
        if(selected==names[3])RefreshJobs();
    }
    void TrustChanged()=>Dispatcher.InvokeAsync(()=>{
        if(IsDisposed)return;
        RefreshTargets();RefreshNetwork();RefreshMedia();ClearCode();
    });
}
