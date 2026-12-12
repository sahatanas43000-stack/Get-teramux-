package com.termux.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.app.ui.GetTermuxUi;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.shared.termux.terminal.TermuxTerminalSessionClientBase;
import com.termux.terminal.TerminalSession;
import com.termux.view.TerminalView;
import com.termux.view.TerminalViewClient;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Floating terminal window for Get Termux (overlay on top of other apps).
 * It reuses {@link TermuxService} sessions, so everything started here keeps running in the app.
 */
public final class TermuxFloatService extends Service implements ServiceConnection {

    public static volatile boolean sRunning = false;

    private static final String ACTION_STOP = "com.termux.float.STOP";
    private static final String CHANNEL_ID = "get_termux_float";
    private static final int NOTIFICATION_ID = 7301;
    private static final List<TerminalSession> sSessions = new ArrayList<>();

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private WindowManager mWm;
    private WindowManager.LayoutParams mParams;
    private LinearLayout mRoot;
    private LinearLayout mBody;
    private TerminalView mTerminalView;
    private TextView mSessionChip;
    private TextView mCtrlButton;
    private TextView mAltButton;
    private TermuxService mTermux;
    private int mIndex = 0;
    private boolean mCtrl = false;
    private boolean mAlt = false;
    private boolean mCollapsed = false;
    private int mExpandedHeight;
    private int mAlphaStep = 0;
    private boolean mWantIme = false;
    private int mAccent;
    private int mBgStart;
    private int mBgEnd;

    private static final float[] ALPHAS = {1.0f, 0.85f, 0.7f, 0.5f};

    private final Runnable mPoll = new Runnable() {
        @Override public void run() {
            if (mTerminalView != null && mTerminalView.getCurrentSession() != null && !mCollapsed) {
                mTerminalView.onScreenUpdated();
            }
            mHandler.postDelayed(this, 300);
        }
    };

    private final TermuxTerminalSessionClientBase mSessionClient = new TermuxTerminalSessionClientBase() {
        @Override public void onTextChanged(@NonNull TerminalSession changedSession) {
            if (mTerminalView != null && mTerminalView.getCurrentSession() == changedSession) mTerminalView.onScreenUpdated();
        }

        @Override public void onCopyTextToClipboard(@NonNull TerminalSession session, String text) {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && text != null) cm.setPrimaryClip(ClipData.newPlainText("Get Termux", text));
        }

        @Override public void onPasteTextFromClipboard(@Nullable TerminalSession session) {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || session == null || session.getEmulator() == null) return;
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return;
            CharSequence text = clip.getItemAt(0).coerceToText(TermuxFloatService.this);
            if (text != null && text.length() > 0) session.getEmulator().paste(text.toString());
        }
    };

    private final TerminalViewClient mViewClient = new TerminalViewClient() {
        @Override public float onScale(float scale) { return scale; }
        @Override public void onSingleTapUp(MotionEvent e) { focusInput(); }
        @Override public boolean shouldBackButtonBeMappedToEscape() { return false; }
        @Override public boolean shouldEnforceCharBasedInput() { return false; }
        @Override public boolean shouldUseCtrlSpaceWorkaround() { return false; }
        @Override public boolean isTerminalViewSelected() { return true; }
        @Override public void copyModeChanged(boolean copyMode) { }
        @Override public boolean onKeyDown(int keyCode, KeyEvent e, TerminalSession session) { return false; }
        @Override public boolean onKeyUp(int keyCode, KeyEvent e) { return false; }
        @Override public boolean onLongPress(MotionEvent event) { return false; }
        @Override public boolean readControlKey() { return mCtrl; }
        @Override public boolean readAltKey() { return mAlt; }
        @Override public boolean readShiftKey() { return false; }
        @Override public boolean readFnKey() { return false; }
        @Override public boolean onCodePoint(int codePoint, boolean ctrlDown, TerminalSession session) {
            if (mCtrl || mAlt) {
                mCtrl = false;
                mAlt = false;
                refreshToggles();
            }
            return false;
        }
        @Override public void onEmulatorSet() { }
        @Override public void logError(String tag, String message) { android.util.Log.e(tag, message); }
        @Override public void logWarn(String tag, String message) { android.util.Log.w(tag, message); }
        @Override public void logInfo(String tag, String message) { android.util.Log.i(tag, message); }
        @Override public void logDebug(String tag, String message) { android.util.Log.d(tag, message); }
        @Override public void logVerbose(String tag, String message) { android.util.Log.v(tag, message); }
        @Override public void logStackTraceWithMessage(String tag, String message, Exception e) { android.util.Log.e(tag, message, e); }
        @Override public void logStackTrace(String tag, Exception e) { android.util.Log.e(tag, "error", e); }
    };

    // ---------------------------------------------------------------- lifecycle

    @Override
    public void onCreate() {
        super.onCreate();
        sRunning = true;
        int[] c = GetTermuxUi.themeColors(this);
        mAccent = c[0];
        mBgStart = c[1];
        mBgEnd = c[2];
        startForeground(NOTIFICATION_ID, buildNotification());
        mWm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        try {
            buildWindow();
        } catch (Exception e) {
            Toast.makeText(this, "Float window failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
            stopSelf();
            return;
        }
        Intent i = new Intent(this, TermuxService.class);
        startService(i);
        bindService(i, this, 0);
        mHandler.postDelayed(mPoll, 300);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) stopSelf();
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        sRunning = false;
        mHandler.removeCallbacksAndMessages(null);
        if (mTermux != null) {
            for (TerminalSession s : sSessions) {
                try { s.updateTerminalSessionClient(mTermux.getTermuxTerminalSessionClient()); } catch (Exception ignored) { }
            }
            try { unbindService(this); } catch (Exception ignored) { }
            mTermux = null;
        }
        if (mRoot != null) {
            try { mWm.removeView(mRoot); } catch (Exception ignored) { }
            mRoot = null;
        }
        stopForeground(true);
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onServiceConnected(ComponentName name, IBinder binder) {
        mTermux = ((TermuxService.LocalBinder) binder).service;
        Iterator<TerminalSession> it = sSessions.iterator();
        while (it.hasNext()) if (!it.next().isRunning()) it.remove();
        if (sSessions.isEmpty()) {
            addSession();
        } else {
            for (TerminalSession s : sSessions) s.updateTerminalSessionClient(mSessionClient);
            mIndex = 0;
            attach();
        }
    }

    @Override
    public void onServiceDisconnected(ComponentName name) { mTermux = null; }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL_ID, "Floating terminal", NotificationManager.IMPORTANCE_LOW));
        }
        Intent stop = new Intent(this, TermuxFloatService.class).setAction(ACTION_STOP);
        int piFlags = Build.VERSION.SDK_INT >= 23 ? (PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT) : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent pi = PendingIntent.getService(this, 0, stop, piFlags);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL_ID) : new Notification.Builder(this);
        b.setContentTitle("Get Termux Float")
            .setContentText("Floating terminal is running. Tap to close.")
            .setSmallIcon(com.termux.R.drawable.ic_service_notification)
            .setOngoing(true)
            .setContentIntent(pi);
        return b.build();
    }

    // ----------------------------------------------------------------- sessions

    private void addSession() {
        if (mTermux == null) return;
        TermuxSession ts = mTermux.createTermuxSession(null, null, null, TermuxConstants.TERMUX_HOME_DIR_PATH, false, "Float");
        if (ts == null) {
            Toast.makeText(this, "Could not start a float session", Toast.LENGTH_SHORT).show();
            return;
        }
        TerminalSession s = ts.getTerminalSession();
        s.updateTerminalSessionClient(mSessionClient);
        sSessions.add(s);
        mIndex = sSessions.size() - 1;
        attach();
    }

    private void attach() {
        if (mTerminalView == null || sSessions.isEmpty()) return;
        if (mIndex >= sSessions.size()) mIndex = 0;
        mTerminalView.attachSession(sSessions.get(mIndex));
        mTerminalView.onScreenUpdated();
        mSessionChip.setText("S" + (mIndex + 1) + "/" + sSessions.size());
    }

    private void nextSession() {
        if (sSessions.size() < 2) return;
        mIndex = (mIndex + 1) % sSessions.size();
        attach();
    }

    // ------------------------------------------------------------------- window

    private void buildWindow() {
        mRoot = new LinearLayout(this);
        mRoot.setOrientation(LinearLayout.VERTICAL);
        mRoot.setBackground(gradient(mBgStart, mBgEnd, 18, withAlpha(mAccent, 0xCC)));
        mRoot.setPadding(dp(4), dp(4), dp(4), dp(4));
        mRoot.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_OUTSIDE) {
                mWantIme = false;
                setWindowFocusable(false);
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.hideSoftInputFromWindow(mRoot.getWindowToken(), 0);
            }
            return false;
        });

        // Title bar (drag handle)
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(6), dp(4), dp(6), dp(4));
        bar.setOnTouchListener(new DragListener());

        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageResource(com.termux.R.drawable.ic_gt_logo);
        bar.addView(logo, new LinearLayout.LayoutParams(dp(26), dp(26)));
        TextView title = text("GET TERMUX", 13, 0xFFEAF2FF, true);
        title.setSingleLine(true);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tl.setMargins(dp(6), 0, dp(4), 0);
        bar.addView(title, tl);

        mSessionChip = text("S1/1", 11, 0xFF2EE6A8, true);
        mSessionChip.setGravity(Gravity.CENTER);
        mSessionChip.setPadding(dp(6), dp(3), dp(6), dp(3));
        mSessionChip.setBackground(solid(0x222EE6A8, 8, 0x992EE6A8));
        mSessionChip.setOnClickListener(v -> nextSession());
        bar.addView(mSessionChip);

        bar.addView(barButton("+", 0xFF5CB8FF, v -> addSession()));
        bar.addView(barButton("◐", 0xFFC8D4EE, v -> cycleAlpha()));
        bar.addView(barButton("–", 0xFFFFB84D, v -> toggleCollapse()));
        bar.addView(barButton("□", 0xFF5C8CFF, v -> openApp()));
        bar.addView(barButton("✕", 0xFFFF6B8A, v -> stopSelf()));
        mRoot.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Body: terminal + keys
        mBody = new LinearLayout(this);
        mBody.setOrientation(LinearLayout.VERTICAL);

        mTerminalView = new TerminalView(this, null);
        mTerminalView.setTerminalViewClient(mViewClient);
        // Without these the view can never take input focus, so the keyboard never attaches.
        mTerminalView.setFocusable(true);
        mTerminalView.setFocusableInTouchMode(true);
        mTerminalView.setTextSize(Math.round(10 * getResources().getDisplayMetrics().density));
        mTerminalView.setBackground(solid(0xFF000000, 12, withAlpha(mAccent, 0x44)));
        LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        tvLp.setMargins(dp(2), dp(2), dp(2), dp(2));
        mBody.addView(mTerminalView, tvLp);

        LinearLayout keys = new LinearLayout(this);
        keys.setOrientation(LinearLayout.HORIZONTAL);
        keys.setGravity(Gravity.CENTER_VERTICAL);
        keys.addView(keyButton("ESC", () -> sendKey(KeyEvent.KEYCODE_ESCAPE)));
        mCtrlButton = keyButton("CTRL", () -> { mCtrl = !mCtrl; refreshToggles(); });
        keys.addView(mCtrlButton);
        mAltButton = keyButton("ALT", () -> { mAlt = !mAlt; refreshToggles(); });
        keys.addView(mAltButton);
        keys.addView(keyButton("TAB", () -> sendKey(KeyEvent.KEYCODE_TAB)));
        keys.addView(keyButton("←", () -> sendKey(KeyEvent.KEYCODE_DPAD_LEFT)));
        keys.addView(keyButton("↑", () -> sendKey(KeyEvent.KEYCODE_DPAD_UP)));
        keys.addView(keyButton("↓", () -> sendKey(KeyEvent.KEYCODE_DPAD_DOWN)));
        keys.addView(keyButton("→", () -> sendKey(KeyEvent.KEYCODE_DPAD_RIGHT)));
        keys.addView(keyButton("^C", () -> {
            if (mTerminalView.getCurrentSession() != null) mTerminalView.getCurrentSession().write("\u0003");
        }));
        TextView handle = text("◢", 18, withAlpha(mAccent, 0xCC), true);
        handle.setGravity(Gravity.CENTER);
        handle.setOnTouchListener(new ResizeListener());
        keys.addView(handle, new LinearLayout.LayoutParams(dp(30), dp(34)));
        mBody.addView(keys, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34)));

        mRoot.addView(mBody, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        int type = Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE;
        mParams = new WindowManager.LayoutParams(dp(330), dp(360), type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT);
        mParams.gravity = Gravity.TOP | Gravity.START;
        mParams.x = dp(12);
        mParams.y = dp(100);
        mParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
        mWm.addView(mRoot, mParams);
        mRoot.getViewTreeObserver().addOnWindowFocusChangeListener(hasFocus -> { if (hasFocus) showIme(); });
    }

    private void updateWindow() {
        if (mRoot == null) return;
        try { mWm.updateViewLayout(mRoot, mParams); } catch (Exception ignored) { }
    }

    private void setWindowFocusable(boolean focusable) {
        if (mParams == null) return;
        if (focusable) {
            mParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            mParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE;
        } else {
            mParams.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            mParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING | WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED;
        }
        updateWindow();
    }

    private void showIme() {
        if (mTerminalView == null || !mWantIme) return;
        mTerminalView.requestFocusFromTouch();
        mTerminalView.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(mTerminalView, InputMethodManager.SHOW_FORCED);
    }

    private void focusInput() {
        mWantIme = true;
        setWindowFocusable(true);
        // The window only gets input focus a moment after it becomes focusable, so retry a few times.
        mHandler.postDelayed(this::showIme, 80);
        mHandler.postDelayed(this::showIme, 250);
        mHandler.postDelayed(this::showIme, 600);
    }

    private void sendKey(int keyCode) {
        if (mTerminalView != null) mTerminalView.handleKeyCode(keyCode, 0);
    }

    private void cycleAlpha() {
        mAlphaStep = (mAlphaStep + 1) % ALPHAS.length;
        mParams.alpha = ALPHAS[mAlphaStep];
        updateWindow();
    }

    private void toggleCollapse() {
        mCollapsed = !mCollapsed;
        if (mCollapsed) {
            mExpandedHeight = mParams.height;
            mBody.setVisibility(View.GONE);
            mParams.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        } else {
            mBody.setVisibility(View.VISIBLE);
            mParams.height = mExpandedHeight > 0 ? mExpandedHeight : dp(360);
        }
        updateWindow();
    }

    private void openApp() {
        Intent i = new Intent(this, TermuxActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
        stopSelf();
    }

    private void refreshToggles() {
        if (mCtrlButton != null) mCtrlButton.setTextColor(mCtrl ? 0xFF2EE6A8 : 0xFFEAF2FF);
        if (mAltButton != null) mAltButton.setTextColor(mAlt ? 0xFF2EE6A8 : 0xFFEAF2FF);
    }

    // ----------------------------------------------------------------- listeners

    private final class DragListener implements View.OnTouchListener {
        private float mDownX, mDownY;
        private int mStartX, mStartY;

        @Override
        public boolean onTouch(View v, MotionEvent ev) {
            switch (ev.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    mDownX = ev.getRawX();
                    mDownY = ev.getRawY();
                    mStartX = mParams.x;
                    mStartY = mParams.y;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    mParams.x = mStartX + Math.round(ev.getRawX() - mDownX);
                    mParams.y = mStartY + Math.round(ev.getRawY() - mDownY);
                    updateWindow();
                    return true;
                default:
                    return true;
            }
        }
    }

    private final class ResizeListener implements View.OnTouchListener {
        private float mDownX, mDownY;
        private int mStartW, mStartH;

        @Override
        public boolean onTouch(View v, MotionEvent ev) {
            switch (ev.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    mDownX = ev.getRawX();
                    mDownY = ev.getRawY();
                    mStartW = mRoot.getWidth();
                    mStartH = mRoot.getHeight();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int maxW = getResources().getDisplayMetrics().widthPixels;
                    int maxH = getResources().getDisplayMetrics().heightPixels;
                    mParams.width = Math.max(dp(240), Math.min(maxW, mStartW + Math.round(ev.getRawX() - mDownX)));
                    mParams.height = Math.max(dp(200), Math.min(maxH, mStartH + Math.round(ev.getRawY() - mDownY)));
                    updateWindow();
                    return true;
                default:
                    return true;
            }
        }
    }

    // -------------------------------------------------------------- view helpers

    private TextView barButton(String label, int color, View.OnClickListener l) {
        TextView t = text(label, 14, color, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(solid(withAlpha(color, 0x22), 8, withAlpha(color, 0xAA)));
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(28), dp(28));
        lp.setMargins(dp(3), 0, 0, 0);
        t.setLayoutParams(lp);
        return t;
    }

    private TextView keyButton(String label, final Runnable action) {
        TextView t = text(label, 11, 0xFFEAF2FF, true);
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(v -> action.run());
        t.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        return t;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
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

    private GradientDrawable gradient(int start, int end, int radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {start, end});
        g.setCornerRadius(dp(radiusDp));
        g.setStroke(dp(1), stroke);
        return g;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
