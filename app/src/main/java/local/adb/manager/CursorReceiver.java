package local.adb.manager;

import android.content.*;
import android.graphics.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;

public final class CursorReceiver extends BroadcastReceiver {
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static View cursor;
    private static WindowManager manager;
    private static final Runnable HIDE = () -> {
        if (cursor != null) {
            manager.removeViewImmediate(cursor);
            cursor = null;
        }
    };

    @Override public void onReceive(Context context, Intent intent) {
        if (!Settings.canDrawOverlays(context)) return;
        if (intent.getBooleanExtra("hide", false)) {
            UI.removeCallbacks(HIDE);
            HIDE.run();
            return;
        }
        manager = context.getSystemService(WindowManager.class);
        Context app = context.getApplicationContext();
        int size = Math.round(28 * app.getResources().getDisplayMetrics().density);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        Rect bounds;
        if (Build.VERSION.SDK_INT >= 30) {
            bounds = manager.getCurrentWindowMetrics().getBounds();
        } else {
            Point screen = new Point();
            manager.getDefaultDisplay().getRealSize(screen);
            bounds = new Rect(0, 0, screen.x, screen.y);
        }
        params.x = Math.max(0, Math.min(bounds.width() - size, intent.getIntExtra("x", 0)));
        params.y = Math.max(0, Math.min(bounds.height() - size, intent.getIntExtra("y", 0)));
        try {
            if (cursor == null) {
                View view = new View(app) {
                    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
                    @Override protected void onDraw(Canvas canvas) {
                        float s = getWidth();
                        Path arrow = new Path();
                        arrow.moveTo(s * .12f, s * .08f);
                        arrow.lineTo(s * .84f, s * .57f);
                        arrow.lineTo(s * .49f, s * .60f);
                        arrow.lineTo(s * .64f, s * .87f);
                        arrow.lineTo(s * .43f, s * .96f);
                        arrow.lineTo(s * .29f, s * .66f);
                        arrow.lineTo(s * .12f, s * .83f);
                        arrow.close();
                        paint.setColor(0xff09141e);
                        paint.setStrokeWidth(s * .10f);
                        paint.setStyle(Paint.Style.STROKE);
                        canvas.drawPath(arrow, paint);
                        paint.setColor(0xffa1ffe7);
                        paint.setStyle(Paint.Style.FILL);
                        canvas.drawPath(arrow, paint);
                    }
                };
                manager.addView(view, params);
                cursor = view;
            } else {
                manager.updateViewLayout(cursor, params);
            }
            UI.removeCallbacks(HIDE);
            UI.postDelayed(HIDE, 2200);
        } catch (SecurityException | WindowManager.BadTokenException error) {
            android.util.Log.w("ADBkikeCursor", "Superposición no disponible", error);
        }
    }
}

