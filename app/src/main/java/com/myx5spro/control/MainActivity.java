package com.myx5spro.control;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.EditText;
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
    private static final int PAGE_SETTINGS = 1;
    private static final int PAGE_DEV = 2;
    private static final int PAGE_FLASH = 3;
    private static final int PAGE_LOG = 4;
    private static final int PAGE_SUPER_DOUBLE_TAP = 5;
    private int currentPage = PAGE_MAIN;

    private final EarbudState state = new EarbudState();
    private final SppChannel channel = new SppChannel();
    private final StringBuilder logBuf = new StringBuilder();

    private View pageMain;
    private View pageSettings;
    private View pageDev;
    private View pageFlash;
    private View pageLog;
    private View pageSuperDoubleTap;
    private TextView tvSuperToggle;
    private TextView tvSuperAssistantStatus;
    private TextView tvSuperAssistantHint;
    private TextView btnSuperAssistantSettings;
    private TextView chipSuperVolumeUp;
    private TextView chipSuperVolumeDown;
    private TextView chipSuperToggleLdac;
    private TextView chipSuperUnlockedOpenApp;
    private TextView chipSuperLockedVolumeUp;
    private TextView chipSuperLockedVolumeDown;
    private TextView chipSuperLockedToggleLdac;
    private View llSuperOpenAppConfig;
    private EditText etSuperAppPackage;
    private EditText etSuperAppActivity;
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
    private View cardGrip;
    private View editBarAnc;
    private View editBarSound;
    private View editBarGrip;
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
    private static final String[] DEFAULT_HOME_ORDER = {COMP_ANC, COMP_SOUND, COMP_GRIP};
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

    /** 电量三列。 */
    private TextView tvBatLeft;
    private ProgressBar barBatLeft;
    private TextView tvBatLeftState;
    private TextView tvBatRight;
    private ProgressBar barBatRight;
    private TextView tvBatRightState;
    private TextView tvBatCase;
    private ProgressBar barBatCase;
    private TextView tvBatCaseState;

    /** 降噪分段主控与等级行。 */
    private TextView tvAncHint;
    private TextView segAncOff;
    private TextView segAncOn;
    private TextView segAncTrans;
    private View rowAncLevel;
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
    private View row3d;
    private TextView tvAudio3dState;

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
    private TextView tvFlashDevice;
    private TextView tvFlashCurrent;
    private TextView tvFlashTarget;
    private TextView tvFlashHint;
    private View flashProgressBox;
    private ProgressBar barFlash;
    private TextView tvFlashStage;
    private TextView tvFlashPercent;
    private TextView tvFlashDetail;
    private TextView btnFlashStart;
    private TextView btnFlashCancel;
    /** 自定义固件入口（从文件选择）。 */
    private View rowCustomFirmware;
    private TextView tvCustomTitle;
    private TextView tvCustomMeta;
    private TextView tvCustomBadge;
    /** 用户选定并已通过格式自检的自定义固件；数据留在内存里，不再依赖 Uri 权限。 */
    private byte[] customFirmwareBytes;
    private FirmwareCatalog.Entry customFirmwareEntry;
    private final List<FirmwareCatalog.Entry> firmwareEntries = FirmwareCatalog.all();
    private final Map<String, View> firmwareRows = new HashMap<>();
    private final Map<String, TextView> firmwareBadges = new HashMap<>();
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
    /** 应用是否在前台：后台不排任何自动重连，避免进程被缓存后仍持续建链耗电。 */
    private boolean inForeground;
    /** 本次连接是否已发送过官方握手序列（01 27 / 01 3a / 01 3e / 01 07）。 */
    private boolean handshakeSent;
    private BluetoothDevice target;
    private BroadcastReceiver bondReceiver;
    /** 系统层（ACL）耳机连接状态：true=已连接 false=已断开 null=未知（按已连接处理）。 */
    private Boolean systemConnected;
    private BroadcastReceiver aclReceiver;
    /** 已连接卡片右侧的编解码器标签，如 LDAC · 96k。 */
    private TextView tvBannerCodec;
    /** 系统上报的当前编解码器；null 表示尚未取到。 */
    private String codecLabel;
    private BroadcastReceiver codecReceiver;

    /** 断开后自动重连：切换 LDAC 会让耳机重启蓝牙栈、SPP 掉线，需等耳机恢复再重试。 */
    private final android.os.Handler mainHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private static final int RECONNECT_MAX_ATTEMPTS = 10;
    /** 系统层仍在线（串口可能被智慧空间占用）时的重连上限：同样必须有界，不能无限空转。 */
    private static final int RECONNECT_MAX_SYSTEM = 12;
    private static final long RECONNECT_DELAY_MS = 3000;
    /** 记住上次成功连接的耳机地址，下次打开/重连直接连它，不再弹设备选择。 */
    private static final String PREFS_NAME = "earbud_prefs";
    private static final String KEY_LAST_ADDRESS = "last_device_address";
    private static final String KEY_AUTO_RESUME = "auto_resume_playback";
    private static final String KEY_ICON_STYLE = "app_icon_style";
    private static final String KEY_THEME_MODE = "theme_mode";
    private static final String KEY_SHORTCUTS_ENABLED = "launcher_shortcuts_enabled";
    /** 刷机提交写入后的重启窗口（毫秒时间戳）：只用于横幅提示，不再阻塞手动连接。 */
    private static final String KEY_FLASH_REBOOT_UNTIL = "flash_reboot_until";
    /** 实测写完 Flash 到可重连约 15–25 秒，取 30 秒留余量。 */
    private static final long FLASH_REBOOT_WINDOW_MS = 30_000L;
    /** 「检查更新」跳转的发布页（GitHub Releases）。 */
    private static final String RELEASE_PAGE_URL =
            "https://github.com/shui-tiao/my-x5s-pro/releases/latest";
    /** 桌面图标长按快捷菜单：Intent action 与模式 extra（详见 applyShortcutState）。 */
    private static final String ACTION_SET_ANC = "com.myx5spro.control.action.SET_ANC";
    private static final String EXTRA_ANC_MODE = "anc_mode";
    /** 外观主题：跟随系统 / 亮色 / 暗色。 */
    private static final int THEME_SYSTEM = 0;
    private static final int THEME_LIGHT = 1;
    private static final int THEME_DARK = 2;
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
    /** 设置页「桌面长按快捷菜单」开关（默认开启）。 */
    private boolean shortcutsEnabled;
    private TextView tvShortcutsState;
    private TextView tvShortcutsHint;
    /** 桌面快捷方式请求的降噪目标：等连接握手完成后下发；-1 表示无。 */
    private int shortcutPendingAnc = -1;
    /** 上次发布是否成功绑定到图标别名（false 表示退化为包级发布，避免自愈误判重发）。 */
    private boolean shortcutsBoundToAlias;
    /** 外观主题设置行。 */
    private TextView tvThemeModeState;
    private int themeMode = THEME_SYSTEM;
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
            if (!channel.isConnected() && !connecting && target != null) {
                startConnect(target);
            }
        }
    };

    /** 降噪切换超时兜底：2.5s 内没等到目标模式就结束「切换中」并提示。 */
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
        themeMode = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getInt(KEY_THEME_MODE, THEME_SYSTEM);
        applyNightMode(themeMode);
        setContentView(R.layout.activity_main);
        // 让根容器先持有焦点，避免 EditText 自动弹出键盘挡住日志
        View root = findViewById(android.R.id.content);
        root.setFocusableInTouchMode(true);
        root.requestFocus();

        // ---- 页面切换 ----
        pageMain = findViewById(R.id.page_main);
        pageSettings = findViewById(R.id.page_settings);
        pageDev = findViewById(R.id.page_dev);
        tvPageTitle = findViewById(R.id.tv_page_title);
        btnBack = findViewById(R.id.btn_back);
        btnBack.setOnClickListener(v -> showPage(
                (currentPage == PAGE_LOG || currentPage == PAGE_SUPER_DOUBLE_TAP) ? PAGE_DEV : PAGE_MAIN));
        findViewById(R.id.btn_settings).setOnClickListener(v -> showPage(PAGE_SETTINGS));
        findViewById(R.id.btn_dev).setOnClickListener(v -> showPage(PAGE_DEV));
        findViewById(R.id.btn_refresh).setOnClickListener(v -> refresh());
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
        tvBatLeftState = findViewById(R.id.tv_bat_left_state);
        tvBatRight = findViewById(R.id.tv_bat_right);
        barBatRight = findViewById(R.id.bar_bat_right);
        tvBatRightState = findViewById(R.id.tv_bat_right_state);
        tvBatCase = findViewById(R.id.tv_bat_case);
        barBatCase = findViewById(R.id.bar_bat_case);
        tvBatCaseState = findViewById(R.id.tv_bat_case_state);

        // ---- 降噪分段主控 ----
        tvAncHint = findViewById(R.id.tv_anc_hint);
        segAncOff = findViewById(R.id.seg_anc_off);
        segAncOn = findViewById(R.id.seg_anc_on);
        segAncTrans = findViewById(R.id.seg_anc_trans);
        segAncOff.setOnClickListener(v -> setAnc(EarbudCommands.ANC_OFF));
        segAncOn.setOnClickListener(v -> setAnc(EarbudCommands.ANC_ON));
        segAncTrans.setOnClickListener(v -> setAnc(EarbudCommands.ANC_TRANSPARENCY));
        rowAncLevel = findViewById(R.id.row_anc_level);
        chipLevelSmart = findViewById(R.id.chip_level_smart);
        chipLevelLight = findViewById(R.id.chip_level_light);
        chipLevelMedium = findViewById(R.id.chip_level_medium);
        chipLevelDeep = findViewById(R.id.chip_level_deep);
        chipLevelSmart.setOnClickListener(v -> setAncLevel(EarbudCommands.LEVEL_SMART));
        chipLevelLight.setOnClickListener(v -> setAncLevel(EarbudCommands.LEVEL_LIGHT));
        chipLevelMedium.setOnClickListener(v -> setAncLevel(EarbudCommands.LEVEL_MEDIUM));
        chipLevelDeep.setOnClickListener(v -> setAncLevel(EarbudCommands.LEVEL_DEEP));

        // ---- 音效 ----
        chipEqStd = findViewById(R.id.chip_eq_std);
        chipEqBass = findViewById(R.id.chip_eq_bass);
        chipEqTreble = findViewById(R.id.chip_eq_treble);
        chipEqStd.setOnClickListener(v -> setEq(EarbudCommands.EQ_STANDARD));
        chipEqBass.setOnClickListener(v -> setEq(EarbudCommands.EQ_BASS));
        chipEqTreble.setOnClickListener(v -> setEq(EarbudCommands.EQ_TREBLE));
        rowLdac = findViewById(R.id.row_ldac);
        tvLdacState = findViewById(R.id.tv_ldac_state);
        // 协议值 1=开、0=关、-1=未知；点击时按「当前是否开启」取反，切换前二次确认
        rowLdac.setOnClickListener(v -> confirmLdac(state.ldacOn != EarbudCommands.SWITCH_ON));
        row3d = findViewById(R.id.row_3d);
        tvAudio3dState = findViewById(R.id.tv_3d_state);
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
        chipTwiceL.setOnClickListener(v -> pickPinchTwice(true));
        chipTwiceR.setOnClickListener(v -> pickPinchTwice(false));
        chipThreeL.setOnClickListener(v -> pickPinchThree(true));
        chipThreeR.setOnClickListener(v -> pickPinchThree(false));
        chipHold.setOnClickListener(v -> pickHold());
        chipCycle.setOnClickListener(v -> pickHoldCycle());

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
        tvFlashDevice = findViewById(R.id.tv_flash_device);
        tvFlashCurrent = findViewById(R.id.tv_flash_current);
        tvFlashTarget = findViewById(R.id.tv_flash_target);
        tvFlashHint = findViewById(R.id.tv_flash_hint);
        flashProgressBox = findViewById(R.id.flash_progress_box);
        barFlash = findViewById(R.id.bar_flash);
        tvFlashStage = findViewById(R.id.tv_flash_stage);
        tvFlashPercent = findViewById(R.id.tv_flash_percent);
        tvFlashDetail = findViewById(R.id.tv_flash_detail);
        btnFlashStart = findViewById(R.id.btn_flash_start);
        btnFlashCancel = findViewById(R.id.btn_flash_cancel);
        findViewById(R.id.row_flash_entry).setOnClickListener(v -> showPage(PAGE_FLASH));
        btnFlashStart.setOnClickListener(v -> showFlashWarning());
        btnFlashCancel.setOnClickListener(v -> confirmCancelFlash());
        rowCustomFirmware = findViewById(R.id.row_custom_firmware);
        tvCustomTitle = findViewById(R.id.tv_custom_title);
        tvCustomMeta = findViewById(R.id.tv_custom_meta);
        tvCustomBadge = findViewById(R.id.tv_custom_badge);
        rowCustomFirmware.setOnClickListener(v -> onCustomFirmwareClicked());
        buildFirmwareList();

        // ---- 设置页：重连后自动恢复播放（默认关闭）----
        autoResumePlayback = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_AUTO_RESUME, false);
        rowAutoResume = findViewById(R.id.row_auto_resume);
        tvAutoResumeState = findViewById(R.id.tv_auto_resume_state);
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

        // ---- 设置页：桌面长按快捷菜单（默认开启）----
        shortcutsEnabled = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_SHORTCUTS_ENABLED, true);
        tvShortcutsState = findViewById(R.id.tv_shortcuts_state);
        tvShortcutsHint = findViewById(R.id.tv_shortcuts_hint);
        findViewById(R.id.row_shortcuts).setOnClickListener(v ->
                setShortcutsEnabled(!shortcutsEnabled));
        // 按偏好同步静态快捷方式启用状态（升级/切换图标别名后需重新对齐）
        applyShortcutState();
        renderShortcuts();

        // ---- 设置页：外观主题（跟随系统 / 亮色 / 暗色）----
        tvThemeModeState = findViewById(R.id.tv_theme_mode_state);
        findViewById(R.id.row_theme_mode).setOnClickListener(v ->
                showChoice("深色模式",
                        new CharSequence[]{"跟随系统", "亮色", "暗色"},
                        new int[]{THEME_SYSTEM, THEME_LIGHT, THEME_DARK},
                        themeMode,
                        this::setThemeMode));
        renderThemeMode();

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
        });

        // ---- 超级双击（测试版）----
        SuperDoubleTap.syncComponents(this);
        pageSuperDoubleTap = findViewById(R.id.page_super_double_tap);
        tvSuperToggle = findViewById(R.id.tv_super_toggle);
        tvSuperAssistantStatus = findViewById(R.id.tv_super_assistant_status);
        tvSuperAssistantHint = findViewById(R.id.tv_super_assistant_hint);
        btnSuperAssistantSettings = findViewById(R.id.btn_super_assistant_settings);
        chipSuperVolumeUp = findViewById(R.id.chip_super_volume_up);
        chipSuperVolumeDown = findViewById(R.id.chip_super_volume_down);
        chipSuperToggleLdac = findViewById(R.id.chip_super_toggle_ldac);
        chipSuperUnlockedOpenApp = findViewById(R.id.chip_super_unlocked_open_app);
        chipSuperLockedVolumeUp = findViewById(R.id.chip_super_locked_volume_up);
        chipSuperLockedVolumeDown = findViewById(R.id.chip_super_locked_volume_down);
        chipSuperLockedToggleLdac = findViewById(R.id.chip_super_locked_toggle_ldac);
        llSuperOpenAppConfig = findViewById(R.id.ll_super_open_app_config);
        etSuperAppPackage = findViewById(R.id.et_super_app_package);
        etSuperAppActivity = findViewById(R.id.et_super_app_activity);
        findViewById(R.id.row_super_double_tap_entry).setOnClickListener(
                v -> showPage(PAGE_SUPER_DOUBLE_TAP));
        tvSuperToggle.setOnClickListener(v -> onSuperToggleClicked());
        btnSuperAssistantSettings.setOnClickListener(v -> openDefaultAssistantSettings());
        chipSuperVolumeUp.setOnClickListener(
                v -> selectSuperAction(false, SuperDoubleTap.ACTION_VOLUME_UP));
        chipSuperVolumeDown.setOnClickListener(
                v -> selectSuperAction(false, SuperDoubleTap.ACTION_VOLUME_DOWN));
        chipSuperToggleLdac.setOnClickListener(
                v -> selectSuperAction(false, SuperDoubleTap.ACTION_TOGGLE_LDAC));
        chipSuperUnlockedOpenApp.setOnClickListener(
                v -> selectSuperAction(false, SuperDoubleTap.ACTION_OPEN_APP));
        chipSuperLockedVolumeUp.setOnClickListener(
                v -> selectSuperAction(true, SuperDoubleTap.ACTION_VOLUME_UP));
        chipSuperLockedVolumeDown.setOnClickListener(
                v -> selectSuperAction(true, SuperDoubleTap.ACTION_VOLUME_DOWN));
        chipSuperLockedToggleLdac.setOnClickListener(
                v -> selectSuperAction(true, SuperDoubleTap.ACTION_TOGGLE_LDAC));
        initSuperAppInputs();
        renderSuperDoubleTapPage();

        channel.setListener(new SppChannel.Listener() {
            @Override
            public void onConnected(String deviceName) {
                connecting = false;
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
        currentPage = page;
        pageMain.setVisibility(page == PAGE_MAIN ? View.VISIBLE : View.GONE);
        pageSettings.setVisibility(page == PAGE_SETTINGS ? View.VISIBLE : View.GONE);
        pageDev.setVisibility(page == PAGE_DEV ? View.VISIBLE : View.GONE);
        pageFlash.setVisibility(page == PAGE_FLASH ? View.VISIBLE : View.GONE);
        pageLog.setVisibility(page == PAGE_LOG ? View.VISIBLE : View.GONE);
        pageSuperDoubleTap.setVisibility(page == PAGE_SUPER_DOUBLE_TAP ? View.VISIBLE : View.GONE);
        btnBack.setVisibility(page == PAGE_MAIN ? View.GONE : View.VISIBLE);
        btnEditHome.setVisibility(page == PAGE_MAIN ? View.VISIBLE : View.GONE);
        tvPageTitle.setText(page == PAGE_SETTINGS ? "设置与关于"
                : page == PAGE_DEV ? "开发者选项"
                : page == PAGE_FLASH ? "固件刷机"
                : page == PAGE_LOG ? "运行日志"
                : page == PAGE_SUPER_DOUBLE_TAP ? "超级双击"
                : homeEditing ? "编辑首页" : "我的X5s Pro");
        if (page == PAGE_SUPER_DOUBLE_TAP) {
            renderSuperDoubleTapPage();
        }
        if (page == PAGE_LOG) {
            tvLog.setText(logBuf.toString());
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        }
        if (page == PAGE_FLASH) {
            renderFlashPage();
            if (channel.isConnected()) {
                // 补读身份帧与 01 07 能力清单：固件版本（tag7）只能从 01 07 应答拿到
                channel.sendRaw(EarbudCommands.identityFrame());
                channel.sendRaw(EarbudCommands.handshakeFrames()[3]);
            }
        }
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
        if (currentPage == PAGE_LOG || currentPage == PAGE_SUPER_DOUBLE_TAP) {
            showPage(PAGE_DEV);
        } else if (currentPage != PAGE_MAIN) {
            showPage(PAGE_MAIN);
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
        state.chargingLeft = false;
        state.chargingRight = false;
        state.chargingCase = false;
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
            sub = "设备写完 Flash 正在重启，可点「连接」立即重试";
            connectBtnVisibility = View.VISIBLE;
        } else if (bannerMsg != null) {
            key = "msg:" + bannerMsg;
            sub = "点击「连接」重试";
            connectBtnVisibility = View.VISIBLE;
        } else {
            key = "off";
            sub = "点击「连接」选择已配对的耳机";
            connectBtnVisibility = View.VISIBLE;
        }
        String fullKey = key + "|" + sub;
        if (fullKey.equals(lastBannerKey)) {
            return;
        }
        lastBannerKey = fullKey;
        btnConnect.setVisibility(connectBtnVisibility);
        switch (key) {
            case "ok":
                banner.setBackgroundResource(R.drawable.bg_banner_ok);
                ivBannerIcon.setImageResource(R.drawable.ic_bluetooth);
                ivBannerIcon.setColorFilter(ContextCompat.getColor(this, R.color.accent));
                tvBannerTitle.setText("已连接");
                tvBannerSub.setText(sub);
                break;
            case "connecting":
                banner.setBackgroundResource(R.drawable.bg_banner_warn);
                ivBannerIcon.setImageResource(R.drawable.ic_bluetooth);
                ivBannerIcon.setColorFilter(ContextCompat.getColor(this, R.color.warn));
                tvBannerTitle.setText("正在连接…");
                tvBannerSub.setText(sub);
                break;
            case "off":
                banner.setBackgroundResource(R.drawable.bg_banner_off);
                ivBannerIcon.setImageResource(R.drawable.ic_bluetooth);
                ivBannerIcon.setColorFilter(ContextCompat.getColor(this, R.color.text_secondary));
                tvBannerTitle.setText("未连接耳机");
                tvBannerSub.setText(sub);
                break;
            case "reboot":
                banner.setBackgroundResource(R.drawable.bg_banner_warn);
                ivBannerIcon.setImageResource(R.drawable.ic_info);
                ivBannerIcon.setColorFilter(ContextCompat.getColor(this, R.color.warn));
                tvBannerTitle.setText("耳机重启中");
                tvBannerSub.setText(sub);
                break;
            default:
                banner.setBackgroundResource(R.drawable.bg_banner_warn);
                ivBannerIcon.setImageResource(R.drawable.ic_info);
                ivBannerIcon.setColorFilter(ContextCompat.getColor(this, R.color.warn));
                tvBannerTitle.setText(bannerMsg);
                tvBannerSub.setText(sub);
                break;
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
            ActivityCompat.requestPermissions(this, PERMS_12, REQ_BT_PERM);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_BT_PERM) {
            if (hasBtPermission()) {
                autoConnect();
            } else {
                bannerMsg = "缺少蓝牙权限";
                updateBanner();
            }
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
            b.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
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
     * 断开后自动重连调度：只在前台进行，且一律有上限。
     * 系统层仍连接耳机（串口可能被智慧空间临时占用）时按 3s/8s/15s 退避重试至多 12 次；
     * 系统层也断开（耳机真的离线）时至多 10 次。全部失败转手动连接，后台不排任何重试。
     */
    private void scheduleAutoReconnect(String reason) {
        mainHandler.removeCallbacks(reconnectTask);
        if (target == null) {
            bannerMsg = "未连接（" + reason + "）";
            updateUi();
            return;
        }
        if (!inForeground) {
            // 后台不重试：进程可能长期被缓存，无限建链会持续耗电
            bannerMsg = "未连接（" + reason + "），回到应用后自动重连";
            updateUi();
            return;
        }
        if (inFlashRebootWindow()) {
            // 耳机正在写 Flash/重启：不进入重试循环，只在窗口结束后补一次连接
            long until = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .getLong(KEY_FLASH_REBOOT_UNTIL, 0L);
            long delay = Math.max(1000L, until - System.currentTimeMillis()) + 2000L;
            bannerMsg = "耳机正在写入固件并重启，稍后自动重试一次";
            updateUi();
            mainHandler.postDelayed(reconnectTask, delay);
            return;
        }
        boolean systemOnline = systemConnected == null || systemConnected;
        int cap = systemOnline ? RECONNECT_MAX_SYSTEM : RECONNECT_MAX_ATTEMPTS;
        if (reconnectAttempts >= cap) {
            reconnectAttempts = 0;
            bannerMsg = "自动重连失败（" + reason + "），请确认耳机开机并在附近后点「连接」";
            updateUi();
            appendLog("自动重连已达上限 " + cap + " 次，停止重试");
            return;
        }
        reconnectAttempts++;
        // 退避：前 3 次 3s，随后 8s，再往后 15s，避免长时间空转
        long delay = reconnectAttempts <= 3 ? RECONNECT_DELAY_MS
                : reconnectAttempts <= 6 ? 8000L : 15000L;
        if (systemOnline) {
            bannerMsg = "耳机已连接（系统），串口通道暂不可用（可能被智慧空间占用），重试中 "
                    + reconnectAttempts + "/" + cap;
        } else {
            bannerMsg = "耳机已断开（" + reason + "），自动重连中 "
                    + reconnectAttempts + "/" + cap;
        }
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
                appendLog(connected ? "系统已连接耳机" : "系统已断开耳机");
                if (connected && inForeground && !channel.isConnected() && !connecting) {
                    // 系统刚连上而串口还没连上：立即触发一轮重连（后台不触发，省电）
                    mainHandler.removeCallbacks(reconnectTask);
                    mainHandler.post(reconnectTask);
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
            tvBannerCodec.setVisibility(View.GONE);
            return;
        }
        tvBannerCodec.setText(label);
        tvBannerCodec.setTextColor(ContextCompat.getColor(this, R.color.accent_text));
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
        // 只要耳机回报的模式等于目标就结束「切换中」。
        // 旧逻辑额外要求「本次帧改变了模式」，但耳机常先主动推送 2B 04 把状态更新掉，
        // 随后 2B 2A 应答里模式已等于目标 → 条件不成立，提示就一直卡在「切换中…」。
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
        updateUi();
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
        if (target != null) {
            int b = com.myx5spro.control.proto.BatteryReader.queryDeviceBattery(target);
            if (b >= 0) {
                state.batteryLeft = b;
                state.batteryRight = b;
            }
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
    }

    // ------------------------------------------------------------ 桌面长按快捷菜单

    /** 设置页「桌面长按快捷菜单」开关文案。 */
    private void renderShortcuts() {
        if (tvShortcutsState == null) {
            return;
        }
        tvShortcutsState.setText(shortcutsEnabled ? "已开启" : "已关闭");
        tvShortcutsState.setSelected(shortcutsEnabled);
        if (!shortcutsEnabled && tvShortcutsHint != null) {
            tvShortcutsHint.setText("已关闭，长按桌面图标不再显示快捷菜单");
        }
    }

    /** 设置页开关下方的状态提示：直接把发布结果告诉用户，便于判断桌面为何没有菜单。 */
    private void setShortcutsHint(String text) {
        if (tvShortcutsHint != null) {
            setTextIfChanged(tvShortcutsHint, text);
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
                setShortcutsHint("当前系统不支持应用快捷方式，长按菜单不可用");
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
            String target = activity == null ? "系统默认入口"
                    : ICON_NAMES[iconStyleIndex(iconStyle)];
            setShortcutsHint("已发布 3 个快捷方式（绑定 " + target + "），长按该图标即可看到");
            appendLog("长按菜单已发布 " + shortcuts.size() + " 项到 "
                    + (activity == null ? "包级" : activity.getClassName())
                    + "（系统上限 " + sm.getMaxShortcutCountPerActivity() + "）");
        } catch (RuntimeException e) {
            appendLog("发布长按菜单失败: " + e.getMessage());
            setShortcutsHint("发布失败：" + e.getMessage());
        }
    }

    /**
     * 回到前台时自愈：已开启但动态快捷方式缺失 / 数量不对 / 绑定到了旧图标别名，就重新发布。
     * 只做检查，不每次都重发，避免桌面长按菜单闪动。
     */
    private void ensureShortcutsPublished() {
        if (!shortcutsEnabled) {
            return;
        }
        ShortcutManager sm = getSystemService(ShortcutManager.class);
        if (sm == null) {
            return;
        }
        try {
            List<ShortcutInfo> current = sm.getDynamicShortcuts();
            ComponentName expected = shortcutsBoundToAlias ? enabledLauncherComponent() : null;
            boolean ok = current.size() == 3;
            if (ok && expected != null) {
                for (ShortcutInfo info : current) {
                    if (!expected.equals(info.getActivity())) {
                        ok = false;
                        break;
                    }
                }
            }
            if (!ok) {
                appendLog("检测到长按菜单缺失或绑定过期，重新发布");
                applyShortcutState();
            }
        } catch (RuntimeException e) {
            appendLog("检查长按菜单状态失败: " + e.getMessage());
        }
    }

    /** 当前启用的桌面图标别名组件（长按菜单挂载到它上面）。 */
    private ComponentName enabledLauncherComponent() {
        PackageManager pm = getPackageManager();
        for (int i = 0; i < ICON_ALIASES.length; i++) {
            int state = pm.getComponentEnabledSetting(new ComponentName(this, ICON_ALIASES[i]));
            boolean enabled = state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    || (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                    && i == ICON_DEFAULT_INDEX);
            if (enabled) {
                return new ComponentName(this, ICON_ALIASES[i]);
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
            appendLog("[刷机] 刷写期间忽略桌面快捷方式请求");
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
            iconLabels[i].setTextColor(ContextCompat.getColor(this,
                    selected ? R.color.accent_text : R.color.text_secondary));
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
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(names, checked, (dialog, which) -> {
                    dialog.dismiss();
                    onPick.accept(values[which]);
                })
                .setNegativeButton("取消", null)
                .show();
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

    /** 构建版本列表：一行一个固件，点击选中并展开官方更新日志。 */
    private void buildFirmwareList() {
        flashVersionList.removeAllViews();
        firmwareRows.clear();
        firmwareBadges.clear();
        android.view.LayoutInflater inflater = android.view.LayoutInflater.from(this);
        for (FirmwareCatalog.Entry entry : firmwareEntries) {
            View item = inflater.inflate(R.layout.item_firmware_version, flashVersionList, false);
            TextView tvVersion = item.findViewById(R.id.tv_item_version);
            TextView tvMeta = item.findViewById(R.id.tv_item_meta);
            TextView badge = item.findViewById(R.id.tv_item_badge);
            TextView tvLog = item.findViewById(R.id.tv_item_changelog);
            tvVersion.setText("版本 " + entry.version);
            tvMeta.setText("构建 " + entry.buildDate + " · " + entry.sizeText());
            List<String> lines = FirmwareCatalog.changelog(this, entry);
            StringBuilder sb = new StringBuilder();
            for (String line : lines) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(line);
            }
            tvLog.setText(sb.length() == 0 ? "该版本未提供更新日志" : sb.toString());
            item.setOnClickListener(v -> selectFirmware(entry));
            firmwareRows.put(entry.version, item);
            firmwareBadges.put(entry.version, badge);
            flashVersionList.addView(item);
        }
        renderFlashPage();
    }

    /** 选中版本：只展开当前选中项的更新日志；再次点击同一项可收起。 */
    private void selectFirmware(FirmwareCatalog.Entry entry) {
        if (flashInProgress) {
            return;
        }
        boolean same = selectedFirmware != null && selectedFirmware.version.equals(entry.version);
        selectedFirmware = entry;
        for (Map.Entry<String, View> e : firmwareRows.entrySet()) {
            View row = e.getValue();
            boolean selected = e.getKey().equals(entry.version);
            row.setSelected(selected);
            TextView expand = row.findViewById(R.id.tv_item_expand);
            View box = row.findViewById(R.id.item_changelog_box);
            boolean open = selected && (!same || box.getVisibility() != View.VISIBLE);
            box.setVisibility(open ? View.VISIBLE : View.GONE);
            expand.setText(open ? "收起官方更新日志 ▴" : "查看官方更新日志 ▾");
        }
        renderCustomRow();
        renderFlashPage();
    }

    /** 渲染刷机页：设备信息、各版本状态徽标、目标版本与按钮可用性。 */
    private void renderFlashPage() {
        if (pageFlash == null) {
            return;
        }
        boolean connected = channel.isConnected();
        String current = state.firmwareVersion;

        if (connected) {
            tvFlashDevice.setText(state.deviceName != null && state.deviceName.length() > 0
                    ? state.deviceName : "耳机已连接");
        } else {
            tvFlashDevice.setText("未连接");
        }
        StringBuilder cur = new StringBuilder();
        if (current == null || current.isEmpty()) {
            cur.append("当前固件未读取");
            cur.append(connected ? " · 正在读取…" : " · 请先连接耳机");
        } else {
            cur.append(connected ? "当前固件 " : "上次读取 ");
            cur.append(current);
        }
        tvFlashCurrent.setText(cur.toString());

        for (FirmwareCatalog.Entry entry : firmwareEntries) {
            TextView badge = firmwareBadges.get(entry.version);
            if (badge == null) {
                continue;
            }
            String text;
            boolean isCurrent = false;
            if (current == null || current.isEmpty()) {
                text = "待读取";
            } else {
                int cmp = FirmwareCatalog.compareVersion(entry.version, current);
                if (cmp == 0) {
                    text = "当前版本";
                    isCurrent = true;
                } else if (cmp > 0) {
                    text = "可升级";
                } else {
                    text = "降级";
                }
            }
            badge.setText(text);
            badge.setTextColor(ContextCompat.getColor(this,
                    isCurrent ? R.color.accent_text : R.color.text_secondary));
            badge.setBackgroundResource(isCurrent
                    ? R.drawable.bg_flash_badge_accent : R.drawable.bg_flash_badge);
        }

        boolean crossMajor = false;
        if (selectedFirmware == null) {
            tvFlashTarget.setText("尚未选择版本");
        } else {
            tvFlashTarget.setText("目标版本 " + (selectedFirmware.hasVersion()
                    ? selectedFirmware.version
                    : "未知 · " + selectedFirmware.fileName));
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
        tvCustomMeta.setText("正在读取并校验文件…");
        new Thread(() -> {
            String name = displayName(uri);
            byte[] bytes;
            try {
                bytes = readUri(uri);
            } catch (Exception e) {
                mainHandler.post(() -> {
                    renderCustomRow();
                    Toast.makeText(this, "读取文件失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                });
                return;
            }
            FirmwareCatalog.HeaderInfo info = FirmwareCatalog.parseHeader(bytes);
            if (!info.valid) {
                mainHandler.post(() -> {
                    renderCustomRow();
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

    /** 选中自定义固件：清掉内置版本行的选中态。 */
    private void selectCustomFirmware() {
        selectedFirmware = customFirmwareEntry;
        for (Map.Entry<String, View> e : firmwareRows.entrySet()) {
            View row = e.getValue();
            row.setSelected(false);
            View box = row.findViewById(R.id.item_changelog_box);
            box.setVisibility(View.GONE);
            TextView expand = row.findViewById(R.id.tv_item_expand);
            expand.setText("查看官方更新日志 ▾");
        }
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

    /** 刷新自定义固件行的标题、说明与徽标。 */
    private void renderCustomRow() {
        if (rowCustomFirmware == null) {
            return;
        }
        if (customFirmwareEntry == null) {
            tvCustomTitle.setText("从文件选择固件…");
            tvCustomMeta.setText("支持官方 CDN 原始 .bin（742 字节头 + 固件体），选定后自检格式");
            tvCustomBadge.setVisibility(View.GONE);
            return;
        }
        FirmwareCatalog.Entry e = customFirmwareEntry;
        tvCustomTitle.setText(e.fileName);
        StringBuilder meta = new StringBuilder();
        meta.append("构建 ").append(e.buildDate)
                .append(" · ").append(formatSize(e.fileSize))
                .append(" · SHA-256 ").append(shortSha(e.sha256));
        if (!e.hasVersion()) {
            meta.append("\n未能从文件名识别版本号，将无法做跨大版本校验");
        }
        tvCustomMeta.setText(meta.toString());
        boolean selected = selectedFirmware != null && selectedFirmware.custom;
        tvCustomBadge.setText(selected ? "已选中" : "待选择");
        tvCustomBadge.setTextColor(ContextCompat.getColor(this,
                selected ? R.color.accent_text : R.color.text_secondary));
        tvCustomBadge.setBackgroundResource(selected
                ? R.drawable.bg_flash_badge_accent : R.drawable.bg_flash_badge);
        tvCustomBadge.setVisibility(View.VISIBLE);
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

    /** 在系统浏览器打开 GitHub Releases 页面（检查更新）。 */
    private void openReleasePage() {
        Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(RELEASE_PAGE_URL));
        i.addCategory(Intent.CATEGORY_BROWSABLE);
        try {
            startActivity(i);
        } catch (Exception e) {
            new AlertDialog.Builder(this)
                    .setTitle("无法打开浏览器")
                    .setMessage("请手动访问：\n" + RELEASE_PAGE_URL)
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
        renderBattery(tvBatLeft, barBatLeft, tvBatLeftState, state.batteryLeft, state.chargingLeft);
        renderBattery(tvBatRight, barBatRight, tvBatRightState, state.batteryRight, state.chargingRight);
        renderBattery(tvBatCase, barBatCase, tvBatCaseState, state.batteryCase, state.chargingCase);

        // 降噪分段主控
        segAncOff.setSelected(state.ancMode == EarbudCommands.ANC_OFF);
        segAncOn.setSelected(state.ancMode == EarbudCommands.ANC_ON);
        segAncTrans.setSelected(state.ancMode == EarbudCommands.ANC_TRANSPARENCY);
        rowAncLevel.setVisibility(
                state.ancMode == EarbudCommands.ANC_ON ? View.VISIBLE : View.GONE);
        chipLevelSmart.setSelected(state.ancLevel == EarbudCommands.LEVEL_SMART);
        chipLevelLight.setSelected(state.ancLevel == EarbudCommands.LEVEL_LIGHT);
        chipLevelMedium.setSelected(state.ancLevel == EarbudCommands.LEVEL_MEDIUM);
        chipLevelDeep.setSelected(state.ancLevel == EarbudCommands.LEVEL_DEEP);
        if (ancHintMsg != null) {
            setTextIfChanged(tvAncHint, ancHintMsg);
        } else if (pendingAnc >= 0) {
            setTextIfChanged(tvAncHint, "切换中…");
        } else if (!channel.isConnected()) {
            setTextIfChanged(tvAncHint, "连接耳机后可用");
        } else {
            setTextIfChanged(tvAncHint, "");
        }

        // 音效
        chipEqStd.setSelected(state.eqLevel == EarbudCommands.EQ_STANDARD);
        chipEqBass.setSelected(state.eqLevel == EarbudCommands.EQ_BASS);
        chipEqTreble.setSelected(state.eqLevel == EarbudCommands.EQ_TREBLE);
        setToggle(tvLdacState, state.ldacOn);
        if (state.ldacOn == EarbudCommands.SWITCH_ON) {
            // 与官方一致：LDAC 与空间音频互斥，开 LDAC 时空间音频不可用
            renderSetting(tvAudio3dState, false, "LDAC 下不可用", SKELETON_RADIUS_TOGGLE_DP);
            tvAudio3dState.setSelected(false);
        } else {
            setToggle(tvAudio3dState, state.audio3d);
        }

        // 快捷操作（芯片文本 = 当前设置，未读取显示骨架屏）
        renderSetting(chipTwiceL, state.pinchTwiceL < 0,
                pinchTwiceLabel(state.pinchTwiceL), SKELETON_RADIUS_CHIP_DP);
        renderSetting(chipTwiceR, state.pinchTwiceR < 0,
                pinchTwiceLabel(state.pinchTwiceR), SKELETON_RADIUS_CHIP_DP);
        renderSetting(chipThreeL, state.pinchThreeL < 0,
                EarbudState.pinchThreeText(state.pinchThreeL), SKELETON_RADIUS_CHIP_DP);
        renderSetting(chipThreeR, state.pinchThreeR < 0,
                EarbudState.pinchThreeText(state.pinchThreeR), SKELETON_RADIUS_CHIP_DP);
        renderSetting(chipHold, state.holdNormal < 0,
                EarbudState.holdText(state.holdNormal), SKELETON_RADIUS_CHIP_DP);
        int cycleValue = state.holdCycleL >= 0 ? state.holdCycleL : state.holdCycleR;
        renderSetting(chipCycle, cycleValue < 0, holdCycleShort(cycleValue), SKELETON_RADIUS_CHIP_DP);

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

    /** 渲染一列电量：未知显示骨架屏，充电中在下方标注。 */
    private void renderBattery(TextView tv, ProgressBar bar, TextView stateTv,
                               int value, boolean charging) {
        if (value < 0) {
            showSkeleton(tv, SKELETON_RADIUS_BATTERY_DP);
            bar.setProgress(0);
            setTextIfChanged(stateTv, "");
            return;
        }
        hideSkeleton(tv);
        setTextIfChanged(tv, value + "%");
        bar.setProgress(value);
        setTextIfChanged(stateTv, charging ? "充电中" : "");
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

    /** 显示骨架屏：清空文字并叠加微光占位（值未读取时调用，可重复调用）。 */
    private void showSkeleton(TextView tv, float radiusDp) {
        setTextIfChanged(tv, "");
        Object tag = tv.getTag();
        ShimmerDrawable d;
        if (tag instanceof ShimmerDrawable) {
            d = (ShimmerDrawable) tag;
        } else {
            float density = getResources().getDisplayMetrics().density;
            d = new ShimmerDrawable(radiusDp * density,
                    ContextCompat.getColor(this, R.color.skeleton_base),
                    ContextCompat.getColor(this, R.color.skeleton_highlight));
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
        tvLog.setText(logBuf.toString());
        // 正在选择文本时不自动滚动，避免打断复制；其他页面也不需要滚动
        if (currentPage == PAGE_LOG && !tvLog.hasSelection()) {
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
        cardGrip = findViewById(R.id.card_grip);
        editBarAnc = findViewById(R.id.edit_bar_anc);
        editBarSound = findViewById(R.id.edit_bar_sound);
        editBarGrip = findViewById(R.id.edit_bar_grip);
        attachCardDrag(cardAnc);
        attachCardDrag(cardSound);
        attachCardDrag(cardGrip);
        collectCardClickables(cardAnc);
        collectCardClickables(cardSound);
        collectCardClickables(cardGrip);
        findViewById(R.id.remove_anc).setOnClickListener(v -> removeHomeComponent(COMP_ANC));
        findViewById(R.id.remove_sound).setOnClickListener(v -> removeHomeComponent(COMP_SOUND));
        findViewById(R.id.remove_grip).setOnClickListener(v -> removeHomeComponent(COMP_GRIP));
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
            return "捏压操作";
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
        if (COMP_GRIP.equals(id)) {
            return cardGrip;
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
        if (card == cardGrip) {
            return COMP_GRIP;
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
        if (COMP_GRIP.equals(id)) {
            return editBarGrip;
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
                if (isKnownComponent(s)) {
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
     * 按 homeOrder 把三张控制卡片排进容器。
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
        cardGrip.setLongClickable(homeEditing);
        tvEditHint.setVisibility(homeEditing ? View.VISIBLE : View.GONE);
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
            name.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
            name.setTextSize(14);
            row.addView(name, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView add = new TextView(this);
            add.setText("添加");
            add.setBackgroundResource(R.drawable.bg_chip);
            add.setTextColor(ContextCompat.getColor(this, R.color.accent_text));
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

    private void toggleHomeEdit() {
        if (currentPage != PAGE_MAIN || flashInProgress) {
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
        tvPageTitle.setText("我的X5s Pro");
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
            if (c == editBarAnc || c == editBarSound || c == editBarGrip) {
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
        etSuperAppPackage.setText(SuperDoubleTap.getOpenAppPackage(this));
        etSuperAppActivity.setText(SuperDoubleTap.getOpenAppActivity(this));
        android.text.TextWatcher watcher = new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                SuperDoubleTap.setOpenAppTarget(MainActivity.this,
                        etSuperAppPackage.getText().toString().trim(),
                        etSuperAppActivity.getText().toString().trim());
            }
        };
        etSuperAppPackage.addTextChangedListener(watcher);
        etSuperAppActivity.addTextChangedListener(watcher);
    }

    private void selectSuperAction(boolean locked, String action) {
        SuperDoubleTap.setAction(this, locked, action);
        appendLog("[超级双击] " + (locked ? "锁屏" : "解锁") + "时执行："
                + SuperDoubleTap.actionLabel(action));
        renderSuperDoubleTapPage();
    }

    private void renderSuperDoubleTapPage() {
        if (tvSuperToggle == null) {
            return;
        }
        boolean enabled = SuperDoubleTap.isEnabled(this);
        boolean xiaomi = SuperDoubleTap.isXiaomiDevice();
        tvSuperToggle.setText(enabled ? "已开启" : "已关闭");
        tvSuperToggle.setSelected(enabled);
        if (xiaomi) {
            tvSuperAssistantStatus.setText(enabled
                    ? "请在「语音助手 → 语音蓝牙唤起」中选择「我的X5s Pro」"
                    : "超级双击已关闭");
        } else if (enabled) {
            boolean def = SuperDoubleTap.isDefaultAssistant(this);
            tvSuperAssistantStatus.setText(def
                    ? "当前默认语音助手：我的X5s Pro（已生效）"
                    : "当前默认语音助手：未选择本应用 —— 点击下方按钮选择「我的X5s Pro」");
        } else {
            tvSuperAssistantStatus.setText("当前默认语音助手：超级双击已关闭");
        }
        if (tvSuperAssistantHint != null) {
            tvSuperAssistantHint.setText(xiaomi
                    ? "只需在系统设置「语音助手 → 语音蓝牙唤起」中选择「我的X5s Pro」。"
                    : "系统不允许应用自动把自身设为默认，需要在系统设置里手动选择「我的X5s Pro」"
                            + "（常见路径：设置 → 应用 → 默认应用 → 数字助理 / 默认语音助手）。");
        }
        btnSuperAssistantSettings.setText(xiaomi
                ? "去系统设置设置「语音蓝牙唤起」"
                : "去系统设置选择默认语音助手");
        btnSuperAssistantSettings.setVisibility(enabled ? View.VISIBLE : View.GONE);
        String unlockedAction = SuperDoubleTap.getAction(this, false);
        String lockedAction = SuperDoubleTap.getAction(this, true);
        chipSuperVolumeUp.setSelected(SuperDoubleTap.ACTION_VOLUME_UP.equals(unlockedAction));
        chipSuperVolumeDown.setSelected(SuperDoubleTap.ACTION_VOLUME_DOWN.equals(unlockedAction));
        chipSuperToggleLdac.setSelected(SuperDoubleTap.ACTION_TOGGLE_LDAC.equals(unlockedAction));
        chipSuperUnlockedOpenApp.setSelected(SuperDoubleTap.ACTION_OPEN_APP.equals(unlockedAction));
        chipSuperLockedVolumeUp.setSelected(SuperDoubleTap.ACTION_VOLUME_UP.equals(lockedAction));
        chipSuperLockedVolumeDown.setSelected(SuperDoubleTap.ACTION_VOLUME_DOWN.equals(lockedAction));
        chipSuperLockedToggleLdac.setSelected(SuperDoubleTap.ACTION_TOGGLE_LDAC.equals(lockedAction));
        llSuperOpenAppConfig.setVisibility(
                SuperDoubleTap.ACTION_OPEN_APP.equals(unlockedAction) ? View.VISIBLE : View.GONE);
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
        handleShortcutIntent(intent);
        if (!channel.isConnected() && !connecting && hasBtPermission()) {
            refresh();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        inForeground = true;
        ensureShortcutsPublished();
        renderSuperDoubleTapPage();
        // 首次进入由 onCreate 负责连接；之后每次从后台回到前台都自动重连/刷新，
        // 省掉手动点「刷新状态」（官方 APP 常会抢占 SPP 导致回来时连接已断）。
        if (firstResume) {
            firstResume = false;
            return;
        }
        if (!hasBtPermission()) {
            return;
        }
        reconnectAttempts = 0; // 回前台视为全新一轮重试
        if (!channel.isConnected()) {
            appendLog("回到前台，自动重新连接耳机");
        }
        refresh();
    }

    @Override
    protected void onStop() {
        super.onStop();
        inForeground = false;
        // 退到后台只停「重连」，不断开既有连接：
        // 空闲的 SPP socket 阻塞在 read() 上几乎不耗电，真正的耗电来自反复建链；
        // 保留连接可以让「切出去两三秒再回来」立刻恢复，不必重新握手。
        mainHandler.removeCallbacks(reconnectTask);
        reconnectAttempts = 0;
        if (!flashInProgress && !channel.isConnected() && !connecting) {
            // 后台期间连接已断：不在后台重试，回前台由 onResume → refresh 连一次
            appendLog("应用退到后台，后台期间不自动重连");
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (activeInstance != null && activeInstance.get() == this) {
            activeInstance = null;
        }
        mainHandler.removeCallbacks(reconnectTask);
        mainHandler.removeCallbacks(pendingAncTimeout);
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

