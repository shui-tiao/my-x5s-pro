package com.myx5spro.control.proto;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 子命令枚举结果整理。
 *
 * <p>真机扫描 2B 01..2B 8F（payload {@code 2B xx 01 00}）得到的应答：
 * <pre>
 *   2B 04 -> 2B 04 02 01 00
 *   2B 09 -> 2B 09 01 01 00 02 01 00
 *   2B 0A -> 2B 0A 01 40 &lt;64字节序列号&gt; 02 04 00 00 00 00 03 03 '082' 04 03 '501' 05 04 'USFY' 06 05 '1.0.0'
 *   2B 0B -> 2B 0B 01 20 &lt;32字节&gt;
 *   2B 0C -> 2B 0C 01 04 63 0C 67 27 02 04 00 00 00 01
 *   2B 0D -> 2B 0D 03 01 05 02 20 &lt;32字节&gt;
 *   2B 10 -> 2B 10 7F 04 00 01 86 A0
 *   2B 11 -> 2B 11 01 01 01
 *   2B 18 -> 2B 18 03 01 00
 *   2B 19 -> 2B 19 01 01 02 02 01 02
 *   2B 25 -> 2B 25 01 01 00 02 01 00
 *   2B 2A -> 2B 2A 01 02 03 00            （降噪模式当前值）
 *   2B 73 -> 2B 73 01 01 01 7F 04 FF FF FF FF
 *   2B 74 -> 2B 74 01 01 01 02 01 01
 *   2B 76 -> 2B 76 01 01 00 02 01 00
 * </pre>
 *
 * <p>注意：{@code 2B 0A} 的 tag6（实测 {@code 1.0.0}）<b>不是</b> OTA 固件版本，
 * 而是软件基版本；刷机要用的是 {@code 01 07} 能力清单里的 tag7（如 {@code 1.1.64.2}），
 * 与官方重连后核对版本的口径一致。
 */
public final class CommandCatalog {

    private CommandCatalog() {
    }

    /** OTA 固件版本形态：四段数字，如 1.1.64.2。 */
    private static final Pattern FIRMWARE_VERSION =
            Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");

    private static boolean isFirmwareVersion(String s) {
        return s != null && FIRMWARE_VERSION.matcher(s).matches();
    }

    /** 把子命令扫描报告折叠成「2B xx => 应答」的摘要行。 */
    public static String summarize(String report) {
        return report;
    }

    /**
     * 解析 {@code 2B 0A} 设备身份：tag3=配色代号、tag4=型号代号、tag5=prodId、tag6=软件基版本。
     * 固件版本不在这里，见 {@link #parseVersionInfo}。
     */
    public static void parseIdentity(byte[] payload, EarbudState st, StringBuilder diag) {
        if (payload.length < 3 || (payload[0] & 0xFF) != 0x2B || (payload[1] & 0xFF) != 0x0A) {
            return;
        }
        List<MbbProtocol.Tlv> tlvs = MbbProtocol.parseTlvs(payload, 2);
        diag.append("IDENTITY TLV=").append(tlvs);
        for (MbbProtocol.Tlv t : tlvs) {
            String s = ascii(t.value);
            switch (t.tag) {
                case 3:
                    st.color = s;
                    break;
                case 4:
                    st.model = s;
                    break;
                case 5:
                    st.prodId = s;
                    break;
                default:
                    // 兜底：某些固件把版本塞在别的 tag，只认四段数字，避免把 1.0.0 当固件版本
                    if (isFirmwareVersion(s)) {
                        st.firmwareVersion = s;
                        diag.append(" 固件=").append(s);
                    }
                    break;
            }
        }
    }

    /**
     * 解析 {@code 01 07} 能力清单里的固件版本（tag7）。
     *
     * <p>官方 App 刷写完成重启后也是发 {@code 01 07} 读回版本核对，因此这是 OTA 的唯一权威来源。
     */
    public static void parseVersionInfo(byte[] payload, EarbudState st, StringBuilder diag) {
        if (payload.length < 4 || (payload[0] & 0xFF) != 0x01 || (payload[1] & 0xFF) != 0x07) {
            return;
        }
        List<MbbProtocol.Tlv> tlvs = MbbProtocol.parseTlvs(payload, 2);
        for (MbbProtocol.Tlv t : tlvs) {
            if (t.tag != 7) {
                continue;
            }
            String s = ascii(t.value);
            if (isFirmwareVersion(s) && !s.equals(st.firmwareVersion)) {
                st.firmwareVersion = s;
                diag.append("固件版本=").append(s).append("（01 07 tag7）");
            }
        }
    }

    private static String ascii(byte[] value) {
        return new String(value, java.nio.charset.StandardCharsets.US_ASCII)
                .replace("\0", "").trim();
    }
}