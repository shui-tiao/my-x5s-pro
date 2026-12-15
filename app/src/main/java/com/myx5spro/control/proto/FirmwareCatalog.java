package com.myx5spro.control.proto;

import android.content.Context;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 内置固件包目录。
 *
 * <p>固件来自官方 CDN 原始 {@code .bin}（带 742 字节 App 头），一个字节都不能改，
 * 否则耳机在 {@code 09 06} 阶段核对摘要时会拒绝。{@code sha256} 用于刷写前自检。
 *
 * <p>更新日志直接解析官方 {@code _changelog.xml} 的 zh-cn 段，保证与官方文案一致。
 */
public final class FirmwareCatalog {

    /** 单个固件包。 */
    public static final class Entry {
        public final String version;
        public final String buildId;
        public final String buildDate;
        public final String assetBin;
        public final String assetChangelog;
        public final String sha256;
        public final long fileSize;
        /** 用户从文件选择的自定义固件：数据不在 assets 里，由界面自行持有。 */
        public final boolean custom;
        /** 自定义固件的原始文件名，内置包为 null。 */
        public final String fileName;

        Entry(String version, String buildId, String buildDate, String assetBin,
              String assetChangelog, String sha256, long fileSize) {
            this(version, buildId, buildDate, assetBin, assetChangelog, sha256, fileSize,
                    false, null);
        }

        Entry(String version, String buildId, String buildDate, String assetBin,
              String assetChangelog, String sha256, long fileSize,
              boolean custom, String fileName) {
            this.version = version;
            this.buildId = buildId;
            this.buildDate = buildDate;
            this.assetBin = assetBin;
            this.assetChangelog = assetChangelog;
            this.sha256 = sha256;
            this.fileSize = fileSize;
            this.custom = custom;
            this.fileName = fileName;
        }

        /** 大小的人类可读文本，如 877 KB。 */
        public String sizeText() {
            return (fileSize / 1024) + " KB";
        }

        /** 是否已识别出版本号（自定义固件可能识别不出）。 */
        public boolean hasVersion() {
            return version != null && version.trim().length() > 0;
        }
    }

    /** App 头长度（0x2E6），设备进度里的 total 不含这段。 */
    public static final int APP_HEADER_SIZE = 742;
    /** App 头固定标识：00 01 00 88 00 00 00 E6 00 00 01 80。 */
    private static final byte[] HEADER_MAGIC = {
            0x00, 0x01, 0x00, (byte) 0x88, 0x00, 0x00, 0x00, (byte) 0xE6,
            0x00, 0x00, 0x01, (byte) 0x80
    };
    /** 头内包体长度的偏移（4 字节大端，不含 742 字节头）。 */
    private static final int OFF_BODY_LENGTH = 0xC0;
    private static final int OFF_BUILD_DATE = 0x90;
    private static final int OFF_BUILD_TIME = 0xA0;

    /** 自定义固件头解析结果。 */
    public static final class HeaderInfo {
        public final boolean valid;
        public final String buildDate;
        public final String buildTime;
        public final long bodyLength;
        public final String error;

        HeaderInfo(boolean valid, String buildDate, String buildTime, long bodyLength,
                   String error) {
            this.valid = valid;
            this.buildDate = buildDate;
            this.buildTime = buildTime;
            this.bodyLength = bodyLength;
            this.error = error;
        }
    }

    /**
     * 校验自定义固件文件是否符合官方镜像格式。
     *
     * <p>只做格式与自洽性检查：头标识、包体长度与文件大小是否吻合。
     * 真正的固件合法性由耳机在 {@code 09 06} 阶段核对摘要决定——格式不对的包
     * 会在校验阶段被设备拒绝，不会写进 Flash。
     */
    public static HeaderInfo parseHeader(byte[] data) {
        if (data == null) {
            return new HeaderInfo(false, null, null, 0, "文件读取失败");
        }
        if (data.length <= APP_HEADER_SIZE + 4096) {
            return new HeaderInfo(false, null, null, 0,
                    "文件太小（" + data.length + " 字节），不是完整固件包");
        }
        for (int i = 0; i < HEADER_MAGIC.length; i++) {
            if (data[i] != HEADER_MAGIC[i]) {
                return new HeaderInfo(false, null, null, 0,
                        "文件头标识不匹配，不是 X5s Pro 的固件包");
            }
        }
        long body = ((long) (data[OFF_BODY_LENGTH] & 0xFF) << 24)
                | ((long) (data[OFF_BODY_LENGTH + 1] & 0xFF) << 16)
                | ((long) (data[OFF_BODY_LENGTH + 2] & 0xFF) << 8)
                | (long) (data[OFF_BODY_LENGTH + 3] & 0xFF);
        long expect = body + APP_HEADER_SIZE;
        if (expect != data.length) {
            return new HeaderInfo(false, null, null, body,
                    "包体长度不自洽：头内声明 " + body + " 字节（合计 " + expect
                            + "），实际文件 " + data.length + " 字节，可能下载不完整或被改动");
        }
        return new HeaderInfo(true, readAscii(data, OFF_BUILD_DATE, 16),
                readAscii(data, OFF_BUILD_TIME, 16), body, null);
    }

    /** 读取定长 ASCII 字段，遇 0 截断。 */
    private static String readAscii(byte[] data, int off, int len) {
        int end = off;
        while (end < off + len && end < data.length && data[end] != 0) {
            end++;
        }
        return new String(data, off, Math.max(0, end - off)).trim();
    }

    /** 从文件名猜测版本号（如 X5sPro_1.1.64.2_v285088.bin → 1.1.64.2）；识别不出返回 ""。 */
    public static String guessVersion(String fileName) {
        if (fileName == null) {
            return "";
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3})")
                .matcher(fileName);
        return m.find() ? m.group(1) : "";
    }

    /** 构造一个自定义固件条目（数据由界面持有，不进 assets）。 */
    public static Entry custom(String fileName, String version, String buildDate,
                               long fileSize, String sha256) {
        return new Entry(version == null ? "" : version, "自定义", buildDate, null, null,
                sha256, fileSize, true, fileName);
    }

    private static final String DIR = "firmware/";

    private FirmwareCatalog() {
    }

    /** 全部内置固件，按版本从新到旧排序。 */
    public static List<Entry> all() {
        List<Entry> list = new ArrayList<>();
        list.add(new Entry("1.1.64.2", "v285088", "2024-01-23 14:21:45",
                DIR + "X5sPro_1.1.64.2_v285088.bin",
                DIR + "X5sPro_1.1.64.2_v285088_changelog.xml",
                "44ac533b0f9ec10e24ab822f531e92c4cb7c53642f115c3ffe4ca4a750619cb6",
                898000L));
        list.add(new Entry("1.1.63.2", "v228322", "2023-10-09 21:18:37",
                DIR + "X5sPro_1.1.63.2_v228322.bin",
                DIR + "X5sPro_1.1.63.2_v228322_changelog.xml",
                "e14c2cb6946bc4a623729cb0e8a8d246790567b76ee08a630e2c57a8739b8f41",
                998164L));
        list.add(new Entry("1.1.58.2", "v210423", "2023-08-23 21:11:06",
                DIR + "X5sPro_1.1.58.2_v210423.bin",
                DIR + "X5sPro_1.1.58.2_v210423_changelog.xml",
                "9315935aea2558827d2e7fbcf5d117cc9cdc51bc2f62edd75f3b8e716284067c",
                996916L));
        Collections.sort(list, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                return compareVersion(b.version, a.version);
            }
        });
        return list;
    }

    /** 解析官方更新日志的 zh-cn 段落；失败时返回空列表。 */
    public static List<String> changelog(Context ctx, Entry entry) {
        List<String> lines = new ArrayList<>();
        try (InputStream in = ctx.getAssets().open(entry.assetChangelog)) {
            XmlPullParser parser = XmlPullParserFactory.newInstance().newPullParser();
            parser.setInput(in, "UTF-8");
            boolean inZh = false;
            boolean inFeatures = false;
            int event = parser.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                String name = parser.getName();
                if (event == XmlPullParser.START_TAG) {
                    if ("language".equals(name)) {
                        inZh = "zh-cn".equals(parser.getAttributeValue(null, "name"));
                    } else if ("features".equals(name) && inZh) {
                        inFeatures = true;
                    } else if ("feature".equals(name) && inZh && inFeatures) {
                        String text = parser.nextText();
                        if (text != null && text.trim().length() > 0) {
                            lines.add(text.trim());
                        }
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    if ("language".equals(name)) {
                        inZh = false;
                    } else if ("features".equals(name)) {
                        inFeatures = false;
                    }
                }
                event = parser.next();
            }
        } catch (Exception ignored) {
            // 资源缺失或 XML 异常时由界面显示「暂无更新日志」
        }
        return lines;
    }

    /** 读取内置固件包；调用方负责关闭流。 */
    public static InputStream openBin(Context ctx, Entry entry) throws Exception {
        return ctx.getAssets().open(entry.assetBin);
    }

    // ------------------------------------------------------------ 版本号工具

    /** "1.1.64.2" → [1,1,64,2]；非法段按 0 处理。 */
    public static int[] parseVersion(String v) {
        int[] out = new int[4];
        if (v == null) {
            return out;
        }
        String[] parts = v.trim().split("\\.");
        for (int i = 0; i < out.length && i < parts.length; i++) {
            try {
                out[i] = Integer.parseInt(parts[i].replaceAll("[^0-9]", ""));
            } catch (NumberFormatException ignored) {
                out[i] = 0;
            }
        }
        return out;
    }

    /** 比较两个版本串，a &gt; b 返回正数。 */
    public static int compareVersion(String a, String b) {
        int[] x = parseVersion(a);
        int[] y = parseVersion(b);
        for (int i = 0; i < 4; i++) {
            if (x[i] != y[i]) {
                return x[i] - y[i];
            }
        }
        return 0;
    }

    /**
     * 计算 {@code 09 01} 要上报的版本串。
     *
     * <p>设备规则：上报版本必须高于当前版本；固件包本体才是真正写入的内容，
     * 上报串既不持久化，也不与包内容比对（官方实测：报 1.1.99.9 成功刷入 1.1.63.2）。
     *
     * <p>1.1.63.2 真机实测：上报与当前版本完全相同的 {@code 1.1.63.2} 会被设备以
     * 109003（版本串不被接受）直接拒绝；而同一台设备此前用 {@code 1.1.99.9}
     * 走过官方完整流程。因此这里不再上报目标版本本身，而是保留当前版本前两段、
     * 末两段抬到 99.9，始终报一个严格更高的版本；若当前已是 1.1.99.x，
     * 再抬到 99.99，避免相等。
     */
    public static String otaReportVersion(String current) {
        if (current == null || current.trim().length() == 0) {
            return "1.1.99.9";
        }
        int[] c = parseVersion(current);
        String candidate = c[0] + "." + c[1] + ".99.9";
        if (compareVersion(candidate, current) <= 0) {
            candidate = c[0] + "." + c[1] + ".99.99";
        }
        return candidate;
    }

    /** 跨大版本判断（首段不同视为跨代，降级风险高，界面需额外警告）。 */
    public static boolean crossMajor(String target, String current) {
        if (current == null || current.trim().length() == 0) {
            return false;
        }
        int[] t = parseVersion(target);
        int[] c = parseVersion(current);
        return t[0] != c[0];
    }
}