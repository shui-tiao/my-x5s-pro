package com.myx5spro.control;

import android.Manifest;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Dialog;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.Icon;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.myx5spro.control.proto.CommandCatalog;
import com.myx5spro.control.proto.CommandProbe;
import com.myx5spro.control.proto.CodecStatusReader;
import com.myx5spro.control.proto.EarbudCommands;
import com.myx5spro.control.proto.EarbudState;
import com.myx5spro.control.proto.FirmwareCatalog;
import com.myx5spro.control.proto.FirmwareFlasher;
import com.myx5spro.control.proto.MbbProtocol;
import com.myx5spro.control.proto.SppChannel;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.IntConsumer;

/**
 * 独立耳机控制器主界面（消费级 UI）。
 *
 * <p>架构：经典蓝牙 SPP（UUID 00001101-...）→ MBB 帧（0x5A + len + TLV + CRC16）。
 *
 * <p>界面为单 Activity 三页切换（主页 / 设置与关于 / 开发者选项），主页只保留正常用户内容。
 */
public class MainActivity extends AppCompatActivity {

    private static final int REQ_BT_PERM = 1001;
    private static final String[] PERMS_12 = {
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN,
    };

    // ------------------------------------------------------------ 页面
    private static final int PAGE_MAIN = 0;
    private static final int PAGE_DEV = 2;
    private static final int PAGE_FLASH = 3;
    private static final int PAGE_LOG = 4;
    private static final int PAGE_SUPER_DOUBLE_TAP = 5;
    private int currentPage = PAGE_MAIN;

    // M3 主区域三个 Tab
    private static final int TAB_DEVICE = 0;
    private static final int TAB_CONTROL = 1;
    private static final int TAB_SETTINGS = 2;
    private int currentMainTab = TAB_DEVICE;
    /** 上一次显示的页面 / Tab，用于判断切换方向与是否播放转场动画。 */
    private int lastShownTab = -1;

    private final EarbudState state = new EarbudState();
    private final SppChannel channel = new SppChannel();
    private final StringBuilder logBuf = new StringBuilder();
    /** 日志页未打开时只累积文本，回到日志页再一次性写入，避免每次日志都触发布局。 */
    private boolean logDirty;
    private boolean uiUpdatePosted;
    private boolean pendingResumeRefresh;

    private View pageMain;
    private View tabDevice;
    private View tabControl;
    private View tabSettings;
    private View bottomNav;
    private View navDevice;
    private View navControl;
    private View navSettings;
    private View pageDev;
    private View pageFlash;
    /** 首次启动欢迎页：引导连接并选择耳机；false 表示已进入主界面。 */
    private boolean welcomeMode;
    private boolean welcomeCompleting;
    private AlertDialog welcomeMismatchDialog;
    private LinearLayout welcomeDeviceList;
    private View welcomeStateCard;
    private ImageView ivWelcomeStateIcon;
    private TextView tvWelcomeStateTitle;
    private TextView tvWelcomeStateDesc;
    private TextView btnWelcomeAction;
    private TextView tvWelcomeDeviceCount;
    private TextView tvWelcomeFooter;
    private ImageView ivWelcomeIconWhite;
    private ImageView ivWelcomeIconBlack;
    /** 欢迎页顶部应用图标白色/黑色轮换渐变动画。 */
    private ValueAnimator welcomeIconAnimator;
    /** 欢迎页状态卡主按钮当前动作。 */
    private int welcomeAction = WELCOME_ACTION_NONE;
    private static final int WELCOME_ACTION_NONE = 0;
    private static final int WELCOME_ACTION_REQUEST_PERMISSION = 1;
    private static final int WELCOME_ACTION_OPEN_SETTINGS = 2;
    private static final int WELCOME_ACTION_OPEN_BLUETOOTH = 3;
    /** 欢迎页置顶匹配的目标耳机名称（忽略空格与大小写差异）。 */
    private static final String X5S_PRO_DEVICE_NAME_NORMALIZED = "荣耀亲选耳机x5spro";
    private static final String KEY_ONBOARDING_DONE = "onboarding_completed";
    private static final String KEY_BT_PERM_ASKED = "bt_permission_asked";
    private View pageLog;
    private View pageSuperDoubleTap;
    private SwitchCompat swSuperToggle;
    private TextView tvSuperAssistantStatus;
    private TextView tvSuperAssistantHint;
    private TextView tvSuperAssistantBadge;
    private TextView tvSuperUsageStep1;
    private TextView btnSuperAssistantSettings;
    private View flSuperAssistantIcon;
    private ImageView ivSuperAssistantIcon;
    private Boolean superConfiguredLast;
    private View chipSuperVolumeUp;
    private View chipSuperVolumeDown;
    private View chipSuperToggleLdac;
    private View chipSuperUnlockedOpenApp;
    private View chipSuperLockedVolumeUp;
    private View chipSuperLockedVolumeDown;
    private View chipSuperLockedToggleLdac;
    private View llSuperOpenAppConfig;
    private EditText etSuperAppTarget;
    private TextView tvPageTitle;
    private ImageView btnBack;

    // ---- 首页编辑（增删 / 拖拽排序控制组件）----
    /** 首页右上角编辑图标（仅主页显示）。 */
    private ImageView btnEditHome;
    private TextView tvEditHint;
    private LinearLayout homeControls;
    private View hiddenCard;
    private LinearLayout hiddenList;
    private View cardAnc;
    private View cardSound;
    private View editBarAnc;
    private View editBarSound;
    private View editControlTabCard;
    private TextView tvEditControlSub;
    private TextView btnToggleControlTab;
    private boolean homeEditing;
    /** 首页控制组件完整顺序（含已隐藏的），取值为 COMP_*。 */
    private List<String> homeOrder = new ArrayList<>();
    /** 已被移除（隐藏）的组件。 */
    private final Set<String> hiddenComponents = new java.util.LinkedHashSet<>();
    /** 正在拖拽的卡片；null 表示未在拖拽。 */
    private View dragCard;
    private float touchDownRawY;
    private float dragStartRawY;
    private float dragStartTransY;
    /** 卡片内原本可点击的控件：编辑模式下临时取消 clickable，让触摸落到卡片上实现任意位置拖拽。 */
    private final List<View> cardClickableChildren = new ArrayList<>();
    private int dragTargetIndex = -1;
    private static final String COMP_ANC = "anc";
    private static final String COMP_SOUND = "sound";
    private static final String COMP_GRIP = "grip";
    private static final String[] DEFAULT_HOME_ORDER = {COMP_ANC, COMP_SOUND};
    private static final String KEY_HOME_ORDER = "home_component_order";
    private static final String KEY_HOME_HIDDEN = "home_component_hidden";

    /** 连接状态横幅。 */
    private View banner;
    private ImageView ivBannerIcon;
    private TextView tvBannerTitle;
    private TextView tvBannerSub;
    private TextView btnConnect;
    /** 一次性提示（权限缺失/断开原因/待选择设备），非空时覆盖默认未连接文案。 */
    private String bannerMsg;
    /** 上次横幅渲染的模式+副标题，未变化时不重设视图，避免每帧刷新造成忽明忽暗。 */
    private String lastBannerKey;
    /** 应用是否在前台：后台不排任何自动重连，避免进程被缓存后仍持续建链耗电。 */
    private boolean inForeground;
    /** 已连接状态条是否折叠（连接成功后自动折叠，下拉短暂展开）。 */
    private boolean bannerCollapsed;
    /** 页面手势追踪：下拉展开已连接状态条，上滑把它推回去。 */
    private float bannerGestureDownX;
    private float bannerGestureDownY;
    private boolean bannerGestureAtTop;
    private boolean bannerGestureHandled;
    private ValueAnimator bannerHeightAnimator;
    private final Runnable bannerCollapseTask = () -> {
        if (inForeground && channel.isConnected()) {
            setBannerCollapsed(true, true);
        }
    };
    /** 回前台后等窗口获得焦点并稳定一帧再刷新，避开系统返回转场动画。 */
    private static final long RESUME_REFRESH_DELAY_MS = 320L;
    private static final long RESUME_REFRESH_FALLBACK_MS = 950L;
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final Runnable uiUpdateTask = () -> {
        uiUpdatePosted = false;
        if (!isFinishing() && !isDestroyed()) {
            updateUi();
        }
    };
    private final Runnable resumeShortcutsTask = () -> {
        if (inForeground && !isFinishing() && !isDestroyed()) {
            ensureShortcutsPublishedAsync();
        }
    };
    private final Runnable resumeRefreshTask = () -> {
        pendingResumeRefresh = false;
        if (!inForeground || isFinishing() || isDestroyed()) {
            return;
        }
        if (currentPage == PAGE_SUPER_DOUBLE_TAP) {
            renderSuperDoubleTapPage();
        }
        if (!hasBtPermission()) {
            return;
        }
        refresh();
    };

    /** 电量三列。 */
    private TextView tvBatLeft;
    private ProgressBar barBatLeft;
    private TextView tvBatRight;
    private ProgressBar barBatRight;
    private TextView tvBatCase;
    private ProgressBar barBatCase;

    /** 降噪分段主控与等级行。 */
    private TextView tvAncHint;
    private M3SpinnerView pbAncSwitch;
    private ImageView ivAncIcon;
    private int lastAncIconRes;
    /** 三组横向选择控件（降噪模式 / 降噪强度 / 音效）的平滑切换状态。 */
    private static final class ChoiceAnim {
        GradientDrawable fill;
        ValueAnimator animator;
        boolean initialized;
        boolean selected;
        float progress;
        int selectedBg;
        int unselectedBg;
        int selectedText;
        int unselectedText;
    }

    private static final ArgbEvaluator CHOICE_EVALUATOR = new ArgbEvaluator();
    private final Map<View, ChoiceAnim> choiceAnims = new HashMap<>();
    private TextView segAncOff;
    private TextView segAncOn;
    private TextView segAncTrans;
    private View rowAncLevel;
    private Boolean ancLevelExpandedTarget;
    private ValueAnimator ancLevelAnimator;
    private TextView chipLevelSmart;
    private TextView chipLevelLight;
    private TextView chipLevelMedium;
    private TextView chipLevelDeep;
    /** 降噪切换失败提示，非空时优先显示在卡片右上角。 */
    private String ancHintMsg;

    /** 音效：EQ 三选一 + LDAC/空间音频开关行。 */
    private TextView chipEqStd;
    private TextView chipEqBass;
    private TextView chipEqTreble;
    private View rowLdac;
    private TextView tvLdacState;
    private SwitchCompat swLdac;
    private View row3d;
    private TextView tvAudio3dState;
    private SwitchCompat swAudio3d;

    /** 快捷操作（捏压/捏住）芯片。 */
    private TextView chipTwiceL;
    private TextView chipTwiceR;
    private TextView chipThreeL;
    private TextView chipThreeR;
    private TextView chipHold;
    private TextView chipCycle;

    private TextView tvInfo;
    private TextView tvLog;
    private TextView tvProbe;
    private TextView tvSettings;
    private EditText etProbeFrom;
    private EditText etProbeTo;
    private EditText etProbeInterval;
    private EditText etRaw;
    private CommandProbe probe;
    /** 正在等待生效的降噪目标模式，-1 表示无。 */
    private int pendingAnc = -1;
    private ScrollView logScroll;
    private LinearLayout deviceList;

    // ---- 固件刷机 ----
    private LinearLayout flashVersionList;
    private TextView tvFlashTarget;
    private TextView tvFlashLogBadge;
    private TextView tvFlashLogMeta;
    private TextView tvFlashLogContent;
    private TextView tvFlashHint;
    private View flashProgressBox;
    private ProgressBar barFlash;
    private TextView tvFlashStage;
    private TextView tvFlashPercent;
    private TextView tvFlashDetail;
    private TextView btnFlashStart;
    private TextView btnFlashCancel;
    /** 自定义固件入口（版本胶囊旁的「+」）。 */
    private View rowCustomFirmware;
    /** 用户选定并已通过格式自检的自定义固件；数据留在内存里，不再依赖 Uri 权限。 */
    private byte[] customFirmwareBytes;
    private FirmwareCatalog.Entry customFirmwareEntry;
    private final List<FirmwareCatalog.Entry> firmwareEntries = FirmwareCatalog.all();
    private final Map<String, View> firmwareRows = new HashMap<>();
    private final Map<String, String> firmwareChangelogs = new HashMap<>();
    private FirmwareCatalog.Entry selectedFirmware;
    private FirmwareFlasher flasher;
    /** 刷写进行中：锁定页面切换、抑制握手与自动重连。 */
    private boolean flashInProgress;
    /** 刷写刚成功：耳机正在重启，跳过一次自动重连，等用户手动连接。 */
    private boolean flashJustFinished;
    /** 读取/校验安装包阶段点了取消：哈希完成前不再启动刷写。 */
    private boolean flashCancelRequested;
    private Runnable flashCountdown;
    /** 刷写期间持有，防止息屏/后台时 CPU 休眠导致 SPP 读写线程停摆。 */
    private PowerManager.WakeLock flashWakeLock;

    private boolean connecting;
    /** 首次 onResume 跳过（连接由 onCreate 负责），之后回到前台自动重连。 */
    private boolean firstResume = true;
    /** 本次连接是否已发送过官方握手序列（01 27 / 01 3a / 01 3e / 01 07）。 */
    private boolean handshakeSent;
    private BluetoothDevice target;
    private BroadcastReceiver bondReceiver;
    /** 系统层（ACL / 音频 Profile）耳机连接状态：true=已连接 false=未连接 null=尚未检测。 */
    private Boolean systemConnected;
    private long systemConnectedAt;
    private BroadcastReceiver aclReceiver;
    /** 已连接卡片右侧的编解码器标签，如 LDAC · 96k。 */
    private TextView tvBannerCodec;
    /** 系统上报的当前编解码器；null 表示尚未取到。 */
    private String codecLabel;
    private String lastCodecBadge;
    private BroadcastReceiver codecReceiver;

    /** 断开后自动重连：切换 LDAC 会让耳机重启蓝牙栈、SPP 掉线，需等耳机恢复再重试。 */
    private final android.os.Handler mainHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    /** 系统层仍在线（串口可能被智慧空间占用）时的重连上限：同样必须有界，不能无限空转。 */
    private static final int RECONNECT_MAX_SYSTEM = 12;
    private static final long RECONNECT_DELAY_MS = 3000;
    /** 记住上次成功连接的耳机地址，下次打开/重连直接连它，不再弹设备选择。 */
    private static final String PREFS_NAME = "earbud_prefs";
    private static final String KEY_LAST_ADDRESS = "last_device_address";
    private static final String KEY_AUTO_RESUME = "auto_resume_playback";
    private static final String KEY_ICON_STYLE = "app_icon_style";
    private static final String KEY_THEME_MODE = "theme_mode";
    private static final String KEY_COLOR_MODE = "color_mode";
    /** 旧版布尔开关：仅用于迁移历史用户选择。 */
    private static final String KEY_DYNAMIC_COLOR = "dynamic_color";
    private static final String KEY_SHORTCUTS_ENABLED = "launcher_shortcuts_enabled";
    /** 刷机提交写入后的重启窗口（毫秒时间戳）：只用于横幅提示，不再阻塞手动连接。 */
    private static final String KEY_FLASH_REBOOT_UNTIL = "flash_reboot_until";
    /** 实测写完 Flash 到可重连约 15–25 秒，取 30 秒留余量。 */
    private static final long FLASH_REBOOT_WINDOW_MS = 30_000L;
    /** 「检查更新」跳转的发布页（GitHub Releases）。 */
    private static final String RELEASE_PAGE_URL =
            "https://github.com/shui-tiao/my-x5s-pro/releases/latest";
    /** 项目主页（GitHub 仓库）。 */
    private static final String PROJECT_PAGE_URL =
            "https://github.com/shui-tiao/my-x5s-pro";
    /** 桌面图标长按快捷菜单：Intent action 与模式 extra（详见 applyShortcutState）。 */
    private static final String ACTION_SET_ANC = "com.myx5spro.control.action.SET_ANC";
    private static final String EXTRA_ANC_MODE = "anc_mode";
    /** 外观主题：跟随系统 / 亮色 / 暗色。 */
    private static final int THEME_SYSTEM = 0;
    private static final int THEME_LIGHT = 1;
    private static final int THEME_DARK = 2;
    /** 配色：松石绿（默认）/ 经典紫 / 跟随系统取色（Android 12+）。 */
    private static final int COLOR_TURQUOISE = 0;
    private static final int COLOR_PURPLE = 1;
    private static final int COLOR_DYNAMIC = 2;
    private static final String ICON_WHITE_DARK = "white_dark";
    private static final String ICON_WHITE_LIGHT = "white_light";
    private static final String ICON_BLACK_LIGHT = "black_light";
    private static final String ICON_BLACK_DARK = "black_dark";
    /** 设置页图标选项：配色值、显示名、对应桌面别名，顺序一致（左列白底、右列黑底）。 */
    private static final String[] ICON_STYLES = {
            ICON_WHITE_LIGHT, ICON_BLACK_LIGHT, ICON_WHITE_DARK, ICON_BLACK_DARK
    };
    private static final String[] ICON_NAMES = {
            "白色 · 白底", "黑色 · 白底", "白色 · 黑底", "黑色 · 黑底"
    };
    private static final String[] ICON_ALIASES = {
            "com.myx5spro.control.LauncherWhiteLight",
            "com.myx5spro.control.LauncherBlackLight",
            "com.myx5spro.control.LauncherWhiteDark",
            "com.myx5spro.control.LauncherBlackDark"
    };
    /** 清单里默认启用的别名下标（白色 · 白底），用于同步桌面图标状态。 */
    private static final int ICON_DEFAULT_INDEX = 0;
    /** 切换 LDAC 前是否在播放音乐；重连成功后按设置决定是否发送播放键。 */
    private boolean resumePlaybackPending;
    /** 超级双击请求的 LDAC 切换：等连接握手完成后下发。 */
    private boolean superDoubleTapPendingLdac;
    private static java.lang.ref.WeakReference<MainActivity> activeInstance;

    static MainActivity getActiveInstance() {
        return activeInstance == null ? null : activeInstance.get();
    }
    private boolean autoResumePlayback;
    private View rowAutoResume;
    private TextView tvAutoResumeState;
    private SwitchCompat swAutoResume;
    /** 设置页「桌面长按快捷菜单」开关（默认开启）。 */
    private boolean shortcutsEnabled;
    private TextView tvShortcutsState;
    private TextView tvShortcutsHint;
    private SwitchCompat swShortcuts;
    /** 桌面快捷方式请求的降噪目标：等连接握手完成后下发；-1 表示无。 */
    private int shortcutPendingAnc = -1;
    /** 上次发布是否成功绑定到图标别名（false 表示退化为包级发布，避免自愈误判重发）。 */
    private boolean shortcutsBoundToAlias;
    /** 外观主题设置行。 */
    private TextView tvThemeModeState;
    private int themeMode = THEME_SYSTEM;
    private TextView tvColorModeState;
    private int colorMode = COLOR_TURQUOISE;
    /** 当前应用图标配色，取值见 ICON_STYLES。 */
    private String iconStyle;
    private View[] iconRows;
    private TextView[] iconLabels;
    private int reconnectAttempts;
    private final Runnable reconnectTask = new Runnable() {
        @Override
        public void run() {
            // 后台一律不重连：回前台由 onResume → refresh 负责重新建立连接
            if (!inForeground) {
                return;
            }
            if (channel.isConnected() || connecting || target == null) {
                return;
            }
            if (!isSystemBluetoothConnected(target)) {
                reconnectAttempts = 0;
                bannerMsg = null;
                updateUi();
                appendLog("系统蓝牙未连接耳机，取消重连");
                return;
            }
            startConnect(target);
        }
    };

    /** 欢迎页应用图标轮换：每隔一段时间在白色与黑色配色之间渐变切换。 */
    private final Runnable welcomeIconSwitchTask = new Runnable() {
        @Override
        public void run() {
            if (!welcomeMode || ivWelcomeIconWhite == null || ivWelcomeIconBlack == null) {
                return;
            }
            float fromWhite = ivWelcomeIconWhite.getAlpha();
            float toWhite = fromWhite > 0.5f ? 0f : 1f;
            if (welcomeIconAnimator != null) {
                welcomeIconAnimator.removeAllUpdateListeners();
                welcomeIconAnimator.removeAllListeners();
                welcomeIconAnimator.cancel();
            }
            ValueAnimator anim = ValueAnimator.ofFloat(fromWhite, toWhite);
            anim.setDuration(700L);
            anim.setInterpolator(new DecelerateInterpolator());
            anim.addUpdateListener(a -> {
                float whiteAlpha = (float) a.getAnimatedValue();
                ivWelcomeIconWhite.setAlpha(whiteAlpha);
                ivWelcomeIconBlack.setAlpha(1f - whiteAlpha);
            });
            anim.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    welcomeIconAnimator = null;
                    if (welcomeMode) {
                        mainHandler.postDelayed(welcomeIconSwitchTask, 1600L);
                    }
                }
            });
            welcomeIconAnimator = anim;
            anim.start();
        }
    };

    /** 降噪切换超时兜底：2.5s 内没等到目标模式就结束转圈指示并提示。 */
    private final Runnable pendingAncTimeout = new Runnable() {
        @Override
        public void run() {
            int aim = pendingAnc;
            if (aim < 0) {
                return;
            }
            pendingAnc = -1;
            if (state.ancMode != aim) {
                ancHintMsg = "切换未生效：请确认耳机已取出并佩戴";
                appendLog("降噪切换未生效（耳机回显 " + state.ancMode + "）");
            }
            updateUi();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        activeInstance = new java.lang.ref.WeakReference<>(this);
        // 在加载布局前应用已保存的主题，避免启动瞬间闪一下错误的配色
        SharedPreferences startPrefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        themeMode = startPrefs.getInt(KEY_THEME_MODE, THEME_SYSTEM);
        if (startPrefs.contains(KEY_COLOR_MODE)) {
            colorMode = startPrefs.getInt(KEY_COLOR_MODE, COLOR_TURQUOISE);
        } else {
            // 旧版仅支持默认紫与动态取色：已开启动态取色的用户保留原选择，其余统一升级为默认松石绿
            colorMode = startPrefs.getBoolean(KEY_DYNAMIC_COLOR, false)
                    ? COLOR_DYNAMIC : COLOR_TURQUOISE;
        }
        if (colorMode != COLOR_TURQUOISE && colorMode != COLOR_PURPLE
                && colorMode != COLOR_DYNAMIC) {
            colorMode = COLOR_TURQUOISE;
        }
        if (colorMode == COLOR_DYNAMIC && Build.VERSION.SDK_INT < 31) {
            colorMode = COLOR_TURQUOISE;
        }
        applyNightMode(themeMode);
        if (colorMode == COLOR_PURPLE) {
            getTheme().applyStyle(R.style.ThemeOverlay_Earbuds_Purple, true);
        } else if (colorMode == COLOR_DYNAMIC && Build.VERSION.SDK_INT >= 31) {
            getTheme().applyStyle(R.style.ThemeOverlay_Earbuds_Dynamic, true);
        }
        boolean showWelcome = !getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_ONBOARDING_DONE, false);
        setContentView(showWelcome ? R.layout.activity_welcome : R.layout.activity_main);
        // 动态取色时窗口背景、状态栏和导航栏同步为主题表面色
        int windowBg = themeColor(R.attr.m3Surface);
        getWindow().setStatusBarColor(windowBg);
        getWindow().setNavigationBarColor(windowBg);
        getWindow().getDecorView().setBackgroundColor(windowBg);
        // 让根容器先持有焦点，避免 EditText 自动弹出键盘挡住日志
        View root = findViewById(android.R.id.content);
        root.setFocusableInTouchMode(true);
        root.requestFocus();

        if (showWelcome) {
            welcomeMode = true;
            initWelcomePage();
            return;
        }

        // ---- 页面切换：M3 三 Tab 主区域 + 二级页 ----
        pageMain = findViewById(R.id.page_main);
        tabDevice = findViewById(R.id.tab_device);
        tabControl = findViewById(R.id.tab_control);
        tabSettings = findViewById(R.id.tab_settings);
        bottomNav = findViewById(R.id.bottom_nav);
        navDevice = findViewById(R.id.nav_device);
        navControl = findViewById(R.id.nav_control);
        navSettings = findViewById(R.id.nav_settings);
        navDevice.setOnClickListener(v -> selectMainTab(TAB_DEVICE));
        navControl.setOnClickListener(v -> selectMainTab(TAB_CONTROL));
        navSettings.setOnClickListener(v -> selectMainTab(TAB_SETTINGS));
        pageDev = findViewById(R.id.page_dev);
        tvPageTitle = findViewById(R.id.tv_page_title);
        btnBack = findViewById(R.id.btn_back);
        btnBack.setOnClickListener(v -> {
            if (currentPage == PAGE_LOG) {
                showPage(PAGE_DEV);
            } else {
                showPage(PAGE_MAIN);
            }
        });
        findViewById(R.id.row_settings_flash_entry).setOnClickListener(v -> showPage(PAGE_FLASH));
        findViewById(R.id.row_developer_entry).setOnClickListener(v -> showPage(PAGE_DEV));
        View btnRefresh = findViewById(R.id.btn_refresh);
        btnRefresh.setOnClickListener(v -> refresh());
        btnRefresh.setOnLongClickListener(v -> {
            if (currentPage == PAGE_MAIN && !flashInProgress) {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                returnToWelcome();
                return true;
            }
            return false;
        });
        btnEditHome = findViewById(R.id.btn_edit_home);
        btnEditHome.setOnClickListener(v -> toggleHomeEdit());
        initHomeComponents();

        // ---- 状态横幅 ----
        banner = findViewById(R.id.banner);
        ivBannerIcon = findViewById(R.id.iv_banner_icon);
        tvBannerTitle = findViewById(R.id.tv_banner_title);
        tvBannerSub = findViewById(R.id.tv_banner_sub);
        tvBannerCodec = findViewById(R.id.tv_banner_codec);
        tvBannerCodec.setOnClickListener(v -> openCodecSettings());
        btnConnect = findViewById(R.id.btn_connect);
        btnConnect.setOnClickListener(v -> pickDevice());

        // ---- 电量 ----
        tvBatLeft = findViewById(R.id.tv_bat_left);
        barBatLeft = findViewById(R.id.bar_bat_left);
        tvBatRight = findViewById(R.id.tv_bat_right);
        barBatRight = findViewById(R.id.bar_bat_right);
        tvBatCase = findViewById(R.id.tv_bat_case);
        barBatCase = findViewById(R.id.bar_bat_case);

        // ---- 降噪分段主控 ----
        tvAncHint = findViewById(R.id.tv_anc_hint);
        pbAncSwitch = findViewById(R.id.pb_anc_switch);
        ivAncIcon = findViewById(R.id.iv_anc_icon);
        segAncOff = findViewById(R.id.seg_anc_off);
        segAncOn = findViewById(R.id.seg_anc_on);
        segAncTrans = findViewById(R.id.seg_anc_trans);
        segAncOff.setOnClickListener(v -> {
            pulse(v);
            setAnc(EarbudCommands.ANC_OFF);
        });
        segAncOn.setOnClickListener(v -> {
            pulse(v);
            setAnc(EarbudCommands.ANC_ON);
        });
        segAncTrans.setOnClickListener(v -> {
            pulse(v);
            setAnc(EarbudCommands.ANC_TRANSPARENCY);
        });
        rowAncLevel = findViewById(R.id.row_anc_level);
        chipLevelSmart = findViewById(R.id.chip_level_smart);
        chipLevelLight = findViewById(R.id.chip_level_light);
        chipLevelMedium = findViewById(R.id.chip_level_medium);
        chipLevelDeep = findViewById(R.id.chip_level_deep);
        chipLevelSmart.setOnClickListener(v -> {
            pulse(v);
            setAncLevel(EarbudCommands.LEVEL_SMART);
        });
        chipLevelLight.setOnClickListener(v -> {
            pulse(v);
            setAncLevel(EarbudCommands.LEVEL_LIGHT);
        });
        chipLevelMedium.setOnClickListener(v -> {
            pulse(v);
            setAncLevel(EarbudCommands.LEVEL_MEDIUM);
        });
        chipLevelDeep.setOnClickListener(v -> {
            pulse(v);
            setAncLevel(EarbudCommands.LEVEL_DEEP);
        });

        // ---- 音效 ----
        chipEqStd = findViewById(R.id.chip_eq_std);
        chipEqBass = findViewById(R.id.chip_eq_bass);
        chipEqTreble = findViewById(R.id.chip_eq_treble);
        // 给三组横向选择控件装上可插值的选中底色 + 水波纹背景
        setupChoiceAnim(segAncOff, 22f, true);
        setupChoiceAnim(segAncOn, 22f, true);
        setupChoiceAnim(segAncTrans, 22f, true);
        setupChoiceAnim(chipLevelSmart, 20f, false);
        setupChoiceAnim(chipLevelLight, 20f, false);
        setupChoiceAnim(chipLevelMedium, 20f, false);
        setupChoiceAnim(chipLevelDeep, 20f, false);
        setupChoiceAnim(chipEqStd, 20f, false);
        setupChoiceAnim(chipEqBass, 20f, false);
        setupChoiceAnim(chipEqTreble, 20f, false);
        chipEqStd.setOnClickListener(v -> {
            pulse(v);
            setEq(EarbudCommands.EQ_STANDARD);
        });
        chipEqBass.setOnClickListener(v -> {
            pulse(v);
            setEq(EarbudCommands.EQ_BASS);
        });
        chipEqTreble.setOnClickListener(v -> {
            pulse(v);
            setEq(EarbudCommands.EQ_TREBLE);
        });
        rowLdac = findViewById(R.id.row_ldac);
        tvLdacState = findViewById(R.id.tv_ldac_state);
        swLdac = findViewById(R.id.sw_ldac);
        // 协议值 1=开、0=关、-1=未知；点击时按「当前是否开启」取反，切换前二次确认
        rowLdac.setOnClickListener(v -> confirmLdac(state.ldacOn != EarbudCommands.SWITCH_ON));
        row3d = findViewById(R.id.row_3d);
        tvAudio3dState = findViewById(R.id.tv_3d_state);
        swAudio3d = findViewById(R.id.sw_3d);
        row3d.setOnClickListener(v -> {
            if (state.ldacOn == EarbudCommands.SWITCH_ON) {
                appendLog("LDAC 开启时空间音频不可用，需先关闭 LDAC");
                return;
            }
            setAudio3d(state.audio3d != EarbudCommands.SWITCH_ON);
        });

        // ---- 快捷操作 ----
        chipTwiceL = findViewById(R.id.chip_twice_l);
        chipTwiceR = findViewById(R.id.chip_twice_r);
        chipThreeL = findViewById(R.id.chip_three_l);
        chipThreeR = findViewById(R.id.chip_three_r);
        chipHold = findViewById(R.id.chip_hold);
        chipCycle = findViewById(R.id.chip_cycle_l);
        chipTwiceL.setOnClickListener(v -> {
            pulse(v);
            pickPinchTwice(true);
        });
        chipTwiceR.setOnClickListener(v -> {
            pulse(v);
            pickPinchTwice(false);
        });
        chipThreeL.setOnClickListener(v -> {
            pulse(v);
            pickPinchThree(true);
        });
        chipThreeR.setOnClickListener(v -> {
            pulse(v);
            pickPinchThree(false);
        });
        chipHold.setOnClickListener(v -> {
            pulse(v);
            pickHold();
        });
        chipCycle.setOnClickListener(v -> {
            pulse(v);
            pickHoldCycle();
        });
        // M3 列表行整行可点：转发到对应芯片，扩大触控区域
        findViewById(R.id.row_pinch_twice_l).setOnClickListener(v -> chipTwiceL.performClick());
        findViewById(R.id.row_pinch_twice_r).setOnClickListener(v -> chipTwiceR.performClick());
        findViewById(R.id.row_pinch_three_l).setOnClickListener(v -> chipThreeL.performClick());
        findViewById(R.id.row_pinch_three_r).setOnClickListener(v -> chipThreeR.performClick());
        findViewById(R.id.row_hold).setOnClickListener(v -> chipHold.performClick());
        findViewById(R.id.row_cycle).setOnClickListener(v -> chipCycle.performClick());

        // ---- 二级页与调试功能（全部收进开发者选项页）----
        tvInfo = findViewById(R.id.tv_info);
        tvLog = findViewById(R.id.tv_log);
        tvProbe = findViewById(R.id.tv_probe);
        tvSettings = findViewById(R.id.tv_settings);
        etProbeFrom = findViewById(R.id.et_probe_from);
        etProbeTo = findViewById(R.id.et_probe_to);
        etProbeInterval = findViewById(R.id.et_probe_interval);
        etRaw = findViewById(R.id.et_raw);
        logScroll = findViewById(R.id.log_scroll);
        pageLog = findViewById(R.id.page_log);
        findViewById(R.id.row_log_entry).setOnClickListener(v -> showPage(PAGE_LOG));
        findViewById(R.id.btn_copy_log).setOnClickListener(v -> {
            if (logBuf.length() == 0) {
                Toast.makeText(this, "日志为空", Toast.LENGTH_SHORT).show();
                return;
            }
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("earbud_log", logBuf.toString()));
            Toast.makeText(this, "已复制全部日志", Toast.LENGTH_SHORT).show();
        });
        deviceList = findViewById(R.id.device_list);

        // ---- 固件刷机（开发者选项 → 独立页面）----
        pageFlash = findViewById(R.id.page_flash);
        flashVersionList = findViewById(R.id.flash_version_list);
        tvFlashTarget = findViewById(R.id.tv_flash_target);
        tvFlashLogBadge = findViewById(R.id.tv_flash_log_badge);
        tvFlashLogMeta = findViewById(R.id.tv_flash_log_meta);
        tvFlashLogContent = findViewById(R.id.tv_flash_log_content);
        tvFlashHint = findViewById(R.id.tv_flash_hint);
        flashProgressBox = findViewById(R.id.flash_progress_box);
        barFlash = findViewById(R.id.bar_flash);
        tvFlashStage = findViewById(R.id.tv_flash_stage);
        tvFlashPercent = findViewById(R.id.tv_flash_percent);
        tvFlashDetail = findViewById(R.id.tv_flash_detail);
        btnFlashStart = findViewById(R.id.btn_flash_start);
        btnFlashCancel = findViewById(R.id.btn_flash_cancel);
        btnFlashStart.setOnClickListener(v -> showFlashWarning());
        btnFlashCancel.setOnClickListener(v -> confirmCancelFlash());
        rowCustomFirmware = findViewById(R.id.row_custom_firmware);
        rowCustomFirmware.setOnClickListener(v -> onCustomFirmwareClicked());

        // ---- 设置页：重连后自动恢复播放（默认关闭）----
        autoResumePlayback = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_AUTO_RESUME, false);
        rowAutoResume = findViewById(R.id.row_auto_resume);
        tvAutoResumeState = findViewById(R.id.tv_auto_resume_state);
        swAutoResume = findViewById(R.id.sw_auto_resume);
        rowAutoResume.setOnClickListener(v -> {
            autoResumePlayback = !autoResumePlayback;
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                    .putBoolean(KEY_AUTO_RESUME, autoResumePlayback).apply();
            renderAutoResume();
            appendLog("重连后自动恢复播放: " + (autoResumePlayback ? "开" : "关"));
        });
        renderAutoResume();

        // ---- 设置页：检查更新（跳系统浏览器到 Releases 页面）----
        TextView tvAboutVersion = findViewById(R.id.tv_about_version);
        tvAboutVersion.setText("当前版本 " + versionName() + "（versionCode " + versionCode() + "）");
        findViewById(R.id.row_check_update).setOnClickListener(v -> openReleasePage());
        setupFooterLink();

        // ---- 设置页：桌面长按快捷菜单（默认开启）----
        shortcutsEnabled = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_SHORTCUTS_ENABLED, true);
        tvShortcutsState = findViewById(R.id.tv_shortcuts_state);
        swShortcuts = findViewById(R.id.sw_shortcuts);
        tvShortcutsHint = findViewById(R.id.tv_shortcuts_hint);
        findViewById(R.id.row_shortcuts).setOnClickListener(v ->
                setShortcutsEnabled(!shortcutsEnabled));
        // 按偏好同步静态快捷方式启用状态（升级/切换图标别名后需重新对齐）
        applyShortcutState();
        renderShortcuts();

        // ---- 设置页：外观主题（跟随系统 / 亮色 / 暗色）----
        tvThemeModeState = findViewById(R.id.tv_theme_mode_state);
        findViewById(R.id.row_theme_mode).setOnClickListener(v ->
                showChoice("主题",
                        new CharSequence[]{"跟随系统", "亮色", "暗色"},
                        new int[]{THEME_SYSTEM, THEME_LIGHT, THEME_DARK},
                        themeMode,
                        this::setThemeMode));
        renderThemeMode();
        tvColorModeState = findViewById(R.id.tv_color_mode_state);
        findViewById(R.id.row_color_mode).setOnClickListener(v -> {
            boolean dynamicSupported = Build.VERSION.SDK_INT >= 31;
            CharSequence[] names = dynamicSupported
                    ? new CharSequence[]{"松石绿", "经典紫", "跟随系统取色"}
                    : new CharSequence[]{"松石绿", "经典紫"};
            int[] values = dynamicSupported
                    ? new int[]{COLOR_TURQUOISE, COLOR_PURPLE, COLOR_DYNAMIC}
                    : new int[]{COLOR_TURQUOISE, COLOR_PURPLE};
            showChoice("颜色", names, values, colorMode, this::setColorMode);
        });
        renderColorMode();

        // ---- 设置页：应用图标（四种配色）----
        String storedIconStyle = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getString(KEY_ICON_STYLE, ICON_WHITE_LIGHT);
        iconStyle = normalizeIconStyle(storedIconStyle);
        int[] iconRowIds = {
                R.id.row_icon_white_light, R.id.row_icon_black_light,
                R.id.row_icon_white_dark, R.id.row_icon_black_dark
        };
        int[] iconLabelIds = {
                R.id.tv_icon_white_light, R.id.tv_icon_black_light,
                R.id.tv_icon_white_dark, R.id.tv_icon_black_dark
        };
        iconRows = new View[ICON_STYLES.length];
        iconLabels = new TextView[ICON_STYLES.length];
        for (int i = 0; i < ICON_STYLES.length; i++) {
            final int index = i;
            iconRows[i] = findViewById(iconRowIds[i]);
            iconLabels[i] = findViewById(iconLabelIds[i]);
            iconRows[i].setOnClickListener(v -> applyIconStyle(ICON_STYLES[index]));
        }
        syncIconAliasIfNeeded();
        renderIconStyle();

        findViewById(R.id.btn_read_settings).setOnClickListener(v -> readAllSettings());
        findViewById(R.id.btn_probe).setOnClickListener(v -> startProbe());
        findViewById(R.id.btn_anc_level_scan).setOnClickListener(v -> dumpSettings());
        findViewById(R.id.btn_raw_send).setOnClickListener(v -> sendRawPayload());
        findViewById(R.id.btn_identity).setOnClickListener(v -> channel.sendRaw(EarbudCommands.identityFrame()));
        findViewById(R.id.btn_clear_log).setOnClickListener(v -> {
            logBuf.setLength(0);
            tvLog.setText("");
            logDirty = false;
        });

        // ---- 超级双击（测试版）----
        // 组件同步属于 PackageManager Binder 写入，放后台执行，避免拖慢启动/回前台首帧
        ioExecutor.execute(() -> SuperDoubleTap.syncComponents(getApplicationContext()));
        pageSuperDoubleTap = findViewById(R.id.page_super_double_tap);
        swSuperToggle = findViewById(R.id.sw_super_toggle);
        tvSuperAssistantStatus = findViewById(R.id.tv_super_assistant_status);
        tvSuperAssistantHint = findViewById(R.id.tv_super_assistant_hint);
        tvSuperAssistantBadge = findViewById(R.id.tv_super_assistant_badge);
        tvSuperUsageStep1 = findViewById(R.id.tv_super_usage_step1);
        btnSuperAssistantSettings = findViewById(R.id.btn_super_assistant_settings);
        flSuperAssistantIcon = findViewById(R.id.fl_super_assistant_icon);
        ivSuperAssistantIcon = findViewById(R.id.iv_super_assistant_icon);
        chipSuperVolumeUp = findViewById(R.id.chip_super_volume_up);
        chipSuperVolumeDown = findViewById(R.id.chip_super_volume_down);
        chipSuperToggleLdac = findViewById(R.id.chip_super_toggle_ldac);
        chipSuperUnlockedOpenApp = findViewById(R.id.chip_super_unlocked_open_app);
        chipSuperLockedVolumeUp = findViewById(R.id.chip_super_locked_volume_up);
        chipSuperLockedVolumeDown = findViewById(R.id.chip_super_locked_volume_down);
        chipSuperLockedToggleLdac = findViewById(R.id.chip_super_locked_toggle_ldac);
        llSuperOpenAppConfig = findViewById(R.id.ll_super_open_app_config);
        etSuperAppTarget = findViewById(R.id.et_super_app_target);
        findViewById(R.id.row_super_double_tap_entry).setOnClickListener(v -> {
            currentMainTab = TAB_CONTROL;
            showPage(PAGE_SUPER_DOUBLE_TAP);
        });
        findViewById(R.id.row_super_toggle).setOnClickListener(v -> onSuperToggleClicked());
        btnSuperAssistantSettings.setOnClickListener(v -> openDefaultAssistantSettings());
        chipSuperVolumeUp.setOnClickListener(v -> {
            pulse(v);
            selectSuperAction(false, SuperDoubleTap.ACTION_VOLUME_UP);
        });
        chipSuperVolumeDown.setOnClickListener(v -> {
            pulse(v);
            selectSuperAction(false, SuperDoubleTap.ACTION_VOLUME_DOWN);
        });
        chipSuperToggleLdac.setOnClickListener(v -> {
            pulse(v);
            selectSuperAction(false, SuperDoubleTap.ACTION_TOGGLE_LDAC);
        });
        chipSuperUnlockedOpenApp.setOnClickListener(v -> {
            pulse(v);
            selectSuperAction(false, SuperDoubleTap.ACTION_OPEN_APP);
        });
        chipSuperLockedVolumeUp.setOnClickListener(v -> {
            pulse(v);
            selectSuperAction(true, SuperDoubleTap.ACTION_VOLUME_UP);
        });
        chipSuperLockedVolumeDown.setOnClickListener(v -> {
            pulse(v);
            selectSuperAction(true, SuperDoubleTap.ACTION_VOLUME_DOWN);
        });
        chipSuperLockedToggleLdac.setOnClickListener(v -> {
            pulse(v);
            selectSuperAction(true, SuperDoubleTap.ACTION_TOGGLE_LDAC);
        });
        initSuperAppInputs();
        renderSuperDoubleTapPage();

        channel.setListener(new SppChannel.Listener() {
            @Override
            public void onConnected(String deviceName) {
                connecting = false;
                systemConnected = true;
                systemConnectedAt = System.currentTimeMillis();
                bannerMsg = null;
                reconnectAttempts = 0;
                flashJustFinished = false;
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                        .remove(KEY_FLASH_REBOOT_UNTIL).apply();
                mainHandler.removeCallbacks(reconnectTask);
                rememberDevice();
                state.deviceName = deviceName;
                updateBanner();
                refresh();
                // 新连接后重新取一次实际编解码器（切 LDAC 重启蓝牙后也会走到这里）
                codecLabel = null;
                queryCodec();
                // 切换 LDAC 后重连成功：等音频链路恢复再发播放键
                if (resumePlaybackPending) {
                    resumePlaybackPending = false;
                    mainHandler.postDelayed(MainActivity.this::resumePlayback, 1500);
                }
                // 桌面快捷方式请求的降噪切换：等官方握手序列发完（约 1.3s）再写入
                if (shortcutPendingAnc >= 0) {
                    final int mode = shortcutPendingAnc;
                    shortcutPendingAnc = -1;
                    mainHandler.postDelayed(() -> {
                        if (channel.isConnected()) {
                            setAnc(mode);
                            Toast.makeText(MainActivity.this,
                                    "正在切换为" + ancModeName(mode), Toast.LENGTH_SHORT).show();
                        }
                    }, 1800);
                }
                // 超级双击请求的 LDAC 切换：等握手与设置回读完成后再下发
                if (superDoubleTapPendingLdac) {
                    superDoubleTapPendingLdac = false;
                    mainHandler.postDelayed(() -> {
                        if (channel.isConnected()) {
                            int cur = state.ldacOn >= 0 ? state.ldacOn : SuperDoubleTap.lastLdac(MainActivity.this);
                            appendLog("[超级双击] 连接完成，切换 LDAC → " + (cur != EarbudCommands.SWITCH_ON ? "开" : "关"));
                            setLdac(cur != EarbudCommands.SWITCH_ON);
                        } else {
                            Toast.makeText(MainActivity.this, "超级双击：耳机未连接，LDAC 未切换", Toast.LENGTH_SHORT).show();
                        }
                    }, 1800);
                }
            }

            @Override
            public void onDisconnected(String reason) {
                connecting = false;
                // 断开后旧状态已失效，清空以免界面停留在「已开启/已关闭」的假象
                clearConnectedState();
                codecLabel = null;
                updateCodecBadge();
                ancHintMsg = null;
                if (flashInProgress) {
                    // 刷写中掉线：不自动重连，交给刷写引擎报失败，避免握手帧干扰
                    bannerMsg = "刷写中连接断开（" + reason + "）";
                    updateUi();
                    renderFlashPage();
                    return;
                }
                if (flashJustFinished) {
                    // 耳机正在重启：只跳过这一次重连循环，标志即刻消费掉，
                    // 后续失败走有上限的正常退避，不会因标志残留而永远不重连/无限重连
                    flashJustFinished = false;
                    bannerMsg = "固件已提交写入，等待耳机重启后点「连接」核对版本";
                    updateUi();
                    renderFlashPage();
                    if (inFlashRebootWindow() && inForeground) {
                        // 窗口结束后只补一次连接尝试（实测 15–25s 可回连）
                        long until = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                                .getLong(KEY_FLASH_REBOOT_UNTIL, 0L);
                        long delay = Math.max(1000L, until - System.currentTimeMillis()) + 2000L;
                        mainHandler.removeCallbacks(reconnectTask);
                        mainHandler.postDelayed(reconnectTask, delay);
                    }
                    return;
                }
                // 切换 LDAC 会让耳机重启蓝牙栈、SPP 掉线，自动重连直到耳机恢复
                scheduleAutoReconnect(reason);
            }

            @Override
            public void onFrame(byte[] payload) {
                handleFrame(payload);
            }

            @Override
            public void onLog(String msg) {
                appendLog(msg);
            }
        });

        registerAclReceiver();
        registerCodecReceiver();
        showPage(PAGE_MAIN);
        updateBanner();
        // 初始渲染：未读取的电量/设置项显示骨架屏
        updateUi();

        // 桌面长按快捷菜单进入：解析目标模式（未连接时等连接完成后下发）
        handleShortcutIntent(getIntent());

        if (!hasBtPermission()) {
            requestBtPermission();
        } else {
            autoConnect();
        }
    }

    // ------------------------------------------------------------ 页面切换

    private void showPage(int page) {
        if (flashInProgress && page != PAGE_FLASH) {
            Toast.makeText(this, "刷写进行中，请等待完成或先取消", Toast.LENGTH_SHORT).show();
            return;
        }
        if (page != PAGE_MAIN && homeEditing) {
            exitHomeEdit();
        }
        int oldPage = currentPage;
        boolean pageChanged = oldPage != page;
        currentPage = page;
        pageMain.setVisibility(page == PAGE_MAIN ? View.VISIBLE : View.GONE);
        bottomNav.setVisibility(page == PAGE_MAIN ? View.VISIBLE : View.GONE);
        pageDev.setVisibility(page == PAGE_DEV ? View.VISIBLE : View.GONE);
        pageFlash.setVisibility(page == PAGE_FLASH ? View.VISIBLE : View.GONE);
        pageLog.setVisibility(page == PAGE_LOG ? View.VISIBLE : View.GONE);
        pageSuperDoubleTap.setVisibility(page == PAGE_SUPER_DOUBLE_TAP ? View.VISIBLE : View.GONE);
        btnBack.setVisibility(page == PAGE_MAIN ? View.GONE : View.VISIBLE);
        if (page == PAGE_MAIN) {
            applyMainTab(!pageChanged);
        } else {
            btnEditHome.setVisibility(View.GONE);
            tvPageTitle.setText(page == PAGE_DEV ? "开发者选项"
                    : page == PAGE_FLASH ? "固件刷机"
                    : page == PAGE_LOG ? "运行日志"
                    : "超级双击");
        }
        if (page == PAGE_SUPER_DOUBLE_TAP) {
            renderSuperDoubleTapPage();
        }
        if (page == PAGE_LOG) {
            tvLog.setText(logBuf.toString());
            logDirty = false;
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        }
        if (page == PAGE_FLASH) {
            ensureFirmwareListBuilt();
            renderFlashPage();
            if (channel.isConnected()) {
                // 补读身份帧与 01 07 能力清单：固件版本（tag7）只能从 01 07 应答拿到
                channel.sendRaw(EarbudCommands.identityFrame());
                channel.sendRaw(EarbudCommands.handshakeFrames()[3]);
            }
        }
        if (pageChanged) {
            // 前进从右侧滑入、返回从左侧滑入，配合淡入形成 M3 方向感
            int fromDepth = pageDepth(oldPage);
            int toDepth = pageDepth(page);
            View target = pageView(page);
            animatePageIn(target, toDepth >= fromDepth ? 28f : -24f, 0f);
            if (page == PAGE_MAIN && bottomNav != null) {
                bottomNav.animate().cancel();
                bottomNav.setAlpha(0f);
                bottomNav.animate().alpha(1f).setDuration(240L)
                        .setInterpolator(new DecelerateInterpolator(2.0f)).start();
            }
        }
    }

    /** 页面层级：主页面 0，工具/详情 1，日志 2；用于决定转场方向。 */
    private int pageDepth(int page) {
        if (page == PAGE_MAIN) {
            return 0;
        }
        if (page == PAGE_LOG) {
            return 2;
        }
        return 1;
    }

    private View pageView(int page) {
        switch (page) {
            case PAGE_DEV:
                return pageDev;
            case PAGE_FLASH:
                return pageFlash;
            case PAGE_LOG:
                return pageLog;
            case PAGE_SUPER_DOUBLE_TAP:
                return pageSuperDoubleTap;
            default:
                return pageMain;
        }
    }

    /** 页面 / 卡片进入动画：按方向位移 + 淡入。 */
    private void animatePageIn(View target, float dxDp, float startAlpha) {
        if (target == null) {
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        target.animate().cancel();
        target.setAlpha(startAlpha);
        target.setTranslationX(dxDp * density);
        target.animate().alpha(1f).translationX(0f)
                .setDuration(260L)
                .setInterpolator(new DecelerateInterpolator(2.2f))
                .start();
    }

    /** 点击控件时的轻量按压回弹，给操作一个确认感。 */
    private void pulse(View v) {
        if (v == null) {
            return;
        }
        v.animate().cancel();
        v.setScaleX(1f);
        v.setScaleY(1f);
        v.animate().scaleX(0.95f).scaleY(0.95f)
                .setDuration(80L)
                .setInterpolator(new DecelerateInterpolator(1.4f))
                .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f)
                        .setDuration(170L)
                        .setInterpolator(new OvershootInterpolator(1.8f))
                        .start())
                .start();
    }

    /** 底部导航选中指示器的弹性放大。 */
    private void animateNavItem(View nav) {
        if (!(nav instanceof ViewGroup) || ((ViewGroup) nav).getChildCount() == 0) {
            return;
        }
        View indicator = ((ViewGroup) nav).getChildAt(0);
        indicator.animate().cancel();
        indicator.setScaleX(0.82f);
        indicator.setScaleY(0.82f);
        indicator.animate().scaleX(1f).scaleY(1f)
                .setDuration(230L)
                .setInterpolator(new OvershootInterpolator(1.8f))
                .start();
    }

    /** 显隐切换：显示时淡入 + 轻微下滑归位，保证测试可立即看到最终可见性。 */
    private void setVisibleAnimated(View v, boolean show) {
        if (v == null) {
            return;
        }
        if (show) {
            if (v.getVisibility() != View.VISIBLE) {
                float density = getResources().getDisplayMetrics().density;
                v.animate().cancel();
                v.setVisibility(View.VISIBLE);
                v.setAlpha(0f);
                v.setTranslationY(-8f * density);
                v.animate().alpha(1f).translationY(0f)
                        .setDuration(220L)
                        .setInterpolator(new DecelerateInterpolator(2.0f))
                        .start();
            }
        } else {
            if (v.getVisibility() == View.GONE) {
                return;
            }
            v.animate().cancel();
            v.setAlpha(1f);
            v.setTranslationY(0f);
            v.setVisibility(View.GONE);
        }
    }

    /** 切换底部导航的三个主 Tab；隐藏的卡片仍保留在视图树中。 */
    private void selectMainTab(int tab) {
        if (homeEditing) {
            exitHomeEdit();
        }
        if (currentPage != PAGE_MAIN) {
            currentMainTab = tab;
            showPage(PAGE_MAIN);
            return;
        }
        if (currentMainTab == tab) {
            return;
        }
        currentMainTab = tab;
        applyMainTab(true);
    }

    /** 按当前 Tab 刷新页面可见性、底栏选中态、顶栏标题与编辑入口。 */
    private void applyMainTab() {
        applyMainTab(true);
    }

    private void applyMainTab(boolean animate) {
        if (tabDevice == null) {
            return;
        }
        int oldTab = lastShownTab;
        boolean controlHidden = hiddenComponents.contains(COMP_GRIP);
        if (controlHidden && currentMainTab == TAB_CONTROL) {
            currentMainTab = TAB_DEVICE;
        }
        boolean device = currentMainTab == TAB_DEVICE;
        boolean control = currentMainTab == TAB_CONTROL;
        tabDevice.setVisibility(device ? View.VISIBLE : View.GONE);
        tabControl.setVisibility(control ? View.VISIBLE : View.GONE);
        tabSettings.setVisibility(currentMainTab == TAB_SETTINGS ? View.VISIBLE : View.GONE);
        navControl.setVisibility(controlHidden ? View.GONE : View.VISIBLE);
        navDevice.setSelected(device);
        navControl.setSelected(control);
        navSettings.setSelected(currentMainTab == TAB_SETTINGS);
        btnEditHome.setVisibility(device ? View.VISIBLE : View.GONE);
        if (device) {
            tvPageTitle.setText(homeEditing ? "编辑首页" : "我的X5s Pro");
        } else if (control) {
            tvPageTitle.setText("轻捏操控");
        } else {
            tvPageTitle.setText("设置");
        }
        if (animate && oldTab >= 0 && oldTab != currentMainTab) {
            View target = device ? tabDevice : control ? tabControl : tabSettings;
            animatePageIn(target, currentMainTab > oldTab ? 22f : -22f, 0.45f);
            animateNavItem(device ? navDevice : control ? navControl : navSettings);
        }
        lastShownTab = currentMainTab;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        trackBannerSwipe(ev);
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public void onBackPressed() {
        if (flashInProgress) {
            Toast.makeText(this, "刷写进行中，请等待完成或先取消", Toast.LENGTH_SHORT).show();
            return;
        }
        if (currentPage == PAGE_MAIN && homeEditing) {
            exitHomeEdit();
            return;
        }
        if (currentPage == PAGE_LOG) {
            showPage(PAGE_DEV);
        } else if (currentPage == PAGE_SUPER_DOUBLE_TAP) {
            showPage(PAGE_MAIN);
        } else if (currentPage != PAGE_MAIN) {
            showPage(PAGE_MAIN);
        } else if (currentMainTab != TAB_DEVICE) {
            selectMainTab(TAB_DEVICE);
        } else {
            super.onBackPressed();
        }
    }

    // ------------------------------------------------------------ 状态横幅

    /** 断开连接后把耳机相关状态复位为未知，避免界面显示过期值。 */
    private void clearConnectedState() {
        state.deviceName = null;
        state.batteryLeft = -1;
        state.batteryRight = -1;
        state.batteryCase = -1;
        state.ancMode = -1;
        state.ancLevel = -1;
        state.eqLevel = -1;
        state.ldacOn = -1;
        state.audio3d = -1;
        state.pinchTwiceL = -1;
        state.pinchTwiceR = -1;
        state.pinchThreeL = -1;
        state.pinchThreeR = -1;
        state.holdNormal = -1;
        state.holdCycleL = -1;
        state.holdCycleR = -1;
        pendingAnc = -1;
        mainHandler.removeCallbacks(pendingAncTimeout);
        handshakeSent = false;
    }

    /**
     * 刷新横幅：已连接（绿）/ 连接中（黄）/ 提示（黄）/ 未连接（灰）。
     * 每帧都会调用：状态与文案都没变时直接返回，不重设背景/图标/文字，
     * 避免读取设置期间连续刷新造成忽明忽暗。
     */
    private void updateBanner() {
        updateCodecBadge();
        String key;
        String sub;
        int connectBtnVisibility;
        if (channel.isConnected()) {
            key = "ok";
            sub = state.deviceName != null ? state.deviceName : "耳机";
            connectBtnVisibility = View.GONE;
        } else if (connecting) {
            key = "connecting";
            sub = target != null ? target.getAddress() : "请稍候";
            connectBtnVisibility = View.GONE;
        } else if (inFlashRebootWindow()) {
            key = "reboot";
            // 提示归提示，连接按钮保留：耳机十几秒就回来了，不该把入口藏起来
            sub = "设备重启中，可点「连接」重试";
            connectBtnVisibility = View.VISIBLE;
        } else if (bannerMsg != null) {
            key = "msg:" + bannerMsg;
            sub = "点击「连接」重试";
            connectBtnVisibility = View.VISIBLE;
        } else {
            key = "off";
            sub = target != null && Boolean.FALSE.equals(systemConnected)
                    ? "请先在系统蓝牙中连接耳机"
                    : "点击连接已配对的耳机";
            connectBtnVisibility = View.VISIBLE;
        }
        String fullKey = key + "|" + sub;
        boolean changed = !fullKey.equals(lastBannerKey);
        String oldKind = null;
        if (lastBannerKey != null) {
            int sep = lastBannerKey.indexOf('|');
            oldKind = sep >= 0 ? lastBannerKey.substring(0, sep) : lastBannerKey;
        }
        boolean becameConnected = "ok".equals(key) && !"ok".equals(oldKind);
        boolean leftConnected = !"ok".equals(key) && "ok".equals(oldKind);
        if (!changed) {
            // 状态与文案都没变：只修复因布局重建导致的可见性偏差，不重设背景/文字。
            if (!channel.isConnected() && bannerCollapsed) {
                mainHandler.removeCallbacks(bannerCollapseTask);
                showBannerImmediately();
            } else if (channel.isConnected() && !bannerCollapsed
                    && banner.getVisibility() != View.VISIBLE && bannerHeightAnimator == null) {
                showBannerImmediately();
            }
            return;
        }
        lastBannerKey = fullKey;
        btnConnect.setVisibility(connectBtnVisibility);
        switch (key) {
            case "ok":
                banner.setBackgroundResource(R.drawable.bg_banner_ok);
                ivBannerIcon.setImageResource(R.drawable.ic_bluetooth);
                ivBannerIcon.setColorFilter(themeColor(R.attr.m3Primary));
                tvBannerTitle.setText("已连接");
                tvBannerSub.setText(sub);
                break;
            case "connecting":
                banner.setBackgroundResource(R.drawable.bg_banner_warn);
                ivBannerIcon.setImageResource(R.drawable.ic_bluetooth);
                ivBannerIcon.setColorFilter(themeColor(R.attr.m3Tertiary));
                tvBannerTitle.setText("正在连接…");
                tvBannerSub.setText(sub);
                break;
            case "off":
                banner.setBackgroundResource(R.drawable.bg_banner_off);
                ivBannerIcon.setImageResource(R.drawable.ic_bluetooth);
                ivBannerIcon.setColorFilter(themeColor(R.attr.m3OnSurfaceVariant));
                tvBannerTitle.setText("未连接耳机");
                tvBannerSub.setText(sub);
                break;
            case "reboot":
                banner.setBackgroundResource(R.drawable.bg_banner_warn);
                ivBannerIcon.setImageResource(R.drawable.ic_info);
                ivBannerIcon.setColorFilter(themeColor(R.attr.m3Tertiary));
                tvBannerTitle.setText("耳机重启中");
                tvBannerSub.setText(sub);
                break;
            default:
                banner.setBackgroundResource(R.drawable.bg_banner_warn);
                ivBannerIcon.setImageResource(R.drawable.ic_info);
                ivBannerIcon.setColorFilter(themeColor(R.attr.m3Tertiary));
                tvBannerTitle.setText(bannerMsg);
                tvBannerSub.setText(sub);
                break;
        }
        if ("ok".equals(key)) {
            if (becameConnected) {
                // 连接成功后先展示片刻已连接状态，再自动折叠；之后下拉可短暂展开。
                mainHandler.removeCallbacks(bannerCollapseTask);
                showBannerImmediately();
                mainHandler.postDelayed(bannerCollapseTask, 1400L);
            } else if (!bannerCollapsed && banner.getVisibility() != View.VISIBLE) {
                showBannerImmediately();
            }
        } else {
            mainHandler.removeCallbacks(bannerCollapseTask);
            if (leftConnected || bannerCollapsed || banner.getVisibility() != View.VISIBLE) {
                showBannerImmediately();
            }
        }
    }

    /** 展开状态下状态条的自然高度。 */
    private int bannerExpandedHeight() {
        if (banner == null) {
            return 0;
        }
        int width = banner.getWidth();
        if (width <= 0) {
            float density = getResources().getDisplayMetrics().density;
            width = Math.max(1, getResources().getDisplayMetrics().widthPixels
                    - Math.round(32f * density));
        }
        banner.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        return Math.max(banner.getMeasuredHeight(), 1);
    }

    private void cancelBannerAnimation() {
        if (bannerHeightAnimator != null) {
            ValueAnimator anim = bannerHeightAnimator;
            bannerHeightAnimator = null;
            anim.cancel();
        }
    }

    private void showBannerImmediately() {
        if (banner == null) {
            return;
        }
        cancelBannerAnimation();
        bannerCollapsed = false;
        ViewGroup.LayoutParams lp = banner.getLayoutParams();
        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        banner.setLayoutParams(lp);
        banner.setVisibility(View.VISIBLE);
        banner.setAlpha(1f);
    }

    private void hideBannerImmediately() {
        if (banner == null) {
            return;
        }
        cancelBannerAnimation();
        bannerCollapsed = true;
        ViewGroup.LayoutParams lp = banner.getLayoutParams();
        lp.height = 0;
        banner.setLayoutParams(lp);
        banner.setVisibility(View.GONE);
    }

    /** 折叠 / 展开已连接状态条；仅在已连接时允许折叠。 */
    private void setBannerCollapsed(boolean collapse, boolean animate) {
        if (banner == null) {
            return;
        }
        if (!collapse) {
            if (!bannerCollapsed && banner.getVisibility() == View.VISIBLE) {
                return;
            }
            if (!animate) {
                showBannerImmediately();
                return;
            }
            cancelBannerAnimation();
            bannerCollapsed = false;
            int full = bannerExpandedHeight();
            banner.setVisibility(View.VISIBLE);
            ViewGroup.LayoutParams lp = banner.getLayoutParams();
            lp.height = 0;
            banner.setLayoutParams(lp);
            ValueAnimator anim = ValueAnimator.ofInt(0, full);
            anim.setDuration(220L);
            anim.setInterpolator(new DecelerateInterpolator(2f));
            anim.addUpdateListener(a -> {
                ViewGroup.LayoutParams p = banner.getLayoutParams();
                p.height = (int) a.getAnimatedValue();
                banner.setLayoutParams(p);
            });
            anim.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (bannerHeightAnimator != animation) {
                        return;
                    }
                    bannerHeightAnimator = null;
                    ViewGroup.LayoutParams p = banner.getLayoutParams();
                    p.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    banner.setLayoutParams(p);
                    banner.setVisibility(View.VISIBLE);
                    banner.setAlpha(1f);
                }
            });
            bannerHeightAnimator = anim;
            anim.start();
            return;
        }
        if (bannerCollapsed && banner.getVisibility() == View.GONE) {
            return;
        }
        if (!animate || banner.getVisibility() != View.VISIBLE || banner.getHeight() <= 0) {
            hideBannerImmediately();
            return;
        }
        cancelBannerAnimation();
        int from = banner.getHeight();
        ValueAnimator anim = ValueAnimator.ofInt(from, 0);
        anim.setDuration(200L);
        anim.setInterpolator(new DecelerateInterpolator(2f));
        anim.addUpdateListener(a -> {
            ViewGroup.LayoutParams p = banner.getLayoutParams();
            p.height = (int) a.getAnimatedValue();
            banner.setLayoutParams(p);
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (bannerHeightAnimator != animation) {
                    return;
                }
                bannerHeightAnimator = null;
                bannerCollapsed = true;
                ViewGroup.LayoutParams p = banner.getLayoutParams();
                p.height = 0;
                banner.setLayoutParams(p);
                banner.setVisibility(View.GONE);
            }
        });
        bannerHeightAnimator = anim;
        anim.start();
    }

    /** 在设备页顶部下拉：短暂展开已连接状态条。 */
    private void revealConnectedBannerTemporarily() {
        if (!channel.isConnected() || banner == null) {
            return;
        }
        mainHandler.removeCallbacks(bannerCollapseTask);
        if (bannerCollapsed) {
            setBannerCollapsed(false, true);
        } else if (banner.getVisibility() != View.VISIBLE) {
            showBannerImmediately();
        }
        mainHandler.postDelayed(bannerCollapseTask, 2400L);
    }

    /** 连接中/已连接时手动上滑，把展开的已连接状态条推回折叠态。 */
    private void dismissConnectedBannerBySwipe() {
        if (!channel.isConnected() || banner == null) {
            return;
        }
        mainHandler.removeCallbacks(bannerCollapseTask);
        setBannerCollapsed(true, true);
    }

    /**
     * 全局观察设备页上的纵向手势（不消费事件）：
     * 顶部下拉 → 短暂展开已连接状态条；页面上滑 → 立即把状态条推回去。
     */
    private void trackBannerSwipe(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            bannerGestureHandled = false;
            bannerGestureDownY = -1f;
            if (currentPage != PAGE_MAIN || currentMainTab != TAB_DEVICE
                    || homeEditing || banner == null || tabDevice == null
                    || tabDevice.getVisibility() != View.VISIBLE) {
                return;
            }
            int[] loc = new int[2];
            tabDevice.getLocationOnScreen(loc);
            float rawY = ev.getRawY();
            if (rawY < loc[1] || rawY > loc[1] + tabDevice.getHeight()) {
                return;
            }
            bannerGestureDownX = ev.getRawX();
            bannerGestureDownY = rawY;
            bannerGestureAtTop = tabDevice.getScrollY() == 0;
            return;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            bannerGestureHandled = false;
            bannerGestureDownY = -1f;
            return;
        }
        if (action != MotionEvent.ACTION_MOVE || bannerGestureDownY < 0f
                || bannerGestureHandled || !channel.isConnected()) {
            return;
        }
        float dy = ev.getRawY() - bannerGestureDownY;
        float dx = ev.getRawX() - bannerGestureDownX;
        float threshold = 24f * getResources().getDisplayMetrics().density;
        if (Math.abs(dy) < threshold || Math.abs(dy) <= Math.abs(dx) * 1.25f) {
            return;
        }
        if (dy > 0f && bannerCollapsed && bannerGestureAtTop) {
            // 页面下拉：展开状态条
            bannerGestureHandled = true;
            revealConnectedBannerTemporarily();
        } else if (dy < 0f && !bannerCollapsed && banner.getVisibility() == View.VISIBLE) {
            // 页面上滑：把状态条推回折叠态，并与自动折叠定时器解耦
            bannerGestureHandled = true;
            dismissConnectedBannerBySwipe();
        }
    }

    // ------------------------------------------------------------ 权限

    private boolean hasBtPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return true;
        }
        for (String p : PERMS_12) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    private void requestBtPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                    .putBoolean(KEY_BT_PERM_ASKED, true).apply();
            ActivityCompat.requestPermissions(this, PERMS_12, REQ_BT_PERM);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_BT_PERM) {
            if (welcomeMode) {
                if (hasBtPermission()) {
                    refreshWelcomeDevices();
                } else {
                    renderWelcomePermissionState();
                }
                return;
            }
            if (hasBtPermission()) {
                autoConnect();
            } else {
                bannerMsg = "缺少蓝牙权限";
                updateBanner();
            }
        }
    }

    // ------------------------------------------------------------ 首次启动欢迎页

    private void initWelcomePage() {
        welcomeDeviceList = findViewById(R.id.welcome_device_list);
        welcomeStateCard = findViewById(R.id.welcome_state_card);
        ivWelcomeStateIcon = findViewById(R.id.iv_welcome_state_icon);
        tvWelcomeStateTitle = findViewById(R.id.tv_welcome_state_title);
        tvWelcomeStateDesc = findViewById(R.id.tv_welcome_state_desc);
        btnWelcomeAction = findViewById(R.id.btn_welcome_action);
        tvWelcomeDeviceCount = findViewById(R.id.tv_welcome_device_count);
        tvWelcomeFooter = findViewById(R.id.tv_welcome_footer);
        setupWelcomeIconRotation();

        View btnRefresh = findViewById(R.id.btn_welcome_refresh);
        if (btnRefresh != null) {
            btnRefresh.setOnClickListener(v -> {
                v.animate().rotationBy(360f).setDuration(360L).start();
                if (!hasBtPermission()) {
                    requestBtPermission();
                    renderWelcomePermissionState();
                } else {
                    refreshWelcomeDevices();
                }
            });
        }
        if (btnWelcomeAction != null) {
            btnWelcomeAction.setOnClickListener(v -> handleWelcomeAction());
        }

        if (!hasBtPermission()) {
            renderWelcomePermissionState();
            boolean asked = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .getBoolean(KEY_BT_PERM_ASKED, false);
            if (!asked) {
                requestBtPermission();
            }
        } else {
            refreshWelcomeDevices();
        }
    }

    private void handleWelcomeAction() {
        switch (welcomeAction) {
            case WELCOME_ACTION_REQUEST_PERMISSION:
                requestBtPermission();
                break;
            case WELCOME_ACTION_OPEN_SETTINGS:
                openWelcomeAppSettings();
                break;
            case WELCOME_ACTION_OPEN_BLUETOOTH:
                openWelcomeBluetoothSettings();
                break;
            default:
                break;
        }
    }

    private void renderWelcomePermissionState() {
        if (!welcomeMode) {
            return;
        }
        boolean asked = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_BT_PERM_ASKED, false);
        boolean canAskAgain = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || ActivityCompat.shouldShowRequestPermissionRationale(
                        this, Manifest.permission.BLUETOOTH_CONNECT);
        if (asked && !canAskAgain) {
            showWelcomeState(R.drawable.ic_settings, "蓝牙权限未开启",
                    "请在系统应用设置中允许「附近设备」权限，用于查找已配对的耳机并建立连接。",
                    "打开应用设置", WELCOME_ACTION_OPEN_SETTINGS);
        } else {
            showWelcomeState(R.drawable.ic_bluetooth, "需要蓝牙权限",
                    "用于查找已配对的耳机并建立连接，不会上传设备信息。",
                    "授予蓝牙权限", WELCOME_ACTION_REQUEST_PERMISSION);
        }
    }

    private void showWelcomeState(int iconRes, String title, String desc,
                                  String actionText, int action) {
        if (welcomeDeviceList != null) {
            welcomeDeviceList.setVisibility(View.GONE);
        }
        if (tvWelcomeDeviceCount != null) {
            tvWelcomeDeviceCount.setText("");
        }
        if (tvWelcomeFooter != null) {
            tvWelcomeFooter.setVisibility(View.GONE);
        }
        if (welcomeStateCard == null) {
            return;
        }
        welcomeStateCard.setVisibility(View.VISIBLE);
        ivWelcomeStateIcon.setImageResource(iconRes);
        tvWelcomeStateTitle.setText(title);
        tvWelcomeStateDesc.setText(desc);
        welcomeAction = action;
        if (action == WELCOME_ACTION_NONE || actionText == null || actionText.isEmpty()) {
            btnWelcomeAction.setVisibility(View.GONE);
        } else {
            btnWelcomeAction.setVisibility(View.VISIBLE);
            btnWelcomeAction.setText(actionText);
        }
    }

    @SuppressLint("MissingPermission")
    private void refreshWelcomeDevices() {
        if (!welcomeMode) {
            return;
        }
        if (!hasBtPermission()) {
            renderWelcomePermissionState();
            return;
        }
        BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null) {
            showWelcomeState(R.drawable.ic_bluetooth, "未检测到蓝牙",
                    "当前设备不支持蓝牙，无法连接耳机。", null, WELCOME_ACTION_NONE);
            return;
        }
        boolean enabled;
        try {
            enabled = adapter.isEnabled();
        } catch (SecurityException e) {
            enabled = false;
        }
        if (!enabled) {
            showWelcomeState(R.drawable.ic_bluetooth, "蓝牙未开启",
                    "打开蓝牙并连接耳机后，再回来选择你的耳机。",
                    "前往系统蓝牙", WELCOME_ACTION_OPEN_BLUETOOTH);
            return;
        }
        List<BluetoothDevice> devices;
        try {
            devices = bondedDevices();
        } catch (SecurityException e) {
            renderWelcomePermissionState();
            return;
        }
        List<BluetoothDevice> featured = new ArrayList<>();
        List<BluetoothDevice> others = new ArrayList<>();
        if (devices != null) {
            for (BluetoothDevice d : devices) {
                if (d == null) {
                    continue;
                }
                if (isX5sProName(readBluetoothDeviceName(d))) {
                    featured.add(d);
                } else {
                    others.add(d);
                }
            }
        }
        List<BluetoothDevice> ordered = new ArrayList<>(featured);
        ordered.addAll(others);
        if (ordered.isEmpty()) {
            showWelcomeState(R.drawable.ic_earbud, "还没有已配对的耳机",
                    "请先在系统蓝牙中配对并连接你的耳机，完成后回到这里选择。",
                    "前往系统蓝牙", WELCOME_ACTION_OPEN_BLUETOOTH);
            return;
        }
        renderWelcomeDeviceList(ordered);
    }

    @SuppressLint("MissingPermission")
    private String readBluetoothDeviceName(BluetoothDevice device) {
        String name = null;
        try {
            name = device.getName();
        } catch (SecurityException ignored) {
        }
        if ((name == null || name.trim().isEmpty()) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                name = device.getAlias();
            } catch (Exception ignored) {
            }
        }
        return name;
    }

    private boolean isX5sProName(String name) {
        if (name == null) {
            return false;
        }
        StringBuilder compact = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (!Character.isWhitespace(c) && c != '\u3000') {
                compact.append(c);
            }
        }
        return compact.toString().equalsIgnoreCase(X5S_PRO_DEVICE_NAME_NORMALIZED);
    }

    @SuppressLint("MissingPermission")
    private void renderWelcomeDeviceList(List<BluetoothDevice> devices) {
        welcomeStateCard.setVisibility(View.GONE);
        welcomeDeviceList.removeAllViews();
        welcomeDeviceList.setVisibility(View.VISIBLE);
        tvWelcomeDeviceCount.setText(devices.size() + " 台");
        if (tvWelcomeFooter != null) {
            tvWelcomeFooter.setVisibility(View.VISIBLE);
        }
        float density = getResources().getDisplayMetrics().density;
        for (BluetoothDevice d : devices) {
            View row = getLayoutInflater().inflate(R.layout.item_welcome_device, welcomeDeviceList, false);
            FrameLayout iconBg = row.findViewById(R.id.welcome_device_icon_bg);
            ImageView icon = row.findViewById(R.id.welcome_device_icon);
            TextView nameView = row.findViewById(R.id.tv_welcome_device_name);
            TextView subView = row.findViewById(R.id.tv_welcome_device_sub);
            ImageView arrow = row.findViewById(R.id.iv_welcome_device_arrow);

            String rawName = readBluetoothDeviceName(d);
            String name = (rawName == null || rawName.trim().isEmpty()) ? "未知设备" : rawName.trim();
            boolean featured = isX5sProName(name);
            String address = "";
            try {
                address = d.getAddress();
            } catch (Exception ignored) {
            }
            String sub = "已配对" + (address == null || address.isEmpty() ? "" : " · " + address);

            nameView.setText(name);
            subView.setText(sub);
            if (featured) {
                row.setBackgroundResource(R.drawable.bg_welcome_device_featured);
                iconBg.setBackgroundResource(R.drawable.bg_welcome_icon_featured);
                icon.setImageResource(R.drawable.ic_earbud);
                icon.setColorFilter(themeColor(R.attr.m3OnPrimary));
                nameView.setTextColor(themeColor(R.attr.m3OnPrimaryContainer));
                subView.setTextColor(themeColor(R.attr.m3OnPrimaryContainer));
                subView.setAlpha(0.76f);
                arrow.setColorFilter(themeColor(R.attr.m3OnPrimaryContainer));
            } else {
                row.setBackgroundResource(R.drawable.bg_welcome_device);
                iconBg.setBackgroundResource(R.drawable.bg_welcome_icon_normal);
                icon.setImageResource(R.drawable.ic_bluetooth);
                icon.setColorFilter(themeColor(R.attr.m3OnSecondaryContainer));
                nameView.setTextColor(themeColor(R.attr.m3OnSurface));
                subView.setTextColor(themeColor(R.attr.m3OnSurfaceVariant));
                subView.setAlpha(1f);
                arrow.setColorFilter(themeColor(R.attr.m3OnSurfaceVariant));
            }
            row.setContentDescription(name);

            row.setOnClickListener(v -> completeWelcomeWithDevice(d));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Math.round(10 * density);
            welcomeDeviceList.addView(row, lp);
        }
    }

    @SuppressLint("MissingPermission")
    private void completeWelcomeWithDevice(BluetoothDevice device) {
        if (welcomeCompleting || device == null) {
            return;
        }
        if (welcomeMismatchDialog != null && welcomeMismatchDialog.isShowing()) {
            return;
        }
        String rawName = readBluetoothDeviceName(device);
        String name = (rawName == null || rawName.trim().isEmpty()) ? "未知设备" : rawName.trim();
        if (isX5sProName(name)) {
            acceptWelcomeDevice(device);
            return;
        }
        welcomeMismatchDialog = new AlertDialog.Builder(this)
                .setTitle("这好像不是X5s Pro")
                .setMessage("确定" + name + "是你的X5s Pro吗？别担心，如果选错了可以长按主页右上角刷新按钮回来。")
                .setNegativeButton("取消", (dialog, which) -> welcomeMismatchDialog = null)
                .setPositiveButton("确定", (dialog, which) -> {
                    welcomeMismatchDialog = null;
                    acceptWelcomeDevice(device);
                })
                .setOnDismissListener(dialog -> welcomeMismatchDialog = null)
                .show();
    }

    @SuppressLint("MissingPermission")
    private void acceptWelcomeDevice(BluetoothDevice device) {
        if (welcomeCompleting || device == null) {
            return;
        }
        welcomeCompleting = true;
        String address = null;
        try {
            address = device.getAddress();
        } catch (Exception ignored) {
        }
        SharedPreferences.Editor editor = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putBoolean(KEY_ONBOARDING_DONE, true);
        if (address != null && !address.isEmpty()) {
            editor.putString(KEY_LAST_ADDRESS, address);
        }
        editor.apply();
        // 重新进入 onCreate：按已记住的设备自动连接并显示主界面
        recreate();
    }

    /** 长按主页右上角刷新按钮：回到首次启动欢迎页，重新选择耳机。 */
    private void returnToWelcome() {
        if (flashInProgress) {
            Toast.makeText(this, "刷写进行中，请等待完成或先取消", Toast.LENGTH_SHORT).show();
            return;
        }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putBoolean(KEY_ONBOARDING_DONE, false).apply();
        recreate();
    }

    private boolean isWelcomeNightMode() {
        int mode = getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return mode == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    /** 欢迎页顶部大图标：跟随应用深浅模式选择白底/黑底配色，并在两套图标间轮换渐变。 */
    private void setupWelcomeIconRotation() {
        ivWelcomeIconWhite = findViewById(R.id.iv_welcome_icon_white);
        ivWelcomeIconBlack = findViewById(R.id.iv_welcome_icon_black);
        if (ivWelcomeIconWhite == null || ivWelcomeIconBlack == null) {
            return;
        }
        boolean dark = isWelcomeNightMode();
        ivWelcomeIconWhite.setImageResource(dark
                ? R.drawable.ic_welcome_icon_white_dark
                : R.drawable.ic_welcome_icon_white_light);
        ivWelcomeIconBlack.setImageResource(dark
                ? R.drawable.ic_welcome_icon_black_dark
                : R.drawable.ic_welcome_icon_black_light);
        ivWelcomeIconWhite.setAlpha(1f);
        ivWelcomeIconBlack.setAlpha(0f);
        startWelcomeIconRotation();
    }

    private void startWelcomeIconRotation() {
        if (!welcomeMode || ivWelcomeIconWhite == null || ivWelcomeIconBlack == null) {
            return;
        }
        mainHandler.removeCallbacks(welcomeIconSwitchTask);
        mainHandler.postDelayed(welcomeIconSwitchTask, 1600L);
    }

    private void stopWelcomeIconRotation() {
        mainHandler.removeCallbacks(welcomeIconSwitchTask);
        if (welcomeIconAnimator != null) {
            welcomeIconAnimator.removeAllUpdateListeners();
            welcomeIconAnimator.removeAllListeners();
            welcomeIconAnimator.cancel();
            welcomeIconAnimator = null;
        }
    }

    private void openWelcomeBluetoothSettings() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS));
            return;
        } catch (Exception ignored) {
        }
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
        } catch (Exception e) {
            Toast.makeText(this, "无法打开系统蓝牙设置", Toast.LENGTH_SHORT).show();
        }
    }

    private void openWelcomeAppSettings() {
        try {
            Intent intent = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + getPackageName()));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开应用设置", Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------ 设备选择

    @SuppressLint("MissingPermission")
    private List<BluetoothDevice> bondedDevices() {
        List<BluetoothDevice> result = new ArrayList<>();
        BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        if (bm == null || bm.getAdapter() == null) {
            return result;
        }
        Set<BluetoothDevice> bonded = bm.getAdapter().getBondedDevices();
        if (bonded == null) {
            return result;
        }
        for (BluetoothDevice d : bonded) {
            int type = d.getType();
            int major = d.getBluetoothClass() == null ? -1 : d.getBluetoothClass().getMajorDeviceClass();
            boolean audio = major == 0x0400 /* AUDIO_VIDEO */ || type == BluetoothDevice.DEVICE_TYPE_LE
                    || type == BluetoothDevice.DEVICE_TYPE_DUAL;
            if (audio) {
                result.add(d);
            }
        }
        if (result.isEmpty()) {
            result.addAll(bonded);
        }
        return result;
    }

    @SuppressLint("MissingPermission")
    private void autoConnect() {
        // 优先连上次记住的耳机：只有首次安装（无记录）时才需要手动选择
        BluetoothDevice saved = rememberedDevice();
        if (saved != null) {
            startConnect(saved);
            return;
        }
        List<BluetoothDevice> devices = bondedDevices();
        if (devices.isEmpty()) {
            bannerMsg = "没有已配对的蓝牙设备";
            updateBanner();
            return;
        }
        if (devices.size() == 1) {
            startConnect(devices.get(0));
            return;
        }
        renderDeviceList(devices);
    }

    /** 上次成功连接的耳机；已被解配时返回 null。 */
    @SuppressLint("MissingPermission")
    private BluetoothDevice rememberedDevice() {
        String addr = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getString(KEY_LAST_ADDRESS, null);
        if (addr == null) {
            return null;
        }
        for (BluetoothDevice d : bondedDevices()) {
            if (addr.equals(d.getAddress())) {
                return d;
            }
        }
        return null;
    }

    /** 连接成功后记住耳机地址，后续自动连接/重连直接用它。 */
    @SuppressLint("MissingPermission")
    private void rememberDevice() {
        if (target == null) {
            return;
        }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putString(KEY_LAST_ADDRESS, target.getAddress()).apply();
    }

    @SuppressLint("MissingPermission")
    private void renderDeviceList(List<BluetoothDevice> devices) {
        deviceList.removeAllViews();
        deviceList.setVisibility(View.VISIBLE);
        bannerMsg = "请选择耳机的蓝牙配对条目";
        updateBanner();
        float density = getResources().getDisplayMetrics().density;
        for (BluetoothDevice d : devices) {
            Button b = new Button(this);
            b.setBackgroundResource(R.drawable.bg_chip);
            b.setTextColor(themeColor(R.attr.m3OnSurface));
            b.setAllCaps(false);
            b.setTextSize(14);
            String name = d.getName();
            b.setText((name == null ? "未知设备" : name) + "\n" + d.getAddress());
            b.setOnClickListener(v -> {
                deviceList.setVisibility(View.GONE);
                startConnect(d);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins((int) (8 * density), (int) (8 * density), (int) (8 * density), 0);
            deviceList.addView(b, lp);
        }
    }

    private void pickDevice() {
        if (homeEditing) {
            return;
        }
        if (!hasBtPermission()) {
            requestBtPermission();
            return;
        }
        // 已知是哪副耳机就直接重试，只有从未选过设备时才让用户选择
        BluetoothDevice d = target != null ? target : rememberedDevice();
        if (d != null) {
            reconnectAttempts = 0; // 手动连接视为全新一轮重试
            startConnect(d);
            return;
        }
        autoConnect();
    }

    /**
     * 检查手机系统层是否真的连着目标耳机（A2DP / HFP / GATT / LE Audio）。
     * 系统蓝牙未连接耳机时返回 false；查询接口不可用时才退回 ACL 广播状态。
     */
    @SuppressLint("MissingPermission")
    private boolean isSystemBluetoothConnected(BluetoothDevice device) {
        if (device == null || !hasBtPermission()) {
            systemConnected = false;
            return false;
        }
        BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = bm != null ? bm.getAdapter() : null;
        if (adapter == null || !adapter.isEnabled()) {
            systemConnected = false;
            return false;
        }
        // 已经通过 ACL 广播或 SPP 连接确认系统连着耳机时直接采信，避免 Profile 列表
        // 偶发为空时把已连接误判成断开（断开时 ACL_DISCONNECTED 会把该值置回 false）。
        if (Boolean.TRUE.equals(systemConnected)) {
            return true;
        }
        boolean queried = false;
        int[] profiles;
        if (Build.VERSION.SDK_INT >= 33) {
            profiles = new int[]{BluetoothProfile.A2DP, BluetoothProfile.HEADSET,
                    BluetoothProfile.GATT, BluetoothProfile.GATT_SERVER, BluetoothProfile.LE_AUDIO};
        } else {
            profiles = new int[]{BluetoothProfile.A2DP, BluetoothProfile.HEADSET,
                    BluetoothProfile.GATT, BluetoothProfile.GATT_SERVER};
        }
        try {
            String address = device.getAddress();
            for (int profile : profiles) {
                try {
                    List<BluetoothDevice> connected = bm.getConnectedDevices(profile);
                    queried = true;
                    if (connected != null) {
                        for (BluetoothDevice d : connected) {
                            if (address.equals(d.getAddress())) {
                                systemConnected = true;
                                systemConnectedAt = System.currentTimeMillis();
                                return true;
                            }
                        }
                    }
                } catch (IllegalArgumentException ignored) {
                    // 该机型没有这个 Profile，继续查下一个
                }
            }
        } catch (SecurityException ignored) {
            // 没有蓝牙权限时退回 ACL 广播状态
        }
        if (queried) {
            // 部分系统对第三方应用返回的 Profile 设备列表可能为空，
            // 退而检查音频 Profile 的整体连接状态（A2DP / HFP / LE Audio）。
            for (int profile : profiles) {
                if (profile != BluetoothProfile.A2DP && profile != BluetoothProfile.HEADSET
                        && (Build.VERSION.SDK_INT < 33 || profile != BluetoothProfile.LE_AUDIO)) {
                    continue;
                }
                try {
                    if (adapter.getProfileConnectionState(profile)
                            == BluetoothProfile.STATE_CONNECTED) {
                        systemConnected = true;
                        systemConnectedAt = System.currentTimeMillis();
                        return true;
                    }
                } catch (Exception ignored) {
                    // 该机型不支持此 Profile，继续查下一个
                }
            }
            // ACL_CONNECTED 刚触发时音频 Profile 可能晚几百毫秒才就绪，给短暂宽限期
            if (Boolean.TRUE.equals(systemConnected)
                    && System.currentTimeMillis() - systemConnectedAt < 4000L) {
                return true;
            }
            systemConnected = false;
            return false;
        }
        return Boolean.TRUE.equals(systemConnected);
    }

    /**
     * 断开后自动重连调度：只在前台、且系统蓝牙确实连着目标耳机时才重试。
     * 系统层未连接（耳机离线 / 在盒中 / 手机蓝牙未连耳机）不重连，直接显示未连接；
     * 系统层仍连接但串口可能被官方 App 占用时，按 3s/8s/15s 退避重试至多 12 次。
     */
    private void scheduleAutoReconnect(String reason) {
        mainHandler.removeCallbacks(reconnectTask);
        if (target == null) {
            bannerMsg = null;
            updateUi();
            return;
        }
        if (!isSystemBluetoothConnected(target)) {
            // 手机系统压根没连上耳机：不做任何重连，直接回到「未连接耳机」
            reconnectAttempts = 0;
            bannerMsg = null;
            updateUi();
            appendLog("系统蓝牙未连接耳机，停止重连（" + reason + "）");
            return;
        }
        if (!inForeground) {
            // 后台不重试：进程可能长期被缓存，无限建链会持续耗电
            bannerMsg = null;
            updateUi();
            return;
        }
        if (inFlashRebootWindow()) {
            // 耳机正在写 Flash/重启：不进入重试循环，只在窗口结束后补一次连接
            long until = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .getLong(KEY_FLASH_REBOOT_UNTIL, 0L);
            long delay = Math.max(1000L, until - System.currentTimeMillis()) + 2000L;
            bannerMsg = "设备重启中，稍后自动重试";
            updateUi();
            mainHandler.postDelayed(reconnectTask, delay);
            return;
        }
        int cap = RECONNECT_MAX_SYSTEM;
        if (reconnectAttempts >= cap) {
            reconnectAttempts = 0;
            bannerMsg = "自动重连失败，请确认耳机已开机";
            updateUi();
            appendLog("自动重连已达上限 " + cap + " 次，停止重试");
            return;
        }
        reconnectAttempts++;
        // 退避：前 3 次 3s，随后 8s，再往后 15s，避免长时间空转
        long delay = reconnectAttempts <= 3 ? RECONNECT_DELAY_MS
                : reconnectAttempts <= 6 ? 8000L : 15000L;
        bannerMsg = "通道繁忙，重试中 " + reconnectAttempts + "/" + cap;
        updateUi();
        appendLog("耳机断开（" + reason + "），" + (delay / 1000) + "s 后重连（第 "
                + reconnectAttempts + " 次）");
        mainHandler.postDelayed(reconnectTask, delay);
    }

    private void startConnect(BluetoothDevice device) {
        if (flashInProgress) {
            // 刷写中禁止新开连接：旧刷写线程会误把新连接当作原会话继续发 09 04
            Toast.makeText(this, "刷写进行中，请等待完成或先取消", Toast.LENGTH_SHORT).show();
            return;
        }
        if (device == null) {
            return;
        }
        // 不在这里用 Profile 查询结果拦截建链：部分 HyperOS / Android 版本对第三方应用
        // 返回空的 getConnectedDevices 列表，系统明明已连接却会误判成未连接。
        // 直接尝试 SPP，失败后由 onDisconnected → scheduleAutoReconnect 再结合系统状态决定是否重试。
        mainHandler.removeCallbacks(reconnectTask);
        target = device;
        connecting = true;
        bannerMsg = null;
        // 注意：这里不清 flashJustFinished——耳机重启窗口内手动连接失败时，
        // 仍要跳过重连循环；只有真正连上（onConnected）才算重启结束
        // 换了设备/重连后旧版本号不再可信，等 01 07 重新读；避免拿上一台设备的版本做跨代判断
        state.firmwareVersion = null;
        state.prodId = null;
        state.model = null;
        state.color = null;
        deviceList.setVisibility(View.GONE);
        updateBanner();
        registerBondReceiver(device);
        channel.connect(device);
    }

    @SuppressLint("MissingPermission")
    private void registerBondReceiver(BluetoothDevice device) {
        unregisterBondReceiver();
        bondReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                BluetoothDevice d = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (d == null || !device.getAddress().equals(d.getAddress())) {
                    return;
                }
                int bond = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1);
                appendLog("配对状态变化: " + bond);
                if (bond == BluetoothDevice.BOND_BONDED) {
                    startConnect(device);
                }
            }
        };
        IntentFilter f = new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(bondReceiver, f, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(bondReceiver, f);
        }
    }

    private void unregisterBondReceiver() {
        if (bondReceiver != null) {
            try {
                unregisterReceiver(bondReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            bondReceiver = null;
        }
    }

    /**
     * 监听系统层（ACL）耳机连接状态：串口连不上但系统仍连接时持续重试，
     * 系统断开才按有限次重试；系统刚连上而串口未连时立即触发一轮重连。
     */
    @SuppressLint("MissingPermission")
    private void registerAclReceiver() {
        unregisterAclReceiver();
        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        aclReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                BluetoothDevice d = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (d == null || target == null
                        || !target.getAddress().equals(d.getAddress())) {
                    return;
                }
                boolean connected = BluetoothDevice.ACTION_ACL_CONNECTED.equals(intent.getAction());
                systemConnected = connected;
                if (connected) {
                    systemConnectedAt = System.currentTimeMillis();
                }
                appendLog(connected ? "系统已连接耳机" : "系统已断开耳机");
                if (!connected) {
                    // 系统层已断开：取消正在等待的重连，横幅直接回到未连接
                    mainHandler.removeCallbacks(reconnectTask);
                    reconnectAttempts = 0;
                    if (!channel.isConnected() && !connecting) {
                        bannerMsg = null;
                    }
                    updateUi();
                    return;
                }
                if (inForeground && !channel.isConnected() && !connecting) {
                    // 系统刚连上而串口还没连上：稍等音频 Profile 就绪后触发一轮连接（后台不触发，省电）
                    mainHandler.removeCallbacks(reconnectTask);
                    mainHandler.postDelayed(reconnectTask, 300L);
                }
                updateUi();
            }
        };
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(aclReceiver, f, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(aclReceiver, f);
        }
    }

    private void unregisterAclReceiver() {
        if (aclReceiver != null) {
            try {
                unregisterReceiver(aclReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            aclReceiver = null;
        }
    }

    // ------------------------------------------------------------ 编解码器显示

    /**
     * 监听系统编解码器变化广播。
     *
     * <p>Android 13 起 {@code BluetoothCodecStatus} 与 {@code EXTRA_CODEC_STATUS}
     * 都是公开 API，说明系统有意把当前编解码器开放给应用读取。
     */
    private void registerCodecReceiver() {
        unregisterCodecReceiver();
        IntentFilter f = new IntentFilter(CodecStatusReader.ACTION_CODEC_CONFIG_CHANGED);
        codecReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String label = CodecStatusReader.fromIntent(intent);
                // 广播里没有可用配置（如链路重置）时一并清掉，避免标签停在旧协议上
                codecLabel = label;
                if (label != null) {
                    appendLog("[编解码] 系统切换为 " + label);
                }
                updateCodecBadge();
            }
        };
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(codecReceiver, f, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(codecReceiver, f);
            }
        } catch (Exception e) {
            codecReceiver = null;
            appendLog("注册编解码器广播失败：" + e.getMessage());
        }
    }

    private void unregisterCodecReceiver() {
        if (codecReceiver != null) {
            try {
                unregisterReceiver(codecReceiver);
            } catch (IllegalArgumentException ignored) {
            }
            codecReceiver = null;
        }
    }

    /** 主动查一次当前编解码器；隐藏 API 被拦时返回 null，等广播或退回 LDAC 状态。 */
    private void queryCodec() {
        if (!channel.isConnected() || target == null) {
            codecLabel = null;
            updateCodecBadge();
            return;
        }
        CodecStatusReader.query(this, target, label -> {
            if (label != null && channel.isConnected()) {
                codecLabel = label;
            }
            updateCodecBadge();
        });
    }

    /**
     * 刷新已连接卡片右侧的编解码器标签。
     *
     * <p>只显示系统明确告知的编解码器；拿不到就整个藏掉标签，
     * 不拿耳机侧的 LDAC 开关做近似（开关为开不等于当前链路真的跑在 LDAC 上）。
     */
    private void updateCodecBadge() {
        if (tvBannerCodec == null) {
            return;
        }
        String label = channel.isConnected() ? codecLabel : null;
        if (label == null) {
            if (lastCodecBadge != null || tvBannerCodec.getVisibility() != View.GONE) {
                lastCodecBadge = null;
                tvBannerCodec.setVisibility(View.GONE);
            }
            return;
        }
        if (label.equals(lastCodecBadge) && tvBannerCodec.getVisibility() == View.VISIBLE) {
            return;
        }
        lastCodecBadge = label;
        tvBannerCodec.setText(label);
        tvBannerCodec.setTextColor(themeColor(R.attr.m3Primary));
        tvBannerCodec.setContentDescription(label + "，点击打开系统编码设置");
        tvBannerCodec.setVisibility(View.VISIBLE);
    }

    /**
     * 点击编解码器标签：跳到系统「开发者选项」并定位到「蓝牙音频编解码器」条目。
     * 与 Shizuku 跳转无线调试相同，用 :settings:fragment_args_key 指定偏好项 key
     * 并带 NEW_TASK | CLEAR_TASK 让设置页以新任务启动，系统会自动滚动高亮该条目。
     */
    private void openCodecSettings() {
        try {
            Intent dev = new Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
            String key = resolveCodecPreferenceKey(dev);
            if (key != null) {
                dev.putExtra(":settings:fragment_args_key", key);
            }
            dev.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            appendLog("[编解码] 打开开发者选项，定位 key=" + key);
            startActivity(dev);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开开发者选项", Toast.LENGTH_SHORT).show();
        }
    }

    /** 从系统设置 APK 的开发者选项布局里找出「蓝牙音频编解码器」偏好项的真实 key。 */
    private String resolveCodecPreferenceKey(Intent devIntent) {
        String pkg = null;
        try {
            android.content.pm.ResolveInfo ri = getPackageManager()
                    .resolveActivity(devIntent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            if (ri != null && ri.activityInfo != null) {
                pkg = ri.activityInfo.packageName;
            }
        } catch (Exception ignored) {
        }
        java.util.LinkedHashSet<String> found = new java.util.LinkedHashSet<>();
        if (pkg != null) {
            try {
                android.content.res.Resources res = getPackageManager().getResourcesForApplication(pkg);
                String[] xmlNames = {"development_settings", "development_settings_audio_codec"};
                for (String name : xmlNames) {
                    int id = res.getIdentifier(name, "xml", pkg);
                    if (id == 0) {
                        continue;
                    }
                    try (android.content.res.XmlResourceParser xp = res.getXml(id)) {
                        int ev;
                        while ((ev = xp.next()) != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                            if (ev != org.xmlpull.v1.XmlPullParser.START_TAG) {
                                continue;
                            }
                            for (int i = 0; i < xp.getAttributeCount(); i++) {
                                if ("key".equals(xp.getAttributeName(i))) {
                                    String v = xp.getAttributeValue(i);
                                    if (v != null && v.contains("codec")) {
                                        found.add(v);
                                    }
                                }
                            }
                        }
                    } catch (Exception ignored) {
                    }
                }
            } catch (Exception ignored) {
            }
        }
        // 先按 AOSP 各版本已知 key 的顺序选，找不到再从扫描到的含 codec 的 key 里挑一个
        String[] official = Build.VERSION.SDK_INT >= 35
                ? new String[]{"bluetooth_audio_codec_settings_list", "bluetooth_audio_codec_settings"}
                : new String[]{"bluetooth_audio_codec_settings", "bluetooth_audio_codec_settings_list"};
        for (String k : official) {
            if (found.contains(k)) {
                return k;
            }
        }
        for (String k : found) {
            String lower = k.toLowerCase(java.util.Locale.US);
            if (lower.contains("sample") || lower.contains("bit") || lower.contains("channel")
                    || lower.contains("quality") || lower.contains("offload") || lower.contains("hd_audio")
                    || lower.contains("avrcp") || lower.contains("map") || lower.contains("disable")) {
                continue;
            }
            if (lower.contains("audio") || lower.contains("a2dp") || lower.contains("codec_type")) {
                return k;
            }
        }
        return official[0];
    }

    // ------------------------------------------------------------ 通信

    private void handleFrame(byte[] payload) {
        // 刷机命令族（09 xx）由 FirmwareFlasher 的旁路独占处理：
        // 一个包要收 400+ 个窗口/进度帧，逐帧走整页重绘会明显拖慢应答节奏
        if (payload.length > 0 && (payload[0] & 0xFF) == 0x09) {
            return;
        }
        if (flashInProgress) {
            // 刷写期间设备应只发 09 xx；其余帧一律不处理、不回 ACK，
            // 避免 2B 04 之类的回执插进 09 04 数据流打断设备时序
            appendLog("[刷机] 刷写期间忽略非 OTA 帧");
            return;
        }
        if (probe != null && payload.length > 1 && (payload[0] & 0xFF) == 0x2B) {
            probe.onFrame(payload, payload[1] & 0xFF);
        }
        StringBuilder diag = new StringBuilder();
        EarbudCommands.parseAnc(payload, state, diag);
        // 只要耳机回报的模式等于目标就结束切换指示。
        // 旧逻辑额外要求「本次帧改变了模式」，但耳机常先主动推送 2B 04 把状态更新掉，
        // 随后 2B 2A 应答里模式已等于目标 → 条件不成立，切换指示就一直卡住。
        if (pendingAnc >= 0 && state.ancMode == pendingAnc) {
            pendingAnc = -1;
            ancHintMsg = null;
            mainHandler.removeCallbacks(pendingAncTimeout);
            appendLog("降噪模式已切换");
        }
        // 耳机主动推送降噪状态（2B 04 01 02 <mode> <level>）时，按官方行为回 ACK
        if (EarbudCommands.parseSettings(payload, state, diag)) {
            appendLog("收到 ANC 上报，回 ACK");
            channel.sendRaw(EarbudCommands.ackFrame(EarbudCommands.CMD_ANC_STATE));
        }
        EarbudCommands.parseDeviceInfo(payload, state, diag);
        CommandCatalog.parseIdentity(payload, state, diag);
        CommandCatalog.parseVersionInfo(payload, state, diag);
        // 属性块：EQ / LDAC / 空间环绕声都走这里（2B 6D/6E、2B 1A/1B、2B 75/76 在本固件上无应答）
        EarbudCommands.Property prop = EarbudCommands.parseProperty(payload);
        if (prop != null && prop.value < 0) {
            // 兜底扫描在 value TLV 缺失时会给 -1（如查询帧被回显）；
            // 这种帧不能写入状态，否则会把已读到的值冲回「未读取」造成界面忽明忽暗
            diag.append("属性帧缺 value，忽略（service=").append(prop.serviceIndex)
                    .append(" prop=").append(prop.propertyIndex).append("）\n");
            prop = null;
        }
        if (prop != null) {
            if (prop.serviceIndex == EarbudCommands.EQ_SERVICE_INDEX
                    && prop.propertyIndex == EarbudCommands.EQ_PROPERTY_INDEX) {
                state.eqLevel = prop.value;
                diag.append("EQ=").append(prop.value).append(' ').append(state.eqText()).append('\n');
            } else if (prop.serviceIndex == EarbudCommands.AUDIO_SERVICE_INDEX
                    && prop.propertyIndex == EarbudCommands.LDAC_PROPERTY_INDEX) {
                state.ldacOn = prop.value;
                SuperDoubleTap.cacheLdac(this, prop.value);
                diag.append("LDAC=").append(prop.value == EarbudCommands.SWITCH_ON ? "开" : "关").append('\n');
            } else if (prop.serviceIndex == EarbudCommands.AUDIO_SERVICE_INDEX
                    && prop.propertyIndex == EarbudCommands.AUDIO3D_PROPERTY_INDEX) {
                state.audio3d = prop.value;
                diag.append("空间环绕=").append(prop.value == EarbudCommands.SWITCH_ON ? "开" : "关").append('\n');
            } else if (prop.serviceIndex == EarbudCommands.PINCH_SERVICE_INDEX) {
                applyPinch(prop.propertyIndex, prop.value);
                diag.append("轻捏 prop=").append(prop.propertyIndex)
                        .append(" value=").append(prop.value).append('\n');
            } else if (prop.serviceIndex == EarbudCommands.HOLD_SERVICE_INDEX) {
                if (prop.propertyIndex == EarbudCommands.HOLD_PROP_NORMAL) {
                    state.holdNormal = prop.value;
                }
                diag.append("捏住 prop=").append(prop.propertyIndex)
                        .append(" value=").append(prop.value).append('\n');
            } else {
                diag.append("属性 service=").append(prop.serviceIndex)
                        .append(" prop=").append(prop.propertyIndex)
                        .append(" value=").append(prop.value).append('\n');
            }
        } else if (EarbudCommands.isPropertyWriteError(payload)) {
            diag.append("属性写入回 7F（官方同样如此，设置实际生效）\n");
        }
        if (diag.length() > 0) {
            appendLog("[RX 解析] " + diag.toString().replace("\n", " | "));
        }
        requestUiUpdate();
    }

    /** 把同一轮事件循环里的多帧状态变化合并成一次整页刷新，避免连续收帧时掉帧。 */
    private void requestUiUpdate() {
        if (uiUpdatePosted) {
            return;
        }
        uiUpdatePosted = true;
        mainHandler.post(uiUpdateTask);
    }

    private void refresh() {
        if (flashInProgress) {
            // 刷机期间不插入握手/查询帧，避免打断 09 xx 时序
            return;
        }
        if (inFlashRebootWindow()) {
            // 只做提示：手动刷新/点连接一律放行，失败会走正常的重试退避
            updateBanner();
        }
        if (!channel.isConnected()) {
            BluetoothDevice d = target != null ? target : rememberedDevice();
            if (!connecting && d != null) {
                startConnect(d);
            }
            return;
        }
        appendLog("查询设备信息");
        if (!handshakeSent) {
            handshakeSent = true;
            appendLog("发送官方握手序列（01 27 / 01 3a / 01 3e / 01 07）");
            android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            byte[][] hs = EarbudCommands.handshakeFrames();
            for (int i = 0; i < hs.length; i++) {
                final byte[] f = hs[i];
                h.postDelayed(() -> {
                    if (!flashInProgress) {
                        channel.sendRaw(f);
                    }
                }, i * 250L);
            }
            h.postDelayed(() -> {
                if (flashInProgress) {
                    return;
                }
                channel.sendRaw(EarbudCommands.deviceInfoFrame());
                channel.sendRaw(EarbudCommands.identityFrame());
                sendStateQueries();
                readAllSettings(0);
            }, hs.length * 250L + 300L);
            updateUi();
            return;
        }
        channel.sendRaw(EarbudCommands.deviceInfoFrame());
        channel.sendRaw(EarbudCommands.identityFrame());
        sendStateQueries();
        readAllSettings(0);
        final BluetoothDevice batteryTarget = target;
        if (batteryTarget != null) {
            // getBatteryLevel 是 Binder 调用，放到后台线程，避免刷新时阻塞主线程
            ioExecutor.execute(() -> {
                int b = com.myx5spro.control.proto.BatteryReader.queryDeviceBattery(batteryTarget);
                if (b >= 0) {
                    mainHandler.post(() -> {
                        if (isFinishing() || isDestroyed() || !channel.isConnected()) {
                            return;
                        }
                        state.batteryLeft = b;
                        state.batteryRight = b;
                        updateUi();
                    });
                }
            });
        }
        updateUi();
    }

    /** 逐个候选子命令做「写 01 → 回读」对比，找出哪些是可写的单值开关。 */
    private void dumpSettings() {
        if (!channel.isConnected()) {
            appendLog("未连接，无法读取设置");
            return;
        }
        int[] cmds = {0x09, 0x0B, 0x0C, 0x0D, 0x10, 0x11, 0x18, 0x19, 0x25,
                0x2A, 0x39, 0x3B, 0x73, 0x74, 0x76, 0x77, 0x79};
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        for (int i = 0; i < cmds.length; i++) {
            final int c = cmds[i];
            h.postDelayed(() -> {
                appendLog("== 查询 2B " + String.format("%02X", c) + " ==");
                channel.sendRaw(EarbudCommands.subCmdQueryFrame(c));
            }, i * 600L);
        }
    }

    /**
     * 设置降噪等级（智能/轻度/中度/深度），并自动切到「降噪」模式。
     *
     * <p>官方专用命令 {@code 2B 08 01 01 <level>}（反编译 setAncLevel）；
     * 备选老路径 {@code 2B 04 01 02 01 <level>}。
     */
    private void setAncLevel(int level) {
        if (homeEditing) {
            return;
        }
        if (!channel.isConnected()) {
            appendLog("未连接，无法设置降噪等级");
            return;
        }
        appendLog("设置降噪等级: " + level + "（2B 08）");
        pendingAnc = EarbudCommands.ANC_ON;
        mainHandler.removeCallbacks(pendingAncTimeout);
        mainHandler.postDelayed(pendingAncTimeout, 2500);
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        channel.sendRaw(EarbudCommands.ancLevelSetFrame(level));
        h.postDelayed(() -> channel.sendRaw(EarbudCommands.setAncFrame(EarbudCommands.ANC_ON, level)), 400);
        h.postDelayed(() -> channel.sendRaw(EarbudCommands.ancQueryFrame()), 900);
    }

    // ------------------------------------------------------------ EQ / LDAC / 空间音频 / 快捷操作

    private void setEq(int v) {
        if (homeEditing) {
            return;
        }
        if (!channel.isConnected()) {
            appendLog("未连接，无法设置 EQ");
            return;
        }
        appendLog("设置 EQ: " + v + "（01 39 属性块 service=3 prop=5）");
        channel.sendRaw(EarbudCommands.eqSetFrame(v));
        // 本固件写完属性后不再应答 01 3A 回读，先按写入值同步；若固件补发回读会覆盖
        state.eqLevel = v;
        updateUi();
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                () -> channel.sendRaw(EarbudCommands.eqQueryFrame()), 500);
    }

    /** LDAC 切换二次确认：切换会让耳机重启蓝牙，并自动关闭空间音频（与官方一致）。 */
    private void confirmLdac(boolean on) {
        if (homeEditing) {
            return;
        }
        if (!channel.isConnected()) {
            appendLog("未连接，无法设置 LDAC");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(on ? "开启 LDAC？" : "关闭 LDAC？")
                .setMessage("切换 LDAC 会让耳机短暂重启，是否继续？"
                        + "注:空间音频和双设备连接无法和LDAC同时生效。")
                .setPositiveButton("继续", (d, w) -> setLdac(on))
                .setNegativeButton("取消", null)
                .show();
    }

    private void setLdac(boolean on) {
        if (homeEditing) {
            return;
        }
        if (!channel.isConnected()) {
            appendLog("未连接，无法设置 LDAC");
            return;
        }
        appendLog("设置 LDAC: " + (on ? "开" : "关"));
        // 切换会让耳机重启并打断播放：此刻记录是否在播放，重连成功后按设置恢复
        if (autoResumePlayback && isMusicPlaying()) {
            resumePlaybackPending = true;
            appendLog("检测到正在播放，重连后将自动恢复播放");
        }
        channel.sendRaw(EarbudCommands.ldacSetFrame(on));
        state.ldacOn = on ? EarbudCommands.SWITCH_ON : EarbudCommands.SWITCH_OFF;
        SuperDoubleTap.cacheLdac(this, state.ldacOn);
        if (on) {
            // 耳机侧开 LDAC 会自动关掉空间音频，界面同步，避免显示过期状态
            state.audio3d = EarbudCommands.SWITCH_OFF;
        }
        updateUi();
        // LDAC 开关变化会改变实际编解码器：先按耳机侧状态更新标签，重连后再由系统值校准
        codecLabel = null;
        updateCodecBadge();
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                () -> channel.sendRaw(EarbudCommands.ldacQueryFrame()), 500);
    }

    private void setAudio3d(boolean on) {
        if (homeEditing) {
            return;
        }
        if (!channel.isConnected()) {
            appendLog("未连接，无法设置空间环绕声");
            return;
        }
        appendLog("设置空间环绕声: " + (on ? "开" : "关"));
        channel.sendRaw(EarbudCommands.audio3dSetFrame(on));
        state.audio3d = on ? EarbudCommands.SWITCH_ON : EarbudCommands.SWITCH_OFF;
        updateUi();
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                () -> channel.sendRaw(EarbudCommands.audio3dQueryFrame()), 500);
    }

    /** 当前是否有音乐在播放（用于判断切换 LDAC 前是否处于播放状态）。 */
    private boolean isMusicPlaying() {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        return am != null && am.isMusicActive();
    }

    /**
     * 重连完成后恢复播放：向当前活跃的媒体会话发送「播放」媒体键。
     *
     * <p>{@code KEYCODE_MEDIA_PLAY} 是纯播放键（非切换），已在播放时发送无副作用；
     * 若播放器在耳机重启期间自行释放了媒体会话，则可能无响应（平台限制）。
     */
    private void resumePlayback() {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am == null) {
            return;
        }
        try {
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY));
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY));
            appendLog("重连完成，已发送播放键");
        } catch (RuntimeException e) {
            appendLog("发送播放键失败: " + e.getMessage());
        }
    }

    /** 设置页「重连后自动恢复播放」开关文案。 */
    private void renderAutoResume() {
        if (tvAutoResumeState == null) {
            return;
        }
        tvAutoResumeState.setText(autoResumePlayback ? "已开启" : "已关闭");
        tvAutoResumeState.setSelected(autoResumePlayback);
        if (swAutoResume != null) {
            swAutoResume.setChecked(autoResumePlayback);
        }
    }

    // ------------------------------------------------------------ 桌面长按快捷菜单

    /** 设置页「桌面长按快捷菜单」开关文案。 */
    private void renderShortcuts() {
        if (tvShortcutsState == null) {
            return;
        }
        tvShortcutsState.setText(shortcutsEnabled ? "已开启" : "已关闭");
        tvShortcutsState.setSelected(shortcutsEnabled);
        if (swShortcuts != null) {
            swShortcuts.setChecked(shortcutsEnabled);
        }
        if (!shortcutsEnabled && tvShortcutsHint != null) {
            setTextIfChanged(tvShortcutsHint, "");
            tvShortcutsHint.setVisibility(View.GONE);
        }
    }

    /** 设置页开关下方的状态提示：直接把发布结果告诉用户，便于判断桌面为何没有菜单。 */
    private void setShortcutsHint(String text) {
        if (tvShortcutsHint == null) {
            return;
        }
        if (text == null || text.isEmpty()) {
            setTextIfChanged(tvShortcutsHint, "");
            tvShortcutsHint.setVisibility(View.GONE);
        } else {
            setTextIfChanged(tvShortcutsHint, text);
            tvShortcutsHint.setVisibility(View.VISIBLE);
        }
    }

    /** 设置页开关：保存偏好并立即启用/停用桌面长按快捷菜单。 */
    private void setShortcutsEnabled(boolean enabled) {
        shortcutsEnabled = enabled;
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putBoolean(KEY_SHORTCUTS_ENABLED, enabled).apply();
        applyShortcutState();
        renderShortcuts();
        appendLog("桌面长按快捷菜单: " + (enabled ? "开" : "关"));
        Toast.makeText(this, enabled ? "长按桌面图标可快速切换降噪" : "已关闭长按快捷菜单",
                Toast.LENGTH_SHORT).show();
    }

    /**
     * 按偏好同步桌面长按快捷菜单。
     *
     * <p>改用<b>动态快捷方式</b>：静态 shortcuts 声明在 {@code activity-alias} 上时，
     * 系统的快捷方式服务不会为别名索引这些条目，桌面（尤其是荣耀/小米等国产桌面）
     * 长按图标自然什么也拿不到。动态快捷方式在运行时发布，并显式用
     * {@link ShortcutInfo.Builder#setActivity(ComponentName)} 绑定到<b>当前启用的图标别名</b>，
     * 桌面查询的就是这个组件，因此可以正常弹出。
     */
    private void applyShortcutState() {
        ShortcutManager sm = getSystemService(ShortcutManager.class);
        if (sm == null) {
            return;
        }
        try {
            if (!shortcutsEnabled) {
                sm.removeAllDynamicShortcuts();
                appendLog("桌面长按快捷菜单: 已移除");
                return;
            }
            ComponentName activity = enabledLauncherComponent();
            List<ShortcutInfo> shortcuts = buildShortcuts(activity);
            if (shortcuts.isEmpty()) {
                return;
            }
            if (sm.getMaxShortcutCountPerActivity() <= 0) {
                appendLog("当前系统不支持应用快捷方式（上限 0），长按菜单不可用");
                setShortcutsHint("当前系统不支持桌面快捷菜单");
                return;
            }
            // setDynamicShortcuts 会整体替换本应用的动态快捷方式，无需先删再建
            if (activity != null) {
                try {
                    sm.setDynamicShortcuts(shortcuts);
                    shortcutsBoundToAlias = true;
                } catch (IllegalArgumentException e) {
                    // 个别系统不接受把动态快捷方式挂到别名上，退回包级发布（由系统选定入口）
                    appendLog("别名挂载失败（" + e.getMessage() + "），改为包级发布");
                    sm.setDynamicShortcuts(buildShortcuts(null));
                    shortcutsBoundToAlias = false;
                }
            } else {
                sm.setDynamicShortcuts(shortcuts);
                shortcutsBoundToAlias = false;
            }
            setShortcutsHint("");
            appendLog("长按菜单已发布 " + shortcuts.size() + " 项到 "
                    + (activity == null ? "包级" : activity.getClassName())
                    + "（系统上限 " + sm.getMaxShortcutCountPerActivity() + "）");
        } catch (RuntimeException e) {
            appendLog("发布长按菜单失败: " + e.getMessage());
            setShortcutsHint("桌面快捷菜单发布失败");
        }
    }

    /**
     * 回到前台时自愈：已开启但动态快捷方式缺失 / 数量不对 / 绑定到了旧图标别名，就重新发布。
     * 只做检查，不每次都重发，避免桌面长按菜单闪动。
     */
    private void ensureShortcutsPublishedAsync() {
        if (!shortcutsEnabled) {
            return;
        }
        final Context app = getApplicationContext();
        final boolean bound = shortcutsBoundToAlias;
        ioExecutor.execute(() -> {
            boolean needPublish = false;
            String error = null;
            try {
                ShortcutManager sm = app.getSystemService(ShortcutManager.class);
                if (sm != null) {
                    List<ShortcutInfo> current = sm.getDynamicShortcuts();
                    ComponentName expected = bound ? enabledLauncherComponent(app) : null;
                    boolean ok = current.size() == 3;
                    if (ok && expected != null) {
                        for (ShortcutInfo info : current) {
                            if (!expected.equals(info.getActivity())) {
                                ok = false;
                                break;
                            }
                        }
                    }
                    needPublish = !ok;
                }
            } catch (RuntimeException e) {
                error = e.getMessage();
            }
            final boolean publish = needPublish;
            final String err = error;
            mainHandler.post(() -> {
                if (!inForeground || isFinishing() || isDestroyed()) {
                    return;
                }
                if (err != null) {
                    appendLog("检查长按菜单状态失败: " + err);
                } else if (publish) {
                    appendLog("检测到长按菜单缺失或绑定过期，重新发布");
                    applyShortcutState();
                }
            });
        });
    }

    /** 当前启用的桌面图标别名组件（长按菜单挂载到它上面）。 */
    private ComponentName enabledLauncherComponent() {
        return enabledLauncherComponent(this);
    }

    private static ComponentName enabledLauncherComponent(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        for (int i = 0; i < ICON_ALIASES.length; i++) {
            int state = pm.getComponentEnabledSetting(new ComponentName(ctx, ICON_ALIASES[i]));
            boolean enabled = state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    || (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                    && i == ICON_DEFAULT_INDEX);
            if (enabled) {
                return new ComponentName(ctx, ICON_ALIASES[i]);
            }
        }
        return null;
    }

    /** 构造降噪 / 通透 / 关闭三个动态快捷方式；activity 为空时按包级发布。 */
    private List<ShortcutInfo> buildShortcuts(ComponentName activity) {
        String[] shortIds = {"anc_on", "anc_trans", "anc_off"};
        int[] modes = {EarbudCommands.ANC_ON, EarbudCommands.ANC_TRANSPARENCY,
                EarbudCommands.ANC_OFF};
        int[] shortLabels = {R.string.shortcut_anc_on_short, R.string.shortcut_anc_trans_short,
                R.string.shortcut_anc_off_short};
        int[] longLabels = {R.string.shortcut_anc_on_long, R.string.shortcut_anc_trans_long,
                R.string.shortcut_anc_off_long};
        int[] icons = {R.drawable.ic_shortcut_anc_on, R.drawable.ic_shortcut_anc_trans,
                R.drawable.ic_shortcut_anc_off};
        List<ShortcutInfo> list = new ArrayList<>();
        for (int i = 0; i < shortIds.length; i++) {
            Intent intent = new Intent(this, MainActivity.class);
            intent.setAction(ACTION_SET_ANC);
            intent.putExtra(EXTRA_ANC_MODE, String.valueOf(modes[i]));
            ShortcutInfo.Builder builder = new ShortcutInfo.Builder(this, shortIds[i])
                    .setShortLabel(getString(shortLabels[i]))
                    .setLongLabel(getString(longLabels[i]))
                    .setIcon(Icon.createWithResource(this, icons[i]))
                    .setIntent(intent)
                    .setRank(i);
            if (activity != null) {
                builder.setActivity(activity);
            }
            list.add(builder.build());
        }
        return list;
    }

    /**
     * 处理桌面长按快捷菜单的 Intent：已连接直接下发；未连接则记下目标，
     * 等连接握手完成后自动下发（见 onConnected）。处理后清掉 action，
     * 避免界面重建（如切换深色模式）时重复触发。
     */
    private void handleShortcutIntent(Intent intent) {
        if (intent == null || !ACTION_SET_ANC.equals(intent.getAction())) {
            return;
        }
        if (flashInProgress) {
            // 刷写期间任何 2B 命令都可能插进 09 04 数据流，直接忽略
            appendLog("[刷机] 刷写期间忽略桌面快捷菜单请求");
            return;
        }
        int mode;
        try {
            mode = Integer.parseInt(intent.getStringExtra(EXTRA_ANC_MODE));
        } catch (RuntimeException e) {
            return;
        }
        if (mode < EarbudCommands.ANC_OFF || mode > EarbudCommands.ANC_TRANSPARENCY) {
            return;
        }
        intent.setAction(Intent.ACTION_MAIN);
        String name = ancModeName(mode);
        appendLog("桌面快捷菜单请求切换为" + name);
        if (channel.isConnected()) {
            setAnc(mode);
            Toast.makeText(this, "正在切换为" + name, Toast.LENGTH_SHORT).show();
        } else {
            shortcutPendingAnc = mode;
            Toast.makeText(this, "连接耳机后切换为" + name, Toast.LENGTH_SHORT).show();
        }
    }

    /** 降噪模式的展示名（快捷菜单提示用）。 */
    private static String ancModeName(int mode) {
        switch (mode) {
            case EarbudCommands.ANC_ON:
                return "降噪";
            case EarbudCommands.ANC_TRANSPARENCY:
                return "通透";
            default:
                return "关闭";
        }
    }

    /** 设置外观主题：保存偏好并立即生效（界面会自动重建）。 */
    private void setThemeMode(int mode) {
        if (mode == themeMode) {
            return;
        }
        themeMode = mode;
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putInt(KEY_THEME_MODE, mode).apply();
        applyNightMode(mode);
        renderThemeMode();
        appendLog("深色模式: "
                + (mode == THEME_LIGHT ? "亮色" : mode == THEME_DARK ? "暗色" : "跟随系统"));
    }

    /** 把主题偏好映射到 AppCompat 的夜间模式。 */
    private static void applyNightMode(int mode) {
        if (mode == THEME_LIGHT) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
        } else if (mode == THEME_DARK) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        } else {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        }
    }

    /** 外观主题设置行的当前值文案。 */
    private void renderThemeMode() {
        if (tvThemeModeState == null) {
            return;
        }
        String text = themeMode == THEME_LIGHT ? "亮色"
                : themeMode == THEME_DARK ? "暗色" : "跟随系统";
        tvThemeModeState.setText(text);
        tvThemeModeState.setSelected(themeMode != THEME_SYSTEM);
    }

    /** 设置配色：松石绿（默认）/ 经典紫 / 跟随系统取色（需重建界面应用对应 Overlay）。 */
    private void setColorMode(int mode) {
        if (mode == COLOR_DYNAMIC && Build.VERSION.SDK_INT < 31) {
            Toast.makeText(this, "跟随系统取色需要 Android 12 及以上", Toast.LENGTH_SHORT).show();
            return;
        }
        if (mode != COLOR_TURQUOISE && mode != COLOR_PURPLE && mode != COLOR_DYNAMIC) {
            return;
        }
        if (mode == colorMode) {
            return;
        }
        colorMode = mode;
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putInt(KEY_COLOR_MODE, mode)
                .putBoolean(KEY_DYNAMIC_COLOR, mode == COLOR_DYNAMIC)
                .apply();
        appendLog("配色: " + colorModeName(mode));
        renderColorMode();
        recreate();
    }

    /** 配色方案的显示名称。 */
    private String colorModeName(int mode) {
        if (mode == COLOR_PURPLE) {
            return "经典紫";
        }
        if (mode == COLOR_DYNAMIC) {
            return "跟随系统取色";
        }
        return "松石绿";
    }

    /** 颜色设置行的当前值文案。 */
    private void renderColorMode() {
        if (tvColorModeState == null) {
            return;
        }
        tvColorModeState.setText(colorModeName(colorMode));
        tvColorModeState.setSelected(colorMode != COLOR_TURQUOISE);
    }

    /** 解析当前主题（含动态色 Overlay）下的语义颜色属性。 */
    private int themeColor(int attr) {
        TypedValue tv = new TypedValue();
        if (!getTheme().resolveAttribute(attr, tv, true)) {
            return Color.GRAY;
        }
        if (tv.resourceId != 0) {
            return ContextCompat.getColor(this, tv.resourceId);
        }
        return tv.data;
    }

    /** 兼容旧版只有白色 / 黑色两种图标时保存的偏好值。 */
    private String normalizeIconStyle(String style) {
        if ("white".equals(style)) {
            return ICON_WHITE_LIGHT;
        }
        if ("black".equals(style)) {
            return ICON_BLACK_LIGHT;
        }
        for (String item : ICON_STYLES) {
            if (item.equals(style)) {
                return item;
            }
        }
        return ICON_WHITE_LIGHT;
    }

    private int iconStyleIndex(String style) {
        for (int i = 0; i < ICON_STYLES.length; i++) {
            if (ICON_STYLES[i].equals(style)) {
                return i;
            }
        }
        return ICON_DEFAULT_INDEX;
    }

    /** 设置页图标选项的选中态。 */
    private void renderIconStyle() {
        if (iconRows == null) {
            return;
        }
        for (int i = 0; i < ICON_STYLES.length; i++) {
            boolean selected = ICON_STYLES[i].equals(iconStyle);
            iconRows[i].setSelected(selected);
            iconLabels[i].setTextColor(themeColor(selected
                    ? R.attr.m3Primary : R.attr.m3OnSurfaceVariant));
        }
    }

    /** 升级后 / 偏好与别名状态不一致时，按设置同步一次桌面图标。 */
    private void syncIconAliasIfNeeded() {
        PackageManager pm = getPackageManager();
        int target = iconStyleIndex(iconStyle);
        for (int i = 0; i < ICON_STYLES.length; i++) {
            int state = pm.getComponentEnabledSetting(new ComponentName(this, ICON_ALIASES[i]));
            boolean enabled = state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    || (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                    && i == ICON_DEFAULT_INDEX);
            if (enabled != (i == target)) {
                setAliasEnabled(pm, ICON_ALIASES[target], true);
                for (int j = 0; j < ICON_ALIASES.length; j++) {
                    if (j != target) {
                        setAliasEnabled(pm, ICON_ALIASES[j], false);
                    }
                }
                return;
            }
        }
    }

    /** 切换桌面图标：先启用目标别名，再停用其余别名，避免桌面出现无图标空档。 */
    private void applyIconStyle(String style) {
        style = normalizeIconStyle(style);
        if (style.equals(iconStyle)) {
            return;
        }
        iconStyle = style;
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putString(KEY_ICON_STYLE, style).apply();
        renderIconStyle();

        int target = iconStyleIndex(style);
        PackageManager pm = getPackageManager();
        setAliasEnabled(pm, ICON_ALIASES[target], true);
        for (int i = 0; i < ICON_ALIASES.length; i++) {
            if (i != target) {
                setAliasEnabled(pm, ICON_ALIASES[i], false);
            }
        }
        // 别名切换后新入口的静态快捷方式恢复默认启用，按偏好重新对齐
        applyShortcutState();
        Toast.makeText(this, "已切换为" + ICON_NAMES[target] + "图标",
                Toast.LENGTH_SHORT).show();
        appendLog("应用图标已切换为" + ICON_NAMES[target]);
    }

    private void setAliasEnabled(PackageManager pm, String alias, boolean enabled) {
        pm.setComponentEnabledSetting(new ComponentName(this, alias),
                enabled ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP);
    }

    /** 把 service=4 的应答写入状态。 */
    private void applyPinch(int propertyIndex, int value) {
        switch (propertyIndex) {
            case EarbudCommands.PINCH_PROP_TWICE_LEFT:
                state.pinchTwiceL = value;
                break;
            case EarbudCommands.PINCH_PROP_TWICE_RIGHT:
                state.pinchTwiceR = value;
                break;
            case EarbudCommands.PINCH_PROP_THREE_LEFT:
                state.pinchThreeL = value;
                break;
            case EarbudCommands.PINCH_PROP_THREE_RIGHT:
                state.pinchThreeR = value;
                break;
            default:
                break;
        }
    }

    /** 写一条属性，600ms 后回读同一属性确认。 */
    private void setProperty(String what, byte[] setFrame, byte[] queryFrame) {
        if (!channel.isConnected()) {
            appendLog("未连接，无法设置" + what);
            return;
        }
        appendLog("设置" + what);
        channel.sendRaw(setFrame);
        new android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(() -> channel.sendRaw(queryFrame), 600);
    }

    private void setPinchTwice(boolean left, int value) {
        int prop = left ? EarbudCommands.PINCH_PROP_TWICE_LEFT : EarbudCommands.PINCH_PROP_TWICE_RIGHT;
        if (left) {
            state.pinchTwiceL = value;
        } else {
            state.pinchTwiceR = value;
        }
        updateUi();
        setProperty("轻捏两下（" + (left ? "左" : "右") + "）=" + EarbudState.pinchTwiceText(value),
                EarbudCommands.pinchSetFrame(prop, value), EarbudCommands.pinchQueryFrame(prop));
    }

    private void setPinchThree(boolean left, int value) {
        int prop = left ? EarbudCommands.PINCH_PROP_THREE_LEFT : EarbudCommands.PINCH_PROP_THREE_RIGHT;
        if (left) {
            state.pinchThreeL = value;
        } else {
            state.pinchThreeR = value;
        }
        updateUi();
        setProperty("轻捏三下（" + (left ? "左" : "右") + "）=" + EarbudState.pinchThreeText(value),
                EarbudCommands.pinchSetFrame(prop, value), EarbudCommands.pinchQueryFrame(prop));
    }

    private void setHoldNormal(int value) {
        state.holdNormal = value;
        updateUi();
        setProperty("捏住2秒=" + EarbudState.holdText(value),
                EarbudCommands.holdSetFrame(EarbudCommands.HOLD_PROP_NORMAL, value),
                EarbudCommands.holdQueryFrame(EarbudCommands.HOLD_PROP_NORMAL));
    }

    /**
     * 设置「捏住 = 噪声控制」时的轮换模式。
     *
     * <p>真机实测：只有左耳的写入生效，且写入后左右耳会同步成同一模式（与官方 APP 一致），
     * 因此界面只保留一个按钮，写入时左右两个字段都发同一个值。
     *
     * <p>只发写帧即可。耳机回 {@code 2B 18 03 01 00} 是 ACK（tag3=状态 0=成功）；
     * 手机不能发这条帧，否则写入被打回默认值（回读恒 2、行为不变）。
     * 官方写后约 0.7s 回读即得新值，这里 800ms 后自动回读。
     */
    private void setHoldCycle(int value) {
        if (!channel.isConnected()) {
            appendLog("未连接，无法设置捏住轮换模式");
            return;
        }
        appendLog("设置捏住轮换=" + EarbudState.holdCycleText(value));
        channel.sendRaw(EarbudCommands.holdCycleSetFrame(value, value));
        state.holdCycleL = value;
        state.holdCycleR = value;
        updateUi();
        new android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(() -> channel.sendRaw(EarbudCommands.holdCycleQueryFrame()), 800);
    }

    /** 读取官方全部设置项（EQ/LDAC/空间音频/轻捏/捏住）。delayMs 用于连接后排队，避免与握手撞车。 */
    private void readAllSettings(long delayMs) {
        if (!channel.isConnected()) {
            appendLog("未连接，无法读取设置");
            return;
        }
        if (flashInProgress) {
            // 刷写期间绝不插入 2B 查询帧
            return;
        }
        // 隐藏的组件不再读取对应设置
        List<byte[]> queries = new ArrayList<>();
        if (!hiddenComponents.contains(COMP_SOUND)) {
            queries.add(EarbudCommands.eqQueryFrame());
            queries.add(EarbudCommands.ldacQueryFrame());
            queries.add(EarbudCommands.audio3dQueryFrame());
        }
        if (!hiddenComponents.contains(COMP_GRIP)) {
            queries.add(EarbudCommands.pinchQueryFrame(EarbudCommands.PINCH_PROP_TWICE_LEFT));
            queries.add(EarbudCommands.pinchQueryFrame(EarbudCommands.PINCH_PROP_TWICE_RIGHT));
            queries.add(EarbudCommands.pinchQueryFrame(EarbudCommands.PINCH_PROP_THREE_LEFT));
            queries.add(EarbudCommands.pinchQueryFrame(EarbudCommands.PINCH_PROP_THREE_RIGHT));
            queries.add(EarbudCommands.holdQueryFrame(EarbudCommands.HOLD_PROP_NORMAL));
            queries.add(EarbudCommands.holdCycleQueryFrame());
        }
        if (queries.isEmpty()) {
            appendLog("首页设置类组件均已隐藏，跳过读取设置");
            return;
        }
        appendLog("== 读取全部设置 ==" + (hiddenComponents.isEmpty() ? "" : "（跳过已隐藏组件）"));
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        for (int i = 0; i < queries.size(); i++) {
            final byte[] f = queries.get(i);
            h.postDelayed(() -> {
                if (!flashInProgress) {
                    channel.sendRaw(f);
                }
            }, delayMs + i * 350L);
        }
    }

    /** 连接/刷新时立即发出的两类状态查询；对应组件被隐藏时不再发送。 */
    private void sendStateQueries() {
        if (!hiddenComponents.contains(COMP_ANC)) {
            channel.sendRaw(EarbudCommands.ancQueryFrame());
        }
        if (!hiddenComponents.contains(COMP_GRIP)) {
            channel.sendRaw(EarbudCommands.holdCycleQueryFrame());
        }
    }

    private void readAllSettings() {
        readAllSettings(0);
    }

    private void setAnc(int mode) {
        if (homeEditing) {
            return;
        }
        if (!channel.isConnected()) {
            appendLog("未连接，无法设置降噪");
            return;
        }
        appendLog("设置降噪模式: " + mode);
        pendingAnc = mode;
        ancHintMsg = null;
        mainHandler.removeCallbacks(pendingAncTimeout);
        mainHandler.postDelayed(pendingAncTimeout, 2500);
        // 与官方一致：写 2B 04 → 回读 2B 2A
        channel.sendRaw(EarbudCommands.setAncFrame(mode));
        mainHandler.postDelayed(() -> {
            if (!flashInProgress) {
                channel.sendRaw(EarbudCommands.ancQueryFrame());
            }
        }, 500);
        updateUi();
    }

    private void sendRawPayload() {
        if (!channel.isConnected()) {
            appendLog("未连接，无法发送");
            return;
        }
        String text = etRaw.getText().toString().replaceAll("[^0-9A-Fa-f]", "");
        if (text.length() < 2 || text.length() % 2 != 0) {
            appendLog("十六进制格式无效: " + text);
            return;
        }
        byte[] payload = new byte[text.length() / 2];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) Integer.parseInt(text.substring(i * 2, i * 2 + 2), 16);
        }
        etRaw.clearFocus();
        channel.sendRaw(MbbProtocol.frame(payload));
    }

    private void startProbe() {
        if (!channel.isConnected()) {
            appendLog("未连接，无法探测");
            return;
        }
        int from;
        int to;
        long interval;
        try {
            from = Integer.parseInt(etProbeFrom.getText().toString().trim(), 16);
            to = Integer.parseInt(etProbeTo.getText().toString().trim(), 16);
            interval = Long.parseLong(etProbeInterval.getText().toString().trim());
        } catch (NumberFormatException e) {
            appendLog("探测参数无效");
            return;
        }
        etProbeFrom.clearFocus();
        etProbeTo.clearFocus();
        etProbeInterval.clearFocus();
        if (probe != null) {
            probe.stop();
        }
        probe = new CommandProbe(channel);
        tvProbe.setText("");
        appendLog("开始子命令探测 1.." + Integer.toHexString(to));
        probe.scan(from, to, interval, new CommandProbe.Callback() {
            @Override
            public void onProgress(int sent, int total, int subCmd, boolean answered) {
                tvProbe.setText("进度 " + sent + "/" + total
                        + "  当前 2B " + String.format("%02X", subCmd)
                        + (answered ? "  有应答" : ""));
            }

            @Override
            public void onDone(String report) {
                tvProbe.setText(report);
                appendLog(report);
            }
        });
    }

    private void startProbe(int from, int to) {
        etProbeFrom.setText(String.format("%02X", from));
        etProbeTo.setText(String.format("%02X", to));
        startProbe();
    }

    // ------------------------------------------------------------ 选项弹窗

    /** 通用单选弹窗：names/values 等长，选中后回调 wire 值。 */
    private void showChoice(String title, CharSequence[] names, int[] values, int current,
                            IntConsumer onPick) {
        int checked = -1;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) {
                checked = i;
                break;
            }
        }
        final int checkedIndex = checked;
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        float density = getResources().getDisplayMetrics().density;
        int padH = (int) (24 * density);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(themeColor(R.attr.m3SurfaceContainerLow));
        float corner = 28 * density;
        bg.setCornerRadii(new float[]{corner, corner, corner, corner, 0, 0, 0, 0});
        root.setBackground(bg);
        root.setPadding(padH, (int) (12 * density), padH, (int) (20 * density));

        View handle = new View(this);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setColor(themeColor(R.attr.m3OutlineVariant));
        handleBg.setCornerRadius(2 * density);
        handle.setBackground(handleBg);
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(
                (int) (32 * density), (int) (4 * density));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        handleLp.bottomMargin = (int) (14 * density);
        root.addView(handle, handleLp);

        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextColor(themeColor(R.attr.m3OnSurface));
        titleView.setTextSize(20);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleView.setPadding(0, 0, 0, (int) (8 * density));
        root.addView(titleView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        for (int i = 0; i < names.length; i++) {
            final int index = i;
            boolean selected = i == checkedIndex;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight((int) (56 * density));
            row.setPadding(0, (int) (12 * density), 0, (int) (12 * density));
            row.setBackgroundResource(R.drawable.bg_m3_row_ripple);
            row.setClickable(true);
            row.setFocusable(true);

            TextView radio = new TextView(this);
            radio.setText(selected ? "●" : "○");
            radio.setTextSize(17);
            radio.setTextColor(themeColor(selected
                    ? R.attr.m3Primary : R.attr.m3OnSurfaceVariant));
            radio.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(radio, new LinearLayout.LayoutParams(
                    (int) (32 * density), ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView name = new TextView(this);
            name.setText(names[i]);
            name.setTextSize(16);
            name.setTextColor(themeColor(R.attr.m3OnSurface));
            name.setSingleLine(false);
            row.addView(name, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (selected) {
                TextView check = new TextView(this);
                check.setText("✓");
                check.setTextSize(17);
                check.setTextColor(themeColor(R.attr.m3Primary));
                row.addView(check, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }

            row.setOnClickListener(v -> {
                dialog.dismiss();
                onPick.accept(values[index]);
            });
            root.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        TextView cancel = new TextView(this);
        cancel.setText("取消");
        cancel.setTextSize(14);
        cancel.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        cancel.setTextColor(themeColor(R.attr.m3Primary));
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding((int) (16 * density), (int) (10 * density),
                (int) (16 * density), (int) (10 * density));
        cancel.setBackgroundResource(R.drawable.bg_icon_button);
        cancel.setClickable(true);
        cancel.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                (int) (88 * density), ViewGroup.LayoutParams.WRAP_CONTENT);
        cancelLp.gravity = Gravity.END;
        cancelLp.topMargin = (int) (8 * density);
        root.addView(cancel, cancelLp);

        dialog.setContentView(root);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams lp = dialog.getWindow().getAttributes();
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.gravity = Gravity.BOTTOM;
            lp.dimAmount = 0.35f;
            lp.windowAnimations = R.style.Widget_Earbuds_BottomSheetAnimation;
            dialog.getWindow().setAttributes(lp);
        }
        dialog.setCanceledOnTouchOutside(true);
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    private void pickPinchTwice(final boolean left) {
        if (homeEditing) {
            return;
        }
        showChoice("轻捏两下 · " + (left ? "左耳" : "右耳"),
                new CharSequence[]{"下一首", pinchTwiceLabel(EarbudCommands.PINCH_TWICE_VOICE), "无操作"},
                new int[]{EarbudCommands.PINCH_TWICE_NEXT,
                        EarbudCommands.PINCH_TWICE_VOICE,
                        EarbudCommands.PINCH_NONE},
                left ? state.pinchTwiceL : state.pinchTwiceR,
                v -> setPinchTwice(left, v));
    }

    private void pickPinchThree(final boolean left) {
        if (homeEditing) {
            return;
        }
        showChoice("轻捏三下 · " + (left ? "左耳" : "右耳"),
                new CharSequence[]{"上一首", "游戏模式", "无操作"},
                new int[]{EarbudCommands.PINCH_THREE_PREV,
                        EarbudCommands.PINCH_THREE_GAME,
                        EarbudCommands.PINCH_NONE},
                left ? state.pinchThreeL : state.pinchThreeR,
                v -> setPinchThree(left, v));
    }

    private void pickHold() {
        if (homeEditing) {
            return;
        }
        showChoice("捏住 2 秒（非来电时）",
                new CharSequence[]{"噪声控制", "无操作"},
                new int[]{EarbudCommands.HOLD_NOISE_CTL, EarbudCommands.HOLD_NONE},
                state.holdNormal,
                this::setHoldNormal);
    }

    private void pickHoldCycle() {
        if (homeEditing) {
            return;
        }
        int current = state.holdCycleL >= 0 ? state.holdCycleL : state.holdCycleR;
        showChoice("捏住轮换",
                new CharSequence[]{"两个模式（降噪+关闭）",
                        "三个模式（降噪/关闭/透传）",
                        "两个模式（降噪+透传）",
                        "两个模式（关闭+透传）"},
                new int[]{EarbudCommands.HOLD_CYCLE_ANC_OFF,
                        EarbudCommands.HOLD_CYCLE_ALL_THREE,
                        EarbudCommands.HOLD_CYCLE_ANC_TRANS,
                        EarbudCommands.HOLD_CYCLE_OFF_TRANS},
                current,
                this::setHoldCycle);
    }

    // ------------------------------------------------------------ 固件刷机

    /** 首次进入固件页时才构建版本列表，减少启动时的布局与资源开销。 */
    private void ensureFirmwareListBuilt() {
        if (firmwareRows.isEmpty()) {
            buildFirmwareList();
        }
    }

    /** 构建版本胶囊：三个内置版本横排，点选后在下方显示对应更新日志。 */
    private void buildFirmwareList() {
        flashVersionList.removeAllViews();
        firmwareRows.clear();
        firmwareChangelogs.clear();
        android.view.LayoutInflater inflater = android.view.LayoutInflater.from(this);
        float density = getResources().getDisplayMetrics().density;
        for (FirmwareCatalog.Entry entry : firmwareEntries) {
            View item = inflater.inflate(R.layout.item_firmware_version, flashVersionList, false);
            TextView tvVersion = item.findViewById(R.id.tv_item_version);
            tvVersion.setText(entry.version);
            List<String> lines = FirmwareCatalog.changelog(this, entry);
            StringBuilder sb = new StringBuilder();
            for (String line : lines) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(line);
            }
            firmwareChangelogs.put(entry.version,
                    sb.length() == 0 ? "该版本未提供更新日志" : sb.toString());
            item.setOnClickListener(v -> selectFirmware(entry));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, Math.round(40f * density), 1f);
            lp.rightMargin = Math.round(8f * density);
            flashVersionList.addView(item, lp);
            firmwareRows.put(entry.version, item);
        }
        renderFlashPage();
    }

    /** 选中内置版本：高亮对应胶囊，下方更新日志随之切换。 */
    private void selectFirmware(FirmwareCatalog.Entry entry) {
        if (flashInProgress) {
            return;
        }
        selectedFirmware = entry;
        renderCustomRow();
        renderFlashPage();
    }

    /** 渲染刷机页：胶囊选中态、所选固件日志、提示与按钮/进度状态。 */
    private void renderFlashPage() {
        if (pageFlash == null) {
            return;
        }
        boolean connected = channel.isConnected();
        String current = state.firmwareVersion;

        for (Map.Entry<String, View> e : firmwareRows.entrySet()) {
            boolean selected = selectedFirmware != null && !selectedFirmware.custom
                    && e.getKey().equals(selectedFirmware.version);
            e.getValue().setSelected(selected);
        }
        if (rowCustomFirmware != null) {
            rowCustomFirmware.setSelected(selectedFirmware != null && selectedFirmware.custom);
        }

        if (selectedFirmware == null) {
            tvFlashTarget.setText("尚未选择版本");
            tvFlashLogBadge.setVisibility(View.GONE);
            tvFlashLogMeta.setText("");
            tvFlashLogContent.setText("点击上方版本胶囊查看更新日志，或点「+」选择自定义固件");
        } else {
            tvFlashTarget.setText("目标版本 " + (selectedFirmware.hasVersion()
                    ? selectedFirmware.version
                    : "未知 · " + selectedFirmware.fileName));
            if (selectedFirmware.custom) {
                tvFlashLogBadge.setText("自定义");
                tvFlashLogBadge.setTextColor(themeColor(R.attr.m3OnPrimary));
                tvFlashLogBadge.setBackgroundResource(R.drawable.bg_flash_badge_accent);
                tvFlashLogBadge.setVisibility(View.VISIBLE);
                StringBuilder meta = new StringBuilder();
                meta.append("构建 ").append(selectedFirmware.buildDate)
                        .append(" · ").append(formatSize(selectedFirmware.fileSize));
                if (selectedFirmware.sha256 != null && !selectedFirmware.sha256.isEmpty()) {
                    meta.append(" · SHA-256 ").append(shortSha(selectedFirmware.sha256));
                }
                tvFlashLogMeta.setText(meta.toString());
                StringBuilder content = new StringBuilder();
                content.append("文件：").append(selectedFirmware.fileName);
                content.append("\n\n该文件由你自行提供，未与官方 CDN 校验过；格式自检只保证文件结构完整，不能保证内容适合当前耳机。");
                if (!selectedFirmware.hasVersion()) {
                    content.append("\n\n未能从文件名识别版本号，无法校验是否跨大版本，请自行确认来源。");
                }
                tvFlashLogContent.setText(content.toString());
            } else {
                boolean isCurrent = false;
                String badgeText;
                if (current == null || current.isEmpty()) {
                    badgeText = "待读取";
                } else {
                    int cmp = FirmwareCatalog.compareVersion(selectedFirmware.version, current);
                    if (cmp == 0) {
                        badgeText = "当前版本";
                        isCurrent = true;
                    } else if (cmp > 0) {
                        badgeText = "可升级";
                    } else {
                        badgeText = "降级";
                    }
                }
                tvFlashLogBadge.setText(badgeText);
                tvFlashLogBadge.setTextColor(themeColor(isCurrent
                        ? R.attr.m3OnPrimary : R.attr.m3OnSurfaceVariant));
                tvFlashLogBadge.setBackgroundResource(isCurrent
                        ? R.drawable.bg_flash_badge_accent : R.drawable.bg_flash_badge);
                tvFlashLogBadge.setVisibility(View.VISIBLE);
                tvFlashLogMeta.setText("构建 " + selectedFirmware.buildDate
                        + " · " + selectedFirmware.sizeText());
                String log = firmwareChangelogs.get(selectedFirmware.version);
                tvFlashLogContent.setText(log == null || log.isEmpty()
                        ? "该版本未提供更新日志" : log);
            }
        }

        boolean crossMajor = false;
        if (selectedFirmware != null) {
            crossMajor = current != null && !current.isEmpty()
                    && selectedFirmware.hasVersion()
                    && FirmwareCatalog.crossMajor(selectedFirmware.version, current);
        }

        String hint;
        if (flashInProgress) {
            hint = "刷写进行中，请勿断开连接或操作耳机";
        } else if (!connected) {
            hint = "请先在主页连接耳机";
        } else if (!isSupportedModel()) {
            hint = state.prodId == null || state.prodId.isEmpty()
                    ? "正在读取机型信息…（仅支持 prodId=USFY 的 X5s Pro）"
                    : "机型 " + state.prodId + " 不在支持列表（仅 USFY / X5s Pro），已禁用刷机";
        } else if (current == null || current.isEmpty()) {
            hint = selectedFirmware == null
                    ? "未读到当前版本，选择版本后仍可按 1.1.99.9 上报（1.1.x 设备可用）"
                    : "未读到当前版本，将按 1.1.99.9 上报（1.1.x 设备可用，1.4.x 会被拒绝）";
        } else if (selectedFirmware == null) {
            hint = "请在上方选择要刷入的版本";
        } else if (crossMajor) {
            hint = "与设备当前固件跨大版本，官方未验证，已禁用";
        } else if (selectedFirmware.custom && !selectedFirmware.hasVersion()) {
            hint = "自定义固件 · 版本未知，无法校验跨大版本，请自行确认来源";
        } else {
            int cmp = FirmwareCatalog.compareVersion(selectedFirmware.version, current);
            if (cmp == 0) {
                hint = "与当前版本相同，将重刷同一版本";
            } else if (cmp > 0) {
                hint = "升级刷入 · 预计 30–60 秒";
            } else {
                hint = "降级刷入 · 将按设备规则上报更高版本号以通过校验";
            }
        }
        tvFlashHint.setText(hint);

        boolean canStart = !flashInProgress && canStartFlash();
        btnFlashStart.setEnabled(canStart);
        btnFlashStart.setAlpha(canStart ? 1f : 0.45f);
        btnFlashStart.setText(flashInProgress ? "刷写进行中…" : "开始刷入");
        // 刷写中：开始按钮所在位置切换为进度条；结束/取消后恢复按钮
        btnFlashStart.setVisibility(flashInProgress ? View.GONE : View.VISIBLE);
        flashProgressBox.setVisibility(flashInProgress ? View.VISIBLE : View.GONE);
    }

    /** 仅支持 X5s Pro（prodId=USFY）；prodId 是身份帧 tag5，连接后即读取。 */
    private boolean isSupportedModel() {
        return state.prodId != null && "USFY".equalsIgnoreCase(state.prodId.trim());
    }

    /** 是否仍在「设备写 Flash / 重启」的保护窗口内。 */
    private boolean inFlashRebootWindow() {
        long until = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getLong(KEY_FLASH_REBOOT_UNTIL, 0L);
        return until > System.currentTimeMillis();
    }

    private boolean canStartFlash() {
        if (flashInProgress || selectedFirmware == null || !channel.isConnected()) {
            return false;
        }
        if (!isSupportedModel()) {
            // 只允许 X5s Pro（prodId=USFY）：别的机型/别的 prodId 的包绝对不能灌
            return false;
        }
        String current = state.firmwareVersion;
        if (current == null || current.isEmpty()) {
            // 读不到版本时仍允许刷：按 1.1.99.9 上报，设备若更高会用 109019 拒绝，不会写坏
            return true;
        }
        if (!selectedFirmware.hasVersion()) {
            // 自定义固件且文件名里没有版本号：无法判断是否跨大版本，交给警告框二次确认
            return true;
        }
        return !FirmwareCatalog.crossMajor(selectedFirmware.version, current);
    }

    /** 风险警告框：5 秒倒计时结束前「确定」不可点击。 */
    private void showFlashWarning() {
        final FirmwareCatalog.Entry entry = selectedFirmware;
        if (entry == null || flashInProgress) {
            return;
        }
        if (!canStartFlash()) {
            renderFlashPage();
            Toast.makeText(this, tvFlashHint.getText(), Toast.LENGTH_SHORT).show();
            return;
        }
        String message = "刷机存在风险，您需要自行承担后果。\n\n"
                + "耳机必须放在充电盒内，并保持盒盖开启\n"
                + "请先强制停止「荣耀智慧空间」，避免它抢占蓝牙通道\n"
                + "充电盒与耳机电量建议高于 50%\n"
                + "刷写过程中请勿断开蓝牙、勿操作耳机\n"
                + "完成后耳机会自动重启（约 20–30 秒）\n\n"
                + "目标版本：" + (entry.hasVersion()
                        ? entry.version : "未知（自定义固件）");
        if (entry.custom) {
            message += "\n文件：" + entry.fileName
                    + "\n构建时间：" + entry.buildDate
                    + "\n大小：" + formatSize(entry.fileSize)
                    + "\nSHA-256：" + shortSha(entry.sha256)
                    + "\n\n该文件由你自行提供，未与官方 CDN 校验过。格式自检只能保证"
                    + "文件结构完整，不能保证内容适合当前耳机——写坏了需要自行承担。";
            if (!entry.hasVersion()) {
                message += "\n\n警告：文件名里识别不到版本号，无法校验是否跨大版本"
                        + "（1.1.x ↔ 1.4.x 跨代刷写存在变砖风险）。";
            }
        }
        if (state.batteryCase > 0 && state.batteryCase < 50) {
            message += "\n\n警告：当前充电盒电量约 " + state.batteryCase
                    + "%，低于 50%，刷写中途断电可能导致耳机无法开机，建议先充电。";
        }
        if (state.firmwareVersion == null || state.firmwareVersion.isEmpty()) {
            message += "\n\n注意：未读取到设备当前版本，将按 1.1.99.9 上报；"
                    + "若耳机实际版本更高，设备会拒绝并提示 109019。";
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("确定要进行刷机操作吗？")
                .setMessage(message)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> startFlash())
                .create();
        dialog.setOnShowListener(d -> {
            final Button ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            ok.setEnabled(false);
            final int[] left = {5};
            ok.setText("确定（5 秒）");
            flashCountdown = new Runnable() {
                @Override
                public void run() {
                    left[0]--;
                    if (left[0] > 0) {
                        ok.setText("确定（" + left[0] + " 秒）");
                        mainHandler.postDelayed(this, 1000L);
                    } else {
                        ok.setEnabled(true);
                        ok.setText("确定");
                    }
                }
            };
            mainHandler.postDelayed(flashCountdown, 1000L);
        });
        dialog.setOnDismissListener(d -> {
            if (flashCountdown != null) {
                mainHandler.removeCallbacks(flashCountdown);
                flashCountdown = null;
            }
        });
        dialog.show();
    }

    /** 校验内置包 → 启动刷写引擎。整个过程在后台读取，避免主线程卡顿。 */
    private void startFlash() {
        final FirmwareCatalog.Entry entry = selectedFirmware;
        final String current = state.firmwareVersion;
        if (entry == null || flashInProgress) {
            return;
        }
        if (!channel.isConnected()) {
            Toast.makeText(this, "耳机未连接", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!isSupportedModel()) {
            new AlertDialog.Builder(this)
                    .setTitle("已阻止刷机")
                    .setMessage("固件包仅适用于荣耀亲选 X5s Pro（prodId=USFY）。\n\n"
                            + "当前设备 ident：" + (state.prodId == null ? "未读取" : state.prodId)
                            + "，刷入不匹配的固件可能损坏耳机，因此不提供入口。")
                    .setPositiveButton("知道了", null)
                    .show();
            return;
        }
        boolean versionKnown = current != null && !current.isEmpty();
        if (versionKnown && entry.hasVersion()
                && FirmwareCatalog.crossMajor(entry.version, current)) {
            new AlertDialog.Builder(this)
                    .setTitle("已阻止跨大版本刷写")
                    .setMessage("设备当前为 " + current + "，所选固件为 " + entry.version
                            + "，跨大版本刷写官方未验证，存在变砖风险，因此不提供入口。")
                    .setPositiveButton("知道了", null)
                    .show();
            return;
        }
        // 版本未知时按 1.1.99.9 上报：对任何 1.1.x 设备都 ≥ 当前版本；
        // 若设备更高（如 1.4.x）设备会回 109019 拒绝，不会写入
        final String report = versionKnown
                ? FirmwareCatalog.otaReportVersion(current)
                : "1.1.99.9";

        flashInProgress = true;
        flashJustFinished = false;
        flashCancelRequested = false;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        acquireFlashWakeLock();
        flashProgressBox.setVisibility(View.VISIBLE);
        barFlash.setProgress(0);
        tvFlashPercent.setText("0%");
        tvFlashStage.setText(entry.custom ? "正在读取自定义固件…" : "正在校验内置固件包…");
        tvFlashDetail.setText(entry.custom
                ? "使用选定时的格式自检结果，刷写前再算一次 SHA-256"
                : "校验 SHA-256，确保包体与官方 CDN 完全一致");
        btnFlashStart.setText("刷写进行中…");
        btnFlashStart.setEnabled(false);
        btnFlashStart.setAlpha(0.45f);
        btnFlashCancel.setVisibility(View.VISIBLE);
        btnFlashCancel.setEnabled(true);
        renderFlashPage();
        appendLog("准备刷写 " + (entry.hasVersion() ? entry.version : entry.fileName)
                + "（上报版本 " + report + "）");

        new Thread(() -> {
            try {
                byte[] data;
                if (entry.custom) {
                    // 自定义固件在选定文件时已读过一次并做过格式自检，直接用内存里那份
                    data = customFirmwareBytes;
                    if (data == null) {
                        mainHandler.post(() -> abortFlash("自定义固件数据已丢失，请重新选择文件"));
                        return;
                    }
                    String sha = sha256(data);
                    mainHandler.post(() -> appendLog("[刷机] 自定义固件 SHA-256 " + sha));
                } else {
                    data = readAsset(entry.assetBin);
                    String sha = sha256(data);
                    if (!sha.equalsIgnoreCase(entry.sha256)) {
                        mainHandler.post(() -> abortFlash(
                                "内置固件包校验失败（SHA-256 不匹配），已中止"));
                        return;
                    }
                }
                if (flashCancelRequested) {
                    mainHandler.post(() -> abortFlash("已取消"));
                    return;
                }
                mainHandler.post(() -> beginTransfer(data, report));
            } catch (Exception e) {
                mainHandler.post(() -> abortFlash("读取固件包失败：" + e.getMessage()));
            }
        }, "FirmwareLoad").start();
    }

    private void beginTransfer(byte[] data, String report) {
        if (isFinishing() || isDestroyed()) {
            // 界面已关闭：走统一中止路径释放唤醒锁/常亮，不能把锁留到 6 分钟超时
            abortFlash("界面已关闭，刷写已中止");
            return;
        }
        if (flashCancelRequested) {
            abortFlash("已取消");
            return;
        }
        if (!channel.isConnected()) {
            abortFlash("连接已断开，未开始刷写");
            return;
        }
        tvFlashStage.setText("正在协商升级…");
        tvFlashDetail.setText("请保持耳机在盒内、盒盖开启");
        flasher = new FirmwareFlasher(channel, data, report, new FirmwareFlasher.Callback() {
            @Override
            public void onStage(String stage) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                tvFlashStage.setText(stage);
                appendLog("[刷机] " + stage);
            }

            @Override
            public void onProgress(int percent, long recv, long total) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                barFlash.setProgress(percent);
                tvFlashPercent.setText(percent + "%");
                tvFlashDetail.setText(formatSize(recv) + " / " + formatSize(total));
            }

            @Override
            public void onWriting() {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                // 校验通过后设备已在写 Flash：隐藏取消入口，防止误触 09 08 中断写入
                btnFlashCancel.setVisibility(View.GONE);
                tvFlashStage.setText("校验通过，耳机正在写入固件…");
                appendLog("[刷机] 校验通过，已进入不可取消的写入阶段");
            }

            @Override
            public void onLog(String msg) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                appendLog("[刷机] " + msg);
            }

            @Override
            public void onFinished(boolean success, boolean cancelled, String message) {
                // 先无条件释放唤醒锁与常亮：即使界面已销毁也不能把锁留到超时
                releaseFlashWakeLock();
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                onFlashFinished(success, cancelled, message);
            }
        });
        flasher.start();
    }

    private void onFlashFinished(boolean success, boolean cancelled, String message) {
        flashInProgress = false;
        flasher = null;
        releaseFlashWakeLock();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        btnFlashStart.setAlpha(1f);
        btnFlashStart.setText("开始刷入");
        btnFlashCancel.setVisibility(View.GONE);

        if (success) {
            flashJustFinished = true;
            // 09 06 后设备要写 Flash 并重启，实测约 15–25 秒；窗口只用于横幅提示，不阻塞手动连接
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                    .putLong(KEY_FLASH_REBOOT_UNTIL,
                            System.currentTimeMillis() + FLASH_REBOOT_WINDOW_MS)
                    .apply();
            // 09 06 只代表「包体校验通过、设备开始写 Flash」，写入结果要等重启后 01 07 才能确认；
            // 这里不预填目标版本，避免把「已提交」当成「已生效」
            state.firmwareVersion = null;
            barFlash.setProgress(100);
            tvFlashPercent.setText("100%");
            tvFlashStage.setText("校验通过 · 耳机正在写入并重启");
            tvFlashDetail.setText("约 20–30 秒后回主页点「连接」核对版本");
            appendLog("[刷机] 校验通过，等待耳机重启");
            channel.disconnect();
            renderFlashPage();
            new AlertDialog.Builder(this)
                    .setTitle("写入已开始")
                    .setMessage("固件已通过耳机校验，设备正在写入并会自动重启。\n\n"
                            + "约 20–30 秒后回到主页点「连接」，"
                            + "并在设置页确认固件版本是否已变更——"
                            + "只有重启后读到新版本，才算真正刷入成功。")
                    .setPositiveButton("知道了", null)
                    .show();
        } else if (cancelled) {
            flashProgressBox.setVisibility(View.GONE);
            appendLog("[刷机] 已取消");
            Toast.makeText(this, "已取消刷写", Toast.LENGTH_SHORT).show();
            renderFlashPage();
        } else {
            tvFlashStage.setText("刷写失败");
            tvFlashDetail.setText(message);
            appendLog("[刷机] 失败：" + message);
            new AlertDialog.Builder(this)
                    .setTitle("刷写失败")
                    .setMessage(message)
                    .setPositiveButton("知道了", null)
                    .show();
            renderFlashPage();
        }
    }

    private void abortFlash(String message) {
        if (isFinishing() || isDestroyed()) {
            releaseFlashWakeLock();
            return;
        }
        flashInProgress = false;
        flasher = null;
        releaseFlashWakeLock();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        btnFlashStart.setText("开始刷入");
        btnFlashCancel.setVisibility(View.GONE);
        flashProgressBox.setVisibility(View.GONE);
        appendLog("[刷机] " + message);
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        renderFlashPage();
    }

    /** 刷写期间持有 PARTIAL_WAKE_LOCK：息屏或切后台时保持 CPU 运行，避免 SPP 线程被冻结。 */
    private void acquireFlashWakeLock() {
        try {
            if (flashWakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    flashWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                            "MyX5sPro:firmware-flash");
                    flashWakeLock.setReferenceCounted(false);
                }
            }
            if (flashWakeLock != null && !flashWakeLock.isHeld()) {
                // 上限 6 分钟：实测传输约 84s + 写入兜底 4 分钟，正常路径都会提前主动释放；
                // 超时只是异常兜底，不设过长以免异常时长时间耗电
                flashWakeLock.acquire(6 * 60 * 1000L);
            }
        } catch (Exception ignored) {
            // 个别 ROM 限制后台唤醒锁：失败不阻断刷写，仍有 KEEP_SCREEN_ON 兜底
        }
    }

    private void releaseFlashWakeLock() {
        try {
            if (flashWakeLock != null && flashWakeLock.isHeld()) {
                flashWakeLock.release();
            }
        } catch (Exception ignored) {
        }
    }

    private void confirmCancelFlash() {
        if (!flashInProgress) {
            return;
        }
        if (flasher != null && flasher.isWriting()) {
            Toast.makeText(this, "耳机正在写入固件，此时不能取消", Toast.LENGTH_LONG).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("取消刷写？")
                .setMessage("已传输的数据会作废，耳机不会写入该固件。")
                .setNegativeButton("继续刷写", null)
                .setPositiveButton("取消刷写", (d, w) -> {
                    if (flasher != null) {
                        flasher.cancel();
                    } else {
                        // 还在读取/校验安装包：标记取消，哈希完成后不再启动刷写
                        flashCancelRequested = true;
                        tvFlashStage.setText("正在取消…");
                        btnFlashCancel.setEnabled(false);
                    }
                })
                .show();
    }

    private byte[] readAsset(String path) throws Exception {
        try (InputStream in = getAssets().open(path);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    // ------------------------------------------------------------ 自定义固件

    /** 选择固件文件的请求码。 */
    private static final int REQ_PICK_FIRMWARE = 0x51;
    /** 自定义固件大小上限：官方包约 1 MB，超过 8 MB 显然不是这个机型的包。 */
    private static final int CUSTOM_FIRMWARE_MAX = 8 * 1024 * 1024;

    /** 点自定义固件行：未选过就打开文件选择器，已选过则给出「重新选择 / 移除」。 */
    private void onCustomFirmwareClicked() {
        if (flashInProgress) {
            Toast.makeText(this, "刷写进行中，请等待完成或先取消", Toast.LENGTH_SHORT).show();
            return;
        }
        if (customFirmwareEntry != null) {
            new AlertDialog.Builder(this)
                    .setTitle(customFirmwareEntry.fileName)
                    .setItems(new CharSequence[]{"重新选择文件", "移除自定义固件"}, (d, w) -> {
                        if (w == 0) {
                            pickFirmwareFile();
                        } else {
                            clearCustomFirmware();
                        }
                    })
                    .show();
            return;
        }
        pickFirmwareFile();
    }

    private void pickFirmwareFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_PICK_FIRMWARE);
        } catch (Exception e) {
            // 个别 ROM 没有 DocumentsUI：退回通用获取方式
            Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
            fallback.addCategory(Intent.CATEGORY_OPENABLE);
            fallback.setType("*/*");
            try {
                startActivityForResult(fallback, REQ_PICK_FIRMWARE);
            } catch (Exception e2) {
                Toast.makeText(this, "没有可用的文件选择器", Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_FIRMWARE && resultCode == RESULT_OK
                && data != null && data.getData() != null) {
            loadCustomFirmware(data.getData());
        }
    }

    /** 读取并校验所选文件；校验在后台线程完成，避免主线程读大文件卡顿。 */
    private void loadCustomFirmware(android.net.Uri uri) {
        tvFlashTarget.setText("自定义固件");
        tvFlashLogBadge.setVisibility(View.GONE);
        tvFlashLogMeta.setText("");
        tvFlashLogContent.setText("正在读取并校验文件…");
        new Thread(() -> {
            String name = displayName(uri);
            byte[] bytes;
            try {
                bytes = readUri(uri);
            } catch (Exception e) {
                mainHandler.post(() -> {
                    renderFlashPage();
                    Toast.makeText(this, "读取文件失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                });
                return;
            }
            FirmwareCatalog.HeaderInfo info = FirmwareCatalog.parseHeader(bytes);
            if (!info.valid) {
                mainHandler.post(() -> {
                    renderFlashPage();
                    new AlertDialog.Builder(this)
                            .setTitle("无法使用该文件")
                            .setMessage(info.error + "\n\n请选择官方 CDN 下载的原始 .bin（742 字节 App 头 + 固件体），"
                                    + "不要在解压/转存过程中修改文件。")
                            .setPositiveButton("知道了", null)
                            .show();
                });
                return;
            }
            String sha;
            try {
                sha = sha256(bytes);
            } catch (Exception e) {
                sha = "";
            }
            final String fsha = sha;
            final String fname = name;
            mainHandler.post(() -> {
                customFirmwareBytes = bytes;
                customFirmwareEntry = FirmwareCatalog.custom(fname,
                        FirmwareCatalog.guessVersion(fname),
                        info.buildDate == null || info.buildDate.isEmpty()
                                ? "未知" : info.buildDate + " " + info.buildTime,
                        bytes.length, fsha);
                appendLog("已选择自定义固件 " + fname + "（" + bytes.length + " 字节，头内包体 "
                        + info.bodyLength + "，SHA-256 " + shortSha(fsha) + "）");
                selectCustomFirmware();
            });
        }, "FirmwarePick").start();
    }

    /** 选中自定义固件：清掉内置版本胶囊的选中态，并刷新「+」胶囊高亮。 */
    private void selectCustomFirmware() {
        selectedFirmware = customFirmwareEntry;
        renderCustomRow();
        renderFlashPage();
    }

    private void clearCustomFirmware() {
        boolean wasSelected = selectedFirmware != null && selectedFirmware.custom;
        customFirmwareBytes = null;
        customFirmwareEntry = null;
        if (wasSelected) {
            selectedFirmware = null;
        }
        renderCustomRow();
        renderFlashPage();
    }

    /** 刷新自定义固件「+」胶囊的选中态与无障碍描述。 */
    private void renderCustomRow() {
        if (rowCustomFirmware == null) {
            return;
        }
        boolean selected = selectedFirmware != null && selectedFirmware.custom;
        rowCustomFirmware.setSelected(selected);
        if (customFirmwareEntry == null) {
            rowCustomFirmware.setContentDescription("选择自定义固件");
        } else if (selected) {
            rowCustomFirmware.setContentDescription(
                    "已选择自定义固件 " + customFirmwareEntry.fileName + "，点击可重新选择或移除");
        } else {
            rowCustomFirmware.setContentDescription(
                    "选择自定义固件（当前已载入 " + customFirmwareEntry.fileName + "）");
        }
    }

    private static String shortSha(String sha) {
        if (sha == null || sha.length() < 16) {
            return sha == null ? "" : sha;
        }
        return sha.substring(0, 16) + "…";
    }

    /** 读取所选的 content Uri（上限 8 MB）。 */
    private byte[] readUri(android.net.Uri uri) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new Exception("无法打开所选文件");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > CUSTOM_FIRMWARE_MAX) {
                    throw new Exception("文件超过 8 MB，不是该机型的固件包");
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    /** 取文件的显示名，用于展示与版本号猜测；取不到时退回 Uri 末段。 */
    private String displayName(android.net.Uri uri) {
        try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String name = c.getString(idx);
                    if (name != null && name.length() > 0) {
                        return name;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        String last = uri.getLastPathSegment();
        return last == null ? "firmware.bin" : last;
    }

    // ------------------------------------------------------------ 版本与更新

    /** 当前 App 版本名，如 1.2.11。 */
    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "未知";
        }
    }

    /** 当前 App versionCode。 */
    private long versionCode() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager()
                    .getPackageInfo(getPackageName(), 0);
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    /** 设置页页脚：标语后追加可点击的「了解更多」，点击打开项目主页。 */
    private void setupFooterLink() {
        TextView footer = findViewById(R.id.tv_footer);
        if (footer == null) {
            return;
        }
        final String base = "离线开放的X5s Pro耳机工具";
        final String link = "了解更多";
        SpannableString text = new SpannableString(base + " · " + link);
        int start = base.length() + 3;
        text.setSpan(new ClickableSpan() {
            @Override
            public void onClick(@NonNull View widget) {
                openProjectPage();
            }

            @Override
            public void updateDrawState(@NonNull TextPaint ds) {
                ds.setColor(themeColor(R.attr.m3Primary));
                ds.setUnderlineText(false);
                ds.setFakeBoldText(true);
            }
        }, start, start + link.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        footer.setText(text);
        footer.setMovementMethod(LinkMovementMethod.getInstance());
        footer.setHighlightColor(Color.TRANSPARENT);
    }

    /** 在系统浏览器打开 GitHub Releases 页面（检查更新）。 */
    private void openReleasePage() {
        openBrowser(RELEASE_PAGE_URL);
    }

    /** 在系统浏览器打开项目主页。 */
    private void openProjectPage() {
        openBrowser(PROJECT_PAGE_URL);
    }

    /** 用系统浏览器打开链接，失败时弹窗给出地址。 */
    private void openBrowser(String url) {
        Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url));
        i.addCategory(Intent.CATEGORY_BROWSABLE);
        try {
            startActivity(i);
        } catch (Exception e) {
            new AlertDialog.Builder(this)
                    .setTitle("无法打开浏览器")
                    .setMessage("请手动访问：\n" + url)
                    .setPositiveButton("知道了", null)
                    .show();
        }
    }

    private static String sha256(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(data);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(String.format(java.util.Locale.US, "%02x", b));
        }
        return sb.toString();
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0);
        }
        return String.format(java.util.Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
    }

    // ------------------------------------------------------------ UI 渲染

    private void updateUi() {
        updateBanner();

        // 电量三列
        renderBattery(tvBatLeft, barBatLeft, state.batteryLeft);
        renderBattery(tvBatRight, barBatRight, state.batteryRight);
        renderBattery(tvBatCase, barBatCase, state.batteryCase);

        // 降噪分段主控
        applyChoiceSelected(segAncOff, state.ancMode == EarbudCommands.ANC_OFF);
        applyChoiceSelected(segAncOn, state.ancMode == EarbudCommands.ANC_ON);
        applyChoiceSelected(segAncTrans, state.ancMode == EarbudCommands.ANC_TRANSPARENCY);
        setAncLevelExpanded(state.ancMode == EarbudCommands.ANC_ON);
        applyChoiceSelected(chipLevelSmart, state.ancLevel == EarbudCommands.LEVEL_SMART);
        applyChoiceSelected(chipLevelLight, state.ancLevel == EarbudCommands.LEVEL_LIGHT);
        applyChoiceSelected(chipLevelMedium, state.ancLevel == EarbudCommands.LEVEL_MEDIUM);
        applyChoiceSelected(chipLevelDeep, state.ancLevel == EarbudCommands.LEVEL_DEEP);
        renderAncCardIcon();
        setVisibleAnimated(pbAncSwitch, pendingAnc >= 0);
        if (ancHintMsg != null) {
            setTextIfChanged(tvAncHint, ancHintMsg);
            setVisibleAnimated(tvAncHint, true);
        } else if (!channel.isConnected()) {
            setTextIfChanged(tvAncHint, "连接耳机后可用");
            setVisibleAnimated(tvAncHint, true);
        } else {
            // 没有副文案时直接隐藏，避免占位把「降噪」标题顶高，保持与「音效」标题垂直居中一致
            setTextIfChanged(tvAncHint, "");
            setVisibleAnimated(tvAncHint, false);
        }

        // 音效
        applyChoiceSelected(chipEqStd, state.eqLevel == EarbudCommands.EQ_STANDARD);
        applyChoiceSelected(chipEqBass, state.eqLevel == EarbudCommands.EQ_BASS);
        applyChoiceSelected(chipEqTreble, state.eqLevel == EarbudCommands.EQ_TREBLE);
        setToggle(tvLdacState, state.ldacOn);
        if (swLdac != null) {
            boolean known = state.ldacOn >= 0;
            swLdac.setEnabled(known);
            swLdac.setChecked(known && state.ldacOn == EarbudCommands.SWITCH_ON);
        }
        if (state.ldacOn == EarbudCommands.SWITCH_ON) {
            // 与官方一致：LDAC 与空间音频互斥，开 LDAC 时空间音频不可用
            renderSetting(tvAudio3dState, false, "LDAC 开启时不可用", SKELETON_RADIUS_TOGGLE_DP);
            tvAudio3dState.setSelected(false);
            if (swAudio3d != null) {
                swAudio3d.setEnabled(false);
                swAudio3d.setChecked(false);
            }
        } else {
            setToggle(tvAudio3dState, state.audio3d);
            if (swAudio3d != null) {
                boolean known = state.audio3d >= 0;
                swAudio3d.setEnabled(known);
                swAudio3d.setChecked(known && state.audio3d == EarbudCommands.SWITCH_ON);
            }
        }

        // 快捷操作（芯片文本 = 当前设置；未读取时显示骨架屏）
        renderSetting(chipTwiceL, state.pinchTwiceL < 0,
                state.pinchTwiceL < 0 ? "" : pinchTwiceLabel(state.pinchTwiceL), SKELETON_RADIUS_CHIP_DP);
        renderSetting(chipTwiceR, state.pinchTwiceR < 0,
                state.pinchTwiceR < 0 ? "" : pinchTwiceLabel(state.pinchTwiceR), SKELETON_RADIUS_CHIP_DP);
        renderSetting(chipThreeL, state.pinchThreeL < 0,
                state.pinchThreeL < 0 ? "" : EarbudState.pinchThreeText(state.pinchThreeL), SKELETON_RADIUS_CHIP_DP);
        renderSetting(chipThreeR, state.pinchThreeR < 0,
                state.pinchThreeR < 0 ? "" : EarbudState.pinchThreeText(state.pinchThreeR), SKELETON_RADIUS_CHIP_DP);
        renderSetting(chipHold, state.holdNormal < 0,
                state.holdNormal < 0 ? "" : EarbudState.holdText(state.holdNormal), SKELETON_RADIUS_CHIP_DP);
        int cycleValue = state.holdCycleL >= 0 ? state.holdCycleL : state.holdCycleR;
        renderSetting(chipCycle, cycleValue < 0,
                cycleValue < 0 ? "" : holdCycleShort(cycleValue), SKELETON_RADIUS_CHIP_DP);

        // 开发者选项页：设备信息
        StringBuilder info = new StringBuilder();
        if (state.deviceName != null) {
            info.append("设备: ").append(state.deviceName).append('\n');
        }
        if (state.firmwareVersion != null) {
            info.append("固件: ").append(state.firmwareVersion).append('\n');
        }
        if (state.model != null) {
            info.append("型号: ").append(state.model)
                    .append("  配色: ").append(state.color)
                    .append("  prodId: ").append(state.prodId).append('\n');
        }
        if (state.rawTlvs != null) {
            info.append("原始 TLV:\n").append(state.rawTlvs);
        }
        setTextIfChanged(tvInfo, info.length() == 0 ? "暂无数据" : info.toString());
        String s = state.settingsText();
        if (tvSettings != null && s.length() > 0) {
            setTextIfChanged(tvSettings, s);
        }
        if (currentPage == PAGE_FLASH) {
            renderFlashPage();
        }
    }

    /** 给横向选择按钮建立可动画的填充背景（透明未选中 / 表面色未选中均可）。 */
    private void setupChoiceAnim(TextView chip, float radiusDp, boolean transparentUnselected) {
        if (chip == null) {
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        int selectedBg = themeColor(R.attr.m3Primary);
        int unselectedBg = transparentUnselected
                ? (selectedBg & 0x00FFFFFF)
                : themeColor(R.attr.m3SurfaceContainerHigh);
        int selectedText = themeColor(R.attr.m3OnPrimary);
        int unselectedText = themeColor(R.attr.m3OnSurfaceVariant);
        ChoiceAnim ca = new ChoiceAnim();
        ca.selectedBg = selectedBg;
        ca.unselectedBg = unselectedBg;
        ca.selectedText = selectedText;
        ca.unselectedText = unselectedText;
        ca.fill = new GradientDrawable();
        ca.fill.setShape(GradientDrawable.RECTANGLE);
        ca.fill.setCornerRadius(radiusDp * density);
        ca.fill.setColor(unselectedBg);
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.RECTANGLE);
        mask.setCornerRadius(radiusDp * density);
        mask.setColor(Color.WHITE);
        RippleDrawable ripple = new RippleDrawable(
                ColorStateList.valueOf(themeColor(R.attr.m3Ripple)), ca.fill, mask);
        chip.setBackground(ripple);
        chip.setTextColor(unselectedText);
        choiceAnims.put(chip, ca);
    }

    /** 选中态变化时做底色 / 文字颜色插值 + 轻微弹起，避免开关按钮生硬跳变。 */
    private void applyChoiceSelected(TextView chip, boolean selected) {
        if (chip == null) {
            return;
        }
        ChoiceAnim ca = choiceAnims.get(chip);
        if (ca == null) {
            chip.setSelected(selected);
            return;
        }
        chip.setSelected(selected);
        if (!ca.initialized) {
            ca.initialized = true;
            ca.selected = selected;
            ca.progress = selected ? 1f : 0f;
            renderChoiceProgress(chip, ca, ca.progress);
            return;
        }
        if (ca.selected == selected) {
            return;
        }
        ca.selected = selected;
        float target = selected ? 1f : 0f;
        float from = ca.progress;
        if (ca.animator != null) {
            ca.animator.cancel();
            ca.animator = null;
        }
        if (Math.abs(target - from) < 0.001f) {
            ca.progress = target;
            renderChoiceProgress(chip, ca, target);
        } else {
            ValueAnimator anim = ValueAnimator.ofFloat(from, target);
            anim.setDuration(240L);
            anim.setInterpolator(new DecelerateInterpolator(2.2f));
            anim.addUpdateListener(a -> {
                ca.progress = (float) a.getAnimatedValue();
                renderChoiceProgress(chip, ca, ca.progress);
            });
            anim.start();
            ca.animator = anim;
        }
        if (selected) {
            chip.animate().cancel();
            chip.setScaleX(0.94f);
            chip.setScaleY(0.94f);
            chip.animate().scaleX(1f).scaleY(1f)
                    .setDuration(240L)
                    .setInterpolator(new OvershootInterpolator(1.4f))
                    .start();
        }
    }

    private void renderChoiceProgress(TextView chip, ChoiceAnim ca, float progress) {
        int bg = (Integer) CHOICE_EVALUATOR.evaluate(progress, ca.unselectedBg, ca.selectedBg);
        int text = (Integer) CHOICE_EVALUATOR.evaluate(progress, ca.unselectedText, ca.selectedText);
        ca.fill.setColor(bg);
        chip.setTextColor(text);
    }

    /** 降噪强度行展开 / 收起：连同顶部间距一起做高度动画，避免突兀伸缩。 */
    private void setAncLevelExpanded(boolean expand) {
        if (rowAncLevel == null) {
            return;
        }
        if (ancLevelExpandedTarget != null && ancLevelExpandedTarget == expand) {
            return;
        }
        ancLevelExpandedTarget = expand;
        if (ancLevelAnimator != null) {
            ancLevelAnimator.cancel();
            ancLevelAnimator = null;
        }
        final int targetMargin = Math.round(12f * getResources().getDisplayMetrics().density);
        final ViewGroup.MarginLayoutParams lp =
                (ViewGroup.MarginLayoutParams) rowAncLevel.getLayoutParams();

        if (expand) {
            if (rowAncLevel.getVisibility() != View.VISIBLE) {
                rowAncLevel.setVisibility(View.VISIBLE);
                lp.height = 0;
                lp.topMargin = 0;
                rowAncLevel.setLayoutParams(lp);
                rowAncLevel.setAlpha(0f);
            }
            final int targetHeight = measureAncLevelHeight(true);
            final int startHeight = Math.max(0, lp.height);
            final int startMargin = Math.max(0, lp.topMargin);
            final float startAlpha = rowAncLevel.getAlpha();
            if (startHeight >= targetHeight && startMargin == targetMargin) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                lp.topMargin = targetMargin;
                rowAncLevel.setLayoutParams(lp);
                rowAncLevel.setAlpha(1f);
                return;
            }
            ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(240L);
            anim.setInterpolator(new DecelerateInterpolator(2.0f));
            anim.addUpdateListener(a -> {
                float f = (float) a.getAnimatedValue();
                ViewGroup.MarginLayoutParams p =
                        (ViewGroup.MarginLayoutParams) rowAncLevel.getLayoutParams();
                p.height = Math.round(startHeight + (targetHeight - startHeight) * f);
                p.topMargin = Math.round(startMargin + (targetMargin - startMargin) * f);
                rowAncLevel.setLayoutParams(p);
                rowAncLevel.setAlpha(startAlpha + (1f - startAlpha) * f);
            });
            anim.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (ancLevelAnimator != animation) {
                        return;
                    }
                    ancLevelAnimator = null;
                    if (ancLevelExpandedTarget != Boolean.TRUE) {
                        return;
                    }
                    ViewGroup.MarginLayoutParams p =
                            (ViewGroup.MarginLayoutParams) rowAncLevel.getLayoutParams();
                    p.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    p.topMargin = targetMargin;
                    rowAncLevel.setLayoutParams(p);
                    rowAncLevel.setAlpha(1f);
                }
            });
            ancLevelAnimator = anim;
            anim.start();
        } else {
            if (rowAncLevel.getVisibility() != View.VISIBLE) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                lp.topMargin = targetMargin;
                rowAncLevel.setLayoutParams(lp);
                rowAncLevel.setAlpha(1f);
                return;
            }
            final int targetHeight = measureAncLevelHeight(false);
            final int startHeight = lp.height >= 0 ? lp.height : targetHeight;
            final int startMargin = Math.max(0, lp.topMargin);
            final float startAlpha = rowAncLevel.getAlpha();
            ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(220L);
            anim.setInterpolator(new DecelerateInterpolator(2.0f));
            anim.addUpdateListener(a -> {
                float f = (float) a.getAnimatedValue();
                ViewGroup.MarginLayoutParams p =
                        (ViewGroup.MarginLayoutParams) rowAncLevel.getLayoutParams();
                p.height = Math.round(startHeight * (1f - f));
                p.topMargin = Math.round(startMargin * (1f - f));
                rowAncLevel.setLayoutParams(p);
                rowAncLevel.setAlpha(startAlpha * (1f - f));
            });
            anim.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (ancLevelAnimator != animation) {
                        return;
                    }
                    ancLevelAnimator = null;
                    if (ancLevelExpandedTarget == Boolean.TRUE) {
                        return;
                    }
                    rowAncLevel.setVisibility(View.GONE);
                    ViewGroup.MarginLayoutParams p =
                            (ViewGroup.MarginLayoutParams) rowAncLevel.getLayoutParams();
                    p.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    p.topMargin = targetMargin;
                    rowAncLevel.setLayoutParams(p);
                    rowAncLevel.setAlpha(1f);
                }
            });
            ancLevelAnimator = anim;
            anim.start();
        }
    }

    /** 测量降噪强度行的目标高度（不依赖当前动画高度）。 */
    private int measureAncLevelHeight(boolean expanding) {
        int width = rowAncLevel.getWidth();
        if (width <= 0) {
            View parent = rowAncLevel.getParent() instanceof View ? (View) rowAncLevel.getParent() : null;
            int pw = parent != null ? parent.getWidth() : 0;
            if (pw > 0) {
                width = pw - parent.getPaddingLeft() - parent.getPaddingRight();
            }
        }
        if (width <= 0) {
            width = getResources().getDisplayMetrics().widthPixels
                    - Math.round(64f * getResources().getDisplayMetrics().density);
        }
        rowAncLevel.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int measured = rowAncLevel.getMeasuredHeight();
        if (measured <= 0) {
            measured = Math.round(40f * getResources().getDisplayMetrics().density);
        }
        if (rowAncLevel.getVisibility() != View.VISIBLE && !expanding) {
            // 已 GONE 时无法按实际高度测量，按子项固定高度兜底
            return Math.max(measured, Math.round(40f * getResources().getDisplayMetrics().density));
        }
        return measured;
    }

    /** 降噪卡片图标跟随当前模式变化：关闭 / 降噪 / 通透。 */
    private void renderAncCardIcon() {
        if (ivAncIcon == null) {
            return;
        }
        int res;
        String desc;
        if (state.ancMode == EarbudCommands.ANC_OFF) {
            res = R.drawable.ic_anc_off;
            desc = "降噪关闭";
        } else if (state.ancMode == EarbudCommands.ANC_TRANSPARENCY) {
            res = R.drawable.ic_transparency;
            desc = "通透模式";
        } else {
            res = R.drawable.ic_anc_on;
            desc = "降噪开启";
        }
        if (res == lastAncIconRes) {
            return;
        }
        boolean first = lastAncIconRes == 0;
        lastAncIconRes = res;
        ivAncIcon.setImageResource(res);
        ivAncIcon.setContentDescription(desc);
        if (first) {
            return;
        }
        ivAncIcon.animate().cancel();
        ivAncIcon.setAlpha(0f);
        ivAncIcon.setScaleX(0.82f);
        ivAncIcon.setScaleY(0.82f);
        ivAncIcon.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(200L)
                .setInterpolator(new OvershootInterpolator(1.3f))
                .start();
    }

    /** 渲染一列电量：未知显示骨架屏。 */
    private void renderBattery(TextView tv, ProgressBar bar, int value) {
        if (value < 0) {
            showSkeleton(tv, SKELETON_RADIUS_BATTERY_DP);
            bar.setProgress(0);
            return;
        }
        hideSkeleton(tv);
        setTextIfChanged(tv, value + "%");
        if (bar.getProgress() != value) {
            bar.setProgress(value);
        }
    }

    /** 仅在文本确实变化时写入，避免每帧重复 setText 触发重排造成闪烁。 */
    private static void setTextIfChanged(TextView tv, CharSequence text) {
        if (text == null) {
            text = "";
        }
        if (!text.equals(tv.getText() == null ? "" : tv.getText().toString())) {
            tv.setText(text);
        }
    }

    /**
     * 设置项渲染：未读取 → 骨架屏占位；读到值 → 移除骨架屏并播放一次渐显动效
     * （淡入 + 轻微放大，320ms），其余情况静默更新。
     */
    private void renderSetting(TextView tv, boolean unread, CharSequence text, float radiusDp) {
        if (unread) {
            showSkeleton(tv, radiusDp);
            return;
        }
        boolean wasSkeleton = hideSkeleton(tv);
        if (text == null) {
            text = "";
        }
        CharSequence old = tv.getText() == null ? "" : tv.getText().toString();
        if (text.equals(old) && !wasSkeleton) {
            return;
        }
        tv.setText(text);
        if (wasSkeleton) {
            tv.animate().cancel();
            tv.setAlpha(0f);
            tv.setScaleX(0.94f);
            tv.setScaleY(0.94f);
            tv.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(320L)
                    .setInterpolator(new DecelerateInterpolator(1.6f))
                    .start();
        }
    }

    /** 骨架屏圆角，与芯片 / 开关行 / 电量数字的背景形状保持一致。 */
    private static final float SKELETON_RADIUS_CHIP_DP = 18f;
    private static final float SKELETON_RADIUS_TOGGLE_DP = 12f;
    private static final float SKELETON_RADIUS_BATTERY_DP = 8f;

    /**
     * 显示骨架屏：清空文字并叠加占位（值未读取时调用，可重复调用）。
     * 仅在串口已连接、正在等待读取数据时播放扫光；设备未连接时只显示静态骨架底色。
     */
    private void showSkeleton(TextView tv, float radiusDp) {
        setTextIfChanged(tv, "");
        boolean animated = channel != null && channel.isConnected();
        Object tag = tv.getTag();
        ShimmerDrawable d;
        if (tag instanceof ShimmerDrawable) {
            d = (ShimmerDrawable) tag;
            d.setAnimated(animated);
        } else {
            float density = getResources().getDisplayMetrics().density;
            int base = themeColor(R.attr.m3SurfaceContainerHighest);
            int onSurface = themeColor(R.attr.m3OnSurface);
            int highlight = (onSurface & 0x00FFFFFF) | 0x30000000;
            d = new ShimmerDrawable(radiusDp * density, base, highlight, animated);
            tv.setTag(d);
            tv.setForeground(d);
        }
        d.start();
    }

    /** 移除骨架屏；返回移除前是否处于骨架屏状态（用于决定是否播放渐显动效）。 */
    private boolean hideSkeleton(TextView tv) {
        Object tag = tv.getTag();
        if (!(tag instanceof ShimmerDrawable)) {
            return false;
        }
        ((ShimmerDrawable) tag).stop();
        tv.setTag(null);
        tv.setForeground(null);
        return true;
    }

    /** 开关行状态文案：协议里 1=开、0=关、-1=未读取（骨架屏）。 */
    private void setToggle(TextView tv, int v) {
        if (v < 0) {
            renderSetting(tv, true, null, SKELETON_RADIUS_TOGGLE_DP);
            tv.setSelected(false);
        } else {
            boolean on = v == EarbudCommands.SWITCH_ON;
            renderSetting(tv, false, on ? "已开启" : "已关闭", SKELETON_RADIUS_TOGGLE_DP);
            tv.setSelected(on);
        }
    }

    /** 捏住轮换的短文案（芯片空间有限，完整文案见弹窗与 EarbudState.holdCycleText）。 */
    private static String holdCycleShort(int v) {
        switch (v) {
            case 1:
                return "降噪/关闭";
            case 2:
                return "三模式";
            case 3:
                return "降噪/透传";
            case 4:
                return "关闭/透传";
            default:
                return "未知";
        }
    }

    private void appendLog(String msg) {
        android.util.Log.i("EarbudCtl", msg);
        logBuf.append(msg).append('\n');
        if (logBuf.length() > 20000) {
            logBuf.delete(0, 10000);
        }
        if (currentPage != PAGE_LOG || tvLog == null) {
            // 日志页不可见时不要 setText，否则每条蓝牙收发日志都会触发整棵树 requestLayout
            logDirty = true;
            return;
        }
        tvLog.setText(logBuf.toString());
        logDirty = false;
        if (!tvLog.hasSelection()) {
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    // ------------------------------------------------------------ 首页组件编辑

    private void initHomeComponents() {
        homeControls = findViewById(R.id.home_controls);
        // 拖拽时卡片会临时越出容器边界，放开裁剪避免边缘被切掉
        homeControls.setClipChildren(false);
        tvEditHint = findViewById(R.id.tv_edit_hint);
        hiddenCard = findViewById(R.id.hidden_components_card);
        hiddenList = findViewById(R.id.hidden_components_list);
        cardAnc = findViewById(R.id.card_anc);
        cardSound = findViewById(R.id.card_sound);
        editBarAnc = findViewById(R.id.edit_bar_anc);
        editBarSound = findViewById(R.id.edit_bar_sound);
        editControlTabCard = findViewById(R.id.edit_control_tab_card);
        tvEditControlSub = findViewById(R.id.tv_edit_control_sub);
        btnToggleControlTab = findViewById(R.id.btn_toggle_control_tab);
        btnToggleControlTab.setOnClickListener(v -> toggleControlTabEntry());
        attachCardDrag(cardAnc);
        attachCardDrag(cardSound);
        collectCardClickables(cardAnc);
        collectCardClickables(cardSound);
        findViewById(R.id.remove_anc).setOnClickListener(v -> removeHomeComponent(COMP_ANC));
        findViewById(R.id.remove_sound).setOnClickListener(v -> removeHomeComponent(COMP_SOUND));
        loadHomeLayout();
        applyHomeLayout();
        renderHomeEditState();
    }

    private static boolean isKnownComponent(String id) {
        for (String d : DEFAULT_HOME_ORDER) {
            if (d.equals(id)) {
                return true;
            }
        }
        return false;
    }

    private static String homeComponentName(String id) {
        if (COMP_ANC.equals(id)) {
            return "降噪";
        }
        if (COMP_SOUND.equals(id)) {
            return "音效";
        }
        if (COMP_GRIP.equals(id)) {
            return "操控页面";
        }
        return id;
    }

    private View cardFor(String id) {
        if (COMP_ANC.equals(id)) {
            return cardAnc;
        }
        if (COMP_SOUND.equals(id)) {
            return cardSound;
        }
        return null;
    }

    private String componentForCard(View card) {
        if (card == cardAnc) {
            return COMP_ANC;
        }
        if (card == cardSound) {
            return COMP_SOUND;
        }
        return null;
    }

    private View editBarFor(String id) {
        if (COMP_ANC.equals(id)) {
            return editBarAnc;
        }
        if (COMP_SOUND.equals(id)) {
            return editBarSound;
        }
        return null;
    }

    private void loadHomeLayout() {
        SharedPreferences sp = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        List<String> parsed = new ArrayList<>();
        String orderStr = sp.getString(KEY_HOME_ORDER, "");
        if (orderStr != null) {
            for (String s : orderStr.split(",")) {
                if (isKnownComponent(s) && !parsed.contains(s)) {
                    parsed.add(s);
                }
            }
        }
        for (String id : DEFAULT_HOME_ORDER) {
            if (!parsed.contains(id)) {
                parsed.add(id);
            }
        }
        homeOrder = parsed;
        hiddenComponents.clear();
        String hiddenStr = sp.getString(KEY_HOME_HIDDEN, "");
        if (hiddenStr != null) {
            for (String s : hiddenStr.split(",")) {
                if (isKnownComponent(s) || COMP_GRIP.equals(s)) {
                    hiddenComponents.add(s);
                }
            }
        }
    }

    private void persistHomeLayout() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putString(KEY_HOME_ORDER, joinStrings(homeOrder))
                .putString(KEY_HOME_HIDDEN, joinStrings(hiddenComponents))
                .apply();
    }

    private static String joinStrings(Iterable<String> items) {
        StringBuilder sb = new StringBuilder();
        for (String s : items) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(s);
        }
        return sb.toString();
    }

    /**
     * 按 homeOrder 把降噪与音效两张控制卡片排进容器。
     * 注意：被隐藏的卡片必须留在视图树里（仅设为 GONE），不能从容器摘掉，
     * 否则重启后 onCreate 里 findViewById(chip_eq_* 等卡片子视图) 会返回 null 导致启动闪退。
     */
    private void layoutControlContainer() {
        homeControls.removeAllViews();
        for (String id : homeOrder) {
            View card = cardFor(id);
            if (card == null) {
                continue;
            }
            if (card.getParent() instanceof ViewGroup) {
                ((ViewGroup) card.getParent()).removeView(card);
            }
            boolean hiddenNow = hiddenComponents.contains(id);
            card.setVisibility(hiddenNow ? View.GONE : View.VISIBLE);
            View bar = editBarFor(id);
            if (bar != null) {
                bar.setVisibility(homeEditing && !hiddenNow ? View.VISIBLE : View.GONE);
            }
            homeControls.addView(card);
        }
    }

    /** 按当前顺序/显隐刷新可编辑卡片区域。 */
    private void applyHomeLayout() {
        layoutControlContainer();
        if (!homeEditing) {
            clearDragState();
        }
    }

    /** 当前在首页可见的控制卡片（按容器顺序）。 */
    private List<View> visibleControlCards() {
        List<View> list = new ArrayList<>();
        for (int i = 0; i < homeControls.getChildCount(); i++) {
            View c = homeControls.getChildAt(i);
            if (c.getVisibility() == View.VISIBLE) {
                list.add(c);
            }
        }
        return list;
    }

    /** 把可见卡片的新顺序合并回完整 homeOrder，隐藏组件保持原槽位。 */
    private List<String> mergeHomeOrder(List<String> visibleNow) {
        List<String> merged = new ArrayList<>();
        int k = 0;
        for (String id : homeOrder) {
            if (hiddenComponents.contains(id)) {
                merged.add(id);
            } else if (k < visibleNow.size()) {
                merged.add(visibleNow.get(k++));
            }
        }
        for (String id : visibleNow) {
            if (!merged.contains(id)) {
                merged.add(id);
            }
        }
        for (String id : DEFAULT_HOME_ORDER) {
            if (!merged.contains(id)) {
                merged.add(id);
            }
        }
        return merged;
    }

    private void renderHomeEditState() {
        for (View c : cardClickableChildren) {
            c.setClickable(!homeEditing);
        }
        cardAnc.setLongClickable(homeEditing);
        cardSound.setLongClickable(homeEditing);
        tvEditHint.setVisibility(homeEditing ? View.VISIBLE : View.GONE);
        if (editControlTabCard != null) {
            editControlTabCard.setVisibility(homeEditing ? View.VISIBLE : View.GONE);
        }
        renderControlTabEdit();
        btnEditHome.setImageResource(homeEditing ? R.drawable.ic_check : R.drawable.ic_edit);
        btnEditHome.setContentDescription(homeEditing ? "完成编辑" : "编辑首页");
        renderHiddenComponents();
    }

    private void renderHiddenComponents() {
        hiddenList.removeAllViews();
        if (!homeEditing) {
            hiddenCard.setVisibility(View.GONE);
            return;
        }
        int count = 0;
        float density = getResources().getDisplayMetrics().density;
        for (String id : homeOrder) {
            if (!hiddenComponents.contains(id)) {
                continue;
            }
            count++;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, (int) (4 * density), 0, (int) (4 * density));
            TextView name = new TextView(this);
            name.setText(homeComponentName(id));
            name.setTextColor(themeColor(R.attr.m3OnSurface));
            name.setTextSize(14);
            row.addView(name, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView add = new TextView(this);
            add.setText("添加");
            add.setBackgroundResource(R.drawable.bg_chip);
            add.setTextColor(themeColor(R.attr.m3Primary));
            add.setTextSize(12);
            add.setGravity(Gravity.CENTER);
            add.setPadding((int) (14 * density), (int) (6 * density),
                    (int) (14 * density), (int) (6 * density));
            add.setClickable(true);
            add.setOnClickListener(v -> addHomeComponent(id));
            row.addView(add);
            hiddenList.addView(row);
        }
        hiddenCard.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
    }

    /** 编辑模式下「操控页面」底部入口的说明与按钮状态。 */
    private void renderControlTabEdit() {
        if (tvEditControlSub == null || btnToggleControlTab == null) {
            return;
        }
        boolean hidden = hiddenComponents.contains(COMP_GRIP);
        tvEditControlSub.setText(hidden
                ? "已隐藏，不再读取手势设置"
                : "隐藏后不再读取手势设置");
        btnToggleControlTab.setText(hidden ? "添加" : "移除");
        btnToggleControlTab.setSelected(hidden);
    }

    /** 编辑模式下隐藏 / 恢复底部「操控」入口；隐藏时跳过手势设置读取。 */
    private void toggleControlTabEntry() {
        if (!homeEditing) {
            return;
        }
        boolean wasHidden = hiddenComponents.contains(COMP_GRIP);
        if (wasHidden) {
            hiddenComponents.remove(COMP_GRIP);
            appendLog("恢复底部导航入口：操控页面");
        } else {
            hiddenComponents.add(COMP_GRIP);
            appendLog("隐藏底部导航入口：操控页面（跳过手势设置读取）");
        }
        persistHomeLayout();
        applyHomeLayout();
        renderHomeEditState();
        applyMainTab();
        if (wasHidden) {
            readComponentSettings(COMP_GRIP, 0);
        }
    }

    private void toggleHomeEdit() {
        if (currentPage != PAGE_MAIN || currentMainTab != TAB_DEVICE || flashInProgress) {
            return;
        }
        homeEditing = !homeEditing;
        applyHomeLayout();
        renderHomeEditState();
        tvPageTitle.setText(homeEditing ? "编辑首页" : "我的X5s Pro");
    }

    private void exitHomeEdit() {
        if (!homeEditing) {
            return;
        }
        homeEditing = false;
        clearDragState();
        applyHomeLayout();
        renderHomeEditState();
        if (currentPage == PAGE_MAIN && currentMainTab == TAB_DEVICE) {
            tvPageTitle.setText("我的X5s Pro");
        }
    }

    private void clearDragState() {
        dragCard = null;
        dragTargetIndex = -1;
        if (homeControls == null) {
            return;
        }
        for (int i = 0; i < homeControls.getChildCount(); i++) {
            View c = homeControls.getChildAt(i);
            c.animate().cancel();
            c.setTranslationY(0f);
            c.setTranslationZ(0f);
            c.setAlpha(1f);
            c.setScaleX(1f);
            c.setScaleY(1f);
        }
    }

    private void removeHomeComponent(String id) {
        if (!homeEditing) {
            return;
        }
        if (!hiddenComponents.add(id)) {
            return;
        }
        persistHomeLayout();
        applyHomeLayout();
        renderHomeEditState();
        appendLog("首页移除组件：" + homeComponentName(id));
    }

    private void addHomeComponent(String id) {
        if (!hiddenComponents.remove(id)) {
            return;
        }
        persistHomeLayout();
        applyHomeLayout();
        renderHomeEditState();
        appendLog("首页恢复组件：" + homeComponentName(id));
        // 恢复后补读一次该组件的设置，避免界面一直停在骨架屏
        readComponentSettings(id, 0);
    }

    /** 某组件对应的设置查询帧；组件被隐藏时这些帧不再发送。 */
    private List<byte[]> queriesForComponent(String id) {
        List<byte[]> list = new ArrayList<>();
        if (COMP_ANC.equals(id)) {
            list.add(EarbudCommands.ancQueryFrame());
        } else if (COMP_SOUND.equals(id)) {
            list.add(EarbudCommands.eqQueryFrame());
            list.add(EarbudCommands.ldacQueryFrame());
            list.add(EarbudCommands.audio3dQueryFrame());
        } else if (COMP_GRIP.equals(id)) {
            list.add(EarbudCommands.pinchQueryFrame(EarbudCommands.PINCH_PROP_TWICE_LEFT));
            list.add(EarbudCommands.pinchQueryFrame(EarbudCommands.PINCH_PROP_TWICE_RIGHT));
            list.add(EarbudCommands.pinchQueryFrame(EarbudCommands.PINCH_PROP_THREE_LEFT));
            list.add(EarbudCommands.pinchQueryFrame(EarbudCommands.PINCH_PROP_THREE_RIGHT));
            list.add(EarbudCommands.holdQueryFrame(EarbudCommands.HOLD_PROP_NORMAL));
            list.add(EarbudCommands.holdCycleQueryFrame());
        }
        return list;
    }

    private void readComponentSettings(String id, long delayMs) {
        if (!channel.isConnected() || flashInProgress) {
            return;
        }
        List<byte[]> queries = queriesForComponent(id);
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        for (int i = 0; i < queries.size(); i++) {
            final byte[] f = queries.get(i);
            h.postDelayed(() -> {
                if (!flashInProgress) {
                    channel.sendRaw(f);
                }
            }, delayMs + i * 350L);
        }
    }

    /** 收集卡片内原本可点击的子控件（跳过移除按钮所在的编辑条）。 */
    private void collectCardClickables(View view) {
        if (!(view instanceof ViewGroup)) {
            return;
        }
        ViewGroup g = (ViewGroup) view;
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c == editBarAnc || c == editBarSound) {
                continue;
            }
            if (c.isClickable()) {
                cardClickableChildren.add(c);
            }
            collectCardClickables(c);
        }
    }

    /** 卡片长按拖拽（编辑模式下按住卡片任意位置）：跟手位移，兄弟卡片实时让位，松手后平滑滑入新槽位。 */
    private void attachCardDrag(final View card) {
        card.setOnLongClickListener(v -> {
            if (!homeEditing || dragCard != null) {
                return false;
            }
            startCardDrag(card);
            return true;
        });
        card.setOnTouchListener((v, ev) -> {
            if (!homeEditing) {
                return false;
            }
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    touchDownRawY = ev.getRawY();
                    return false; // 交给 View 自己处理长按检测，同时保留 ScrollView 的正常滚动
                case MotionEvent.ACTION_MOVE:
                    if (dragCard != card) {
                        return false;
                    }
                    card.setTranslationY(dragStartTransY + ev.getRawY() - dragStartRawY);
                    int target = dropTargetIndex(card);
                    if (target != dragTargetIndex) {
                        dragTargetIndex = target;
                        animateSiblingsForDrag(card, target);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (dragCard != card) {
                        return false;
                    }
                    finishCardDrag(card, ev.getActionMasked() == MotionEvent.ACTION_UP);
                    return true;
                default:
                    return false;
            }
        });
    }

    private void startCardDrag(final View card) {
        // 清掉上一次拖拽可能残留的动画与位移
        resetControlsTransforms();
        float density = getResources().getDisplayMetrics().density;
        dragCard = card;
        dragStartRawY = touchDownRawY;
        dragStartTransY = card.getTranslationY();
        dragTargetIndex = visibleControlCards().indexOf(card);
        card.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        card.animate()
                .scaleX(1.015f).scaleY(1.015f).alpha(0.96f)
                .translationZ(10f * density)
                .setDuration(140)
                .setInterpolator(new DecelerateInterpolator(1.6f))
                .start();
        homeControls.requestDisallowInterceptTouchEvent(true);
    }

    private void finishCardDrag(final View card, boolean isUp) {
        List<View> vis = visibleControlCards();
        int cur = vis.indexOf(card);
        int target = cur >= 0 ? dropTargetIndex(card) : -1;
        float visualTop = card.getTop() + card.getTranslationY();
        dragCard = null;
        dragTargetIndex = -1;
        homeControls.requestDisallowInterceptTouchEvent(false);
        if (isUp && cur >= 0 && target >= 0 && cur != target) {
            // 先重排再补偿 translationY：从松手时的视觉位置平滑滑入新槽位
            card.animate().cancel();
            List<View> sibs = new ArrayList<>();
            List<Float> sibVisualTops = new ArrayList<>();
            for (View c : vis) {
                if (c == card) {
                    continue;
                }
                sibs.add(c);
                sibVisualTops.add(c.getTop() + c.getTranslationY());
            }
            vis.remove(cur);
            vis.add(Math.min(target, vis.size()), card);
            List<String> visibleIds = new ArrayList<>();
            for (View c : vis) {
                String id = componentForCard(c);
                if (id != null) {
                    visibleIds.add(id);
                }
            }
            homeOrder = mergeHomeOrder(visibleIds);
            layoutControlContainer();
            relayoutHomeControls();
            card.setTranslationY(visualTop - card.getTop());
            card.animate()
                    .translationY(0f).scaleX(1f).scaleY(1f)
                    .alpha(1f).translationZ(0f)
                    .setDuration(200)
                    .setInterpolator(new DecelerateInterpolator(1.6f))
                    .start();
            for (int i = 0; i < sibs.size(); i++) {
                View c = sibs.get(i);
                c.animate().cancel();
                c.setTranslationY(sibVisualTops.get(i) - c.getTop());
                c.animate()
                        .translationY(0f)
                        .setDuration(200)
                        .setInterpolator(new DecelerateInterpolator(1.6f))
                        .start();
            }
            persistOrderFromContainer();
        } else {
            // 回到原位或手势取消：卡片滑回槽位，兄弟卡片也复位
            card.animate()
                    .translationY(0f).scaleX(1f).scaleY(1f)
                    .alpha(1f).translationZ(0f)
                    .setDuration(180)
                    .setInterpolator(new DecelerateInterpolator(1.6f))
                    .start();
            for (int i = 0; i < homeControls.getChildCount(); i++) {
                View c = homeControls.getChildAt(i);
                if (c == card) {
                    continue;
                }
                c.animate().cancel();
                c.animate()
                        .translationY(0f)
                        .setDuration(180)
                        .setInterpolator(new DecelerateInterpolator(1.6f))
                        .start();
            }
        }
    }

    private void resetControlsTransforms() {
        if (homeControls == null) {
            return;
        }
        for (int i = 0; i < homeControls.getChildCount(); i++) {
            View c = homeControls.getChildAt(i);
            c.animate().cancel();
            c.setTranslationY(0f);
            c.setTranslationZ(0f);
            c.setAlpha(1f);
            c.setScaleX(1f);
            c.setScaleY(1f);
        }
    }

    /** 拖动过程中，让被跨过的兄弟卡片平滑让出 / 收回一个卡位（只统计可见卡片）。 */
    private void animateSiblingsForDrag(View card, int target) {
        List<View> vis = visibleControlCards();
        int cur = vis.indexOf(card);
        if (cur < 0) {
            return;
        }
        float gap = 12f * getResources().getDisplayMetrics().density;
        float step = card.getHeight() + gap;
        for (int j = 0; j < vis.size(); j++) {
            View c = vis.get(j);
            if (c == card) {
                continue;
            }
            float shift = 0f;
            if (target > cur) {
                // 卡片向下拖：原本在 (cur, target] 之间的卡片上移让位
                if (j > cur && j <= target) {
                    shift = -step;
                }
            } else if (target < cur) {
                // 卡片向上拖：原本在 [target, cur) 之间的卡片下移让位
                if (j >= target && j < cur) {
                    shift = step;
                }
            }
            if (c.getTranslationY() == shift) {
                continue;
            }
            c.animate().cancel();
            c.animate()
                    .translationY(shift)
                    .setDuration(180)
                    .setInterpolator(new DecelerateInterpolator(1.6f))
                    .start();
        }
    }

    /** 重排后同步跑一次测量布局，让 getTop() 立刻反映新槽位（不触发闪烁）。 */
    private void relayoutHomeControls() {
        int width = homeControls.getWidth();
        if (width <= 0) {
            return;
        }
        homeControls.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        homeControls.layout(homeControls.getLeft(), homeControls.getTop(),
                homeControls.getRight(), homeControls.getTop() + homeControls.getMeasuredHeight());
    }

    private int dropTargetIndex(View card) {
        float center = card.getTop() + card.getHeight() / 2f + card.getTranslationY();
        int target = 0;
        for (int i = 0; i < homeControls.getChildCount(); i++) {
            View c = homeControls.getChildAt(i);
            if (c == card || c.getVisibility() != View.VISIBLE) {
                continue;
            }
            float cc = c.getTop() + c.getHeight() / 2f;
            if (center > cc) {
                target++;
            }
        }
        return target;
    }

    /** 拖动后把容器里实际可见卡片的顺序合并回完整顺序（隐藏组件保持原槽位）。 */
    private void persistOrderFromContainer() {
        List<String> visibleNow = new ArrayList<>();
        for (View c : visibleControlCards()) {
            String id = componentForCard(c);
            if (id != null) {
                visibleNow.add(id);
            }
        }
        homeOrder = mergeHomeOrder(visibleNow);
        persistHomeLayout();
        StringBuilder sb = new StringBuilder();
        for (String id : homeOrder) {
            if (hiddenComponents.contains(id)) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(" → ");
            }
            sb.append(homeComponentName(id));
        }
        appendLog("首页组件顺序：" + sb);
    }

    // ------------------------------------------------------------ 超级双击（测试版）

    private String pinchTwiceLabel(int v) {
        if (v == EarbudCommands.PINCH_TWICE_VOICE && SuperDoubleTap.isEnabled(this)) {
            return "超级双击";
        }
        return EarbudState.pinchTwiceText(v);
    }

    /** 主界面在后台/前台时，直接复用现有 SPP 连接执行 LDAC 切换。 */
    void handleSuperDoubleTapLdac() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (flashInProgress) {
            Toast.makeText(this, "刷写进行中，无法切换 LDAC", Toast.LENGTH_SHORT).show();
            return;
        }
        if (channel.isConnected()) {
            if (homeEditing) {
                exitHomeEdit();
            }
            int cur = state.ldacOn >= 0 ? state.ldacOn : SuperDoubleTap.lastLdac(MainActivity.this);
            boolean on = cur != EarbudCommands.SWITCH_ON;
            appendLog("[超级双击] 切换 LDAC → " + (on ? "开" : "关"));
            setLdac(on);
        } else {
            BluetoothDevice d = target != null ? target : rememberedDevice();
            if (d == null) {
                Toast.makeText(this, "超级双击：请先打开应用连接耳机", Toast.LENGTH_SHORT).show();
                return;
            }
            superDoubleTapPendingLdac = true;
            appendLog("[超级双击] 尚未连接，等待连接后切换 LDAC");
            startConnect(d);
        }
    }

    private void onSuperToggleClicked() {
        boolean xiaomi = SuperDoubleTap.isXiaomiDevice();
        if (!SuperDoubleTap.isEnabled(this)) {
            SuperDoubleTap.setEnabled(this, true);
            appendLog("[超级双击] 已开启");
            renderSuperDoubleTapPage();
            updateUi();
            if (xiaomi) {
                new AlertDialog.Builder(this)
                        .setTitle("已开启超级双击")
                        .setMessage("请把「语音助手 → 语音蓝牙唤起」设为「我的X5s Pro」，"
                                + "并将耳机双击手势设为「语音助手」。")
                        .setPositiveButton("去设置", (d, w) -> openDefaultAssistantSettings())
                        .setNegativeButton("稍后", null)
                        .show();
            } else if (!SuperDoubleTap.isDefaultAssistant(this)) {
                new AlertDialog.Builder(this)
                        .setTitle("已开启超级双击")
                        .setMessage("还需要把「我的X5s Pro」设为系统默认语音助手：\n"
                                + "在系统设置中选择本应用（常见路径：设置 → 应用 → 默认应用 → 数字助理 / 默认语音助手），"
                                + "并把耳机双击手势设为「语音助手」。")
                        .setPositiveButton("去设置", (d, w) -> openDefaultAssistantSettings())
                        .setNegativeButton("稍后", null)
                        .show();
            }
        } else if (xiaomi) {
            // 小米 MIUI / HyperOS 关闭后系统会自动回落到超级小爱，无需额外提醒
            disableSuperDoubleTap();
        } else if (SuperDoubleTap.isDefaultAssistant(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("关闭超级双击？")
                    .setMessage("当前「我的X5s Pro」正被设为默认语音助手。关闭后将不再响应耳机双击，"
                            + "建议之后到系统设置把默认语音助手改回系统助手。")
                    .setPositiveButton("关闭", (d, w) -> disableSuperDoubleTap())
                    .setNegativeButton("取消", null)
                    .show();
        } else {
            disableSuperDoubleTap();
        }
    }

    private void disableSuperDoubleTap() {
        boolean wasDefault = SuperDoubleTap.isDefaultAssistant(this);
        SuperDoubleTap.setEnabled(this, false);
        appendLog("[超级双击] 已关闭");
        renderSuperDoubleTapPage();
        updateUi();
        if (wasDefault && !SuperDoubleTap.isXiaomiDevice()) {
            Toast.makeText(this, "已关闭超级双击；请到系统设置把默认语音助手改回系统助手",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void initSuperAppInputs() {
        etSuperAppTarget.setText(SuperDoubleTap.getOpenAppTarget(this));
        etSuperAppTarget.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                SuperDoubleTap.setOpenAppTarget(MainActivity.this,
                        etSuperAppTarget.getText().toString().trim());
            }
        });
    }

    private void selectSuperAction(boolean locked, String action) {
        SuperDoubleTap.setAction(this, locked, action);
        appendLog("[超级双击] " + (locked ? "锁屏" : "解锁") + "时执行："
                + SuperDoubleTap.actionLabel(action));
        renderSuperDoubleTapPage();
    }

    private void renderSuperDoubleTapPage() {
        if (swSuperToggle == null) {
            return;
        }
        boolean enabled = SuperDoubleTap.isEnabled(this);
        boolean xiaomi = SuperDoubleTap.isXiaomiDevice();
        boolean configured = SuperDoubleTap.isConfigured(this);
        swSuperToggle.setChecked(enabled);
        if (tvSuperUsageStep1 != null) {
            tvSuperUsageStep1.setText(xiaomi
                    ? "打开开关，并在「语音蓝牙唤起」选择本应用"
                    : "打开开关，并把本应用设为默认语音助手");
        }
        if (superConfiguredLast != null && !superConfiguredLast && configured) {
            Toast.makeText(this, "超级双击已配置成功", Toast.LENGTH_SHORT).show();
        }
        superConfiguredLast = configured;
        if (!enabled) {
            tvSuperAssistantStatus.setText("超级双击已关闭");
            tvSuperAssistantBadge.setText("已关闭");
            tvSuperAssistantHint.setText("开启后配置系统语音助手");
            applySuperAssistantStatusStyle(false);
            setVisibleAnimated(btnSuperAssistantSettings, false);
        } else if (configured) {
            tvSuperAssistantStatus.setText("已配置成功");
            tvSuperAssistantBadge.setText("已生效");
            tvSuperAssistantHint.setText(SuperDoubleTap.lastTriggerAt(this) > 0L
                    ? "系统已成功唤起，双击耳机即可执行动作"
                    : "双击耳机即可执行下方所选动作");
            applySuperAssistantStatusStyle(true);
            setVisibleAnimated(btnSuperAssistantSettings, false);
        } else {
            tvSuperAssistantStatus.setText("还需完成系统设置");
            tvSuperAssistantBadge.setText("待配置");
            tvSuperAssistantHint.setText(xiaomi
                    ? "在系统设置「语音助手 → 语音蓝牙唤起」选择「我的X5s Pro」"
                    : "将「我的X5s Pro」设为系统默认语音助手");
            applySuperAssistantStatusStyle(false);
            btnSuperAssistantSettings.setText("去系统设置");
            setVisibleAnimated(btnSuperAssistantSettings, true);
        }
        String unlockedAction = SuperDoubleTap.getAction(this, false);
        String lockedAction = SuperDoubleTap.getAction(this, true);
        setSuperActionSelected(chipSuperVolumeUp, SuperDoubleTap.ACTION_VOLUME_UP.equals(unlockedAction));
        setSuperActionSelected(chipSuperVolumeDown, SuperDoubleTap.ACTION_VOLUME_DOWN.equals(unlockedAction));
        setSuperActionSelected(chipSuperToggleLdac, SuperDoubleTap.ACTION_TOGGLE_LDAC.equals(unlockedAction));
        setSuperActionSelected(chipSuperUnlockedOpenApp, SuperDoubleTap.ACTION_OPEN_APP.equals(unlockedAction));
        setSuperActionSelected(chipSuperLockedVolumeUp, SuperDoubleTap.ACTION_VOLUME_UP.equals(lockedAction));
        setSuperActionSelected(chipSuperLockedVolumeDown, SuperDoubleTap.ACTION_VOLUME_DOWN.equals(lockedAction));
        setSuperActionSelected(chipSuperLockedToggleLdac, SuperDoubleTap.ACTION_TOGGLE_LDAC.equals(lockedAction));
        setVisibleAnimated(llSuperOpenAppConfig,
                SuperDoubleTap.ACTION_OPEN_APP.equals(unlockedAction));
    }

    /** 超级双击配置状态区的图标 / 标签着色。 */
    private void applySuperAssistantStatusStyle(boolean configured) {
        if (flSuperAssistantIcon == null || ivSuperAssistantIcon == null
                || tvSuperAssistantBadge == null) {
            return;
        }
        int iconBg;
        int iconTint;
        int badgeBg;
        int badgeTint;
        int iconRes;
        if (configured) {
            iconBg = themeColor(R.attr.m3Primary);
            iconTint = themeColor(R.attr.m3OnPrimary);
            badgeBg = themeColor(R.attr.m3PrimaryContainer);
            badgeTint = themeColor(R.attr.m3OnPrimaryContainer);
            iconRes = R.drawable.ic_check_18;
        } else if (SuperDoubleTap.isEnabled(this)) {
            iconBg = themeColor(R.attr.m3TertiaryContainer);
            iconTint = themeColor(R.attr.m3OnTertiaryContainer);
            badgeBg = themeColor(R.attr.m3TertiaryContainer);
            badgeTint = themeColor(R.attr.m3OnTertiaryContainer);
            iconRes = R.drawable.ic_info;
        } else {
            iconBg = themeColor(R.attr.m3SurfaceContainerHighest);
            iconTint = themeColor(R.attr.m3OnSurfaceVariant);
            badgeBg = themeColor(R.attr.m3SurfaceContainerHighest);
            badgeTint = themeColor(R.attr.m3OnSurfaceVariant);
            iconRes = R.drawable.ic_info;
        }
        flSuperAssistantIcon.setBackgroundTintList(ColorStateList.valueOf(iconBg));
        ivSuperAssistantIcon.setImageResource(iconRes);
        ivSuperAssistantIcon.setColorFilter(iconTint);
        tvSuperAssistantBadge.setBackgroundTintList(ColorStateList.valueOf(badgeBg));
        tvSuperAssistantBadge.setTextColor(badgeTint);
    }

    /** 设置超级双击动作选项的选中态（仅选中项显示右侧对勾）。 */
    private void setSuperActionSelected(View tile, boolean selected) {
        if (tile == null) {
            return;
        }
        tile.setSelected(selected);
        if (tile instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) tile;
            if (group.getChildCount() > 0) {
                View check = group.getChildAt(group.getChildCount() - 1);
                boolean wasVisible = check.getVisibility() == View.VISIBLE;
                check.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
                if (selected && !wasVisible) {
                    check.setScaleX(0.5f);
                    check.setScaleY(0.5f);
                    check.animate().scaleX(1f).scaleY(1f)
                            .setDuration(180L)
                            .setInterpolator(new OvershootInterpolator(1.8f))
                            .start();
                }
            }
        }
    }

    private void openDefaultAssistantSettings() {
        if (SuperDoubleTap.isXiaomiDevice()) {
            try {
                Intent intent = new Intent();
                intent.setComponent(new android.content.ComponentName("com.android.settings",
                        "com.android.settings.Settings$AdvancedAppsActivity"));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
                return;
            } catch (Exception ignored) {
            }
        }
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS));
            return;
        } catch (Exception ignored) {
        }
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
            return;
        } catch (Exception ignored) {
        }
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
        } catch (Exception e) {
            Toast.makeText(this, "无法打开系统设置", Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------ 生命周期

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // singleTask：应用已在后台时，桌面快捷菜单通过这里进入
        setIntent(intent);
        if (welcomeMode) {
            return;
        }
        handleShortcutIntent(intent);
        if (!channel.isConnected() && !connecting && hasBtPermission()) {
            // 与 onResume 一样延后刷新，避免点开应用瞬间在主线程建链/刷界面
            pendingResumeRefresh = true;
            mainHandler.removeCallbacks(resumeRefreshTask);
            mainHandler.postDelayed(resumeRefreshTask, RESUME_REFRESH_DELAY_MS);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        inForeground = true;
        if (welcomeMode) {
            // 从系统蓝牙/权限设置返回时刷新已配对列表
            if (!firstResume) {
                if (hasBtPermission()) {
                    refreshWelcomeDevices();
                } else {
                    renderWelcomePermissionState();
                }
                startWelcomeIconRotation();
            }
            firstResume = false;
            return;
        }
        // 首次进入由 onCreate 负责连接；之后每次从后台回到前台都自动重连/刷新，
        // 省掉手动点「刷新状态」（官方 APP 常会抢占 SPP 导致回来时连接已断）。
        if (firstResume) {
            firstResume = false;
            return;
        }
        mainHandler.removeCallbacks(resumeRefreshTask);
        mainHandler.removeCallbacks(resumeShortcutsTask);
        pendingResumeRefresh = false;
        if (hasBtPermission()) {
            reconnectAttempts = 0; // 回前台视为全新一轮重试
            if (!channel.isConnected()) {
                appendLog("回到前台，检查耳机连接状态");
            }
            // 系统返回转场动画期间不要刷新；等窗口获得焦点后再延迟一小段，
            // 并留一个兜底定时器，防止个别机型不回调焦点变化。
            pendingResumeRefresh = true;
            mainHandler.postDelayed(resumeRefreshTask, RESUME_REFRESH_FALLBACK_MS);
        }
        if (shortcutsEnabled) {
            mainHandler.postDelayed(resumeShortcutsTask, 1600L);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && pendingResumeRefresh) {
            mainHandler.removeCallbacks(resumeRefreshTask);
            mainHandler.postDelayed(resumeRefreshTask, RESUME_REFRESH_DELAY_MS);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        inForeground = false;
        if (welcomeMode) {
            stopWelcomeIconRotation();
            return;
        }
        // 退到后台只停「重连」，不断开既有连接：
        // 空闲的 SPP socket 阻塞在 read() 上几乎不耗电，真正的耗电来自反复建链；
        // 保留连接可以让「切出去两三秒再回来」立刻恢复，不必重新握手。
        mainHandler.removeCallbacks(reconnectTask);
        mainHandler.removeCallbacks(resumeRefreshTask);
        mainHandler.removeCallbacks(resumeShortcutsTask);
        mainHandler.removeCallbacks(bannerCollapseTask);
        pendingResumeRefresh = false;
        if (channel.isConnected() && !bannerCollapsed) {
            // 回前台时保持折叠态，下拉才展开
            hideBannerImmediately();
        }
        reconnectAttempts = 0;
        if (!flashInProgress && !channel.isConnected() && !connecting) {
            // 后台期间连接已断：不在后台重试，回前台由 onResume → refresh 连一次
            appendLog("应用退到后台，后台期间不自动重连");
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopWelcomeIconRotation();
        if (activeInstance != null && activeInstance.get() == this) {
            activeInstance = null;
        }
        mainHandler.removeCallbacks(reconnectTask);
        mainHandler.removeCallbacks(pendingAncTimeout);
        mainHandler.removeCallbacks(resumeRefreshTask);
        mainHandler.removeCallbacks(resumeShortcutsTask);
        mainHandler.removeCallbacks(bannerCollapseTask);
        mainHandler.removeCallbacks(uiUpdateTask);
        ioExecutor.shutdownNow();
        if (ancLevelAnimator != null) {
            ancLevelAnimator.cancel();
            ancLevelAnimator = null;
        }
        if (flashCountdown != null) {
            mainHandler.removeCallbacks(flashCountdown);
            flashCountdown = null;
        }
        // 退出时若仍在刷写，先让设备停止再断开，避免耳机停在半包状态
        if (flasher != null && flashInProgress) {
            flasher.cancel();
        }
        releaseFlashWakeLock();
        channel.disconnectQuiet();
        unregisterBondReceiver();
        unregisterAclReceiver();
        unregisterCodecReceiver();
    }
}

