package com.myx5spro.control.proto;

import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothCodecConfig;
import android.bluetooth.BluetoothCodecStatus;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.Intent;
import android.os.Parcelable;

import java.util.function.Consumer;

/**
 * 读取系统当前 A2DP 实际使用的音频编解码器。
 *
 * <p>公开 API 里没有「查询当前编解码器」的接口（{@code BluetoothA2dp#getCodecStatus}
 * 是 {@code @SystemApi}，要 BLUETOOTH_PRIVILEGED），因此按可用性依次尝试：
 *
 * <ol>
 *   <li>反射调用 {@code getCodecStatus}（部分 ROM 不拦，能直接拿到）；</li>
 *   <li>监听 {@code CODEC_CONFIG_CHANGED} 广播，从 {@code EXTRA_CODEC_STATUS} 读
 *       ——{@link BluetoothCodecStatus} 与 {@link BluetoothCodecStatus#EXTRA_CODEC_STATUS}
 *       在 Android 13 起已是公开 API，说明这条路径是有意开放给应用的；</li>
 *   <li>都拿不到时返回 null，界面据此隐藏标签；不用耳机侧 LDAC 开关做近似，
 *       开关为开并不代表当前音频链路真的跑在 LDAC 上。</li>
 * </ol>
 */
public final class CodecStatusReader {

    /** 编解码器配置变化广播（常量在 AOSP 里是 @SystemApi，但字符串稳定）。 */
    public static final String ACTION_CODEC_CONFIG_CHANGED =
            "android.bluetooth.a2dp.profile.action.CODEC_CONFIG_CHANGED";

    /** 广播里携带 {@link BluetoothCodecStatus} 的字段名（公开常量）。 */
    public static final String EXTRA_CODEC_STATUS = BluetoothCodecStatus.EXTRA_CODEC_STATUS;

    private CodecStatusReader() {
    }

    /** 从广播里解析编解码器名称；不是编解码器广播或解析失败返回 null。 */
    @SuppressWarnings("deprecation")
    public static String fromIntent(Intent intent) {
        if (intent == null) {
            return null;
        }
        try {
            Parcelable p = intent.getParcelableExtra(EXTRA_CODEC_STATUS);
            if (p instanceof BluetoothCodecStatus) {
                return describe((BluetoothCodecStatus) p);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 反射查询当前编解码器；拿不到时回调 null。 */
    public static void query(Context ctx, BluetoothDevice device, Consumer<String> cb) {
        if (ctx == null || device == null) {
            cb.accept(null);
            return;
        }
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) {
            cb.accept(null);
            return;
        }
        try {
            adapter.getProfileProxy(ctx, new BluetoothProfile.ServiceListener() {
                @Override
                public void onServiceConnected(int profile, BluetoothProfile proxy) {
                    String label = null;
                    try {
                        Object st = BluetoothA2dp.class
                                .getMethod("getCodecStatus", BluetoothDevice.class)
                                .invoke(proxy, device);
                        if (st instanceof BluetoothCodecStatus) {
                            label = describe((BluetoothCodecStatus) st);
                        }
                    } catch (Throwable ignored) {
                        // 隐藏 API 被拦（NoSuchMethod/SecurityException）：走广播兜底
                    }
                    try {
                        adapter.closeProfileProxy(BluetoothProfile.A2DP, proxy);
                    } catch (Throwable ignored) {
                    }
                    cb.accept(label);
                }

                @Override
                public void onServiceDisconnected(int profile) {
                    cb.accept(null);
                }
            }, BluetoothProfile.A2DP);
        } catch (Throwable e) {
            cb.accept(null);
        }
    }

    /** 把编解码器配置转成短标签，如 {@code LDAC · 96k · 24bit}。 */
    public static String describe(BluetoothCodecStatus status) {
        if (status == null) {
            return null;
        }
        BluetoothCodecConfig cfg;
        try {
            cfg = status.getCodecConfig();
        } catch (Throwable e) {
            return null;
        }
        if (cfg == null) {
            return null;
        }
        String name;
        int type;
        try {
            type = cfg.getCodecType();
            name = codecName(type);
        } catch (Throwable e) {
            return null;
        }
        if (name == null) {
            return null;
        }
        // 采样率与位深都是系统实际协商出来的值，缺哪项就省哪项，不补默认值
        StringBuilder sb = new StringBuilder(name);
        String rate = sampleRateText(cfg);
        if (rate != null) {
            sb.append(" · ").append(rate);
        }
        String bits = bitsText(cfg);
        if (bits != null) {
            sb.append(" · ").append(bits);
        }
        return sb.toString();
    }

    private static String codecName(int type) {
        switch (type) {
            case BluetoothCodecConfig.SOURCE_CODEC_TYPE_SBC:
                return "SBC";
            case BluetoothCodecConfig.SOURCE_CODEC_TYPE_AAC:
                return "AAC";
            case BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX:
                return "aptX";
            case BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX_HD:
                return "aptX HD";
            case BluetoothCodecConfig.SOURCE_CODEC_TYPE_LDAC:
                return "LDAC";
            case BluetoothCodecConfig.SOURCE_CODEC_TYPE_LC3:
                return "LC3";
            case BluetoothCodecConfig.SOURCE_CODEC_TYPE_OPUS:
                return "Opus";
            default:
                return null;
        }
    }

    private static String sampleRateText(BluetoothCodecConfig cfg) {
        try {
            switch (cfg.getSampleRate()) {
                case BluetoothCodecConfig.SAMPLE_RATE_44100:
                    return "44.1k";
                case BluetoothCodecConfig.SAMPLE_RATE_48000:
                    return "48k";
                case BluetoothCodecConfig.SAMPLE_RATE_88200:
                    return "88.2k";
                case BluetoothCodecConfig.SAMPLE_RATE_96000:
                    return "96k";
                case BluetoothCodecConfig.SAMPLE_RATE_176400:
                    return "176.4k";
                case BluetoothCodecConfig.SAMPLE_RATE_192000:
                    return "192k";
                default:
                    return null;
            }
        } catch (Throwable e) {
            return null;
        }
    }

    /** 位深：16 / 24 / 32bit；系统回报 NONE 时不显示。 */
    private static String bitsText(BluetoothCodecConfig cfg) {
        try {
            switch (cfg.getBitsPerSample()) {
                case BluetoothCodecConfig.BITS_PER_SAMPLE_16:
                    return "16bit";
                case BluetoothCodecConfig.BITS_PER_SAMPLE_24:
                    return "24bit";
                case BluetoothCodecConfig.BITS_PER_SAMPLE_32:
                    return "32bit";
                default:
                    return null;
            }
        } catch (Throwable e) {
            return null;
        }
    }
}