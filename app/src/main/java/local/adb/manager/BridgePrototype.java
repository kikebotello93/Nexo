package local.adb.manager;

import android.app.*;
import android.content.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.util.*;

final class BridgePrototype {
    private final Activity activity;
    BridgePrototype(Activity activity){this.activity=activity;}

    Switch receiver(LinearLayout box,BridgeLink link){
        Switch receiver=new Switch(activity);
        receiver.setTextColor(Style.TEXT);
        receiver.setTypeface(Style.MEDIUM);
        receiver.setTextSize(14);
        receiver.setText("Permitir acceso desde PC");
        receiver.setShowText(false);
        receiver.setSplitTrack(false);
        receiver.setSwitchMinWidth(Style.dp(activity,48));
        receiver.setSwitchPadding(Style.dp(activity,12));
        android.graphics.drawable.GradientDrawable thumb=Style.panel(activity,Style.TEXT,0,20);
        thumb.setSize(Style.dp(activity,20),Style.dp(activity,20));
        receiver.setThumbDrawable(new android.graphics.drawable.InsetDrawable(thumb,Style.dp(activity,3)));
        android.graphics.drawable.StateListDrawable track=new android.graphics.drawable.StateListDrawable();
        for(boolean on:new boolean[]{true,false}){
            android.graphics.drawable.GradientDrawable shape=Style.panel(activity,on?Style.PRIMARY_BG:0xff41516a,0,20);
            shape.setSize(Style.dp(activity,48),Style.dp(activity,26));
            track.addState(on?new int[]{android.R.attr.state_checked}:new int[]{},shape);
        }
        receiver.setTrackDrawable(track);
        receiver.setThumbTintList(null);receiver.setTrackTintList(null);
        box.addView(receiver,-1,-2);
        receiver.setMinHeight(Style.dp(activity,52));
        receiver.setOnClickListener(v->{
            if(!receiver.isChecked()){PhoneReceiver.off(activity);return;}
            receiver.setChecked(false);
            if(!link.connected()){
                Toast.makeText(activity,"Conecta primero el PC vinculado",Toast.LENGTH_LONG).show();return;
            }
            if(!activity.getSystemService(NotificationManager.class).areNotificationsEnabled()){
                if(android.os.Build.VERSION.SDK_INT>=33 && activity.shouldShowRequestPermissionRationale("android.permission.POST_NOTIFICATIONS")==false)
                    activity.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},195);
                else activity.startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE,activity.getPackageName()));
                Toast.makeText(activity,"Permite notificaciones y vuelve a encender el receptor",Toast.LENGTH_LONG).show();return;
            }
            new AlertDialog.Builder(activity).setTitle("Permitir acceso a "+link.name())
                .setMessage("Podrá consultar información y leer, escribir o borrar archivos solo en "+PhoneReceiver.root(activity)+". No activa ADB.")
                .setNegativeButton("Cancelar",null).setPositiveButton("Encender",(d,i)->{
                    if(link.connected())activity.startForegroundService(new Intent(activity,PhoneReceiver.class));
                }).show();
        });
        return receiver;
    }
    void stats(){
        android.os.StatFs disk=new android.os.StatFs(android.os.Environment.getDataDirectory().getPath());
        ActivityManager.MemoryInfo memory=new ActivityManager.MemoryInfo();
        activity.getSystemService(ActivityManager.class).getMemoryInfo(memory);
        new AlertDialog.Builder(activity).setTitle(android.os.Build.MODEL)
            .setMessage("Android "+android.os.Build.VERSION.RELEASE+"\nRAM disponible · "+
                android.text.format.Formatter.formatFileSize(activity,memory.availMem)+
                "\nEspacio libre · "+android.text.format.Formatter.formatFileSize(activity,disk.getAvailableBytes())+
                "\nADB · "+PhoneReceiver.debug(activity)).setPositiveButton("Cerrar",null).show();
    }
    void developer(){
        try{activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));}
        catch(ActivityNotFoundException|SecurityException e){
            Toast.makeText(activity,"Ajustes no disponibles",Toast.LENGTH_SHORT).show();
        }
    }
    void input(BridgeLink link,boolean clipboard) {
        if(!link.ready()){
            Toast.makeText(activity,"Conecta un PC con Bridge 1.9.2",Toast.LENGTH_SHORT).show();
            return;
        }
        Dialog dialog=new Dialog(activity,android.R.style.Theme_Material_NoActionBar);
        RustStyleInputView view=new RustStyleInputView(activity,link,dialog::dismiss);
        dialog.setContentView(view);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.show();
        if(clipboard)view.openClipboard();
    }

}

