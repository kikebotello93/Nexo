package local.adb.manager;

import android.app.*;
import android.content.*;
import android.os.SystemClock;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.util.Locale;

final class InstallPanel {
    private final Activity activity;
    private final AlertDialog dialog;
    private final TextView phase, detail;
    private final ProgressBar progress;
    private long sent, last;
    private boolean finished;

    InstallPanel(Activity a, String destination) {
        activity = a;
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Style.dp(a, 20);
        box.setPadding(pad, pad, pad, pad);
        phase = new TextView(a);
        Style.heading(phase);
        phase.setTextSize(17);
        phase.setText("Preparando…");
        box.addView(phase);
        progress = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setMax(100);
        box.addView(progress, -1, Style.dp(a, 32));
        detail = new TextView(a);
        detail.setTextColor(Style.TEXT);
        detail.setTextSize(13);
        detail.setTextIsSelectable(true);
        detail.setText(destination);
        box.addView(detail);
        ScrollView scroll = new ScrollView(a);
        scroll.addView(box);
        dialog = Style.dialog(a, "Instalar en TV · " + destination).setView(scroll)
                .setCancelable(false).setPositiveButton("Cerrar", null)
                .setNeutralButton("Copiar detalle", null).show();
        dialog.getButton(-1).setVisibility(View.GONE);
        dialog.getButton(-3).setVisibility(View.GONE);
    }

    void stage(String label, String text) { update(label, text, -1); }

    private void update(String label, String text, int percent) {
        activity.runOnUiThread(() -> {
            if (finished || !dialog.isShowing()) return;
            phase.setText(label);
            detail.setText(text);
            progress.setIndeterminate(percent < 0);
            if (percent >= 0) progress.setProgress(percent);
        });
    }

    void send(AdbClient client, String path, InputStream source, long total, String part) throws Exception {
        report(total, part);
        client.push(path, source, count -> {
            sent += count;
            long now = SystemClock.elapsedRealtime();
            if (now - last >= 120) { last = now; report(total, part); }
        });
        report(total, part);
    }

    private void report(long total, String part) {
        int percent = InstallResult.percent(sent, total);
        String size = percent < 0 ? String.format(Locale.getDefault(), "%,d bytes", sent)
                : String.format(Locale.getDefault(), "%d%% · %,d / %,d bytes", percent, sent, total);
        update("Enviando a la TV", part + "\n" + size, percent);
    }

    void finish(boolean success, String message) {
        if (finished || !dialog.isShowing()) return;
        finished = true;
        progress.setVisibility(View.GONE);
        phase.setTextColor(success ? Style.ACCENT : Style.DANGER);
        phase.setText(success ? "Instalado correctamente" : "No se pudo instalar");
        detail.setText(message);
        dialog.setCancelable(true);
        dialog.getButton(-1).setVisibility(View.VISIBLE);
        if (!success) {
            Button copy = dialog.getButton(-3);
            copy.setVisibility(View.VISIBLE);
            copy.setOnClickListener(v -> {
                activity.getSystemService(ClipboardManager.class)
                        .setPrimaryClip(ClipData.newPlainText("NEXO · instalación", message));
                copy.setText("Copiado");
            });
        }
    }
    void dismiss() { dialog.dismiss(); }
}
