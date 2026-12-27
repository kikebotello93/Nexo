package local.adb.manager;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.List;

final class Style {
    static final int STRIP_BG = 0xff0b0f16;
    static final int BASE = 0xff0f141c;
    static final int TERMINAL_BG = 0xff0b0f16;
    static final int INPUT_BG = 0xff0f141c;
    static final int SURFACE = 0xff161d28;
    static final int PANEL_ACTIVE_BG = 0xff1e2736;
    static final int ELEVATED = 0xff1e2736;
    static final int HOVER = 0xff23334c;
    static final int SUBTLE_DIVIDER = 0xff253042;
    static final int DIVIDER = 0xff253042;
    static final int TEXT = 0xffe8eef7;
    static final int TERMINAL_TEXT = 0xffe8eef7;
    static final int SECONDARY = 0xff93a4bd;
    static final int MUTED = 0xff8294ae;
    static final int MINT = 0xff4ce0b3;
    static final int DISCONNECT = 0xff35212c;
    static final int ACCENT = 0xff85afff;
    static final int SELECTED = 0xff1d3355;
    static final int PRIMARY_BG = 0xff2b6bf3;
    static final int PRIMARY_HOVER = 0xff2259cb;
    static final int DANGER = 0xfff06a6a;
    static final int WARNING = 0xfff0b455;
    static final int AMBER_BG = 0xff241c0f;
    static final int AMBER_BORDER = 0xff4d3b18;
    static final int FILE_FOLDER = 0xffe8b85f;
    static final int FILE_IMAGE = 0xff6bb8f2;
    static final int FILE_TEXT = 0xffb7cbdc;

    static Typeface UI = Typeface.create("sans-serif", Typeface.NORMAL);
    static Typeface MEDIUM = UI;
    static Typeface SEMIBOLD = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    static Typeface MONO = Typeface.create("monospace", Typeface.NORMAL);

    private Style() { }

    static void loadFonts(Activity activity) {
        int inter = activity.getResources().getIdentifier("inter", "font", activity.getPackageName());
        int mono = activity.getResources().getIdentifier("jetbrains_mono", "font", activity.getPackageName());
        if (inter != 0) {
            Typeface base = activity.getResources().getFont(inter);
            UI = Typeface.create(base, 400, false);
            MEDIUM = Typeface.create(base, 500, false);
            SEMIBOLD = Typeface.create(base, 600, false);
        }
        if (mono != 0) {
            MONO = Typeface.create(activity.getResources().getFont(mono), 400, false);
        }
    }

    static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    static Drawable icon(Activity activity, String name, int tint) {
        return icon(activity, name, tint, 22);
    }

    static Drawable icon(Activity activity, String name, int tint, int sizeDp) {
        int id = activity.getResources().getIdentifier("ic_" + name, "drawable", activity.getPackageName());
        if (id == 0) return new ColorDrawable(0x00000000);
        Drawable drawable = activity.getDrawable(id).mutate();
        drawable.setTint(tint);
        int size = dp(activity, sizeDp);
        drawable.setBounds(0, 0, size, size);
        return drawable;
    }

    static Drawable rawIcon(Activity activity, String name) {
        int id = activity.getResources().getIdentifier("ic_" + name, "drawable", activity.getPackageName());
        if (id == 0) return new ColorDrawable(0x00000000);
        return activity.getDrawable(id).mutate();
    }

    static void useIcon(Activity activity, Button button, String name, boolean above) {
        useIcon(activity, button, name, above, above ? 20 : 18);
    }

    static void useIcon(Activity activity, Button button, String name, boolean above, int sizeDp) {
        Drawable drawable = icon(activity, name, SECONDARY, sizeDp);
        drawable.setTintList(navigationText());
        button.setCompoundDrawables(above ? null : drawable, above ? drawable : null, null, null);
        button.setCompoundDrawablePadding(dp(activity, above ? 3 : 6));
    }

    static ColorStateList textColors(int normal, int selected, int focused) {
        return new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_focused},
                        new int[]{android.R.attr.state_pressed},
                        new int[]{android.R.attr.state_selected},
                        new int[]{}
                },
                new int[]{focused, focused, selected, normal});
    }

    static ColorStateList navigationText() {
        return textColors(SECONDARY, ACCENT, TEXT);
    }

    static ColorStateList primaryText() {
        return textColors(TEXT, TEXT, TEXT);
    }

    static GradientDrawable panel(Activity activity, int color, int border, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(activity, radius));
        if (border != 0) shape.setStroke(dp(activity, 1), border);
        return shape;
    }

    static GradientDrawable strokePanel(Activity activity, int color, int border, int strokeDp, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(activity, radius));
        if (border != 0 && strokeDp > 0) shape.setStroke(dp(activity, strokeDp), border);
        return shape;
    }

    static StateListDrawable outlined(Activity activity, int radius) {
        return outlined(activity, radius, ELEVATED);
    }

    static StateListDrawable outlined(Activity activity, int radius, int background) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},
                strokePanel(activity, HOVER, ACCENT, 2, radius));
        states.addState(new int[]{android.R.attr.state_pressed},
                panel(activity, HOVER, 0, radius));
        states.addState(new int[]{android.R.attr.state_selected},
                panel(activity, SELECTED, 0, radius));
        states.addState(new int[]{},
                panel(activity, background, 0, radius));
        return states;
    }

    static StateListDrawable primaryButton(Activity activity, int radius) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},
                strokePanel(activity, PRIMARY_HOVER, TEXT, 2, radius));
        states.addState(new int[]{android.R.attr.state_pressed},
                panel(activity, PRIMARY_HOVER, 0, radius));
        states.addState(new int[]{-android.R.attr.state_enabled},
                panel(activity, ELEVATED, 0, radius));
        states.addState(new int[]{},
                panel(activity, PRIMARY_BG, 0, radius));
        return states;
    }

    static StateListDrawable chipBackground(Activity activity, int radius) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},
                strokePanel(activity, HOVER, ACCENT, 2, radius));
        states.addState(new int[]{android.R.attr.state_pressed},
                panel(activity, HOVER, 0, radius));
        states.addState(new int[]{android.R.attr.state_selected},
                panel(activity, SELECTED, 0, radius));
        states.addState(new int[]{},
                panel(activity, ELEVATED, 0, radius));
        return states;
    }

    static StateListDrawable control(Activity activity, int background, int radius) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},
                strokePanel(activity, HOVER, ACCENT, 2, radius));
        states.addState(new int[]{android.R.attr.state_pressed},
                panel(activity, HOVER, 0, radius));
        states.addState(new int[]{android.R.attr.state_selected},
                panel(activity, SELECTED, 0, radius));
        states.addState(new int[]{},
                panel(activity, background, 0, radius));
        return states;
    }

    static StateListDrawable inputField(Activity activity, int radius) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},
                strokePanel(activity, INPUT_BG, ACCENT, 1, radius));
        states.addState(new int[]{},
                panel(activity, INPUT_BG, DIVIDER, radius));
        return states;
    }

    static void styleEditText(Activity activity, EditText input, int radius) {
        input.setBackground(inputField(activity, radius));
        input.setTextColor(TEXT);
        input.setHintTextColor(MUTED);
        input.setTypeface(MONO);
        input.setTextSize(12);
        input.setPadding(dp(activity, 10), 0, dp(activity, 10), 0);
        input.setIncludeFontPadding(false);
    }

    static Drawable tab(Activity activity) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},
                strokePanel(activity, HOVER, ACCENT, 2, 0));
        LayerDrawable selected = new LayerDrawable(new Drawable[]{
                new ColorDrawable(0xff172237), new ColorDrawable(PRIMARY_BG)});
        selected.setLayerGravity(1, Gravity.BOTTOM | Gravity.FILL_HORIZONTAL);
        selected.setLayerHeight(1, dp(activity, 2));
        states.addState(new int[]{android.R.attr.state_selected}, selected);
        states.addState(new int[]{}, new ColorDrawable(STRIP_BG));
        return states;
    }

    static Drawable listFocus(Activity activity) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},
                strokePanel(activity, 0x1a85afff, ACCENT, 2, 2));
        states.addState(new int[]{android.R.attr.state_pressed},
                new ColorDrawable(0x2885afff));
        states.addState(new int[]{},
                new ColorDrawable(0x00000000));
        return states;
    }

    static View hDivider(Activity activity) {
        return hDivider(activity, DIVIDER);
    }

    static View hDivider(Activity activity, int color) {
        View line = new View(activity);
        line.setBackgroundColor(color);
        line.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.max(1, dp(activity, 1))));
        return line;
    }

    static View vDivider(Activity activity) {
        return vDivider(activity, DIVIDER);
    }

    static View vDivider(Activity activity, int color) {
        View line = new View(activity);
        line.setBackgroundColor(color);
        line.setLayoutParams(new LinearLayout.LayoutParams(Math.max(1, dp(activity, 1)), -1));
        return line;
    }

    static ProgressBar progressBar(Activity activity, int percent) {
        int clamped = Math.max(0, Math.min(100, percent));
        int fillColor = clamped >= 90 ? DANGER : clamped >= 75 ? WARNING : ACCENT;
        GradientDrawable track = panel(activity, 0xff1b2a38, 0, 4);
        GradientDrawable fillShape = panel(activity, fillColor, 0, 4);
        ClipDrawable progress = new ClipDrawable(fillShape, Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable layers = new LayerDrawable(new Drawable[]{track, progress});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgressDrawable(layers);
        bar.setProgress(clamped);
        return bar;
    }

    static LinearLayout centeredAction(Activity activity, String label, String iconName,
                                       boolean primary, int radius, int heightDp, Runnable action) {
        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.HORIZONTAL);
        container.setGravity(Gravity.CENTER);
        container.setClickable(true);
        container.setFocusable(true);
        container.setPadding(dp(activity, 10), 0, dp(activity, 10), 0);
        container.setMinimumHeight(dp(activity, heightDp));
        container.setBackground(primary ? primaryButton(activity, radius) : outlined(activity, radius));
        ColorStateList tint = primary ? primaryText() : textColors(TEXT, ACCENT, TEXT);

        if (iconName != null && !iconName.isEmpty()) {
            ImageView iconView = new ImageView(activity);
            iconView.setImageDrawable(rawIcon(activity, iconName));
            iconView.setImageTintList(tint);
            iconView.setDuplicateParentStateEnabled(true);
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(activity, 16), dp(activity, 16));
            if (label != null && !label.isEmpty()) iconParams.setMarginEnd(dp(activity, 6));
            container.addView(iconView, iconParams);
        }
        if (label != null && !label.isEmpty()) {
            TextView textView = new TextView(activity);
            textView.setText(label);
            textView.setTextSize(12);
            textView.setTypeface(primary ? SEMIBOLD : MEDIUM);
            textView.setTextColor(tint);
            textView.setSingleLine(true);
            textView.setEllipsize(TextUtils.TruncateAt.END);
            textView.setIncludeFontPadding(false);
            textView.setDuplicateParentStateEnabled(true);
            container.addView(textView);
        }
        if (action != null) {
            container.setOnClickListener(view -> action.run());
        }
        return container;
    }

    static void button(Activity activity, Button button) {
        button.setBackground(outlined(activity, 10));
        button.setTypeface(SEMIBOLD);
        button.setTextColor(textColors(TEXT, ACCENT, TEXT));
        button.setAllCaps(false);
        button.setMinHeight(dp(activity, 44));
        button.setPadding(dp(activity, 12), 0, dp(activity, 12), 0);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.setMargins(0, dp(activity, 4), 0, dp(activity, 4));
        button.setLayoutParams(layout);
    }

    static AlertDialog.Builder dialog(Activity activity, String title) {
        return new AlertDialog.Builder(activity).setTitle(title);
    }

    static ArrayAdapter<String> apps(Activity activity, List<String> labels, List<Drawable> icons) {
        return new ArrayAdapter<String>(activity, android.R.layout.simple_list_item_1, labels) {
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                TextView row = (TextView) super.getView(position, recycled, parent);
                Drawable drawable = icons.get(position);
                if (drawable != null) drawable.setBounds(0, 0, dp(activity, 32), dp(activity, 32));
                row.setCompoundDrawables(drawable, null, null, null);
                row.setCompoundDrawablePadding(dp(activity, 12));
                row.setPadding(dp(activity, 16), dp(activity, 8), dp(activity, 16), dp(activity, 8));
                row.setTextColor(TEXT);
                row.setMinHeight(dp(activity, 56));
                return row;
            }
        };
    }

    static void heading(TextView label) {
        label.setTextColor(ACCENT);
        label.setTypeface(SEMIBOLD);
    }
}

