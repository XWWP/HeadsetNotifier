package com.sakura.airannounce;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.Collator;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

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
    static final String KEY_SKIP_WHEN_SCREEN_ON = "skip_when_screen_on";
    static final String KEY_STOP_ON_UNLOCK = "stop_on_unlock";
    static final String KEY_MAX_BODY_LENGTH = "max_body_length";
    static final String KEY_SUMMARIZE_LONG_BODY = "summarize_long_body";
    static final int DEFAULT_MAX_BODY_LENGTH = 80;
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

    // 保留原有静态配色常量名以兼容跨类引用（已同步为 Titanium & Cobalt 浅色色板）
    static final int ACCENT_COLOR = 0xFF2563EB;
    static final int BG_COLOR = 0xFFF5F6F8;
    static final int CARD_COLOR = 0xFFFFFFFF;
    static final int TEXT_PRIMARY = 0xFF111418;
    static final int TEXT_SECONDARY = 0xFF5C6570;
    static final int TEXT_TERTIARY = 0xFF8F98A3;
    static final int TONAL_COLOR = 0xFFEBF2FF;
    static final int DIVIDER_COLOR = 0x12111418;

    static final String KEY_FIRST_LAUNCH_DONE = "first_launch_guide_done";

    private static final int TAB_STATUS = 0;
    private static final int TAB_SOUND = 1;
    private static final int TAB_RULES = 2;
    private static final int TAB_GUARD = 3;

    private static final int ICON_HEADSET = 0;
    private static final int ICON_WAVE = 1;
    private static final int ICON_MOON = 2;
    private static final int ICON_SHIELD = 3;
    private static final int ICON_CHECK = 4;
    private static final int ICON_CHEVRON_RIGHT = 5;
    private static final int ICON_CHEVRON_UP = 6;
    private static final int ICON_CHEVRON_DOWN = 7;

    static volatile boolean isForeground;
    /** 进程级三态缓存：null=未探测 / TRUE=方法存在 / FALSE=方法不存在。 */
    private static Boolean sCanUseNotificationFunctionAvailable;
    private static String sSensitiveProbeSummary = "未探测";

    private static final int REQUEST_PERMISSIONS = 1001;
    private static final int REQUEST_PICK_APPS = 1002;

    private SharedPreferences preferences;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable permissionAuditRunnable = this::runPermissionAudit;

    private int currentTab = TAB_STATUS;
    private boolean animateNextTabTransition;
    private boolean permExpanded;
    private boolean advancedExpanded;
    private String whitelistQuery = "";
    private List<AppEntry> cachedAppEntries;
    private boolean loadingApps;
    private String lastPermissionSnapshot;

    // 状态页动态视图引用
    private TextView heroDeviceView;
    private TextView heroSwitchSubView;
    private LinearLayout heroBadgeWrap;
    private GradientDrawable heroStateChipBg;
    private View heroStateDot;
    private TextView heroStateView;
    private HeroWaveView heroWaveView;
    private TactileSwitch enabledSwitch;
    private Button testVoiceBtn;
    private GradientDrawable testVoiceBtnBg;

    // 守护页动态视图引用
    private TextView guardChannelSummaryView;
    private TextView guardPollSummaryView;
    private TextView shizukuStateLabel;
    private Button shizukuGrantButton;
    private Button shizukuApplyButton;
    private TextView shizukuDescView;
    private View shizukuControlGroup;
    private View rootGuardGroup;

    private AlertDialog auditDialog;
    private ScrollView mainScrollView;

    private TextToSpeech testTts;
    private boolean testTtsReady;
    private boolean pendingSpeakAfterInit;
    private boolean isTestSpeaking;
    private int testSavedVolume = -1;
    private boolean guidePending;

    private interface OnBoolChanged {
        void onChanged(boolean checked);
    }

    private interface OnValueChanged {
        void onChanged(int value);
    }

    private interface ValueFormatter {
        String format(int value);
    }

    private final OnBoolChanged enabledSwitchListener = checked -> {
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

    // ---------------- 「Titanium & Cobalt」双套原生极简色板 ----------------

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

    /** 页面画布：浅色清透钛灰白 #F5F6F8 / 深色 OLED 纯黑 #0A0B0D */
    private int cBg() { return isDarkTheme() ? 0xFF0A0B0D : 0xFFF5F6F8; }
    /** 卡片底色：浅色纯白 #FFFFFF / 深色钛炭 #16181C（无硬边框） */
    private int cCard() { return isDarkTheme() ? 0xFF16181C : 0xFFFFFFFF; }
    /** 次级控件底色：浅色 #ECEFF3 / 深色 #22262C */
    private int cSoft() { return isDarkTheme() ? 0xFF22262C : 0xFFECEFF3; }
    /** 开关关闭轨道底色 */
    private int cOff() { return isDarkTheme() ? 0xFF2B3037 : 0xFFDDE2E9; }
    /** 轨道弱底色 */
    private int cMuted() { return isDarkTheme() ? 0xFF22262C : 0xFFECEFF3; }
    /** 主文字 */
    private int cInk() { return isDarkTheme() ? 0xFFF2F4F7 : 0xFF111418; }
    /** 次级文字 */
    private int cInk2() { return isDarkTheme() ? 0xFF96A0AB : 0xFF5C6570; }
    /** 弱文字 / 占位文字 */
    private int cInk3() { return isDarkTheme() ? 0xFF626B75 : 0xFF8F98A3; }
    /** 前景强调色：浅色钴蓝 #2563EB / 深色柔和天蓝 #60A5FA */
    private int cAccent() { return isDarkTheme() ? 0xFF60A5FA : 0xFF2563EB; }
    /** 强调色上叠加的前景（勾选钩 / 滑块握把线） */
    private int cOnAccent() { return 0xFFFFFFFF; }
    /** 轻强调胶囊与气泡底色 */
    private int cTonal() { return isDarkTheme() ? 0x2460A5FA : 0xFFEBF2FF; }
    /** 大面积实体主色：深浅统一沉稳钴蓝 #2563EB（配纯白字与白圆柄） */
    private int cPrimary() { return 0xFF2563EB; }
    /** 大面积实体主色上的文字色 */
    private int cOnPrimary() { return 0xFFFFFFFF; }
    /** 开关滑柄纯白色 */
    private int cKnob() { return 0xFFFFFFFF; }
    /** 当前时刻指针色 */
    private int cSignal() { return isDarkTheme() ? 0xFFFBBF24 : 0xFFD97706; }
    /** 在线正常绿 */
    private int cLive() { return isDarkTheme() ? 0xFF4ADE80 : 0xFF16A34A; }
    private int cLiveSoft() { return isDarkTheme() ? 0x244ADE80 : 0x2416A34A; }
    /** 警示琥珀色 */
    private int cWarn() { return isDarkTheme() ? 0xFFFBBF24 : 0xFFD97706; }
    private int cWarnSoft() { return isDarkTheme() ? 0x24FBBF24 : 0x24D97706; }
    /** 内部分割线（卡片外框不再使用硬描边） */
    private int cBorder() { return Color.TRANSPARENT; }
    private int cDivider() { return isDarkTheme() ? 0x12FFFFFF : 0x12111418; }
    /** 底部悬浮胶囊底栏底色 */
    private int cDockBg() { return isDarkTheme() ? 0xFA16181C : 0xFAFFFFFF; }

    private void applySystemBarColors() {
        Window window = getWindow();
        if (window == null) {
            return;
        }
        boolean dark = isDarkTheme();
        int bg = cBg();
        View decor = window.getDecorView();
        window.setStatusBarColor(bg);
        window.setNavigationBarColor(bg);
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = decor.getWindowInsetsController();
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(dark ? 0 : mask, mask);
            }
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

    private String permissionSnapshot() {
        boolean postOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
        boolean btPermOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
        return (hasNotificationAccess() ? "1" : "0")
                + "|" + (hasBluetoothAudioOutput(this) ? "1" : "0")
                + "|" + (isIgnoringBatteryOptimizations() ? "1" : "0")
                + "|" + (postOk ? "1" : "0")
                + "|" + (btPermOk ? "1" : "0")
                + "|" + sensitiveNotificationState()
                + "|" + (NotificationReaderService.isServiceRunning() ? "1" : "0")
                + "|" + (isDarkTheme() ? "D" : "L");
    }

    @Override
    protected void onResume() {
        super.onResume();
        isForeground = true;
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener);
        String snapshot = permissionSnapshot();
        boolean rebuilt = false;
        if (lastPermissionSnapshot != null && !lastPermissionSnapshot.equals(snapshot)) {
            buildLayout();
            rebuilt = true;
        }
        lastPermissionSnapshot = snapshot;
        if (!rebuilt) {
            rerunShizukuRefresh();
        }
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
            buildLayout();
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

    // ---------------- 主界面四栏悬浮胶囊框架 ----------------

    private void buildLayout() {
        int restoreScroll = mainScrollView == null ? 0 : mainScrollView.getScrollY();

        // 重建前清空旧视图引用，杜绝悬挂引用
        heroDeviceView = null;
        heroSwitchSubView = null;
        heroBadgeWrap = null;
        heroStateChipBg = null;
        heroStateDot = null;
        heroStateView = null;
        heroWaveView = null;
        enabledSwitch = null;
        testVoiceBtn = null;
        testVoiceBtnBg = null;
        guardChannelSummaryView = null;
        guardPollSummaryView = null;
        shizukuStateLabel = null;
        shizukuGrantButton = null;
        shizukuApplyButton = null;
        shizukuDescView = null;
        shizukuControlGroup = null;
        rootGuardGroup = null;

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(cBg());
        root.setFitsSystemWindows(true);

        final View pageView;
        if (currentTab == TAB_RULES) {
            mainScrollView = null;
            ListView rulesList = buildRulesListView();
            pageView = rulesList;
            root.addView(rulesList, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            LinearLayout content = new LinearLayout(this);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setBackgroundColor(cBg());
            // 底部留足 108dp，保证悬浮胶囊底栏绝不遮挡内容
            content.setPadding(dp(16), dp(14), dp(16), dp(108));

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
            pageView = scrollView;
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
        int dockWidth = Math.min(screenWidth - dp(40), dp(346));
        FrameLayout.LayoutParams dockLp = new FrameLayout.LayoutParams(dockWidth, dp(64));
        dockLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        dockLp.bottomMargin = dp(20);
        root.addView(dock, dockLp);

        setContentView(root);
        if (animateNextTabTransition) {
            animateNextTabTransition = false;
            if (pageView != null && ValueAnimator.areAnimatorsEnabled()) {
                pageView.setAlpha(0f);
                pageView.setTranslationY(dp(6));
                pageView.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(140L)
                        .setInterpolator(new DecelerateInterpolator(1.5f))
                        .start();
            }
        }
        applySystemBarColors();
        updateStatus();
        setTestSpeakingUi(isTestSpeaking);
    }

    private View createMasthead() {
        TextView title = new TextView(this);
        if (currentTab == TAB_STATUS) {
            title.setText("耳机播报助手");
        } else if (currentTab == TAB_SOUND) {
            title.setText("声音");
        } else if (currentTab == TAB_RULES) {
            title.setText("规则");
        } else {
            title.setText("守护");
        }
        title.setTextSize(28);
        title.setTextColor(cInk());
        title.setTypeface(null, Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            title.setLetterSpacing(-0.02f);
        }
        title.setPadding(dp(4), dp(6), dp(4), dp(14));
        return title;
    }

    private View createFloatingDock() {
        LinearLayout dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dock.setPadding(dp(6), dp(6), dp(6), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cDockBg());
        bg.setCornerRadius(dp(32));
        dock.setBackground(bg);
        dock.setElevation(dp(8));

        String[] labels = {"状态", "声音", "规则", "守护"};
        int[] icons = {ICON_HEADSET, ICON_WAVE, ICON_MOON, ICON_SHIELD};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            boolean active = currentTab == idx;
            int fg = active ? cAccent() : cInk3();

            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setMinimumHeight(dp(48));
            GradientDrawable pill = new GradientDrawable();
            pill.setColor(active ? cTonal() : Color.TRANSPARENT);
            pill.setCornerRadius(dp(26));
            item.setBackground(wrapRipple(pill, dp(26)));

            VectorIconView icon = new VectorIconView(this, icons[i], fg, 2.0f);
            item.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));

            TextView tab = new TextView(this);
            tab.setText(labels[i]);
            tab.setTextSize(11);
            tab.setGravity(Gravity.CENTER);
            tab.setSingleLine(true);
            tab.setIncludeFontPadding(false);
            tab.setTextColor(fg);
            tab.setTypeface(null, Typeface.BOLD);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tLp.topMargin = dp(2);
            item.addView(tab, tLp);

            item.setOnClickListener(v -> {
                haptic(v);
                if (currentTab != idx) {
                    currentTab = idx;
                    animateNextTabTransition = true;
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

    // ---------------- 纯 Java Canvas 自绘控件群 ----------------

    /** 纯 Canvas 精细圆头线框图标（耳机 / 声波 / 月亮 / 盾牌 / 对勾 / 方向箭头），零 XML 资源。 */
    private final class VectorIconView extends View {
        private int iconType;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        VectorIconView(Context context, int iconType, int color, float strokeDp) {
            super(context);
            this.iconType = iconType;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(getResources().getDisplayMetrics().density * strokeDp);
        }

        void setColor(int color) {
            if (paint.getColor() != color) {
                paint.setColor(color);
                invalidate();
            }
        }

        void setIconType(int iconType) {
            if (this.iconType != iconType) {
                this.iconType = iconType;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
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

            if (iconType == ICON_HEADSET) {
                // 原型状态表盘图标
                canvas.drawCircle(12f * s, 12f * s, 9f * s, paint);
                canvas.drawLine(12f * s, 7f * s, 12f * s, 12f * s, paint);
                canvas.drawLine(12f * s, 12f * s, 15f * s, 14f * s, paint);
            } else if (iconType == ICON_WAVE) {
                canvas.drawLine(4f * s, 10f * s, 4f * s, 14f * s, paint);
                canvas.drawLine(8f * s, 6f * s, 8f * s, 18f * s, paint);
                canvas.drawLine(12f * s, 3f * s, 12f * s, 21f * s, paint);
                canvas.drawLine(16f * s, 7f * s, 16f * s, 17f * s, paint);
                canvas.drawLine(20f * s, 10f * s, 20f * s, 14f * s, paint);
            } else if (iconType == ICON_MOON) {
                // 原型规则日程卡片图标
                rect.set(4f * s, 5f * s, 20f * s, 20f * s);
                canvas.drawRoundRect(rect, 3f * s, 3f * s, paint);
                canvas.drawLine(4f * s, 10f * s, 20f * s, 10f * s, paint);
                canvas.drawLine(9f * s, 3f * s, 9f * s, 7f * s, paint);
                canvas.drawLine(15f * s, 3f * s, 15f * s, 7f * s, paint);
            } else if (iconType == ICON_SHIELD) {
                path.reset();
                path.moveTo(12f * s, 3f * s);
                path.lineTo(19f * s, 6f * s);
                path.lineTo(19f * s, 11f * s);
                path.cubicTo(19f * s, 16f * s, 16f * s, 19.5f * s, 12f * s, 21f * s);
                path.cubicTo(8f * s, 19.5f * s, 5f * s, 16f * s, 5f * s, 11f * s);
                path.lineTo(5f * s, 6f * s);
                path.close();
                canvas.drawPath(path, paint);
            } else if (iconType == ICON_CHECK) {
                path.reset();
                path.moveTo(5f * s, 12.5f * s);
                path.lineTo(9.5f * s, 17f * s);
                path.lineTo(19f * s, 7.5f * s);
                canvas.drawPath(path, paint);
            } else if (iconType == ICON_CHEVRON_RIGHT) {
                path.reset();
                path.moveTo(9f * s, 6f * s);
                path.lineTo(15f * s, 12f * s);
                path.lineTo(9f * s, 18f * s);
                canvas.drawPath(path, paint);
            } else if (iconType == ICON_CHEVRON_UP) {
                path.reset();
                path.moveTo(6f * s, 15f * s);
                path.lineTo(12f * s, 9f * s);
                path.lineTo(18f * s, 15f * s);
                canvas.drawPath(path, paint);
            } else if (iconType == ICON_CHEVRON_DOWN) {
                path.reset();
                path.moveTo(6f * s, 9f * s);
                path.lineTo(12f * s, 15f * s);
                path.lineTo(18f * s, 9f * s);
                canvas.drawPath(path, paint);
            }

            canvas.restore();
        }
    }

    /**
     * 自绘声学弹性开关（彻底替代原生亮蓝 Switch）：
     * 视觉胶囊 48dp × 28dp，触控热区 52dp × 44dp（≥44dp），ValueAnimator 平滑过渡。
     */
    private final class TactileSwitch extends View {
        private boolean checked;
        private float progress;
        private ValueAnimator animator;
        private OnBoolChanged listener;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint knobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF trackRect = new RectF();

        TactileSwitch(Context context, boolean initialChecked) {
            super(context);
            this.checked = initialChecked;
            this.progress = initialChecked ? 1f : 0f;
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(dp(1));
            setClickable(true);
            setFocusable(true);
            setBackground(wrapRipple(null, dp(22)));
            setOnClickListener(v -> {
                if (!isEnabled()) {
                    return;
                }
                haptic(v);
                setChecked(!checked, true, true);
            });
        }

        void setOnCheckedChangeListener(OnBoolChanged listener) {
            this.listener = listener;
        }

        boolean isChecked() {
            return checked;
        }

        void setChecked(boolean newChecked, boolean animate, boolean notify) {
            if (this.checked == newChecked) {
                return;
            }
            this.checked = newChecked;
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            float target = newChecked ? 1f : 0f;
            if (animate && isAttachedToWindow()) {
                animator = ValueAnimator.ofFloat(progress, target);
                animator.setDuration(180L);
                animator.setInterpolator(new DecelerateInterpolator());
                animator.addUpdateListener(a -> {
                    progress = (Float) a.getAnimatedValue();
                    invalidate();
                });
                animator.start();
            } else {
                progress = target;
                invalidate();
            }
            if (notify && listener != null) {
                listener.onChanged(newChecked);
            }
        }

        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            setAlpha(enabled ? 1f : 0.42f);
            invalidate();
        }

        @Override
        protected void onDetachedFromWindow() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            super.onDetachedFromWindow();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(dp(55), dp(44));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float trackW = dp(51);
            float trackH = dp(31);
            float left = (getWidth() - trackW) / 2f;
            float top = (getHeight() - trackH) / 2f;
            float right = left + trackW;
            float bottom = top + trackH;
            float r = trackH / 2f;

            int trackColor = blendColors(cOff(), cPrimary(), progress);
            trackPaint.setColor(trackColor);
            trackRect.set(left, top, right, bottom);
            canvas.drawRoundRect(trackRect, r, r, trackPaint);

            float knobD = dp(27);
            float pad = (trackH - knobD) / 2f;
            float travel = trackW - knobD - pad * 2f;
            float cx = left + pad + knobD / 2f + travel * progress;
            float cy = (top + bottom) / 2f;
            knobPaint.setColor(cKnob());
            knobPaint.setShadowLayer(dp(2), 0f, dp(1), 0x38000000);
            canvas.drawCircle(cx, cy, knobD / 2f, knobPaint);
        }
    }

    /**
     * 自绘胶囊触感滑块（替代细棍 SeekBar）：
     * 28dp 圆角胶囊轨道 + 平滑填充 + 精细刻度圆点 + 握把竖线 + 档位轻震动，触控热区高 44dp。
     */
    private final class CapsuleSliderView extends View {
        private final int[] steps;
        private final int tickEvery;
        private int currentIndex;
        private OnValueChanged onValueChanged;
        private Runnable onStopTracking;

        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bgDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fgDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint gripPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Path clipPath = new Path();

        CapsuleSliderView(Context context, int[] steps, int initialValue, int tickEvery) {
            super(context);
            this.steps = steps;
            this.tickEvery = Math.max(1, tickEvery);
            this.currentIndex = findNearestIndex(steps, initialValue);
            setClickable(true);
        }

        private int findNearestIndex(int[] arr, int target) {
            int bestIdx = 0;
            int bestDiff = Integer.MAX_VALUE;
            for (int i = 0; i < arr.length; i++) {
                int diff = Math.abs(arr[i] - target);
                if (diff < bestDiff) {
                    bestDiff = diff;
                    bestIdx = i;
                }
            }
            return bestIdx;
        }

        int getCurrentValue() {
            return steps[currentIndex];
        }

        void setOnValueChanged(OnValueChanged listener) {
            this.onValueChanged = listener;
        }

        void setOnStopTracking(Runnable onStopTracking) {
            this.onStopTracking = onStopTracking;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                    ? dp(220)
                    : MeasureSpec.getSize(widthMeasureSpec);
            setMeasuredDimension(w, dp(44));
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (!isEnabled()) {
                return false;
            }
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                updateFromTouch(event.getX());
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                updateFromTouch(event.getX());
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (action == MotionEvent.ACTION_UP) {
                    updateFromTouch(event.getX());
                }
                if (onStopTracking != null) {
                    onStopTracking.run();
                }
                return true;
            }
            return super.onTouchEvent(event);
        }

        private void updateFromTouch(float x) {
            float w = getWidth();
            float pad = dp(14);
            float usable = Math.max(1f, w - pad * 2f);
            float fraction = (x - pad) / usable;
            if (fraction < 0f) {
                fraction = 0f;
            } else if (fraction > 1f) {
                fraction = 1f;
            }
            int newIndex = Math.round(fraction * (steps.length - 1));
            if (newIndex != currentIndex) {
                currentIndex = newIndex;
                performHapticFeedback(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1
                        ? HapticFeedbackConstants.TEXT_HANDLE_MOVE
                        : HapticFeedbackConstants.CLOCK_TICK);
                invalidate();
                if (onValueChanged != null) {
                    onValueChanged.onChanged(steps[currentIndex]);
                }
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) {
                return;
            }
            float pillH = dp(20);
            float top = (h - pillH) / 2f;
            float bottom = top + pillH;
            float r = pillH / 2f;

            trackPaint.setColor(cSoft());
            fillPaint.setColor(cPrimary());
            bgDotPaint.setColor(withAlpha(cInk3(), 0.55f));
            fgDotPaint.setColor(withAlpha(cOnAccent(), 0.45f));
            gripPaint.setColor(cOnAccent());

            // 1. 背景胶囊轨道
            rect.set(0f, top, w, bottom);
            canvas.drawRoundRect(rect, r, r, trackPaint);

            float cy = (top + bottom) / 2f;
            float dotR = dp(2);
            float minFill = dp(24);
            float usable = Math.max(0f, w - minFill);
            int n = steps.length;

            // 2. 背景刻度点
            if (n > 1) {
                for (int i = 0; i < n; i += tickEvery) {
                    float dx = (minFill / 2f) + usable * (i / (float) (n - 1));
                    canvas.drawCircle(dx, cy, dotR, bgDotPaint);
                }
            }

            // 3. 前景填充胶囊 + 前景刻度点 + 白色握把竖线
            float frac = n <= 1 ? 1f : (currentIndex / (float) (n - 1));
            float fillW = minFill + usable * frac;
            rect.set(0f, top, fillW, bottom);
            canvas.drawRoundRect(rect, r, r, fillPaint);

            canvas.save();
            clipPath.reset();
            clipPath.addRoundRect(rect, r, r, Path.Direction.CW);
            canvas.clipPath(clipPath);
            if (n > 1) {
                for (int i = 0; i < n; i += tickEvery) {
                    float dx = (minFill / 2f) + usable * (i / (float) (n - 1));
                    canvas.drawCircle(dx, cy, dotR, fgDotPaint);
                }
            }
            float gripW = dp(3.5f);
            float gripRight = fillW - dp(8);
            float gripLeft = gripRight - gripW;
            rect.set(gripLeft, top + dp(4), gripRight, bottom - dp(4));
            canvas.drawRoundRect(rect, gripW / 2f, gripW / 2f, gripPaint);
            canvas.restore();
        }
    }

    /**
     * 首页核心主卡 22 柱极简声波条（Titanium & Cobalt 原型）：
     * 待机时完全静止于低矮柔和的静态轮廓（零耗电），仅在真实 TTS 测试播报时律动。
     */
    private final class HeroWaveView extends View {
        private boolean animating;
        private float phase;
        private ValueAnimator animator;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final float[] baseHeights = {
                8, 14, 22, 30, 18, 36, 24, 12, 28, 38, 20,
                10, 26, 34, 16, 24, 32, 12, 20, 28, 14, 8
        };

        HeroWaveView(Context context) {
            super(context);
        }

        void setAnimating(boolean active) {
            if (this.animating == active) {
                return;
            }
            this.animating = active;
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            if (active && isAttachedToWindow()) {
                startLoop();
            } else {
                phase = 0f;
                invalidate();
            }
        }

        private void startLoop() {
            if (animator != null) {
                animator.cancel();
            }
            animator = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2.0));
            animator.setDuration(1100L);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(a -> {
                phase = (Float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (animating) {
                startLoop();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            super.onDetachedFromWindow();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                    ? dp(280) : MeasureSpec.getSize(widthMeasureSpec);
            setMeasuredDimension(w, dp(44));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) {
                return;
            }
            int count = baseHeights.length;
            float gap = dp(4);
            float barW = Math.max(dp(3), (w - gap * (count - 1)) / count);
            paint.setColor(withAlpha(cAccent(), animating ? 0.92f : 0.72f));

            for (int i = 0; i < count; i++) {
                float bh;
                if (animating) {
                    float wave = (float) Math.sin(phase * 2f - i * 0.55f);
                    float wave2 = (float) Math.cos(phase - i * 0.31f);
                    float factor = 0.35f + 0.65f * ((wave * 0.6f + wave2 * 0.4f + 1f) * 0.5f);
                    bh = Math.max(dp(5), dp(baseHeights[i]) * factor);
                } else {
                    bh = Math.max(dp(4), dp(baseHeights[i] * 0.25f));
                }
                if (bh > h) {
                    bh = h;
                }
                float left = i * (barW + gap);
                float top = (h - bh) / 2f;
                rect.set(left, top, left + barW, top + bh);
                canvas.drawRoundRect(rect, dp(3), dp(3), paint);
            }
        }
    }

    /**
     * 24 小时勿扰区间条：严格在 onMeasure 中锁定高度 20dp（内含 12dp 圆角色带 + 20dp 高当前时刻指针），
     * 静默段与当前时刻指针严格按 nowMin / 1440f 比例绘制。
     */
    private final class QuietBandView extends View {
        private final int startMin;
        private final int endMin;
        private final boolean dndActive;
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint nowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clipPath = new Path();
        private final RectF rect = new RectF();

        QuietBandView(Context context, int startMin, int endMin, boolean dndActive) {
            super(context);
            this.startMin = Math.max(0, Math.min(1440, startMin));
            this.endMin = Math.max(0, Math.min(1440, endMin));
            this.dndActive = dndActive;
            trackPaint.setColor(cMuted());
            fillPaint.setColor(withAlpha(cPrimary(), dndActive ? 0.92f : 0.32f));
            nowPaint.setColor(cSignal());
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                    ? dp(240)
                    : MeasureSpec.getSize(widthMeasureSpec);
            setMeasuredDimension(width, dp(20));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0f || h <= 0f) {
                return;
            }
            float barH = dp(12);
            float top = (h - barH) / 2f;
            float bottom = top + barH;
            float r = barH / 2f;

            rect.set(0f, top, w, bottom);
            canvas.drawRoundRect(rect, r, r, trackPaint);

            if (startMin != endMin) {
                canvas.save();
                clipPath.reset();
                clipPath.addRoundRect(rect, r, r, Path.Direction.CW);
                canvas.clipPath(clipPath);
                if (startMin < endMin) {
                    drawSegment(canvas, w, top, bottom, r, startMin, endMin);
                } else {
                    drawSegment(canvas, w, top, bottom, r, startMin, 1440);
                    drawSegment(canvas, w, top, bottom, r, 0, endMin);
                }
                canvas.restore();
            }

            Calendar cal = Calendar.getInstance();
            int nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
            float lineW = dp(2);
            float nowX = (w - lineW) * (nowMin / 1440f);
            rect.set(nowX, 0f, nowX + lineW, h);
            canvas.drawRoundRect(rect, lineW / 2f, lineW / 2f, nowPaint);
        }

        private void drawSegment(Canvas canvas, float totalW,
                float top, float bottom, float r, int fromMin, int toMin) {
            float left = totalW * (fromMin / 1440f);
            float right = Math.max(left + dp(3), totalW * (toMin / 1440f));
            rect.set(left, top, Math.min(totalW, right), bottom);
            canvas.drawRoundRect(rect, r, r, fillPaint);
        }
    }

    // ---------------- TAB 1: 状态 ----------------

    private void buildStatusTab(LinearLayout parent) {
        parent.addView(createStatusHeroCard(), matchWrap());

        LinearLayout.LayoutParams permLp = matchWrap();
        permLp.topMargin = dp(12);
        parent.addView(createPermissionSection(), permLp);

        testVoiceBtnBg = new GradientDrawable();
        testVoiceBtnBg.setColor(cPrimary());
        testVoiceBtnBg.setCornerRadius(dp(26));

        Button testBtn = new Button(this);
        testBtn.setText(R.string.test_voice);
        testBtn.setTextColor(cOnPrimary());
        testBtn.setTextSize(17);
        testBtn.setTypeface(null, Typeface.BOLD);
        testBtn.setAllCaps(false);
        testBtn.setBackground(wrapRipple(testVoiceBtnBg, dp(26)));
        testBtn.setMinHeight(dp(52));
        testBtn.setMinimumHeight(dp(52));
        testBtn.setStateListAnimator(null);
        testBtn.setOnClickListener(v -> {
            boolean bt = hasBluetoothAudioOutput(this);
            Toast.makeText(this, bt
                    ? "正在通过 " + getConnectedBluetoothDeviceName(this) + " 播报测试语音…"
                    : "未连接蓝牙耳机，已通过外放试听…", Toast.LENGTH_SHORT).show();
            speakTestMessage();
        });
        attachPressScale(testBtn);
        testVoiceBtn = testBtn;

        LinearLayout.LayoutParams testLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        testLp.topMargin = dp(14);
        parent.addView(testBtn, testLp);
    }

    private View createStatusHeroCard() {
        LinearLayout card = createCard(cCard(), dp(22));
        card.setPadding(dp(20), dp(22), dp(20), dp(10));

        TextView lbl = new TextView(this);
        lbl.setText("当前输出设备");
        lbl.setTextSize(13);
        lbl.setTextColor(cInk3());
        lbl.setTypeface(null, Typeface.BOLD);
        card.addView(lbl, matchWrap());

        TextView device = new TextView(this);
        device.setText(getConnectedBluetoothDeviceName(this));
        device.setTextSize(26);
        device.setTextColor(cInk());
        device.setTypeface(null, Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            device.setLetterSpacing(-0.02f);
        }
        device.setSingleLine(true);
        device.setEllipsize(TextUtils.TruncateAt.END);
        device.setPadding(0, dp(4), 0, dp(10));
        heroDeviceView = device;
        card.addView(device, matchWrap());

        // 状态胶囊徽章
        heroBadgeWrap = new LinearLayout(this);
        heroBadgeWrap.setOrientation(LinearLayout.HORIZONTAL);
        heroBadgeWrap.setGravity(Gravity.CENTER_VERTICAL);
        heroBadgeWrap.setPadding(dp(12), dp(4), dp(12), dp(4));
        heroStateChipBg = new GradientDrawable();
        heroStateChipBg.setCornerRadius(dp(13));
        heroStateChipBg.setColor(cTonal());
        heroBadgeWrap.setBackground(heroStateChipBg);

        heroStateDot = createStatusDot(cAccent(), dp(6));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(6), dp(6));
        dotLp.rightMargin = dp(6);
        heroBadgeWrap.addView(heroStateDot, dotLp);

        TextView state = new TextView(this);
        state.setTextSize(13);
        state.setTypeface(null, Typeface.BOLD);
        state.setTextColor(cAccent());
        state.setText("等待耳机");
        heroStateView = state;
        heroBadgeWrap.addView(state);

        card.addView(heroBadgeWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)));

        // 22 柱极简声波条（待机静态、测试播报时动态律动）
        heroWaveView = new HeroWaveView(this);
        LinearLayout.LayoutParams waveLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        waveLp.topMargin = dp(18);
        waveLp.bottomMargin = dp(14);
        card.addView(heroWaveView, waveLp);

        card.addView(createFullDivider());

        LinearLayout switchRow = new LinearLayout(this);
        switchRow.setOrientation(LinearLayout.HORIZONTAL);
        switchRow.setGravity(Gravity.CENTER_VERTICAL);
        switchRow.setMinimumHeight(dp(62));
        switchRow.setPadding(0, dp(8), 0, dp(4));

        LinearLayout swTextCol = new LinearLayout(this);
        swTextCol.setOrientation(LinearLayout.VERTICAL);

        TextView switchTitle = new TextView(this);
        switchTitle.setText("通知播报");
        switchTitle.setTextSize(16);
        switchTitle.setTextColor(cInk());
        switchTitle.setTypeface(null, Typeface.BOLD);
        swTextCol.addView(switchTitle, matchWrap());

        TextView switchSub = new TextView(this);
        switchSub.setTextSize(13);
        switchSub.setTextColor(cInk2());
        switchSub.setPadding(0, dp(2), 0, 0);
        heroSwitchSubView = switchSub;
        swTextCol.addView(switchSub, matchWrap());

        switchRow.addView(swTextCol, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        enabledSwitch = new TactileSwitch(this, preferences.getBoolean(KEY_ENABLED, true));
        enabledSwitch.setOnCheckedChangeListener(enabledSwitchListener);
        switchRow.addView(enabledSwitch);

        switchRow.setClickable(true);
        applyRipple(switchRow, dp(12));
        switchRow.setOnClickListener(v -> {
            if (enabledSwitch != null && enabledSwitch.isEnabled()) {
                haptic(v);
                enabledSwitch.setChecked(!enabledSwitch.isChecked(), true, true);
            }
        });

        card.addView(switchRow, matchWrap());
        return card;
    }

    private View createPermissionSection() {
        boolean access = hasNotificationAccess();
        boolean battery = isIgnoringBatteryOptimizations();
        boolean btPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
        boolean postPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
        boolean android15 = Build.VERSION.SDK_INT >= 35;
        int sensitiveState = sensitiveNotificationState();
        boolean sensitiveNeedsAction = android15 && sensitiveState != 1;

        boolean allReady = access && battery && btPerm && postPerm && !sensitiveNeedsAction;
        LinearLayout card = createCard(cCard(), dp(20));

        if (allReady && !permExpanded) {
            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setColor(cCard());
            cardBg.setCornerRadius(dp(20));
            cardBg.setStroke(dp(1), cBorder());
            card.setBackground(wrapRipple(cardBg, dp(20)));
            card.setClickable(true);
            card.setOnClickListener(v -> {
                haptic(v);
                permExpanded = true;
                buildLayout();
            });

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(36));

            View dot = createStatusDot(cLive(), dp(8));
            LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
            dotLp.rightMargin = dp(10);
            row.addView(dot, dotLp);

            TextView summary = new TextView(this);
            summary.setText("系统权限已就绪");
            summary.setTextSize(14);
            summary.setTextColor(cInk());
            row.addView(summary, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView detail = new TextView(this);
            detail.setText("查看 ›");
            detail.setTextSize(13);
            detail.setTextColor(cAccent());
            detail.setTypeface(null, Typeface.BOLD);
            row.addView(detail);

            card.addView(row, matchWrap());
            return card;
        }

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(0, 0, 0, dp(6));

        TextView header = new TextView(this);
        header.setText("系统权限");
        header.setTextSize(15);
        header.setTextColor(cInk());
        header.setTypeface(null, Typeface.BOLD);
        headerRow.addView(header, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (allReady) {
            TextView collapseBtn = new TextView(this);
            collapseBtn.setText("收起 ‹");
            collapseBtn.setTextSize(13);
            collapseBtn.setTextColor(cAccent());
            collapseBtn.setTypeface(null, Typeface.BOLD);
            collapseBtn.setGravity(Gravity.CENTER);
            collapseBtn.setMinimumHeight(dp(44));
            collapseBtn.setPadding(dp(10), 0, dp(4), 0);
            applyRipple(collapseBtn, dp(10));
            collapseBtn.setOnClickListener(v -> {
                haptic(v);
                permExpanded = false;
                buildLayout();
            });
            headerRow.addView(collapseBtn);
        }
        card.addView(headerRow, matchWrap());

        // 1. 通知使用权
        card.addView(createPermStatusRow("通知使用权", access,
                access ? "已授予" : "未授予", "去授权", this::openNotificationSettings));

        // 2. 敏感通知（Android 15+ 显示真实三态；低版本视为已允许）
        if (android15) {
            card.addView(createFullDivider());
            String sensLabel = sensitiveState == 1 ? "已允许"
                    : (sensitiveState == -1 ? "已禁止" : "检测受限");
            card.addView(createPermStatusRow("敏感通知", sensitiveState == 1,
                    sensLabel, "去确认", this::openSensitiveNotificationSettings));
        }

        // 3. 电池优化
        card.addView(createFullDivider());
        card.addView(createPermStatusRow("电池优化", battery,
                battery ? "已忽略" : "未豁免", "去设置", this::requestIgnoreBatteryOptimizations));

        // 4. 蓝牙连接
        card.addView(createFullDivider());
        card.addView(createPermStatusRow("蓝牙连接", btPerm,
                btPerm ? "已授权" : "未授权", "去授权", this::requestRuntimePermissionsIfNeeded));

        // 5. 通知权限（仅当缺失时补充展示，避免日常冗余）
        if (!postPerm) {
            card.addView(createFullDivider());
            card.addView(createPermStatusRow("通知权限", false,
                    "未授予", "去授权", this::requestRuntimePermissionsIfNeeded));
        }

        return card;
    }

    private View createPermStatusRow(String name, boolean ok, String statusText,
            String actionLabel, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(50));

        TextView title = new TextView(this);
        title.setText(name);
        title.setTextSize(14);
        title.setTextColor(cInk());
        row.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View dot = createStatusDot(ok ? cLive() : cWarn(), dp(6));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(6), dp(6));
        dotLp.rightMargin = dp(6);
        row.addView(dot, dotLp);

        TextView st = new TextView(this);
        st.setText(statusText);
        st.setTextSize(13);
        st.setTextColor(ok ? cLive() : cWarn());
        st.setTypeface(null, Typeface.BOLD);
        row.addView(st);

        if (!ok && action != null) {
            FrameLayout pillWrap = new FrameLayout(this);
            pillWrap.setMinimumHeight(dp(44));
            pillWrap.setPadding(dp(8), dp(6), 0, dp(6));

            TextView pill = new TextView(this);
            pill.setText(actionLabel);
            pill.setTextSize(13);
            pill.setTextColor(cAccent());
            pill.setTypeface(null, Typeface.BOLD);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(dp(12), 0, dp(12), 0);
            GradientDrawable pillBg = new GradientDrawable();
            pillBg.setColor(cTonal());
            pillBg.setCornerRadius(dp(16));
            pill.setBackground(wrapRipple(pillBg, dp(16)));
            pill.setOnClickListener(v -> {
                haptic(v);
                action.run();
            });

            FrameLayout.LayoutParams pLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
            pLp.gravity = Gravity.CENTER_VERTICAL;
            pillWrap.addView(pill, pLp);
            row.addView(pillWrap);

            row.setClickable(true);
            applyRipple(row, dp(10));
            row.setOnClickListener(v -> {
                haptic(v);
                action.run();
            });
        }
        return row;
    }

    private void setTestSpeakingUi(boolean speaking) {
        isTestSpeaking = speaking;
        if (heroWaveView != null) {
            heroWaveView.setAnimating(speaking);
        }
        if (testVoiceBtn != null) {
            testVoiceBtn.setText(speaking ? "播报中…" : getString(R.string.test_voice));
        }
    }

    // ---------------- TAB 2: 声音 ----------------

    private void buildSoundTab(LinearLayout parent) {
        LinearLayout contentCard = createCard(cCard(), dp(22));

        TextView cardTitle = new TextView(this);
        cardTitle.setText("播报效果预览");
        cardTitle.setTextSize(13);
        cardTitle.setTextColor(cInk3());
        cardTitle.setTypeface(null, Typeface.BOLD);
        contentCard.addView(cardTitle, matchWrap());

        LinearLayout previewBox = new LinearLayout(this);
        previewBox.setOrientation(LinearLayout.VERTICAL);
        previewBox.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable pvBg = new GradientDrawable();
        pvBg.setColor(cTonal());
        pvBg.setCornerRadii(new float[]{
                dp(20), dp(20), dp(20), dp(20), dp(20), dp(20), dp(6), dp(6)});
        previewBox.setBackground(pvBg);

        TextView pvSmall = new TextView(this);
        pvSmall.setText("将朗读");
        pvSmall.setTextSize(12);
        pvSmall.setTextColor(cAccent());
        pvSmall.setTypeface(null, Typeface.BOLD);
        previewBox.addView(pvSmall, matchWrap());

        final TextView previewText = new TextView(this);
        previewText.setTextSize(16);
        previewText.setTextColor(cInk());
        previewText.setLineSpacing(dp(2), 1.08f);
        previewText.setPadding(0, dp(3), 0, 0);
        previewBox.addView(previewText, matchWrap());

        LinearLayout.LayoutParams pvLp = matchWrap();
        pvLp.topMargin = dp(8);
        pvLp.bottomMargin = dp(6);
        contentCard.addView(previewBox, pvLp);

        Runnable refreshPreview = () -> previewText.setText(buildSampleAnnouncementPreview());
        refreshPreview.run();

        addSwitchRow(contentCard, "播报应用名", KEY_READ_APP_NAME, true, false, refreshPreview);
        addSwitchRow(contentCard, "播报标题", KEY_READ_TITLE, true, true, refreshPreview);
        addSwitchRow(contentCard, "播报正文", KEY_READ_BODY, true, true, refreshPreview);
        parent.addView(contentCard, matchWrap());

        // 语音参数卡片
        LinearLayout voiceCard = createCard(cCard(), dp(20));
        TextView voiceTitle = new TextView(this);
        voiceTitle.setText("语音参数");
        voiceTitle.setTextSize(15);
        voiceTitle.setTextColor(cInk());
        voiceTitle.setTypeface(null, Typeface.BOLD);
        voiceCard.addView(voiceTitle, matchWrap());

        addSliderHeader(voiceCard, "语速", dp(10));
        int[] rateSteps = buildRangeSteps(50, 200, 5);
        addCapsuleSliderRow(voiceCard, rateSteps,
                preferences.getInt(KEY_SPEECH_RATE, DEFAULT_SPEECH_RATE),
                5,
                value -> value + "%",
                value -> {
                    preferences.edit().putInt(KEY_SPEECH_RATE, value).apply();
                    NotificationReaderService.applySpeechRateIfReady();
                },
                null);

        addSliderHeader(voiceCard, "目标音量", dp(12));
        int[] volSteps = buildRangeSteps(0, 100, 5);
        addCapsuleSliderRow(voiceCard, volSteps,
                preferences.getInt(KEY_VOLUME_PERCENT, DEFAULT_VOLUME_PERCENT),
                5,
                value -> value + "%",
                value -> preferences.edit().putInt(KEY_VOLUME_PERCENT, value).apply(),
                null);

        addSliderHeader(voiceCard, "正文长度阈值", dp(12));
        int[] bodyLenSteps = buildRangeSteps(20, 200, 10);
        int savedBodyLen = Math.max(20, Math.min(200,
                preferences.getInt(KEY_MAX_BODY_LENGTH, DEFAULT_MAX_BODY_LENGTH)));
        addCapsuleSliderRow(voiceCard, bodyLenSteps,
                savedBodyLen,
                10,
                value -> value + "字",
                value -> preferences.edit().putInt(KEY_MAX_BODY_LENGTH, value).apply(),
                null);

        View spacer = new View(this);
        voiceCard.addView(spacer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6)));

        addSwitchRow(voiceCard, "播报时自动提升音量", KEY_BOOST_VOLUME, true, true, null);
        addSwitchRow(voiceCard, "播报前提示音", KEY_BEEP, true, true, null);
        addSwitchRow(voiceCard, "超长正文只报概览（超过阈值不念全文）", KEY_SUMMARIZE_LONG_BODY, false, true, null);
        voiceCard.addView(createFullDivider());

        LinearLayout ttsRow = new LinearLayout(this);
        ttsRow.setOrientation(LinearLayout.HORIZONTAL);
        ttsRow.setGravity(Gravity.CENTER_VERTICAL);
        ttsRow.setMinimumHeight(dp(50));
        ttsRow.setClickable(true);
        applyRipple(ttsRow, dp(10));
        ttsRow.setOnClickListener(v -> {
            haptic(v);
            openTtsSettings();
        });

        TextView ttsLbl = new TextView(this);
        ttsLbl.setText("系统 TTS 语音引擎设置");
        ttsLbl.setTextSize(14);
        ttsLbl.setTextColor(cInk());
        ttsRow.addView(ttsLbl, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        VectorIconView ttsArrow = new VectorIconView(this, ICON_CHEVRON_RIGHT, cInk3(), 1.9f);
        ttsRow.addView(ttsArrow, new LinearLayout.LayoutParams(dp(18), dp(18)));
        voiceCard.addView(ttsRow, matchWrap());

        LinearLayout.LayoutParams vcLp = matchWrap();
        vcLp.topMargin = dp(12);
        parent.addView(voiceCard, vcLp);
    }

    private int[] buildRangeSteps(int min, int max, int step) {
        int count = ((max - min) / step) + 1;
        int[] arr = new int[count];
        for (int i = 0; i < count; i++) {
            arr[i] = min + i * step;
        }
        return arr;
    }

    private void addSliderHeader(LinearLayout parent, String text, int topMarginPx) {
        TextView lbl = new TextView(this);
        lbl.setText(text);
        lbl.setTextSize(13);
        lbl.setTextColor(cInk2());
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = topMarginPx;
        lp.bottomMargin = dp(2);
        parent.addView(lbl, lp);
    }

    private void addCapsuleSliderRow(LinearLayout parent, int[] steps, int initialValue,
            int tickEvery, ValueFormatter formatter, OnValueChanged onChanged,
            Runnable onStopTracking) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        CapsuleSliderView slider = new CapsuleSliderView(this, steps, initialValue, tickEvery);

        final TextView valueView = new TextView(this);
        valueView.setTextSize(14);
        valueView.setTextColor(cInk());
        valueView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        valueView.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        valueView.setText(formatter.format(slider.getCurrentValue()));

        slider.setOnValueChanged(val -> {
            valueView.setText(formatter.format(val));
            if (onChanged != null) {
                onChanged.onChanged(val);
            }
        });
        slider.setOnStopTracking(onStopTracking);

        row.addView(slider, new LinearLayout.LayoutParams(0, dp(44), 1f));
        LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(dp(56),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        vLp.leftMargin = dp(10);
        row.addView(valueView, vLp);

        parent.addView(row, matchWrap());
    }

    private String buildSampleAnnouncementPreview() {
        boolean readApp = preferences.getBoolean(KEY_READ_APP_NAME, true);
        boolean readTitle = preferences.getBoolean(KEY_READ_TITLE, true);
        boolean readBody = preferences.getBoolean(KEY_READ_BODY, true);
        List<String> parts = new ArrayList<>();
        if (readApp) {
            parts.add("微信");
        }
        if (readTitle) {
            parts.add("张三");
        }
        if (readBody) {
            parts.add("晚上七点老地方见？");
        }
        if (parts.isEmpty()) {
            return "（未选择任何播报内容）";
        }
        return TextUtils.join("，", parts);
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

    // ---------------- TAB 3: 规则（自绘分钟级勿扰 + 24h 时间条 + 深浅适配白名单） ----------------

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

        // ---- Header: 标题 + 勿扰卡片 + 白名单卡片顶部 ----
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(16), dp(14), dp(16), 0);
        header.addView(createMasthead(), matchWrap());

        LinearLayout dndCard = createCard(cCard(), dp(20));
        boolean dndOn = preferences.getBoolean(KEY_DND_ENABLED, false);

        LinearLayout dndHead = new LinearLayout(this);
        dndHead.setOrientation(LinearLayout.HORIZONTAL);
        dndHead.setGravity(Gravity.CENTER_VERTICAL);
        dndHead.setMinimumHeight(dp(48));

        LinearLayout dndTextCol = new LinearLayout(this);
        dndTextCol.setOrientation(LinearLayout.VERTICAL);
        TextView dndTitle = new TextView(this);
        dndTitle.setText("勿扰时段");
        dndTitle.setTextSize(15);
        dndTitle.setTextColor(cInk());
        dndTitle.setTypeface(null, Typeface.BOLD);
        dndTextCol.addView(dndTitle);
        TextView dndSub = new TextView(this);
        dndSub.setText("此时段内不播报通知");
        dndSub.setTextSize(12);
        dndSub.setTextColor(cInk3());
        dndSub.setPadding(0, dp(2), 0, 0);
        dndTextCol.addView(dndSub);
        dndHead.addView(dndTextCol, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TactileSwitch dndSwitch = new TactileSwitch(this, dndOn);
        dndSwitch.setOnCheckedChangeListener(checked -> {
            preferences.edit().putBoolean(KEY_DND_ENABLED, checked).apply();
            Toast.makeText(this, checked ? "勿扰时段已开启" : "勿扰时段已关闭", Toast.LENGTH_SHORT).show();
            buildLayout();
        });
        dndHead.addView(dndSwitch);
        dndHead.setClickable(true);
        applyRipple(dndHead, dp(12));
        dndHead.setOnClickListener(v -> {
            haptic(v);
            dndSwitch.setChecked(!dndSwitch.isChecked(), true, true);
        });
        dndCard.addView(dndHead, matchWrap());

        int startH = preferences.getInt(KEY_DND_START, 23);
        int startM = preferences.getInt(KEY_DND_START_MIN, 0);
        int endH = preferences.getInt(KEY_DND_END, 7);
        int endM = preferences.getInt(KEY_DND_END_MIN, 0);
        int startTotal = startH * 60 + startM;
        int endTotal = endH * 60 + endM;

        LinearLayout timeRow = new LinearLayout(this);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setGravity(Gravity.CENTER_VERTICAL);
        timeRow.setAlpha(dndOn ? 1f : 0.5f);
        LinearLayout.LayoutParams timeLp = matchWrap();
        timeLp.topMargin = dp(12);
        timeLp.bottomMargin = dp(14);

        View startBtn = createTimeDisplayTile("开始", formatTime(startH, startM), dndOn, () ->
                showMinuteTimePickerDialog(true));
        View endBtn = createTimeDisplayTile("结束", formatTime(endH, endM), dndOn, () ->
                showMinuteTimePickerDialog(false));

        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sLp.rightMargin = dp(10);
        timeRow.addView(startBtn, sLp);
        timeRow.addView(endBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        dndCard.addView(timeRow, timeLp);

        QuietBandView bandView = new QuietBandView(this, startTotal, endTotal, dndOn);
        dndCard.addView(bandView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(20)));
        dndCard.addView(createHourTicksRow(), matchWrap());

        TextView dndDesc = new TextView(this);
        dndDesc.setText(buildDndSummaryText(startTotal, endTotal, dndOn));
        dndDesc.setTextSize(12);
        dndDesc.setTextColor(cInk2());
        dndDesc.setPadding(0, dp(8), 0, 0);
        dndCard.addView(dndDesc, matchWrap());
        header.addView(dndCard, matchWrap());

        LinearLayout screenSkipCard = createCard(cCard(), dp(20));
        boolean screenSkipOn = preferences.getBoolean(KEY_SKIP_WHEN_SCREEN_ON, false);

        LinearLayout screenSkipHead = new LinearLayout(this);
        screenSkipHead.setOrientation(LinearLayout.HORIZONTAL);
        screenSkipHead.setGravity(Gravity.CENTER_VERTICAL);
        screenSkipHead.setMinimumHeight(dp(48));

        LinearLayout screenSkipTextCol = new LinearLayout(this);
        screenSkipTextCol.setOrientation(LinearLayout.VERTICAL);
        TextView screenSkipTitle = new TextView(this);
        screenSkipTitle.setText("使用手机时不播报");
        screenSkipTitle.setTextSize(15);
        screenSkipTitle.setTextColor(cInk());
        screenSkipTitle.setTypeface(null, Typeface.BOLD);
        screenSkipTextCol.addView(screenSkipTitle);
        TextView screenSkipSub = new TextView(this);
        screenSkipSub.setText("解锁亮屏时暂停，息屏或锁屏来通知仍正常播报");
        screenSkipSub.setTextSize(12);
        screenSkipSub.setTextColor(cInk3());
        screenSkipSub.setPadding(0, dp(2), 0, 0);
        screenSkipTextCol.addView(screenSkipSub);
        screenSkipHead.addView(screenSkipTextCol, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TactileSwitch screenSkipSwitch = new TactileSwitch(this, screenSkipOn);
        screenSkipSwitch.setOnCheckedChangeListener(checked -> {
            preferences.edit().putBoolean(KEY_SKIP_WHEN_SCREEN_ON, checked).apply();
            Toast.makeText(this, checked ? "已开启：使用手机时不播报" : "已关闭：亮屏也照常播报",
                    Toast.LENGTH_SHORT).show();
        });
        screenSkipHead.addView(screenSkipSwitch);
        screenSkipHead.setClickable(true);
        applyRipple(screenSkipHead, dp(12));
        screenSkipHead.setOnClickListener(v -> {
            haptic(v);
            screenSkipSwitch.setChecked(!screenSkipSwitch.isChecked(), true, true);
        });
        screenSkipCard.addView(screenSkipHead, matchWrap());
        LinearLayout.LayoutParams screenSkipCardLp = matchWrap();
        screenSkipCardLp.topMargin = dp(12);
        header.addView(screenSkipCard, screenSkipCardLp);

        LinearLayout stopUnlockCard = createCard(cCard(), dp(20));
        boolean stopUnlockOn = preferences.getBoolean(KEY_STOP_ON_UNLOCK, false);

        LinearLayout stopUnlockHead = new LinearLayout(this);
        stopUnlockHead.setOrientation(LinearLayout.HORIZONTAL);
        stopUnlockHead.setGravity(Gravity.CENTER_VERTICAL);
        stopUnlockHead.setMinimumHeight(dp(48));

        LinearLayout stopUnlockTextCol = new LinearLayout(this);
        stopUnlockTextCol.setOrientation(LinearLayout.VERTICAL);
        TextView stopUnlockTitle = new TextView(this);
        stopUnlockTitle.setText("解锁时立即停止播报");
        stopUnlockTitle.setTextSize(15);
        stopUnlockTitle.setTextColor(cInk());
        stopUnlockTitle.setTypeface(null, Typeface.BOLD);
        stopUnlockTextCol.addView(stopUnlockTitle);
        TextView stopUnlockSub = new TextView(this);
        stopUnlockSub.setText("播报途中解锁手机立即静音，独立开关不依赖上方设置");
        stopUnlockSub.setTextSize(12);
        stopUnlockSub.setTextColor(cInk3());
        stopUnlockSub.setPadding(0, dp(2), 0, 0);
        stopUnlockTextCol.addView(stopUnlockSub);
        stopUnlockHead.addView(stopUnlockTextCol, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TactileSwitch stopUnlockSwitch = new TactileSwitch(this, stopUnlockOn);
        stopUnlockSwitch.setOnCheckedChangeListener(checked -> {
            preferences.edit().putBoolean(KEY_STOP_ON_UNLOCK, checked).apply();
            Toast.makeText(this, checked ? "已开启：解锁时立即停止播报" : "已关闭：解锁不打断当前播报",
                    Toast.LENGTH_SHORT).show();
        });
        stopUnlockHead.addView(stopUnlockSwitch);
        stopUnlockHead.setClickable(true);
        applyRipple(stopUnlockHead, dp(12));
        stopUnlockHead.setOnClickListener(v -> {
            haptic(v);
            stopUnlockSwitch.setChecked(!stopUnlockSwitch.isChecked(), true, true);
        });
        stopUnlockCard.addView(stopUnlockHead, matchWrap());
        LinearLayout.LayoutParams stopUnlockCardLp = matchWrap();
        stopUnlockCardLp.topMargin = dp(12);
        header.addView(stopUnlockCard, stopUnlockCardLp);

        // 白名单卡片上沿（与列表行和底栏无缝拼成完整 22dp 无边框圆角卡片）
        LinearLayout wlHeaderBox = new LinearLayout(this);
        wlHeaderBox.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable wlTopBg = new GradientDrawable();
        wlTopBg.setColor(cCard());
        wlTopBg.setCornerRadii(new float[]{
                dp(22), dp(22), dp(22), dp(22), 0, 0, 0, 0});
        wlHeaderBox.setBackground(wlTopBg);
        wlHeaderBox.setPadding(dp(18), dp(16), dp(18), dp(8));

        LinearLayout wlHeadRow = new LinearLayout(this);
        wlHeadRow.setOrientation(LinearLayout.HORIZONTAL);
        wlHeadRow.setGravity(Gravity.CENTER_VERTICAL);
        wlHeadRow.setPadding(0, 0, 0, dp(10));

        TextView wlTitle = new TextView(this);
        wlTitle.setText("播报白名单");
        wlTitle.setTextSize(13);
        wlTitle.setTextColor(cInk3());
        wlTitle.setTypeface(null, Typeface.BOLD);
        wlHeadRow.addView(wlTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView wlCountView = new TextView(this);
        wlCountView.setTextSize(13);
        wlCountView.setTextColor(cInk2());
        wlHeadRow.addView(wlCountView);
        wlHeaderBox.addView(wlHeadRow, matchWrap());

        EditText searchInput = new EditText(this);
        searchInput.setHint("搜索应用");
        searchInput.setText(whitelistQuery);
        searchInput.setTextSize(15);
        searchInput.setTextColor(cInk());
        searchInput.setHintTextColor(cInk3());
        searchInput.setSingleLine(true);
        searchInput.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable searchBg = new GradientDrawable();
        searchBg.setColor(cSoft());
        searchBg.setCornerRadius(dp(14));
        searchInput.setBackground(searchBg);
        wlHeaderBox.addView(searchInput, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));

        LinearLayout.LayoutParams wlHeadLp = matchWrap();
        wlHeadLp.topMargin = dp(12);
        header.addView(wlHeaderBox, wlHeadLp);
        listView.addHeaderView(header, null, false);

        // ---- Footer: 手动编辑包名 + 恢复全部应用 + 悬浮底栏留白 ----
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setPadding(dp(16), 0, dp(16), dp(108));

        LinearLayout wlFootBox = new LinearLayout(this);
        wlFootBox.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable wlFootBg = new GradientDrawable();
        wlFootBg.setColor(cCard());
        wlFootBg.setCornerRadii(new float[]{
                0, 0, 0, 0, dp(20), dp(20), dp(20), dp(20)});
        wlFootBg.setStroke(dp(1), cBorder());
        wlFootBox.setBackground(wlFootBg);
        wlFootBox.setPadding(dp(16), dp(12), dp(16), dp(16));

        Button manualBtn = createSecondaryButton("手动编辑包名", this::showManualPackageDialog);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        mLp.rightMargin = dp(10);
        wlFootBox.addView(manualBtn, mLp);

        Button restoreBtn = createSecondaryButton("恢复全部应用", () -> {
            if (getWhitelistCount() == 0) {
                Toast.makeText(this, "当前已是播报全部应用", Toast.LENGTH_SHORT).show();
                return;
            }
            showConfirmRestoreAllAppsDialog();
        });
        wlFootBox.addView(restoreBtn, new LinearLayout.LayoutParams(0, dp(44), 1f));
        footer.addView(wlFootBox, matchWrap());
        listView.addFooterView(footer, null, false);

        // ---- Adapter ----
        final Set<String> selectedSet = loadWhitelistSet();
        final List<AppEntry> displayList = new ArrayList<>();

        final Runnable updateCountLabel = () -> {
            int c = selectedSet.size();
            if (c > 0) {
                wlCountView.setText("已选 " + c + " 个");
                wlCountView.setTextColor(cAccent());
            } else {
                wlCountView.setText("全部应用");
                wlCountView.setTextColor(cInk3());
            }
        };
        updateCountLabel.run();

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
                    emptyWrap.setPadding(dp(16), 0, dp(16), 0);
                    TextView tv = new TextView(MainActivity.this);
                    GradientDrawable eb = new GradientDrawable();
                    eb.setColor(cCard());
                    eb.setStroke(dp(1), cBorder());
                    tv.setBackground(eb);
                    tv.setText(cachedAppEntries == null ? "正在加载已安装应用…" : "没有找到相关应用");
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
                outer.setPadding(dp(16), 0, dp(16), 0);

                FrameLayout sideBorderWrap = new FrameLayout(MainActivity.this);
                sideBorderWrap.setBackgroundColor(cCard());

                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(dp(52));
                row.setPadding(dp(16), dp(8), dp(16), dp(8));
                GradientDrawable rowBg = new GradientDrawable();
                rowBg.setColor(cCard());
                row.setBackground(wrapRipple(rowBg, dp(10)));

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
                nameView.setTypeface(null, checked ? Typeface.BOLD : Typeface.NORMAL);
                nameView.setSingleLine(true);
                nameView.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(nameView, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                FrameLayout checkCircle = new FrameLayout(MainActivity.this);
                GradientDrawable cbBg = new GradientDrawable();
                cbBg.setShape(GradientDrawable.OVAL);
                if (checked) {
                    cbBg.setColor(cAccent());
                } else {
                    cbBg.setColor(Color.TRANSPARENT);
                    cbBg.setStroke(dp(2), cInk3());
                }
                checkCircle.setBackground(cbBg);
                if (checked) {
                    VectorIconView ck = new VectorIconView(
                            MainActivity.this, ICON_CHECK, cOnAccent(), 2.2f);
                    FrameLayout.LayoutParams ckLp = new FrameLayout.LayoutParams(dp(14), dp(14));
                    ckLp.gravity = Gravity.CENTER;
                    checkCircle.addView(ck, ckLp);
                }
                row.addView(checkCircle, new LinearLayout.LayoutParams(dp(24), dp(24)));

                row.setOnClickListener(v -> {
                    haptic(v);
                    if (selectedSet.contains(item.pkg)) {
                        selectedSet.remove(item.pkg);
                    } else {
                        selectedSet.add(item.pkg);
                    }
                    saveWhitelistSet(selectedSet);
                    updateCountLabel.run();
                    notifyDataSetChanged();
                    Toast.makeText(MainActivity.this,
                            selectedSet.contains(item.pkg)
                                    ? "已加入白名单：" + item.name
                                    : (selectedSet.isEmpty()
                                    ? "已移出；当前白名单为空，将播报全部应用"
                                    : "已移出白名单：" + item.name),
                            Toast.LENGTH_SHORT).show();
                });

                sideBorderWrap.addView(row, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));

                // 左右 1dp 卡片侧边线，让列表与上下圆角盒浑然一体
                View leftLine = new View(MainActivity.this);
                leftLine.setBackgroundColor(cBorder());
                FrameLayout.LayoutParams llLp = new FrameLayout.LayoutParams(
                        dp(1), ViewGroup.LayoutParams.MATCH_PARENT);
                llLp.gravity = Gravity.START;
                sideBorderWrap.addView(leftLine, llLp);

                View rightLine = new View(MainActivity.this);
                rightLine.setBackgroundColor(cBorder());
                FrameLayout.LayoutParams rlLp = new FrameLayout.LayoutParams(
                        dp(1), ViewGroup.LayoutParams.MATCH_PARENT);
                rlLp.gravity = Gravity.END;
                sideBorderWrap.addView(rightLine, rlLp);

                if (position < displayList.size() - 1) {
                    View div = new View(MainActivity.this);
                    div.setBackgroundColor(cDivider());
                    FrameLayout.LayoutParams dLp = new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
                    dLp.gravity = Gravity.BOTTOM;
                    dLp.leftMargin = dp(16);
                    dLp.rightMargin = dp(16);
                    sideBorderWrap.addView(div, dLp);
                }

                outer.addView(sideBorderWrap, matchWrap());
                return outer;
            }
        };

        final Runnable applyFilter = () -> {
            displayList.clear();
            if (cachedAppEntries != null) {
                String q = whitelistQuery == null
                        ? "" : whitelistQuery.trim().toLowerCase(Locale.ROOT);
                for (AppEntry e : cachedAppEntries) {
                    if (q.isEmpty() || e.name.toLowerCase(Locale.ROOT).contains(q)) {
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

    private View createTimeDisplayTile(String label, String timeText, boolean enabled,
            Runnable onClick) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        tile.setMinimumHeight(dp(74));
        tile.setPadding(dp(16), dp(12), dp(16), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cSoft());
        bg.setCornerRadius(dp(16));
        tile.setBackground(enabled ? wrapRipple(bg, dp(16)) : bg);
        tile.setClickable(enabled);
        tile.setFocusable(enabled);

        TextView cap = new TextView(this);
        cap.setText(label);
        cap.setTextSize(12);
        cap.setTextColor(cInk3());
        cap.setTypeface(null, Typeface.BOLD);
        tile.addView(cap);

        TextView val = new TextView(this);
        val.setText(timeText);
        val.setTextSize(24);
        val.setTextColor(cInk());
        val.setTypeface(null, Typeface.BOLD);
        val.setPadding(0, dp(2), 0, 0);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            val.setLetterSpacing(-0.02f);
        }
        tile.addView(val);

        if (enabled && onClick != null) {
            tile.setOnClickListener(v -> {
                haptic(v);
                onClick.run();
            });
        }
        return tile;
    }

    private View createHourTicksRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(4), 0, 0);
        String[] ticks = {"0", "6", "12", "18", "24"};
        for (int i = 0; i < ticks.length; i++) {
            TextView tv = new TextView(this);
            tv.setText(ticks[i]);
            tv.setTextSize(11);
            tv.setTextColor(cInk3());
            if (i == 0) {
                tv.setGravity(Gravity.START);
                row.addView(tv, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            } else if (i == ticks.length - 1) {
                tv.setGravity(Gravity.END);
                row.addView(tv, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            } else {
                tv.setGravity(Gravity.CENTER);
                row.addView(tv, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 2f));
            }
        }
        return row;
    }

    private String buildDndSummaryText(int startMin, int endMin, boolean dndOn) {
        int duration = (endMin - startMin + 1440) % 1440;
        if (duration == 0) {
            return "开始与结束时间相同，不会静默";
        }
        Calendar cal = Calendar.getInstance();
        int now = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        boolean inQuiet = startMin < endMin
                ? (now >= startMin && now < endMin)
                : (now >= startMin || now < endMin);
        StringBuilder sb = new StringBuilder();
        sb.append(formatTime(startMin / 60, startMin % 60))
                .append(" – ")
                .append(formatTime(endMin / 60, endMin % 60))
                .append(" · 共 ")
                .append(duration / 60)
                .append(" 小时");
        if (duration % 60 != 0) {
            sb.append(" ").append(duration % 60).append(" 分");
        }
        if (dndOn && inQuiet) {
            sb.append(" · 当前静默中");
        } else if (!dndOn) {
            sb.append(" · 未开启");
        }
        return sb.toString();
    }

    private Set<String> loadWhitelistSet() {
        Set<String> set = new LinkedHashSet<>();
        String raw = preferences.getString(KEY_ALLOWED_PACKAGES, "");
        if (raw != null && !raw.trim().isEmpty()) {
            for (String s : raw.split("[,\\r\\n]+")) {
                String t = s.trim();
                if (!t.isEmpty()) {
                    set.add(t);
                }
            }
        }
        return set;
    }

    private void saveWhitelistSet(Set<String> set) {
        StringBuilder sb = new StringBuilder();
        for (String pkg : set) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(pkg);
        }
        preferences.edit().putString(KEY_ALLOWED_PACKAGES, sb.toString()).apply();
    }

    private void loadInstalledAppsAsync(final Set<String> selectedSet, final Runnable onLoaded) {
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
            final Collator collator = Collator.getInstance(Locale.CHINA);
            Collections.sort(loaded, (a, b) -> {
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

    /**
     * 自绘分钟级勿扰时间调节弹窗（彻底淘汰原生表盘 TimePickerDialog）：
     * 上半区 6 个常用时刻快捷胶囊 + 下半区「时 : 分」大字双列步进器（支持长按连续跳变）。
     */
    private void showMinuteTimePickerDialog(final boolean isStart) {
        final String hKey = isStart ? KEY_DND_START : KEY_DND_END;
        final String mKey = isStart ? KEY_DND_START_MIN : KEY_DND_END_MIN;
        final int defH = isStart ? 23 : 7;
        final int[] cur = {
                preferences.getInt(hKey, defH),
                preferences.getInt(mKey, 0)
        };

        final int[] presetMins = isStart
                ? new int[]{21 * 60, 22 * 60, 22 * 60 + 30, 23 * 60, 23 * 60 + 30, 0}
                : new int[]{6 * 60, 6 * 60 + 30, 7 * 60, 7 * 60 + 30, 8 * 60, 9 * 60};

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        TextView hint = new TextView(this);
        hint.setText("精确到分钟，长按 ▲ ▼ 可连续调节");
        hint.setTextSize(13);
        hint.setTextColor(cInk2());
        hint.setPadding(0, 0, 0, dp(12));
        content.addView(hint, matchWrap());

        final TextView[] chipViews = new TextView[presetMins.length];
        final TextView hourNumView = new TextView(this);
        final TextView minNumView = new TextView(this);

        final Runnable syncTimeDisplay = () -> {
            hourNumView.setText(String.format(Locale.getDefault(), "%02d", cur[0]));
            minNumView.setText(String.format(Locale.getDefault(), "%02d", cur[1]));
            int total = cur[0] * 60 + cur[1];
            for (int i = 0; i < presetMins.length; i++) {
                TextView chip = chipViews[i];
                if (chip == null) {
                    continue;
                }
                boolean sel = presetMins[i] == total;
                GradientDrawable cBg = new GradientDrawable();
                cBg.setColor(sel ? cTonal() : cSoft());
                cBg.setCornerRadius(dp(18));
                chip.setBackground(wrapRipple(cBg, dp(18)));
                chip.setTextColor(sel ? cAccent() : cInk());
                chip.setTypeface(Typeface.MONOSPACE, sel ? Typeface.BOLD : Typeface.NORMAL);
            }
        };

        // 2 行 × 3 列快捷时刻胶囊
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rLp = matchWrap();
            if (r > 0) {
                rLp.topMargin = dp(8);
            }
            for (int c = 0; c < 3; c++) {
                final int idx = r * 3 + c;
                final int pm = presetMins[idx];
                TextView chip = new TextView(this);
                chip.setText(formatTime(pm / 60, pm % 60));
                chip.setTextSize(14);
                chip.setGravity(Gravity.CENTER);
                chip.setMinimumHeight(dp(44));
                chip.setOnClickListener(v -> {
                    haptic(v);
                    cur[0] = pm / 60;
                    cur[1] = pm % 60;
                    syncTimeDisplay.run();
                });
                chipViews[idx] = chip;
                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
                if (c < 2) {
                    cLp.rightMargin = dp(8);
                }
                row.addView(chip, cLp);
            }
            content.addView(row, rLp);
        }

        // 双列大字步进器（时 : 分）
        final Runnable[] activeRepeater = new Runnable[1];
        final Runnable stopRepeat = () -> {
            if (activeRepeater[0] != null) {
                uiHandler.removeCallbacks(activeRepeater[0]);
                activeRepeater[0] = null;
            }
        };

        LinearLayout stepperRow = new LinearLayout(this);
        stepperRow.setOrientation(LinearLayout.HORIZONTAL);
        stepperRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams stLp = matchWrap();
        stLp.topMargin = dp(18);
        stLp.bottomMargin = dp(12);

        stepperRow.addView(createStepperColumn(hourNumView, "时",
                () -> {
                    cur[0] = (cur[0] + 1) % 24;
                    syncTimeDisplay.run();
                },
                () -> {
                    cur[0] = (cur[0] + 23) % 24;
                    syncTimeDisplay.run();
                },
                activeRepeater, stopRepeat),
                new LinearLayout.LayoutParams(dp(98), ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView colon = new TextView(this);
        colon.setText(":");
        colon.setTextSize(36);
        colon.setTextColor(cInk3());
        colon.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        colon.setPadding(dp(12), 0, dp(12), dp(20));
        stepperRow.addView(colon);

        stepperRow.addView(createStepperColumn(minNumView, "分",
                () -> {
                    cur[1] = (cur[1] + 1) % 60;
                    syncTimeDisplay.run();
                },
                () -> {
                    cur[1] = (cur[1] + 59) % 60;
                    syncTimeDisplay.run();
                },
                activeRepeater, stopRepeat),
                new LinearLayout.LayoutParams(dp(98), ViewGroup.LayoutParams.WRAP_CONTENT));

        content.addView(stepperRow, stLp);
        syncTimeDisplay.run();

        AlertDialog dialog = showMiuixDialog(
                isStart ? "开始时间" : "结束时间",
                content,
                false,
                "确定",
                () -> {
                    stopRepeat.run();
                    preferences.edit().putInt(hKey, cur[0]).putInt(mKey, cur[1]).apply();
                    Toast.makeText(this, (isStart ? "勿扰开始时间：" : "勿扰结束时间：")
                            + formatTime(cur[0], cur[1]), Toast.LENGTH_SHORT).show();
                    buildLayout();
                },
                "取消");
        dialog.setOnDismissListener(d -> stopRepeat.run());
    }

    private View createStepperColumn(TextView numView, String unitLabel,
            final Runnable onInc, final Runnable onDec,
            final Runnable[] activeRepeater, final Runnable stopRepeat) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);

        View upBtn = createStepperArrowButton(ICON_CHEVRON_UP, onInc, activeRepeater, stopRepeat);
        col.addView(upBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));

        numView.setTextSize(42);
        numView.setTextColor(cInk());
        numView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        numView.setGravity(Gravity.CENTER);
        numView.setPadding(0, dp(4), 0, dp(4));
        col.addView(numView, matchWrap());

        View dnBtn = createStepperArrowButton(ICON_CHEVRON_DOWN, onDec, activeRepeater, stopRepeat);
        col.addView(dnBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));

        TextView unit = new TextView(this);
        unit.setText(unitLabel);
        unit.setTextSize(12);
        unit.setTextColor(cInk3());
        unit.setGravity(Gravity.CENTER);
        unit.setPadding(0, dp(6), 0, 0);
        col.addView(unit, matchWrap());

        return col;
    }

    private View createStepperArrowButton(int iconType, final Runnable stepAction,
            final Runnable[] activeRepeater, final Runnable stopRepeat) {
        FrameLayout btn = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cSoft());
        bg.setCornerRadius(dp(12));
        btn.setBackground(wrapRipple(bg, dp(12)));
        btn.setClickable(true);
        btn.setFocusable(true);

        VectorIconView icon = new VectorIconView(this, iconType, cInk2(), 2.0f);
        FrameLayout.LayoutParams icLp = new FrameLayout.LayoutParams(dp(20), dp(20));
        icLp.gravity = Gravity.CENTER;
        btn.addView(icon, icLp);

        btn.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.setPressed(true);
                stopRepeat.run();
                haptic(v);
                stepAction.run();
                final Runnable repeater = new Runnable() {
                    @Override
                    public void run() {
                        if (!v.isAttachedToWindow() || !v.isPressed()) {
                            return;
                        }
                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                        stepAction.run();
                        uiHandler.postDelayed(this, 90L);
                    }
                };
                activeRepeater[0] = repeater;
                uiHandler.postDelayed(repeater, 380L);
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.setPressed(false);
                stopRepeat.run();
                return true;
            }
            return false;
        });
        return btn;
    }

    private void showManualPackageDialog() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        TextView desc = new TextView(this);
        desc.setText("每行一个包名（或用英文逗号分隔）；留空保存即恢复播报全部应用。");
        desc.setTextSize(13);
        desc.setTextColor(cInk2());
        content.addView(desc, matchWrap());

        Set<String> currentSet = loadWhitelistSet();
        StringBuilder initialText = new StringBuilder();
        for (String pkg : currentSet) {
            if (initialText.length() > 0) {
                initialText.append('\n');
            }
            initialText.append(pkg);
        }

        final EditText input = new EditText(this);
        input.setText(initialText.toString());
        input.setHint(R.string.allowed_packages_hint);
        input.setTextSize(13);
        input.setTypeface(Typeface.MONOSPACE);
        input.setTextColor(cInk());
        input.setHintTextColor(cInk3());
        input.setMinLines(4);
        input.setMaxLines(8);
        input.setGravity(Gravity.TOP | Gravity.START);
        GradientDrawable fieldBg = new GradientDrawable();
        fieldBg.setColor(cSoft());
        fieldBg.setCornerRadius(dp(12));
        input.setBackground(fieldBg);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams inputParams = matchWrap();
        inputParams.topMargin = dp(12);
        content.addView(input, inputParams);

        showMiuixDialog("手动编辑包名", content, false,
                getString(R.string.save_allowed_packages), () -> {
                    Set<String> normalized = new LinkedHashSet<>();
                    String raw = input.getText().toString();
                    for (String token : raw.split("[,\\r\\n]+")) {
                        String trimmed = token.trim();
                        if (!trimmed.isEmpty()) {
                            normalized.add(trimmed);
                        }
                    }
                    saveWhitelistSet(normalized);
                    buildLayout();
                    Toast.makeText(this, R.string.allowed_packages_saved, Toast.LENGTH_SHORT).show();
                },
                getString(android.R.string.cancel));
    }

    private void showConfirmRestoreAllAppsDialog() {
        int count = getWhitelistCount();
        showMiuixDialog(
                "恢复全部应用？",
                dialogMessage("将清除已选的 " + count + " 个应用，之后会播报所有应用的通知。"),
                false,
                "恢复",
                () -> {
                    preferences.edit().putString(KEY_ALLOWED_PACKAGES, "").apply();
                    buildLayout();
                    Toast.makeText(this, "已恢复为播报全部应用", Toast.LENGTH_SHORT).show();
                },
                getString(android.R.string.cancel));
    }

    // ---------------- TAB 4: 守护（后台状态 + 外观三态 + 默认折叠高级区 + 关于） ----------------

    private void buildGuardTab(LinearLayout parent) {
        // 1) 后台运行状态卡片
        LinearLayout statusCard = createCard(cCard(), dp(20));
        boolean access = hasNotificationAccess();
        boolean running = NotificationReaderService.isServiceRunning();
        boolean ok = access && running;

        LinearLayout sHead = new LinearLayout(this);
        sHead.setOrientation(LinearLayout.HORIZONTAL);
        sHead.setGravity(Gravity.CENTER_VERTICAL);
        sHead.setPadding(0, 0, 0, dp(6));

        TextView sTitle = new TextView(this);
        sTitle.setText("后台运行状态");
        sTitle.setTextSize(13);
        sTitle.setTextColor(cInk3());
        sTitle.setTypeface(null, Typeface.BOLD);
        sHead.addView(sTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout sBadge = new LinearLayout(this);
        sBadge.setOrientation(LinearLayout.HORIZONTAL);
        sBadge.setGravity(Gravity.CENTER_VERTICAL);
        sBadge.setPadding(dp(10), dp(4), dp(10), dp(4));
        GradientDrawable sTagBg = new GradientDrawable();
        sTagBg.setColor(ok ? cLiveSoft() : cWarnSoft());
        sTagBg.setCornerRadius(dp(13));
        sBadge.setBackground(sTagBg);

        View sDot = createStatusDot(ok ? cLive() : cWarn(), dp(6));
        LinearLayout.LayoutParams sdLp = new LinearLayout.LayoutParams(dp(6), dp(6));
        sdLp.rightMargin = dp(6);
        sBadge.addView(sDot, sdLp);

        TextView sTag = new TextView(this);
        sTag.setText(!access ? "未授权" : (running ? "运行正常" : "需要处理"));
        sTag.setTextSize(12);
        sTag.setTypeface(null, Typeface.BOLD);
        sTag.setTextColor(ok ? cLive() : cWarn());
        sBadge.addView(sTag);
        sHead.addView(sBadge);
        statusCard.addView(sHead, matchWrap());

        // 通知监听行
        statusCard.addView(createKvStatusRow("通知监听",
                !access ? "未授权" : (running ? "已连接" : "未绑定"), ok));
        statusCard.addView(createFullDivider());

        // 保活通道行（随异步真实环境探测更新）
        guardChannelSummaryView = new TextView(this);
        statusCard.addView(createKvValueRow("保活通道", guardChannelSummaryView, "检测中…"));
        statusCard.addView(createFullDivider());

        // 轮询间隔行
        guardPollSummaryView = new TextView(this);
        statusCard.addView(createKvValueRow("轮询间隔", guardPollSummaryView, formatPollSummary()));

        Button diagBtn = createSecondaryButton("运行故障诊断", null);
        diagBtn.setOnClickListener(v -> runDiagnostics());
        attachPressScale(diagBtn);
        LinearLayout.LayoutParams diagLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        diagLp.topMargin = dp(10);
        statusCard.addView(diagBtn, diagLp);
        parent.addView(statusCard, matchWrap());

        // 2) 外观模式（跟随系统 / 浅色 / 深色）
        LinearLayout themeCard = createCard(cCard(), dp(22));
        TextView tTitle = new TextView(this);
        tTitle.setText("外观模式");
        tTitle.setTextSize(13);
        tTitle.setTextColor(cInk3());
        tTitle.setTypeface(null, Typeface.BOLD);
        tTitle.setPadding(0, 0, 0, dp(10));
        themeCard.addView(tTitle, matchWrap());

        LinearLayout segWrap = new LinearLayout(this);
        segWrap.setOrientation(LinearLayout.HORIZONTAL);
        segWrap.setPadding(dp(3), dp(3), dp(3), dp(3));
        GradientDrawable segBg = new GradientDrawable();
        segBg.setColor(cSoft());
        segBg.setCornerRadius(dp(14));
        segWrap.setBackground(segBg);

        String curMode = preferences.getString(KEY_THEME_MODE, THEME_SYSTEM);
        String[][] modes = {
                {THEME_SYSTEM, "跟随系统"},
                {THEME_LIGHT, "浅色"},
                {THEME_DARK, "深色"}
        };
        for (int i = 0; i < modes.length; i++) {
            final String modeVal = modes[i][0];
            final String modeName = modes[i][1];
            boolean sel = modeVal.equals(curMode);
            TextView seg = new TextView(this);
            seg.setText(modeName);
            seg.setTextSize(14);
            seg.setGravity(Gravity.CENTER);
            seg.setTextColor(sel ? cAccent() : cInk2());
            seg.setTypeface(null, Typeface.BOLD);
            GradientDrawable segItemBg = new GradientDrawable();
            segItemBg.setColor(sel ? cCard() : Color.TRANSPARENT);
            segItemBg.setCornerRadius(dp(11));
            seg.setBackground(wrapRipple(segItemBg, dp(11)));
            if (sel && !isDarkTheme()) {
                seg.setElevation(dp(1.5f));
            }
            seg.setOnClickListener(v -> {
                haptic(v);
                if (!modeVal.equals(preferences.getString(KEY_THEME_MODE, THEME_SYSTEM))) {
                    preferences.edit().putString(KEY_THEME_MODE, modeVal).apply();
                    Toast.makeText(this, "外观已切换为：" + modeName, Toast.LENGTH_SHORT).show();
                    buildLayout();
                }
            });
            segWrap.addView(seg, new LinearLayout.LayoutParams(0, dp(40), 1f));
        }
        themeCard.addView(segWrap, matchWrap());

        LinearLayout.LayoutParams tcLp = matchWrap();
        tcLp.topMargin = dp(12);
        parent.addView(themeCard, tcLp);

        // 3) 高级与保活设置卡片（默认折叠，按真实探测动态展示 Root 优先 / Shizuku 兜底）
        LinearLayout advCard = createCard(cCard(), dp(20));

        LinearLayout advHeader = new LinearLayout(this);
        advHeader.setOrientation(LinearLayout.HORIZONTAL);
        advHeader.setGravity(Gravity.CENTER_VERTICAL);
        advHeader.setMinimumHeight(dp(48));

        LinearLayout advTextCol = new LinearLayout(this);
        advTextCol.setOrientation(LinearLayout.VERTICAL);
        TextView advTitle = new TextView(this);
        advTitle.setText("高级与保活设置");
        advTitle.setTextSize(15);
        advTitle.setTextColor(cInk());
        advTitle.setTypeface(null, Typeface.BOLD);
        advTextCol.addView(advTitle);

        TextView advSub = new TextView(this);
        advSub.setText("轮询、省电与提权通道");
        advSub.setTextSize(12);
        advSub.setTextColor(cInk3());
        advSub.setPadding(0, dp(2), 0, 0);
        advTextCol.addView(advSub);
        advHeader.addView(advTextCol, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final VectorIconView advChevron = new VectorIconView(
                this, ICON_CHEVRON_DOWN, cInk3(), 1.9f);
        advChevron.setRotation(advancedExpanded ? 180f : 0f);
        advHeader.addView(advChevron, new LinearLayout.LayoutParams(dp(20), dp(20)));
        advCard.addView(advHeader, matchWrap());

        final LinearLayout advBox = new LinearLayout(this);
        advBox.setOrientation(LinearLayout.VERTICAL);
        advBox.setPadding(0, dp(10), 0, 0);
        advBox.setVisibility(advancedExpanded ? View.VISIBLE : View.GONE);
        advCard.addView(advBox, matchWrap());

        advBox.addView(createFullDivider());
        addSliderHeader(advBox, "后台轮询间隔", dp(12));

        final int[] pollSteps = {1000, 2000, 3000, 4000, 5000, 8000, 10000, 15000, 20000, 30000};
        addCapsuleSliderRow(advBox, pollSteps,
                preferences.getInt(KEY_POLL_INTERVAL, DEFAULT_POLL_INTERVAL_MS),
                1,
                millis -> (millis / 1000) + " s",
                millis -> {
                    preferences.edit().putInt(KEY_POLL_INTERVAL, millis).apply();
                    if (guardPollSummaryView != null) {
                        guardPollSummaryView.setText(formatPollSummary());
                    }
                },
                NotificationReaderService::refreshPollCadence);

        addSwitchRow(advBox, "智能省电轮询", KEY_ADAPTIVE_POLL, true, true, () -> {
            if (guardPollSummaryView != null) {
                guardPollSummaryView.setText(formatPollSummary());
            }
        });
        advBox.addView(createFullDivider());

        TextView chanTitle = new TextView(this);
        chanTitle.setText("提权保活通道");
        chanTitle.setTextSize(15);
        chanTitle.setTextColor(cInk());
        chanTitle.setTypeface(null, Typeface.BOLD);
        chanTitle.setPadding(0, dp(14), 0, dp(6));
        advBox.addView(chanTitle, matchWrap());

        final TextView channelState = new TextView(this);
        channelState.setText("正在检测真实提权环境…");
        channelState.setTextSize(14);
        channelState.setTextColor(cInk());
        channelState.setTypeface(null, Typeface.BOLD);
        channelState.setPadding(0, dp(2), 0, dp(4));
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
        pathText.setTypeface(Typeface.MONOSPACE);
        pathText.setTextColor(cInk());
        GradientDrawable pathBg = new GradientDrawable();
        pathBg.setColor(cSoft());
        pathBg.setCornerRadius(dp(10));
        pathText.setBackground(pathBg);
        pathText.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams pathLp = matchWrap();
        pathLp.topMargin = dp(8);
        rootBox.addView(pathText, pathLp);

        Button copyRmBtn = createSecondaryButton(getString(R.string.copy_uninstall_command), () -> {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText(
                        "command", "rm /data/adb/service.d/airannounce-thaw.sh"));
                Toast.makeText(this, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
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

        Button shizukuGrant = createSecondaryButton("授权 Shizuku", null);
        shizukuGrant.setOnClickListener(v -> {
            haptic(v);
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

        Button shizukuApply = createSecondaryButton("立即应用", null);
        shizukuApply.setOnClickListener(v -> {
            haptic(v);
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

        addSwitchRow(szBox, "自动应用（白名单与 standby bucket）",
                ShizukuChannel.KEY_ENHANCE, false, true, () -> {
                    if (preferences.getBoolean(ShizukuChannel.KEY_ENHANCE, false)) {
                        ShizukuChannel.applyQuietlyIfEnabled(this);
                    }
                });
        advBox.addView(szBox, matchWrap());

        // 进入守护页即异步探测一次真实提权通道，同步顶部「保活通道」摘要与展开区状态
        refreshShizukuRow(channelState, shizukuGrant, shizukuApply);

        advHeader.setClickable(true);
        applyRipple(advHeader, dp(12));
        advHeader.setOnClickListener(v -> {
            haptic(v);
            advancedExpanded = !advancedExpanded;
            advBox.setVisibility(advancedExpanded ? View.VISIBLE : View.GONE);
            advChevron.animate().rotation(advancedExpanded ? 180f : 0f).setDuration(200L).start();
        });

        LinearLayout.LayoutParams advLp = matchWrap();
        advLp.topMargin = dp(12);
        parent.addView(advCard, advLp);

        // 4) 独立的关于本应用卡片
        LinearLayout aboutCard = createCard(cCard(), dp(20));
        aboutCard.setPadding(dp(16), dp(6), dp(16), dp(6));
        GradientDrawable aboutBg = new GradientDrawable();
        aboutBg.setColor(cCard());
        aboutBg.setCornerRadius(dp(20));
        aboutBg.setStroke(dp(1), cBorder());
        aboutCard.setBackground(wrapRipple(aboutBg, dp(20)));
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
        aboutRow.addView(aLbl, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView aVer = new TextView(this);
        aVer.setText("v" + getVersionLabel());
        aVer.setTextSize(13);
        aVer.setTextColor(cInk3());
        aVer.setPadding(0, 0, dp(6), 0);
        aboutRow.addView(aVer);

        VectorIconView aArrow = new VectorIconView(this, ICON_CHEVRON_RIGHT, cInk3(), 1.9f);
        aboutRow.addView(aArrow, new LinearLayout.LayoutParams(dp(18), dp(18)));
        aboutCard.addView(aboutRow, matchWrap());

        LinearLayout.LayoutParams abLp = matchWrap();
        abLp.topMargin = dp(12);
        parent.addView(aboutCard, abLp);
    }

    private String formatPollSummary() {
        int pollMs = preferences.getInt(KEY_POLL_INTERVAL, DEFAULT_POLL_INTERVAL_MS);
        boolean smart = preferences.getBoolean(KEY_ADAPTIVE_POLL, true);
        return (pollMs / 1000) + " s" + (smart ? " · 智能" : "");
    }

    private View createKvStatusRow(String label, String statusText, boolean ok) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(46));

        TextView name = new TextView(this);
        name.setText(label);
        name.setTextSize(14);
        name.setTextColor(cInk());
        row.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View dot = createStatusDot(ok ? cLive() : cWarn(), dp(6));
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(6), dp(6));
        dLp.rightMargin = dp(6);
        row.addView(dot, dLp);

        TextView val = new TextView(this);
        val.setText(statusText);
        val.setTextSize(13);
        val.setTextColor(ok ? cLive() : cWarn());
        val.setTypeface(null, Typeface.BOLD);
        row.addView(val);
        return row;
    }

    private View createKvValueRow(String label, TextView valueView, String initialValue) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(46));

        TextView name = new TextView(this);
        name.setText(label);
        name.setTextSize(14);
        name.setTextColor(cInk());
        row.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        valueView.setText(initialValue);
        valueView.setTextSize(13);
        valueView.setTextColor(cInk2());
        row.addView(valueView);
        return row;
    }

    private void showAboutDialog() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        ImageView iconView = new ImageView(this);
        iconView.setImageResource(R.mipmap.ic_launcher);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(dp(68), dp(68));
        icLp.gravity = Gravity.CENTER_HORIZONTAL;
        icLp.bottomMargin = dp(10);
        content.addView(iconView, icLp);

        TextView sub = new TextView(this);
        sub.setText("AirAnnounce · 让通知通过耳机安静地说出来");
        sub.setTextSize(13);
        sub.setTextColor(cInk2());
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, 0, 0, dp(12));
        content.addView(sub, matchWrap());

        content.addView(createFullDivider());
        content.addView(createAboutRow("版本", getVersionLabel()));
        content.addView(createFullDivider());
        content.addView(createAboutRow("包名", getPackageName()));
        content.addView(createFullDivider());
        content.addView(createAboutRow("运行环境", "Android 8.0+"));

        TextView privacy = new TextView(this);
        privacy.setText("不联网，通知内容仅在本机内存中处理，不上传任何数据。");
        privacy.setTextSize(12);
        privacy.setTextColor(cInk2());
        privacy.setPadding(0, dp(10), 0, dp(4));
        content.addView(privacy, matchWrap());
        showMiuixDialog("耳机播报助手", content, false, "好的", null, null);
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
                if (guardChannelSummaryView != null) {
                    if (moduleAlive) {
                        guardChannelSummaryView.setText("Root 模块");
                    } else if (rootOk) {
                        guardChannelSummaryView.setText("Root（su）");
                    } else if (state == ShizukuChannel.State.READY) {
                        guardChannelSummaryView.setText("Shizuku 兜底");
                    } else {
                        guardChannelSummaryView.setText("标准系统服务");
                    }
                }
                if (rootGuardGroup != null) {
                    rootGuardGroup.setVisibility(hasRootTier ? View.VISIBLE : View.GONE);
                }
                if (shizukuControlGroup != null) {
                    shizukuControlGroup.setVisibility(hasRootTier ? View.GONE : View.VISIBLE);
                }

                if (hasRootTier) {
                    label.setText(moduleAlive
                            ? "Root 模块（优先） · 运行中"
                            : "Root（优先） · su 可用");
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

                String text = "Shizuku 兜底 · " + ShizukuChannel.describe(state);
                if (ready) {
                    long last = preferences.getLong(ShizukuChannel.KEY_LAST_APPLIED, 0L);
                    if (last > 0L) {
                        text += "（上次 " + new SimpleDateFormat(
                                "MM-dd HH:mm", Locale.getDefault())
                                .format(new Date(last)) + "）";
                    }
                }
                label.setText(text);
                if (shizukuDescView != null) {
                    shizukuDescView.setText("未检测到 Root，由 Shizuku 兜底写入电池白名单与 standby bucket。");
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

    private TactileSwitch addSwitchRow(LinearLayout parent, String labelText, String key,
            boolean defValue, boolean topDivider, Runnable onChanged) {
        if (topDivider) {
            parent.addView(createFullDivider());
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(50));

        TextView label = new TextView(this);
        label.setText(labelText);
        label.setTextSize(14);
        label.setTextColor(cInk());
        row.addView(label, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TactileSwitch toggle = new TactileSwitch(this, preferences.getBoolean(key, defValue));
        toggle.setOnCheckedChangeListener(checked -> {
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
        row.addView(toggle);

        row.setClickable(true);
        applyRipple(row, dp(10));
        row.setOnClickListener(v -> {
            if (toggle.isEnabled()) {
                haptic(v);
                toggle.setChecked(!toggle.isChecked(), true, true);
            }
        });
        parent.addView(row, matchWrap());
        return toggle;
    }

    private int getWhitelistCount() {
        return loadWhitelistSet().size();
    }

    private String formatTime(int hour, int minute) {
        return String.format(Locale.getDefault(), "%02d:%02d", hour, minute);
    }

    private View createStatusDot(int color, int sizePx) {
        View dot = new View(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(color);
        dot.setBackground(bg);
        dot.setLayoutParams(new LinearLayout.LayoutParams(sizePx, sizePx));
        return dot;
    }

    private View createFullDivider() {
        View divider = new View(this);
        divider.setBackgroundColor(cDivider());
        divider.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        return divider;
    }

    private void applyRipple(View view, int cornerRadiusPx) {
        view.setBackground(wrapRipple(null, cornerRadiusPx));
    }

    private Drawable wrapRipple(Drawable content, int cornerRadiusPx) {
        int rippleColor = isDarkTheme() ? 0x22FFFFFF : 0x162563EB;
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

    private void attachPressScale(View view) {
        if (view == null) {
            return;
        }
        view.setOnTouchListener((v, event) -> {
            if (!ValueAnimator.areAnimatorsEnabled()) {
                return false;
            }
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.animate().cancel();
                v.animate()
                        .scaleX(0.98f)
                        .scaleY(0.98f)
                        .setDuration(80L)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
            } else if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL) {
                v.animate().cancel();
                v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(110L)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
            }
            return false;
        });
    }

    private int blendColors(int from, int to, float ratio) {
        float r = Math.max(0f, Math.min(1f, ratio));
        float inv = 1f - r;
        int a = Math.round(Color.alpha(from) * inv + Color.alpha(to) * r);
        int red = Math.round(Color.red(from) * inv + Color.red(to) * r);
        int green = Math.round(Color.green(from) * inv + Color.green(to) * r);
        int blue = Math.round(Color.blue(from) * inv + Color.blue(to) * r);
        return Color.argb(a, red, green, blue);
    }

    private int withAlpha(int color, float factor) {
        int a = Math.round(Color.alpha(color) * Math.max(0f, Math.min(1f, factor)));
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color));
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
        panelBg.setCornerRadius(dp(24));
        panelBg.setStroke(dp(1), cBorder());
        panel.setBackground(panelBg);
        panel.setClipToOutline(true);

        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextSize(17);
        titleView.setTextColor(cInk());
        titleView.setTypeface(null, Typeface.BOLD);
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
        buttons.setPadding(dp(20), dp(10), dp(20), dp(18));

        final AlertDialog dialog = new AlertDialog.Builder(this, R.style.MiuixDialogTheme)
                .setView(panel)
                .create();

        if (negativeText != null) {
            Button cancel = createDialogButton(negativeText, false);
            cancel.setOnClickListener(v -> {
                haptic(v);
                dialog.dismiss();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(46), 1f);
            lp.rightMargin = dp(10);
            buttons.addView(cancel, lp);
        }

        Button positive = createDialogButton(positiveText, true);
        positive.setOnClickListener(v -> {
            haptic(v);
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
        button.setTypeface(null, Typeface.BOLD);
        button.setAllCaps(false);
        button.setTextColor(filled ? cOnPrimary() : cInk());
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(filled ? cPrimary() : cSoft());
        bg.setCornerRadius(dp(12));
        button.setBackground(wrapRipple(bg, dp(12)));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(44));
        button.setMinimumHeight(dp(44));
        button.setPadding(0, 0, 0, 0);
        button.setStateListAnimator(null);
        if (filled) {
            attachPressScale(button);
        }
        return button;
    }

    private Button createSecondaryButton(String text, Runnable onClick) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setTextSize(15);
        btn.setTextColor(cInk());
        btn.setAllCaps(false);
        btn.setTypeface(null, Typeface.BOLD);
        btn.setMinHeight(dp(48));
        btn.setMinimumHeight(dp(48));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cSoft());
        bg.setCornerRadius(dp(24));
        btn.setBackground(wrapRipple(bg, dp(24)));
        btn.setStateListAnimator(null);
        btn.setPadding(dp(16), dp(8), dp(16), dp(8));
        if (onClick != null) {
            btn.setOnClickListener(v -> {
                haptic(v);
                onClick.run();
            });
        }
        return btn;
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
        background.setCornerRadius(Math.max(radius, dp(22)));
        card.setBackground(background);
        card.setElevation(isDarkTheme() ? 0f : dp(1.5f));
        card.setPadding(dp(18), dp(14), dp(18), dp(14));
        return card;
    }

    private String getVersionLabel() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception exception) {
            return "未知";
        }
    }

    private View createAboutRow(String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(44));

        TextView name = new TextView(this);
        name.setText(label);
        name.setTextSize(13);
        name.setTextColor(cInk2());
        row.addView(name, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView val = new TextView(this);
        val.setText(value);
        val.setTextSize(13);
        val.setTextColor(cInk());
        val.setTypeface(null, Typeface.BOLD);
        row.addView(val);
        return row;
    }

    // ---------------- 故障诊断（完整保留全部业务逻辑与报告结构） ----------------

    private void runDiagnostics() {
        StringBuilder report = new StringBuilder();
        report.append("耳机通知播报 · 诊断报告\n");
        report.append("时间：").append(new SimpleDateFormat(
                "yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date()))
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
        List<String> events = NotificationReaderService.getRecentEvents();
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
        view.setTypeface(Typeface.MONOSPACE);
        view.setLineSpacing(dp(2), 1.0f);
        view.setTextIsSelectable(true);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(view);

        Button clearButton = createSecondaryButton("清空记录", () -> {
            NotificationReaderService.clearRecentEvents();
            NotificationReaderService.clearInterruptionLog(this);
            Toast.makeText(this, "已清空", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams clearParams = matchWrap();
        clearParams.topMargin = dp(14);
        content.addView(clearButton, clearParams);

        showMiuixDialog("运行故障诊断", content, true, "复制报告", () -> {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("diag", text));
                Toast.makeText(this, "诊断结果已复制到剪贴板", Toast.LENGTH_SHORT).show();
            }
        }, "关闭");
    }

    /** 1=允许，-1=禁止，0=未检测到限制或无法判断。 */
    private int sensitiveNotificationState() {
        if (Build.VERSION.SDK_INT < 35) {
            return 1;
        }
        Boolean byFunction = checkSensitiveByNotificationFunction();
        if (byFunction != null) {
            return byFunction ? 1 : -1;
        }
        android.app.AppOpsManager ops = (android.app.AppOpsManager)
                getSystemService(APP_OPS_SERVICE);
        if (ops == null) {
            return 0;
        }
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

    private void openSensitiveNotificationSettings() {
        Toast.makeText(this, "正在检测提权通道尝试自动放行…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            final String channelUsed = tryGrantSensitiveNotificationViaPrivilege();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (channelUsed != null && sensitiveNotificationState() == 1) {
                    lastPermissionSnapshot = permissionSnapshot();
                    buildLayout();
                    Toast.makeText(this,
                            "已通过 " + channelUsed + " 自动开启敏感通知权限",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                showColorOsSensitiveGuideDialog();
            });
        }, "grant-sensitive-op").start();
    }

    /**
     * ColorOS 15/16 等定制系统隐藏了「敏感通知」UI 开关，但底层 AppOps 默认为 ignore。
     * 若本机有 Root 或已授权的 Shizuku，直接执行 appops 放行，免去用户在设置里找不到开关的困扰。
     */
    private String tryGrantSensitiveNotificationViaPrivilege() {
        String cmd = "cmd appops set " + getPackageName()
                + " RECEIVE_SENSITIVE_NOTIFICATIONS allow";
        // 1. Root 优先
        String[] suCandidates = {
                "/system/bin/su", "/system/xbin/su", "/system/sbin/su", "/sbin/su",
                "/su/bin/su", "/debug_ramdisk/su", "/data/adb/magisk/su",
                "/data/adb/ksu/bin/su", "/data/adb/apd/bin/su", "/data/adb/ap/bin/su"
        };
        for (String su : suCandidates) {
            java.io.File f = new java.io.File(su);
            if (!f.isFile() || !f.canExecute()) {
                continue;
            }
            Process p = null;
            try {
                p = new ProcessBuilder(su, "-c", cmd).redirectErrorStream(true).start();
                byte[] buf = new byte[256];
                java.io.InputStream in = p.getInputStream();
                while (in.read(buf) > 0) {
                    // 排空输出防阻塞
                }
                if (p.waitFor(6000L, java.util.concurrent.TimeUnit.MILLISECONDS)
                        && p.exitValue() == 0) {
                    return "Root";
                }
            } catch (Throwable ignored) {
            } finally {
                if (p != null) {
                    p.destroy();
                }
            }
        }
        // 2. Shizuku 兜底
        try {
            if (ShizukuChannel.state(this) == ShizukuChannel.State.READY) {
                moe.shizuku.server.IShizukuService service =
                        moe.shizuku.server.IShizukuService.Stub.asInterface(
                                rikka.shizuku.Shizuku.getBinder());
                if (service != null) {
                    moe.shizuku.server.IRemoteProcess proc = service.newProcess(
                            new String[]{"sh", "-c", cmd}, null, null);
                    if (proc != null) {
                        int code = proc.waitFor();
                        if (code == 0) {
                            return "Shizuku";
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private void showColorOsSensitiveGuideDialog() {
        String msg = "一加 / ColorOS 15+ 等定制系统已隐藏独立的「敏感通知」开关：\n\n"
                + "• 跳转后请确认勾选「对话（短信和其他通信内容）」与「通知」；\n"
                + "• 原生 Android 系统请直接打开页面内的「敏感通知」；\n"
                + "• 若本机有 Root 或已激活授权 Shizuku，赋予授权后再点「去确认」即可在应用内一键底层放行。";
        showMiuixDialog("敏感通知开启指引", dialogMessage(msg), false,
                "前往系统设置", this::jumpToNotificationListenerDetailPage, "取消");
    }

    private void jumpToNotificationListenerDetailPage() {
        String component = new ComponentName(this, NotificationReaderService.class)
                .flattenToString();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Intent detail = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS);
                detail.putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component);
                if (detail.resolveActivity(getPackageManager()) != null) {
                    startActivity(detail);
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
            pendingSpeakAfterInit = true;
            Toast.makeText(this, "正在启动语音引擎…", Toast.LENGTH_SHORT).show();
            initializeTestTts();
            return;
        }
        if (!testTtsReady) {
            Toast.makeText(this, R.string.tts_not_ready, Toast.LENGTH_SHORT).show();
            return;
        }
        testTts.setSpeechRate(Math.max(0.5f,
                preferences.getInt(KEY_SPEECH_RATE, DEFAULT_SPEECH_RATE) / 100f));
        if (preferences.getBoolean(KEY_BOOST_VOLUME, true)) {
            applyTestVolumeBoost();
        }
        Bundle params = new Bundle();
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
        uiHandler.postDelayed(this::restoreTestVolume, 30000L);
    }

    static void syncKeepAlive(Context context) {
        boolean enabled = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, true);
        if (!enabled) {
            KeepAliveService.stop(context);
            NotificationReaderService.stopEverything(context);
        } else if (hasBluetoothAudioOutput(context)) {
            KeepAliveService.start(context);
        }
        NotificationReaderService.syncPollingIfAvailable();
    }

    private void updateStatus() {
        boolean accessGranted = hasNotificationAccess();
        boolean enabled = preferences.getBoolean(KEY_ENABLED, true);
        boolean connected = hasBluetoothAudioOutput(this);
        String btName = getConnectedBluetoothDeviceName(this);

        if (enabledSwitch != null) {
            if (enabledSwitch.isChecked() != enabled) {
                enabledSwitch.setOnCheckedChangeListener(null);
                enabledSwitch.setChecked(enabled, false, false);
                enabledSwitch.setOnCheckedChangeListener(enabledSwitchListener);
            }
            enabledSwitch.setEnabled(accessGranted);
        }
        if (heroDeviceView != null) {
            heroDeviceView.setText(connected ? btName : "未连接耳机");
        }
        if (heroSwitchSubView != null) {
            if (!accessGranted) {
                heroSwitchSubView.setText("请先授予通知使用权");
            } else if (!enabled) {
                heroSwitchSubView.setText("已暂停，不会朗读");
            } else {
                heroSwitchSubView.setText("新通知将自动朗读");
            }
        }
        if (heroStateView != null && heroStateChipBg != null && heroStateDot != null) {
            String text;
            int bgColor;
            int fgColor;
            if (!accessGranted) {
                text = "需通知权限";
                bgColor = cWarnSoft();
                fgColor = cWarn();
            } else if (!enabled) {
                text = "已暂停";
                bgColor = cSoft();
                fgColor = cInk2();
            } else if (!connected) {
                text = "未连接 · 将使用扬声器";
                bgColor = cWarnSoft();
                fgColor = cWarn();
            } else {
                text = "已连接 · 播报就绪";
                bgColor = cLiveSoft();
                fgColor = cLive();
            }
            heroStateView.setText(text);
            heroStateChipBg.setColor(bgColor);
            heroStateView.setTextColor(fgColor);
            GradientDrawable dotBg = new GradientDrawable();
            dotBg.setShape(GradientDrawable.OVAL);
            dotBg.setColor(fgColor);
            heroStateDot.setBackground(dotBg);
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

    // ---------------- 权限引导 ----------------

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
        if (isFinishing() || isDestroyed()) {
            return;
        }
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

        Button retry = createSecondaryButton(getString(R.string.guide_retry), () -> {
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

    // ---------------- TTS 测试语音 ----------------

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
        testTts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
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

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
