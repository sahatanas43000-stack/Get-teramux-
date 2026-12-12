package com.termux.app.ui;

import android.app.ActivityManager;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Environment;
import android.os.StatFs;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.termux.app.TermuxActivity;
import com.termux.app.activities.SettingsActivity;
import com.termux.shared.activity.ActivityUtils;
import com.termux.terminal.TerminalSession;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;
import java.util.Locale;

/**
 * "Get Termux" glass UI: top bar, Quick Hub and Themes sheets.
 * Pure UI layer: it never changes how the terminal itself works.
 */
public final class GetTermuxUi {

    private static final String PREFS = "get_termux_ui";
    private static final String KEY_THEME = "theme";

    /** name, accent, accent2, background start, background end */
    private static final Object[][] THEMES = {
        {"Aurora Indigo", 0xFF5B8CFF, 0xFF8A5CFF, 0xFF14264A, 0xFF0A1226},
        {"Nebula Rose", 0xFFFF6FB5, 0xFF9B6CFF, 0xFF2A1740, 0xFF120A22},
        {"Jade Emerald", 0xFF2EE6A8, 0xFF3AA6FF, 0xFF0F2E2E, 0xFF081618},
        {"Solar Amber", 0xFFFFB84D, 0xFFFF6B6B, 0xFF33220F, 0xFF160F08},
        {"Titanium Ice", 0xFF5CD1FF, 0xFF4D7CFF, 0xFF14293A, 0xFF0A141E},
        {"Wallpaper Frost", 0xFF9AA8FF, 0xFFC78CFF, 0xFF1E2140, 0xFF0D0F22},
    };

    private final TermuxActivity mActivity;
    private final SharedPreferences mPrefs;
    private int mTheme;

    private GetTermuxUi(TermuxActivity activity) {
        mActivity = activity;
        mPrefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        mTheme = Math.max(0, Math.min(THEMES.length - 1, mPrefs.getInt(KEY_THEME, 0)));
    }

    /** Wire the top bar buttons of activity_termux.xml and apply the saved theme. */
    public static void setup(TermuxActivity activity) {
        GetTermuxUi ui = new GetTermuxUi(activity);
        ui.bind();
        ui.applyTheme();
    }

    private void bind() {
        View menu = mActivity.findViewById(com.termux.R.id.gt_menu_button);
        View hub = mActivity.findViewById(com.termux.R.id.gt_hub_button);
        View theme = mActivity.findViewById(com.termux.R.id.gt_theme_button);
        View keys = mActivity.findViewById(com.termux.R.id.gt_keys_button);
        if (menu != null) menu.setOnClickListener(v -> mActivity.getDrawer().openDrawer(Gravity.START));
        if (hub != null) hub.setOnClickListener(v -> showQuickHub());
        if (theme != null) theme.setOnClickListener(v -> showThemes());
        if (keys != null) keys.setOnClickListener(v -> mActivity.toggleTerminalToolbar());
    }

    // ---------------------------------------------------------------- theming

    private int accent() { return (Integer) THEMES[mTheme][1]; }
    private int accent2() { return (Integer) THEMES[mTheme][2]; }
    private int bgStart() { return (Integer) THEMES[mTheme][3]; }
    private int bgEnd() { return (Integer) THEMES[mTheme][4]; }

    private void applyTheme() {
        int stroke = withAlpha(accent(), 0xAA);

        View bar = mActivity.findViewById(com.termux.R.id.gt_top_bar);
        if (bar != null) bar.setBackground(gradient(bgStart(), bgEnd(), 20, stroke, GradientDrawable.Orientation.LEFT_RIGHT));

        View frame = mActivity.findViewById(com.termux.R.id.drawer_layout);
        if (frame != null) frame.setBackground(solid(withAlpha(bgEnd(), 0xE6), 18, stroke));

        View pager = mActivity.findViewById(com.termux.R.id.terminal_toolbar_view_pager);
        if (pager != null) pager.setBackground(gradient(bgStart(), bgEnd(), 18, stroke, GradientDrawable.Orientation.TOP_BOTTOM));

        int[] chipIds = {com.termux.R.id.gt_menu_button, com.termux.R.id.gt_hub_button,
            com.termux.R.id.gt_theme_button, com.termux.R.id.gt_keys_button, com.termux.R.id.gt_badge};
        for (int id : chipIds) {
            View v = mActivity.findViewById(id);
            if (v != null) v.setBackground(solid(withAlpha(bgStart(), 0xDD), 12, withAlpha(accent(), 0x66)));
        }
        TextView badge = mActivity.findViewById(com.termux.R.id.gt_badge);
        if (badge != null) badge.setTextColor(accent());
    }

    // ------------------------------------------------------------- Quick Hub

    private void showQuickHub() {
        final Dialog d = newDialog();
        LinearLayout root = sheetRoot();

        root.addView(header(d, "Quick Hub"));

        root.addView(label("ACTIONS"));
        String[] names = {"New Tab", "Clear", "Keyboard", "Reload", "Settings", "Exit"};
        int[] colors = {0xFF5CB8FF, 0xFF8A9BFF, 0xFFFFB84D, 0xFF2EE6A8, 0xFF9B7BFF, 0xFFFF6B8A};
        for (int row = 0; row < 2; row++) {
            LinearLayout r = new LinearLayout(mActivity);
            r.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < 3; col++) {
                final int i = row * 3 + col;
                TextView t = tile(names[i], colors[i]);
                t.setOnClickListener(v -> { d.dismiss(); runAction(i); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(68), 1f);
                lp.setMargins(dp(3), dp(3), dp(3), dp(3));
                r.addView(t, lp);
            }
            root.addView(r);
        }

        LinearLayout stats = new LinearLayout(mActivity);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        String[][] st = {{"RAM", ramText()}, {"BAT", batteryText()}, {"DISK", diskText()}, {"IP", ipText()}};
        int[] sc = {0xFF5CB8FF, 0xFF2EE6A8, 0xFF9B7BFF, 0xFF8AB4FF};
        for (int i = 0; i < st.length; i++) {
            LinearLayout box = new LinearLayout(mActivity);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(8), dp(6), dp(8), dp(6));
            box.setBackground(solid(withAlpha(sc[i], 0x22), 12, withAlpha(sc[i], 0x66)));
            box.addView(text(st[i][0], 11, 0xFF9DB2D6, false));
            box.addView(text(st[i][1], 13, sc[i], true));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(3), dp(8), dp(3), dp(3));
            stats.addView(box, lp);
        }
        root.addView(stats);

        root.addView(label("SHORTCUTS"));
        String[][] sh = {
            {"Downloads", "cd /sdcard/Download"},
            {"Home", "cd ~"},
            {"Storage Setup", "termux-setup-storage"},
            {"Update Packages", "pkg update && pkg upgrade -y"},
        };
        for (String[] s : sh) {
            root.addView(row(s[0], s[1], v -> { d.dismiss(); sendCommand(s[1]); }));
        }

        show(d, root);
    }

    private void runAction(int index) {
        switch (index) {
            case 0:
                mActivity.getTermuxTerminalSessionClient().addNewSession(false, null);
                break;
            case 1:
                sendCommand("clear");
                break;
            case 2:
                mActivity.getTermuxTerminalViewClient().onToggleSoftKeyboardRequest();
                break;
            case 3:
                mActivity.reloadActivityStyling(true);
                break;
            case 4:
                ActivityUtils.startActivity(mActivity, new Intent(mActivity, SettingsActivity.class));
                break;
            case 5:
                mActivity.finish();
                break;
            default:
        }
    }

    private void sendCommand(String command) {
        TerminalSession session = mActivity.getCurrentSession();
        if (session != null) session.write(command + "\n");
    }

    // ---------------------------------------------------------------- Themes

    private void showThemes() {
        final Dialog d = newDialog();
        buildThemes(d);
        d.show();
        sizeWindow(d);
    }

    private void buildThemes(final Dialog d) {
        LinearLayout root = sheetRoot();
        root.addView(header(d, "Themes"));

        for (int i = 0; i < THEMES.length; i++) {
            final int index = i;
            LinearLayout row = new LinearLayout(mActivity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(14), dp(14), dp(14));
            boolean active = i == mTheme;
            int a = (Integer) THEMES[i][1];
            row.setBackground(solid(active ? withAlpha(a, 0x33) : 0x22FFFFFF, 14, active ? a : 0x33FFFFFF));

            View d1 = dot((Integer) THEMES[i][1]);
            View d2 = dot((Integer) THEMES[i][2]);
            LinearLayout dots = new LinearLayout(mActivity);
            dots.addView(d1, new LinearLayout.LayoutParams(dp(20), dp(20)));
            LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(dp(20), dp(20));
            l2.setMargins(-dp(6), 0, 0, 0);
            dots.addView(d2, l2);
            row.addView(dots);

            TextView name = text((String) THEMES[i][0], 16, 0xFFEAF2FF, false);
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            nl.setMargins(dp(14), 0, 0, 0);
            row.addView(name, nl);

            if (active) {
                TextView tag = text("Active", 12, a, true);
                tag.setPadding(dp(10), dp(3), dp(10), dp(3));
                tag.setBackground(solid(withAlpha(a, 0x22), 12, a));
                row.addView(tag);
            }

            row.setOnClickListener(v -> {
                mTheme = index;
                mPrefs.edit().putInt(KEY_THEME, index).apply();
                applyTheme();
                buildThemes(d);
                sizeWindow(d);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(4), 0, dp(4));
            root.addView(row, lp);
        }

        root.addView(label("FONT SIZE"));
        LinearLayout fs = new LinearLayout(mActivity);
        fs.setOrientation(LinearLayout.HORIZONTAL);
        TextView minus = tile("A-", 0xFF5CB8FF);
        TextView plus = tile("A+", 0xFF2EE6A8);
        minus.setOnClickListener(v -> mActivity.getTermuxTerminalViewClient().changeFontSize(false));
        plus.setOnClickListener(v -> mActivity.getTermuxTerminalViewClient().changeFontSize(true));
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(0, dp(52), 1f);
        fl.setMargins(dp(3), dp(3), dp(3), dp(3));
        fs.addView(minus, fl);
        fs.addView(plus, fl);
        root.addView(fs);

        d.setContentView(scroll(root));
    }

    // ------------------------------------------------------------ view helpers

    private Dialog newDialog() {
        Dialog d = new Dialog(mActivity);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        return d;
    }

    private void show(Dialog d, LinearLayout root) {
        d.setContentView(scroll(root));
        d.show();
        sizeWindow(d);
    }

    private void sizeWindow(Dialog d) {
        Window w = d.getWindow();
        if (w == null) return;
        int width = (int) (mActivity.getResources().getDisplayMetrics().widthPixels * 0.92f);
        w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        w.setGravity(Gravity.CENTER);
    }

    private View scroll(LinearLayout root) {
        ScrollView sv = new ScrollView(mActivity);
        sv.setBackground(gradient(bgStart(), bgEnd(), 28, withAlpha(accent(), 0xCC), GradientDrawable.Orientation.TOP_BOTTOM));
        sv.addView(root);
        return sv;
    }

    private LinearLayout sheetRoot() {
        LinearLayout l = new LinearLayout(mActivity);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(16), dp(16), dp(16), dp(16));
        return l;
    }

    private View header(final Dialog d, String title) {
        LinearLayout h = new LinearLayout(mActivity);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = text(title, 22, 0xFFEAF2FF, false);
        h.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView done = text("Done", 15, 0xFFEAF2FF, false);
        done.setPadding(dp(16), dp(8), dp(16), dp(8));
        done.setBackground(solid(0x22FFFFFF, 14, 0x66FFFFFF));
        done.setOnClickListener(v -> d.dismiss());
        h.addView(done);
        return h;
    }

    private TextView label(String s) {
        TextView t = text(s, 13, accent(), true);
        t.setLetterSpacing(0.12f);
        t.setPadding(dp(2), dp(16), 0, dp(6));
        return t;
    }

    private TextView tile(String s, int color) {
        TextView t = text(s, 14, 0xFFEAF2FF, false);
        t.setGravity(Gravity.CENTER);
        t.setBackground(gradient(withAlpha(color, 0x44), withAlpha(color, 0x11), 16, withAlpha(color, 0xAA), GradientDrawable.Orientation.TOP_BOTTOM));
        return t;
    }

    private View row(String title, String sub, View.OnClickListener click) {
        LinearLayout r = new LinearLayout(mActivity);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(dp(16), dp(12), dp(16), dp(12));
        r.setBackground(solid(0x22FFFFFF, 14, withAlpha(accent(), 0x55)));
        r.addView(text(title, 16, 0xFFEAF2FF, false));
        r.addView(text(sub, 13, 0xFF9DB2D6, false));
        r.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        r.setLayoutParams(lp);
        return r;
    }

    private View dot(int color) {
        View v = new View(mActivity);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        v.setBackground(g);
        return v;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(mActivity);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private GradientDrawable solid(int fill, int radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        g.setStroke(dp(1), stroke);
        return g;
    }

    private GradientDrawable gradient(int start, int end, int radiusDp, int stroke, GradientDrawable.Orientation o) {
        GradientDrawable g = new GradientDrawable(o, new int[] {start, end});
        g.setCornerRadius(dp(radiusDp));
        g.setStroke(dp(1), stroke);
        return g;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private int dp(int v) {
        return Math.round(v * mActivity.getResources().getDisplayMetrics().density);
    }

    // ------------------------------------------------------------------ stats

    private String ramText() {
        try {
            ActivityManager am = (ActivityManager) mActivity.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            double g = 1024d * 1024d * 1024d;
            return String.format(Locale.US, "%.1f/%.1fG", (mi.totalMem - mi.availMem) / g, mi.totalMem / g);
        } catch (Exception e) {
            return "--";
        }
    }

    private String batteryText() {
        try {
            BatteryManager bm = (BatteryManager) mActivity.getSystemService(Context.BATTERY_SERVICE);
            return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) + "%";
        } catch (Exception e) {
            return "--";
        }
    }

    private String diskText() {
        try {
            StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
            return String.format(Locale.US, "%.1fG", fs.getAvailableBytes() / (1024d * 1024d * 1024d));
        } catch (Exception e) {
            return "--";
        }
    }

    private String ipText() {
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            while (ifs != null && ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (!a.isLoopbackAddress() && a instanceof Inet4Address) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) {
        }
        return "--";
    }
}
