package com.sakura.airannounce;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.pm.ApplicationInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.HapticFeedbackConstants;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    static final String PREFERENCES_NAME = "airannounce_settings";
    static final String KEY_ENABLED = "announcements_enabled";
    static final String KEY_ALLOWED_PACKAGES = "allowed_packages";
    static final String KEY_BOOST_VOLUME = "boost_volume";
    static final String KEY_VOLUME_PERCENT = "volume_percent";
    static final String KEY_READ_APP_NAME = "read_app_name";
    static final String KEY_READ_TITLE = "read_title";
    static final String KEY_READ_BODY = "read_body";
    static final String KEY_SPEECH_RATE = "speech_rate";
    static final String KEY_BEEP = "beep_before_speech";
    static final String KEY_DND_ENABLED = "dnd_enabled";
    static final String KEY_DND_START = "dnd_start_hour";
    static final String KEY_DND_END = "dnd_end_hour";
    static final String KEY_DND_START_MIN = "dnd_start_minute";
    static final String KEY_DND_END_MIN = "dnd_end_minute";
    static final String KEY_POLL_INTERVAL = "poll_interval_ms";
    /** 智能省电轮询：按「连续零补获」次数自适应退避；关掉则严格照上面的固定档位。 */
    static final String KEY_ADAPTIVE_POLL = "adaptive_poll";
    /** 外观模式："system" 跟随系统 / "light" 浅色 / "dark" 深色。 */
    static final String KEY_THEME_MODE = "theme_mode";

    static final String THEME_SYSTEM = "system";
    static final String THEME_LIGHT = "light";
    static final String THEME_DARK = "dark";

    static final int DEFAULT_VOLUME_PERCENT = 80;
    static final int DEFAULT_SPEECH_RATE = 100;
    static final int DEFAULT_POLL_INTERVAL_MS = 5000;

    // 保留原有静态配色常量名以兼容跨类引用
    static final int ACCENT_COLOR = 0xFF32467A;
    static final int BG_COLOR = 0xFFF3F2EE;
    static final int CARD_COLOR = 0xFFFFFFFF;
    static final int TEXT_PRIMARY = 0xFF1C2029;
    static final int TEXT_SECONDARY = 0xFF5D6270;
    static final int TEXT_TERTIARY = 0xFF8C919E;
    static final int TONAL_COLOR = 0xFFECEFF7;
    static final int DIVIDER_COLOR = 0x141C2029;

    private static final int TAB_STATUS = 0;
    private static final int TAB_SOUND = 1;
    private static final int TAB_RULES = 2;
    private static final int TAB_GUARD = 3;

    static volatile boolean isForeground;
    /** 进程级三态缓存：null=未探测 / TRUE=方法存在 / FALSE=方法不存在。 */
    private static Boolean sCanUseNotificationFunctionAvailable;
    private static String sSensitiveProbeSummary = "未探测";

    private static final int REQUEST_PERMISSIONS = 1001;
    private static final int REQUEST_PICK_APPS = 1002;

    private SharedPreferences preferences;
    private final android.os.Handler uiHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable permissionAuditRunnable = this::runPermissionAudit;

    private int currentTab = TAB_STATUS;
    private boolean advancedExpanded;
    private String whitelistQuery = "";
    private List<AppEntry> cachedAppEntries;
    private boolean loadingApps;
    private TextView heroDeviceView;
    private TextView heroSubView;
    private TextView heroStateView;
    private GradientDrawable heroStateChipBg;
    private Switch enabledSwitch;
    private Button testVoiceButton;
    private GradientDrawable testVoiceBtnBg;
    private AlertDialog auditDialog;
    private ScrollView mainScrollView;
    private TextView shizukuStateLabel;
    private Button shizukuGrantButton;
    private Button shizukuApplyButton;
    private TextView shizukuDescView;
    private View shizukuControlGroup;
    private View rootGuardGroup;

    private final Switch.OnCheckedChangeListener enabledSwitchListener = (button, checked) -> {
        haptic(button);
        preferences.edit().putBoolean(KEY_ENABLED, checked).apply();
        syncKeepAlive(this);
        updateStatus();
        Toast.makeText(this, checked ? "已开启通知播报" : "已暂停通知播报", Toast.LENGTH_SHORT).show();
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener preferenceListener =
            (prefs, key) -> {
                if (KEY_ENABLED.equals(key)) {
                    runOnUiThread(MainActivity.this::updateStatus);
                }
            };
    private final rikka.shizuku.Shizuku.OnRequestPermissionResultListener shizukuPermissionListener =
            (requestCode, grantResult) -> runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                Toast.makeText(this,
                        grantResult == PackageManager.PERMISSION_GRANTED
                                ? "Shizuku 权限已授予" : "Shizuku 权限被拒绝",
                        Toast.LENGTH_SHORT).show();
                rerunShizukuRefresh();
            });
    private TextToSpeech testTts;
    private boolean testTtsReady;
    private boolean pendingSpeakAfterInit;
    private int testSavedVolume = -1;
    private boolean guidePending;

    // ---------------- 三态深色主题 Token ----------------

    private boolean isDarkTheme() {
        String mode = preferences == null
                ? THEME_SYSTEM
                : preferences.getString(KEY_THEME_MODE, THEME_SYSTEM);
        if (THEME_DARK.equals(mode)) {
            return true;
        }
        if (THEME_LIGHT.equals(mode)) {
            return false;
        }
        int uiMode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return uiMode == Configuration.UI_MODE_NIGHT_YES;
    }

    private int cBg() { return isDarkTheme() ? 0xFF101217 : 0xFFF3F2EE; }
    private int cCard() { return isDarkTheme() ? 0xFF181B22 : 0xFFFFFFFF; }
    private int cSoft() { return isDarkTheme() ? 0xFF1F232C : 0xFFF7F6F2; }
    private int cMuted() { return isDarkTheme() ? 0xFF272C38 : 0xFFEAE8E2; }
    private int cInk() { return isDarkTheme() ? 0xFFF2F3F5 : 0xFF1C2029; }
    private int cInk2() { return isDarkTheme() ? 0xFF9AA0AE : 0xFF5D6270; }
    private int cInk3() { return isDarkTheme() ? 0xFF6B7280 : 0xFF8C919E; }
    private int cAccent() { return isDarkTheme() ? 0xFF7A93D6 : 0xFF32467A; }
    private int cTonal() { return isDarkTheme() ? 0x297A93D6 : 0xFFECEFF7; }
    private int cSignal() { return isDarkTheme() ? 0xFFF27257 : 0xFFE85D3F; }
    private int cLive() { return isDarkTheme() ? 0xFF4ADE80 : 0xFF16A34A; }
    private int cLiveSoft() { return isDarkTheme() ? 0x244ADE80 : 0xFFEBF8F0; }
    private int cWarn() { return isDarkTheme() ? 0xFFFBBF24 : 0xFFD97706; }
    private int cWarnSoft() { return isDarkTheme() ? 0x26FBBF24 : 0xFFFEF5E7; }
    private int cBorder() { return isDarkTheme() ? 0x17FFFFFF : 0x171C2029; }
    private int cDivider() { return isDarkTheme() ? 0x14FFFFFF : 0x141C2029; }
    private int cDockBg() { return isDarkTheme() ? 0xF0181B22 : 0xF2FFFFFF; }

    private void applySystemBarColors() {
        Window window = getWindow();
        if (window == null) {
            return;
        }
        boolean dark = isDarkTheme();
        window.setStatusBarColor(cBg());
        window.setNavigationBarColor(cBg());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            View decor = window.getDecorView();
            int flags = decor.getSystemUiVisibility();
            if (dark) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            } else {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (dark) {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                } else {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
            }
            decor.setSystemUiVisibility(flags);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        preferences = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE);
        buildLayout();
        boolean requested = requestRuntimePermissionsIfNeeded();
        try {
            rikka.shizuku.Shizuku.addRequestPermissionResultListener(shizukuPermissionListener);
        } catch (Throwable ignored) {
        }
        if (!preferences.getBoolean(KEY_FIRST_LAUNCH_DONE, false)) {
            preferences.edit().putBoolean(KEY_FIRST_LAUNCH_DONE, true).apply();
            guidePending = true;
        }
        if (guidePending && !requested) {
            uiHandler.postDelayed(permissionAuditRunnable, 600L);
        }
    }

    static final String KEY_FIRST_LAUNCH_DONE = "first_launch_guide_done";

    private String lastPermissionSnapshot;

    private String permissionSnapshot() {
        return (hasNotificationAccess() ? "1" : "0")
                + "|" + (hasBluetoothAudioOutput(this) ? "1" : "0")
                + "|" + (isIgnoringBatteryOptimizations() ? "1" : "0")
                + "|" + sensitiveNotificationState()
                + "|" + (NotificationReaderService.isServiceRunning() ? "1" : "0")
                + "|" + (isDarkTheme() ? "D" : "L");
    }

    @Override
    protected void onResume() {
        super.onResume();
        isForeground = true;
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener);
        rerunShizukuRefresh();
        String snapshot = permissionSnapshot();
        if (lastPermissionSnapshot != null && !lastPermissionSnapshot.equals(snapshot)) {
            buildLayout();
        }
        lastPermissionSnapshot = snapshot;
        updateStatus();
        syncKeepAlive(this);
    }

    @Override
    protected void onPause() {
        super.onPause();
        isForeground = false;
        try {
            preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener);
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        isForeground = false;
        uiHandler.removeCallbacksAndMessages(null);
        try {
            preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener);
        } catch (RuntimeException ignored) {
        }
        try {
            rikka.shizuku.Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener);
        } catch (Throwable ignored) {
        }
        restoreTestVolume();
        if (testTts != null) {
            testTts.stop();
            testTts.shutdown();
        }
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_PERMISSIONS) {
            updateStatus();
            if (guidePending) {
                guidePending = false;
                runPermissionAudit();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_PICK_APPS && resultCode == RESULT_OK && data != null) {
            String packages = data.getStringExtra(AppPickerActivity.RESULT_PACKAGES);
            if (packages == null) {
                packages = "";
            }
            preferences.edit().putString(KEY_ALLOWED_PACKAGES, packages).apply();
            updateStatus();
            buildLayout();
            Toast.makeText(this, R.string.allowed_packages_saved, Toast.LENGTH_SHORT).show();
        }
    }

    // ---------------- 四栏悬浮胶囊主框架 ----------------

    private void buildLayout() {
        applySystemBarColors();
        int restoreScroll = mainScrollView == null ? 0 : mainScrollView.getScrollY();

        // 每次切栏或重建时清空旧的跨页引用
        heroDeviceView = null;
        heroSubView = null;
        heroStateView = null;
        heroStateChipBg = null;
        enabledSwitch = null;
        testVoiceButton = null;
        testVoiceBtnBg = null;
        shizukuStateLabel = null;
        shizukuGrantButton = null;
        shizukuApplyButton = null;
        shizukuDescView = null;
        shizukuControlGroup = null;
        rootGuardGroup = null;

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(cBg());
        root.setFitsSystemWindows(true);

        if (currentTab == TAB_RULES) {
            mainScrollView = null;
            ListView rulesList = buildRulesListView();
            root.addView(rulesList, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            LinearLayout content = new LinearLayout(this);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setBackgroundColor(cBg());
            // 底部留足 92dp，避免悬浮底栏遮挡任何内容
            content.setPadding(dp(18), dp(18), dp(18), dp(92));

            content.addView(createMasthead(), matchWrap());

            if (currentTab == TAB_STATUS) {
                buildStatusTab(content);
            } else if (currentTab == TAB_SOUND) {
                buildSoundTab(content);
            } else {
                buildGuardTab(content);
            }

            ScrollView scrollView = new ScrollView(this);
            mainScrollView = scrollView;
            scrollView.addView(content);
            scrollView.setFillViewport(true);
            scrollView.setVerticalScrollBarEnabled(false);
            scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);

            root.addView(scrollView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            if (restoreScroll > 0) {
                scrollView.post(() -> scrollView.scrollTo(0, restoreScroll));
            }
        }

        View dock = createFloatingDock();
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int dockWidth = Math.min(screenWidth - dp(48), dp(328));
        FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(dockWidth, dp(54));
        dockLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        dockLp.bottomMargin = dp(16);
        root.addView(dock, dockLp);

        setContentView(root);
        updateStatus();
    }

    private View createMasthead() {
        TextView title = new TextView(this);
        if (currentTab == TAB_STATUS) {
            title.setText(R.string.title);
        } else if (currentTab == TAB_SOUND) {
            title.setText("播报与声音");
        } else if (currentTab == TAB_RULES) {
            title.setText("勿扰与白名单");
        } else {
            title.setText("后台与守护");
        }
        title.setTextSize(22);
        title.setTextColor(cInk());
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setPadding(dp(2), dp(2), dp(2), dp(14));
        return title;
    }

    private View createFloatingDock() {
        LinearLayout dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dock.setPadding(dp(4), dp(4), dp(4), dp(4));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cDockBg());
        bg.setCornerRadius(dp(27));
        bg.setStroke(dp(1), cBorder());
        dock.setBackground(bg);
        dock.setElevation(dp(6));

        String[] labels = {"状态", "声音", "规则", "守护"};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            boolean active = currentTab == idx;
            int fg = active ? cAccent() : cInk2();

            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            GradientDrawable pill = new GradientDrawable();
            pill.setColor(active ? cTonal() : Color.TRANSPARENT);
            pill.setCornerRadius(dp(23));
            item.setBackground(wrapRipple(pill, dp(23)));

            DockIconView icon = new DockIconView(this, idx, fg);
            item.addView(icon, new LinearLayout.LayoutParams(dp(18), dp(18)));

            TextView tab = new TextView(this);
            tab.setText(labels[i]);
            tab.setTextSize(10.5f);
            tab.setGravity(Gravity.CENTER);
            tab.setSingleLine(true);
            tab.setIncludeFontPadding(false);
            tab.setTextColor(fg);
            tab.setTypeface(null, active ? android.graphics.Typeface.BOLD
                    : android.graphics.Typeface.NORMAL);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tLp.topMargin = dp(3);
            item.addView(tab, tLp);

            item.setOnClickListener(v -> {
                haptic(v);
                if (currentTab != idx) {
                    currentTab = idx;
                    if (mainScrollView != null) {
                        mainScrollView.scrollTo(0, 0);
                    }
                    buildLayout();
                }
            });
            dock.addView(item, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        }
        return dock;
    }

    /** 纯 Java Canvas 细线矢量底栏图标（耳机 / 声音 / 规则 / 守护），零 XML 依赖。 */
    private final class DockIconView extends View {
        private final int tabIndex;
        private final android.graphics.Paint paint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        private final android.graphics.RectF rect = new android.graphics.RectF();

        DockIconView(Context context, int tabIndex, int color) {
            super(context);
            this.tabIndex = tabIndex;
            paint.setColor(color);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            paint.setStrokeWidth(getResources().getDisplayMetrics().density * 1.65f);
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) {
                return;
            }
            float s = Math.min(w, h) / 24f;
            float ox = (w - 24f * s) / 2f;
            float oy = (h - 24f * s) / 2f;
            canvas.save();
            canvas.translate(ox, oy);

            if (tabIndex == TAB_STATUS) {
                // 耳机图标
                rect.set(3f * s, 3f * s, 21f * s, 21f * s);
                canvas.drawArc(rect, 180f, 180f, false, paint);
                canvas.drawLine(3f * s, 12f * s, 3f * s, 18f * s, paint);
                canvas.drawLine(21f * s, 12f * s, 21f * s, 18f * s, paint);
                rect.set(3f * s, 14f * s, 7f * s, 20.5f * s);
                canvas.drawRoundRect(rect, 2f * s, 2f * s, paint);
                rect.set(17f * s, 14f * s, 21f * s, 20.5f * s);
                canvas.drawRoundRect(rect, 2f * s, 2f * s, paint);
            } else if (tabIndex == TAB_SOUND) {
                // 扬声器 + 声波
                path.reset();
                path.moveTo(3f * s, 9.5f * s);
                path.lineTo(7f * s, 9.5f * s);
                path.lineTo(12f * s, 5f * s);
                path.lineTo(12f * s, 19f * s);
                path.lineTo(7f * s, 14.5f * s);
                path.lineTo(3f * s, 14.5f * s);
                path.close();
                canvas.drawPath(path, paint);
                rect.set(11.5f * s, 8f * s, 17.5f * s, 16f * s);
                canvas.drawArc(rect, -45f, 90f, false, paint);
                rect.set(12.5f * s, 5f * s, 21f * s, 19f * s);
                canvas.drawArc(rect, -45f, 90f, false, paint);
            } else if (tabIndex == TAB_RULES) {
                // 规则三条横线
                canvas.drawLine(4f * s, 6.5f * s, 20f * s, 6.5f * s, paint);
                canvas.drawLine(4f * s, 12f * s, 15f * s, 12f * s, paint);
                canvas.drawLine(4f * s, 17.5f * s, 18f * s, 17.5f * s, paint);
            } else {
                // 守护盾牌
                path.reset();
                path.moveTo(12f * s, 3f * s);
                path.lineTo(19.5f * s, 6f * s);
                path.lineTo(19.5f * s, 12f * s);
                path.cubicTo(19.5f * s, 16.8f * s, 16.2f * s, 19.8f * s, 12f * s, 21.2f * s);
                path.cubicTo(7.8f * s, 19.8f * s, 4.5f * s, 16.8f * s, 4.5f * s, 12f * s);
                path.lineTo(4.5f * s, 6f * s);
                path.close();
                canvas.drawPath(path, paint);
            }

            canvas.restore();
        }
    }

    // ---------------- TAB 1: 状态 ----------------

    private void buildStatusTab(LinearLayout parent) {
        parent.addView(createStatusHeroCard(), matchWrap());

        LinearLayout.LayoutParams permLp = matchWrap();
        permLp.topMargin = dp(12);
        parent.addView(createPermissionSection(), permLp);

        testVoiceBtnBg = new GradientDrawable();
        testVoiceBtnBg.setColor(cSignal());
        testVoiceBtnBg.setCornerRadius(dp(14));

        Button testBtn = new Button(this);
        testBtn.setText(R.string.test_voice);
        testBtn.setTextColor(0xFFFFFFFF);
        testBtn.setTextSize(14);
        testBtn.setTypeface(null, android.graphics.Typeface.BOLD);
        testBtn.setAllCaps(false);
        testBtn.setBackground(wrapRipple(testVoiceBtnBg, dp(14)));
        testBtn.setMinHeight(dp(48));
        testBtn.setMinimumHeight(dp(48));
        testBtn.setStateListAnimator(null);
        testBtn.setOnClickListener(v -> {
            haptic(v);
            boolean bt = hasBluetoothAudioOutput(this);
            Toast.makeText(this, bt
                    ? "正在通过 " + getConnectedBluetoothDeviceName(this) + " 播报测试语音…"
                    : "未连接蓝牙耳机，已通过外放试听…", Toast.LENGTH_SHORT).show();
            speakTestMessage();
        });
        testVoiceButton = testBtn;

        LinearLayout.LayoutParams testLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        testLp.topMargin = dp(14);
        parent.addView(testBtn, testLp);
    }

    private View createStatusHeroCard() {
        LinearLayout card = createCard(cCard(), dp(16));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView device = new TextView(this);
        device.setText(getConnectedBluetoothDeviceName(this));
        device.setTextSize(20);
        device.setTextColor(cInk());
        device.setTypeface(null, android.graphics.Typeface.BOLD);
        device.setSingleLine(true);
        device.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heroDeviceView = device;
        topRow.addView(device, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView state = new TextView(this);
        state.setTextSize(12);
        state.setTypeface(null, android.graphics.Typeface.BOLD);
        heroStateChipBg = new GradientDrawable();
        heroStateChipBg.setCornerRadius(dp(999));
        heroStateChipBg.setColor(cTonal());
        state.setBackground(heroStateChipBg);
        state.setTextColor(cAccent());
        state.setPadding(dp(10), dp(4), dp(10), dp(4));
        state.setText("等待耳机");
        heroStateView = state;
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipLp.leftMargin = dp(10);
        topRow.addView(state, chipLp);
        card.addView(topRow, matchWrap());

        TextView sub = new TextView(this);
        sub.setTextSize(12);
        sub.setTextColor(cInk2());
        sub.setPadding(0, dp(4), 0, dp(12));
        heroSubView = sub;
        card.addView(sub, matchWrap());

        card.addView(createFullDivider());

        LinearLayout switchRow = new LinearLayout(this);
        switchRow.setOrientation(LinearLayout.HORIZONTAL);
        switchRow.setGravity(Gravity.CENTER_VERTICAL);
        switchRow.setMinimumHeight(dp(52));
        switchRow.setPadding(0, dp(8), 0, dp(2));

        TextView switchTitle = new TextView(this);
        switchTitle.setText(R.string.enable_announcements);
        switchTitle.setTextSize(16);
        switchTitle.setTextColor(cInk());
        switchTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        switchRow.addView(switchTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        enabledSwitch = new Switch(this);
        enabledSwitch.setChecked(preferences.getBoolean(KEY_ENABLED, true));
        enabledSwitch.setOnCheckedChangeListener(enabledSwitchListener);
        switchRow.addView(enabledSwitch);

        card.addView(switchRow, matchWrap());
        return card;
    }

    private View createPermissionSection() {
        boolean access = hasNotificationAccess();
        boolean battery = isIgnoringBatteryOptimizations();
        boolean android15 = Build.VERSION.SDK_INT >= 35;
        int sensitiveState = sensitiveNotificationState();
        boolean sensitiveNeedsAction = android15 && sensitiveState != 1;

        boolean allReady = access && battery && !sensitiveNeedsAction;
        LinearLayout card = createCard(cCard(), dp(16));

        if (allReady) {
            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setColor(cCard());
            cardBg.setCornerRadius(dp(16));
            cardBg.setStroke(dp(1), cBorder());
            card.setBackground(wrapRipple(cardBg, dp(16)));
            card.setClickable(true);
            card.setOnClickListener(v -> {
                haptic(v);
                runPermissionAudit();
            });

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(44));

            View dot = createStatusDot(cLive());
            LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
            dotLp.rightMargin = dp(10);
            row.addView(dot, dotLp);

            TextView summary = new TextView(this);
            summary.setText("系统权限已就绪");
            summary.setTextSize(14);
            summary.setTextColor(cInk());
            summary.setTypeface(null, android.graphics.Typeface.BOLD);
            row.addView(summary, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView detail = new TextView(this);
            detail.setText("查看 ›");
            detail.setTextSize(12);
            detail.setTextColor(cInk3());
            row.addView(detail);

            card.addView(row, matchWrap());
            return card;
        }

        TextView header = new TextView(this);
        header.setText("待处理权限");
        header.setTextSize(12);
        header.setTextColor(cWarn());
        header.setTypeface(null, android.graphics.Typeface.BOLD);
        header.setPadding(0, 0, 0, dp(6));
        card.addView(header, matchWrap());

        boolean first = true;
        if (!access) {
            card.addView(createPermissionIssueRow(
                    "通知读取权限未开启",
                    "未授权时无法读取通知栏内容",
                    "去开启",
                    this::openNotificationSettings));
            first = false;
        }
        if (!battery) {
            if (!first) {
                card.addView(createFullDivider());
            }
            card.addView(createPermissionIssueRow(
                    "电池优化未豁免",
                    "后台可能被系统省电策略限制",
                    "去设置",
                    this::requestIgnoreBatteryOptimizations));
            first = false;
        }
        if (sensitiveNeedsAction) {
            if (!first) {
                card.addView(createFullDivider());
            }
            String desc = sensitiveState == -1
                    ? "已被禁止，微信、QQ 等聊天通知无法读取"
                    : "系统未公开检测状态，若聊天无法播报请点此开启";
            card.addView(createPermissionIssueRow(
                    "敏感通知权限（Android 15+）",
                    desc,
                    "去开启",
                    this::openSensitiveNotificationSettings));
        }

        return card;
    }

    private View createPermissionIssueRow(String title, String desc, String actionText,
            Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.setPadding(0, dp(8), 0, dp(8));
        row.setClickable(true);
        applyRipple(row);
        row.setOnClickListener(v -> {
            haptic(v);
            if (action != null) {
                action.run();
            }
        });

        View dot = createStatusDot(cWarn());
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotLp.rightMargin = dp(10);
        row.addView(dot, dotLp);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(14);
        t.setTextColor(cInk());
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        textCol.addView(t);

        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(12);
        d.setTextColor(cInk2());
        d.setPadding(0, dp(2), 0, 0);
        textCol.addView(d);

        row.addView(textCol, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView cta = new TextView(this);
        cta.setText(actionText + " ›");
        cta.setTextSize(12);
        cta.setTextColor(cWarn());
        cta.setTypeface(null, android.graphics.Typeface.BOLD);
        LinearLayout.LayoutParams ctaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ctaLp.leftMargin = dp(8);
        row.addView(cta, ctaLp);

        return row;
    }

    private void setTestSpeakingUi(boolean speaking) {
        if (testVoiceButton == null || testVoiceBtnBg == null) {
            return;
        }
        if (speaking) {
            testVoiceButton.setText("正在播报测试语音…");
            testVoiceBtnBg.setColor(cAccent());
        } else {
            testVoiceButton.setText(R.string.test_voice);
            testVoiceBtnBg.setColor(cSignal());
        }
    }

    // ---------------- TAB 2: 声音 ----------------

    private void buildSoundTab(LinearLayout parent) {
        LinearLayout contentCard = createCard(cCard(), dp(16));

        TextView previewLabel = new TextView(this);
        previewLabel.setText("播报效果预览（示例）");
        previewLabel.setTextSize(12);
        previewLabel.setTextColor(cInk3());
        previewLabel.setPadding(0, 0, 0, dp(4));
        contentCard.addView(previewLabel, matchWrap());

        LinearLayout quoteWrap = new LinearLayout(this);
        quoteWrap.setOrientation(LinearLayout.HORIZONTAL);
        quoteWrap.setPadding(0, dp(2), 0, dp(10));

        View accentBar = new View(this);
        accentBar.setBackgroundColor(cSignal());
        quoteWrap.addView(accentBar, new LinearLayout.LayoutParams(
                dp(3), ViewGroup.LayoutParams.MATCH_PARENT));

        final TextView previewText = new TextView(this);
        previewText.setTextSize(14);
        previewText.setTextColor(cInk());
        previewText.setTypeface(null, android.graphics.Typeface.BOLD);
        previewText.setPadding(dp(10), dp(2), 0, dp(2));
        quoteWrap.addView(previewText, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        contentCard.addView(quoteWrap, matchWrap());

        Runnable refreshPreview = () -> previewText.setText(buildSampleAnnouncementPreview());
        refreshPreview.run();

        addSwitch(contentCard, R.string.read_app_name, KEY_READ_APP_NAME, true, refreshPreview);
        addSwitch(contentCard, R.string.read_title, KEY_READ_TITLE, true, refreshPreview);
        addSwitch(contentCard, R.string.read_body, KEY_READ_BODY, true, refreshPreview);
        parent.addView(contentCard, matchWrap());

        LinearLayout voiceCard = createCard(cCard(), dp(16));
        TextView rateLabel = addValueLabel(voiceCard);
        addSeekBar(voiceCard, KEY_SPEECH_RATE, DEFAULT_SPEECH_RATE, 200, value ->
                rateLabel.setText(getString(R.string.speech_rate_label, value)));

        TextView volumeLabel = addValueLabel(voiceCard);
        addSeekBar(voiceCard, KEY_VOLUME_PERCENT, DEFAULT_VOLUME_PERCENT, 100, value ->
                volumeLabel.setText(getString(R.string.volume_label, value)));

        addSwitch(voiceCard, R.string.boost_volume_title, KEY_BOOST_VOLUME, true);
        addSwitch(voiceCard, R.string.beep_before_speech, KEY_BEEP, true);
        voiceCard.addView(createFullDivider());

        LinearLayout ttsRow = new LinearLayout(this);
        ttsRow.setOrientation(LinearLayout.HORIZONTAL);
        ttsRow.setGravity(Gravity.CENTER_VERTICAL);
        ttsRow.setMinimumHeight(dp(48));
        ttsRow.setClickable(true);
        applyRipple(ttsRow);
        ttsRow.setOnClickListener(v -> {
            haptic(v);
            openTtsSettings();
        });

        TextView ttsLbl = new TextView(this);
        ttsLbl.setText("系统 TTS 语音引擎设置");
        ttsLbl.setTextSize(14);
        ttsLbl.setTextColor(cInk());
        ttsLbl.setTypeface(null, android.graphics.Typeface.BOLD);
        ttsRow.addView(ttsLbl, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView ttsCta = new TextView(this);
        ttsCta.setText("去设置 ›");
        ttsCta.setTextSize(12);
        ttsCta.setTextColor(cAccent());
        ttsCta.setTypeface(null, android.graphics.Typeface.BOLD);
        ttsRow.addView(ttsCta);
        voiceCard.addView(ttsRow, matchWrap());

        LinearLayout.LayoutParams vcLp = matchWrap();
        vcLp.topMargin = dp(12);
        parent.addView(voiceCard, vcLp);
    }

    private String buildSampleAnnouncementPreview() {
        boolean readApp = preferences.getBoolean(KEY_READ_APP_NAME, true);
        boolean readTitle = preferences.getBoolean(KEY_READ_TITLE, true);
        boolean readBody = preferences.getBoolean(KEY_READ_BODY, true);
        StringBuilder sb = new StringBuilder();
        if (readApp) {
            sb.append("微信");
        }
        if (readTitle) {
            if (sb.length() > 0) {
                sb.append("，");
            }
            sb.append("联系人");
        }
        if (readBody) {
            if (sb.length() > 0) {
                sb.append("：");
            }
            sb.append("这是一条播报效果示例。");
        }
        return sb.length() == 0 ? "（三项均已关闭，收到通知将不朗读）" : "“" + sb.toString() + "”";
    }

    private void openTtsSettings() {
        try {
            Intent intent = new Intent("com.android.settings.TTS_SETTINGS");
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (RuntimeException exception) {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (RuntimeException ignored) {
                Toast.makeText(this, "无法打开系统 TTS 设置", Toast.LENGTH_SHORT).show();
            }
        }
    }

    // ---------------- TAB 3: 规则（分钟级勿扰 + 遵循 HTML 设计的内嵌暗黑适配白名单） ----------------

    private static final class AppEntry {
        final String name;
        final String pkg;
        final Drawable icon;

        AppEntry(String name, String pkg, Drawable icon) {
            this.name = name;
            this.pkg = pkg;
            this.icon = icon;
        }
    }

    private ListView buildRulesListView() {
        final ListView listView = new ListView(this);
        listView.setBackgroundColor(cBg());
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setVerticalScrollBarEnabled(false);
        listView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        listView.setClipToPadding(false);

        // ---- Header: 标题 + 勿扰卡片 + 白名单标题与搜索框 ----
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(18), dp(18), dp(18), dp(6));
        header.addView(createMasthead(), matchWrap());

        LinearLayout dndCard = createCard(cCard(), dp(16));
        addSwitch(dndCard, R.string.dnd_enabled, KEY_DND_ENABLED, false, () -> {
            boolean on = preferences.getBoolean(KEY_DND_ENABLED, false);
            Toast.makeText(this, on ? "勿扰时段已开启" : "勿扰时段已关闭", Toast.LENGTH_SHORT).show();
            buildLayout();
        });

        int startH = preferences.getInt(KEY_DND_START, 23);
        int startM = preferences.getInt(KEY_DND_START_MIN, 0);
        int endH = preferences.getInt(KEY_DND_END, 7);
        int endM = preferences.getInt(KEY_DND_END_MIN, 0);

        LinearLayout timeRow = new LinearLayout(this);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams timeLp = matchWrap();
        timeLp.topMargin = dp(6);
        timeLp.bottomMargin = dp(10);

        Button startBtn = createTimeDisplayButton("开始时间", formatTime(startH, startM));
        startBtn.setOnClickListener(v -> {
            haptic(v);
            showMinuteTimePickerDialog(true);
        });
        Button endBtn = createTimeDisplayButton("结束时间", formatTime(endH, endM));
        endBtn.setOnClickListener(v -> {
            haptic(v);
            showMinuteTimePickerDialog(false);
        });

        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, dp(54), 1f);
        sLp.rightMargin = dp(10);
        timeRow.addView(startBtn, sLp);
        timeRow.addView(endBtn, new LinearLayout.LayoutParams(0, dp(54), 1f));
        dndCard.addView(timeRow, timeLp);

        dndCard.addView(createQuietBandView(startH * 60 + startM, endH * 60 + endM),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(12)));

        TextView dndDesc = new TextView(this);
        boolean dndOn = preferences.getBoolean(KEY_DND_ENABLED, false);
        dndDesc.setText((dndOn ? "已开启 · " : "未开启 · ")
                + formatTime(startH, startM) + " 至 " + formatTime(endH, endM) + "（精确到分钟）");
        dndDesc.setTextSize(12);
        dndDesc.setTextColor(cInk2());
        dndDesc.setPadding(0, dp(8), 0, 0);
        dndCard.addView(dndDesc, matchWrap());
        header.addView(dndCard, matchWrap());

        // 白名单顶部卡片头（与下方应用列表融为一体，包名默认隐藏）
        LinearLayout wlHeaderBox = new LinearLayout(this);
        wlHeaderBox.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable wlTopBg = new GradientDrawable();
        wlTopBg.setColor(cCard());
        wlTopBg.setCornerRadii(new float[]{
                dp(16), dp(16), dp(16), dp(16), 0, 0, 0, 0});
        wlTopBg.setStroke(dp(1), cBorder());
        wlHeaderBox.setBackground(wlTopBg);
        wlHeaderBox.setPadding(dp(16), dp(14), dp(16), dp(10));

        final TextView wlTitle = new TextView(this);
        wlTitle.setTextSize(16);
        wlTitle.setTextColor(cInk());
        wlTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        wlHeaderBox.addView(wlTitle, matchWrap());

        TextView wlHint = new TextView(this);
        wlHint.setText("空白名单代表播报全部应用；包名默认隐藏，点击下方应用即可勾选。");
        wlHint.setTextSize(12);
        wlHint.setTextColor(cInk2());
        wlHint.setPadding(0, dp(4), 0, dp(10));
        wlHeaderBox.addView(wlHint, matchWrap());

        EditText searchInput = new EditText(this);
        searchInput.setHint("搜索应用名称…");
        searchInput.setText(whitelistQuery);
        searchInput.setTextSize(14);
        searchInput.setTextColor(cInk());
        searchInput.setHintTextColor(cInk3());
        searchInput.setSingleLine(true);
        searchInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable searchBg = new GradientDrawable();
        searchBg.setColor(cSoft());
        searchBg.setCornerRadius(dp(12));
        searchBg.setStroke(dp(1), cBorder());
        searchInput.setBackground(searchBg);
        wlHeaderBox.addView(searchInput, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));

        LinearLayout.LayoutParams wlHeadLp = matchWrap();
        wlHeadLp.topMargin = dp(12);
        header.addView(wlHeaderBox, wlHeadLp);
        listView.addHeaderView(header, null, false);

        // ---- Footer: 次级操作（手动编辑包名 + 恢复全部应用） + 悬浮底栏避让留白 ----
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setPadding(dp(18), 0, dp(18), dp(92));

        LinearLayout wlFootBox = new LinearLayout(this);
        wlFootBox.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable wlFootBg = new GradientDrawable();
        wlFootBg.setColor(cCard());
        wlFootBg.setCornerRadii(new float[]{
                0, 0, 0, 0, dp(16), dp(16), dp(16), dp(16)});
        wlFootBg.setStroke(dp(1), cBorder());
        wlFootBox.setBackground(wlFootBg);
        wlFootBox.setPadding(dp(16), dp(12), dp(16), dp(14));

        Button manualBtn = createOutlineButton("手动编辑包名", this::showManualPackageDialog);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        mLp.rightMargin = dp(10);
        wlFootBox.addView(manualBtn, mLp);

        Button restoreBtn = createOutlineButton("恢复全部应用", () -> {
            if (getWhitelistCount() == 0) {
                Toast.makeText(this, "当前已为全部应用播报", Toast.LENGTH_SHORT).show();
                return;
            }
            showConfirmRestoreAllAppsDialog();
        });
        wlFootBox.addView(restoreBtn, new LinearLayout.LayoutParams(0, dp(44), 1f));
        footer.addView(wlFootBox, matchWrap());
        listView.addFooterView(footer, null, false);

        // ---- Adapter: 仅展示图标、名称与勾选状态（遵循 HTML 设计与深色模式） ----
        final java.util.Set<String> selectedSet = loadWhitelistSet();
        final List<AppEntry> displayList = new ArrayList<>();

        final Runnable updateTitle = () -> {
            int c = selectedSet.size();
            wlTitle.setText(c == 0 ? "播报白名单（当前播报全部应用）"
                    : "播报白名单（已选 " + c + " 个）");
        };
        updateTitle.run();

        final BaseAdapter adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return displayList.isEmpty() ? 1 : displayList.size();
            }

            @Override
            public Object getItem(int position) {
                return displayList.isEmpty() ? null : displayList.get(position);
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                if (displayList.isEmpty()) {
                    LinearLayout emptyWrap = new LinearLayout(MainActivity.this);
                    emptyWrap.setPadding(dp(18), 0, dp(18), 0);
                    TextView tv = new TextView(MainActivity.this);
                    tv.setBackgroundColor(cCard());
                    tv.setText(cachedAppEntries == null ? "正在加载已安装应用…" : "没有匹配的应用");
                    tv.setTextSize(13);
                    tv.setTextColor(cInk3());
                    tv.setGravity(Gravity.CENTER);
                    tv.setPadding(dp(16), dp(22), dp(16), dp(22));
                    emptyWrap.addView(tv, matchWrap());
                    return emptyWrap;
                }

                final AppEntry item = displayList.get(position);
                final boolean checked = selectedSet.contains(item.pkg);

                LinearLayout outer = new LinearLayout(MainActivity.this);
                outer.setOrientation(LinearLayout.VERTICAL);
                outer.setPadding(dp(18), 0, dp(18), 0);

                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(dp(54));
                row.setPadding(dp(16), dp(8), dp(16), dp(8));
                GradientDrawable rowBg = new GradientDrawable();
                rowBg.setColor(cCard());
                row.setBackground(wrapRipple(rowBg, 0));

                ImageView iconView = new ImageView(MainActivity.this);
                iconView.setImageDrawable(item.icon);
                iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
                LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(dp(34), dp(34));
                icLp.rightMargin = dp(12);
                row.addView(iconView, icLp);

                TextView nameView = new TextView(MainActivity.this);
                nameView.setText(item.name);
                nameView.setTextSize(14);
                nameView.setTextColor(cInk());
                nameView.setTypeface(null, checked ? android.graphics.Typeface.BOLD
                        : android.graphics.Typeface.NORMAL);
                nameView.setSingleLine(true);
                nameView.setEllipsize(android.text.TextUtils.TruncateAt.END);
                row.addView(nameView, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView checkBadge = new TextView(MainActivity.this);
                checkBadge.setGravity(Gravity.CENTER);
                checkBadge.setText(checked ? "✓" : "");
                checkBadge.setTextSize(12);
                checkBadge.setTypeface(null, android.graphics.Typeface.BOLD);
                checkBadge.setTextColor(0xFFFFFFFF);
                GradientDrawable cbBg = new GradientDrawable();
                cbBg.setShape(GradientDrawable.OVAL);
                if (checked) {
                    cbBg.setColor(cAccent());
                } else {
                    cbBg.setColor(Color.TRANSPARENT);
                    cbBg.setStroke(dp(2), cBorder());
                }
                checkBadge.setBackground(cbBg);
                row.addView(checkBadge, new LinearLayout.LayoutParams(dp(22), dp(22)));

                row.setOnClickListener(v -> {
                    haptic(v);
                    if (selectedSet.contains(item.pkg)) {
                        selectedSet.remove(item.pkg);
                    } else {
                        selectedSet.add(item.pkg);
                    }
                    saveWhitelistSet(selectedSet);
                    updateTitle.run();
                    notifyDataSetChanged();
                    Toast.makeText(MainActivity.this,
                            selectedSet.contains(item.pkg)
                                    ? "已加入白名单：" + item.name
                                    : (selectedSet.isEmpty()
                                    ? "已移出；当前白名单为空，将播报全部应用"
                                    : "已移出白名单：" + item.name),
                            Toast.LENGTH_SHORT).show();
                });

                outer.addView(row, matchWrap());
                if (position < displayList.size() - 1) {
                    View div = new View(MainActivity.this);
                    div.setBackgroundColor(cDivider());
                    LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
                    dLp.leftMargin = dp(16);
                    dLp.rightMargin = dp(16);
                    outer.addView(div, dLp);
                }
                return outer;
            }
        };

        final Runnable applyFilter = () -> {
            displayList.clear();
            if (cachedAppEntries != null) {
                String q = whitelistQuery == null ? "" : whitelistQuery.trim().toLowerCase(java.util.Locale.ROOT);
                for (AppEntry e : cachedAppEntries) {
                    if (q.isEmpty() || e.name.toLowerCase(java.util.Locale.ROOT).contains(q)) {
                        displayList.add(e);
                    }
                }
            }
            adapter.notifyDataSetChanged();
        };

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                whitelistQuery = s == null ? "" : s.toString();
                applyFilter.run();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        listView.setAdapter(adapter);
        if (cachedAppEntries != null) {
            applyFilter.run();
        } else {
            loadInstalledAppsAsync(selectedSet, applyFilter);
        }
        return listView;
    }

    private java.util.Set<String> loadWhitelistSet() {
        java.util.Set<String> set = new java.util.LinkedHashSet<>();
        String raw = preferences.getString(KEY_ALLOWED_PACKAGES, "");
        if (raw != null && !raw.trim().isEmpty()) {
            for (String s : raw.split(",")) {
                String t = s.trim();
                if (!t.isEmpty()) {
                    set.add(t);
                }
            }
        }
        return set;
    }

    private void saveWhitelistSet(java.util.Set<String> set) {
        StringBuilder sb = new StringBuilder();
        for (String pkg : set) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(pkg);
        }
        preferences.edit().putString(KEY_ALLOWED_PACKAGES, sb.toString()).apply();
    }

    private void loadInstalledAppsAsync(final java.util.Set<String> selectedSet,
            final Runnable onLoaded) {
        if (loadingApps) {
            return;
        }
        loadingApps = true;
        new Thread(() -> {
            PackageManager pm = getPackageManager();
            List<ApplicationInfo> installed = pm.getInstalledApplications(0);
            final List<AppEntry> loaded = new ArrayList<>();
            String selfPkg = getPackageName();
            for (ApplicationInfo ai : installed) {
                if (selfPkg.equals(ai.packageName)) {
                    continue;
                }
                boolean hasLauncher = pm.getLaunchIntentForPackage(ai.packageName) != null;
                if (!hasLauncher && !selectedSet.contains(ai.packageName)) {
                    continue;
                }
                CharSequence lbl = pm.getApplicationLabel(ai);
                String name = lbl == null ? ai.packageName : lbl.toString().trim();
                Drawable icon = pm.getApplicationIcon(ai);
                loaded.add(new AppEntry(name, ai.packageName, icon));
            }
            final java.text.Collator collator = java.text.Collator.getInstance(java.util.Locale.CHINA);
            java.util.Collections.sort(loaded, (a, b) -> {
                boolean sa = selectedSet.contains(a.pkg);
                boolean sb = selectedSet.contains(b.pkg);
                if (sa != sb) {
                    return sa ? -1 : 1;
                }
                return collator.compare(a.name, b.name);
            });
            runOnUiThread(() -> {
                loadingApps = false;
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                cachedAppEntries = loaded;
                if (onLoaded != null) {
                    onLoaded.run();
                }
            });
        }, "load-apps").start();
    }

    private Button createTimeDisplayButton(String label, String timeText) {
        Button btn = new Button(this);
        btn.setText(label + "  " + timeText);
        btn.setTextSize(15);
        btn.setTextColor(cAccent());
        btn.setTypeface(null, android.graphics.Typeface.BOLD);
        btn.setAllCaps(false);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cSoft());
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), cBorder());
        btn.setBackground(wrapRipple(bg, dp(12)));
        btn.setStateListAnimator(null);
        return btn;
    }

    private View createQuietBandView(final int startMin, final int endMin) {
        return new QuietBandView(this, startMin, endMin, cMuted(), cAccent(), cSignal());
    }

    /**
     * 24 小时勿扰区间条：严格锁定高度为 12dp（避免 ScrollView 内被撑高），
     * 按 0..1440 分钟严格比例绘制静默区间与当前时刻指示线。
     */
    private final class QuietBandView extends View {
        private final int startMin;
        private final int endMin;
        private final android.graphics.Paint trackPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint fillPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint nowPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rect = new android.graphics.RectF();

        QuietBandView(Context context, int startMin, int endMin,
                int trackColor, int fillColor, int nowColor) {
            super(context);
            this.startMin = Math.max(0, Math.min(1440, startMin));
            this.endMin = Math.max(0, Math.min(1440, endMin));
            trackPaint.setColor(trackColor);
            fillPaint.setColor(fillColor);
            nowPaint.setColor(nowColor);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = View.MeasureSpec.getMode(widthMeasureSpec) == View.MeasureSpec.UNSPECIFIED
                    ? dp(240)
                    : View.MeasureSpec.getSize(widthMeasureSpec);
            int height = dp(12);
            setMeasuredDimension(width, height);
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) {
                return;
            }
            float barH = dp(6);
            float top = (h - barH) / 2f;
            float bottom = top + barH;
            float r = barH / 2f;

            // 底轨
            rect.set(0f, top, w, bottom);
            canvas.drawRoundRect(rect, r, r, trackPaint);

            // 勿扰区间（严格按 startMin / 1440f 与 endMin / 1440f）
            if (startMin != endMin) {
                if (startMin < endMin) {
                    drawSegment(canvas, w, top, bottom, r, startMin, endMin);
                } else {
                    drawSegment(canvas, w, top, bottom, r, startMin, 1440);
                    drawSegment(canvas, w, top, bottom, r, 0, endMin);
                }
            }

            // 当前时刻指示线（严格按 nowMin / 1440f，而非开始时刻）
            java.util.Calendar cal = java.util.Calendar.getInstance();
            int nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60
                    + cal.get(java.util.Calendar.MINUTE);
            float lineW = dp(2);
            float nowX = (w - lineW) * (nowMin / 1440f);
            rect.set(nowX, 0f, nowX + lineW, h);
            canvas.drawRoundRect(rect, lineW / 2f, lineW / 2f, nowPaint);
        }

        private void drawSegment(android.graphics.Canvas canvas, float totalW,
                float top, float bottom, float r, int fromMin, int toMin) {
            float left = totalW * (fromMin / 1440f);
            float right = Math.max(left + dp(3), totalW * (toMin / 1440f));
            rect.set(left, top, Math.min(totalW, right), bottom);
            canvas.drawRoundRect(rect, r, r, fillPaint);
        }
    }

    /** 快捷常用时刻 + 系统原生分钟级 TimePickerDialog（高效又精准）。 */
    private void showMinuteTimePickerDialog(final boolean isStart) {
        final String hKey = isStart ? KEY_DND_START : KEY_DND_END;
        final String mKey = isStart ? KEY_DND_START_MIN : KEY_DND_END_MIN;
        final int defH = isStart ? 23 : 7;
        final int curH = preferences.getInt(hKey, defH);
        final int curM = preferences.getInt(mKey, 0);

        final int[][] presets = isStart
                ? new int[][]{{22, 0}, {22, 30}, {23, 0}, {23, 30}, {0, 0}, {0, 30}}
                : new int[][]{{6, 30}, {7, 0}, {7, 30}, {8, 0}, {8, 30}, {9, 0}};

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        TextView hint = new TextView(this);
        hint.setText("快捷点选常用时刻，或打开精确时间选择器（支持分钟）：");
        hint.setTextSize(12);
        hint.setTextColor(cInk2());
        hint.setPadding(0, 0, 0, dp(10));
        content.addView(hint, matchWrap());

        final AlertDialog[] holder = new AlertDialog[1];

        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowLp = matchWrap();
            if (rowIdx > 0) {
                rowLp.topMargin = dp(8);
            }
            for (int col = 0; col < 3; col++) {
                final int ph = presets[rowIdx * 3 + col][0];
                final int pm = presets[rowIdx * 3 + col][1];
                boolean sel = (ph == curH && pm == curM);
                Button btn = createDialogButton(formatTime(ph, pm), sel);
                btn.setOnClickListener(v -> {
                    haptic(v);
                    preferences.edit().putInt(hKey, ph).putInt(mKey, pm).apply();
                    if (holder[0] != null) {
                        holder[0].dismiss();
                    }
                    Toast.makeText(this, (isStart ? "勿扰开始时间：" : "勿扰结束时间：")
                            + formatTime(ph, pm), Toast.LENGTH_SHORT).show();
                    buildLayout();
                });
                LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
                if (col < 2) {
                    bLp.rightMargin = dp(8);
                }
                row.addView(btn, bLp);
            }
            content.addView(row, rowLp);
        }

        Button exactBtn = createOutlineButton("自选精确时间（时 : 分）", () -> {
            if (holder[0] != null) {
                holder[0].dismiss();
            }
            new TimePickerDialog(this, (view, hourOfDay, minute) -> {
                preferences.edit().putInt(hKey, hourOfDay).putInt(mKey, minute).apply();
                Toast.makeText(this, (isStart ? "勿扰开始时间：" : "勿扰结束时间：")
                        + formatTime(hourOfDay, minute), Toast.LENGTH_SHORT).show();
                buildLayout();
            }, curH, curM, true).show();
        });
        LinearLayout.LayoutParams exLp = matchWrap();
        exLp.topMargin = dp(12);
        content.addView(exactBtn, exLp);

        holder[0] = showMiuixDialog(
                isStart ? "设置勿扰开始时间" : "设置勿扰结束时间",
                content, false, getString(android.R.string.cancel), null, null);
    }

    private void showManualPackageDialog() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        TextView desc = new TextView(this);
        desc.setText("英文逗号分隔多个包名；留空保存即恢复播报全部应用。");
        desc.setTextSize(12);
        desc.setTextColor(cInk2());
        content.addView(desc, matchWrap());

        final EditText input = new EditText(this);
        input.setText(preferences.getString(KEY_ALLOWED_PACKAGES, ""));
        input.setHint(R.string.allowed_packages_hint);
        input.setTextSize(14);
        input.setTextColor(cInk());
        input.setHintTextColor(cInk3());
        input.setMinLines(3);
        input.setGravity(Gravity.TOP | Gravity.START);
        GradientDrawable fieldBg = new GradientDrawable();
        fieldBg.setColor(cSoft());
        fieldBg.setCornerRadius(dp(12));
        input.setBackground(fieldBg);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams inputParams = matchWrap();
        inputParams.topMargin = dp(10);
        content.addView(input, inputParams);

        showMiuixDialog("手动编辑包名", content, false,
                getString(R.string.save_allowed_packages), () -> {
                    preferences.edit()
                            .putString(KEY_ALLOWED_PACKAGES, input.getText().toString().trim())
                            .apply();
                    buildLayout();
                    Toast.makeText(this, R.string.allowed_packages_saved, Toast.LENGTH_SHORT).show();
                },
                getString(android.R.string.cancel));
    }

    private void showConfirmRestoreAllAppsDialog() {
        showMiuixDialog(
                "恢复全部应用播报？",
                dialogMessage("将清空当前白名单，之后所有应用的通知都会在连接耳机时播报。"),
                false,
                "确认恢复",
                () -> {
                    preferences.edit().putString(KEY_ALLOWED_PACKAGES, "").apply();
                    buildLayout();
                    Toast.makeText(this, "已恢复播报全部应用", Toast.LENGTH_SHORT).show();
                },
                getString(android.R.string.cancel));
    }

    // ---------------- TAB 4: 守护（后台状态 + 外观三态 + 按需高级 + 关于） ----------------

    private void buildGuardTab(LinearLayout parent) {
        // 1) 后台运行状态 + 故障诊断
        LinearLayout statusCard = createCard(cCard(), dp(16));
        boolean access = hasNotificationAccess();
        boolean running = NotificationReaderService.isServiceRunning();

        LinearLayout sHead = new LinearLayout(this);
        sHead.setOrientation(LinearLayout.HORIZONTAL);
        sHead.setGravity(Gravity.CENTER_VERTICAL);

        TextView sTitle = new TextView(this);
        sTitle.setText("后台运行状态");
        sTitle.setTextSize(16);
        sTitle.setTextColor(cInk());
        sTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        sHead.addView(sTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView sTag = new TextView(this);
        sTag.setText(!access ? "未授权" : running ? "运行中" : "未绑定");
        sTag.setTextSize(12);
        sTag.setTypeface(null, android.graphics.Typeface.BOLD);
        sTag.setTextColor(running && access ? cLive() : cWarn());
        GradientDrawable sTagBg = new GradientDrawable();
        sTagBg.setColor(running && access ? cLiveSoft() : cWarnSoft());
        sTagBg.setCornerRadius(dp(999));
        sTag.setBackground(sTagBg);
        sTag.setPadding(dp(10), dp(4), dp(10), dp(4));
        sHead.addView(sTag);
        statusCard.addView(sHead, matchWrap());

        TextView sDesc = new TextView(this);
        sDesc.setText("收不到播报时先运行诊断：核查权限、蓝牙、白名单与跳过记录。");
        sDesc.setTextSize(12);
        sDesc.setTextColor(cInk2());
        sDesc.setPadding(0, dp(6), 0, dp(12));
        statusCard.addView(sDesc, matchWrap());

        Button diagBtn = createDialogButton("运行故障诊断", true);
        diagBtn.setOnClickListener(v -> { haptic(v); runDiagnostics(); });
        statusCard.addView(diagBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        parent.addView(statusCard, matchWrap());

        // 2) 外观模式（跟随系统 / 浅色 / 深色）
        LinearLayout themeCard = createCard(cCard(), dp(16));
        TextView tTitle = new TextView(this);
        tTitle.setText("外观模式");
        tTitle.setTextSize(16);
        tTitle.setTextColor(cInk());
        tTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tTitle.setPadding(0, 0, 0, dp(10));
        themeCard.addView(tTitle, matchWrap());

        LinearLayout segWrap = new LinearLayout(this);
        segWrap.setOrientation(LinearLayout.HORIZONTAL);
        segWrap.setPadding(dp(3), dp(3), dp(3), dp(3));
        GradientDrawable segBg = new GradientDrawable();
        segBg.setColor(cSoft());
        segBg.setCornerRadius(dp(12));
        segBg.setStroke(dp(1), cBorder());
        segWrap.setBackground(segBg);

        String curMode = preferences.getString(KEY_THEME_MODE, THEME_SYSTEM);
        String[][] modes = {
                {THEME_SYSTEM, "跟随系统"},
                {THEME_LIGHT, "浅色"},
                {THEME_DARK, "深色"}
        };
        for (int i = 0; i < modes.length; i++) {
            final String modeVal = modes[i][0];
            boolean sel = modeVal.equals(curMode);
            TextView seg = new TextView(this);
            seg.setText(modes[i][1]);
            seg.setTextSize(13);
            seg.setGravity(Gravity.CENTER);
            seg.setTextColor(sel ? cAccent() : cInk2());
            seg.setTypeface(null, sel ? android.graphics.Typeface.BOLD
                    : android.graphics.Typeface.NORMAL);
            GradientDrawable segItemBg = new GradientDrawable();
            segItemBg.setColor(sel ? cCard() : Color.TRANSPARENT);
            segItemBg.setCornerRadius(dp(9));
            seg.setBackground(wrapRipple(segItemBg, dp(9)));
            final String modeName = modes[i][1];
            seg.setOnClickListener(v -> {
                haptic(v);
                if (!modeVal.equals(preferences.getString(KEY_THEME_MODE, THEME_SYSTEM))) {
                    preferences.edit().putString(KEY_THEME_MODE, modeVal).apply();
                    Toast.makeText(this, "外观已切换为：" + modeName, Toast.LENGTH_SHORT).show();
                    buildLayout();
                }
            });
            segWrap.addView(seg, new LinearLayout.LayoutParams(0, dp(38), 1f));
        }
        themeCard.addView(segWrap, matchWrap());

        LinearLayout.LayoutParams tcLp = matchWrap();
        tcLp.topMargin = dp(12);
        parent.addView(themeCard, tcLp);

        // 3) 高级与保活折叠区（Root 优先、Shizuku 兜底按真实环境动态展示）
        LinearLayout advCard = createCard(cCard(), dp(16));
        final LinearLayout advBox = new LinearLayout(this);
        advBox.setOrientation(LinearLayout.VERTICAL);
        advBox.setVisibility(advancedExpanded ? View.VISIBLE : View.GONE);

        final Button expandBtn = createOutlineButton(
                advancedExpanded ? "收起高级与保活设置 ▴" : "展开高级与保活设置 ▾", null);
        advCard.addView(expandBtn, matchWrap());
        advCard.addView(advBox, matchWrap());

        TextView pollLabel = addValueLabel(advBox);
        SeekBar pollBar = new SeekBar(this);
        final int[] pollSteps = {1000, 2000, 3000, 4000, 5000, 8000, 10000, 15000, 20000, 30000};
        pollBar.setMax(pollSteps.length - 1);
        int savedPoll = preferences.getInt(KEY_POLL_INTERVAL, DEFAULT_POLL_INTERVAL_MS);
        int initialIndex = 0;
        int bestDiff = Integer.MAX_VALUE;
        for (int i = 0; i < pollSteps.length; i++) {
            int diff = Math.abs(pollSteps[i] - savedPoll);
            if (diff < bestDiff) {
                bestDiff = diff;
                initialIndex = i;
            }
        }
        pollBar.setProgress(initialIndex);
        pollBar.setProgressTintList(android.content.res.ColorStateList.valueOf(cAccent()));
        pollBar.setThumbTintList(android.content.res.ColorStateList.valueOf(cAccent()));
        pollLabel.setText(getString(R.string.poll_interval_label,
                pollSteps[initialIndex] / 1000f));
        pollBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int index = Math.max(0, Math.min(pollSteps.length - 1, progress));
                int millis = pollSteps[index];
                pollLabel.setText(getString(R.string.poll_interval_label, millis / 1000f));
                if (fromUser) {
                    preferences.edit().putInt(KEY_POLL_INTERVAL, millis).apply();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                NotificationReaderService.refreshPollCadence();
            }
        });
        advBox.addView(pollBar, matchWrap());
        addSwitch(advBox, R.string.adaptive_poll, KEY_ADAPTIVE_POLL, true);
        advBox.addView(createFullDivider());
        advBox.addView(createSectionTitle("提权保活通道"));

        final TextView channelState = new TextView(this);
        channelState.setText("正在检测真实提权环境…");
        channelState.setTextSize(14);
        channelState.setTextColor(cInk());
        channelState.setTypeface(null, android.graphics.Typeface.BOLD);
        channelState.setPadding(0, dp(4), 0, dp(4));
        advBox.addView(channelState, matchWrap());

        final TextView channelDesc = new TextView(this);
        shizukuDescView = channelDesc;
        channelDesc.setText("检测完成前不假定已授权。");
        channelDesc.setTextSize(12);
        channelDesc.setTextColor(cInk2());
        channelDesc.setLineSpacing(dp(3), 1.0f);
        advBox.addView(channelDesc, matchWrap());

        // Root / 守护模块区
        LinearLayout rootBox = new LinearLayout(this);
        rootBox.setOrientation(LinearLayout.VERTICAL);
        rootBox.setVisibility(View.GONE);
        rootGuardGroup = rootBox;

        TextView pathText = new TextView(this);
        pathText.setText("/data/adb/service.d/airannounce-thaw.sh");
        pathText.setTextSize(12);
        pathText.setTextColor(cInk());
        GradientDrawable pathBg = new GradientDrawable();
        pathBg.setColor(cSoft());
        pathBg.setCornerRadius(dp(10));
        pathText.setBackground(pathBg);
        pathText.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams pathLp = matchWrap();
        pathLp.topMargin = dp(8);
        rootBox.addView(pathText, pathLp);

        Button copyRmBtn = createOutlineButton(getString(R.string.copy_uninstall_command), () -> {
            android.content.ClipboardManager clipboard =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText(
                        "command", "rm /data/adb/service.d/airannounce-thaw.sh"));
                Toast.makeText(this, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams copyLp = matchWrap();
        copyLp.topMargin = dp(8);
        rootBox.addView(copyRmBtn, copyLp);
        advBox.addView(rootBox, matchWrap());

        // Shizuku 兜底区
        LinearLayout szBox = new LinearLayout(this);
        szBox.setOrientation(LinearLayout.VERTICAL);
        szBox.setVisibility(View.GONE);
        shizukuControlGroup = szBox;

        LinearLayout szButtons = new LinearLayout(this);
        szButtons.setOrientation(LinearLayout.HORIZONTAL);

        Button shizukuGrant = createOutlineButton("授权 Shizuku", null);
        shizukuGrant.setOnClickListener(v -> {
            if (ShizukuChannel.State.NOT_RUNNING.equals(v.getTag())) {
                openShizukuApp();
                return;
            }
            if (!ShizukuChannel.requestPermission()) {
                Toast.makeText(this, "Shizuku 未运行：请先打开 Shizuku 完成激活",
                        Toast.LENGTH_LONG).show();
            }
        });
        LinearLayout.LayoutParams grantLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        grantLp.rightMargin = dp(10);
        szButtons.addView(shizukuGrant, grantLp);

        Button shizukuApply = createOutlineButton("立即应用", null);
        shizukuApply.setOnClickListener(v -> {
            v.setEnabled(false);
            channelState.setText("正在通过 Shizuku 应用…");
            new Thread(() -> {
                final String report = ShizukuChannel.apply(this);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    channelState.setText(report);
                    v.setEnabled(true);
                    Toast.makeText(this, report.contains("✗")
                            ? "Shizuku：部分命令未生效" : "Shizuku：保活设置已应用",
                            Toast.LENGTH_SHORT).show();
                });
            }, "shizuku-apply").start();
        });
        szButtons.addView(shizukuApply, new LinearLayout.LayoutParams(0, dp(44), 1f));
        LinearLayout.LayoutParams szBtnLp = matchWrap();
        szBtnLp.topMargin = dp(10);
        szBox.addView(szButtons, szBtnLp);

        Switch shizukuSwitch = new Switch(this);
        shizukuSwitch.setText("自动应用（白名单与 standby bucket）");
        shizukuSwitch.setTextSize(14);
        shizukuSwitch.setTextColor(cInk());
        shizukuSwitch.setMinHeight(dp(48));
        shizukuSwitch.setPadding(0, dp(10), 0, dp(4));
        shizukuSwitch.setChecked(preferences.getBoolean(ShizukuChannel.KEY_ENHANCE, false));
        shizukuSwitch.setOnCheckedChangeListener((button, checked) -> {
            preferences.edit().putBoolean(ShizukuChannel.KEY_ENHANCE, checked).apply();
            if (checked) {
                ShizukuChannel.applyQuietlyIfEnabled(this);
            }
        });
        szBox.addView(shizukuSwitch, matchWrap());
        advBox.addView(szBox, matchWrap());

        final boolean[] probed = new boolean[1];
        if (advancedExpanded) {
            probed[0] = true;
            refreshShizukuRow(channelState, shizukuGrant, shizukuApply);
        }
        expandBtn.setOnClickListener(v -> {
            haptic(v);
            advancedExpanded = !advancedExpanded;
            advBox.setVisibility(advancedExpanded ? View.VISIBLE : View.GONE);
            expandBtn.setText(advancedExpanded ? "收起高级与保活设置 ▴" : "展开高级与保活设置 ▾");
            if (advancedExpanded && !probed[0]) {
                probed[0] = true;
                refreshShizukuRow(channelState, shizukuGrant, shizukuApply);
            }
        });

        LinearLayout.LayoutParams advLp = matchWrap();
        advLp.topMargin = dp(12);
        parent.addView(advCard, advLp);

        // 4) 独立的关于入口
        LinearLayout aboutCard = createCard(cCard(), dp(16));
        aboutCard.setPadding(dp(16), dp(6), dp(16), dp(6));
        GradientDrawable aboutBg = new GradientDrawable();
        aboutBg.setColor(cCard());
        aboutBg.setCornerRadius(dp(16));
        aboutBg.setStroke(dp(1), cBorder());
        aboutCard.setBackground(wrapRipple(aboutBg, dp(16)));
        aboutCard.setClickable(true);
        aboutCard.setOnClickListener(v -> {
            haptic(v);
            showAboutDialog();
        });
        LinearLayout aboutRow = new LinearLayout(this);
        aboutRow.setOrientation(LinearLayout.HORIZONTAL);
        aboutRow.setGravity(Gravity.CENTER_VERTICAL);
        aboutRow.setMinimumHeight(dp(48));

        TextView aLbl = new TextView(this);
        aLbl.setText("关于本应用");
        aLbl.setTextSize(14);
        aLbl.setTextColor(cInk());
        aLbl.setTypeface(null, android.graphics.Typeface.BOLD);
        aboutRow.addView(aLbl, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView aVer = new TextView(this);
        aVer.setText("v" + getVersionLabel() + " ›");
        aVer.setTextSize(12);
        aVer.setTextColor(cInk3());
        aboutRow.addView(aVer);
        aboutCard.addView(aboutRow, matchWrap());

        LinearLayout.LayoutParams abLp = matchWrap();
        abLp.topMargin = dp(12);
        parent.addView(aboutCard, abLp);
    }

    private void showAboutDialog() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(createAboutRow("版本", getVersionLabel()));
        content.addView(createAboutRow("运行环境", "Android 8.0+"));
        TextView privacy = new TextView(this);
        privacy.setText("不联网，通知内容仅在本机内存中处理，不上传任何数据。");
        privacy.setTextSize(12);
        privacy.setTextColor(cInk2());
        privacy.setPadding(0, dp(8), 0, dp(4));
        content.addView(privacy, matchWrap());
        showMiuixDialog("关于", content, false, getString(android.R.string.ok), null, null);
    }

    private void refreshShizukuRow(TextView label, Button grant, Button apply) {
        shizukuStateLabel = label;
        shizukuGrantButton = grant;
        shizukuApplyButton = apply;
        new Thread(() -> {
            final boolean rootOk = RootChannel.isAvailable(this);
            final boolean moduleAlive = ModuleChannel.isAlive(this);
            final ShizukuChannel.State state = ShizukuChannel.state(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                boolean hasRootTier = moduleAlive || rootOk;
                if (rootGuardGroup != null) {
                    rootGuardGroup.setVisibility(hasRootTier ? View.VISIBLE : View.GONE);
                }
                if (shizukuControlGroup != null) {
                    shizukuControlGroup.setVisibility(hasRootTier ? View.GONE : View.VISIBLE);
                }

                if (hasRootTier) {
                    label.setText(moduleAlive
                            ? "当前通道：Root 守护模块（已就绪）"
                            : "当前通道：Root（su 可用）");
                    if (shizukuDescView != null) {
                        shizukuDescView.setText(moduleAlive
                                ? "已检测到外部防冻结守护模块，断联修复与防冻结均由模块接管，无需配置 Shizuku。"
                                : "已检测到 Root 权限，监听掉线时优先走 su 修复；如遇 ROM 冻结可配合下方守护脚本。");
                    }
                    return;
                }

                boolean showGrant = state == ShizukuChannel.State.NOT_GRANTED
                        || state == ShizukuChannel.State.NOT_RUNNING;
                grant.setVisibility(showGrant ? View.VISIBLE : View.GONE);
                grant.setTag(state);
                grant.setText(state == ShizukuChannel.State.NOT_RUNNING
                        ? "打开 Shizuku" : "授权 Shizuku");
                boolean ready = state == ShizukuChannel.State.READY;
                apply.setEnabled(ready);
                apply.setAlpha(ready ? 1f : 0.4f);

                String text = "当前通道：Shizuku 兜底｜" + ShizukuChannel.describe(state);
                if (ready) {
                    long last = preferences.getLong(ShizukuChannel.KEY_LAST_APPLIED, 0L);
                    if (last > 0L) {
                        text += "（上次 " + new java.text.SimpleDateFormat(
                                "MM-dd HH:mm", java.util.Locale.getDefault())
                                .format(new java.util.Date(last)) + "）";
                    }
                }
                label.setText(text);
                if (shizukuDescView != null) {
                    shizukuDescView.setText("未检测到 Root，使用 Shizuku 写入电池白名单与 standby bucket。");
                }
            });
        }, "shizuku-state").start();
    }

    private void rerunShizukuRefresh() {
        TextView label = shizukuStateLabel;
        Button grant = shizukuGrantButton;
        Button apply = shizukuApplyButton;
        if (label != null && grant != null && apply != null) {
            refreshShizukuRow(label, grant, apply);
        }
    }

    private void openShizukuApp() {
        Intent intent = getPackageManager()
                .getLaunchIntentForPackage(ShizukuChannel.SHIZUKU_PACKAGE);
        if (intent == null) {
            Toast.makeText(this, "无法打开 Shizuku", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(intent);
        } catch (RuntimeException exception) {
            Toast.makeText(this, "无法打开 Shizuku", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------------- 基础 UI 工具方法 ----------------

    private int getWhitelistCount() {
        String allowed = preferences.getString(KEY_ALLOWED_PACKAGES, "");
        if (allowed == null || allowed.trim().isEmpty()) {
            return 0;
        }
        int count = 0;
        for (String entry : allowed.split(",")) {
            if (!entry.trim().isEmpty()) {
                count++;
            }
        }
        return count;
    }

    private String formatTime(int hour, int minute) {
        return String.format(java.util.Locale.getDefault(), "%02d:%02d", hour, minute);
    }

    private View createStatusDot(int color) {
        View dot = new View(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(color);
        dot.setBackground(bg);
        return dot;
    }

    private View createFullDivider() {
        View divider = new View(this);
        divider.setBackgroundColor(cDivider());
        divider.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        return divider;
    }

    private void applyRipple(View view) {
        applyRipple(view, dp(12));
    }

    private void applyRipple(View view, int cornerRadiusPx) {
        view.setBackground(wrapRipple(null, cornerRadiusPx));
    }

    private Drawable wrapRipple(Drawable content, int cornerRadiusPx) {
        int rippleColor = isDarkTheme() ? 0x22FFFFFF : 0x1632467A;
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        if (cornerRadiusPx > 0) {
            mask.setCornerRadius(cornerRadiusPx);
        }
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    private void haptic(View view) {
        if (view != null) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        }
    }

    private AlertDialog showMiuixDialog(String title, View content, boolean scrollable,
            String positiveText, Runnable onPositive, String negativeText) {
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int windowWidth = Math.min(screenWidth - dp(40), dp(540));

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setColor(cCard());
        panelBg.setCornerRadius(dp(22));
        panel.setBackground(panelBg);
        panel.setClipToOutline(true);

        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextSize(18);
        titleView.setTextColor(cInk());
        titleView.setTypeface(null, android.graphics.Typeface.BOLD);
        titleView.setPadding(dp(20), dp(18), dp(20), dp(6));
        panel.addView(titleView, matchWrap());

        if (content != null) {
            LinearLayout body = new LinearLayout(this);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(dp(20), dp(4), dp(20), dp(8));
            if (scrollable) {
                ScrollView scroll = new ScrollView(this);
                scroll.setVerticalScrollBarEnabled(false);
                scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
                scroll.addView(content);
                int contentWidth = windowWidth - dp(40);
                content.measure(
                        View.MeasureSpec.makeMeasureSpec(contentWidth, View.MeasureSpec.AT_MOST),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                int maxHeight = (int) (screenHeight * 0.62f);
                int height = Math.min(content.getMeasuredHeight(), maxHeight);
                body.addView(scroll, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(height, dp(80))));
            } else {
                body.addView(content, matchWrap());
            }
            panel.addView(body, matchWrap());
        }

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(dp(20), dp(8), dp(20), dp(18));

        final AlertDialog dialog = new AlertDialog.Builder(this, R.style.MiuixDialogTheme)
                .setView(panel)
                .create();

        if (negativeText != null) {
            Button cancel = createDialogButton(negativeText, false);
            cancel.setOnClickListener(v -> dialog.dismiss());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(46), 1f);
            lp.rightMargin = dp(10);
            buttons.addView(cancel, lp);
        }

        Button positive = createDialogButton(positiveText, true);
        positive.setOnClickListener(v -> {
            dialog.dismiss();
            if (onPositive != null) {
                onPositive.run();
            }
        });
        buttons.addView(positive, new LinearLayout.LayoutParams(0, dp(46), 1f));
        panel.addView(buttons, matchWrap());

        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(windowWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return dialog;
    }

    private Button createDialogButton(String text, boolean filled) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(14);
        button.setTypeface(null, android.graphics.Typeface.BOLD);
        button.setAllCaps(false);
        button.setTextColor(filled ? 0xFFFFFFFF : cAccent());
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(filled ? cAccent() : cTonal());
        bg.setCornerRadius(dp(12));
        button.setBackground(wrapRipple(bg, dp(12)));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(44));
        button.setMinimumHeight(dp(44));
        button.setPadding(0, 0, 0, 0);
        button.setStateListAnimator(null);
        return button;
    }

    private TextView dialogMessage(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(14);
        view.setTextColor(cInk2());
        view.setLineSpacing(dp(4), 1.05f);
        return view;
    }

    private LinearLayout createCard(int bgColor, int radius) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable background = new GradientDrawable();
        background.setColor(bgColor);
        background.setCornerRadius(radius);
        background.setStroke(dp(1), cBorder());
        card.setBackground(background);
        card.setElevation(0f);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        return card;
    }

    private String getVersionLabel() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception exception) {
            return "未知";
        }
    }

    private TextView createSectionTitle(String text) {
        TextView title = new TextView(this);
        title.setText(text);
        title.setTextSize(12);
        title.setTextColor(cInk3());
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setPadding(0, dp(12), 0, dp(4));
        return title;
    }

    private View createAboutRow(String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(44));

        TextView name = new TextView(this);
        name.setText(label);
        name.setTextSize(14);
        name.setTextColor(cInk());
        row.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView val = new TextView(this);
        val.setText(value);
        val.setTextSize(14);
        val.setTextColor(cInk2());
        row.addView(val);
        return row;
    }

    private Button createOutlineButton(String text, Runnable onClick) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setTextSize(14);
        btn.setTextColor(cAccent());
        btn.setAllCaps(false);
        btn.setTypeface(null, android.graphics.Typeface.BOLD);
        btn.setMinHeight(dp(44));
        btn.setMinimumHeight(dp(44));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cTonal());
        bg.setCornerRadius(dp(12));
        btn.setBackground(wrapRipple(bg, dp(12)));
        btn.setStateListAnimator(null);
        btn.setPadding(dp(14), dp(10), dp(14), dp(10));
        if (onClick != null) {
            btn.setOnClickListener(v -> {
                haptic(v);
                onClick.run();
            });
        }
        return btn;
    }

    // ---------------- 诊断 ----------------

    private void runDiagnostics() {
        StringBuilder report = new StringBuilder();
        report.append("耳机通知播报 · 诊断报告\n");
        report.append("时间：").append(new java.text.SimpleDateFormat(
                "yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(new java.util.Date()))
                .append("\n");
        report.append("版本：").append(getVersionLabel()).append("\n");
        report.append("\n【权限与状态】\n");

        boolean access = hasNotificationAccess();
        report.append(access ? "✓ 通知使用权：已授权\n" : "✗ 通知使用权：未授权（这是最常见原因）\n");

        int sensitiveState = sensitiveNotificationState();
        if (sensitiveState == 1) {
            report.append("✓ 敏感通知：已允许\n");
        } else if (sensitiveState == -1) {
            report.append("✗ 敏感通知：被禁止（Android 15+ 聊天通知读不到）\n");
        } else {
            report.append("· 敏感通知：未检测到限制（若聊天通知仍无声，请到系统设置手动确认）\n");
        }

        boolean postNotif = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
        report.append(postNotif ? "✓ 通知权限：已授予\n" : "✗ 通知权限：未授予\n");

        boolean bt = hasBluetoothAudioOutput(this);
        report.append(bt ? "✓ 蓝牙音频：已连接\n" : "✗ 蓝牙音频：未连接（未连接时不会播报）\n");

        boolean battery = isIgnoringBatteryOptimizations();
        report.append(battery ? "✓ 电池优化：已豁免\n" : "✗ 电池优化：未豁免（后台可能被限制）\n");

        boolean enabled = preferences.getBoolean(KEY_ENABLED, true);
        report.append(enabled ? "✓ 播报开关：开启\n" : "✗ 播报开关：关闭\n");

        boolean dnd = preferences.getBoolean(KEY_DND_ENABLED, false);
        report.append(dnd ? "⚠ 勿扰时段：开启中（该时段内不播报）\n" : "· 勿扰时段：关闭\n");

        String allowed = preferences.getString(KEY_ALLOWED_PACKAGES, "");
        if (allowed == null || allowed.trim().isEmpty()) {
            report.append("· 白名单：空，播报所有应用\n");
        } else {
            report.append("· 白名单：").append(allowed.trim()).append("\n");
        }

        boolean serviceRunning = NotificationReaderService.isServiceRunning();
        report.append(serviceRunning ? "✓ 监听服务：运行中\n" : "✗ 监听服务：未运行（尝试重新打开应用）\n");

        report.append("\n【运行时状态】\n");
        report.append(NotificationReaderService.describeRuntime()).append("\n");
        report.append(sensitiveProbeDetail()).append("\n");

        report.append("\n【进程存活情况】\n");
        String interruptions = NotificationReaderService.getInterruptionLog(this);
        if (interruptions == null || interruptions.trim().isEmpty()) {
            report.append("· 未发现服务中断（进程一直在运行）\n");
        } else {
            report.append("⚠ 检测到服务中断（这段时间的通知不会被播报）：\n");
            for (String line : interruptions.split("\n")) {
                if (!line.trim().isEmpty()) {
                    report.append("  ").append(line.trim()).append("\n");
                }
            }
        }
        report.append("说明：进程被强制结束时无法留下日志，这里靠心跳断档反推，"
                + "设备长时间休眠也可能被记为中断。\n");

        report.append("\n【最近处理记录】\n");
        java.util.List<String> events = NotificationReaderService.getRecentEvents();
        int callbackCount = 0;
        int pollCount = 0;
        if (events.isEmpty()) {
            report.append("（暂无记录。收到通知后会在这里显示处理结果）\n");
        } else {
            for (String event : events) {
                report.append(event).append("\n");
                if (event.contains("系统回调")) {
                    callbackCount++;
                } else if (event.contains("轮询补获")) {
                    pollCount++;
                }
            }
        }

        report.append("\n【怎么读这份记录】\n");
        report.append("系统回调 ").append(callbackCount)
                .append(" 条，轮询补获 ").append(pollCount).append(" 条\n");
        if (callbackCount > 0) {
            report.append("· 有「系统回调」说明系统在正常投递通知，漏报原因大概率在过滤规则，"
                    + "对照上面的「跳过」记录即可。\n");
        } else if (pollCount > 0) {
            report.append("· 只有「轮询补获」没有「系统回调」，说明系统回调没送达，"
                    + "通常是应用被系统冻结或限制后台，检查电池优化、自启动、防冻结守护。\n");
        } else if (events.isEmpty()) {
            report.append("· 一条记录都没有：通知根本没有到达本应用。先确认通知使用权真的开启、"
                    + "Android 15+ 的敏感通知是否允许，再看白名单有没有把目标应用排除。\n");
        }
        report.append("· 如果目标应用的通知完全没出现在记录里，而其他应用有，"
                + "多半是该应用穿了「私密/敏感通知」，需要在系统设置里单独放行。\n");

        String text = report.toString();

        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(12);
        view.setTextColor(cInk());
        view.setTypeface(android.graphics.Typeface.MONOSPACE);
        view.setLineSpacing(dp(2), 1.0f);
        view.setTextIsSelectable(true);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(view);

        Button clearButton = createOutlineButton("清空记录", () -> {
            NotificationReaderService.clearRecentEvents();
            NotificationReaderService.clearInterruptionLog(this);
            Toast.makeText(this, "已清空", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams clearParams = matchWrap();
        clearParams.topMargin = dp(14);
        content.addView(clearButton, clearParams);

        showMiuixDialog("诊断结果", content, true, "复制", () -> {
            android.content.ClipboardManager clipboard =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("diag", text));
                Toast.makeText(this, "诊断结果已复制到剪贴板", Toast.LENGTH_SHORT).show();
            }
        }, getString(android.R.string.cancel));
    }

    /** 1=允许，-1=禁止，0=未检测到限制或无法判断。 */
    private int sensitiveNotificationState() {
        if (Build.VERSION.SDK_INT < 35) {
            return 1;
        }
        // Android 15+ 的判定入口在公开 SDK 里不一定可见（本机 compileSdk 35 的
        // android.jar 就没有该常量），各代 ROM 的 op 名也不一致，这里三层兜底：
        //   1. 官方函数 canUseNotificationFunction
        //   2. 常见字符串 op 名（"android:xxx" 形式）
        //   3. getOpByName 拿数字编号再查（hidden API，失败就算了）
        // 全部失败返回 0（无法判断），界面按「检测受限」提示，不再断言未开启。
        Boolean byFunction = checkSensitiveByNotificationFunction();
        if (byFunction != null) {
            return byFunction ? 1 : -1;
        }
        android.app.AppOpsManager ops = (android.app.AppOpsManager)
                getSystemService(APP_OPS_SERVICE);
        if (ops == null) {
            return 0;
        }
        // 之前这里只写了 "android:receive_sensitive_notification"，
        // 在本机（ColorOS / Android 15）对不上，检测永远失败，
        // 界面就会一直显示「需开启」——即使 appops 里其实是 allow。
        String[] opNames = {
                "android:receive_sensitive_notification",
                "android:receive_sensitive_notifications",
                "android:access_internally_sent_notifications",
        };
        for (String opName : opNames) {
            Integer state = stateOfMode(unsafeMode(ops, opName));
            if (state != null) {
                return state;
            }
        }
        Integer op = opByName("RECEIVE_SENSITIVE_NOTIFICATIONS");
        if (op != null) {
            try {
                java.lang.reflect.Method method = android.app.AppOpsManager.class
                        .getMethod("unsafeCheckOpNoThrow", int.class, int.class, String.class);
                Object value = method.invoke(ops, op, android.os.Process.myUid(), getPackageName());
                Integer state = stateOfMode(value instanceof Integer ? (Integer) value : null);
                if (state != null) {
                    return state;
                }
            } catch (Throwable ignored) {
                // hidden API 被拦或该 ROM 没有这个方法
            }
        }
        return 0;
    }

    private Integer unsafeMode(android.app.AppOpsManager ops, String opName) {
        try {
            return ops.unsafeCheckOpNoThrow(opName, android.os.Process.myUid(), getPackageName());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private Integer stateOfMode(Integer mode) {
        if (mode == null) {
            return null;
        }
        if (mode == android.app.AppOpsManager.MODE_ALLOWED) {
            return 1;
        }
        if (mode == android.app.AppOpsManager.MODE_IGNORED
                || mode == android.app.AppOpsManager.MODE_ERRORED) {
            return -1;
        }
        return null;
    }

    private Integer opByName(String name) {
        try {
            java.lang.reflect.Method method = android.app.AppOpsManager.class
                    .getMethod("getOpByName", String.class);
            Object value = method.invoke(null, name);
            if (value instanceof Integer && (Integer) value >= 0) {
                return (Integer) value;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    static String sensitiveProbeDetail() {
        String state;
        if (sCanUseNotificationFunctionAvailable == null) {
            state = "未探测";
        } else if (sCanUseNotificationFunctionAvailable) {
            state = "可用";
        } else {
            state = "不可用（已缓存跳过）";
        }
        return "· 敏感通知反射探测：" + state + " — " + sSensitiveProbeSummary;
    }

    /** 反射问 NotificationManager#canUseNotificationFunction，拿不到就返回 null。 */
    private Boolean checkSensitiveByNotificationFunction() {
        if (Boolean.FALSE.equals(sCanUseNotificationFunctionAvailable)) {
            return null;
        }
        try {
            android.app.NotificationManager manager = (android.app.NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
            if (manager == null) {
                return null;
            }
            java.lang.reflect.Method method = android.app.NotificationManager.class
                    .getMethod("canUseNotificationFunction", String.class);
            sCanUseNotificationFunctionAvailable = Boolean.TRUE;
            Object result = method.invoke(manager,
                    "android.access_internally_sent_notifications");
            sSensitiveProbeSummary = "canUseNotificationFunction 返回 " + result;
            return result instanceof Boolean ? (Boolean) result : null;
        } catch (NoSuchMethodException exception) {
            sCanUseNotificationFunctionAvailable = Boolean.FALSE;
            sSensitiveProbeSummary = exception.getClass().getSimpleName()
                    + ": " + exception.getMessage();
            android.util.Log.i("AirAnnounce",
                    "canUseNotificationFunction unavailable on this build");
            return null;
        } catch (Throwable throwable) {
            sSensitiveProbeSummary = throwable.getClass().getSimpleName()
                    + ": " + throwable.getMessage();
            android.util.Log.i("AirAnnounce",
                    "canUseNotificationFunction probe failed: "
                            + throwable.getClass().getSimpleName()
                            + ": " + throwable.getMessage());
            return null;
        }
    }

    /** 按钮写着「去开启」就要真的跳过去；跳转不可用才退回文字说明。 */
    /**
     * 敏感通知开关藏在「通知使用权 → 本应用」的详情页里。
     * 优先用官方 deep link 直达（API 30+），失败再退回列表页并高亮本应用条目；
     * 之前只跳列表页，用户还得自己翻，点了像没反应。
     */
    private void openSensitiveNotificationSettings() {
        String component = new ComponentName(this, NotificationReaderService.class)
                .flattenToString();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Intent detail = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS);
                detail.putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component);
                if (detail.resolveActivity(getPackageManager()) != null) {
                    startActivity(detail);
                    Toast.makeText(this, "在这一页找到「敏感通知」并允许", Toast.LENGTH_LONG).show();
                    return;
                }
            } catch (RuntimeException exception) {
                android.util.Log.w("AirAnnounce", "open detail settings failed", exception);
            }
        }
        try {
            Bundle fragmentArgs = new Bundle();
            fragmentArgs.putString(":settings:fragment_args_key", component);
            Intent intent = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
            intent.putExtra(":settings:fragment_args_key", component);
            intent.putExtra(":settings:show_fragment_args", fragmentArgs);
            if (intent.resolveActivity(getPackageManager()) != null) {
                startActivity(intent);
                Toast.makeText(this, R.string.guide_sensitive_hint, Toast.LENGTH_LONG).show();
                return;
            }
        } catch (RuntimeException exception) {
            android.util.Log.w("AirAnnounce", "open notification access settings failed", exception);
        }
        Toast.makeText(this, R.string.notification_settings_unavailable, Toast.LENGTH_LONG).show();
    }

    private void openNotificationSettings() {
        Intent intent = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
        if (intent.resolveActivity(getPackageManager()) != null) {
            startActivity(intent);
        } else {
            Toast.makeText(this, R.string.notification_settings_unavailable, Toast.LENGTH_LONG).show();
        }
    }

    private void speakTestMessage() {
        if (testTts == null) {
            // 首次点击：拉起引擎，初始化完成后自动把这句话念出来
            pendingSpeakAfterInit = true;
            Toast.makeText(this, "正在启动语音引擎…", Toast.LENGTH_SHORT).show();
            initializeTestTts();
            return;
        }
        if (!testTtsReady) {
            Toast.makeText(this, R.string.tts_not_ready, Toast.LENGTH_SHORT).show();
            return;
        }
        if (preferences.getBoolean(KEY_BOOST_VOLUME, true)) {
            applyTestVolumeBoost();
        }
        android.os.Bundle params = new android.os.Bundle();
        String testText = TextFormatter.expandVerificationCodes(getString(R.string.test_message));
        testTts.speak(testText, TextToSpeech.QUEUE_FLUSH, params, "test");
    }

    private void applyTestVolumeBoost() {
        AudioManager audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (audioManager == null) {
            return;
        }
        int percent = preferences.getInt(KEY_VOLUME_PERCENT, DEFAULT_VOLUME_PERCENT);
        int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
        int target = Math.round(max * percent / 100f);
        if (target <= current) {
            return;
        }
        testSavedVolume = current;
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
        } catch (RuntimeException exception) {
            testSavedVolume = -1;
            return;
        }
        // 播报结束由 TTS 回调触发恢复；这里只做超时兜底，避免引擎不回调时音量卡住
        uiHandler.postDelayed(this::restoreTestVolume, 30000L);
    }

    /**
     * 按「播报开关 + 蓝牙连接」同步保活服务。
     * 主界面开关和快捷磁贴共用这一处逻辑，避免关掉播报后还挂着前台服务通知。
     */
    static void syncKeepAlive(Context context) {
        boolean enabled = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, true);
        if (!enabled) {
            KeepAliveService.stop(context);
            // 关开关必须同时闭嘴：队列里最多还压着 5 条、引擎里还有已排队的
            // utterance，不清的话「关了还在念」能持续几十秒
            NotificationReaderService.stopEverything(context);
        } else if (hasBluetoothAudioOutput(context)) {
            KeepAliveService.start(context);
        }
        // 轮询跟着「开关 + 耳机」走：关掉播报或拔了耳机就该停止空转
        NotificationReaderService.syncPollingIfAvailable();
    }

    private void updateStatus() {
        boolean accessGranted = hasNotificationAccess();
        boolean enabled = preferences.getBoolean(KEY_ENABLED, true);
        boolean connected = hasBluetoothAudioOutput(this);
        if (enabledSwitch != null) {
            if (enabledSwitch.isChecked() != enabled) {
                enabledSwitch.setOnCheckedChangeListener(null);
                enabledSwitch.setChecked(enabled);
                enabledSwitch.setOnCheckedChangeListener(enabledSwitchListener);
            }
            enabledSwitch.setEnabled(accessGranted);
        }
        if (heroDeviceView != null) {
            heroDeviceView.setText(getConnectedBluetoothDeviceName(this));
        }
        if (heroSubView != null) {
            if (!accessGranted) {
                heroSubView.setText("请先在下方授予通知读取权限");
            } else if (!enabled) {
                heroSubView.setText("播报已暂停，打开开关即可恢复");
            } else if (connected) {
                heroSubView.setText("已连接蓝牙音频，新通知将自动朗读");
            } else {
                heroSubView.setText("连接蓝牙耳机后自动开始播报");
            }
        }
        if (heroStateView != null && heroStateChipBg != null) {
            String text;
            int bgColor;
            int fgColor;
            if (!accessGranted) {
                text = "需通知权限";
                bgColor = cWarnSoft();
                fgColor = cWarn();
            } else if (!enabled) {
                text = "已暂停";
                bgColor = cBg();
                fgColor = cInk3();
            } else if (connected) {
                text = "运行中";
                bgColor = cLiveSoft();
                fgColor = cLive();
            } else {
                text = "等待耳机";
                bgColor = cTonal();
                fgColor = cAccent();
            }
            heroStateView.setText(text);
            heroStateChipBg.setColor(bgColor);
            heroStateView.setTextColor(fgColor);
        }
    }

    static String getConnectedBluetoothDeviceName(Context context) {
        AudioManager audioManager = (AudioManager) context.getSystemService(AUDIO_SERVICE);
        if (audioManager == null) {
            return "未连接蓝牙音频";
        }
        boolean found = false;
        for (AudioDeviceInfo device : audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int type = device.getType();
            boolean isBt = type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                    || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                    || type == AudioDeviceInfo.TYPE_HEARING_AID
                    || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    && (type == AudioDeviceInfo.TYPE_BLE_HEADSET
                    || type == AudioDeviceInfo.TYPE_BLE_SPEAKER));
            if (isBt) {
                found = true;
                CharSequence name = device.getProductName();
                if (name != null) {
                    String trimmed = name.toString().trim();
                    if (!trimmed.isEmpty()) {
                        return trimmed;
                    }
                }
            }
        }
        return found ? "蓝牙耳机已连接" : "未连接蓝牙音频";
    }

    private boolean hasNotificationAccess() {
        return hasNotificationAccess(this);
    }

    /** 磁贴等组件没有 Activity 上下文，需要静态版本判断授权状态。 */
    static boolean hasNotificationAccess(Context context) {
        String enabledListeners = Settings.Secure.getString(
                context.getContentResolver(), "enabled_notification_listeners");
        if (enabledListeners == null) {
            return false;
        }
        String component = new ComponentName(context, NotificationReaderService.class)
                .flattenToString();
        for (String listener : enabledListeners.split(":")) {
            if (component.equalsIgnoreCase(listener)) {
                return true;
            }
        }
        return false;
    }

    static boolean hasBluetoothAudioOutput(Context context) {
        AudioManager audioManager = (AudioManager) context.getSystemService(AUDIO_SERVICE);
        if (audioManager == null) {
            return false;
        }
        for (AudioDeviceInfo device : audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            switch (device.getType()) {
                case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
                case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
                case AudioDeviceInfo.TYPE_HEARING_AID:
                    return true;
                default:
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                            && (device.getType() == AudioDeviceInfo.TYPE_BLE_HEADSET
                            || device.getType() == AudioDeviceInfo.TYPE_BLE_SPEAKER)) {
                        return true;
                    }
                    break;
            }
        }
        return false;
    }

    // ---------------- 权限 ----------------

    private boolean requestRuntimePermissionsIfNeeded() {
        List<String> missing = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!missing.isEmpty()) {
            requestPermissions(missing.toArray(new String[0]), REQUEST_PERMISSIONS);
            return true;
        }
        return false;
    }

    private void runPermissionAudit() {
        // Activity 已销毁时再弹窗会抛 WindowManager$BadTokenException
        if (isFinishing() || isDestroyed()) {
            return;
        }
        // 首启会同时排两个审计（600ms 延迟 + 权限回调），避免叠两个弹窗
        if (auditDialog != null && auditDialog.isShowing()) {
            return;
        }
        boolean needListener = !hasNotificationAccess();
        boolean needPostNotif = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED;
        boolean needBluetooth = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED;
        boolean needBattery = !isIgnoringBatteryOptimizations();

        StringBuilder missing = new StringBuilder();
        if (needListener) {
            missing.append(getString(R.string.guide_item_listener)).append('\n');
        }
        if (needPostNotif) {
            missing.append(getString(R.string.guide_item_post_notification)).append('\n');
        }
        if (needBluetooth) {
            missing.append(getString(R.string.guide_item_bluetooth)).append('\n');
        }
        if (needBattery) {
            missing.append(getString(R.string.guide_item_battery)).append('\n');
        }

        String sensitiveHint = getString(R.string.guide_sensitive_hint);

        if (missing.length() == 0) {
            auditDialog = showMiuixDialog(getString(R.string.guide_all_ready_title),
                    dialogMessage(sensitiveHint), false,
                    getString(android.R.string.ok), null, null);
            return;
        }

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(dialogMessage(
                getString(R.string.guide_message, missing.toString(), sensitiveHint)));

        Button retry = createOutlineButton(getString(R.string.guide_retry), () -> {
            // 先关掉当前弹窗：否则开头的「已有弹窗在显示」守卫会把自己拦掉，
            // 用户去系统设置授权回来点「重新检查」就是一次次毫无反应
            if (auditDialog != null) {
                auditDialog.dismiss();
            }
            auditDialog = null;
            runPermissionAudit();
        });
        LinearLayout.LayoutParams retryParams = matchWrap();
        retryParams.topMargin = dp(14);
        content.addView(retry, retryParams);

        auditDialog = showMiuixDialog(getString(R.string.guide_title), content, true,
                getString(R.string.guide_go_settings), () -> {
                    // 之前只处理了通知使用权和电池两项：只缺通知权限 / 蓝牙权限时
                    // 点「去设置」会把弹窗关掉却什么都不做。
                    if (needListener) {
                        openNotificationSettings();
                    } else if (needPostNotif || needBluetooth) {
                        requestRuntimePermissionsIfNeeded();
                    } else if (needBattery) {
                        requestIgnoreBatteryOptimizations();
                    }
                },
                getString(android.R.string.cancel));
    }

    private boolean isIgnoringBatteryOptimizations() {
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        return powerManager != null
                && powerManager.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void requestIgnoreBatteryOptimizations() {
        try {
            Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (RuntimeException exception) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (RuntimeException ignored) {
                Toast.makeText(this, R.string.notification_settings_unavailable,
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    // ---------------- 弹窗内的小控件 ----------------

    private interface OnValueChanged {
        void onChanged(int value);
    }

    private Switch addSwitch(LinearLayout parent, int textRes, String key, boolean defValue) {
        return addSwitch(parent, textRes, key, defValue, null);
    }

    private Switch addSwitch(LinearLayout parent, int textRes, String key, boolean defValue,
            Runnable onChanged) {
        Switch toggle = new Switch(this);
        toggle.setText(textRes);
        toggle.setTextSize(14);
        toggle.setTextColor(cInk());
        toggle.setMinHeight(dp(48));
        toggle.setPadding(0, dp(10), 0, dp(10));
        toggle.setChecked(preferences.getBoolean(key, defValue));
        toggle.setOnCheckedChangeListener((button, checked) -> {
            haptic(button);
            preferences.edit().putBoolean(key, checked).apply();
            if (KEY_ENABLED.equals(key)) {
                syncKeepAlive(this);
            } else if (KEY_ADAPTIVE_POLL.equals(key)) {
                NotificationReaderService.refreshPollCadence();
            }
            if (onChanged != null) {
                onChanged.run();
            }
        });
        parent.addView(toggle, matchWrap());
        return toggle;
    }

    private TextView addValueLabel(LinearLayout parent) {
        TextView label = new TextView(this);
        label.setTextSize(14);
        label.setTextColor(cInk2());
        label.setPadding(0, dp(10), 0, dp(4));
        parent.addView(label, matchWrap());
        return label;
    }

    private SeekBar addSeekBar(LinearLayout parent, String key, int defValue, int max,
            OnValueChanged listener) {
        SeekBar bar = new SeekBar(this);
        bar.setMax(max);
        bar.setProgress(preferences.getInt(key, defValue));
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(cAccent()));
        bar.setThumbTintList(android.content.res.ColorStateList.valueOf(cAccent()));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (listener != null) {
                    listener.onChanged(progress);
                }
                if (fromUser) {
                    preferences.edit().putInt(key, progress).apply();
                    // 语速改了要立刻生效，否则要等 TTS 引擎下次重新初始化
                    if (KEY_SPEECH_RATE.equals(key)) {
                        NotificationReaderService.applySpeechRateIfReady();
                    }
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        parent.addView(bar, matchWrap());
        if (listener != null) {
            listener.onChanged(bar.getProgress());
        }
        return bar;
    }

    /** 测试播报结束（含被打断、被 mid-exit）后把媒体音量放回去。 */
    private void restoreTestVolume() {
        if (testSavedVolume < 0) {
            return;
        }
        AudioManager audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (audioManager != null) {
            try {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, testSavedVolume, 0);
            } catch (RuntimeException ignored) {
            }
        }
        testSavedVolume = -1;
    }

    private void initializeTestTts() {
        testTts = new TextToSpeech(this, status -> {
            testTtsReady = status == TextToSpeech.SUCCESS;
            if (testTtsReady) {
                testTts.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build());
                testTts.setSpeechRate(Math.max(0.5f,
                        preferences.getInt(KEY_SPEECH_RATE, DEFAULT_SPEECH_RATE) / 100f));
                if (pendingSpeakAfterInit) {
                    pendingSpeakAfterInit = false;
                    speakTestMessage();
                }
                return;
            }
            // 失败后把实例回收掉，否则下次点「测试语音」永远提示「引擎仍在启动」
            TextToSpeech broken = testTts;
            testTts = null;
            pendingSpeakAfterInit = false;
            if (broken != null) {
                try {
                    broken.shutdown();
                } catch (RuntimeException ignored) {
                }
            }
            Toast.makeText(this, R.string.tts_init_failed, Toast.LENGTH_LONG).show();
        });
        testTts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
            @Override
            public void onStart(String utteranceId) {
                runOnUiThread(() -> setTestSpeakingUi(true));
            }

            @Override
            public void onDone(String utteranceId) {
                runOnUiThread(() -> {
                    setTestSpeakingUi(false);
                    restoreTestVolume();
                });
            }

            @Override
            public void onError(String utteranceId) {
                runOnUiThread(() -> {
                    setTestSpeakingUi(false);
                    restoreTestVolume();
                });
            }

            @Override
            public void onStop(String utteranceId, boolean interrupted) {
                runOnUiThread(() -> {
                    setTestSpeakingUi(false);
                    restoreTestVolume();
                });
            }
        });
    }

    private void openAppPicker() {
        Intent intent = new Intent(this, AppPickerActivity.class);
        intent.putExtra(AppPickerActivity.EXTRA_SELECTED_PACKAGES,
                preferences.getString(KEY_ALLOWED_PACKAGES, ""));
        startActivityForResult(intent, REQUEST_PICK_APPS);
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
