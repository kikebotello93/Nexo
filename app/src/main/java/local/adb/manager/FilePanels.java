package local.adb.manager;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

final class FilePanels {
    static final int PICK_FOLDER = 31;
    private final Activity activity;
    private final AdbClient adb;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Deque<Uri> local = new ArrayDeque<>();
    private final Deque<String> remote = new ArrayDeque<>();
    private final Deque<Uri> localForward = new ArrayDeque<>();
    private final Deque<String> remoteForward = new ArrayDeque<>();
    private Uri tree;
    private boolean activeLocal = true;

    private LinearLayout localHeaderBox, remoteHeaderBox;
    private TextView localBadge, remoteBadge;
    private TextView localPathText, remotePathText;
    private TextView localCount, remoteCount;
    private TextView localActiveTag, remoteActiveTag;
    private View localRule, remoteRule;

    private TextView status;
    private ListView localList, remoteList;
    private LinearLayout permissionBar;
    private TextView permissionLabel;
    private LinearLayout searchBar;
    private EditText search;
    private Button swapBtn;

    private List<Entry> visibleLocal = Collections.emptyList();
    private List<Entry> visibleRemote = Collections.emptyList();
    private boolean busy;
    private boolean closed,transferring;
    private TextView meter;
    boolean transferring(){return transferring&&!closed;}
    private long transferred,total,began,last;
    private void advance(int n){
        transferred+=n;
        long now=android.os.SystemClock.elapsedRealtime();
        if(now-last<160&&transferred!=total)return;
        last=now;
        String percent=total>0?Math.min(100,(int)(100.0*transferred/total))+"% · ":"";
        String value=String.format(Locale.getDefault(),"%s%d / %s bytes · %.2f MB/s",percent,
            transferred,total<0?"?":Long.toString(total),transferred/1000.0/Math.max(1,now-began));
        activity.runOnUiThread(()->{if(!closed)meter.setText(value);});
    }
    private OutputStream counted(OutputStream out){
        return new FilterOutputStream(out){
            public void write(byte[] b,int off,int len)throws IOException{out.write(b,off,len);advance(len);}
            public void write(int b)throws IOException{out.write(b);advance(1);}
        };
    }
    private Entry copied;
    private boolean copiedLocal;
    private String copiedRemoteFolder;

    FilePanels(Activity activity, AdbClient adb) {
        this.activity = activity;
        this.adb = adb;
        remote.push("/sdcard");
        String saved = activity.getPreferences(Context.MODE_PRIVATE).getString("file_panel_tree", null);
        if (saved != null) {
            Uri previous = Uri.parse(saved);
            for (UriPermission permission : activity.getContentResolver().getPersistedUriPermissions()) {
                if (previous.equals(permission.getUri()) && permission.isReadPermission()) {
                    selectTree(previous);
                    break;
                }
            }
        }
    }

    void open() {
        LinearLayout page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Style.BASE);
        Main main = (Main) activity;

        // Compact permission banner: shown ONLY when full storage access / folder is missing.
        permissionBar = new LinearLayout(activity);
        permissionBar.setOrientation(LinearLayout.HORIZONTAL);
        permissionBar.setGravity(Gravity.CENTER_VERTICAL);
        permissionBar.setBackgroundColor(Style.AMBER_BG);
        permissionBar.setPadding(Style.dp(activity, 12), Style.dp(activity, 5), Style.dp(activity, 10), Style.dp(activity, 5));
        permissionBar.setClickable(true);
        permissionBar.setFocusable(true);
        permissionBar.setOnClickListener(view -> requestAllFiles());
        ImageView warnIcon = new ImageView(activity);
        warnIcon.setImageDrawable(Style.icon(activity, "folder", Style.WARNING, 15));
        permissionBar.addView(warnIcon, new LinearLayout.LayoutParams(Style.dp(activity, 15), Style.dp(activity, 15)));
        permissionLabel = new TextView(activity);
        permissionLabel.setText("Permitir acceso completo a archivos locales");
        permissionLabel.setTextColor(Style.WARNING);
        permissionLabel.setTextSize(11);
        permissionLabel.setTypeface(Style.MEDIUM);
        permissionLabel.setSingleLine(true);
        permissionLabel.setEllipsize(TextUtils.TruncateAt.END);
        permissionLabel.setPadding(Style.dp(activity, 8), 0, Style.dp(activity, 6), 0);
        permissionBar.addView(permissionLabel, new LinearLayout.LayoutParams(0, -2, 1));
        TextView warnAction = new TextView(activity);
        warnAction.setText("Activar");
        warnAction.setTextColor(Style.WARNING);
        warnAction.setTextSize(11);
        warnAction.setTypeface(Style.SEMIBOLD);
        warnAction.setBackground(Style.panel(activity, 0x00000000, Style.AMBER_BORDER, 6));
        warnAction.setPadding(Style.dp(activity, 8), Style.dp(activity, 2), Style.dp(activity, 8), Style.dp(activity, 2));
        permissionBar.addView(warnAction);
        page.addView(permissionBar, new LinearLayout.LayoutParams(-1, Style.dp(activity, 34)));
        page.addView(Style.hDivider(activity, Style.AMBER_BORDER));
        updatePermissionBanner();

        // Inline search bar (hidden until toggled).
        searchBar = new LinearLayout(activity);
        searchBar.setOrientation(LinearLayout.HORIZONTAL);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setBackgroundColor(Style.SURFACE);
        searchBar.setPadding(Style.dp(activity, 10), Style.dp(activity, 6), Style.dp(activity, 6), Style.dp(activity, 6));
        LinearLayout searchField = new LinearLayout(activity);
        searchField.setOrientation(LinearLayout.HORIZONTAL);
        searchField.setGravity(Gravity.CENTER_VERTICAL);
        searchField.setBackground(Style.inputField(activity, 8));
        searchField.setPadding(Style.dp(activity, 8), 0, Style.dp(activity, 6), 0);
        ImageView searchIcon = new ImageView(activity);
        searchIcon.setImageDrawable(Style.icon(activity, "search", Style.MUTED, 15));
        searchField.addView(searchIcon, new LinearLayout.LayoutParams(Style.dp(activity, 15), Style.dp(activity, 15)));
        search = new EditText(activity);
        search.setSingleLine(true);
        search.setTextSize(12);
        search.setTypeface(Style.UI);
        search.setTextColor(Style.TEXT);
        search.setHintTextColor(Style.MUTED);
        search.setHint("Filtrar carpetas abiertas…");
        search.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        search.setPadding(Style.dp(activity, 6), 0, Style.dp(activity, 6), 0);
        searchField.addView(search, new LinearLayout.LayoutParams(0, -1, 1));
        searchBar.addView(searchField, new LinearLayout.LayoutParams(0, Style.dp(activity, 34), 1));
        Button closeSearch = main.compact("Cerrar", this::toggleSearch);
        closeSearch.setTextSize(11);
        closeSearch.setTextColor(Style.SECONDARY);
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(Style.dp(activity, 58), Style.dp(activity, 34));
        closeParams.setMarginStart(Style.dp(activity, 6));
        searchBar.addView(closeSearch, closeParams);
        searchBar.setVisibility(View.GONE);
        page.addView(searchBar, new LinearLayout.LayoutParams(-1, -2));
        attachSearchWatcher();

        // Edge-to-edge 50 / 50 dual-pane explorer (MT Manager style).
        LinearLayout columns = new LinearLayout(activity);
        columns.setOrientation(LinearLayout.HORIZONTAL);
        page.addView(columns, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout left = column(columns);
        columns.addView(Style.vDivider(activity, Style.DIVIDER));
        LinearLayout right = column(columns);

        buildPaneHeader(left, true);
        buildPaneHeader(right, false);

        localList = list(left);
        remoteList = list(right);
        selectPanel(true);

        // Crisp 1dp top separator + compact bottom explorer toolbar.
        page.addView(Style.hDivider(activity, Style.DIVIDER));
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Style.STRIP_BG);
        meter=new TextView(activity);meter.setTextSize(12);meter.setTextColor(Style.ACCENT);
        meter.setGravity(Gravity.CENTER);page.addView(meter);
        page.addView(bar, new LinearLayout.LayoutParams(-1, Style.dp(activity, 42)));

        tool(bar, "left", "Atrás en este panel", () -> up(activeLocal));
        tool(bar, "right", "Adelante en este panel", () -> forward(activeLocal));
        tool(bar, "up", "Subir nivel", () -> up(activeLocal));
        swapBtn = tool(bar, "swap", "Pegar en el otro panel", () -> paste(!copiedLocal));
        tool(bar, "search", "Buscar archivos", this::toggleSearch);
        tool(bar, "more", "Opciones de archivos", this::options);

        // Notice bridge: keeps existing status flow routed to Snackbar/toast.
        status = new TextView(activity) {
            @Override public void setText(CharSequence text, BufferType type) {
                super.setText(text, type);
                if (text != null && text.length() > 0 && !closed && !busy
                        && !text.toString().startsWith("Toca una carpeta")) {
                    boolean isError = looksLikeError(text.toString());
                    main.notifyUi(text.toString(), isError);
                }
            }
        };

        main.toolbarAction("search", "Buscar archivos", this::toggleSearch);
        main.toolbarAction("refresh", "Actualizar archivos", this::refresh);
        main.toolbarAction("more", "Opciones de archivos", this::options);
        main.mountTool(page, () -> {
            closed = true;
            worker.shutdown();
        });
        refresh();
        localList.requestFocus();
    }

    private void buildPaneHeader(LinearLayout parent, boolean isLocal) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Style.dp(activity, 8), Style.dp(activity, 5), Style.dp(activity, 8), Style.dp(activity, 4));
        box.setFocusable(true);
        box.setClickable(true);
        box.setBackgroundColor(Style.SURFACE);
        box.setOnClickListener(view -> selectPanel(isLocal));

        LinearLayout topRow = new LinearLayout(activity);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView badge = new TextView(activity);
        badge.setText(isLocal ? "LOCAL" : "DESTINO");
        badge.setTextSize(8.5f);
        badge.setTypeface(Style.SEMIBOLD);
        badge.setIncludeFontPadding(false);
        badge.setPadding(Style.dp(activity, 4), Style.dp(activity, 1), Style.dp(activity, 4), Style.dp(activity, 1));
        topRow.addView(badge);

        TextView path = new TextView(activity);
        path.setText(isLocal ? "/" : "/sdcard");
        path.setTextSize(10.5f);
        path.setTypeface(Style.MONO);
        path.setSingleLine(true);
        path.setEllipsize(TextUtils.TruncateAt.START);
        path.setIncludeFontPadding(false);
        path.setPadding(Style.dp(activity, 5), 0, 0, 0);
        topRow.addView(path, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(topRow, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout metaRow = new LinearLayout(activity);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);
        metaRow.setPadding(0, Style.dp(activity, 3), 0, 0);

        TextView count = new TextView(activity);
        count.setText("");
        count.setTextSize(10);
        count.setTypeface(Style.UI);
        count.setTextColor(Style.SECONDARY);
        count.setSingleLine(true);
        count.setIncludeFontPadding(false);
        metaRow.addView(count, new LinearLayout.LayoutParams(0, -2, 1));

        TextView activeTag = new TextView(activity);
        activeTag.setText("●");
        activeTag.setTextSize(8);
        activeTag.setTextColor(Style.ACCENT);
        activeTag.setIncludeFontPadding(false);
        metaRow.addView(activeTag);
        box.addView(metaRow, new LinearLayout.LayoutParams(-1, -2));

        parent.addView(box, new LinearLayout.LayoutParams(-1, -2));

        View rule = new View(activity);
        parent.addView(rule, new LinearLayout.LayoutParams(-1, Style.dp(activity, 2)));

        if (isLocal) {
            localHeaderBox = box;
            localBadge = badge;
            localPathText = path;
            localCount = count;
            localActiveTag = activeTag;
            localRule = rule;
        } else {
            remoteHeaderBox = box;
            remoteBadge = badge;
            remotePathText = path;
            remoteCount = count;
            remoteActiveTag = activeTag;
            remoteRule = rule;
        }
    }

    private void updatePermissionBanner() {
        if (permissionBar == null) return;
        boolean hasAllFiles = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager();
        boolean show = (Build.VERSION.SDK_INT >= 30) ? !hasAllFiles : (tree == null);
        View parent = (View) permissionBar.getParent();
        int idx = parent instanceof ViewGroup ? ((ViewGroup) parent).indexOfChild(permissionBar) : -1;
        permissionBar.setVisibility(show ? View.VISIBLE : View.GONE);
        if (idx >= 0 && parent instanceof ViewGroup && idx + 1 < ((ViewGroup) parent).getChildCount()) {
            ((ViewGroup) parent).getChildAt(idx + 1).setVisibility(show ? View.VISIBLE : View.GONE);
        }
        if (show && permissionLabel != null) {
            permissionLabel.setText(Build.VERSION.SDK_INT >= 30
                    ? "Permitir acceso completo a archivos locales"
                    : "Elegir carpeta local para transferir");
        }
    }

    private boolean looksLikeError(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.startsWith("no se ") || lower.startsWith("android ")
                || lower.startsWith("adb ") || lower.startsWith("ya existe")
                || lower.startsWith("el destino") || lower.startsWith("el archivo no")
                || lower.startsWith("nombre inv") || lower.startsWith("introduce ")
                || lower.startsWith("copia un ") || lower.startsWith("activa ")
                || lower.startsWith("no hay ") || lower.startsWith("este equipo no")
                || lower.startsWith("la carpeta no") || lower.contains("rechazó")
                || lower.contains("restringe") || lower.contains("inválid");
    }

    private void toggleSearch() {
        boolean visible = searchBar.getVisibility() != View.VISIBLE;
        searchBar.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (visible) search.requestFocus();
        else search.setText("");
    }

    private void selectPanel(boolean left) {
        activeLocal = left;
        if (localHeaderBox != null) {
            localHeaderBox.setBackgroundColor(left ? Style.PANEL_ACTIVE_BG : Style.SURFACE);
            localBadge.setTextColor(left ? Style.ACCENT : Style.MUTED);
            localBadge.setBackground(Style.panel(activity, left ? Style.SELECTED : Style.ELEVATED,
                    left ? Style.ACCENT : Style.DIVIDER, 4));
            localPathText.setTextColor(left ? Style.TEXT : Style.SECONDARY);
            localActiveTag.setVisibility(left ? View.VISIBLE : View.INVISIBLE);
            localRule.setBackgroundColor(left ? Style.ACCENT : Style.DIVIDER);
        }
        if (remoteHeaderBox != null) {
            remoteHeaderBox.setBackgroundColor(left ? Style.SURFACE : Style.PANEL_ACTIVE_BG);
            remoteBadge.setTextColor(left ? Style.MUTED : Style.ACCENT);
            remoteBadge.setBackground(Style.panel(activity, left ? Style.ELEVATED : Style.SELECTED,
                    left ? Style.DIVIDER : Style.ACCENT, 4));
            remotePathText.setTextColor(left ? Style.SECONDARY : Style.TEXT);
            remoteActiveTag.setVisibility(left ? View.INVISIBLE : View.VISIBLE);
            remoteRule.setBackgroundColor(left ? Style.DIVIDER : Style.ACCENT);
        }
    }

    private void forward(boolean fromLocal) {
        if (busy) return;
        if (fromLocal && !localForward.isEmpty()) {
            local.push(localForward.pop());
            refresh();
        } else if (!fromLocal && !remoteForward.isEmpty()) {
            remote.push(remoteForward.pop());
            refresh();
        }
    }

    private void options() {
        String[] items = new String[]{
                "Elegir carpeta local",
                "Ir a ruta del destino",
                "Actualizar ambos paneles",
                "Pegar en este equipo",
                "Pegar en destino"
        };
        ((Main) activity).actionSheet("Archivos", remote.peek(), items, index -> {
            if (index == 0) pick();
            else if (index == 1) directPath();
            else if (index == 2) refresh();
            else paste(index == 3);
        });
    }

    private void directPath() {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Style.dp(activity, 20), Style.dp(activity, 10), Style.dp(activity, 20), Style.dp(activity, 4));
        EditText edit = new EditText(activity);
        edit.setSingleLine(true);
        edit.setText(remote.peek());
        Style.styleEditText(activity, edit, 8);
        box.addView(edit, new LinearLayout.LayoutParams(-1, Style.dp(activity, 42)));

        Style.dialog(activity, "Ruta del destino").setView(box)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Abrir", (dialog, index) -> {
                    if (busy) return;
                    String path = edit.getText().toString().trim();
                    if (!(path.equals("/sdcard") || path.startsWith("/sdcard/"))
                            || Arrays.asList(path.split("/")).contains("..")) {
                        status.setText("Introduce una ruta del almacenamiento compartido /sdcard.");
                        return;
                    }
                    remoteForward.clear();
                    remote.clear();
                    remote.push("/sdcard");
                    String current = "/sdcard";
                    for (String part : path.substring(7).split("/")) {
                        if (part.isEmpty() || part.equals(".")) continue;
                        current += "/" + part;
                        remote.push(current);
                    }
                    refresh();
                }).show();
    }

    private void up(boolean fromLocal) {
        if (busy) return;
        if (fromLocal && local.size() > 1) {
            localForward.push(local.pop());
            refresh();
        } else if (!fromLocal && remote.size() > 1) {
            remoteForward.push(remote.pop());
            refresh();
        }
    }

    private Button tool(LinearLayout row, String icon, String label, Runnable action) {
        Button button = ((Main) activity).compact("", action);
        button.setBackground(Style.control(activity, Style.STRIP_BG, 6));
        Style.useIcon(activity, button, icon, false, 19);
        button.setCompoundDrawablePadding(0);
        button.setPadding(0, 0, 0, 0);
        button.setContentDescription(label);
        row.addView(button, new LinearLayout.LayoutParams(0, -1, 1));
        return button;
    }

    private LinearLayout column(LinearLayout row) {
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(Style.BASE);
        row.addView(panel, new LinearLayout.LayoutParams(0, -1, 1));
        return panel;
    }

    private ListView list(LinearLayout parent) {
        ListView view = new ListView(activity);
        view.setDivider(new android.graphics.drawable.ColorDrawable(Style.SUBTLE_DIVIDER));
        view.setDividerHeight(Math.max(1, Style.dp(activity, 1)));
        view.setSelector(Style.listFocus(activity));
        view.setDrawSelectorOnTop(true);
        view.setFastScrollEnabled(false);
        view.setScrollbarFadingEnabled(true);
        view.setVerticalScrollBarEnabled(true);
        parent.addView(view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        return view;
    }

    private void requestAllFiles() {
        if (Build.VERSION.SDK_INT < 30) { pick(); return; }
        if (Environment.isExternalStorageManager()) { refresh(); return; }
        Intent settings = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:" + activity.getPackageName()));
        try { activity.startActivityForResult(settings, PICK_FOLDER); }
        catch (ActivityNotFoundException error) { pick(); }
    }

    void refreshPermissions() {
        updatePermissionBanner();
        refresh();
    }

    private void pick() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try { activity.startActivityForResult(intent, PICK_FOLDER); }
        catch (ActivityNotFoundException error) { status.setText("Este equipo no tiene selector de carpetas."); }
    }

    void setFolder(Intent result) {
        if (closed || result.getData() == null) return;
        Uri selected = result.getData();
        int access = result.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if ((access & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0) {
            status.setText("Android no concedió acceso. Vuelve a elegir la carpeta y pulsa Usar esta carpeta.");
            return;
        }
        try {
            activity.getContentResolver().takePersistableUriPermission(selected, access);
            activity.getPreferences(Context.MODE_PRIVATE).edit().putString("file_panel_tree", selected.toString()).apply();
        } catch (SecurityException ignored) {
            // Some providers only grant access for this session.
        }
        selectTree(selected);
        updatePermissionBanner();
        refresh();
    }

    private void selectTree(Uri selected) {
        tree = selected;
        localForward.clear();
        local.clear();
        local.push(DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)));
    }

    private static final class Entry {
        final String name;
        final boolean folder;
        final Uri uri;
        final String detail;
        final long size;
        Entry(String name, boolean folder, Uri uri, String detail){this(name,folder,uri,detail,-1);}
        Entry(String name, boolean folder, Uri uri, String detail,long size) {
            this.size=size;
            this.name = name;
            this.folder = folder;
            this.uri = uri;
            this.detail = detail;
        }
        @Override public String toString() { return folder ? name + "/" : name; }
    }

    private void refresh() {
        if (busy || closed) return;
        updatePermissionBanner();
        if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
                && (local.isEmpty() || !"file".equals(local.peek().getScheme()))) {
            localForward.clear();
            local.clear();
            local.push(Uri.fromFile(Environment.getExternalStorageDirectory()));
        }
        String target = remote.peek();
        Uri folder = local.peek();
        remotePathText.setText(target);
        localPathText.setText(folder == null ? "Sin carpeta"
                : ("file".equals(folder.getScheme()) ? folder.getPath() : folder.getLastPathSegment()));
        perform("Leyendo carpetas…", () -> {
            List<Entry> left = folder == null ? Collections.emptyList() : localEntries(folder);
            List<Entry> right = remoteEntries(target);
            activity.runOnUiThread(() -> {
                if (closed) return;
                visibleLocal = left;
                visibleRemote = right;
                localCount.setText(count(left));
                remoteCount.setText(count(right));
                applySearch();
            });
            return "Toca una carpeta para abrirla o un archivo para transferirlo.";
        });
    }

    private List<Entry> localEntries(Uri folder) throws IOException {
        if ("file".equals(folder.getScheme())) {
            File[] files = new File(folder.getPath()).listFiles();
            if (files == null) throw new IOException("Android restringe el acceso a esta carpeta.");
            List<Entry> entries = new ArrayList<>();
            for (File file : files) {
                if (file.isDirectory() || file.isFile()) {
                    String detail = file.isDirectory()
                            ? fileDate(file.lastModified())
                            : android.text.format.Formatter.formatFileSize(activity, file.length())
                              + " · " + fileDate(file.lastModified());
                    entries.add(new Entry(file.getName(), file.isDirectory(), Uri.fromFile(file), detail,file.length()));
                }
            }
            return sorted(entries);
        }
        String[] fields = {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
        };
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, DocumentsContract.getDocumentId(folder));
        List<Entry> entries = new ArrayList<>();
        try (Cursor cursor = activity.getContentResolver().query(children, fields, null, null, null)) {
            if (cursor == null) throw new IOException("No se pudo abrir la carpeta local.");
            while (cursor.moveToNext()) {
                boolean isDir = DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(2));
                String detail = "";
                if (!isDir && !cursor.isNull(3)) {
                    detail = android.text.format.Formatter.formatFileSize(activity, cursor.getLong(3));
                }
                if (!cursor.isNull(4) && cursor.getLong(4) > 0) {
                    detail = detail.isEmpty() ? fileDate(cursor.getLong(4)) : detail + " · " + fileDate(cursor.getLong(4));
                }
                entries.add(new Entry(cursor.getString(1), isDir,
                        DocumentsContract.buildDocumentUriUsingTree(folder, cursor.getString(0)), detail,cursor.isNull(3)?-1:cursor.getLong(3)));
            }
        }
        return sorted(entries);
    }

    private List<Entry> remoteEntries(String directory) throws Exception {
        String command = "cd " + quote(directory) + " && for f in ./* ./.[!.]* ./..?*; do "
                + "[ -e \"$f\" ] || continue; [ -L \"$f\" ] && continue; "
                + "if [ -d \"$f\" ]; then printf d; elif [ -f \"$f\" ]; then printf f; else continue; fi; "
                + "printf '%s' \"${f#./}\" | base64 | tr -d '\\r\\n'; printf '|'; stat -c '%s %Y' \"$f\"; done";
        List<Entry> entries = new ArrayList<>();
        String report = checked(command);
        if (report.isEmpty()) return entries;
        for (String line : report.split("\\r?\\n")) {
            if (line.length() < 2 || (line.charAt(0) != 'd' && line.charAt(0) != 'f')) continue;
            String[] fields = line.substring(1).split("\\|", 2);
            if (fields[0].isEmpty()) continue;
            String name = new String(Base64.decode(fields[0], Base64.DEFAULT), StandardCharsets.UTF_8);
            boolean folder = line.charAt(0) == 'd';
            String detail = "";
            long size=-1;
            if (fields.length == 2 && fields[1].matches("[0-9]+ [0-9]+")) {
                String[] info = fields[1].split(" ");
                size=Long.parseLong(info[0]);
                String when = fileDate(Long.parseLong(info[1]) * 1000);
                detail = folder
                        ? when
                        : android.text.format.Formatter.formatFileSize(activity, Long.parseLong(info[0])) + " · " + when;
            }
            entries.add(new Entry(name, folder, null, detail,size));
        }
        return sorted(entries);
    }

    private List<Entry> sorted(List<Entry> entries) {
        entries.sort(Comparator.comparing((Entry entry) -> !entry.folder)
                .thenComparing(entry -> entry.name, String.CASE_INSENSITIVE_ORDER));
        return entries;
    }

    private void attachSearchWatcher() {
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { applySearch(); }
            @Override public void afterTextChanged(android.text.Editable value) { }
        });
    }

    private void applySearch() {
        if (localList == null || remoteList == null) return;
        String term = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        populate(localList, filtered(visibleLocal, term), true);
        populate(remoteList, filtered(visibleRemote, term), false);
    }

    private List<Entry> filtered(List<Entry> entries, String term) {
        if (term.isEmpty()) return entries;
        List<Entry> result = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.name.toLowerCase(Locale.ROOT).contains(term)) result.add(entry);
        }
        return result;
    }

    private void populate(ListView list, List<Entry> entries, boolean fromLocal) {
        List<Entry> visible = new ArrayList<>(entries);
        if ((fromLocal ? local.size() : remote.size()) > 1) {
            visible.add(0, new Entry("..", true, null, ""));
        }
        list.setAdapter(new ArrayAdapter<Entry>(activity, android.R.layout.simple_list_item_1, visible) {
            @Override public View getView(int position, View old, ViewGroup parent) {
                Entry item = getItem(position);
                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(Style.dp(activity, 8), 0, Style.dp(activity, 6), 0);
                row.setLayoutParams(new AbsListView.LayoutParams(-1, Style.dp(activity, 42)));

                ImageView icon = new ImageView(activity);
                boolean isParent = "..".equals(item.name);
                icon.setImageDrawable(Style.icon(activity, isParent ? "up" : fileIcon(item),
                        isParent ? Style.MUTED : fileIconColor(item), isParent ? 16 : 20));
                LinearLayout.LayoutParams iconSize = new LinearLayout.LayoutParams(
                        Style.dp(activity, 20), Style.dp(activity, 20));
                row.addView(icon, iconSize);

                LinearLayout names = new LinearLayout(activity);
                names.setOrientation(LinearLayout.VERTICAL);
                names.setPadding(Style.dp(activity, 7), 0, 0, 0);
                row.addView(names, new LinearLayout.LayoutParams(0, -2, 1));

                fileLine(names, item.name, 12, item.folder, false);
                if (!item.detail.isEmpty()) {
                    fileLine(names, item.detail, 9.5f, false, true);
                }
                return row;
            }
        });
        list.setOnItemClickListener((parent, row, index, id) -> {
            if (busy) return;
            selectPanel(fromLocal);
            Entry entry = visible.get(index);
            if (entry.name.equals("..")) { up(fromLocal); return; }
            if (entry.folder) {
                if (fromLocal) {
                    localForward.clear();
                    local.push(entry.uri);
                } else {
                    remoteForward.clear();
                    remote.push(remote.peek() + "/" + entry.name);
                }
                refresh();
                return;
            }
            actions(entry, fromLocal);
        });
        list.setOnItemLongClickListener((parent, row, position, id) -> {
            Entry entry = visible.get(position);
            if (busy || entry.folder) return false;
            selectPanel(fromLocal);
            actions(entry, fromLocal);
            return true;
        });
    }

    private String fileDate(long millis) {
        return new SimpleDateFormat("yy-MM-dd HH:mm", Locale.getDefault()).format(new Date(millis));
    }

    private String count(List<Entry> entries) {
        int folders = 0;
        for (Entry entry : entries) if (entry.folder) folders++;
        return folders + " carp · " + (entries.size() - folders) + " arch";
    }

    private String fileIcon(Entry entry) {
        if (entry.folder) return "folder";
        String name = entry.name.toLowerCase(Locale.ROOT);
        if (name.endsWith(".apk") || name.endsWith(".apks") || name.endsWith(".xapk")) return "apk";
        if (name.matches(".*\\.(png|jpg|jpeg|webp|gif)$")) return "image";
        if (name.matches(".*\\.(mp4|mkv|avi|mov|webm)$")) return "video";
        if (name.matches(".*\\.(txt|md|log|json|xml|cfg|ini|sh|properties)$")) return "text";
        return "file";
    }

    private int fileIconColor(Entry entry) {
        if (entry.folder) return Style.FILE_FOLDER;
        String type = fileIcon(entry);
        if ("apk".equals(type)) return Style.ACCENT;
        if ("image".equals(type) || "video".equals(type)) return Style.FILE_IMAGE;
        if ("text".equals(type)) return Style.FILE_TEXT;
        return Style.SECONDARY;
    }

    private void fileLine(LinearLayout parent, String value, float size, boolean isFolder, boolean isMeta) {
        TextView line = new TextView(activity);
        line.setText(value);
        line.setTextSize(size);
        line.setSingleLine(true);
        line.setEllipsize(TextUtils.TruncateAt.END);
        line.setIncludeFontPadding(false);
        line.setTypeface(isMeta ? Style.MONO : (isFolder ? Style.MEDIUM : Style.UI));
        line.setTextColor(isMeta ? Style.SECONDARY : Style.TEXT);
        if (isMeta) line.setPadding(0, Style.dp(activity, 2), 0, 0);
        parent.addView(line);
    }

    private void actions(Entry entry, boolean fromLocal) {
        String folder = remote.peek();
        Uri destination = local.peek();
        String[] actions = {
                fromLocal ? "Copiar → Android" : "Copiar → Este equipo",
                "Copiar al portapapeles",
                "Pegar aquí",
                "Abrir",
                "Editar UTF-8",
                "Renombrar",
                "Eliminar",
                fromLocal ? "Mover → Android" : "Mover → Este equipo"
        };
        ((Main) activity).actionSheet(entry.name, entry.detail.isEmpty() ? null : entry.detail, actions, index -> {
            if (index == 0) transfer(entry, fromLocal, folder, folder, destination);
            else if (index == 1) {
                copied = entry;
                copiedLocal = fromLocal;
                copiedRemoteFolder = folder;
                if (swapBtn != null) swapBtn.setSelected(true);
                status.setText("Copiado: " + entry.name + ". Usa Pegar en el otro panel.");
            } else if (index == 2) paste(fromLocal);
            else if (index == 3) openFile(entry, fromLocal, folder);
            else if (index == 4) edit(entry, fromLocal, folder);
            else if (index == 5) rename(entry, fromLocal, folder);
            else if(index==7)Style.dialog(activity,"Mover "+entry.name)
                    .setMessage("Se eliminará el original solo tras verificar la copia.")
                    .setNegativeButton("Cancelar",null).setPositiveButton("Mover",(d,i)->
                        transfer(entry,fromLocal,folder,folder,destination,true)).show();
            else if (index == 6) Style.dialog(activity, "Eliminar " + entry.name)
                    .setMessage("Se eliminará el archivo seleccionado.")
                    .setNegativeButton("Cancelar", null).setPositiveButton("Eliminar", (confirm, button) ->
                            perform("Eliminando…", () -> {
                                if (!fromLocal) checked("rm -- " + quote(folder + "/" + entry.name));
                                else if ("file".equals(entry.uri.getScheme())) {
                                    if (!new File(entry.uri.getPath()).delete()) throw new IOException("No se pudo eliminar.");
                                } else if (!DocumentsContract.deleteDocument(activity.getContentResolver(), entry.uri)) {
                                    throw new IOException("No se pudo eliminar.");
                                }
                                updated();
                                return "Archivo eliminado.";
                            })).show();
        });
    }

    private void paste(boolean destinationLocal) {
        if (busy) return;
        if (copied == null || destinationLocal == copiedLocal) {
            status.setText("Copia un archivo del otro panel primero.");
            return;
        }
        transfer(copied, copiedLocal, copiedRemoteFolder, remote.peek(), local.peek());
        if (swapBtn != null) swapBtn.setSelected(false);
    }

    private void transfer(Entry entry, boolean fromLocal, String sourceFolder, String targetFolder, Uri destination) {
        transfer(entry,fromLocal,sourceFolder,targetFolder,destination,false);
    }
    private void transfer(Entry entry,boolean fromLocal,String sourceFolder,String targetFolder,Uri destination,boolean move){
        if(busy||closed)return;
        if (!fromLocal && destination == null) {
            status.setText("Activa el acceso al almacenamiento local primero.");
            return;
        }
        transferring=true;
        meter.setText("Transfiriendo…");
        perform("Transfiriendo…", () -> {
            transferred=last=0;total=entry.size;began=android.os.SystemClock.elapsedRealtime();
            try{
                Uri localUri=entry.uri;
                if(fromLocal)upload(entry,targetFolder);
                else localUri=download(entry,sourceFolder,destination);
                if(total>=0&&transferred!=total)throw new IOException("Tamaño distinto. Se conserva el original.");
                if(move){
                    String path=quote((fromLocal?targetFolder:sourceFolder)+"/"+entry.name);
                    java.security.MessageDigest digest=java.security.MessageDigest.getInstance("SHA-256");
                    try(InputStream in=input(new Entry(entry.name,false,localUri,""))){
                        byte[] block=new byte[65536];int n;
                        while((n=in.read(block))!=-1)digest.update(block,0,n);
                    }
                    StringBuilder hex=new StringBuilder();
                    for(byte b:digest.digest())hex.append(String.format(Locale.ROOT,"%02x",b&255));
                    if(!checked("sha256sum < "+path).startsWith(hex+" "))
                        throw new IOException("Copia sin verificar. Se conserva el original.");
                    if(!fromLocal)checked("rm -- "+path);
                    else if(!("file".equals(localUri.getScheme())?new File(localUri.getPath()).delete():
                            DocumentsContract.deleteDocument(activity.getContentResolver(),localUri)))
                        throw new IOException("Copia verificada. No se pudo borrar el original.");
                }
                total=transferred;advance(0);
            }finally{
                activity.runOnUiThread(()->transferring=false);
                updated();
            }
            return "Archivo transferido: " + entry.name;
        });
    }

    private void updated() {
        activity.runOnUiThread(() -> {
            if (!closed) status.postDelayed(this::refresh, 350);
        });
    }

    private void rename(Entry entry, boolean fromLocal, String folder) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Style.dp(activity, 20), Style.dp(activity, 10), Style.dp(activity, 20), Style.dp(activity, 4));
        EditText name = new EditText(activity);
        name.setSingleLine(true);
        name.setText(entry.name);
        Style.styleEditText(activity, name, 8);
        box.addView(name, new LinearLayout.LayoutParams(-1, Style.dp(activity, 42)));

        Style.dialog(activity, "Renombrar").setView(box)
                .setNegativeButton("Cancelar", null).setPositiveButton("Guardar", (d, index) -> {
                    String next = name.getText().toString().trim();
                    if (next.isEmpty() || next.equals(".") || next.equals("..") || next.contains("/")) {
                        status.setText("Nombre inválido.");
                        return;
                    }
                    perform("Renombrando…", () -> {
                        if (!fromLocal) {
                            String oldPath = quote(folder + "/" + entry.name);
                            checked("mv -nT " + oldPath + " " + quote(folder + "/" + next) + " && test ! -e " + oldPath
                                    + " || { echo 'El nuevo nombre ya existe o el archivo no se puede renombrar'; exit 1; }");
                        } else if ("file".equals(entry.uri.getScheme())) {
                            File file = new File(entry.uri.getPath());
                            File target = new File(file.getParentFile(), next);
                            java.nio.file.Files.move(file.toPath(), target.toPath());
                        } else if (DocumentsContract.renameDocument(activity.getContentResolver(), entry.uri, next) == null) {
                            throw new IOException("No se pudo renombrar.");
                        }
                        updated();
                        return "Archivo renombrado.";
                    });
                }).show();
    }

    private static void copy(InputStream source, OutputStream destination) throws IOException {
        byte[] buffer = new byte[16384];
        int count;
        while ((count = source.read(buffer)) != -1) destination.write(buffer, 0, count);
    }

    private InputStream input(Entry entry) throws IOException {
        InputStream stream = "file".equals(entry.uri.getScheme())
                ? new FileInputStream(new File(entry.uri.getPath())) : activity.getContentResolver().openInputStream(entry.uri);
        if (stream == null) throw new IOException("No se pudo abrir el archivo.");
        return stream;
    }

    private void openFile(Entry entry, boolean fromLocal, String folder) {
        perform("Abriendo archivo…", () -> {
            Uri uri = entry.uri;
            if (!fromLocal || "file".equals(uri.getScheme())) {
                File cache = new File(activity.getCacheDir(), "preview");
                if (!cache.isDirectory() && !cache.mkdirs()) throw new IOException("No se pudo abrir la caché.");
                File file = new File(cache, UUID.randomUUID() + "-" + entry.name);
                try (OutputStream output = new FileOutputStream(file)) {
                    if (!fromLocal) adb.pull(folder + "/" + entry.name, output);
                    else try (InputStream source = input(entry)) { copy(source, output); }
                } catch (Exception error) {
                    file.delete();
                    throw error;
                }
                uri = Uri.parse("content://local.adb.manager.preview").buildUpon().appendPath(file.getName()).build();
            }
            Uri openUri = uri;
            String guess = java.net.URLConnection.guessContentTypeFromName(entry.name);
            activity.runOnUiThread(() -> {
                if (closed) return;
                Intent intent = new Intent(Intent.ACTION_VIEW).setDataAndType(openUri, guess == null ? "*/*" : guess)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try { activity.startActivity(intent); }
                catch (ActivityNotFoundException error) { status.setText("No hay una app para abrir este formato."); }
            });
            return "Archivo preparado.";
        });
    }

    private void edit(Entry entry, boolean fromLocal, String folder) {
        perform("Leyendo texto…", () -> {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream() {
                @Override public synchronized void write(byte[] data, int offset, int length) {
                    if (size() + length > 256 * 1024) throw new IllegalArgumentException("El editor admite hasta 256 KB.");
                    super.write(data, offset, length);
                }
            };
            if (!fromLocal) adb.pull(folder + "/" + entry.name, bytes);
            else try (InputStream source = input(entry)) { copy(source, bytes); }
            String value = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString();
            if (value.indexOf(0) >= 0) throw new IOException("El archivo no es texto UTF-8.");
            activity.runOnUiThread(() -> {
                if (closed) return;
                LinearLayout box = new LinearLayout(activity);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding(Style.dp(activity, 12), Style.dp(activity, 8), Style.dp(activity, 12), Style.dp(activity, 4));
                EditText editor = new EditText(activity);
                editor.setGravity(Gravity.TOP | Gravity.START);
                editor.setMinLines(10);
                editor.setTextSize(12);
                editor.setTypeface(Style.MONO);
                editor.setTextColor(Style.TERMINAL_TEXT);
                editor.setBackground(Style.panel(activity, Style.TERMINAL_BG, Style.DIVIDER, 8));
                editor.setPadding(Style.dp(activity, 10), Style.dp(activity, 8), Style.dp(activity, 10), Style.dp(activity, 8));
                editor.setText(value);
                box.addView(editor, new LinearLayout.LayoutParams(-1, -2));

                Style.dialog(activity, entry.name).setView(box)
                        .setNegativeButton("Cancelar", null).setPositiveButton("Guardar", (d, i) ->
                                perform("Guardando…", () -> {
                                    byte[] data = editor.getText().toString().getBytes(StandardCharsets.UTF_8);
                                    if (data.length > 256 * 1024) throw new IOException("El editor admite hasta 256 KB.");
                                    if (!fromLocal) {
                                        String temp = folder + "/.adb-edit-" + UUID.randomUUID();
                                        try {
                                            adb.push(temp, new ByteArrayInputStream(data));
                                            checked("mv -fT " + quote(temp) + " " + quote(folder + "/" + entry.name));
                                        } finally {
                                            try { adb.shell("rm -f " + quote(temp), 6000); } catch (Exception ignored) { }
                                        }
                                    } else if ("file".equals(entry.uri.getScheme())) {
                                        java.nio.file.Path target = new File(entry.uri.getPath()).toPath();
                                        java.nio.file.Path temp = java.nio.file.Files.createTempFile(target.getParent(), ".adb-edit-", ".tmp");
                                        try {
                                            java.nio.file.Files.write(temp, data);
                                            java.nio.file.Files.move(temp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                                        } finally { java.nio.file.Files.deleteIfExists(temp); }
                                    } else {
                                        try (OutputStream out = activity.getContentResolver().openOutputStream(entry.uri, "wt")) {
                                            if (out == null) throw new IOException("No se pudo guardar.");
                                            out.write(data);
                                        }
                                    }
                                    return "Texto guardado.";
                                })).show();
            });
            return "Texto UTF-8.";
        });
    }

    private void upload(Entry entry, String folder) throws Exception {
        if (entry.name.contains("/") || entry.name.equals(".") || entry.name.equals("..")) {
            throw new IOException("El nombre del archivo no es válido.");
        }
        String name = folder + "/" + entry.name;
        String temp = folder + "/.adb-transfer-" + UUID.randomUUID();
        try (InputStream source = "file".equals(entry.uri.getScheme())
                ? new FileInputStream(new File(entry.uri.getPath())) : activity.getContentResolver().openInputStream(entry.uri)) {
            if (source == null) throw new IOException("No se pudo abrir el archivo.");
            adb.push(temp,new FilterInputStream(source){
                public int read(byte[] b,int off,int len)throws IOException{
                    int n=super.read(b,off,len);if(n>0)advance(n);return n;
                }
            });
            checked("mv -nT " + quote(temp) + " " + quote(name) + " && test ! -e " + quote(temp)
                    + " || { echo 'El destino ya existe o no admite escritura'; exit 1; }");
        } finally {
            try { adb.shell("rm -f " + quote(temp), 6000); }
            catch (Exception ignored) { }
        }
    }

    private Uri download(Entry entry, String folder, Uri localFolder) throws Exception {
        if ("file".equals(localFolder.getScheme())) {
            File file = new File(localFolder.getPath(), entry.name);
            if (!file.createNewFile()) throw new IOException("Ya existe un archivo con ese nombre.");
            boolean saved = false;
            try {
                try (OutputStream output = new FileOutputStream(file)) {
                    adb.pull(folder + "/" + entry.name, counted(output));
                }
                saved = true;
            } finally {
                if (!saved) file.delete();
            }
            return Uri.fromFile(file);
        }
        ContentResolver resolver = activity.getContentResolver();
        String mime = java.net.URLConnection.guessContentTypeFromName(entry.name);
        Uri file = DocumentsContract.createDocument(resolver, localFolder,
                mime == null ? "application/octet-stream" : mime, entry.name);
        if (file == null) throw new IOException("El selector no pudo crear el archivo.");
        boolean saved = false;
        try {
            try (OutputStream output = resolver.openOutputStream(file)) {
                if (output == null) throw new IOException("No se pudo escribir el archivo.");
                adb.pull(folder + "/" + entry.name, counted(output));
            }
            saved = true;
        } finally {
            if (!saved) DocumentsContract.deleteDocument(resolver, file);
        }
        return file;
    }

    private String checked(String command) throws Exception {
        String marker = "__FILES_STATUS__";
        String result = adb.shell("( " + command + " ); printf '\\n" + marker + "%s\\n' \"$?\"", 30000);
        int index = result.lastIndexOf(marker);
        if (index < 0) throw new IOException("ADB no confirmó la operación.");
        String message = result.substring(0, index).trim();
        if (!result.substring(index + marker.length()).equals("0")) {
            throw new IOException(message.isEmpty() ? "La carpeta no está disponible o no tiene permisos." : message);
        }
        return message;
    }

    private static String quote(String value) { return "'" + value.replace("'", "'\\''") + "'"; }

    private interface Task { String run() throws Exception; }

    private void perform(String text, Task task) {
        if (busy || closed) return;
        busy = true;
        if (permissionBar != null) permissionBar.setEnabled(false);
        status.setText(text);
        worker.execute(() -> {
            String result;
            boolean failed = false;
            try { result = task.run(); }
            catch (Exception error) {
                failed = true;
                result = error.getMessage() == null ? "No se pudo completar la operación." : error.getMessage();
            }
            String message = result;
            boolean errorFlag = failed;
            activity.runOnUiThread(() -> {
                if (closed) return;
                busy = false;
                if (permissionBar != null) permissionBar.setEnabled(true);
                if (message != null && !message.isEmpty()) {
                    if (errorFlag) ((Main) activity).notifyUi(message, true);
                    else status.setText(message);
                }
            });
        });
    }
}

