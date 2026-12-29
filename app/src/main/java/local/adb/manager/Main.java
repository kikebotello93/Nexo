package local.adb.manager;

import android.app.*;
import android.content.*;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.text.InputType;
import android.text.TextUtils;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class Main extends Activity {
    private static final int PICK_APK = 21;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<Button> controls = new ArrayList<>();
    private EditText host, port;
    private TextView status;
    private boolean busy;
    private FilePanels filePanels;
    private FrameLayout root;
    private LinearLayout dashboard, sectionBody;
    private TextView sectionTitle, connectionBadge;
    private View connectionDot;
    private Button thisDeviceBtn, reconnectBtn;
    private ScrollView viewport;
    private LinearLayout toolbarActions;
    private final Map<String, Button> navItems = new LinkedHashMap<>();
    private View notice;
    private Runnable noticeDismiss;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private FrameLayout stage;
    private View toolView;
    private Runnable toolClose;
    private TextView toolbarTitle;
    private String selectedSection = "Conexión";
    private int navigationGeneration;

    private boolean isWide() {
        return getResources().getConfiguration().screenWidthDp >= 600
                || (getResources().getConfiguration().uiMode & 15) == 4;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Style.loadFonts(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Style.BASE);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(12), dp(12), dp(12), dp(16));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        root = new FrameLayout(this);
        root.setBackgroundColor(Style.BASE);
        viewport = scroll;

        connectionBadge = new TextView(this);
        connectionBadge.setText("○  Sin conexión verificada");
        connectionBadge.setTextSize(11);
        connectionBadge.setTypeface(Style.MONO);
        connectionBadge.setTextColor(Style.SECONDARY);
        connectionBadge.setSingleLine(true);
        connectionBadge.setEllipsize(TextUtils.TruncateAt.END);
        connectionBadge.setGravity(Gravity.CENTER_VERTICAL);

        buildShell();

        dashboard = new LinearLayout(this);
        dashboard.setOrientation(LinearLayout.VERTICAL);
        page.addView(dashboard);

        // Tarjeta de conexión
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Style.panel(this, Style.SURFACE, Style.DIVIDER, 12));
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
        cardParams.bottomMargin = dp(10);
        dashboard.addView(card, cardParams);

        LinearLayout cardHeader = new LinearLayout(this);
        cardHeader.setGravity(Gravity.CENTER_VERTICAL);
        ImageView plugIcon = new ImageView(this);
        plugIcon.setImageDrawable(Style.icon(this, "plug", Style.ACCENT, 18));
        LinearLayout.LayoutParams plugSize = new LinearLayout.LayoutParams(dp(18), dp(18));
        plugSize.setMarginEnd(dp(8));
        cardHeader.addView(plugIcon, plugSize);
        TextView connectTitle = new TextView(this);
        connectTitle.setText("Conectar por ADB (TCP)");
        connectTitle.setTextSize(15);
        connectTitle.setTypeface(Style.SEMIBOLD);
        connectTitle.setTextColor(Style.TEXT);
        connectTitle.setIncludeFontPadding(false);
        cardHeader.addView(connectTitle);
        card.addView(cardHeader);

        TextView connectSub = new TextView(this);
        connectSub.setText("Administra un TV o celular autorizado en tu red local.");
        connectSub.setTextSize(11);
        connectSub.setTypeface(Style.UI);
        connectSub.setTextColor(Style.SECONDARY);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, -2);
        subParams.topMargin = dp(4);
        subParams.bottomMargin = dp(12);
        card.addView(connectSub, subParams);

        SharedPreferences prefs = getPreferences(MODE_PRIVATE);
        LinearLayout labelsRow = new LinearLayout(this);
        TextView ipLabel = new TextView(this);
        ipLabel.setText("IP del destino");
        ipLabel.setTextSize(11);
        ipLabel.setTypeface(Style.MEDIUM);
        ipLabel.setTextColor(Style.SECONDARY);
        labelsRow.addView(ipLabel, new LinearLayout.LayoutParams(0, -2, 1));
        TextView portLabel = new TextView(this);
        portLabel.setText("Puerto");
        portLabel.setTextSize(11);
        portLabel.setTypeface(Style.MEDIUM);
        portLabel.setTextColor(Style.SECONDARY);
        LinearLayout.LayoutParams portLabelSize = new LinearLayout.LayoutParams(dp(84), -2);
        portLabelSize.setMarginStart(dp(8));
        labelsRow.addView(portLabel, portLabelSize);
        LinearLayout.LayoutParams labelsRowParams = new LinearLayout.LayoutParams(-1, -2);
        labelsRowParams.bottomMargin = dp(4);
        card.addView(labelsRow, labelsRowParams);

        LinearLayout network = new LinearLayout(this);
        card.addView(network, new LinearLayout.LayoutParams(-1, dp(40)));
        host = connectionField("192.168.1.15", prefs.getString("host", "127.0.0.1"),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        host.setContentDescription("IP del destino");
        port = connectionField("5555", prefs.getString("port", "5555"), InputType.TYPE_CLASS_NUMBER);
        port.setContentDescription("Puerto ADB");
        network.addView(host, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams portSize = new LinearLayout.LayoutParams(dp(84), -1);
        portSize.setMarginStart(dp(8));
        network.addView(port, portSize);

        LinearLayout connectRow = new LinearLayout(this);
        LinearLayout.LayoutParams connectSize = new LinearLayout.LayoutParams(-1, dp(42));
        connectSize.topMargin = dp(12);
        card.addView(connectRow, connectSize);

        Button connect = compact("Conectar", () -> run("Conectando…", client -> {
            String model = client.shell("getprop ro.product.model", 8000);
            String release = client.shell("getprop ro.build.version.release", 8000);
            return new String[]{model,release};
        }, device -> {
            setStatus("");
            if(adb.connected(endpoint()))setBadge("●  "+device[0]+" · Android "+device[1]+" · "+endpoint(),1);
        }));
        connect.setBackground(Style.primaryButton(this, 8));
        connect.setTextColor(Style.primaryText());
        connect.setTypeface(Style.SEMIBOLD);
        connect.setTextSize(13);
        connect.setSingleLine(true);
        connectRow.addView(connect, new LinearLayout.LayoutParams(0, -1, 1));
        controls.add(connect);

        thisDeviceBtn = compact("Este equipo", () -> {
            host.setText("127.0.0.1");
            port.setText("5555");
            connect.performClick();
        });
        thisDeviceBtn.setBackground(Style.outlined(this, 8, Style.ELEVATED));
        thisDeviceBtn.setTextColor(Style.textColors(Style.TEXT, Style.ACCENT, Style.TEXT));
        thisDeviceBtn.setTypeface(Style.MEDIUM);
        thisDeviceBtn.setTextSize(12);
        thisDeviceBtn.setSingleLine(true);
        LinearLayout.LayoutParams localSize = new LinearLayout.LayoutParams(dp(108), -1);
        localSize.setMarginStart(dp(8));
        connectRow.addView(thisDeviceBtn, localSize);

        host.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        port.setImeOptions(EditorInfo.IME_ACTION_GO);
        port.setOnEditorActionListener((editor, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO) return false;
            connect.performClick();
            return true;
        });

        status = new TextView(this);
        status.setText("");
        status.setTextSize(11);
        status.setTypeface(Style.MONO);
        status.setTextColor(Style.SECONDARY);
        status.setPadding(dp(4), 0, dp(4), dp(8));
        status.setVisibility(View.GONE);
        dashboard.addView(status);
        // Botones de registro de secciones (reorganizados por organizeTools)
        button(page, "Capturar pantalla", this::capture);
        button(page, "Grabar pantalla", this::chooseRecording);
        button(page, "Explorar y transferir archivos", () -> run("Abriendo explorador…", client -> client,
                client -> {
                    filePanels = new FilePanels(this, client);
                    filePanels.open();
                }));
        button(page, "Mouse y teclado", () -> run("Leyendo pantalla del destino…", client -> {
            String dimensions = checked(client, "wm size", 8000);
            java.util.regex.Matcher size = java.util.regex.Pattern.compile("([0-9]+)x([0-9]+)").matcher(dimensions);
            int width = 0, height = 0;
            while (size.find()) { width = Integer.parseInt(size.group(1)); height = Integer.parseInt(size.group(2)); }
            if (width < 1 || height < 1) throw new IOException("No se pudo identificar la resolución.");
            return new RemoteInput(this, client, width, height);
        }, RemoteInput::open));
        button(page, "Permitir cursor en este equipo", () -> {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (ActivityNotFoundException error) {
                show("Este dispositivo no ofrece el ajuste de superposición.");
            }
        });
        button(page, "Ver almacenamiento", () -> run("Leyendo almacenamiento…", this::storage, this::showStorage));
        button(page, "Limpiar almacenamiento", this::previewClean);
        button(page, "Estadísticas del dispositivo", () -> run("Leyendo estadísticas…", this::deviceStats, this::showStats));
        button(page, "Procesos y apps activas", this::openDashboard);
        button(page, "Optimizar apps en segundo plano", () -> confirm("Optimizar segundo plano",
                "Android cerrará los procesos en segundo plano que considere prescindibles.",
                () -> run("Optimizando…", client -> {
                    String before = deviceStats(client);
                    checked(client, "am kill-all", 15000);
                    return "Antes\n" + before + "\n\nDespués\n" + deviceStats(client);
                }, this::show)));
        button(page, "Abrir terminal ADB", () -> run("Preparando terminal…",
                client -> new ShellTerminal(this, client), ShellTerminal::open));

        organizeTools(page);
        setup(page);
        if (Intent.ACTION_VIEW.equals(getIntent().getAction()) && getIntent().getData() != null) {
            askInstall(getIntent().getData());
        }
    }

    private void setBadge(String message, int state) {

        connectionBadge.setText(message);
        if (connectionDot != null) {
            int dotColor = state == 1 ? Style.ACCENT : state == 2 ? Style.DANGER : Style.MUTED;
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(dotColor);
            connectionDot.setBackground(dot);
        }
        connectionBadge.setTextColor(state == 1 ? Style.TEXT : state == 2 ? Style.DANGER : Style.SECONDARY);
    }

    private void setStatus(String message) {
        if (status == null) return;
        status.setText(message);
        status.setVisibility(message == null || message.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private static final String[] SECTIONS = {"Conexión", "Aplicaciones", "Archivos", "Capturas", "Control remoto", "Almacenamiento", "Dispositivo", "Terminal"};
    private final Map<String, List<Button>> sections = new LinkedHashMap<>();

    private void organizeTools(LinearLayout page) {
        for (String label : SECTIONS) sections.put(label, new ArrayList<>());
        for (int index = 1; index < controls.size(); index++) {
            Button button = controls.get(index);
            String label = button.getText().toString();
            String section = label.contains("terminal") ? "Terminal"
                    : label.contains("Estadísticas") || label.contains("Procesos") || label.contains("Optimizar") ? "Dispositivo"
                    : label.contains("APK") || label.contains("app") ? "Aplicaciones"
                    : label.contains("archivos") ? "Archivos"
                    : label.contains("pantalla") ? "Capturas"
                    : label.contains("almacenamiento") ? "Almacenamiento" : "Control remoto";
            sections.get(section).add(button);
            page.removeView(button);
        }

        sectionBody = new LinearLayout(this);
        sectionBody.setOrientation(LinearLayout.VERTICAL);
        sectionTitle = text(sectionBody, "", 22);
        Style.heading(sectionTitle);
        page.addView(sectionBody);
        sectionBody.setVisibility(View.GONE);
    }

    private EditText connectionField(String hint, String value, int type) {
        EditText input = new EditText(this);
        input.setInputType(type);
        input.setSingleLine(true);
        input.setText(value);
        input.setHint(hint);
        Style.styleEditText(this, input, 8);
        return input;
    }

    private static final String[] TARGETS={"Equipo ADB","PC","Este equipo"};
    private static final String[] TABS={"Inicio","Archivos","Herramientas","Vínculo"};
    private int target;
    private String tab="Inicio";
    private LinearLayout home,tools,bonds,files,subbar;
    private TextView equipment,network,pcInfo;
    private BridgeLink link;
    private BridgePrototype bridge;
    private Switch receiver;
    private DualExplorer explorer;
    private AdbDevices adb;
    private LinearLayout adbCards,adbStrip;
    private TextView adbLabel;
    private Button pcToggle,disconnect;
    private InstallPanel installation;

    private void togglePc(){
        if(!canLeave())return;
        if(link.connected()){
            if(explorer!=null)navigate("Inicio");
            link.disconnect();
        }else{
            if(!link.paired())choose(1,"Vínculo");
            link.reconnect();
        }
    }
    private void updateToggle(Button b,boolean connected){
        if(Boolean.valueOf(connected).equals(b.getTag()))return;
        b.setTag(connected);
        b.setSingleLine();b.setText(connected?"Desconectar":"Conectar");
        b.setTextColor(connected?0xffffa4aa:Style.TEXT);
        b.setPadding(dp(14),0,dp(14),0);
        b.setBackground(connected?Style.control(this,Style.DISCONNECT,10):Style.primaryButton(this,10));
    }
    private void statusDot(TextView field,boolean connected){
        GradientDrawable dot=new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);dot.setColor(connected?Style.MINT:Style.MUTED);
        dot.setBounds(0,0,dp(8),dp(8));field.setCompoundDrawables(dot,null,null,null);
        field.setCompoundDrawablePadding(dp(7));
    }
    private boolean selectAdb(String key){
        if(busy){notifyUi("Espera a que termine la operación ADB.",false);return false;}
        if(!canLeave())return false;
        String[] pair=key.split(":");
        host.setText(pair[0]);port.setText(pair[1]);target=0;
        getPreferences(MODE_PRIVATE).edit().putString("host",pair[0]).putString("port",pair[1]).apply();
        refreshState();
        return true;
    }
    private void toggleAdb(String key){
        if(adb.connected(key)){
            if(busy||!canLeave()){notifyUi("Espera a que termine la operación.",false);return;}
            adb.disconnect(key);
            if(target==0&&key.equals(endpoint())&&!tab.equals("Inicio")&&!tab.equals("Vínculo"))navigate("Inicio");
        }else if(selectAdb(key)){
            navigate("Inicio");
            controls.get(0).performClick();
        }
    }
    private void renderAdb(){
        adbCards.removeAllViews();
        List<String> keys=adb.addresses();
        if(keys.isEmpty()){
            LinearLayout empty=card(adbCards,"Equipos ADB","plug");
            tile(row(empty),"Conectar por IP y puerto","plus",true,()->choose(0,"Conexión"));
        }
        for(String key:keys){
            boolean connected=adb.connected(key);
            String model=adb.label(key);
            LinearLayout box=card(adbCards,model,adb.icon(key));
            more((LinearLayout)box.getChildAt(0),false,key);
            String details=adb.details(key);
            TextView info=caption(box,(connected?"ADB conectado":"Guardado")+
                (model.equals(key)?"":"   ·   "+key)+warning(key,false)+(details.isEmpty()?"":"\n"+details),12,Style.SECONDARY);
            info.setPadding(0,dp(9),0,0);statusDot(info,connected);
            LinearLayout actions=row(box);
            Button toggle=compact("",()->toggleAdb(key));
            updateToggle(toggle,connected);
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(46),1);
            p.topMargin=dp(10);actions.addView(toggle,p);
            tile(actions,"Control remoto","remote",false,()->{
                if(selectAdb(key))navigate("Control remoto");
            });
        }
        if(bonds.getVisibility()==View.VISIBLE)savedDevices();
        refreshState();
    }
    private String activeName(){
        if(target==1)return link.name();
        if(target==2)return TARGETS[2];
        String key=endpoint();
        return adb.addresses().contains(key)?adb.label(key):TARGETS[0];
    }
    private void pickTarget(){
        List<String> ids=adb.addresses();
        List<String> labels=new ArrayList<>();
        for(String id:ids){
            String label=adb.label(id);
            labels.add(label.equals(id)?id:label+" · "+id);
        }
        labels.add(link.name());labels.add("Este equipo");labels.add("+ Añadir o escanear equipo");
        int current=target==0?ids.indexOf(endpoint()):ids.size()+target-1;
        new AlertDialog.Builder(this).setTitle("Equipo activo")
            .setSingleChoiceItems(labels.toArray(new String[0]),current,(d,i)->{
                d.dismiss();
                if(i<ids.size()){if(selectAdb(ids.get(i)))navigate(tab);}
                else if(i==ids.size()+2)connectMenu();
                else choose(i-ids.size()+1,tab);
            }).show();
    }

    private LinearLayout stack(){
        LinearLayout v=new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }
    private LinearLayout row(LinearLayout parent){
        LinearLayout v=new LinearLayout(this);v.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(v,new LinearLayout.LayoutParams(-1,-2));return v;
    }
    private TextView caption(LinearLayout parent,String label,int size,int color){
        TextView v=new TextView(this);v.setText(label);v.setTextSize(size);
        v.setTypeface(Style.MEDIUM);v.setTextColor(color);parent.addView(v);return v;
    }
    private LinearLayout card(LinearLayout parent,String name,String asset){
        LinearLayout box=stack();
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);
        p.bottomMargin=dp(14);parent.addView(box,p);
        box.setBackground(Style.panel(this,Style.SURFACE,Style.DIVIDER,15));
        box.setPadding(dp(14),dp(14),dp(14),dp(14));
        LinearLayout head=row(box);
        ImageView icon=new ImageView(this);
        icon.setImageDrawable(Style.icon(this,asset,Style.ACCENT,21));
        icon.setBackground(Style.panel(this,Style.SELECTED,0,11));
        icon.setPadding(dp(8),dp(8),dp(8),dp(8));
        head.addView(icon,dp(38),dp(38));
        TextView label=caption(head,name,17,Style.TEXT);
        label.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        label.setTypeface(Style.SEMIBOLD);label.setPadding(dp(12),0,0,0);
        return box;
    }
    private void tile(LinearLayout line,String label,String icon,boolean primary,Runnable action){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(46),1);
        p.setMargins(line.getChildCount()==0?0:dp(8),dp(10),0,0);
        line.addView(Style.centeredAction(this,label,icon,primary,11,44,action),p);
    }
    private void buildShell(){
        LinearLayout shell=stack();root.addView(shell,-1,-1);
        LinearLayout top=row(shell);top.setBackgroundColor(Style.STRIP_BG);
        top.setPadding(dp(12),dp(10),dp(10),dp(10));
        ImageView logo=new ImageView(this);
        logo.setImageResource(getResources().getIdentifier("app_icon","drawable",getPackageName()));
        top.addView(logo,dp(34),dp(34));
        TextView brand=caption(top,"NEXO",17,Style.TEXT);
        brand.setTypeface(Style.SEMIBOLD);brand.setLetterSpacing(.07f);
        brand.setPadding(dp(7),0,dp(10),0);
        LinearLayout picker=stack();picker.setBackground(Style.control(this,Style.SURFACE,12));
        picker.setPadding(dp(10),dp(5),dp(6),dp(5));picker.setFocusable(true);
        top.addView(picker,new LinearLayout.LayoutParams(0,-2,1));
        equipment=caption(picker,"",13,Style.TEXT);equipment.setSingleLine();
        network=caption(picker,"",11,Style.SECONDARY);network.setSingleLine();
        picker.setOnClickListener(v->pickTarget());
        disconnect=compact("",()->{
            if(target==1)togglePc();
            else if(target==2)bridge.developer();
            else if(adb.addresses().contains(endpoint()))toggleAdb(endpoint());
            else if(selectedSection.equals("Conexión"))controls.get(0).performClick();
            else choose(0,"Conexión");
        });
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,dp(44));p.leftMargin=dp(8);
        top.addView(disconnect,p);
        LinearLayout strip=row(shell);
        strip.setBackgroundColor(Style.STRIP_BG);
        strip.setPadding(dp(14),0,dp(10),dp(8));
        TextView address=caption(strip,"",12,Style.TEXT);
        address.setSingleLine();address.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        adbStrip=strip;adbLabel=address;
        subbar=row(shell);subbar.setPadding(dp(12),0,dp(6),0);
        toolbarTitle=caption(subbar,"",14,Style.TEXT);
        toolbarTitle.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        toolbarActions=new LinearLayout(this);subbar.addView(toolbarActions);
        stage=new FrameLayout(this);stage.addView(viewport,-1,-1);
        shell.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout nav=row(shell);
        String[] assets={"home","folder","tools","plug"};
        for(int i=0;i<TABS.length;i++){
            String name=TABS[i];
            Button b=compact(name,()->navigate(name));
            b.setPadding(0,dp(6),0,dp(4));b.setTextSize(11);
            Style.useIcon(this,b,assets[i],true,21);b.setBackground(Style.tab(this));
            b.setTextColor(Style.navigationText());navItems.put(name,b);
            nav.addView(b,new LinearLayout.LayoutParams(0,dp(60),1));
        }
        setContentView(root);
    }
    private void setup(LinearLayout page){
        home=stack();tools=stack();files=stack();bonds=stack();
        for(LinearLayout v:new LinearLayout[]{home,tools,files,bonds})page.addView(v);
        bridge=new BridgePrototype(this);
        LinearLayout pcBond=card(bonds,"PC vinculado","desktop");
        link=new BridgeLink(this,pcBond);
        adbCards=stack();home.addView(adbCards);
        adb=new AdbDevices(getPreferences(MODE_PRIVATE),ui,this::renderAdb);
        LinearLayout pc=card(home,"PC","desktop");
        LinearLayout pcHead=(LinearLayout)pc.getChildAt(0);
        pcTitle=(TextView)pcHead.getChildAt(1);
        more(pcHead,true,"");
        LinearLayout pcState=row(pc);
        pcInfo=caption(pcState,"",12,Style.SECONDARY);
        pcInfo.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        pcToggle=compact("",this::togglePc);
        pcState.addView(pcToggle,-2,dp(42));
        tile(row(pc),"Ver pantalla PC","video",true,()->pcAction(link::viewer));
        LinearLayout buttons=row(pc);
        tile(buttons,"Controlar PC","cursor",false,()->pcAction(()->bridge.input(link,false)));
        tile(buttons,"Portapapeles","paste",false,()->pcAction(()->bridge.input(link,true)));
        LinearLayout local=card(home,"Este equipo","phone");
        receiver=bridge.receiver(local,link);
        LinearLayout saved=card(bonds,"Equipos ADB guardados","plug");
        savedHosts=saved;
        LinearLayout permissions=card(bonds,"Permisos y preferencias","check");
        tile(row(permissions),"Depuración inalámbrica","plug",false,bridge::developer);
        tile(row(permissions),"Permisos de NEXO","apps",false,()->startActivity(new Intent(
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName()))));
        tile(row(permissions),"Equipo al iniciar","home",false,()->new AlertDialog.Builder(this)
            .setTitle("Equipo al iniciar").setItems(TARGETS,(d,i)->getPreferences(MODE_PRIVATE)
                .edit().putInt("initialTarget",i).apply()).show());
        LinearLayout chooseFiles=card(files,"Explorador dual","folder");
        tile(row(chooseFiles),"Este equipo ⇄ Android","remote",true,()->choose(0,"Archivos"));
        tile(row(chooseFiles),"Este equipo ⇄ PC","disk",false,()->choose(1,"Archivos"));
        dashboard.addView(connectionBadge);
        target=getPreferences(MODE_PRIVATE).getInt("initialTarget",0);
        link.changed=this::renderAdb;
        renderAdb();
        android.text.TextWatcher edited=new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int from,int count,int after){}
            public void onTextChanged(CharSequence s,int from,int before,int count){}
            public void afterTextChanged(android.text.Editable s){refreshState();}
        };
        host.addTextChangedListener(edited);port.addTextChangedListener(edited);
        navigate("Inicio");
    }
    private LinearLayout savedHosts;
    private String endpoint(){return host.getText().toString().trim()+":"+port.getText().toString().trim();}
    private void savedDevices(){
        while(savedHosts.getChildCount()>1)savedHosts.removeViewAt(1);
        for(String key:adb.addresses()){
            String label=adb.label(key);
            LinearLayout line=row(savedHosts);
            TextView entry=caption(line,label+" · "+(adb.connected(key)?"Conectado":"Sin conexión")+
                (label.equals(key)?"":"\n"+key)+warning(key,false)+" "+adb.details(key),13,Style.TEXT);
            entry.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
            entry.setPadding(0,dp(10),0,dp(10));
            statusDot(entry,adb.connected(key));
            entry.setOnClickListener(v->{if(selectAdb(key))navigate("Conexión");});
            entry.setOnLongClickListener(v->{options(false,key);return true;});
            more(line,false,key);
        }
        tile(row(savedHosts),"Escanear red","plug",false,()->scan(""));
        tile(row(savedHosts),"Añadir por IP y puerto","plus",false,()->choose(0,"Conexión"));
    }
    private TextView pcTitle;
    private AlertDialog scanDialog;
    private String warning(String key,boolean pc){
        if(key.isEmpty())return "";
        String prefix=key.split(":")[0]+":";
        if(!pc&&(adb.conflict(key)||link.address().startsWith(prefix)))return " · IP en conflicto";
        for(String other:adb.addresses())if((pc||!other.equals(key))&&other.startsWith(prefix))return " · IP en conflicto";
        return "";
    }
    private void more(LinearLayout line,boolean pc,String key){
        Button menu=compact("⋮",()->options(pc,key));
        menu.setContentDescription("Opciones de "+(pc?"PC":adb.label(key)));
        menu.setTextSize(22);menu.setPadding(0,0,0,0);
        line.addView(menu,dp(44),dp(44));
    }
    private void options(boolean pc,String address){
        if(pc&&!link.paired()){togglePc();return;}
        String key=pc?link.address():address;
        new AlertDialog.Builder(this).setTitle(pc?link.name():adb.label(key))
            .setItems(new String[]{"Editar","Buscar nueva IP","Copiar IP:puerto","Eliminar"},(d,i)->{
                if(i==2){
                    getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("IP:puerto",key));
                    notifyUi("Dirección copiada",false);return;
                }
                if(busy||!canLeave())return;
                if(i==0)editDevice(pc,key,key);
                if(i==1){
                    if(pc){choose(1,"Vínculo");link.search();}
                    else scan(key);
                }
                if(i==3){
                    if(pc){link.forget();return;}
                    new AlertDialog.Builder(this).setMessage("¿Eliminar "+adb.label(key)+" ("+key+")?")
                        .setNegativeButton("Cancelar",null).setPositiveButton("Eliminar",(a,b)->{
                            if(key.equals(endpoint())){host.setText("");port.setText("5555");}
                            adb.remove(key);
                        }).show();
                }
            }).show();
    }
    private void editDevice(boolean pc,String old,String proposed){
        LinearLayout body=stack();body.setPadding(dp(20),dp(8),dp(20),0);
        String[] pair=proposed.split(":");
        EditText alias=connectionField("Alias",pc?link.name():adb.alias(old),InputType.TYPE_CLASS_TEXT);
        EditText ip=connectionField("IP",pair[0],InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText number=connectionField("Puerto",pair[1],InputType.TYPE_CLASS_NUMBER);
        for(EditText v:new EditText[]{alias,ip,number})body.addView(v,-1,-2);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(old.isEmpty()?"Añadir equipo":"Editar equipo")
            .setView(body).setNegativeButton("Cancelar",null).setPositiveButton("Guardar",null).show();
        dialog.getButton(-1).setOnClickListener(v->{
            String address=ip.getText().toString().trim(),name=alias.getText().toString().trim();
            if(!BridgeLink.local(address)){ip.setError("Introduce una IPv4 local");return;}
            int p;
            try{p=Integer.parseInt(number.getText().toString());}catch(Exception e){p=0;}
            if(p<1||p>65535){number.setError("Puerto entre 1 y 65535");return;}
            String key=address+":"+p;
            if(!pc&&!key.equals(old)&&adb.addresses().contains(key)){ip.setError("Dirección ya guardada");return;}
            if(busy||!canLeave())return;
            if(pc)link.edit(name.isEmpty()?"PC":name,address,p);
            else{
                boolean selected=old.equals(endpoint())||old.isEmpty();
                adb.save(old,key,name);
                if(selected){
                    int previous=target;
                    selectAdb(key);
                    if(!old.isEmpty()){target=previous;refreshState();}
                }
            }
            dialog.dismiss();
        });
    }
    private void scan(String requested){
        LinearLayout results=stack();
        ScrollView scroll=new ScrollView(this);scroll.addView(results);
        results.setPadding(dp(16),dp(10),dp(16),dp(10));
        caption(results,"Buscando en la red local…",13,Style.SECONDARY);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Escanear red").setView(scroll)
            .setNegativeButton("Cerrar",null).show();
        scanDialog=dialog;
        LinearLayout pcs=stack();results.addView(pcs);
        Set<String> foundPcs=new HashSet<>();
        PcDiscovery pcScan=link.scan(label->{if(foundPcs.add(label))caption(pcs,label,14,Style.MINT);});
        Map<String,String> names=new HashMap<>(),services=new LinkedHashMap<>();
        LanScanner scanner=new LanScanner(this,(ip,p,service,description)->{
            String key=ip+":"+(p==0?5555:p);
            if(p==0)names.put(ip,description);
            else if(!service.isEmpty()||!services.containsKey(key))services.put(key,service);
            while(results.getChildCount()>2)results.removeViewAt(2);
            Set<String> entries=new LinkedHashSet<>(services.keySet());
            for(String cast:names.keySet()){
                boolean found=false;
                for(String k:services.keySet())if(k.startsWith(cast+":"))found=true;
                if(!found)entries.add(cast+":5555");
            }
            for(String k:entries){
                String hostIp=k.split(":")[0],instance=services.getOrDefault(k,"");
                String match=adb.match(instance);
                if(match==null&&adb.addresses().contains(k))match=k;
                if(match==null){
                    for(String saved:adb.addresses())if(saved.startsWith(hostIp+":")){
                        if(match!=null){match=null;break;}
                        match=saved;
                    }
                }
                String old=match!=null?match:requested;
                String title=names.getOrDefault(hostIp,instance);
                TextView item=caption(results,(title.isEmpty()?"":title+"\n")+k+
                    (services.containsKey(k)?"":" · Cast, ADB sin verificar")+
                    (old.isEmpty()?"\nAñadir":"\nYa guardado · actualizar IP · "+adb.label(old)),14,Style.TEXT);
                item.setPadding(0,dp(14),0,dp(14));
                item.setOnClickListener(v->{dialog.dismiss();editDevice(false,old,k);});
            }
        });
        dialog.setOnDismissListener(d->{pcScan.close();scanner.close();scanDialog=null;});
    }
    private void connectMenu(){
        new AlertDialog.Builder(this).setTitle("Conectar").setItems(new String[]{
            "Android · IP y puerto ADB","PC · vincular o reconectar","Este equipo · depuración inalámbrica","Escanear red"},
            (d,i)->{if(i==3)scan("");else if(i==2)bridge.developer();else choose(i,i==0?"Conexión":"Vínculo");}).show();
    }
    private void pcAction(Runnable action){
        if(!link.connected()){choose(1,"Vínculo");notifyUi("Vincula el PC o espera la reconexión.",false);return;}
        choose(1,"Inicio");action.run();
    }
    private void refreshState(){
        boolean active=adb.connected(endpoint());
        boolean pc=link.connected();
        boolean selectedPc=target==1;
        adbStrip.setVisibility(selectedPc||target==0&&active?View.VISIBLE:View.GONE);
        adbLabel.setText(selectedPc?(pc?"LAN mTLS · "+link.name():"PC · Sin conexión"):"ADB · "+endpoint());
        statusDot(adbLabel,selectedPc?pc:active);
        updateToggle(disconnect,selectedPc?pc:target==0&&active);
        if(target==2){disconnect.setTag(null);disconnect.setText("Depuración");}
        updateToggle(pcToggle,pc);
        equipment.setText(activeName()+"  ▾");
        network.setText(selectedPc?(pc?"LAN mTLS":"Sin PC"):target==0?(active?"ADB conectado":"Sin conexión"):"Local");
        statusDot(network,selectedPc?pc:target==0?active:true);
        pcTitle.setText(link.name());
        pcInfo.setText((pc?"LAN mTLS":link.paired()?"Vinculado · Sin conexión":"Sin vincular")+
            (link.paired()?"\n"+link.address()+warning(link.address(),true):""));
        statusDot(pcInfo,pc);
        receiver.setChecked(PhoneReceiver.running);
        if(selectedSection.equals("Conexión"))
            setBadge(active?"●  "+adb.label(endpoint())+" · "+endpoint():"○  ADB sin conexión",active?1:0);
    }
    private final Runnable pulse=new Runnable(){
        public void run(){receiver.setChecked(PhoneReceiver.running);ui.postDelayed(this,1500);}
    };
    @Override protected void onStart(){super.onStart();adb.resume();link.resume();refreshState();pulse.run();}
    @Override protected void onStop(){if(scanDialog!=null)scanDialog.dismiss();adb.pause();ui.removeCallbacks(pulse);link.pause();super.onStop();}
    private void choose(int device,String destination){
        if(!canLeave())return;
        target=device;navigate(destination);
    }
    private boolean canLeave(){
        if(explorer!=null&&explorer.jobsActive()||filePanels!=null&&filePanels.transferring()){
            notifyUi("Espera a que termine la transferencia o cancélala en la cola.",false);return false;
        }
        return true;
    }
    private void navigate(String name){
        if(!canLeave())return;
        navigationGeneration++;clearTool();explorer=null;
        toolbarActions.removeAllViews();subbar.setVisibility(View.GONE);
        for(LinearLayout v:new LinearLayout[]{home,tools,files,bonds,dashboard,sectionBody})v.setVisibility(View.GONE);
        viewport.setVisibility(View.VISIBLE);viewport.scrollTo(0,0);
        selectedSection=name;
        tab=Arrays.asList(TABS).contains(name)?name:name.equals("Conexión")?"Vínculo":"Herramientas";
        refreshState();updateNavigation();
        switch(name){
            case "Inicio":home.setVisibility(View.VISIBLE);break;
            case "Vínculo":savedDevices();bonds.setVisibility(View.VISIBLE);break;
            case "Herramientas":showTools();break;
            case "Archivos":
                if(target==1&&link.files()!=null){
                    explorer=new DualExplorer(this,link.files());explorer.open();
                }else if(target==0)showSection(name);
                else{
                    files.setVisibility(View.VISIBLE);
                    if(target==1)notifyUi("Conecta el PC desde Vínculo para ver sus unidades.",true);
                }
                break;
            default:showSection(name);
        }
    }
    private void showTools(){
        tools.removeAllViews();tools.setVisibility(View.VISIBLE);
        LinearLayout group=card(tools,activeName(),target==0?adb.icon(endpoint()):target==1?"desktop":"phone");
        if(target==1){
            tile(row(group),"Capturas y clips","camera",true,()->{
                if(link.media()==null)notifyUi("Conecta el PC y comprueba el permiso de capturas.",true);
                else new PcCaptures(this,link).open();
            });
            tile(row(group),"Consola PC · escritorio","terminal",false,()->new AlertDialog.Builder(this)
                .setTitle("Consola PC").setMessage("Abre Terminal en Windows y usa el teclado del visor para escribir en ella.")
                .setPositiveButton("Ver pantalla PC",(d,i)->pcAction(link::viewer)).setNegativeButton("Cancelar",null).show());
            tile(row(group),"Controlar PC","cursor",false,()->pcAction(()->bridge.input(link,false)));
            return;
        }
        tile(row(group),"Aplicaciones","apps",true,()->navigate("Aplicaciones"));
        if(target==2){
            tile(row(group),"Estadísticas","chip",false,bridge::stats);
            tile(row(group),"Depuración inalámbrica","plug",false,bridge::developer);
            tile(row(group),"Permitir cursor","cursor",false,()->sections.get("Control remoto").get(1).performClick());
            return;
        }
        tile(row(group),"Control remoto","remote",false,()->navigate("Control remoto"));
        tile(row(group),"Capturas y clips","camera",false,()->navigate("Capturas"));
        tile(row(group),"Terminal · ADB shell","terminal",false,()->navigate("Terminal"));
        tile(row(group),"Estadísticas","chip",false,()->navigate("Dispositivo"));
        tile(row(group),"Apps en ejecución","apps",false,()->navigate("Apps en ejecución"));
        tile(row(group),"Almacenamiento","disk",false,()->navigate("Almacenamiento"));
    }
    private void updateNavigation(){
        for(Map.Entry<String,Button> entry:navItems.entrySet())entry.getValue().setSelected(tab.equals(entry.getKey()));
    }

    void toolbarAction(String asset, String description, Runnable action) {
        Button button = iconButton("", asset, action);
        button.setContentDescription(description);
        button.setBackground(Style.control(this, Color.TRANSPARENT, 8));
        toolbarActions.addView(button, new LinearLayout.LayoutParams(dp(40), dp(40)));
    }

    void notifyUi(String message, boolean error) {
        if (noticeDismiss != null) {
            ui.removeCallbacks(noticeDismiss);
            noticeDismiss = null;
        }
        if (notice != null) {
            root.removeView(notice);
            notice = null;
        }
        TextView bar = new TextView(this);
        bar.setText(message);
        bar.setTypeface(Style.UI);
        bar.setTextSize(12);
        bar.setTextColor(error ? Style.DANGER : Style.TEXT);
        bar.setMaxLines(3);
        bar.setPadding(dp(14), dp(11), dp(14), dp(11));
        bar.setBackground(Style.panel(this, Style.ELEVATED, error ? Style.DANGER : Style.ACCENT, 10));
        bar.setElevation(dp(8));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        params.setMargins(dp(12), 0, dp(12), isWide() ? dp(18) : dp(68));
        root.addView(bar, params);
        notice = bar;
        bar.announceForAccessibility(message);
        noticeDismiss = () -> {
            if (bar.isAttachedToWindow()) root.removeView(bar);
            if (notice == bar) notice = null;
            noticeDismiss = null;
        };
        ui.postDelayed(noticeDismiss, 3500);
    }

    Button iconButton(String label, String asset, Runnable action) {
        Button button = compact(label, action);
        Style.useIcon(this, button, asset, false, 18);
        return button;
    }

    Button styledButton(String label, String asset, int radius, Runnable action) {
        Button button = asset == null ? compact(label, action) : iconButton(label, asset, action);
        button.setBackground(Style.outlined(this, radius));
        button.setTextColor(Style.textColors(Style.TEXT, Style.ACCENT, Style.TEXT));
        return button;
    }

    private String sectionIcon(String section) {
        switch (section) {
            case "Conexión": return "plug";
            case "Archivos": return "folder";
            case "Aplicaciones": return "apps";
            case "Control remoto": return "remote";
            case "Terminal": return "terminal";
            case "Capturas": return "camera";
            case "Dispositivo": return "chip";
            default: return "disk";
        }
    }

    Button compact(String label, Runnable action) {
        Button button = new Button(this, null, android.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(12);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(4), 0, dp(4), 0);
        button.setBackground(Style.control(this, Style.SURFACE, 6));
        button.setTextColor(Style.navigationText());
        button.setTypeface(Style.UI);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private LinearLayout compactAction(String label, String iconName, boolean primary,
                                       int radius, int heightDp, int hPadDp, int iconDp, float textSp, Runnable action) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER);
        box.setClickable(true);
        box.setFocusable(true);
        int hPad = dp(hPadDp);
        box.setPadding(hPad, 0, hPad, 0);
        box.setMinimumHeight(dp(heightDp));
        box.setBackground(primary ? Style.primaryButton(this, radius) : Style.outlined(this, radius, Style.ELEVATED));
        ColorStateList tint = primary ? Style.primaryText() : Style.textColors(Style.TEXT, Style.ACCENT, Style.TEXT);
        if (iconName != null && !iconName.isEmpty()) {
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(Style.rawIcon(this, iconName));
            iv.setImageTintList(tint);
            iv.setDuplicateParentStateEnabled(true);
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(iconDp), dp(iconDp));
            if (label != null && !label.isEmpty()) iconParams.setMarginEnd(dp(4));
            box.addView(iv, iconParams);
        }
        if (label != null && !label.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText(label);
            tv.setTextSize(textSp);
            tv.setTypeface(primary ? Style.SEMIBOLD : Style.MEDIUM);
            tv.setTextColor(tint);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setIncludeFontPadding(false);
            tv.setDuplicateParentStateEnabled(true);
            box.addView(tv);
        }
        if (action != null) box.setOnClickListener(view -> action.run());
        return box;
    }

    void mountTool(View view, Runnable close) {
        clearTool();
        toolView = view;
        toolClose = close;
        viewport.setVisibility(View.GONE);
        stage.addView(view, new FrameLayout.LayoutParams(-1, -1));
        view.requestFocus();
    }

    private void clearTool() {
        if (toolView != null) {
            stage.removeView(toolView);
            toolView = null;
        }
        if (toolClose != null) {
            toolClose.run();
            toolClose = null;
        }
    }

    private void showSection(String label) {
        navigationGeneration++;
        selectedSection = label;
        updateNavigation();
        toolbarActions.removeAllViews();
        subbar.setVisibility(View.VISIBLE);subbar.setMinimumHeight(dp(40));
        clearTool();
        toolbarTitle.setText(label.equals("Conexión") ? "Conexión ADB" : label);
        viewport.setVisibility(View.VISIBLE);
        dashboard.setVisibility(label.equals("Conexión") ? View.VISIBLE : View.GONE);
        sectionBody.setVisibility(View.GONE);
        if (label.equals("Conexión")) { controls.get(0).requestFocus(); return; }
        if (label.equals("Aplicaciones")) { openApps(target==0); return; }
        if (label.equals("Capturas")) { openCaptures(); return; }
        if(label.equals("Apps en ejecución")){openDashboard(true);return;}
        if (label.equals("Dispositivo") || label.equals("Almacenamiento")) { openDashboard(); return; }
        if (label.equals("Archivos") || label.equals("Terminal") || label.equals("Control remoto")) {
            TextView wait = new TextView(this);
            wait.setGravity(Gravity.CENTER);
            wait.setTextColor(Style.SECONDARY);
            wait.setTextSize(13);
            wait.setTypeface(Style.UI);
            wait.setPadding(dp(24), dp(24), dp(24), dp(24));
            wait.setText("Abriendo " + label.toLowerCase(Locale.ROOT) + "…");
            mountTool(wait, null);

            Button entry = sections.get(label).get(0);
            if (busy) {
                wait.setText("Hay una operación en curso. Vuelve a abrir esta herramienta al terminar.");
            } else {
                entry.performClick();
            }
            return;
        }
        renderControls(label);
    }

    private void renderControls(String label) {
        clearTool();
        viewport.setVisibility(View.VISIBLE);
        sectionBody.setVisibility(View.VISIBLE);
        while (sectionBody.getChildCount() > 1) sectionBody.removeViewAt(1);
        sectionTitle.setText(label);
        for (Button button : sections.get(label)) sectionBody.addView(button);
        viewport.smoothScrollTo(0, 0);
    }

    @Override public void onBackPressed(){
        if(!canLeave())return;
        if(selectedSection.equals("Inicio"))super.onBackPressed();
        else navigate(selectedSection.equals(tab)?"Inicio":tab);
    }

    int dpForUi(int value) { return dp(value); }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private EditText field(LinearLayout page, String label, String value, int type) {
        text(page, label, 14);
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(type);
        input.setText(value);
        Style.styleEditText(this, input, 8);
        page.addView(input);
        return input;
    }

    private TextView text(LinearLayout page, String value, int size) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(Style.TEXT);
        view.setTypeface(Style.UI);
        view.setPadding(0, dp(4), 0, dp(4));
        page.addView(view);
        return view;
    }

    private void button(LinearLayout page, String label, Runnable action) {
        Button control = new Button(this);
        control.setText(label);
        control.setAllCaps(false);
        control.setOnClickListener(view -> action.run());
        controls.add(control);
        Style.button(this, control);
        page.addView(control);
    }

    private interface Job<T> { T work(AdbClient client) throws Exception; }
    private interface Result<T> { void use(T value); }

    private <T> void run(String progress, Job<T> job, Result<T> result) {
        run(progress,job,result,null);
    }

    private interface Installer {String work(AdbClient client, InstallPanel panel) throws Exception;}
    private void install(Installer action){
        InstallPanel panel=new InstallPanel(this,endpoint());
        installation=panel;
        run("Preparando…",client->action.work(client,panel),value->panel.finish(true,value),panel);
    }
    private void reject(InstallPanel panel,String reason){
        if(panel==null)show(reason);else panel.finish(false,reason);
    }
    private <T> void run(String progress, Job<T> job, Result<T> result,InstallPanel panel) {
        if (busy) {
            if(panel!=null)panel.finish(false,"Hay otra operación ADB en curso.");
            return;
        }
        String address = host.getText().toString().trim();
        String portText = port.getText().toString().trim();
        if (!address.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}")) {
            reject(panel,"Escribe una dirección IPv4, por ejemplo 192.168.1.15.");
            return;
        }
        for (String octet : address.split("\\.")) {
            if (Integer.parseInt(octet) > 255) {
                reject(panel,"La dirección IP no es válida.");
                return;
            }
        }
        int number;
        try { number = Integer.parseInt(portText); }
        catch (NumberFormatException error) { number = -1; }
        if (number < 1 || number > 65535) {
            reject(panel,"Escribe un puerto entre 1 y 65535.");
            return;
        }
        getPreferences(MODE_PRIVATE).edit().putString("host", address).putString("port", portText).apply();
        AdbClient client = new AdbClient(this, address, number);
        String adbKey=endpoint();
        adb.track(adbKey,client);
        int generation = navigationGeneration;
        setBusy(true, progress);
        worker.execute(() -> {
            try {
                T value = job.work(client);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    setBusy(false, "");
                    if (panel!=null || generation == navigationGeneration) result.use(value);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    setBusy(false, "");
                    boolean timeout = error instanceof java.net.ConnectException
                            || error instanceof java.net.SocketTimeoutException;
                    if (error instanceof java.net.SocketException || error instanceof EOFException || timeout)
                        adb.disconnect(adbKey);
                    if(panel!=null){
                        String detail=error.getMessage();
                        panel.finish(false,detail==null||detail.isEmpty()?error.toString():detail);
                        return;
                    }
                    String message = timeout
                            ? "ADB no respondió. Comprueba la IP, el puerto y la autorización en el destino."
                            : (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
                    if (generation == navigationGeneration && toolView instanceof TextView) {
                        TextView placeholder = (TextView) toolView;
                        placeholder.setText(message);
                        placeholder.setTextColor(Style.SECONDARY);
                    }
                    notifyUi(message, true);
                });
            }
        });
    }

    private void setBusy(boolean value, String label) {
        busy = value;
        setStatus(label);
        host.setEnabled(!value);
        port.setEnabled(!value);
        if (thisDeviceBtn != null) thisDeviceBtn.setEnabled(!value);
        if (reconnectBtn != null) reconnectBtn.setEnabled(!value);
        for (Button control : controls) control.setEnabled(!value);
    }

    private void show(String content) {
        if (content.length() < 95) {
            notifyUi(content, false);
        } else {
            Style.dialog(this, "Resultado").setMessage(content)
                    .setPositiveButton("Cerrar", null).show();
        }
    }

    private String checked(AdbClient client, String command, int timeout) throws Exception {
        String marker = "__ADB_MANAGER_EXIT__";
        String report = client.shell(command + "; printf '\\n" + marker + "%s\\n' \"$?\"", timeout);
        return InstallResult.exit(report,marker);
    }

    private String currentUser(AdbClient client) throws Exception {
        String user = checked(client, "am get-current-user", 8000);
        if (!user.matches("[0-9]{1,9}")) throw new IOException("No se pudo identificar el perfil activo. "+user);
        return user;
    }

    private Set<String> packages(String report) {
        Set<String> names = new TreeSet<>();
        for (String line : report.split("\\r?\\n")) {
            if (!line.startsWith("package:")) continue;
            String name = line.substring(8).trim();
            if (name.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)*")) names.add(name);
        }
        return names;
    }

    private static final class AppList {
        final String user;
        final Set<String> installed, disabled, system;
        final Map<String, String> versions;
        AppList(String user, Set<String> installed, Set<String> disabled, Set<String> system, Map<String, String> versions) {
            this.user = user;
            this.installed = installed;
            this.disabled = disabled;
            this.system = system;
            this.versions = versions;
        }
    }

    private void loadApps(Result<AppList> result) {
        run("Leyendo aplicaciones…", client -> {
            String user = currentUser(client);
            Set<String> disabled = packages(client.shell("pm list packages -d --user " + user, 10000));
            Set<String> system = packages(client.shell("pm list packages -s --user " + user, 10000));
            Set<String> installed = packages(client.shell("pm list packages --user " + user, 10000));
            if (installed.isEmpty()) throw new IOException("El destino no devolvió aplicaciones para este perfil.");
            Map<String, String> versions = new HashMap<>();
            String details = client.shell("pm list packages --show-versioncode --user " + user, 12000);
            for (String line : details.split("\\r?\\n")) {
                int separator = line.indexOf(" versionCode:");
                if (line.startsWith("package:") && separator > 8) {
                    versions.put(line.substring(8, separator), line.substring(separator + 13).trim());
                }
            }
            return new AppList(user, installed, disabled, system, versions);
        }, result);
    }

    void actionSheet(String heading, String summary, String[] actions, java.util.function.IntConsumer select) {
        boolean wide = isWide();
        Dialog dialog = new Dialog(this);
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(Style.panel(this, Style.SURFACE, Style.DIVIDER, 14));
        sheet.setPadding(dp(12), dp(12), dp(12), dp(12));

        TextView title = new TextView(this);
        title.setText(heading);
        title.setTextSize(15);
        title.setTypeface(Style.SEMIBOLD);
        title.setTextColor(Style.TEXT);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        sheet.addView(title);

        if (summary != null) {
            TextView detail = new TextView(this);
            detail.setText(summary);
            detail.setTextSize(12);
            detail.setTypeface(Style.UI);
            detail.setTextColor(Style.SECONDARY);
            LinearLayout.LayoutParams dParams = new LinearLayout.LayoutParams(-1, -2);
            dParams.topMargin = dp(4);
            sheet.addView(detail, dParams);
        }

        LinearLayout.LayoutParams sepTop = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)));
        sepTop.topMargin = dp(10);
        sepTop.bottomMargin = dp(6);
        View topDiv = new View(this);
        topDiv.setBackgroundColor(Style.DIVIDER);
        sheet.addView(topDiv, sepTop);

        ScrollView scroll = new ScrollView(this);
        LinearLayout choices = new LinearLayout(this);
        choices.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(choices);
        sheet.addView(scroll, new LinearLayout.LayoutParams(-1, dp(Math.min(322, actions.length * 48))));
        for (int i = 0; i < actions.length; i++) {
            int index = i;
            Button action = compact(actions[i], () -> {
                dialog.dismiss();
                select.accept(index);
            });
            action.setBackground(Style.control(this, Style.SURFACE, 8));
            action.setTextColor(Style.textColors(Style.TEXT, Style.ACCENT, Style.TEXT));
            action.setTextSize(13);
            action.setTypeface(Style.MEDIUM);
            action.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            action.setPadding(dp(12), 0, dp(12), 0);
            LinearLayout.LayoutParams aParams = new LinearLayout.LayoutParams(-1, dp(46));
            aParams.bottomMargin = dp(2);
            choices.addView(action, aParams);
        }

        Button cancel = compact("Cancelar", dialog::dismiss);
        cancel.setBackground(Style.outlined(this, 8, Style.ELEVATED));
        cancel.setTextColor(Style.textColors(Style.SECONDARY, Style.ACCENT, Style.TEXT));
        cancel.setTextSize(13);
        cancel.setTypeface(Style.MEDIUM);
        LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(-1, dp(42));
        cancelParams.topMargin = dp(8);
        sheet.addView(cancel, cancelParams);

        dialog.setContentView(sheet);
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            dialog.getWindow().setGravity(wide ? Gravity.CENTER : Gravity.BOTTOM);
            dialog.getWindow().setLayout(wide ? dp(420) : -1, -2);
        }
        if (choices.getChildCount() > 0) choices.getChildAt(0).requestFocus();
    }

    private void appActions(AppList apps, String name) {
        boolean disabled = apps.disabled.contains(name);
        actionSheet(name, null,
                new String[]{disabled ? "Habilitar" : "Inhabilitar", "Borrar solo la caché", "Desinstalar", "Detalles y tamaño"},
                index -> {
                    if (index == 3) {
                        run("Leyendo información de la app…", client -> packageDetails(client, name), this::show);
                    } else if (index == 1) {
                        confirm("Borrar caché", "Se borrarán los archivos de caché de " + name + ".",
                                () -> appCommand(apps, name, "cache"));
                    } else if (index == 2) {
                        confirm("Desinstalar aplicación", "Se quitará " + name + " del perfil. Se pueden borrar sus datos."
                                        + (apps.system.contains(name) ? " Es una app del sistema." : ""),
                                () -> appCommand(apps, name, "uninstall"));
                    } else if (disabled) {
                        appCommand(apps, name, "enable");
                    } else {
                        confirm("Inhabilitar aplicación", "Se inhabilitará " + name + "."
                                        + (apps.system.contains(name) ? " Es una app del sistema." : ""),
                                () -> appCommand(apps, name, "disable-user"));
                    }
                });
    }

    private void appCommand(AppList apps, String name, String action) {
        run("Aplicando cambio…", client -> {
            if (!apps.user.equals(currentUser(client))) throw new IOException("El perfil activo cambió. Vuelve a listar las apps.");
            String command;
            if (action.equals("cache")) {
                String help = client.shell("pm help", 10000);
                if (!help.contains("--cache-only")) {
                    throw new IOException("Este Android no ofrece borrado de caché por app mediante ADB. Puedes usar Limpiar almacenamiento.");
                }
                command = "pm clear --cache-only --user " + apps.user + " " + name;
            } else {
                command = "pm " + action + " --user " + apps.user + " " + name;
            }
            return checked(client, command, 30000);
        }, this::show);
    }

    private void confirm(String title, String message, Runnable action) {
        Style.dialog(this, title).setMessage(message)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Continuar", (dialog, button) -> action.run()).show();
    }

    private static final class LocalAppEntry {
        final ApplicationInfo info;
        final String name, version, size;
        final boolean system;
        Drawable icon;
        LocalAppEntry(ApplicationInfo info, String name, String version, String size, boolean system) {
            this.info = info;
            this.name = name;
            this.version = version;
            this.size = size;
            this.system = system;
        }
    }

    private static final class AppRow {
        final String name, packageName, detail, size;
        final boolean warnDetail;
        final Drawable icon;
        final LocalAppEntry localRef;
        final Runnable action;
        AppRow(String name, String packageName, String detail, String size, boolean warnDetail,
               Drawable icon, LocalAppEntry localRef, Runnable action) {
            this.name = name;
            this.packageName = packageName;
            this.detail = detail;
            this.size = size;
            this.warnDetail = warnDetail;
            this.icon = icon;
            this.localRef = localRef;
            this.action = action;
        }
    }

    void openRemoteApps() {
        navigationGeneration++;
        selectedSection = "Aplicaciones";
        updateNavigation();
        toolbarActions.removeAllViews();
        toolbarTitle.setText(selectedSection);
        openApps(true);
    }

    private void openApps(boolean destination) {
        ExecutorService localLoader = Executors.newSingleThreadExecutor();
        int generation = navigationGeneration;
        PackageManager pm = getPackageManager();

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Style.BASE);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setBackgroundColor(Style.SURFACE);
        page.addView(tabs, new LinearLayout.LayoutParams(-1, dp(42)));
        page.addView(Style.hDivider(this));

        FrameLayout content = new FrameLayout(this);
        page.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout listing = new LinearLayout(this);
        listing.setOrientation(LinearLayout.VERTICAL);

        LinearLayout searchWrap = new LinearLayout(this);
        searchWrap.setPadding(dp(10), dp(8), dp(10), dp(2));
        searchWrap.setVisibility(View.GONE);
        EditText query = new EditText(this);
        query.setSingleLine(true);
        query.setHint("Buscar por nombre o paquete");
        Style.styleEditText(this, query, 8);
        query.setTypeface(Style.UI);
        searchWrap.addView(query, new LinearLayout.LayoutParams(-1, dp(40)));
        listing.addView(searchWrap);

        LinearLayout filters = new LinearLayout(this);
        filters.setPadding(dp(8), dp(6), dp(8), dp(6));
        listing.addView(filters);
        listing.addView(Style.hDivider(this, Style.SUBTLE_DIVIDER));

        FrameLayout listArea = new FrameLayout(this);
        ListView list = new ListView(this);
        list.setDivider(new ColorDrawable(Style.SUBTLE_DIVIDER));
        list.setDividerHeight(Math.max(1, dp(1)));
        list.setSelector(Style.listFocus(this));
        list.setDrawSelectorOnTop(true);
        TextView empty = new TextView(this);
        empty.setGravity(Gravity.CENTER);
        empty.setTextColor(Style.MUTED);
        empty.setTextSize(13);
        empty.setTypeface(Style.UI);
        empty.setPadding(dp(24), dp(24), dp(24), dp(24));
        listArea.addView(list, new FrameLayout.LayoutParams(-1, -1));
        listArea.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        list.setEmptyView(empty);
        listing.addView(listArea, new LinearLayout.LayoutParams(-1, 0, 1));

        List<AppRow> rows = new ArrayList<>();
        int[] tab = {0}, filter = {0};
        AppList[] remote = {null};
        List<LocalAppEntry>[] localCache = new List[]{null};
        boolean[] localLoading = {false};

        Runnable render = () -> {
            List<AppRow> filtered = new ArrayList<>();
            String term = query.getText().toString().trim().toLowerCase(Locale.ROOT);
            for (AppRow row : rows) {
                if ((row.name + " " + row.packageName).toLowerCase(Locale.ROOT).contains(term)) filtered.add(row);
            }
            if (tab[0] == 0 && localLoading[0]) {
                empty.setText("Cargando aplicaciones de este equipo…");
            } else if (tab[0] == 1 && remote[0] == null) {
                empty.setText("Pulsa Actualizar para consultar las apps del destino.");
            } else if (!term.isEmpty()) {
                empty.setText("No hay aplicaciones que coincidan con \"" + term + "\".");
            } else {
                empty.setText("Sin aplicaciones en este filtro.");
            }

            list.setAdapter(new ArrayAdapter<AppRow>(this, android.R.layout.simple_list_item_1, filtered) {
                @Override public View getView(int position, View old, ViewGroup parent) {
                    AppRow data = getItem(position);
                    LinearLayout line = new LinearLayout(Main.this);
                    line.setGravity(Gravity.CENTER_VERTICAL);
                    line.setPadding(dp(12), dp(8), dp(10), dp(8));
                    line.setMinimumHeight(dp(62));

                    ImageView icon = new ImageView(Main.this);
                    Drawable img = data.icon;
                    if (img == null && data.localRef != null) {
                        if (data.localRef.icon == null) {
                            data.localRef.icon = pm.getApplicationIcon(data.localRef.info);
                        }
                        img = data.localRef.icon;
                    }
                    if (img == null) {
                        icon.setImageDrawable(Style.icon(Main.this, "apps", Style.SECONDARY, 20));
                        icon.setPadding(dp(8), dp(8), dp(8), dp(8));
                        icon.setBackground(Style.panel(Main.this, Style.ELEVATED, Style.DIVIDER, 8));
                    } else {
                        icon.setImageDrawable(img);
                    }
                    line.addView(icon, new LinearLayout.LayoutParams(dp(38), dp(38)));

                    LinearLayout block = new LinearLayout(Main.this);
                    block.setOrientation(LinearLayout.VERTICAL);
                    block.setPadding(dp(10), 0, dp(8), 0);
                    line.addView(block, new LinearLayout.LayoutParams(0, -2, 1));

                    TextView titleView = compactLine(block, data.name, 13, false);
                    titleView.setTypeface(Style.SEMIBOLD);
                    if (!data.name.equals(data.packageName)) {
                        compactLine(block, data.packageName, 10, true).setTextColor(Style.SECONDARY);
                    }
                    compactLine(block, data.detail, 11, false)
                            .setTextColor(data.warnDetail ? Style.WARNING : Style.SECONDARY);

                    if (!data.size.isEmpty()) {
                        TextView size = compactLine(line, data.size, 10, true);
                        size.setBackground(Style.panel(Main.this, Style.ELEVATED, Style.DIVIDER, 6));
                        size.setPadding(dp(7), dp(3), dp(7), dp(3));
                        size.setGravity(Gravity.CENTER);
                        size.setMinWidth(dp(64));
                        LinearLayout.LayoutParams sp = (LinearLayout.LayoutParams) size.getLayoutParams();
                        sp.setMarginEnd(dp(4));
                    }
                    ImageView next = new ImageView(Main.this);
                    next.setImageDrawable(Style.icon(Main.this, "right", Style.MUTED, 18));
                    line.addView(next, new LinearLayout.LayoutParams(dp(18), dp(18)));
                    return line;
                }
            });
            list.setOnItemClickListener((parent, view, position, id) -> filtered.get(position).action.run());
        };

        Runnable fill = () -> {
            rows.clear();
            int countUser = 0, countSys = 0, countAll = 0;

            if (tab[0] == 0) {
                List<LocalAppEntry> local = localCache[0];
                if (local != null) {
                    countAll = local.size();
                    for (LocalAppEntry entry : local) {
                        if (entry.system) countSys++; else countUser++;
                        if (filter[0] == 0 && entry.system || filter[0] == 1 && !entry.system) continue;
                        String ver = entry.version.isEmpty() ? "Sin versión" : "Versión " + entry.version;
                        if (entry.system && filter[0] == 2) ver += " · Sistema";
                        rows.add(new AppRow(entry.name, entry.info.packageName, ver, entry.size,
                                false, entry.icon, entry,
                                () -> actionSheet("Enviar aplicación",
                                        entry.name + "\nDestino: " + host.getText(),
                                        new String[]{"Enviar APK base y archivos divididos"},
                                        index -> install((client,panel) -> sendInstalledApp(client, entry.info,panel)))));
                    }
                }
            } else if (remote[0] != null) {
                AppList data = remote[0];
                countAll = data.installed.size();
                countSys = data.system.size();
                countUser = Math.max(0, countAll - countSys);
                for (String name : data.installed) {
                    boolean system = data.system.contains(name);
                    if (filter[0] == 0 && system || filter[0] == 1 && !system) continue;
                    boolean disabled = data.disabled.contains(name);
                    String detail = (disabled ? "Inhabilitada" : "Habilitada")
                            + (data.versions.containsKey(name) ? " · v" + data.versions.get(name) : "")
                            + (system && filter[0] == 2 ? " · Sistema" : "");
                    rows.add(new AppRow(name, name, detail, "", disabled, null, null,
                            () -> appActions(data, name)));
                }
            }

            String[] chipLabels = {"Usuario", "Sistema", "Todas"};
            int[] chipCounts = {countUser, countSys, countAll};
            for (int i = 0; i < filters.getChildCount(); i++) {
                Button chip = (Button) filters.getChildAt(i);
                chip.setText(chipLabels[i] + " " + chipCounts[i]);
                chip.setSelected(i == filter[0]);
            }
            render.run();
        };

        Runnable loadLocal = () -> {
            if (localLoader.isShutdown() || localLoading[0]) return;
            localLoading[0] = true;
            if (tab[0] == 0) fill.run();
            localLoader.execute(() -> {
                List<ApplicationInfo> installed = pm.getInstalledApplications(0);
                List<LocalAppEntry> entries = new ArrayList<>(installed.size());
                for (ApplicationInfo app : installed) {
                    String name = pm.getApplicationLabel(app).toString();
                    long bytes = app.sourceDir != null ? new File(app.sourceDir).length() : 0L;
                    if (app.splitSourceDirs != null) {
                        for (String split : app.splitSourceDirs) bytes += new File(split).length();
                    }
                    String version = "";
                    try {
                        String v = pm.getPackageInfo(app.packageName, 0).versionName;
                        if (v != null) version = v;
                    } catch (PackageManager.NameNotFoundException ignored) { }
                    boolean isSystem = (app.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                    entries.add(new LocalAppEntry(app, name, version,
                            android.text.format.Formatter.formatFileSize(Main.this, bytes), isSystem));
                }
                entries.sort(Comparator.comparing(e -> e.name, String.CASE_INSENSITIVE_ORDER));
                runOnUiThread(() -> {
                    localLoading[0] = false;
                    if (isDestroyed() || generation != navigationGeneration || !page.isAttachedToWindow()) return;
                    localCache[0] = entries;
                    if (tab[0] == 0) fill.run();
                });
            });
        };

        Runnable reload = () -> {
            if (tab[0] == 0) loadLocal.run();
            else if (tab[0] == 1) loadApps(value -> {
                remote[0] = value;
                if (tab[0] == 1) fill.run();
            });
        };

        toolbarAction("search", "Buscar aplicaciones", () -> {
            boolean wasHidden = searchWrap.getVisibility() != View.VISIBLE;
            searchWrap.setVisibility(wasHidden ? View.VISIBLE : View.GONE);
            if (wasHidden) query.requestFocus();
            else query.setText("");
        });
        toolbarAction("refresh", "Actualizar aplicaciones", reload);

        query.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) { render.run(); }
            @Override public void afterTextChanged(android.text.Editable value) { }
        });

        for (int i = 0; i < 3; i++) {
            int value = i;
            Button chip = compact(new String[]{"Usuario", "Sistema", "Todas"}[i], () -> {
                filter[0] = value;
                fill.run();
            });
            chip.setBackground(Style.chipBackground(this, 18));
            chip.setTextColor(Style.textColors(Style.SECONDARY, Style.ACCENT, Style.TEXT));
            chip.setTextSize(11);
            chip.setTypeface(Style.MEDIUM);
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams chipSize = new LinearLayout.LayoutParams(0, dp(32), 1);
            chipSize.setMargins(dp(3), 0, dp(3), 0);
            filters.addView(chip, chipSize);
        }

        // Pestaña "Instalar APK" rediseñada con Style.centeredAction
        LinearLayout install = new LinearLayout(this);
        install.setOrientation(LinearLayout.VERTICAL);
        install.setPadding(dp(12), dp(10), dp(12), dp(18));
        ScrollView installScroll = new ScrollView(this);
        installScroll.setFillViewport(true);
        installScroll.addView(install, new ScrollView.LayoutParams(-1, -2));

        LinearLayout localInstall = installBlock(install, "apk", "Archivo de este equipo",
                "Selecciona un APK local con el explorador del sistema para transferirlo e instalarlo en el destino.");
        localInstall.addView(
                Style.centeredAction(this, "Elegir APK", "apk", true, 8, 42, this::openPicker),
                new LinearLayout.LayoutParams(-1, dp(42)));

        LinearLayout remoteInstall = installBlock(install, "folder", "Descargas del destino",
                "Instala un APK que ya se encuentre en la carpeta Download (/sdcard/Download) del destino.");
        EditText filename = connectionField("archivo.apk", "", InputType.TYPE_CLASS_TEXT);
        filename.setContentDescription("Nombre del APK");
        filename.setImeOptions(EditorInfo.IME_ACTION_GO);
        LinearLayout.LayoutParams fnParams = new LinearLayout.LayoutParams(-1, dp(40));
        fnParams.bottomMargin = dp(10);
        remoteInstall.addView(filename, fnParams);
        Runnable runDownloadsInstall = () -> installFromDownloads(filename.getText().toString().trim());
        filename.setOnEditorActionListener((v, act, ev) -> {
            if (act != EditorInfo.IME_ACTION_GO) return false;
            runDownloadsInstall.run();
            return true;
        });
        remoteInstall.addView(
                Style.centeredAction(this, "Instalar desde Descargas", "folder", false, 8, 42, runDownloadsInstall),
                new LinearLayout.LayoutParams(-1, dp(42)));

        LinearLayout urlInstall = installBlock(install, "download", "URL HTTPS",
                "Descarga directa (máx. 512 MB, sin redirecciones) con verificación del APK antes de instalar.");
        EditText address = connectionField("https://…/archivo.apk", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setContentDescription("URL del APK");
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        LinearLayout.LayoutParams addrParams = new LinearLayout.LayoutParams(-1, dp(40));
        addrParams.bottomMargin = dp(10);
        urlInstall.addView(address, addrParams);
        Runnable runUrlInstall = () -> installUrlValue(address.getText().toString().trim());
        address.setOnEditorActionListener((v, act, ev) -> {
            if (act != EditorInfo.IME_ACTION_GO) return false;
            runUrlInstall.run();
            return true;
        });
        urlInstall.addView(
                Style.centeredAction(this, "Descargar e instalar", "download", true, 8, 42, runUrlInstall),
                new LinearLayout.LayoutParams(-1, dp(42)));

        for (int i = 0; i < 3; i++) {
            int value = i;
            Button tabBtn = compact(new String[]{"Este equipo", "Destino", "Instalar APK"}[i], () -> {
                tab[0] = value;
                for (int j = 0; j < 3; j++) {
                    Button tabButton = (Button) tabs.getChildAt(j);
                    tabButton.setSelected(j == value);
                    tabButton.setBackground(Style.tab(Main.this));
                }
                content.removeAllViews();
                content.addView(value == 2 ? installScroll : listing, new FrameLayout.LayoutParams(-1, -1));
                filters.setVisibility(value == 2 ? View.GONE : View.VISIBLE);
                if (value == 0) {
                    if (localCache[0] == null) loadLocal.run();
                    else fill.run();
                } else if (value == 1) {
                    fill.run();
                    if (remote[0] == null) reload.run();
                }
            });
            tabBtn.setTypeface(Style.SEMIBOLD);
            tabBtn.setTextSize(12);
            tabBtn.setSingleLine(true);
            tabBtn.setEllipsize(TextUtils.TruncateAt.END);
            tabs.addView(tabBtn, new LinearLayout.LayoutParams(0, -1, 1));
        }

        mountTool(page, localLoader::shutdownNow);
        tabs.getChildAt(destination ? 1 : 0).performClick();
        tabs.getChildAt(destination ? 1 : 0).requestFocus();
    }

    private LinearLayout installBlock(LinearLayout parent, String iconName, String titleText, String subtitleText) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setBackground(Style.panel(this, Style.SURFACE, Style.DIVIDER, 12));
        block.setPadding(dp(14), dp(14), dp(14), dp(14));
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(-1, -2);
        bounds.bottomMargin = dp(10);
        parent.addView(block, bounds);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(Style.icon(this, iconName, Style.ACCENT, 18));
        LinearLayout.LayoutParams iconSize = new LinearLayout.LayoutParams(dp(18), dp(18));
        iconSize.setMarginEnd(dp(8));
        header.addView(icon, iconSize);
        TextView title = new TextView(this);
        title.setText(titleText);
        title.setTextSize(14);
        title.setTypeface(Style.SEMIBOLD);
        title.setTextColor(Style.TEXT);
        title.setIncludeFontPadding(false);
        header.addView(title);
        block.addView(header);

        TextView subtitle = new TextView(this);
        subtitle.setText(subtitleText);
        subtitle.setTextSize(11);
        subtitle.setTypeface(Style.UI);
        subtitle.setTextColor(Style.SECONDARY);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, -2);
        subParams.topMargin = dp(4);
        subParams.bottomMargin = dp(12);
        block.addView(subtitle, subParams);
        return block;
    }

    private TextView compactLine(LinearLayout parent, String content, int size, boolean mono) {
        TextView text = new TextView(this);
        text.setText(content);
        text.setTextColor(Style.TEXT);
        text.setIncludeFontPadding(false);
        text.setTextSize(size);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setTypeface(mono ? Style.MONO : Style.UI);
        parent.addView(text);
        return text;
    }

    private String sendInstalledApp(AdbClient client, ApplicationInfo app, InstallPanel panel) throws Exception {
        List<String> files = new ArrayList<>();
        files.add(app.sourceDir);
        if (app.splitSourceDirs != null) Collections.addAll(files, app.splitSourceDirs);
        long total=0;
        for(String file:files)total+=new File(file).length();
        String created = checked(client, "pm install-create -r --user " + currentUser(client), 30000);
        InstallResult.confirmed(created);
        java.util.regex.Matcher session = java.util.regex.Pattern.compile("\\[([0-9]+)\\]").matcher(created);
        if (!session.find()) throw new IOException(created.isEmpty()?"Android no devolvió la sesión de instalación.":created);
        String id = session.group(1);
        boolean committed = false;
        try {
            for (int index = 0; index < files.size(); index++) {
                File file = new File(files.get(index));
                String path = temp(".apk");
                try {
                    try (InputStream input = new FileInputStream(file)) {
                        panel.send(client,path,input,total,app.packageName+" · APK "+(index+1)+" de "+files.size());
                    }
                    String name = index == 0 ? "base.apk" : "split_" + index + ".apk";
                    panel.stage("Enviando a la TV","Registrando "+name+" en la sesión de instalación…");
                    InstallResult.confirmed(checked(client, "pm install-write -S " + file.length() + " " + id
                            + " " + name + " " + path, 120000));
                } finally {
                    removeTemp(client, path);
                }
            }
            panel.stage("Instalando en TV",app.packageName);
            String result = InstallResult.confirmed(checked(client, "pm install-commit " + id, 120000));
            committed = true;
            return "Instalada en el destino: " + app.packageName + "\n" + result;
        } finally {
            if (!committed) {
                try { client.shell("pm install-abandon " + id, 7000); }
                catch (Exception ignored) { }
            }
        }
    }

    private void installUrlValue(String address) {
        install((client,panel) -> {
            panel.stage("Preparando…","Descargando el APK por HTTPS…");
            java.net.URL source = new java.net.URL(address);
            if (!"https".equals(source.getProtocol()) || source.getUserInfo() != null) {
                throw new IOException("Usa una URL HTTPS directa al APK.");
            }
            java.net.HttpURLConnection connection = (java.net.HttpURLConnection) source.openConnection();
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(25000);
            connection.setInstanceFollowRedirects(false);
            File download = File.createTempFile("apk-url-", ".apk", getCacheDir());
            String remote = temp(".apk");
            try {
                if (connection.getResponseCode() != 200) throw new IOException("El servidor no entregó el APK. Usa el enlace HTTPS final.");
                long maximum = 512L * 1024 * 1024;
                try (InputStream input = connection.getInputStream();
                     OutputStream output = new FileOutputStream(download)) {
                    byte[] buffer = new byte[65536];
                    int count;
                    long total = 0;
                    while ((count = input.read(buffer)) != -1) {
                        total += count;
                        if (total > maximum) throw new IOException("El APK supera 512 MB.");
                        output.write(buffer, 0, count);
                    }
                }
                if (getPackageManager().getPackageArchiveInfo(download.getAbsolutePath(), 0) == null) {
                    throw new IOException("El archivo descargado no es un APK válido.");
                }
                try (InputStream input = new FileInputStream(download)) { panel.send(client,remote,input,download.length(),"APK descargado"); }
                return installFile(client,panel,remote);
            } finally {
                connection.disconnect();
                download.delete();
                removeTemp(client, remote);
            }
        });
    }

    private String packageDetails(AdbClient client, String name) throws Exception {
        String data = checked(client, "dumpsys package " + name
                + " | grep -E 'versionName=|versionCode=|firstInstallTime=|lastUpdateTime=|primaryCpuAbi=|targetSdk=' | head -15", 12000);
        String sizes = checked(client, "pm path " + name + " | while IFS= read -r line; do stat -c %s \"${line#package:}\"; done", 12000);
        long bytes = 0;
        for (String line : sizes.split("\\r?\\n")) {
            if (line.matches("[0-9]+")) bytes += Long.parseLong(line);
        }
        return name + "\nAPK: " + (bytes > 0 ? android.text.format.Formatter.formatFileSize(this, bytes) : "Sin lectura")
                + "\n\n" + data;
    }

    private String deviceStats(AdbClient client) throws Exception {
        String memory = checked(client, "grep -E '^(MemTotal|MemAvailable|SwapTotal|SwapFree):' /proc/meminfo", 8000);
        long total = memoryValue(memory, "MemTotal"), available = memoryValue(memory, "MemAvailable");
        String model = checked(client, "getprop ro.product.model; getprop ro.build.version.release", 8000);
        return model.replace("\n", " · Android ") + "\nRAM total: " + total / 1024 + " MiB"
                + "\nRAM disponible: " + available / 1024 + " MiB"
                + "\nRAM en uso estimado: " + Math.max(0, total - available) / 1024 + " MiB"
                + (total > 0 ? " (" + (100 * Math.max(0, total - available) / total) + "%)" : "")
                + "\nIntercambio usado: " + Math.max(0, memoryValue(memory, "SwapTotal") - memoryValue(memory, "SwapFree")) / 1024
                + " / " + memoryValue(memory, "SwapTotal") / 1024 + " MiB";
    }

    private long memoryValue(String memory, String key) {
        java.util.regex.Matcher match = java.util.regex.Pattern.compile("(?m)^" + key + ":\\s+(\\d+)").matcher(memory);
        return match.find() ? Long.parseLong(match.group(1)) : 0;
    }

    private void showStats(String message) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackgroundColor(Style.BASE);
        text(card, message, 15);
        java.util.regex.Matcher percent = java.util.regex.Pattern.compile("\\((\\d+)%\\)").matcher(message);
        if (percent.find()) {
            ProgressBar bar = Style.progressBar(this, Integer.parseInt(percent.group(1)));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(8));
            bp.topMargin = dp(8);
            bp.bottomMargin = dp(10);
            card.addView(bar, bp);
        }
        addSectionActions(card, "Dispositivo");
        mountTool(card, null);
    }

    private void showStorage(String message) {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14), dp(12), dp(14), dp(12));
        page.setBackgroundColor(Style.BASE);
        TextView report = text(page, message, 13);
        report.setTypeface(Style.MONO);
        addSectionActions(page, "Almacenamiento");
        mountTool(page, null);
    }

    private void addSectionActions(LinearLayout page, String section) {
        for (Button button : sections.get(section)) {
            if (button.getParent() instanceof ViewGroup) ((ViewGroup) button.getParent()).removeView(button);
            page.addView(button);
        }
    }

    private RunningApps activeApps(AdbClient client) throws Exception {
        String user=currentUser(client);
        Set<String> third=packages(checked(client,"pm list packages -3 --user "+user,12000));
        Set<String> system=packages(checked(client,"pm list packages -s --user "+user,12000));
        String ps=checked(client,"ps -A -o UID,PID,RSS,STAT,NAME",10000);
        String mem="";
        try{mem=client.shell("dumpsys meminfo --oom",20000);}catch(Exception ignored){}
        return new RunningApps(user,third,system,ps,mem);
    }
    private final Map<String,String> appTitles=new HashMap<>();
    private String appTitle(String pkg){
        return appTitles.computeIfAbsent(pkg,key->{
            try{
                PackageManager pm=getPackageManager();
                return pm.getApplicationLabel(pm.getApplicationInfo(key,0)).toString();
            }catch(Exception ignored){}
            switch(key){
                case "android":return "Sistema Android";
                case "com.android.systemui":return "Interfaz del sistema";
                case "com.google.android.gms":return "Servicios de Google Play";
                case "com.android.settings":return "Ajustes";
                case "com.android.phone":return "Teléfono";
            }
            String part=key.substring(key.lastIndexOf('.')+1).replace('_',' ');
            return Character.toUpperCase(part.charAt(0))+part.substring(1);
        });
    }

    private void processList(ListView list,RunningApps current,boolean system,Runnable refresh){
        List<RunningApps.Entry> entries=system?current.system:current.apps;
        if(entries.isEmpty()){
            list.setOnItemClickListener(null);
            list.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,
                Collections.singletonList("Sin procesos en esta categoría")){
                public boolean isEnabled(int position){return false;}
                public boolean areAllItemsEnabled(){return false;}
            });
            return;
        }
        list.setAdapter(new ArrayAdapter<RunningApps.Entry>(this,android.R.layout.simple_list_item_1,entries){
            public View getView(int position,View old,ViewGroup parent){
                RunningApps.Entry entry=getItem(position);
                LinearLayout box=stack();box.setPadding(dp(13),dp(8),dp(13),dp(8));
                LinearLayout line=row(box);
                TextView title=caption(line,appTitle(entry.pkg),14,Style.TEXT);
                title.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
                if(entry.system||RunningApps.critical(entry.pkg)){
                    TextView badge=caption(line,"Protegido",10,Style.MINT);
                    badge.setBackground(Style.panel(Main.this,Style.ELEVATED,Style.DIVIDER,6));
                    badge.setPadding(dp(6),dp(3),dp(6),dp(3));
                }
                caption(line,"  "+entry.memory(),11,Style.SECONDARY);
                caption(box,entry.pkg,12,Style.SECONDARY);
                caption(box,"PID (estado) · "+String.join(", ",entry.states),11,Style.MUTED);
                return box;
            }
        });
        list.setOnItemClickListener((parent,row,pos,id)->{
            int index=pos-list.getHeaderViewsCount();
            if(index<0||index>=entries.size())return;
            RunningApps.Entry entry=entries.get(index);
            if(entry.system||RunningApps.critical(entry.pkg)){notifyUi("Protegido · No se permite cerrar apps del sistema.",false);return;}
            confirm("Forzar cierre","Se cerrará "+entry.pkg+". Puede estar en uso.",()->
                run("Cerrando aplicación…",client->{
                    String user=currentUser(client);
                    if(!user.equals(current.user)||!packages(checked(client,"pm list packages -3 --user "+user,12000)).contains(entry.pkg)
                        ||packages(checked(client,"pm list packages -s --user "+user,12000)).contains(entry.pkg))
                        throw new IOException("El perfil o el tipo de app ha cambiado.");
                    return checked(client,"am force-stop --user "+user+" "+entry.pkg,10000);
                },ignored->refresh.run()));
        });
    }

    private String size(long bytes){
        return android.text.format.Formatter.formatFileSize(this,bytes);
    }
    private void previewClean(){
        run("Auditando cachés y temporales…",client->{
            String user=currentUser(client);
            return CacheAudit.read(client,user,packages(checked(client,"pm list packages --user "+user,15000)));
        },this::cleanSheet);
    }
    private CheckBox option(LinearLayout body,String title,boolean value){
        CheckBox box=new CheckBox(this);
        box.setText(title);box.setTextColor(Style.TEXT);box.setTextSize(13);
        box.setChecked(value);box.setFocusable(true);box.setMinHeight(dp(46));
        box.setBackground(Style.control(this,Style.SURFACE,8));
        body.addView(box,-1,-2);return box;
    }
    private void cleanSheet(CacheAudit audit){
        SharedPreferences prefs=getPreferences(MODE_PRIVATE);
        String pref="protectedApps."+audit.user;
        Set<String> protectedApps=new HashSet<>(prefs.getStringSet(pref,Collections.emptySet()));
        LinearLayout panel=stack();panel.setBackgroundColor(Style.BASE);
        panel.setPadding(dp(14),dp(12),dp(14),dp(6));
        caption(panel,"No se borran sesiones, datos guardados, configuraciones ni descargas",14,Style.MINT);
        ScrollView scroll=new ScrollView(this);
        LinearLayout body=stack();scroll.addView(body);
        panel.addView(scroll,new LinearLayout.LayoutParams(-1,Math.max(dp(92),(int)(getResources().getDisplayMetrics().heightPixels*.85)-dp(215)),1));
        long inside=0,outside=0;
        for(CacheAudit.App app:audit.apps){inside+=Math.max(0,app.internal);outside+=Math.max(0,app.external);}
        caption(body,"Caché de apps · perfil "+audit.user,16,Style.TEXT);
        caption(body,"Android informa de estimaciones que pueden incluir caché externa. Solo se limpian carpetas accesibles. Desmarca una app para protegerla en futuras limpiezas."+audit.issue,12,Style.SECONDARY);
        if(inside==0)caption(body,"Sin acceso a la caché interna. Los tamaños informados son solo de consulta.",12,Style.MINT);
        CheckBox internal=option(body,"Caché interna accesible · "+size(inside),inside>0);
        internal.setEnabled(inside>0);
        CheckBox external=option(body,"Caché externa · Android/data/<paquete>/cache · "+size(outside),outside>0);
        external.setEnabled(outside>0);
        caption(body,"Temporales ADB · /data/local/tmp",14,Style.TEXT);
        caption(body,audit.idle?"Solo APK de NEXO de más de 24 h.":"Excluidos por instalación activa o estado no verificable.",12,Style.SECONDARY);
        Map<String,CheckBox> temps=new LinkedHashMap<>();
        for(String ext:new String[]{".apk",".tmp"}){
            if(ext.equals(".tmp"))caption(body,"Otros temporales · .tmp antiguos de NEXO",14,Style.TEXT);
            boolean found=false;
            for(Map.Entry<String,Long> item:audit.temporary.entrySet())if(item.getKey().endsWith(ext)){
                temps.put(item.getKey(),option(body,item.getKey()+" · "+size(item.getValue()),false));found=true;
            }
            if(!found)caption(body,"Sin archivos seleccionables",12,Style.MUTED);
        }
        caption(body,"Aplicaciones · de mayor a menor",15,Style.TEXT);
        if(audit.apps.isEmpty())caption(body,"Sin tamaños disponibles",13,Style.SECONDARY);
        Map<String,CheckBox> apps=new LinkedHashMap<>();
        TextView estimate=caption(panel,"",13,Style.TEXT);
        Runnable update=()->{
            long sum=0;
            for(CacheAudit.App app:audit.apps)if(!protectedApps.contains(app.pkg)){
                if(internal.isChecked())sum+=Math.max(0,app.internal);
                if(external.isChecked())sum+=Math.max(0,app.external);
            }
            for(String name:temps.keySet())if(temps.get(name).isChecked())sum+=audit.temporary.get(name);
            estimate.setText(audit.verified()?"Tamaño seleccionado · hasta "+size(sum):"No se pudo verificar el equipo. Limpieza bloqueada.");
        };
        for(CacheAudit.App app:audit.apps){
            CheckBox cb=option(body,appTitle(app.pkg)+" · "+size(app.rank())+"\n"+app.pkg+
                "\nInterna: "+(app.internal<0?"sin acceso":size(app.internal))+
                " · Externa: "+(app.external<0?"no disponible":size(app.external)),!protectedApps.contains(app.pkg));
            apps.put(app.pkg,cb);
            cb.setOnCheckedChangeListener((v,checked)->{
                if(checked)protectedApps.remove(app.pkg);else protectedApps.add(app.pkg);
                prefs.edit().putStringSet(pref,new HashSet<>(protectedApps)).apply();
                update.run();
            });
        }
        internal.setOnCheckedChangeListener((v,b)->update.run());
        external.setOnCheckedChangeListener((v,b)->update.run());
        for(CheckBox cb:temps.values())cb.setOnCheckedChangeListener((v,b)->update.run());
        update.run();
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Optimizar y limpiar")
            .setView(panel).setNegativeButton("Cancelar",null).setPositiveButton("Limpiar selección",null).show();
        dialog.getWindow().setLayout(Math.min(dp(620),getResources().getDisplayMetrics().widthPixels),-2);
        dialog.getButton(-1).setEnabled(audit.verified());
        dialog.getButton(-1).setOnClickListener(v->{
            Set<String> selected=new HashSet<>(),files=new HashSet<>();
            boolean in=internal.isChecked(),out=external.isChecked();
            for(CacheAudit.App app:audit.apps)if(apps.get(app.pkg).isChecked()&&
                ((in&&app.internal>0)||(out&&app.external>0)))selected.add(app.pkg);
            for(String name:temps.keySet())if(temps.get(name).isChecked())files.add(name);
            if(selected.isEmpty()&&files.isEmpty()){estimate.setText("Selecciona al menos una caché accesible o temporal.");return;}
            dialog.dismiss();
            run("Limpiando selección…",client->audit.clean(client,selected,in,out,files),report->{
                openDashboard(selectedSection.equals("Apps en ejecución"));
                new AlertDialog.Builder(this).setTitle("Resultado de limpieza").setMessage(report).setPositiveButton("Aceptar",null).show();
            });
        });
        dialog.getButton(-2).requestFocus();
    }

    private void openPicker() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        try { startActivityForResult(picker, PICK_APK); }
        catch (ActivityNotFoundException error) { localApk(); }
    }

    private void localApk() {
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setHint("archivo.apk");
        Style.styleEditText(this, name, 8);
        Style.dialog(this, "Instalar desde Descargas del destino")
                .setMessage("Escribe el nombre de un APK que ya esté en la carpeta Download del TV o móvil.")
                .setView(name)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Instalar", (dialog, button) ->
                        installFromDownloads(name.getText().toString().trim())).show();
    }

    private String installFile(AdbClient client,InstallPanel panel,String path)throws Exception{
        String user=currentUser(client);
        panel.stage("Instalando en TV","Esperando la confirmación de Android…");
        return InstallResult.confirmed(checked(client,"pm install -r --user "+user+" "+path,120000));
    }

    private void installFromDownloads(String filename) {
        install((client,panel)->{
            if(!filename.matches("[A-Za-z0-9._ -]{1,160}\\.apk"))
                throw new IOException("Nombre de APK inválido.");
            return installFile(client,panel,"'/sdcard/Download/"+filename+"'");
        });
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == FilePanels.PICK_FOLDER && filePanels != null) {
            if (result == RESULT_OK && data != null && data.getData() != null) filePanels.setFolder(data);
            else filePanels.refreshPermissions();
            return;
        }
        if (request == PICK_APK && result == RESULT_OK && data != null && data.getData() != null) {
            askInstall(data.getData());
        }
    }

    private void askInstall(Uri uri) {
        if (!"content".equals(uri.getScheme())) {
            show("Selecciona un APK desde el explorador de archivos.");
            return;
        }
        confirm("Instalar APK", "Se instalará el archivo seleccionado en el destino ADB indicado.", () ->
                install((client,panel) -> {
                    String path = temp(".apk");
                    try {
                        long size=-1;
                        try(android.database.Cursor cursor=getContentResolver().query(uri,
                                new String[]{android.provider.OpenableColumns.SIZE},null,null,null)){
                            if(cursor!=null&&cursor.moveToFirst()&&!cursor.isNull(0))size=cursor.getLong(0);
                        }catch(RuntimeException unavailable){ /* Some providers only support streaming. */ }
                        try (InputStream source = getContentResolver().openInputStream(uri)) {
                            if (source == null) throw new IOException("No se pudo abrir el archivo elegido.");
                            panel.send(client,path,source,size,"Archivo APK");
                        }
                        return installFile(client,panel,path);
                    } finally {
                        removeTemp(client, path);
                    }
                }));
    }

    private static final class DeviceView {
        final String stats, disk;
        final RunningApps processes;
        DeviceView(String stats, String disk, RunningApps processes) {
            this.stats = stats;
            this.disk = disk;
            this.processes = processes;
        }
    }

    private void openDashboard() {openDashboard(false);}
    private void openDashboard(boolean onlyProcesses) {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Style.BASE);

        LinearLayout commands = new LinearLayout(this);
        commands.setBackgroundColor(Style.SURFACE);
        commands.setGravity(Gravity.CENTER_VERTICAL);
        commands.setPadding(dp(8), dp(7), dp(8), dp(7));
        page.addView(commands, new LinearLayout.LayoutParams(-1, dp(52)));
        page.addView(Style.hDivider(this));

        LinearLayout tabs=row(page);
        tabs.setBackgroundColor(Style.STRIP_BG);
        tabs.setPadding(dp(8),dp(4),dp(8),dp(4));
        Button users=compact("Usuario",()->{}),systems=compact("Sistema",()->{});
        for(Button section:new Button[]{users,systems}){
            section.setId(View.generateViewId());
            section.setBackground(Style.tab(this));
            tabs.addView(section,new LinearLayout.LayoutParams(0,dp(42),1));
        }
        users.setSelected(true);
        ListView processes = new ListView(this);
        processes.setId(View.generateViewId());
        processes.setDivider(new ColorDrawable(Style.SUBTLE_DIVIDER));
        processes.setDividerHeight(Math.max(1, dp(1)));
        processes.setSelector(Style.listFocus(this));
        processes.setDrawSelectorOnTop(true);
        page.addView(processes, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout metrics = new LinearLayout(this);
        metrics.setOrientation(LinearLayout.VERTICAL);
        metrics.setPadding(dp(12), dp(12), dp(12), dp(4));
        metrics.setLayoutParams(new ListView.LayoutParams(-1, -2));
        if(!onlyProcesses)processes.addHeaderView(metrics, null, false);

        final java.util.concurrent.atomic.AtomicReference<Result<DeviceView>> presentRef = new java.util.concurrent.atomic.AtomicReference<>();
        Result<DeviceView> present = value -> {
            metrics.removeAllViews();
            String[] lines = value.stats.split("\n");
            LinearLayout modelCard = metricCard(metrics);
            LinearLayout modelRow = new LinearLayout(this);
            modelRow.setGravity(Gravity.CENTER_VERTICAL);
            ImageView chipIcon = new ImageView(this);
            chipIcon.setImageDrawable(Style.icon(this, "chip", Style.ACCENT, 20));
            chipIcon.setPadding(dp(7), dp(7), dp(7), dp(7));
            chipIcon.setBackground(Style.panel(this, Style.PANEL_ACTIVE_BG, Style.ACCENT, 8));
            LinearLayout.LayoutParams chipSize = new LinearLayout.LayoutParams(dp(34), dp(34));
            chipSize.setMarginEnd(dp(10));
            modelRow.addView(chipIcon, chipSize);

            LinearLayout modelInfo = new LinearLayout(this);
            modelInfo.setOrientation(LinearLayout.VERTICAL);
            String[] modelParts = lines[0].split(" · ", 2);
            TextView model = new TextView(this);
            model.setText(modelParts[0]);
            model.setTextSize(15);
            model.setTypeface(Style.SEMIBOLD);
            model.setTextColor(Style.TEXT);
            model.setIncludeFontPadding(false);
            modelInfo.addView(model);
            if (modelParts.length > 1) {
                TextView rel = new TextView(this);
                rel.setText(modelParts[1]);
                rel.setTextSize(11);
                rel.setTypeface(Style.MONO);
                rel.setTextColor(Style.SECONDARY);
                rel.setIncludeFontPadding(false);
                LinearLayout.LayoutParams relParams = new LinearLayout.LayoutParams(-2, -2);
                relParams.topMargin = dp(2);
                modelInfo.addView(rel, relParams);
            }
            modelRow.addView(modelInfo, new LinearLayout.LayoutParams(0, -2, 1));
            modelCard.addView(modelRow);

            java.util.regex.Matcher ram = java.util.regex.Pattern.compile("\\((\\d+)%\\)").matcher(value.stats);
            metric(metrics, lines.length > 3 ? lines[3] + " · " + lines[2] : "RAM",
                    ram.find() ? Integer.parseInt(ram.group(1)) : 0);

            if (lines.length > 4) {
                java.util.regex.Matcher swap = java.util.regex.Pattern.compile("(\\d+) / (\\d+)").matcher(lines[4]);
                int percent = 0;
                if (swap.find()) {
                    long total = Long.parseLong(swap.group(2));
                    if (total > 0) percent = (int) (Long.parseLong(swap.group(1)) * 100 / total);
                }
                metric(metrics, lines[4], percent);
            }

            String[] diskLines = value.disk.trim().split("\\r?\\n");
            for (String line : diskLines) {
                String[] fields = line.trim().split("\\s+");
                if (fields.length < 6 || !fields[4].matches("[0-9]+%")) continue;
                metric(metrics, "Almacenamiento · " + fields[2] + " usados · " + fields[3] + " libres",
                        Integer.parseInt(fields[4].replace("%", "")));
                break;
            }

            RunningApps data=value.processes;
            users.setText("Usuario ("+data.apps.size()+")");
            systems.setText("Sistema ("+data.system.size()+")");
            Runnable refreshList=()->run("Actualizando…",this::readDevice,presentRef.get());
            java.util.function.Consumer<Boolean> select=system->{
                users.setSelected(!system);systems.setSelected(system);
                processes.setNextFocusUpId(system?systems.getId():users.getId());
                processList(processes,data,system,refreshList);
            };
            users.setOnClickListener(v->select.accept(false));
            systems.setOnClickListener(v->select.accept(true));
            select.accept(systems.isSelected());
        };
        presentRef.set(present);

        Runnable refresh = () -> run("Leyendo dispositivo…", this::readDevice, present);
        LinearLayout update = compactAction("Actualizar", "refresh", false, 8, 38, 6, 14, 11, refresh);
        LinearLayout optimize = compactAction("Liberar RAM", "chip", false, 8, 38, 6, 14, 11,
                () -> confirm("Optimizar segundo plano",
                        "Android cerrará los procesos en segundo plano que considere prescindibles.",
                        () -> run("Optimizando…", client -> {
                            checked(client, "am kill-all", 15000);
                            return readDevice(client);
                        }, present)));
        LinearLayout clean = compactAction("Limpiar", "clean", false, 8, 38, 6, 14, 11,this::previewClean);
        for (View action : new View[]{update, optimize, clean}) {
            action.setNextFocusDownId(action==clean?systems.getId():users.getId());
            LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(0, dp(38), 1);
            gap.setMargins(dp(3), 0, dp(3), 0);
            commands.addView(action, gap);
        }

        mountTool(page, null);
        update.requestFocus();
        TextView loading = new TextView(this);
        loading.setText("Consultando el dispositivo…");
        loading.setTextSize(13);
        loading.setTypeface(Style.UI);
        loading.setTextColor(Style.SECONDARY);
        loading.setPadding(dp(4), dp(12), dp(4), dp(12));
        metrics.addView(loading);
        refresh.run();
    }

    private DeviceView readDevice(AdbClient client) throws Exception {
        return new DeviceView(deviceStats(client), storage(client), activeApps(client));
    }

    private LinearLayout metricCard(LinearLayout parent) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(12));
        card.setBackground(Style.panel(this, Style.SURFACE, Style.DIVIDER, 12));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.bottomMargin = dp(8);
        parent.addView(card, layout);
        return card;
    }

    private void metric(LinearLayout panel, String label, int value) {
        int clamped = Math.max(0, Math.min(100, value));
        LinearLayout card = metricCard(panel);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
        TextView description = new TextView(this);
        description.setText(label);
        description.setTextSize(12);
        description.setTypeface(Style.UI);
        description.setTextColor(Style.SECONDARY);
        description.setIncludeFontPadding(false);
        row.addView(description, new LinearLayout.LayoutParams(0, -2, 1));
        TextView percent = compactLine(row, clamped + "%", 11, true);
        percent.setTypeface(Style.MONO);
        percent.setTextColor(clamped >= 90 ? Style.DANGER : clamped >= 75 ? Style.WARNING : Style.ACCENT);
        LinearLayout.LayoutParams pp = (LinearLayout.LayoutParams) percent.getLayoutParams();
        pp.setMarginStart(dp(8));
        ProgressBar bar = Style.progressBar(this, clamped);
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(-1, dp(8));
        barParams.topMargin = dp(8);
        card.addView(bar, barParams);
    }

    private static final class CaptureRow {
        final Uri uri;
        final String name, type, detail;
        CaptureRow(Uri uri, String name, String type, String detail) {
            this.uri = uri;
            this.name = name;
            this.type = type;
            this.detail = detail;
        }
    }

    private void openCaptures() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Style.BASE);

        LinearLayout bar = new LinearLayout(this);
        bar.setBackgroundColor(Style.SURFACE);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(8), dp(8), dp(8));
        page.addView(bar, new LinearLayout.LayoutParams(-1, dp(56)));
        page.addView(Style.hDivider(this));

        ListView files = new ListView(this);
        files.setId(View.generateViewId());
        files.setDivider(new ColorDrawable(Style.SUBTLE_DIVIDER));
        files.setDividerHeight(Math.max(1, dp(1)));
        files.setSelector(Style.listFocus(this));
        files.setDrawSelectorOnTop(true);

        LinearLayout empty = new LinearLayout(this);
        empty.setOrientation(LinearLayout.VERTICAL);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(24), dp(24), dp(24), dp(24));
        ImageView emptyIcon = new ImageView(this);
        emptyIcon.setImageDrawable(Style.icon(this, "camera", Style.MUTED, 32));
        LinearLayout.LayoutParams eiParams = new LinearLayout.LayoutParams(dp(32), dp(32));
        eiParams.bottomMargin = dp(10);
        empty.addView(emptyIcon, eiParams);
        TextView emptyTitle = new TextView(this);
        emptyTitle.setText("Aún no hay capturas ni grabaciones.");
        emptyTitle.setTextSize(14);
        emptyTitle.setTypeface(Style.MEDIUM);
        emptyTitle.setTextColor(Style.TEXT);
        emptyTitle.setGravity(Gravity.CENTER);
        empty.addView(emptyTitle);
        TextView emptySub = new TextView(this);
        emptySub.setText("Se guardan en Descargas/Herramientas ADB/");
        emptySub.setTextSize(12);
        emptySub.setTypeface(Style.UI);
        emptySub.setTextColor(Style.MUTED);
        emptySub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams esParams = new LinearLayout.LayoutParams(-2, -2);
        esParams.topMargin = dp(4);
        empty.addView(emptySub, esParams);

        FrameLayout fileArea = new FrameLayout(this);
        page.addView(fileArea, new LinearLayout.LayoutParams(-1, 0, 1));
        fileArea.addView(files, new FrameLayout.LayoutParams(-1, -1));
        fileArea.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        files.setEmptyView(empty);

        Runnable refresh = () -> populateCaptures(files);
        toolbarAction("refresh", "Actualizar capturas", refresh);

        LinearLayout screenshot = compactAction("Capturar PNG", "camera", true, 8, 40, 8, 15, 11,
                () -> run("Captura en 4 segundos…", client -> saveCapture(client, false, 0),
                        message -> { refresh.run(); show(message); }));

        Spinner duration = new Spinner(this);
        duration.setContentDescription("Duración de la grabación");
        duration.setBackground(Style.outlined(this, 8, Style.ELEVATED));
        duration.setPopupBackgroundDrawable(Style.panel(this, Style.ELEVATED, Style.DIVIDER, 8));
        String[] durationItems = {"15s", "30s", "45s", "60s"};
        ArrayAdapter<String> durations = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, durationItems) {
            @Override public View getView(int position, View old, ViewGroup parent) {
                TextView selected = new TextView(Main.this);
                selected.setText(durationItems[position]);
                selected.setTypeface(Style.MONO);
                selected.setTextSize(12);
                selected.setTextColor(Style.TEXT);
                selected.setSingleLine(true);
                selected.setIncludeFontPadding(false);
                selected.setGravity(Gravity.CENTER_VERTICAL);
                selected.setPadding(dp(10), 0, dp(6), 0);
                selected.setCompoundDrawablePadding(dp(2));
                selected.setCompoundDrawables(null, null, Style.icon(Main.this, "down", Style.SECONDARY, 14), null);
                selected.setLayoutParams(new ViewGroup.LayoutParams(-1, dp(40)));
                return selected;
            }

            @Override public View getDropDownView(int position, View old, ViewGroup parent) {
                TextView item = new TextView(Main.this);
                item.setText(durationItems[position]);
                item.setTypeface(Style.MONO);
                item.setTextSize(13);
                item.setTextColor(Style.TEXT);
                item.setSingleLine(true);
                item.setGravity(Gravity.CENTER_VERTICAL);
                item.setPadding(dp(14), dp(10), dp(14), dp(10));
                item.setMinHeight(dp(42));
                item.setBackgroundColor(Color.TRANSPARENT);
                return item;
            }
        };
        duration.setAdapter(durations);

        LinearLayout record = compactAction("Grabar MP4", "video", false, 8, 40, 8, 15, 11, () -> {
            int seconds = new int[]{15, 30, 45, 60}[duration.getSelectedItemPosition()];
            run("La grabación empieza en 4 segundos…", client -> saveCapture(client, true, seconds),
                    message -> { refresh.run(); show(message); });
        });

        LinearLayout.LayoutParams capParams = new LinearLayout.LayoutParams(0, dp(40), 1);
        capParams.setMarginEnd(dp(6));
        bar.addView(screenshot, capParams);

        LinearLayout.LayoutParams recParams = new LinearLayout.LayoutParams(0, dp(40), 1);
        recParams.setMarginEnd(dp(6));
        bar.addView(record, recParams);

        bar.addView(duration, new LinearLayout.LayoutParams(dp(76), dp(40)));

        screenshot.setNextFocusDownId(files.getId());
        record.setNextFocusDownId(files.getId());
        duration.setNextFocusDownId(files.getId());

        mountTool(page, null);
        refresh.run();
        screenshot.requestFocus();
    }

    private void populateCaptures(ListView list) {
        Uri downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        String[] fields = {"_id", "_display_name", "mime_type", "_size", "date_added"};
        List<CaptureRow> rows = new ArrayList<>();
        try (android.database.Cursor cursor = getContentResolver().query(downloads, fields,
                "relative_path = ? AND is_pending = 0 AND (mime_type = ? OR mime_type = ?)",
                new String[]{"Download/Herramientas ADB/", "image/png", "video/mp4"}, "date_added DESC")) {
            if (cursor != null) while (cursor.moveToNext()) {
                String detail = android.text.format.Formatter.formatFileSize(this, cursor.getLong(3)) + " · "
                        + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                        .format(new Date(cursor.getLong(4) * 1000));
                rows.add(new CaptureRow(ContentUris.withAppendedId(downloads, cursor.getLong(0)),
                        cursor.getString(1), cursor.getString(2), detail));
            }
        } catch (RuntimeException error) {
            Toast.makeText(this, "No se pudo leer la colección de capturas.", Toast.LENGTH_SHORT).show();
        }
        list.setAdapter(new ArrayAdapter<CaptureRow>(this, android.R.layout.simple_list_item_1, rows) {
            @Override public View getView(int position, View old, ViewGroup parent) {
                CaptureRow item = getItem(position);
                boolean isVideo = "video/mp4".equals(item.type);
                LinearLayout row = new LinearLayout(Main.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(8), dp(6), dp(8));
                row.setMinimumHeight(dp(58));

                ImageView icon = new ImageView(Main.this);
                icon.setImageDrawable(Style.icon(Main.this, isVideo ? "video" : "image",
                        isVideo ? Style.ACCENT : Style.FILE_IMAGE, 18));
                icon.setPadding(dp(9), dp(9), dp(9), dp(9));
                icon.setBackground(Style.panel(Main.this, Style.ELEVATED, Style.DIVIDER, 8));
                row.addView(icon, new LinearLayout.LayoutParams(dp(38), dp(38)));

                LinearLayout labels = new LinearLayout(Main.this);
                labels.setOrientation(LinearLayout.VERTICAL);
                labels.setPadding(dp(10), 0, dp(6), 0);
                row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
                compactLine(labels, item.name, 13, false).setTypeface(Style.SEMIBOLD);
                compactLine(labels, item.detail, 11, true).setTextColor(Style.SECONDARY);

                Button share = iconButton("", "share", () -> shareCapture(item));
                share.setBackground(Style.control(Main.this, Color.TRANSPARENT, 8));
                share.setContentDescription("Compartir " + item.name);
                share.setFocusable(false);
                row.addView(share, new LinearLayout.LayoutParams(dp(42), dp(42)));
                return row;
            }
        });
        list.setOnItemClickListener((parent, row, position, id) -> {
            CaptureRow item = rows.get(position);
            try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(item.uri, item.type)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); }
            catch (ActivityNotFoundException error) { show("No hay una app para abrir este archivo."); }
        });
    }

    private void shareCapture(CaptureRow item) {
        Intent share = new Intent(Intent.ACTION_SEND).setType(item.type)
                .putExtra(Intent.EXTRA_STREAM, item.uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(Intent.createChooser(share, "Compartir captura")); }
        catch (ActivityNotFoundException error) { notifyUi("No hay una app para compartir el archivo.", true); }
    }

    private String storage(AdbClient client) throws Exception {
        return checked(client, "df -h /data /sdcard", 10000);
    }

    private void capture() {
        run("Captura en 4 segundos. Puedes volver a Inicio.", client ->
                saveCapture(client, false, 0), this::show);
    }

    private void chooseRecording() {
        int[] seconds = {15, 30, 45, 60};
        Style.dialog(this, "Grabar pantalla sin audio")
                .setItems(new String[]{"15 segundos", "30 segundos", "45 segundos", "60 segundos"}, (dialog, index) ->
                        run("La grabación empieza en 4 segundos. Puedes abrir otra app.", client ->
                                saveCapture(client, true, seconds[index]), this::show))
                .setNegativeButton("Cancelar", null).show();
    }

    private String temp(String extension) {
        return "/data/local/tmp/adb-manager-" + UUID.randomUUID() + extension;
    }

    private void removeTemp(AdbClient client, String path) {
        try { client.shell("rm -f " + path, 7000); }
        catch (Exception ignored) { }
    }

    private String saveCapture(AdbClient client, boolean video, int seconds) throws Exception {
        String extension = video ? ".mp4" : ".png";
        String path = temp(extension);
        Uri uri = null;
        boolean saved = false;
        try {
            String command = video ? "screenrecord --time-limit " + seconds : "screencap -p";
            checked(client, "sleep 4; " + command + " " + path, (seconds + 35) * 1000);
            checked(client, "test -s " + path, 8000);
            String filename = "ADB-" + System.currentTimeMillis() + extension;
            ContentValues fields = new ContentValues();
            fields.put(MediaStore.MediaColumns.DISPLAY_NAME, filename);
            fields.put(MediaStore.MediaColumns.MIME_TYPE, video ? "video/mp4" : "image/png");
            fields.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Herramientas ADB");
            fields.put(MediaStore.MediaColumns.IS_PENDING, 1);
            uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, fields);
            if (uri == null) throw new IOException("No se pudo crear el archivo en Descargas.");
            try (OutputStream destination = getContentResolver().openOutputStream(uri)) {
                if (destination == null) throw new IOException("No se pudo guardar la captura.");
                client.pull(path, destination);
            }
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
            getContentResolver().update(uri, ready, null, null);
            saved = true;
            return "Guardado en Descargas/Herramientas ADB/\n" + filename;
        } finally {
            if (!saved && uri != null) getContentResolver().delete(uri, null, null);
            removeTemp(client, path);
        }
    }

    @Override protected void onDestroy() {
        adb.close();link.changed=null;
        if(installation!=null)installation.dismiss();
        clearTool();link.close();
        ui.removeCallbacksAndMessages(null);
        worker.shutdown();
        super.onDestroy();
    }
}



