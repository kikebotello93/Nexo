package local.adb.manager;

import android.app.*;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Color;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.util.concurrent.*;

final class ShellTerminal {
    private static final int MAX_OUTPUT_CHARS = 100000;
    private final Activity activity;
    private final AdbClient client;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    ShellTerminal(Activity activity, AdbClient client) {
        this.activity = activity;
        this.client = client;
    }

    private LinearLayout actionChip(String label, String iconName, boolean mono, int backgroundColor, Runnable action) {
        LinearLayout chip = new LinearLayout(activity);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setClickable(true);
        chip.setFocusable(true);
        int hPad = Style.dp(activity, 10);
        chip.setPadding(hPad, 0, hPad, 0);
        chip.setBackground(backgroundColor == Style.SURFACE
                ? Style.chipBackground(activity, 16)
                : Style.outlined(activity, 16, backgroundColor));

        if (iconName != null && !iconName.isEmpty()) {
            ImageView icon = new ImageView(activity);
            icon.setImageDrawable(Style.rawIcon(activity, iconName));
            icon.setImageTintList(Style.textColors(Style.SECONDARY, Style.ACCENT, Style.TEXT));
            icon.setDuplicateParentStateEnabled(true);
            LinearLayout.LayoutParams iconSize = new LinearLayout.LayoutParams(
                    Style.dp(activity, 14), Style.dp(activity, 14));
            iconSize.setMarginEnd(Style.dp(activity, 5));
            chip.addView(icon, iconSize);
        }

        TextView text = new TextView(activity);
        text.setText(label);
        text.setTextSize(11);
        text.setTypeface(mono ? Style.MONO : Style.MEDIUM);
        text.setTextColor(Style.textColors(mono ? Style.SECONDARY : Style.TEXT, Style.ACCENT, Style.TEXT));
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setIncludeFontPadding(false);
        text.setDuplicateParentStateEnabled(true);
        chip.addView(text);

        chip.setOnClickListener(view -> action.run());
        return chip;
    }

    private void addChip(LinearLayout row, View chip) {
        int m = Style.dp(activity, 4);
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(-2, Style.dp(activity, 32));
        bounds.setMargins(0, 0, m * 2, 0);
        row.addView(chip, bounds);
    }

    private void appendColored(TextView output, String content, int color) {
        if (content.isEmpty()) return;
        SpannableStringBuilder span = new SpannableStringBuilder(content);
        span.setSpan(new ForegroundColorSpan(color), 0, span.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        output.append(span);
    }

    private void trimBuffer(TextView output) {
        CharSequence current = output.getText();
        if (current.length() > MAX_OUTPUT_CHARS) {
            output.setText(current.subSequence(current.length() - MAX_OUTPUT_CHARS, current.length()),
                    TextView.BufferType.SPANNABLE);
        }
    }

    void open() {
        Main main = (Main) activity;
        LinearLayout page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Style.TERMINAL_BG);

        // Barra superior de atajos y acciones
        HorizontalScrollView toolbar = new HorizontalScrollView(activity);
        toolbar.setHorizontalScrollBarEnabled(false);
        toolbar.setBackgroundColor(Style.SURFACE);
        LinearLayout shortcuts = new LinearLayout(activity);
        shortcuts.setOrientation(LinearLayout.HORIZONTAL);
        shortcuts.setGravity(Gravity.CENTER_VERTICAL);
        shortcuts.setPadding(main.dpForUi(10), main.dpForUi(7), main.dpForUi(6), main.dpForUi(7));
        toolbar.addView(shortcuts, new FrameLayout.LayoutParams(-2, -1));
        page.addView(toolbar, new LinearLayout.LayoutParams(-1, main.dpForUi(46)));
        page.addView(Style.hDivider(activity));

        // Consola de salida
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Style.TERMINAL_BG);
        TextView output = new TextView(activity);
        output.setTypeface(Style.MONO);
        output.setTextSize(12);
        output.setTextColor(Style.TERMINAL_TEXT);
        output.setLineSpacing(main.dpForUi(2), 1f);
        output.setPadding(main.dpForUi(12), main.dpForUi(10), main.dpForUi(12), main.dpForUi(10));
        output.setTextIsSelectable(true);
        output.setText("", TextView.BufferType.SPANNABLE);
        appendColored(output, "Shell ADB · conectado\n", Style.ACCENT);
        appendColored(output, "Cada comando abre una sesión nueva (cd no persiste).\n", Style.MUTED);
        scroll.addView(output, new ScrollView.LayoutParams(-1, -2));
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        // Acciones rápidas
        addChip(shortcuts, actionChip("Limpiar", "clean", false, Style.SURFACE, () -> {
            output.setText("", TextView.BufferType.SPANNABLE);
            appendColored(output, "Historial limpiado.\n", Style.MUTED);
            main.notifyUi("Historial limpiado.", false);
        }));
        addChip(shortcuts, actionChip("Copiar", "copy", false, Style.SURFACE, () -> {
            CharSequence value = output.getText();
            if (value == null || value.toString().trim().isEmpty()) {
                main.notifyUi("No hay texto para copiar.", false);
                return;
            }
            ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("Historial ADB", value));
                main.notifyUi("Historial copiado al portapapeles.", false);
            }
        }));

        View sep = Style.vDivider(activity);
        LinearLayout.LayoutParams sepParams = new LinearLayout.LayoutParams(
                Math.max(1, Style.dp(activity, 1)), main.dpForUi(20));
        sepParams.setMarginEnd(main.dpForUi(8));
        shortcuts.addView(sep, sepParams);

        // Barra inferior de entrada
        page.addView(Style.hDivider(activity));
        LinearLayout input = new LinearLayout(activity);
        input.setOrientation(LinearLayout.HORIZONTAL);
        input.setGravity(Gravity.CENTER_VERTICAL);
        input.setBackgroundColor(Style.SURFACE);
        input.setPadding(main.dpForUi(10), main.dpForUi(8), main.dpForUi(10), main.dpForUi(8));

        LinearLayout field = new LinearLayout(activity);
        field.setOrientation(LinearLayout.HORIZONTAL);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setBackground(Style.inputField(activity, 8));

        TextView prompt = new TextView(activity);
        prompt.setTypeface(Style.MONO);
        prompt.setTextSize(13);
        prompt.setTextColor(Style.ACCENT);
        prompt.setText("$ ");
        prompt.setIncludeFontPadding(false);
        prompt.setPadding(main.dpForUi(10), 0, 0, 0);
        field.addView(prompt);

        EditText command = new EditText(activity);
        command.setSingleLine(true);
        command.setHint("Escribe un comando");
        command.setHintTextColor(Style.MUTED);
        command.setTextColor(Style.TEXT);
        command.setTypeface(Style.MONO);
        command.setTextSize(12);
        command.setIncludeFontPadding(false);
        command.setBackgroundColor(Color.TRANSPARENT);
        command.setPadding(0, 0, main.dpForUi(10), 0);
        command.setImeOptions(EditorInfo.IME_ACTION_SEND);
        field.addView(command, new LinearLayout.LayoutParams(0, -1, 1));
        input.addView(field, new LinearLayout.LayoutParams(0, main.dpForUi(40), 1));

        LinearLayout execute = Style.centeredAction(activity, "Enviar", "send", true, 8, 40, null);
        execute.setMinimumWidth(main.dpForUi(86));
        execute.setPadding(main.dpForUi(12), 0, main.dpForUi(12), 0);
        execute.setContentDescription("Enviar comando");
        LinearLayout.LayoutParams sendSize = new LinearLayout.LayoutParams(-2, main.dpForUi(40));
        sendSize.setMarginStart(main.dpForUi(8));
        input.addView(execute, sendSize);
        page.addView(input, new LinearLayout.LayoutParams(-1, -2));

        // Chips de comandos frecuentes
        for (String hint : new String[]{"getprop ro.product.model", "df -h", "ps -A", "uptime"}) {
            addChip(shortcuts, actionChip(hint, null, true, Style.ELEVATED, () -> {
                if (!execute.isEnabled()) return;
                command.setText(hint);
                execute.performClick();
            }));
        }

        command.setOnEditorActionListener((editor, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEND) return false;
            execute.performClick();
            return true;
        });

        execute.setOnClickListener(view -> {
            if (!execute.isEnabled()) return;
            String value = command.getText().toString().trim();
            if (value.isEmpty() || value.length() > 1500) return;
            execute.setEnabled(false);
            execute.setAlpha(0.55f);
            command.setText("");
            appendColored(output, "\n$ " + value + "\n", Style.ACCENT);
            trimBuffer(output);
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
            if (worker.isShutdown()) {
                execute.setEnabled(true);
                execute.setAlpha(1f);
                return;
            }
            worker.execute(() -> {
                String answer;
                boolean failed = false;
                try {
                    answer = client.shell(value, 30000);
                } catch (Exception error) {
                    failed = true;
                    answer = "Error: " + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
                }
                String response = answer;
                boolean isError = failed;
                activity.runOnUiThread(() -> {
                    if (!page.isAttachedToWindow()) return;
                    if (isError) {
                        appendColored(output, response + "\n", Style.DANGER);
                    } else if (response.isEmpty()) {
                        appendColored(output, "(sin salida)\n", Style.MUTED);
                    } else {
                        appendColored(output, response.endsWith("\n") ? response : response + "\n", Style.TERMINAL_TEXT);
                    }
                    trimBuffer(output);
                    execute.setEnabled(true);
                    execute.setAlpha(1f);
                    scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
                });
            });
        });

        main.mountTool(page, worker::shutdown);
        command.requestFocus();
    }
}
