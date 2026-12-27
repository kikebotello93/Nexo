package local.adb.manager;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.text.TextUtils;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class RemoteInput {
    private final Activity activity;
    private final AdbClient adb;
    private final int width, height;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private TextView status;
    private EditText text;
    private final AtomicBoolean cursorInFlight = new AtomicBoolean();
    private static final String CURSOR = "am broadcast -n local.adb.manager/.CursorReceiver";

    RemoteInput(Activity activity, AdbClient adb, int width, int height) {
        this.activity = activity;
        this.adb = adb;
        this.width = width;
        this.height = height;
    }

    private LinearLayout chipButton(String label, String iconName, boolean primary, Runnable action) {
        LinearLayout chip = new LinearLayout(activity);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER);
        chip.setClickable(true);
        chip.setFocusable(true);
        int hPad = Style.dp(activity, 10);
        chip.setPadding(hPad, 0, hPad, 0);
        chip.setBackground(primary ? Style.primaryButton(activity, 16) : Style.outlined(activity, 16, Style.ELEVATED));
        android.content.res.ColorStateList tint = primary
                ? Style.primaryText()
                : Style.textColors(Style.TEXT, Style.ACCENT, Style.TEXT);
        if (iconName != null && !iconName.isEmpty()) {
            ImageView icon = new ImageView(activity);
            icon.setImageDrawable(Style.rawIcon(activity, iconName));
            icon.setImageTintList(tint);
            icon.setDuplicateParentStateEnabled(true);
            LinearLayout.LayoutParams iconSize = new LinearLayout.LayoutParams(
                    Style.dp(activity, 14), Style.dp(activity, 14));
            if (label != null && !label.isEmpty()) iconSize.setMarginEnd(Style.dp(activity, 5));
            chip.addView(icon, iconSize);
        }
        if (label != null && !label.isEmpty()) {
            TextView tv = new TextView(activity);
            tv.setText(label);
            tv.setTextSize(11);
            tv.setTypeface(primary ? Style.SEMIBOLD : Style.MEDIUM);
            tv.setTextColor(tint);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setIncludeFontPadding(false);
            tv.setDuplicateParentStateEnabled(true);
            chip.addView(tv);
        }
        chip.setOnClickListener(view -> action.run());
        return chip;
    }

    private LinearLayout remoteKey(String label, String iconName, boolean primary, int radius,
                                   int hPadDp, int iconDp, float textSp, Runnable action) {
        LinearLayout key = new LinearLayout(activity);
        key.setOrientation(LinearLayout.HORIZONTAL);
        key.setGravity(Gravity.CENTER);
        key.setClickable(true);
        key.setFocusable(true);
        int hPad = Style.dp(activity, hPadDp);
        key.setPadding(hPad, 0, hPad, 0);
        key.setBackground(primary ? Style.primaryButton(activity, radius) : Style.outlined(activity, radius, Style.ELEVATED));
        android.content.res.ColorStateList tint = primary
                ? Style.primaryText()
                : Style.textColors(Style.TEXT, Style.ACCENT, Style.TEXT);
        if (iconName != null && !iconName.isEmpty()) {
            ImageView icon = new ImageView(activity);
            icon.setImageDrawable(Style.rawIcon(activity, iconName));
            icon.setImageTintList(tint);
            icon.setDuplicateParentStateEnabled(true);
            LinearLayout.LayoutParams iconSize = new LinearLayout.LayoutParams(
                    Style.dp(activity, iconDp), Style.dp(activity, iconDp));
            if (label != null && !label.isEmpty()) iconSize.setMarginEnd(Style.dp(activity, 4));
            key.addView(icon, iconSize);
        }
        if (label != null && !label.isEmpty()) {
            TextView tv = new TextView(activity);
            tv.setText(label);
            tv.setTextSize(textSp);
            tv.setTypeface(primary ? Style.SEMIBOLD : Style.MEDIUM);
            tv.setTextColor(tint);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setIncludeFontPadding(false);
            tv.setDuplicateParentStateEnabled(true);
            key.addView(tv);
        }
        key.setOnClickListener(view -> action.run());
        return key;
    }

    private View spacer() {
        return new View(activity);
    }

    void open() {
        Main main = (Main) activity;
        main.toolbarAction("down","Bajar volumen",()->send("input keyevent 25"));
        main.toolbarAction("up","Subir volumen",()->send("input keyevent 24"));
        boolean wide = activity.getResources().getConfiguration().screenWidthDp >= 600
                || (activity.getResources().getConfiguration().uiMode & 15) == 4;

        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(Style.BASE);

        // Barra superior de estado y accesos
        LinearLayout extra = new LinearLayout(activity);
        extra.setOrientation(LinearLayout.HORIZONTAL);
        extra.setGravity(Gravity.CENTER_VERTICAL);
        extra.setBackgroundColor(Style.SURFACE);
        extra.setPadding(main.dpForUi(12), 0, main.dpForUi(10), 0);

        status = new TextView(activity);
        status.setText("Panel táctil");
        status.setTextSize(12);
        status.setTypeface(Style.MEDIUM);
        status.setSingleLine(true);
        status.setEllipsize(TextUtils.TruncateAt.END);
        status.setTextColor(Style.SECONDARY);
        extra.addView(status, new LinearLayout.LayoutParams(0, -2, 1));

        LinearLayout apps = chipButton("Apps destino", "apps", false, main::openRemoteApps);
        apps.setContentDescription("Ver apps instaladas del destino");
        LinearLayout.LayoutParams appsParams = new LinearLayout.LayoutParams(-2, main.dpForUi(32));
        appsParams.setMarginStart(main.dpForUi(8));
        extra.addView(apps, appsParams);

        LinearLayout cursor = chipButton("Cursor", "cursor", false, () -> send(
                "am start -a android.settings.action.MANAGE_OVERLAY_PERMISSION -d package:local.adb.manager"));
        cursor.setContentDescription("Configurar cursor en el destino");
        LinearLayout.LayoutParams cursorParams = new LinearLayout.LayoutParams(-2, main.dpForUi(32));
        cursorParams.setMarginStart(main.dpForUi(6));
        extra.addView(cursor, cursorParams);

        panel.addView(extra, new LinearLayout.LayoutParams(-1, main.dpForUi(46)));
        panel.addView(Style.hDivider(activity));

        // Panel táctil
        FrameLayout padFrame = new FrameLayout(activity);
        padFrame.setBackground(Style.panel(activity, Style.SURFACE, Style.DIVIDER, 14));

        LinearLayout guideBox = new LinearLayout(activity);
        guideBox.setOrientation(LinearLayout.VERTICAL);
        guideBox.setGravity(Gravity.CENTER);
        guideBox.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        ImageView guideIcon = new ImageView(activity);
        guideIcon.setImageDrawable(Style.icon(activity, "cursor", Style.MUTED, 24));
        LinearLayout.LayoutParams guideIconParams = new LinearLayout.LayoutParams(main.dpForUi(24), main.dpForUi(24));
        guideIconParams.bottomMargin = main.dpForUi(6);
        guideBox.addView(guideIcon, guideIconParams);
        TextView guide = new TextView(activity);
        guide.setText("Toca para clic · Desliza para mover");
        guide.setTextColor(Style.MUTED);
        guide.setTextSize(12);
        guide.setTypeface(Style.UI);
        guide.setGravity(Gravity.CENTER);
        guideBox.addView(guide);
        padFrame.addView(guideBox, new FrameLayout.LayoutParams(-1, -1));

        View pad = new View(activity);
        pad.setContentDescription("Panel táctil del dispositivo conectado");
        pad.setBackgroundColor(Color.TRANSPARENT);
        padFrame.addView(pad, new FrameLayout.LayoutParams(-1, -1));

        pad.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;

            @Override public boolean onTouch(View view, MotionEvent event) {
                int vw = view.getWidth();
                int vh = view.getHeight();
                if (vw < 1 || vh < 1) return true;
                int x = Math.max(0, Math.min(width - 1, (int) (event.getX() * width / vw)));
                int y = Math.max(0, Math.min(height - 1, (int) (event.getY() * height / vh)));
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    padFrame.setBackground(Style.strokePanel(activity, Style.PANEL_ACTIVE_BG, Style.ACCENT, 1, 14));
                    startX = x;
                    startY = y;
                    moveCursor(x, y);
                } else if (action == MotionEvent.ACTION_MOVE) {
                    moveCursor(x, y);
                } else if (action == MotionEvent.ACTION_UP) {
                    padFrame.setBackground(Style.panel(activity, Style.SURFACE, Style.DIVIDER, 14));
                    moveCursor(x, y);
                    if (Math.abs(x - startX) + Math.abs(y - startY) < 24) {
                        view.performClick();
                        send("input mouse tap " + x + " " + y);
                    } else {
                        send("input touchscreen swipe " + startX + " " + startY + " " + x + " " + y + " 350");
                    }
                } else if (action == MotionEvent.ACTION_CANCEL) {
                    padFrame.setBackground(Style.panel(activity, Style.SURFACE, Style.DIVIDER, 14));
                }
                return true;
            }
        });

        // Controles D-pad en cruz (3x3)
        LinearLayout dpadCard = new LinearLayout(activity);
        dpadCard.setOrientation(LinearLayout.VERTICAL);
        dpadCard.setGravity(Gravity.CENTER);
        dpadCard.setBackground(Style.panel(activity, Style.SURFACE, Style.DIVIDER, 14));
        int dpadPad = main.dpForUi(8);
        dpadCard.setPadding(dpadPad, dpadPad, dpadPad, dpadPad);

        int cellW = main.dpForUi(wide ? 62 : 66);
        int cellH = main.dpForUi(wide ? 42 : 40);
        int gap = main.dpForUi(6);

        LinearLayout dpadRow1 = new LinearLayout(activity);
        dpadRow1.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams row1Params = new LinearLayout.LayoutParams(-2, cellH);
        row1Params.bottomMargin = gap;
        LinearLayout upBtn = remoteKey("", "up", false, 10, 0, 20, 11, () -> send("input keyevent 19"));
        upBtn.setContentDescription("Arriba");
        LinearLayout.LayoutParams centerCell = new LinearLayout.LayoutParams(cellW, cellH);
        centerCell.setMarginStart(gap);
        centerCell.setMarginEnd(gap);
        dpadRow1.addView(spacer(), new LinearLayout.LayoutParams(cellW, cellH));
        dpadRow1.addView(upBtn, centerCell);
        dpadRow1.addView(spacer(), new LinearLayout.LayoutParams(cellW, cellH));
        dpadCard.addView(dpadRow1, row1Params);

        LinearLayout dpadRow2 = new LinearLayout(activity);
        dpadRow2.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams row2Params = new LinearLayout.LayoutParams(-2, cellH);
        row2Params.bottomMargin = gap;
        LinearLayout leftBtn = remoteKey("", "left", false, 10, 0, 20, 11, () -> send("input keyevent 21"));
        leftBtn.setContentDescription("Izquierda");
        LinearLayout okBtn = remoteKey("OK", "", true, 12, 4, 16, 13, () -> send("input keyevent 23"));
        okBtn.setContentDescription("OK");
        LinearLayout rightBtn = remoteKey("", "right", false, 10, 0, 20, 11, () -> send("input keyevent 22"));
        rightBtn.setContentDescription("Derecha");
        LinearLayout.LayoutParams midCenterCell = new LinearLayout.LayoutParams(cellW, cellH);
        midCenterCell.setMarginStart(gap);
        midCenterCell.setMarginEnd(gap);
        dpadRow2.addView(leftBtn, new LinearLayout.LayoutParams(cellW, cellH));
        dpadRow2.addView(okBtn, midCenterCell);
        dpadRow2.addView(rightBtn, new LinearLayout.LayoutParams(cellW, cellH));
        dpadCard.addView(dpadRow2, row2Params);

        LinearLayout dpadRow3 = new LinearLayout(activity);
        dpadRow3.setGravity(Gravity.CENTER);
        LinearLayout downBtn = remoteKey("", "down", false, 10, 0, 20, 11, () -> send("input keyevent 20"));
        downBtn.setContentDescription("Abajo");
        LinearLayout.LayoutParams botCenterCell = new LinearLayout.LayoutParams(cellW, cellH);
        botCenterCell.setMarginStart(gap);
        botCenterCell.setMarginEnd(gap);
        dpadRow3.addView(spacer(), new LinearLayout.LayoutParams(cellW, cellH));
        dpadRow3.addView(downBtn, botCenterCell);
        dpadRow3.addView(spacer(), new LinearLayout.LayoutParams(cellW, cellH));
        dpadCard.addView(dpadRow3, new LinearLayout.LayoutParams(-2, cellH));

        // Botones de navegación (Atrás, Inicio, Enter, Borrar)
        LinearLayout navContainer = new LinearLayout(activity);
        if (wide) {
            navContainer.setOrientation(LinearLayout.VERTICAL);
            LinearLayout r1 = new LinearLayout(activity);
            LinearLayout r2 = new LinearLayout(activity);
            addNavButton(r1, "Atrás", "left", () -> send("input keyevent 4"));
            addNavButton(r1, "Inicio", "home", () -> send("input keyevent 3"));
            addNavButton(r2, "Enter", "enter", () -> send("input keyevent 66"));
            addNavButton(r2, "Borrar", "backspace", () -> send("input keyevent 67"));
            LinearLayout.LayoutParams navRow1 = new LinearLayout.LayoutParams(-1, main.dpForUi(40));
            navRow1.bottomMargin = main.dpForUi(6);
            navContainer.addView(r1, navRow1);
            navContainer.addView(r2, new LinearLayout.LayoutParams(-1, main.dpForUi(40)));
        } else {
            navContainer.setOrientation(LinearLayout.HORIZONTAL);
            addNavButton(navContainer, "Atrás", "left", () -> send("input keyevent 4"));
            addNavButton(navContainer, "Inicio", "home", () -> send("input keyevent 3"));
            addNavButton(navContainer, "Enter", "enter", () -> send("input keyevent 66"));
            addNavButton(navContainer, "Borrar", "backspace", () -> send("input keyevent 67"));
        }

        // Cuerpo principal adaptado a móvil / TV
        if (wide) {
            LinearLayout body = new LinearLayout(activity);
            body.setOrientation(LinearLayout.HORIZONTAL);
            body.setPadding(main.dpForUi(12), main.dpForUi(10), main.dpForUi(12), main.dpForUi(10));
            LinearLayout.LayoutParams padParams = new LinearLayout.LayoutParams(0, -1, 1);
            padParams.setMarginEnd(main.dpForUi(12));
            body.addView(padFrame, padParams);

            LinearLayout rightCol = new LinearLayout(activity);
            rightCol.setOrientation(LinearLayout.VERTICAL);
            rightCol.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams dpadParams = new LinearLayout.LayoutParams(-1, -2);
            dpadParams.bottomMargin = main.dpForUi(10);
            rightCol.addView(dpadCard, dpadParams);
            rightCol.addView(navContainer, new LinearLayout.LayoutParams(-1, -2));
            body.addView(rightCol, new LinearLayout.LayoutParams(main.dpForUi(244), -1));

            panel.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        } else {
            LinearLayout.LayoutParams padSize = new LinearLayout.LayoutParams(-1, 0, 1);
            padSize.setMargins(main.dpForUi(12), main.dpForUi(10), main.dpForUi(12), main.dpForUi(10));
            panel.addView(padFrame, padSize);

            LinearLayout.LayoutParams dpadParams = new LinearLayout.LayoutParams(-2, -2);
            dpadParams.gravity = Gravity.CENTER_HORIZONTAL;
            dpadParams.bottomMargin = main.dpForUi(8);
            panel.addView(dpadCard, dpadParams);

            LinearLayout.LayoutParams navParams = new LinearLayout.LayoutParams(-1, main.dpForUi(40));
            navParams.setMargins(main.dpForUi(9), 0, main.dpForUi(9), main.dpForUi(8));
            panel.addView(navContainer, navParams);
        }

        // Barra inferior de envío de texto
        panel.addView(Style.hDivider(activity));
        LinearLayout input = new LinearLayout(activity);
        input.setOrientation(LinearLayout.HORIZONTAL);
        input.setGravity(Gravity.CENTER_VERTICAL);
        input.setBackgroundColor(Style.SURFACE);
        input.setPadding(main.dpForUi(10), main.dpForUi(8), main.dpForUi(10), main.dpForUi(8));

        text = new EditText(activity);
        text.setSingleLine(true);
        text.setHint("Texto ASCII…");
        Style.styleEditText(activity, text, 8);
        text.setTypeface(Style.UI);
        text.setTextSize(12);
        text.setImeOptions(EditorInfo.IME_ACTION_SEND);
        text.setOnEditorActionListener((editor, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEND) return false;
            sendText(text.getText().toString());
            return true;
        });
        input.addView(text, new LinearLayout.LayoutParams(0, main.dpForUi(40), 1));

        LinearLayout sendBtn = remoteKey("Enviar", "send", true, 8, 10, 14, 11.5f,
                () -> sendText(text.getText().toString()));
        sendBtn.setContentDescription("Enviar texto");
        LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(-2, main.dpForUi(40));
        sendParams.setMarginStart(main.dpForUi(6));
        input.addView(sendBtn, sendParams);

        LinearLayout pasteBtn = remoteKey("Pegar", "paste", false, 8, 10, 14, 11.5f, () -> {
            ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
            ClipData clip = clipboard == null ? null : clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                setStatus("El portapapeles está vacío.", false);
            } else {
                sendText(clip.getItemAt(0).coerceToText(activity).toString());
            }
        });
        pasteBtn.setContentDescription("Pegar portapapeles al destino");
        LinearLayout.LayoutParams pasteParams = new LinearLayout.LayoutParams(-2, main.dpForUi(40));
        pasteParams.setMarginStart(main.dpForUi(6));
        input.addView(pasteBtn, pasteParams);

        panel.addView(input, new LinearLayout.LayoutParams(-1, -2));

        main.mountTool(panel, () -> {
            if (!worker.isShutdown()) {
                worker.execute(() -> {
                    try { adb.shell(CURSOR + " --ez hide true", 3000); } catch (Exception ignoredError) { }
                });
                worker.shutdown();
            }
        });
        okBtn.requestFocus();
    }

    private void addNavButton(LinearLayout row, String label, String icon, Runnable action) {
        LinearLayout btn = remoteKey(label, icon, false, 8, 5, 14, 10.5f, action);
        btn.setContentDescription(label);
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(0, -1, 1);
        int gap = Style.dp(activity, 3);
        bounds.setMargins(gap, 0, gap, 0);
        row.addView(btn, bounds);
    }

    private void setStatus(String message, boolean error) {
        if (status == null) return;
        status.setText(message);
        status.setTextColor(error ? Style.DANGER : Style.SECONDARY);
    }

    private void sendText(String value) {
        if (!value.matches("[\\x20-\\x7e]{1,500}") || value.contains("%s")) {
            setStatus("ADB admite aquí texto ASCII de hasta 500 caracteres.", true);
            return;
        }
        String escaped = value.replace(" ", "%s").replace("'", "'\\''");
        send("input text '" + escaped + "'");
    }

    private void moveCursor(int x, int y) {
        if (worker.isShutdown() || !cursorInFlight.compareAndSet(false, true)) return;
        worker.execute(() -> {
            try { adb.shell(CURSOR + " --ei x " + x + " --ei y " + y, 3000); }
            catch (Exception ignored) { }
            finally { cursorInFlight.set(false); }
        });
    }

    private void send(String command) {
        if (worker.isShutdown()) return;
        worker.execute(() -> {
            try {
                String result = adb.shell(command + "; echo __INPUT__$?", 8000);
                if (!result.endsWith("__INPUT__0")) throw new java.io.IOException("El destino rechazó el gesto o tecla.");
                activity.runOnUiThread(() -> {
                    if (status != null && status.isAttachedToWindow()) setStatus("Enviado al destino.", false);
                });
            } catch (Exception error) {
                activity.runOnUiThread(() -> {
                    if (status != null && status.isAttachedToWindow()) {
                        setStatus("No se pudo enviar: " + error.getMessage(), true);
                    }
                });
            }
        });
    }
}
