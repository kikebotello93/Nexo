package local.adb.manager;

import android.app.Activity;
import android.content.*;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.graphics.Path;
import android.graphics.Paint;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.util.*;

final class RustStyleInputView extends LinearLayout {
    private final Activity a;
    private final BridgeLink link;
    private final Runnable exit;
    private final LinearLayout extra, functions, media, settings, clips, options, bottom, typing;
    private final FrameLayout pad;
    private final TextView diagnostic;
    private final EditText editor;
    private final Button modeKey,mouseKey,pin,fn,fold;
    private final Set<String> held=new LinkedHashSet<>();
    private final Map<String,Button> modifiers=new HashMap<>();
    private boolean pinned,tactile,virtual=true,drag,moved,multi;
    private boolean virtualLeft,physicalLeft,rightHeld;
    private View liveSurface;
    private String liveMonitor;
    private Runnable quality;
    private final ViewerTransform transform=new ViewerTransform();
    private final RectF videoArea=new RectF();
    private final SharedPreferences prefs;
    private View mouseBody;
    private float mouseScale,mouseX,mouseY;
    private boolean twoScroll;
    private SeekBar scaleBar;
    void showVideo(View video,String monitor,Runnable quality){
        liveSurface=video;liveMonitor=monitor;this.quality=quality;
        overlay();
    }
    void imageBounds(RectF area,int iw,int ih){
        transform.layout(pad.getWidth(),pad.getHeight(),iw,ih);
        updateArea();
        area.set(videoArea);
    }
    private void updateArea(){
        videoArea.set(transform.left,transform.top,transform.left+transform.width,transform.top+transform.height);
    }
    void fit(){transform.fit();updateArea();liveSurface.invalidate();}
    void endVideo(){releaseAll();}
    @Override protected void onConfigurationChanged(android.content.res.Configuration config){
        super.onConfigurationChanged(config);
        releaseAll();overlay();requestLayout();
    }
    private int pendingButtons;
    private float tapX,tapY;
    private TextView dragging;
    private Dial dial;
    private final List<WheelControl> wheels=new ArrayList<>();
    private int gestureGeneration;

    private float sensitivity=1, x,y,startX,startY,dx,dy,wheel;
    private long lastTap;
    private boolean scheduled,absolute;
    private final Runnable flushTask=this::flush;
    private final ArrayList<Double> samples=new ArrayList<>();
    private boolean measuring;
    private final Runnable ping=this::probe;
    // Exercise the full input path without moving the user's pointer.
    private void probe(){if(measuring)link.send("pointer.move","dx",0,"dy",0,"probe",true);}
    private final BroadcastReceiver lock=new BroadcastReceiver(){
        public void onReceive(Context c,Intent i){releaseAll();if(liveSurface!=null)exit.run();}
    };

    RustStyleInputView(Activity activity,BridgeLink link,Runnable exit) {
        super(activity);
        this.a=activity; this.link=link; this.exit=exit;
        setOrientation(VERTICAL);
        setBackgroundColor(Style.BASE);
        prefs=a.getSharedPreferences("pcControls",Context.MODE_PRIVATE);
        mouseX=prefs.getFloat("x",.9f);mouseY=prefs.getFloat("y",.45f);
        mouseScale=prefs.getFloat("scale",1);
        twoScroll=prefs.getBoolean("scroll",true);
        virtual=prefs.getBoolean("virtual",false);
        pad=new FrameLayout(a);
        pad.setBackgroundColor(0xff000000);
        pad.setMotionEventSplittingEnabled(true);
        addView(pad,new LayoutParams(-1,0,1));
        pad.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->placeMouse());
        editor=new EditText(a);
        editor.setSingleLine(); editor.setHint("Texto · Enter para enviar");
        editor.setImeOptions(EditorInfo.IME_ACTION_SEND|EditorInfo.IME_FLAG_NO_EXTRACT_UI|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        editor.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.setFilters(new InputFilter[]{new InputFilter.LengthFilter(512)});
        editor.setSaveEnabled(false);
        editor.setOnEditorActionListener((v,id,e)->{
            if(e==null || e.getAction()==KeyEvent.ACTION_DOWN) commit();
            return true;
        });
        clips=column();settings=column();options=column();
        addView(options);
        LinearLayout actions=line(clips);
        key(actions,"Enviar al PC",()->clipboard(false));
        key(actions,"Traer del PC",()->link.send("clipboard.read"));
        key(actions,"Pegar",()->clipboard(true));
        for(int i=0;i<3;i++)actions.getChildAt(i).setEnabled(link.supportsClipboard());
        LinearLayout tuning=line(settings);
        key(tuning,"Sensibilidad",()->sensitivity=1);
        seek(tuning,175,75,v->sensitivity=(v+25)/100f);
        diagnostic=new TextView(a);
        diagnostic.setTextColor(Style.ACCENT);
        diagnostic.setTextSize(11);
        diagnostic.setGravity(Gravity.CENTER);
        diagnostic.setBackground(Style.panel(a,Style.SELECTED,Style.DIVIDER,16));
        diagnostic.setVisibility(GONE);
        key(tuning,"Diagnóstico",()->{
            measuring=false;toggle(diagnostic);
            if(diagnostic.getVisibility()==VISIBLE) {
                diagnostic.setText("Midiendo 50 respuestas WSS…");
                samples.clear(); measuring=true; post(ping);
            }
        });
        settings.setVisibility(GONE); clips.setVisibility(GONE);
        addView(diagnostic);
        bottom=column();addView(bottom);
        LinearLayout top=line(bottom);
        for(String name:new String[]{"Ctrl","Alt","Shift","Win"})
            modifiers.put(name,key(top,name,()->modifier(name)));
        functions=column();media=column();extra=column();
        fn=key(top,"Fn",this::switchFn);
        pin=key(top,"Pin",this::pin);
        fold=key(top,"...",this::fold);
        bottom.addView(extra);
        for(String row:new String[]{"Esc Tab Inicio End Ins Del PgUp PgDn PrtScr","ScrollLock Pause Menu Enter","< ^ v > Ctrl+C Ctrl+V Ctrl+S"}) {
            LinearLayout keys=line(extra);
            for(String k:row.split(" "))key(keys,k,()->stroke(k));
        }
        HorizontalScrollView fnScroll=new HorizontalScrollView(a);
        fnScroll.setFillViewport(true);
        LinearLayout fnKeys=new LinearLayout(a);
        for(int i=1;i<=12;i++){
            String k="F"+i;
            key(fnKeys,k,()->remote(k)).setLayoutParams(new LayoutParams(dp(40),dp(38),1));
        }
        fnScroll.addView(fnKeys);
        functions.addView(fnScroll);
        LinearLayout play=line(media);
        for(String k:new String[]{"Prev","PlayPause","Next","Mute","Vol-","Vol+"})key(play,k,()->remote(k));
        bottom.addView(functions);bottom.addView(media);
        functions.setVisibility(GONE);media.setVisibility(GONE);
        extra.setVisibility(GONE);bottom.setVisibility(GONE);
        typing=line(this);
        typing.addView(editor,new LayoutParams(0,-2,4));
        key(typing,"⌫",()->{
            if(editor.length()==0)stroke("Backspace");
            else editor.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DEL));
        });
        key(typing,"Enviar",this::commit);
        typing.setVisibility(GONE);
        LinearLayout menu=line(options);
        key(menu,"Portapapeles",()->{toggle(clips);settings.setVisibility(GONE);});
        key(menu,"Opciones de ratón",()->{toggle(settings);clips.setVisibility(GONE);});
        options.addView(clips);options.addView(settings);
        CheckBox scroll=new CheckBox(a);
        scroll.setText("2 dedos: rueda · desmarca para mover la imagen");
        scroll.setTextColor(Style.TEXT);scroll.setChecked(twoScroll);
        scroll.setOnCheckedChangeListener((v,on)->{twoScroll=on;prefs.edit().putBoolean("scroll",on).apply();});
        settings.addView(scroll);
        LinearLayout scale=line(options);
        key(scale,"Escala ratón",()->scaleBar.setProgress(65));
        seek(scale,265,Math.round(mouseScale*100)-35,v->{
            mouseScale=(35+v)/100f;placeMouse();saveMouse();
        });
        scaleBar=(SeekBar)scale.getChildAt(1);
        key(scale,"⇆",()->{mouseX=mouseX>.5f?0:1;placeMouse();saveMouse();}).setContentDescription("Cambiar lado");
        options.setVisibility(GONE);
        LinearLayout bar=line(this);
        LinearLayout icons=new LinearLayout(a);
        bar.addView(icons,new LayoutParams(0,-2,1));
        icon(icons,"×","Cerrar",exit);
        icon(icons,"▣","Monitor y zoom",()->{
            if(quality!=null)quality.run();
            else {exit.run();link.viewer(true);}
        });
        icon(icons,"⌨","Teclado",()->{
            options.setVisibility(GONE);toggle(bottom);keyboard();
            if(bottom.getVisibility()==GONE)releaseAll();
        });
        modeKey=icon(icons,"↖","Modo ratón",()->mode(!tactile));
        mouseKey=icon(icons,"🖱︎","Ratón virtual",this::toggleMouse);
        icon(icons,"☰","Menú",()->{
            if(typing.getVisibility()==VISIBLE)keyboard();
            bottom.setVisibility(GONE);toggle(options);
        });
        Button chevron=icon(bar,"›","Plegar o desplegar",()->{});
        chevron.setLayoutParams(new LayoutParams(dp(44),dp(46)));
        chevron.setOnClickListener(v->{
            if(typing.getVisibility()==VISIBLE)keyboard();
            options.setVisibility(GONE);bottom.setVisibility(GONE);
            toggle(icons);releaseAll();
            boolean open=icons.getVisibility()==VISIBLE;
            chevron.setText(open?"›":"‹");
            bar.setGravity(Gravity.RIGHT);
        });
        mode(prefs.getBoolean("direct",false));
    }
    private Button icon(LinearLayout row,String glyph,String label,Runnable action){
        Button b=key(row,glyph,action);
        b.setContentDescription(label);b.setTooltipText(label);
        b.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
        b.setTextSize(23);b.getLayoutParams().height=dp(46);
        return b;
    }

    private int dp(int n){return Style.dp(a,n);}
    private LinearLayout column(){LinearLayout v=new LinearLayout(a);v.setOrientation(VERTICAL);return v;}
    private LinearLayout line(LinearLayout parent){
        LinearLayout row=new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(row,new LayoutParams(-1,-2));
        return row;
    }
    private void paint(Button b,boolean on){
        b.setTextColor(on?Style.BASE:Style.TEXT);
        b.setBackground(Style.panel(a,on?Style.ACCENT:Style.SURFACE,Style.BASE,6));
    }
    private Button key(LinearLayout row,String text,Runnable click){
        Button b=new Button(a);
        b.setText(text);b.setAllCaps(false);b.setSingleLine();
        b.setMinWidth(0);b.setMinimumWidth(0);b.setPadding(1,0,1,0);
        b.setAutoSizeTextTypeUniformWithConfiguration(8,text.length()==1?18:12,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        b.setOnClickListener(v->click.run());
        paint(b,false);
        row.addView(b,new LayoutParams(0,dp(38),1));
        return b;
    }
    private void seek(LinearLayout row,int max,int progress,java.util.function.IntConsumer change){
        SeekBar s=new SeekBar(a);s.setMax(max);s.setProgress(progress);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int v,boolean user){change.accept(v);}
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
        });
        row.addView(s,new LayoutParams(0,dp(40),2));
    }
    private void toggle(View v){v.setVisibility(v.getVisibility()==VISIBLE?GONE:VISIBLE);}
    private void fold(){toggle(extra);paint(fold,extra.getVisibility()==VISIBLE);}
    private void switchFn(){
        if(functions.getVisibility()==VISIBLE){functions.setVisibility(GONE);media.setVisibility(VISIBLE);}
        else {functions.setVisibility(VISIBLE);media.setVisibility(GONE);}
        paint(fn,true);
    }
    private void remote(String code){
        link.send("remote.key","key",code);
        functions.setVisibility(GONE);media.setVisibility(GONE);paint(fn,false);
        consume();
    }
    private void modifier(String name){
        boolean down=held.add(name);
        if(!down)held.remove(name);
        link.send(down?"keyboard.down":"keyboard.up","code",name);
        paint(modifiers.get(name),down);
    }
    private void pin(){
        pinned=!pinned;paint(pin,pinned);link.send("keyboard.pin","pinned",pinned);
        if(!pinned)consume();
    }
    private void consume(){
        if(!pinned)for(String m:new ArrayList<>(held))modifier(m);
    }
    private void stroke(String label){
        boolean chord=label.startsWith("Ctrl+");
        boolean temporary=chord&&!held.contains("Ctrl");
        if(temporary)link.send("keyboard.down","code","Ctrl");
        String code=chord?label.substring(5):label;
        link.send("keyboard.down","code",code);
        link.send("keyboard.up","code",code);
        if(temporary)link.send("keyboard.up","code","Ctrl");
        consume();
    }
    private void keyboard(){
        
        InputMethodManager ime=a.getSystemService(InputMethodManager.class);
        toggle(typing);
        if(typing.getVisibility()==VISIBLE){
            editor.requestFocus();
            editor.post(()->ime.showSoftInput(editor,InputMethodManager.SHOW_IMPLICIT));
        }else {ime.hideSoftInputFromWindow(getWindowToken(),0);}
    }
    private void commit(){
        String text=editor.getText().toString();
        if(text.isEmpty())stroke("Enter");
        else if(!held.isEmpty() && text.matches("[A-Za-z0-9]"))stroke(text.toUpperCase(Locale.ROOT));
        else {link.send("keyboard.text","text",text);consume();}
        editor.setText("");
    }
    private void note(String msg){Toast.makeText(a,msg,Toast.LENGTH_SHORT).show();}
    void openClipboard(){
        options.setVisibility(VISIBLE);
        clips.setVisibility(VISIBLE);
    }
    private void clipboard(boolean paste){
        if(paste){stroke("Ctrl+V");return;}
        ClipData c=a.getSystemService(ClipboardManager.class).getPrimaryClip();
        CharSequence value=c==null||c.getItemCount()==0?null:c.getItemAt(0).getText();
        if(value==null||value.length()==0||value.length()>512){note("Selecciona texto de 1 a 512 caracteres");return;}
        link.send("clipboard.write","text",value.toString());
    }
    void ack(String type,boolean error,String text,double elapsed){
        // BridgeLink invalidates queued events on releaseAll. Let button.up
        // reach Windows first, and don't release a second finger or pinned keys.
        if(type.equals("pointer.button") && pendingButtons>0 && --pendingButtons==0
                && !physicalLeft && !rightHeld && held.isEmpty() && !pinned && !error)
            link.send("input.releaseAll");
        if(error){releaseAll();note("Windows no pudo completar la acción");return;}
        if(type.equals("clipboard.read") && hasWindowFocus()){
            if(text.isEmpty())note("No hay texto");
            else {a.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("PC",text));note("Copiado al móvil");}
        }
        if(type.equals("clipboard.write"))note("Copiado al PC");
        if(measuring && type.equals("probe")){
            samples.add(elapsed);
            if(samples.size()<50){postDelayed(ping,50);return;}
            Collections.sort(samples);measuring=false;
            diagnostic.setText(String.format(Locale.US,"WSS + Win32 n=50 · mediana %.1f ms · p95 %.1f ms",
                (samples.get(24)+samples.get(25))/2,samples.get(47)));
        } else if(!measuring && diagnostic.getVisibility()==VISIBLE)
            diagnostic.setText("JSON v1 · "+type+" · "+Math.round(elapsed)+" ms");
    }

    private void mode(boolean direct){
        tactile=direct;
        prefs.edit().putBoolean("direct",direct).apply();
        modeKey.setText(direct?"☝︎":"↖");
        modeKey.setContentDescription(direct?"Modo táctil":"Modo ratón");
        modeKey.setTooltipText(modeKey.getContentDescription());
        paint(modeKey,direct);overlay();
    }
    private void toggleMouse(){
        virtual=!virtual;prefs.edit().putBoolean("virtual",virtual).apply();overlay();
    }
    private void overlay(){
        if(pad.getChildCount()>0)releaseAll();
        pad.removeAllViews();mouseBody=null;wheels.clear();
        paint(mouseKey,virtual);
        View surface=liveSurface==null?new View(a):liveSurface;
        surface.setContentDescription(liveSurface==null?"Control del PC":"Pantalla del PC");
        surface.setOnTouchListener((v,e)->gesture(e));
        pad.addView(surface,new FrameLayout.LayoutParams(-1,-1));
        if(!tactile){addFloatingButton(true);addFloatingButton(false);}
        if(virtual)addMouse();
        dragging=new TextView(a);
        dragging.setText("Arrastrando");dragging.setTextColor(Style.ACCENT);
        dragging.setPadding(dp(10),dp(4),dp(10),dp(4));
        dragging.setBackground(Style.panel(a,Style.SELECTED,Style.DIVIDER,12));
        dragging.setVisibility(GONE);
        pad.addView(dragging,new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL));
        dial=new Dial();
        pad.addView(dial,new FrameLayout.LayoutParams(-1,-1));
    }

    // Coordinates are local to pad, excluding the video's letterbox bars.
    void setVideoArea(RectF bounds){
        if(bounds==null || bounds.isEmpty())videoArea.setEmpty();
        else videoArea.set(bounds);
    }

    private void bindButton(Button b,boolean left){
        b.setContentDescription(left?"Izquierdo":"Derecho");
        b.setOnTouchListener(new OnTouchListener(){
            int generation=-1;
            public boolean onTouch(View v,MotionEvent e){
                int action=e.getActionMasked();
                boolean down=action==MotionEvent.ACTION_DOWN;
                if(down)generation=gestureGeneration;
                if(generation!=gestureGeneration)return true;
                if(action==MotionEvent.ACTION_CANCEL){releaseAll();return true;}
                if(down || action==MotionEvent.ACTION_UP){
                    if(left){virtualLeft=down;syncLeft();}
                    else {rightHeld=down;button("right",down);}
                }
                return true;
            }
        });
    }

    private void addFloatingButton(boolean left){
        LinearLayout box=column();
        box.setAlpha(.91f);
        box.setBackground(Style.panel(a,Style.ELEVATED,Style.SECONDARY,18));
        TextView grip=new TextView(a);
        grip.setText(":::");grip.setGravity(Gravity.CENTER);grip.setTextColor(Style.SECONDARY);
        grip.setContentDescription(left?"Reubicar Izq":"Reubicar Der");
        grip.setOnTouchListener(new MouseDrag(box,false));
        box.addView(grip,new LayoutParams(-1,dp(26)));
        Button b=key(line(box),left?"Izq":"Der",()->{});
        b.getLayoutParams().height=dp(56);
        b.setBackground(Style.panel(a,Style.ELEVATED,Style.SECONDARY,18));
        b.setTextColor(Style.ACCENT);
        bindButton(b,left);
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(dp(88),-2,
            Gravity.BOTTOM|(left?Gravity.LEFT:Gravity.RIGHT));
        lp.setMargins(dp(18),0,dp(18),dp(16));
        pad.addView(box,lp);
        box.addOnLayoutChangeListener((v,l,t,r,bottom,ol,ot,or,ob)->contain(v,v.getX(),v.getY()));
    }

    private void addMouse(){
        LinearLayout body=new LinearLayout(a){
            boolean scaling;
            float initial,base;
            @Override public boolean dispatchTouchEvent(MotionEvent e){
                int action=e.getActionMasked();
                if(action==MotionEvent.ACTION_DOWN)scaling=false;
                if(action==MotionEvent.ACTION_POINTER_DOWN&&e.getPointerCount()==2){
                    MotionEvent cancel=MotionEvent.obtain(e);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);cancel.recycle();
                    scaling=true;base=mouseScale;initial=span(e)*getScaleX();
                }
                if(!scaling)return super.dispatchTouchEvent(e);
                if(action==MotionEvent.ACTION_MOVE&&e.getPointerCount()==2&&initial>0){
                    scaleBar.setProgress(Math.round(100*base*span(e)*getScaleX()/initial)-35);
                }
                return true;
            }
        };
        mouseBody=body;
        body.setOrientation(VERTICAL);
        body.setPivotX(0);body.setPivotY(0);
        body.setMotionEventSplittingEnabled(false);
        body.setBackground(Style.panel(a,Style.ELEVATED,Style.SECONDARY,30));
        body.setAlpha(.82f);body.setPadding(dp(4),dp(4),dp(4),dp(6));
        // The visible arrow tip is also the absolute pointer hotspot.
        View pointer=new View(a){
            final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
            final Path arrow=new Path();
            @Override protected void onDraw(Canvas canvas){
                arrow.reset();arrow.moveTo(0,0);arrow.lineTo(dp(5),dp(23));
                arrow.lineTo(dp(10),dp(16));arrow.lineTo(dp(16),dp(24));
                arrow.lineTo(dp(20),dp(21));arrow.lineTo(dp(14),dp(13));
                arrow.lineTo(dp(23),dp(12));arrow.close();
                ink.setColor(Style.ACCENT);canvas.drawPath(arrow,ink);
            }
        };
        pointer.setContentDescription("Cursor del ratón");
        LinearLayout cap=line(body);
        cap.addView(pointer,new LayoutParams(0,dp(32),1));
        Button close=key(cap,"×",()->post(this::toggleMouse));
        close.setContentDescription("Ocultar ratón");
        close.setLayoutParams(new LayoutParams(dp(34),dp(32)));
        LinearLayout buttons=line(body);
        buttons.setMotionEventSplittingEnabled(true);
        for(String name:new String[]{"left","wheel","right"}){
            if(name.equals("wheel")){buttons.addView(strip(),new LayoutParams(0,-2,1));continue;}
            boolean left=name.equals("left");
            Button b=key(buttons,left?"Izq":"Der",()->{});
            b.getLayoutParams().height=dp(84);
            bindButton(b,left);
        }
        TextView shell=new TextView(a);
        shell.setText("•  •  •");shell.setGravity(Gravity.CENTER);shell.setTextColor(Style.MUTED);
        shell.setContentDescription("Mover ratón y puntero");
        body.addView(shell,new LayoutParams(-1,dp(34)));
        pointer.setOnTouchListener(new MouseDrag(body,true));
        shell.setOnTouchListener(new MouseDrag(body,true));
        body.setOnTouchListener(new MouseDrag(body,true));
        Button grip=key(line(body),":::",()->{});
        grip.setContentDescription("Reubicar solo el ratón");
        grip.setOnTouchListener(new MouseDrag(body,false));
        pad.addView(body,new FrameLayout.LayoutParams(dp(138),dp(228)));
        body.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->placeMouse());
    }
    private void placeMouse(){
        View v=mouseBody;
        if(v==null||v.getWidth()==0||v.getHeight()==0)return;
        float scale=Math.min(mouseScale,Math.min(pad.getWidth()/(float)v.getWidth(),pad.getHeight()/(float)v.getHeight()));
        v.setScaleX(scale);v.setScaleY(scale);
        v.setX(mouseX*(pad.getWidth()-v.getWidth()*scale));
        v.setY(mouseY*(pad.getHeight()-v.getHeight()*scale));
    }
    private void saveMouse(){
        prefs.edit().putFloat("x",mouseX).putFloat("y",mouseY).putFloat("scale",mouseScale).apply();
    }
    private void contain(View body,float bx,float by){
        float w=pad.getWidth()-body.getWidth()*body.getScaleX();
        float h=pad.getHeight()-body.getHeight()*body.getScaleY();
        body.setX(Math.max(0,Math.min(w,bx)));
        body.setY(Math.max(0,Math.min(h,by)));
        if(body==mouseBody){
            if(w>1)mouseX=body.getX()/w;
            if(h>1)mouseY=body.getY()/h;
        }
    }
    private final class MouseDrag implements OnTouchListener {
        final View body;
        final boolean send;
        float lastX,lastY;
        int generation=-1;
        MouseDrag(View body,boolean send){this.body=body;this.send=send;}
        public boolean onTouch(View v,MotionEvent e){
            int action=e.getActionMasked();
            float rx=e.getRawX(),ry=e.getRawY();
            if(action==MotionEvent.ACTION_DOWN)generation=gestureGeneration;
            else if(generation==gestureGeneration && (action==MotionEvent.ACTION_MOVE || action==MotionEvent.ACTION_UP)){
                // Clamp only the drawing. Raw finger travel remains independent of it.
                float mx=rx-lastX,my=ry-lastY;
                contain(body,body.getX()+mx,body.getY()+my);
                if(action==MotionEvent.ACTION_UP&&body==mouseBody)saveMouse();
                if(send){
                    if(videoArea.isEmpty()){
                        relativeMove(mx,my);
                    }else{
                        if(!absolute)flush();
                        absolute=true;
                        float u=(body.getX()+body.getPaddingLeft()*body.getScaleX()-videoArea.left)/videoArea.width();
                        float vPos=(body.getY()+body.getPaddingTop()*body.getScaleY()-videoArea.top)/videoArea.height();
                        // Existing Bridge wire format is the Win32 normalized integer range.
                        dx=Math.max(0f,Math.min(1f,u))*65535f;
                        dy=Math.max(0f,Math.min(1f,vPos))*65535f;
                    }
                    if(action==MotionEvent.ACTION_UP)flush();
                    else if(!scheduled){scheduled=true;postDelayed(flushTask,12);}
                }
            }
            lastX=rx;lastY=ry;
            return true;
        }
    }

    private final class Dial extends View {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        float cx,cy,radius;
        int point;
        WheelControl owner;
        Dial(){super(a);setVisibility(GONE);}
        void open(WheelControl control,float x,float y){
            owner=control;
            radius=Math.min(dp(62),Math.min(pad.getWidth(),pad.getHeight())/2f-dp(10));
            if(radius<dp(20))radius=dp(20);
            float inset=radius+dp(9);
            cx=Math.max(inset,Math.min(pad.getWidth()-inset,x));
            cy=Math.max(inset,Math.min(pad.getHeight()-inset,y));
            point=-1;setVisibility(VISIBLE);invalidate();
        }
        @Override protected void onDraw(Canvas c){
            paint.setColor(Style.BASE);paint.setAlpha(210);
            c.drawCircle(cx,cy,radius+dp(8),paint);
            for(int i=0;i<12;i++){
                double angle=i*Math.PI/6;
                paint.setColor(i==point?Style.ACCENT:Style.SECONDARY);
                c.drawCircle(cx+radius*(float)Math.sin(angle),cy-radius*(float)Math.cos(angle),dp(i==point?6:3),paint);
            }
        }
    }

    private LinearLayout strip(){
        LinearLayout strip=column();
        for(int direction:new int[]{1,0,-1}){
            Button b=key(line(strip),direction==1?"^":direction==0?"≡":"v",()->{});
            WheelControl control=new WheelControl(direction,b);
            wheels.add(control);b.setOnTouchListener(control);
        }
        return strip;
    }
    private final class WheelControl implements OnTouchListener,Runnable {
        final int direction;
        final Button button;
        final DialSteps steps=new DialSteps();
        final int[] loc=new int[2];
        float startX,startY,previous;
        boolean active,sliding;
        WheelControl(int direction,Button button){this.direction=direction;this.button=button;}
        public void run(){
            if(!active || sliding)return;
            if(direction!=0){scroll(direction);postDelayed(this,100);return;}
            if(dial.owner!=null)return;
            button.getLocationOnScreen(loc);
            int cx=loc[0]+button.getWidth()/2,cy=loc[1]+button.getHeight()/2;
            pad.getLocationOnScreen(loc);
            dial.open(this,cx-loc[0],cy-loc[1]);steps.reset();
            button.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        }
        void stop(){
            active=false;removeCallbacks(this);
            if(dial!=null && dial.owner==this){dial.owner=null;dial.setVisibility(GONE);}
        }
        public boolean onTouch(View v,MotionEvent e){
            float rx=e.getRawX(),ry=e.getRawY();
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    active=true;sliding=false;startX=rx;previous=startY=ry;
                    if(direction!=0)scroll(direction);
                    postDelayed(this,direction==0?400:300);break;
                case MotionEvent.ACTION_MOVE:
                    if(!active)break;
                    if(dial.owner==this){
                        pad.getLocationOnScreen(loc);
                        for(int i=0;i<e.getHistorySize();i++)
                            rotate(rx+e.getHistoricalX(i)-e.getX(),ry+e.getHistoricalY(i)-e.getY());
                        rotate(rx,ry);
                    }else{
                        if(!sliding && Math.hypot(rx-startX,ry-startY)>ViewConfiguration.get(a).getScaledTouchSlop()){
                            sliding=true;removeCallbacks(this);
                        }
                        if(sliding){
                            int ticks=(int)((previous-ry)/dp(12));
                            if(ticks!=0){scroll(ticks);previous-=ticks*dp(12);}
                        }
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    if(active && !sliding && direction==0 && dial.owner!=this)buttonClick("middle");
                    stop();break;
                case MotionEvent.ACTION_CANCEL:stop();break;
            }
            return true;
        }
        void rotate(float rx,float ry){
            float mx=rx-loc[0]-dial.cx,my=ry-loc[1]-dial.cy;
            if(Math.hypot(mx,my)<dial.radius*.4){steps.reset();return;}
            double angle=Math.atan2(mx,-my);
            dial.point=((int)Math.round(angle/DialSteps.STEP)+12)%12;
            dial.invalidate();
            int ticks=steps.update(angle);
            if(ticks!=0){
                link.send("pointer.scroll","dy",ticks,"fine",true);
                button.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
        }
    }
    private void syncLeft(){
        boolean down=virtualLeft||drag;
        if(physicalLeft!=down){button("left",down);physicalLeft=down;}
        if(dragging!=null)dragging.setVisibility(down?VISIBLE:GONE);
    }

    private void button(String name,boolean down){flush();pendingButtons++;link.send("pointer.button","button",name,"down",down);}
    private void buttonClick(String name){button(name,true);button(name,false);}
    private void scroll(int amount){link.send("pointer.scroll","dy",amount);}
    private void flush(){
        removeCallbacks(flushTask);scheduled=false;
        if(absolute){
            if(liveMonitor!=null)link.send("pointer.move","absolute",true,"x",Math.round(dx),"y",Math.round(dy),"monitor",liveMonitor);
            else link.send("pointer.move","absolute",true,"x",Math.round(dx),"y",Math.round(dy));
            dx=dy=0;absolute=false;
        } else {
            int ix=Math.round(dx),iy=Math.round(dy);
            if(ix!=0 || iy!=0)link.send("pointer.move","dx",ix,"dy",iy);
            dx-=ix;dy-=iy;
        }
    }
    private void relativeMove(float mx,float my){
        if(absolute)flush();
        dx+=mx*sensitivity;dy+=my*sensitivity;
    }
    private boolean direct(){return tactile&&liveSurface!=null&&!videoArea.isEmpty();}
    private void point(float nx,float ny){
        if(!absolute)flush();
        absolute=true;
        dx=Math.max(0,Math.min(1,(nx-videoArea.left)/videoArea.width()))*65535;
        dy=Math.max(0,Math.min(1,(ny-videoArea.top)/videoArea.height()))*65535;
    }
    private void move(float nx,float ny){
        if(direct())point(nx,ny);else relativeMove(nx-x,ny-y);
        if(!scheduled){scheduled=true;postDelayed(flushTask,12);}
    }
    private int padGeneration;
    private float distance,focusX,focusY;
    private boolean zooming,outside;
    private float span(MotionEvent e){
        return (float)Math.hypot(e.getX(1)-e.getX(),e.getY(1)-e.getY());
    }
    private void pair(MotionEvent e){
        float cx=(e.getX()+e.getX(1))/2,cy=(e.getY()+e.getY(1))/2;
        float next=span(e);
        if(!zooming&&liveSurface!=null&&Math.abs(next-distance)>dp(9))zooming=true;
        if(zooming||(!twoScroll&&liveSurface!=null)||e.getPointerCount()>2&&liveSurface!=null){
            transform.change(focusX,focusY,cx,cy,zooming?next/Math.max(1,distance):1);
            updateArea();liveSurface.invalidate();distance=next;
        }else{
            wheel+=(focusY-cy)/dp(16);
            int amount=(int)wheel;
            if(amount!=0){scroll(amount);wheel-=amount;}
        }
        focusX=cx;focusY=cy;
    }
    private boolean gesture(MotionEvent e){
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN)padGeneration=gestureGeneration;
        if(padGeneration!=gestureGeneration)return true;
        float nx=e.getX(),ny=e.getY();
        switch(e.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                outside=tactile&&liveSurface!=null&&!videoArea.contains(nx,ny);
                startX=x=nx;startY=y=ny;
                moved=multi=false;wheel=0;break;
            case MotionEvent.ACTION_POINTER_DOWN:
                multi=true;lastTap=0;wheel=0;
                drag=false;syncLeft();
                zooming=false;distance=span(e);
                focusX=(nx+e.getX(1))/2;focusY=(ny+e.getY(1))/2;
                break;
            case MotionEvent.ACTION_POINTER_UP:
                distance=-1;
                break;
            case MotionEvent.ACTION_MOVE:
                if(multi){
                    if(e.getPointerCount()>=2&&distance>=0)pair(e);
                }else if(!outside&&(moved||Math.hypot(nx-startX,ny-startY)>dp(3))){
                    if(!moved){x=startX;y=startY;if(direct()){point(x,y);flush();}}
                    if(!moved && !virtualLeft && lastTap>0 &&
                       e.getDownTime()-lastTap<ViewConfiguration.getDoubleTapTimeout() &&
                       Math.hypot(startX-tapX,startY-tapY)<=ViewConfiguration.get(a).getScaledDoubleTapSlop()){
                        drag=true;syncLeft();
                    }
                    moved=true;move(nx,ny);
                }
                x=nx;y=ny;break;
            case MotionEvent.ACTION_UP:
                if(outside){lastTap=0;break;}
                if(!multi&&!moved&&direct())point(nx,ny);
                if(!multi&&(moved||Math.hypot(nx-startX,ny-startY)>dp(3))){
                    if(!moved){x=startX;y=startY;}
                    move(nx,ny);moved=true;
                }
                flush();lastTap=0;
                if(drag){drag=false;syncLeft();}
                else if(!moved&&!multi&&!virtualLeft){
                    boolean right=e.getEventTime()-e.getDownTime()>=ViewConfiguration.getLongPressTimeout();
                    buttonClick(right?"right":"left");
                    if(!right){lastTap=e.getEventTime();tapX=nx;tapY=ny;}
                }
                drag=false;break;
            case MotionEvent.ACTION_CANCEL: releaseAll();break;
        }
        return true;
    }
    void lost(){releaseAll();note("Se perdió la conexión con el PC");exit.run();}
    private void releaseAll(){
        gestureGeneration++;
        pendingButtons=0;rightHeld=false;
        for(WheelControl control:wheels)control.stop();
        virtualLeft=physicalLeft=false;
        if(dragging!=null)dragging.setVisibility(GONE);
        removeCallbacks(flushTask);removeCallbacks(ping);
        dx=dy=0;scheduled=absolute=measuring=drag=pinned=false;lastTap=0;
        held.clear();paint(pin,false);
        for(Button b:modifiers.values())paint(b,false);
        if(isAttachedToWindow())link.send("input.releaseAll");
    }
    @Override protected void onAttachedToWindow(){
        super.onAttachedToWindow();link.attach(this);
        IntentFilter filter=new IntentFilter(Intent.ACTION_SCREEN_OFF);
        if(android.os.Build.VERSION.SDK_INT>=33)a.registerReceiver(lock,filter,Context.RECEIVER_NOT_EXPORTED);
        else a.registerReceiver(lock,filter);
    }
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(!focus)releaseAll();
    }
    @Override protected void onDetachedFromWindow(){
        releaseAll();link.detach(this);a.unregisterReceiver(lock);super.onDetachedFromWindow();
    }
}

// Clockwise-positive angles from twelve o'clock; Windows scroll-down is negative.
final class DialSteps {
    static final double STEP=Math.PI/6;
    private double previous=Double.NaN,carry;
    void reset(){previous=Double.NaN;carry=0;}
    int update(double angle){
        if(Double.isNaN(previous)){previous=angle;return 0;}
        double delta=angle-previous;
        previous=angle;
        carry+=Math.atan2(Math.sin(delta),Math.cos(delta));
        int ticks=(int)((carry+Math.copySign(1e-10,carry))/STEP);
        carry-=ticks*STEP;
        return -ticks;
    }
}

