package com.termux.app.ui;

import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.termux.app.TermuxActivity;
import com.termux.shared.termux.TermuxConstants;
import com.termux.terminal.TerminalSession;

import java.io.File;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

/**
 * "Get Termux" glass UI: top bar, drawer chips, Quick Hub, Python panel and Themes sheets.
 * Pure UI layer: it never changes how the terminal itself works.
 */
public final class GetTermuxUi {

    private static final String PREFS = "get_termux_ui";
    private static final String KEY_THEME = "theme";
    private static final String KEY_GLASS = "glass";
    private static final String KEY_SAVED = "saved";
    private static final String SEP_FIELD = "\u0001";
    private static final String SEP_ITEM = "\u0002";
    private static final String DEFAULT_SAVED =
        "Telegram" + SEP_FIELD + "cd /sdcard/Download/Telegram && ls -la" + SEP_ITEM +
        "Pip Updates" + SEP_FIELD + "python3 -m pip list --outdated" + SEP_ITEM +
        "Public IP" + SEP_FIELD + "curl -s https://api.ipify.org && echo";

    /** name, accent, accent2, background start, background end */
    private static final Object[][] THEMES = {
        {"Aurora Indigo", 0xFF5B8CFF, 0xFF8A5CFF, 0xFF14264A, 0xFF0A1226},
        {"Nebula Rose", 0xFFFF6FB5, 0xFF9B6CFF, 0xFF2A1740, 0xFF120A22},
        {"Jade Emerald", 0xFF2EE6A8, 0xFF3AA6FF, 0xFF0F2E2E, 0xFF081618},
        {"Solar Amber", 0xFFFFB84D, 0xFFFF6B6B, 0xFF33220F, 0xFF160F08},
        {"Titanium Ice", 0xFF5CD1FF, 0xFF4D7CFF, 0xFF14293A, 0xFF0A141E},
        {"Wallpaper Frost", 0xFF9AA8FF, 0xFFC78CFF, 0xFF1E2140, 0xFF0D0F22},
    };

    private static final String[][] PY_MODULES = {
        {"requests", "HTTP client (urllib3, certifi, idna)"},
        {"httpx", "Async & sync HTTP client"},
        {"rich", "Terminal tables, colors & syntax"},
        {"colorama", "ANSI terminal colors"},
        {"termcolor", "Colored terminal output"},
        {"pyfiglet", "ASCII banner generator"},
        {"beautifulsoup4", "HTML/XML parser (bs4)"},
        {"tqdm", "Progress bars for CLI"},
        {"pyjwt", "JWT encode & decode"},
        {"bottle", "Micro web framework"},
        {"click", "CLI command builder"},
        {"websocket-client", "WebSocket client"},
        {"dnspython", "DNS resolver toolkit"},
        {"rsa", "Pure-Python RSA crypto"},
        {"qrcode", "QR code generator"},
        {"python-dotenv", ".env config loader"},
        {"tabulate", "Pretty table formatting"},
        {"toml", "TOML file parser"},
        {"packaging", "Package version tools"},
        {"six", "Py2/3 compatibility"},
    };

    private final TermuxActivity mActivity;
    private final SharedPreferences mPrefs;
    private int mTheme;
    private int mGlass;

    private GetTermuxUi(TermuxActivity activity) {
        mActivity = activity;
        mPrefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        mTheme = Math.max(0, Math.min(THEMES.length - 1, mPrefs.getInt(KEY_THEME, 0)));
        mGlass = Math.max(20, Math.min(100, mPrefs.getInt(KEY_GLASS, 86)));
    }

    private static boolean sWakeLockRequested = false;

    /** Wire the top bar and drawer buttons of activity_termux.xml and apply the saved theme. */
    public static void setup(TermuxActivity activity) {
        GetTermuxUi ui = new GetTermuxUi(activity);
        ui.bind();
        ui.applyTheme();
        ui.keepAlive();
    }

    /** Saved theme colours {accent, background start, background end} for other windows (float). */
    public static int[] themeColors(Context context) {
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int t = Math.max(0, Math.min(THEMES.length - 1, p.getInt(KEY_THEME, 0)));
        return new int[] {(Integer) THEMES[t][1], (Integer) THEMES[t][3], (Integer) THEMES[t][4]};
    }

    /** Ask once to be exempt from battery optimisation and hold the wake lock so sessions are not killed. */
    private void keepAlive() {
        try {
            if (!sWakeLockRequested) {
                sWakeLockRequested = true;
                Intent wake = new Intent(mActivity, com.termux.app.TermuxService.class)
                    .setAction(TermuxConstants.TERMUX_APP.TERMUX_SERVICE.ACTION_WAKE_LOCK);
                mActivity.startService(wake);
            }
            if (Build.VERSION.SDK_INT >= 23 && !mPrefs.getBoolean("asked_battery", false)) {
                android.os.PowerManager pm = (android.os.PowerManager) mActivity.getSystemService(Context.POWER_SERVICE);
                if (pm != null && !pm.isIgnoringBatteryOptimizations(mActivity.getPackageName())) {
                    mPrefs.edit().putBoolean("asked_battery", true).apply();
                    new AlertDialog.Builder(mActivity, com.termux.R.style.TermuxAlertDialogStyle)
                        .setTitle("Keep Get Termux running")
                        .setMessage("Allow Get Termux to ignore battery optimisation so the terminal is not closed when the app is in the background.")
                        .setPositiveButton("Allow", (dlg, w) -> {
                            try {
                                mActivity.startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    android.net.Uri.parse("package:" + mActivity.getPackageName())));
                            } catch (Exception ignored) { }
                        })
                        .setNegativeButton("Later", null)
                        .show();
                }
            }
        } catch (Exception ignored) { }
    }

    private void click(int id, View.OnClickListener l) {
        View v = mActivity.findViewById(id);
        if (v != null) v.setOnClickListener(l);
    }

    private void bind() {
        click(com.termux.R.id.gt_menu_button, v -> mActivity.getDrawer().openDrawer(Gravity.START));
        click(com.termux.R.id.gt_hub_button, v -> showQuickHub());
        click(com.termux.R.id.gt_py_button, v -> showPython());
        click(com.termux.R.id.gt_theme_button, v -> showThemes());
        click(com.termux.R.id.gt_float_button, v -> openFloat());
        click(com.termux.R.id.gt_keys_button, v -> mActivity.toggleTerminalToolbar());

        click(com.termux.R.id.gt_drawer_float, v -> { mActivity.getDrawer().closeDrawers(); openFloat(); });
        click(com.termux.R.id.gt_drawer_python, v -> { mActivity.getDrawer().closeDrawers(); showPython(); });
        click(com.termux.R.id.gt_drawer_themes, v -> { mActivity.getDrawer().closeDrawers(); showThemes(); });
    }

    private void openFloat() {
        if (com.termux.app.TermuxFloatService.sRunning) {
            mActivity.stopService(new Intent(mActivity, com.termux.app.TermuxFloatService.class));
            return;
        }
        if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(mActivity)) {
            Toast.makeText(mActivity, "Allow \"Display over other apps\" for Get Termux, then tap Float again", Toast.LENGTH_LONG).show();
            try {
                mActivity.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + mActivity.getPackageName())));
            } catch (Exception ignored) { }
            return;
        }
        Intent i = new Intent(mActivity, com.termux.app.TermuxFloatService.class);
        if (Build.VERSION.SDK_INT >= 26) mActivity.startForegroundService(i);
        else mActivity.startService(i);
        // Send the app to the background so the floating window is visible on the home screen.
        mActivity.moveTaskToBack(true);
    }

    // ---------------------------------------------------------------- theming

    private int accent() { return (Integer) THEMES[mTheme][1]; }
    private int bgStart() { return (Integer) THEMES[mTheme][3]; }
    private int bgEnd() { return (Integer) THEMES[mTheme][4]; }
    private int glassAlpha() { return Math.round(mGlass * 255f / 100f); }

    private void applyTheme() {
        int stroke = withAlpha(accent(), 0xAA);
        int a = glassAlpha();

        View bar = mActivity.findViewById(com.termux.R.id.gt_top_bar);
        if (bar != null) bar.setBackground(gradient(withAlpha(bgStart(), a), withAlpha(bgEnd(), a), 16, stroke, GradientDrawable.Orientation.LEFT_RIGHT));

        View frame = mActivity.findViewById(com.termux.R.id.drawer_layout);
        if (frame != null) frame.setBackground(solid(withAlpha(bgEnd(), a), 18, stroke));

        View pager = mActivity.findViewById(com.termux.R.id.terminal_toolbar_view_pager);
        if (pager != null) pager.setBackground(gradient(withAlpha(bgStart(), a), withAlpha(bgEnd(), a), 18, stroke, GradientDrawable.Orientation.TOP_BOTTOM));

        View header = mActivity.findViewById(com.termux.R.id.gt_drawer_header);
        if (header != null) header.setBackground(gradient(withAlpha(bgStart(), 0xFF), withAlpha(bgEnd(), 0xFF), 20, stroke, GradientDrawable.Orientation.TL_BR));

        int[] chipIds = {com.termux.R.id.gt_menu_button, com.termux.R.id.gt_hub_button,
            com.termux.R.id.gt_theme_button, com.termux.R.id.gt_float_button, com.termux.R.id.gt_keys_button};
        for (int id : chipIds) {
            View v = mActivity.findViewById(id);
            if (v != null) v.setBackground(solid(withAlpha(bgStart(), 0xDD), 10, withAlpha(accent(), 0x66)));
        }
    }

    // ------------------------------------------------------------- Quick Hub

    private void showQuickHub() {
        final Dialog d = newDialog();
        LinearLayout root = sheetRoot();
        root.addView(header(d, "Quick Hub", "⊞", 0xFF5CB8FF));

        root.addView(label("ACTIONS"));
        String[] icons = {"⊞", "✦", "◆", "◍", "❯_", "⏻"};
        String[] names = {"New Tab", "Clear", "Python", "HTTP :8080", "Reload", "Exit"};
        int[] colors = {0xFF5CB8FF, 0xFF8A9BFF, 0xFFFFB84D, 0xFF9B7BFF, 0xFF2EE6A8, 0xFFFF6B8A};
        for (int row = 0; row < 2; row++) {
            LinearLayout r = new LinearLayout(mActivity);
            r.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < 3; col++) {
                final int i = row * 3 + col;
                TextView t = tile(icons[i], names[i], colors[i]);
                t.setOnClickListener(v -> { d.dismiss(); runAction(i); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(78), 1f);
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
            TextView val = text(st[i][1], 13, sc[i], true);
            val.setSingleLine(true);
            box.addView(val);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(3), dp(8), dp(3), dp(3));
            stats.addView(box, lp);
        }
        root.addView(stats);

        root.addView(label("SHORTCUTS"));
        root.addView(iconRow("📁", 0xFF2EE6A8, "Downloads", null, true, v -> { d.dismiss(); sendCommand("cd /sdcard/Download"); }, null));
        root.addView(iconRow("▣", 0xFF9B7BFF, "Clipboard QR", null, true, v -> { d.dismiss(); sendCommand("termux-clipboard-get | qrencode -t ANSIUTF8"); }, null));
        root.addView(iconRow("◠", 0xFF5CB8FF, "Network & Ports", null, true, v -> { d.dismiss(); sendCommand("ip -4 addr; (ss -tuln || netstat -tuln)"); }, null));
        root.addView(iconRow("⚙", 0xFFFFB84D, "Running Tasks", null, true, v -> { d.dismiss(); sendCommand("ps -ef"); }, null));

        // Saved commands
        LinearLayout savedHead = new LinearLayout(mActivity);
        savedHead.setOrientation(LinearLayout.HORIZONTAL);
        savedHead.setGravity(Gravity.CENTER_VERTICAL);
        savedHead.addView(label("SAVED"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView add = text("+ Add", 14, 0xFF2EE6A8, true);
        add.setPadding(dp(14), dp(7), dp(14), dp(7));
        add.setBackground(solid(0x222EE6A8, 14, 0xAA2EE6A8));
        add.setOnClickListener(v -> { d.dismiss(); addSaved(); });
        savedHead.addView(add);
        root.addView(savedHead);

        final List<String[]> saved = loadSaved();
        for (int i = 0; i < saved.size(); i++) {
            final int index = i;
            final String[] item = saved.get(i);
            root.addView(iconRow("▶", 0xFF7A8BFF, item[0], item[1], true,
                v -> { d.dismiss(); sendCommand(item[1]); },
                v -> {
                    saved.remove(index);
                    storeSaved(saved);
                    Toast.makeText(mActivity, "Removed " + item[0], Toast.LENGTH_SHORT).show();
                    d.dismiss();
                    showQuickHub();
                    return true;
                }));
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
                showPython();
                break;
            case 3:
                sendCommand("python3 -m http.server 8080");
                break;
            case 4:
                mActivity.reloadActivityStyling(true);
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

    private List<String[]> loadSaved() {
        String raw = mPrefs.getString(KEY_SAVED, DEFAULT_SAVED);
        List<String[]> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String item : raw.split(SEP_ITEM)) {
            String[] f = item.split(SEP_FIELD, 2);
            if (f.length == 2 && !f[0].isEmpty() && !f[1].isEmpty()) out.add(f);
        }
        return out;
    }

    private void storeSaved(List<String[]> list) {
        StringBuilder sb = new StringBuilder();
        for (String[] f : list) {
            if (sb.length() > 0) sb.append(SEP_ITEM);
            sb.append(f[0]).append(SEP_FIELD).append(f[1]);
        }
        mPrefs.edit().putString(KEY_SAVED, sb.toString()).apply();
    }

    private void addSaved() {
        LinearLayout box = new LinearLayout(mActivity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        final EditText name = new EditText(mActivity);
        name.setHint("Name");
        name.setInputType(InputType.TYPE_CLASS_TEXT);
        final EditText cmd = new EditText(mActivity);
        cmd.setHint("Command");
        cmd.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        box.addView(name);
        box.addView(cmd);
        new AlertDialog.Builder(mActivity, com.termux.R.style.TermuxAlertDialogStyle)
            .setTitle("Save command")
            .setView(box)
            .setPositiveButton("Save", (dlg, w) -> {
                String n = name.getText().toString().trim();
                String c = cmd.getText().toString().trim();
                if (!n.isEmpty() && !c.isEmpty()) {
                    List<String[]> list = loadSaved();
                    list.add(new String[] {n, c});
                    storeSaved(list);
                }
                showQuickHub();
            })
            .setNegativeButton("Cancel", (dlg, w) -> showQuickHub())
            .show();
    }

    // ---------------------------------------------------------------- Python

    private void showPython() {
        final Dialog d = newDialog();
        LinearLayout root = sheetRoot();

        LinearLayout h = new LinearLayout(mActivity);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        TextView pill = text("● Py", 14, 0xFFEAF2FF, true);
        pill.setPadding(dp(12), dp(7), dp(12), dp(7));
        pill.setBackground(solid(0x222EE6A8, 14, 0x992EE6A8));
        h.addView(pill);
        TextView title = text("Python", 22, 0xFFEAF2FF, false);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tl.setMargins(dp(12), 0, 0, 0);
        h.addView(title, tl);
        h.addView(doneButton(d));
        root.addView(h);

        boolean ready = new File(TermuxConstants.TERMUX_PREFIX_DIR_PATH + "/bin/python3").exists();
        String abi = Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "";
        TextView status = text(ready ? "Ready  •  " + abi : "Not installed  •  tap Repair to install  •  " + abi,
            15, ready ? 0xFF2EE6A8 : 0xFFFFB84D, false);
        status.setPadding(dp(2), dp(8), 0, dp(8));
        root.addView(status);

        LinearLayout r1 = new LinearLayout(mActivity);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.addView(pyButton("REPL", 0xFF2EE6A8, d, "python3"), pyLp());
        r1.addView(pyButton("Packages", 0xFF5CB8FF, d, "python3 -m pip list"), pyLp());
        r1.addView(pyButton("HTTP :8080", 0xFF9B7BFF, d, "python3 -m http.server 8080"), pyLp());
        root.addView(r1);
        LinearLayout r2 = new LinearLayout(mActivity);
        r2.setOrientation(LinearLayout.HORIZONTAL);
        r2.addView(pyButton("Info", 0xFF5CB8FF, d, "python3 -V && python3 -m pip -V"), pyLp());
        r2.addView(pyButton("Repair", 0xFFFFB84D, d, "pkg install -y python && python3 -m ensurepip --upgrade"), pyLp());
        root.addView(r2);

        root.addView(label("MODULES"));
        for (final String[] m : PY_MODULES) {
            root.addView(iconRow("⧉", 0xFF2EE6A8, m[0], m[1], true,
                v -> { d.dismiss(); sendCommand("python3 -m pip install -U " + m[0]); }, null));
        }

        show(d, root);
    }

    private TextView pyButton(String label, int color, final Dialog d, final String command) {
        TextView t = tile(null, label, color);
        t.setOnClickListener(v -> { d.dismiss(); sendCommand(command); });
        return t;
    }

    private LinearLayout.LayoutParams pyLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(52), 1f);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        return lp;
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
        root.addView(header(d, "Themes", "◐", 0xFFFF6FB5));

        for (int i = 0; i < THEMES.length; i++) {
            final int index = i;
            LinearLayout row = new LinearLayout(mActivity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(14), dp(14), dp(14));
            boolean active = i == mTheme;
            int a = (Integer) THEMES[i][1];
            row.setBackground(solid(active ? withAlpha(a, 0x33) : 0x22FFFFFF, 14, active ? a : 0x33FFFFFF));

            LinearLayout dots = new LinearLayout(mActivity);
            dots.addView(dot((Integer) THEMES[i][1]), new LinearLayout.LayoutParams(dp(20), dp(20)));
            LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(dp(20), dp(20));
            l2.setMargins(-dp(6), 0, 0, 0);
            dots.addView(dot((Integer) THEMES[i][2]), l2);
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

        final TextView glassLabel = label("GLASS  •  " + mGlass + "%");
        root.addView(glassLabel);
        SeekBar seek = new SeekBar(mActivity);
        seek.setMax(80);
        seek.setProgress(mGlass - 20);
        seek.getProgressDrawable().setTint(accent());
        seek.getThumb().setTint(accent());
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                mGlass = 20 + progress;
                glassLabel.setText("GLASS  •  " + mGlass + "%");
                applyTheme();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) {
                mPrefs.edit().putInt(KEY_GLASS, mGlass).apply();
            }
        });
        root.addView(seek);

        root.addView(label("FONT SIZE"));
        LinearLayout fs = new LinearLayout(mActivity);
        fs.setOrientation(LinearLayout.HORIZONTAL);
        TextView minus = tile(null, "A-", 0xFF5CB8FF);
        TextView plus = tile(null, "A+", 0xFF2EE6A8);
        minus.setOnClickListener(v -> mActivity.getTermuxTerminalViewClient().changeFontSize(false));
        plus.setOnClickListener(v -> mActivity.getTermuxTerminalViewClient().changeFontSize(true));
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(0, dp(52), 1f);
        fl.setMargins(dp(3), dp(3), dp(3), dp(3));
        fs.addView(minus, fl);
        LinearLayout.LayoutParams fl2 = new LinearLayout.LayoutParams(0, dp(52), 1f);
        fl2.setMargins(dp(3), dp(3), dp(3), dp(3));
        fs.addView(plus, fl2);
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

    private TextView doneButton(final Dialog d) {
        TextView done = text("Done", 15, 0xFFEAF2FF, false);
        done.setPadding(dp(16), dp(8), dp(16), dp(8));
        done.setBackground(solid(0x22FFFFFF, 14, 0x66FFFFFF));
        done.setOnClickListener(v -> d.dismiss());
        return done;
    }

    private View header(final Dialog d, String title, String icon, int iconColor) {
        LinearLayout h = new LinearLayout(mActivity);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        TextView ic = text(icon, 20, iconColor, true);
        ic.setGravity(Gravity.CENTER);
        ic.setBackground(solid(withAlpha(iconColor, 0x22), 12, withAlpha(iconColor, 0x88)));
        h.addView(ic, new LinearLayout.LayoutParams(dp(42), dp(42)));
        TextView t = text(title, 22, 0xFFEAF2FF, false);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tl.setMargins(dp(12), 0, 0, 0);
        h.addView(t, tl);
        h.addView(doneButton(d));
        return h;
    }

    private TextView label(String s) {
        TextView t = text(s, 13, accent(), true);
        t.setLetterSpacing(0.12f);
        t.setPadding(dp(2), dp(16), 0, dp(6));
        return t;
    }

    /** A coloured tile with an optional icon line above the label. */
    private TextView tile(String icon, String label, int color) {
        TextView t = text(icon == null ? label : icon + "\n" + label, 14, 0xFFEAF2FF, false);
        t.setGravity(Gravity.CENTER);
        t.setBackground(gradient(withAlpha(color, 0x44), withAlpha(color, 0x11), 16, withAlpha(color, 0xAA), GradientDrawable.Orientation.TOP_BOTTOM));
        return t;
    }

    /** A list row with a coloured icon square, title, optional subtitle and chevron. */
    private View iconRow(String icon, int color, String title, String sub, boolean chevron,
                         View.OnClickListener click, View.OnLongClickListener longClick) {
        LinearLayout r = new LinearLayout(mActivity);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(12), dp(10), dp(14), dp(10));
        r.setBackground(gradient(withAlpha(color, 0x26), withAlpha(color, 0x0C), 16, withAlpha(color, 0x77), GradientDrawable.Orientation.LEFT_RIGHT));

        TextView ic = text(icon, 18, color, true);
        ic.setGravity(Gravity.CENTER);
        ic.setBackground(solid(withAlpha(color, 0x22), 12, withAlpha(color, 0x99)));
        r.addView(ic, new LinearLayout.LayoutParams(dp(42), dp(42)));

        LinearLayout col = new LinearLayout(mActivity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text(title, 17, 0xFFEAF2FF, false));
        if (sub != null) {
            TextView s = text(sub, 13, 0xFF9DB2D6, false);
            s.setSingleLine(true);
            col.addView(s);
        }
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cl.setMargins(dp(14), 0, dp(8), 0);
        r.addView(col, cl);

        if (chevron) r.addView(text("›", 22, color, true));

        r.setOnClickListener(click);
        if (longClick != null) r.setOnLongClickListener(longClick);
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
