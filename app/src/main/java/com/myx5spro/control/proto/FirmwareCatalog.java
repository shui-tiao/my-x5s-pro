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

        Entry(String version, String buildId, String buildDate, String assetBin,
              String assetChangelog, String sha256, long fileSize) {
            this.version = version;
            this.buildId = buildId;
            this.buildDate = buildDate;
            this.assetBin = assetBin;
            this.assetChangelog = assetChangelog;
            this.sha256 = sha256;
            this.fileSize = fileSize;
        }

        /** 大小的人类可读文本，如 877 KB。 */
        public String sizeText() {
            return (fileSize / 1024) + " KB";
        }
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