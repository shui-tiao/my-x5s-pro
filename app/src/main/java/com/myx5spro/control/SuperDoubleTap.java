package com.myx5spro.control;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.voice.VoiceInteractionService;
import android.widget.Toast;

import java.util.Locale;

import androidx.core.content.ContextCompat;

import com.myx5spro.control.proto.EarbudCommands;
import com.myx5spro.control.proto.SppChannel;

/**
 * 超级双击：把本应用声明为系统默认语音助手，耳机双击「语音助手」时由系统唤起本应用，
 * 再执行用户选定的动作（调高音量 / 调低音量 / 切换 LDAC）。
 */
public final class SuperDoubleTap {
    private static final String TAG = "SuperDoubleTap";

    private static final String PREFS = "earbud_prefs";
    private static final String KEY_ENABLED = "super_double_tap_enabled";
    private static final String KEY_ACTION = "super_double_tap_action";
    private static final String KEY_LAST_ADDRESS = "last_device_address";
    private static final String KEY_LAST_LDAC = "last_ldac_on";

    public static final String ACTION_VOLUME_UP = "volume_up";
    public static final String ACTION_VOLUME_DOWN = "volume_down";
    public static final String ACTION_TOGGLE_LDAC = "toggle_ldac";
    private static final String[] ACTIONS = {
            ACTION_VOLUME_UP, ACTION_VOLUME_DOWN, ACTION_TOGGLE_LDAC
    };

    private SuperDoubleTap() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_ENABLED, false);
    }

    public static String getAction(Context ctx) {
        String a = prefs(ctx).getString(KEY_ACTION, ACTION_VOLUME_UP);
        for (String s : ACTIONS) {
            if (s.equals(a)) {
                return a;
            }
        }
        return ACTION_VOLUME_UP;
    }

    public static void setAction(Context ctx, String action) {
        boolean ok = false;
        for (String s : ACTIONS) {
            if (s.equals(action)) {
                ok = true;
                break;
            }
        }
        if (!ok) {
            return;
        }
        prefs(ctx).edit().putString(KEY_ACTION, action).apply();
    }

    public static String actionLabel(String action) {
        if (ACTION_VOLUME_DOWN.equals(action)) {
            return "调低音量";
        }
        if (ACTION_TOGGLE_LDAC.equals(action)) {
            return "切换 LDAC";
        }
        return "调高音量";
    }

    /** 保存总开关并同步语音助手组件的启用状态。 */
    public static void setEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, enabled).apply();
        applyComponentState(ctx, enabled);
    }

    /** 按偏好恢复组件状态（应用升级/重启后保持与开关一致）。 */
    public static void syncComponents(Context ctx) {
        applyComponentState(ctx, isEnabled(ctx));
    }

    private static void applyComponentState(Context ctx, boolean enabled) {
        PackageManager pm = ctx.getPackageManager();
        int state = enabled
                ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        for (Class<?> c : new Class<?>[]{SuperDoubleTapVoiceService.class, SuperDoubleTapSessionService.class, SuperDoubleTapRecognitionService.class, SuperDoubleTapAssistActivity.class}) {
            try {
                pm.setComponentEnabledSetting(new ComponentName(ctx, c), state,
                        PackageManager.DONT_KILL_APP);
            } catch (Exception ignored) {
            }
        }
    }

    /** 是否为小米 MIUI / HyperOS 设备。 */
    public static boolean isXiaomiDevice() {
        String manufacturer = Build.MANUFACTURER;
        if (manufacturer != null) {
            String m = manufacturer.toLowerCase(Locale.ROOT);
            if (m.contains("xiaomi") || m.contains("redmi") || m.contains("poco")) {
                return true;
            }
        }
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            java.lang.reflect.Method get = sp.getMethod("get", String.class, String.class);
            for (String key : new String[]{"ro.miui.ui.version.name", "ro.mi.os.version.name"}) {
                Object v = get.invoke(null, key, "");
                if (v instanceof String && !((String) v).isEmpty()) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** 当前默认语音助手是否为本应用。 */
    public static boolean isDefaultAssistant(Context ctx) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                ComponentName cn = new ComponentName(ctx, SuperDoubleTapVoiceService.class);
                if (VoiceInteractionService.isActiveService(ctx, cn)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            String s = Settings.Secure.getString(ctx.getContentResolver(), "voice_interaction_service");
            if (s != null && !s.isEmpty()) {
                ComponentName cn = ComponentName.unflattenFromString(s);
                if (cn != null && ctx.getPackageName().equals(cn.getPackageName())) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        // Android 10+ 默认助手由 RoleManager 的 ASSISTANT 角色持有，系统会写入 assistant 设置项
        try {
            String a = Settings.Secure.getString(ctx.getContentResolver(), "assistant");
            if (a != null && (a.equals(ctx.getPackageName())
                    || a.startsWith(ctx.getPackageName() + "/"))) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static int lastLdac(Context ctx) {
        return prefs(ctx).getInt(KEY_LAST_LDAC, EarbudCommands.SWITCH_OFF);
    }

    public static void cacheLdac(Context ctx, int value) {
        if (value == EarbudCommands.SWITCH_ON || value == EarbudCommands.SWITCH_OFF) {
            prefs(ctx).edit().putInt(KEY_LAST_LDAC, value).apply();
        }
    }

    /**
     * 执行超级双击动作。callback 在主线程调用，用于会话结束。
     */
    public static void execute(Context ctx, String action, Runnable callback) {
        if (ACTION_VOLUME_UP.equals(action) || ACTION_VOLUME_DOWN.equals(action)) {
            boolean up = ACTION_VOLUME_UP.equals(action);
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        up ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER,
                        AudioManager.FLAG_SHOW_UI);
            }
            if (callback != null) {
                callback.run();
            }
            return;
        }
        if (ACTION_TOGGLE_LDAC.equals(action)) {
            MainActivity act = MainActivity.getActiveInstance();
            if (act != null) {
                new Handler(Looper.getMainLooper()).post(() -> {
                    act.handleSuperDoubleTapLdac();
                    if (callback != null) {
                        callback.run();
                    }
                });
            } else {
                toggleLdacCold(ctx, callback);
            }
            return;
        }
        if (callback != null) {
            callback.run();
        }
    }

    private static void toast(Context ctx, String msg) {
        try {
            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
        }
    }

    /** 主界面不在时（进程里没有 Activity），自己建立一次 SPP 连接查询并切换 LDAC。 */
    private static void toggleLdacCold(Context ctx, Runnable done) {
        if (Build.VERSION.SDK_INT >= 31
                && ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            toast(ctx, "超级双击：请先打开应用并授予蓝牙权限");
            if (done != null) {
                done.run();
            }
            return;
        }
        SharedPreferences sp = prefs(ctx);
        String addr = sp.getString(KEY_LAST_ADDRESS, null);
        if (addr == null || addr.isEmpty()) {
            toast(ctx, "超级双击：请先打开应用连接一次耳机");
            if (done != null) {
                done.run();
            }
            return;
        }
        BluetoothAdapter adapter;
        BluetoothDevice device;
        try {
            adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null || !adapter.isEnabled()) {
                toast(ctx, "超级双击：蓝牙未开启");
                if (done != null) {
                    done.run();
                }
                return;
            }
            device = adapter.getRemoteDevice(addr);
        } catch (Exception e) {
            toast(ctx, "超级双击：无法访问蓝牙");
            if (done != null) {
                done.run();
            }
            return;
        }
        new LdacColdRunner(ctx, done).start(device);
    }

    /** 冷启动时的一次性 LDAC 切换：连接 → 握手 → 查询当前状态 → 反转写入。 */
    private static final class LdacColdRunner implements SppChannel.Listener {
        private final Context ctx;
        private final Runnable done;
        private final Handler h = new Handler(Looper.getMainLooper());
        private final SppChannel channel = new SppChannel();
        private boolean finished;
        private boolean sent;

        LdacColdRunner(Context ctx, Runnable done) {
            this.ctx = ctx;
            this.done = done;
        }

        void start(BluetoothDevice device) {
            channel.setListener(this);
            h.postDelayed(() -> {
                if (!finished && !sent) {
                    toast(ctx, "超级双击：连接耳机超时");
                    finish();
                }
            }, 10000L);
            toast(ctx, "超级双击：正在连接耳机…");
            try {
                channel.connect(device);
            } catch (Exception e) {
                toast(ctx, "超级双击：连接耳机失败");
                finish();
            }
        }

        private void finish() {
            if (finished) {
                return;
            }
            finished = true;
            h.removeCallbacksAndMessages(null);
            try {
                channel.disconnectQuiet();
            } catch (Exception ignored) {
            }
            if (done != null) {
                done.run();
            }
        }

        private void applyToggle(boolean turnOn) {
            if (finished || sent) {
                return;
            }
            sent = true;
            try {
                channel.sendRawQuiet(EarbudCommands.ldacSetFrame(turnOn));
            } catch (Exception ignored) {
            }
            cacheLdac(ctx, turnOn ? EarbudCommands.SWITCH_ON : EarbudCommands.SWITCH_OFF);
            toast(ctx, turnOn ? "超级双击：已开启 LDAC" : "超级双击：已关闭 LDAC");
            h.postDelayed(this::finish, 700L);
        }

        @Override
        public void onConnected(String deviceName) {
            byte[][] hs = EarbudCommands.handshakeFrames();
            for (int i = 0; i < hs.length; i++) {
                final byte[] f = hs[i];
                h.postDelayed(() -> {
                    if (!finished) {
                        channel.sendRawQuiet(f);
                    }
                }, i * 250L);
            }
            long queryAt = hs.length * 250L + 300L;
            h.postDelayed(() -> {
                if (!finished) {
                    channel.sendRawQuiet(EarbudCommands.ldacQueryFrame());
                }
            }, queryAt);
            // 查询无应答时用上次缓存的状态兜底反转
            h.postDelayed(() -> {
                if (!finished && !sent) {
                    applyToggle(lastLdac(ctx) != EarbudCommands.SWITCH_ON);
                }
            }, queryAt + 1800L);
        }

        @Override
        public void onDisconnected(String reason) {
            if (finished || sent) {
                if (!finished) {
                    finish();
                }
                return;
            }
            toast(ctx, "超级双击：无法连接耳机");
            finish();
        }

        @Override
        public void onFrame(byte[] payload) {
            if (finished || sent) {
                return;
            }
            EarbudCommands.Property prop = EarbudCommands.parseProperty(payload);
            if (prop != null && prop.value >= 0
                    && prop.serviceIndex == EarbudCommands.AUDIO_SERVICE_INDEX
                    && prop.propertyIndex == EarbudCommands.LDAC_PROPERTY_INDEX) {
                applyToggle(prop.value != EarbudCommands.SWITCH_ON);
            }
        }

        @Override
        public void onLog(String msg) {
        }
    }
}
