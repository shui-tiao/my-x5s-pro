package com.myx5spro.control.proto;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.TimeUnit;

/**
 * 固件刷写引擎（SID {@code 0x09} 命令族）。
 *
 * <p>协议来自官方 App {@code com.hihonor.magichome} 的抓包/反编译与《X5sPro 固件刷机功能开发交接》
 * 文档（参考实现已在真机跑通），本类按该文档逐帧实现。耳机是主动方，按窗口（{@code 09 03}）
 * 索要数据，App 只负责搬运。
 *
 * <p>流程：{@code 09 01} 报目标版本协商 → {@code 09 02} 取参数 → {@code 09 09} 报前台
 * → 循环应答 {@code 09 03} 窗口并按 {@code maxPkt-9} 分片发 {@code 09 04}
 * → 收到 {@code 09 06} 回裸 {@code 09 06} 确认 → 设备写 Flash 后自行重启。
 *
 * <p>关键约束（全部来自真机实测，破坏任一条都会失败）：
 * <ul>
 *   <li>耳机必须在充电盒内且盒盖开启，否则 109005；</li>
 *   <li>{@code 09 01} 上报的版本串必须 ≥ 当前版本，否则 109019（降级靠报高版本绕过）；</li>
 *   <li>包体必须是官方原始 {@code .bin}，一个字节都不能改；</li>
 *   <li>{@code seq} 每个 {@code 09 03} 窗口从 0 重新计数；</li>
 *   <li>必须边收边发（读写线程分离），单线程「写完再读」在大包上会死锁。</li>
 * </ul>
 */
public class FirmwareFlasher {

    public static final int ERR_OK = 100000;
    public static final int ERR_NOT_IN_CASE = 109005;
    public static final int ERR_DOWNGRADE = 109019;
    public static final int ERR_BAD_VERSION = 109003;

    /** 刷写回调，全部在主线程触发。 */
    public interface Callback {
        /** 阶段文案，如「正在协商…」。 */
        void onStage(String stage);

        /** 设备上报的进度；total 为包体长度（不含 742 字节 App 头）。 */
        void onProgress(int percent, long recv, long total);

        /** {@code 09 06} 已通过、设备开始写 Flash：此后禁止取消（中断写入可能损坏固件）。 */
        void onWriting();

        void onLog(String msg);

        /** 流程结束（成功 / 失败 / 取消），只会回调一次。 */
        void onFinished(boolean success, boolean cancelled, String message);
    }

    private static final int CMD_OTA = 0x09;
    private static final int SUB_REQUEST = 0x01;
    private static final int SUB_PARAM = 0x02;
    private static final int SUB_WINDOW = 0x03;
    private static final int SUB_DATA = 0x04;
    private static final int SUB_PROGRESS = 0x05;
    private static final int SUB_VERIFY = 0x06;
    private static final int SUB_FAIL = 0x07;
    private static final int SUB_CANCEL = 0x08;
    private static final int SUB_FOREGROUND = 0x09;

    private final SppChannel channel;
    private final byte[] firmware;
    private final String reportVersion;
    private final Callback callback;
    private final android.os.Handler main =
            new android.os.Handler(android.os.Looper.getMainLooper());

    private final java.util.concurrent.LinkedBlockingDeque<byte[]> inbox =
            new java.util.concurrent.LinkedBlockingDeque<>(256);
    private final SppChannel.FrameSink sink = this::offerFrame;

    private volatile boolean cancelled;
    private volatile boolean finished;
    /** 已收到 09 06 校验通过：设备正在写 Flash，取消会被拒绝。 */
    private volatile boolean writing;
    private volatile long sentBytes;
    /** 设备已请求到的最大字节偏移：用于确认「数据确实发完」后才接受 09 06。 */
    private long coveredBytes;
    /** 设备主动报的错误码（109005/109019/109003 等），-1 表示无。 */
    private int failureCode = -1;
    /** 进度只增不减，避免设备 09 05 与本地估算来回跳。 */
    private int lastPercent;
    /** 设备用 bitmap 声明「这些分片已存在」的断点续传模式：此时不能用连续覆盖判断 09 06。 */
    private boolean resumeMode;
    /** 收到 09 06 的时刻：用于兜底解除「写入中」界面锁定。 */
    private long writingStartedAt;

    public FirmwareFlasher(SppChannel channel, byte[] firmware, String reportVersion,
                           Callback callback) {
        this.channel = channel;
        this.firmware = firmware;
        this.reportVersion = reportVersion;
        this.callback = callback;
    }

    /** 启动刷写（内部起工作线程，不阻塞调用方）。 */
    public void start() {
        Thread t = new Thread(this::run, "FirmwareFlasher");
        t.setDaemon(true);
        t.start();
    }

    /** 请求取消：发 {@code 09 08} 并结束。设备已开始写 Flash 后拒绝取消。 */
    public void cancel() {
        if (finished || writing || cancelled) {
            return;
        }
        cancelled = true;
        channel.sendRaw(frame(SUB_CANCEL));
        channel.sendRaw(frame(SUB_FOREGROUND, 0x01, 0x01, 0x00));
    }

    /** 设备是否已进入写 Flash 阶段（此时取消可能损坏固件）。 */
    public boolean isWriting() {
        return writing;
    }

    // ------------------------------------------------------------ 主流程

    private void run() {
        channel.addFrameSink(sink);
        channel.setOtaExclusive(true);
        try {
            if (!channel.isConnected()) {
                finish(false, false, "耳机未连接");
                return;
            }
            if (cancelled) {
                finish(false, true, "已取消");
                return;
            }
            // OTA 专用会话握手：参考工具实测必须先发 01 3F / 01 40，
            // 只发普通 devType(01 3E) 时，部分固件会对 09 01 回 109003。
            channel.sendRaw(EarbudCommands.otaHandshakeOpen());
            sleep(150);
            channel.sendRaw(EarbudCommands.otaHandshakeConfirm());
            sleep(250);

            stage("正在协商升级…");
            byte[] request = otaRequestFrame(reportVersion);
            log("09 01 上报版本 " + reportVersion + "，请求帧 " + hex(request));
            channel.sendRaw(request);
            int code = awaitRequestAck(9000);
            if (cancelled) {
                finish(false, true, "已取消");
                return;
            }
            if (code != ERR_OK) {
                if (code == ERR_BAD_VERSION) {
                    finish(false, false, "设备拒绝上报版本 " + reportVersion
                            + "（109003，版本串格式/版本不被接受）");
                } else {
                    finish(false, false, describeCode(code));
                }
                return;
            }

            stage("正在读取刷写参数…");
            channel.sendRaw(frame(SUB_PARAM));
            int[] params = awaitParams(6000);
            if (cancelled) {
                finish(false, true, "已取消");
                return;
            }
            if (params == null) {
                finish(false, false, describeCode(failureCode));
                return;
            }
            int waitWindowSec = params[0] > 0 ? params[0] : 150;
            int waitVerifySec = params[1] > 0 ? params[1] : 60;
            int maxPacket = params[2] > 0 ? params[2] : 980;
            int chunk = Math.max(64, maxPacket - 9);
            log("参数：窗口超时 " + waitWindowSec + "s，校验超时 " + waitVerifySec
                    + "s，包长 " + maxPacket + "，分片 " + chunk + " 字节");

            channel.sendRaw(frame(SUB_FOREGROUND, 0x01, 0x01, 0x01));
            stage("正在传输固件…");
            transfer(chunk, waitWindowSec, waitVerifySec);
        } catch (InterruptedException e) {
            finish(false, true, "已取消");
        } catch (Exception e) {
            finish(false, false, "刷写异常：" + e.getMessage());
        } finally {
            channel.removeFrameSink(sink);
            channel.setOtaExclusive(false);
        }
    }

    /** 传输阶段主循环：全部由设备窗口驱动。 */
    private void transfer(int chunk, int waitWindowSec, int waitVerifySec)
            throws InterruptedException {
        boolean verified = false;
        long verifyAt = 0;
        long lastFrameAt = System.currentTimeMillis();
        long lastSentAt = System.currentTimeMillis();

        while (!cancelled) {
            if (writing && System.currentTimeMillis() - writingStartedAt > 4 * 60 * 1000L) {
                // 兜底：设备迟迟不重启也别把界面永久锁死（写入结果仍需重连核对）
                finish(true, false, "设备仍在写入（已超过 4 分钟），请重启后连接核对版本");
                return;
            }
            if (!channel.isConnected()) {
                if (verified) {
                    // 校验通过后设备自行写 Flash 并重启，断链属正常收尾
                    finish(true, false, "校验通过，耳机正在写入并重启");
                } else {
                    finish(false, false, "与耳机的连接已断开，刷写中断（如耳机仍在盒内可重试）");
                }
                return;
            }
            byte[] p = inbox.poll(400, TimeUnit.MILLISECONDS);
            if (p == null) {
                long now = System.currentTimeMillis();
                if (verified) {
                    if (now - verifyAt > 2500) {
                        // 校验通过后设备静默写入 Flash 并重启，视为成功
                        main.post(() -> callback.onProgress(100,
                                firmware.length, firmware.length));
                        finish(true, false, "校验通过，设备正在写入");
                        return;
                    }
                } else if (coveredBytes >= firmware.length
                        && now - lastSentAt > waitVerifySec * 1000L) {
                    finish(false, false, "数据已发完，但耳机在 " + waitVerifySec
                            + " 秒内未回校验结果（可能已断开）");
                    return;
                } else if (now - lastFrameAt > waitWindowSec * 1000L) {
                    finish(false, false, "等待耳机请求数据超时（" + waitWindowSec + " 秒）");
                    return;
                }
                continue;
            }
            if (p.length < 2) {
                continue;
            }

            lastFrameAt = System.currentTimeMillis();
            switch (p[1] & 0xFF) {
                case SUB_WINDOW: {
                    Reply r = sendWindow(p, chunk);
                    lastSentAt = System.currentTimeMillis();
                    if (r.sent > 0 && r.progress >= 0) {
                        reportProgress(r.progress, r.recv, r.total);
                    }
                    break;
                }
                case SUB_PROGRESS: {
                    List<MbbProtocol.Tlv> tlvs = MbbProtocol.parseTlvs(p, 2);
                    long total = -1;
                    long recv = -1;
                    for (MbbProtocol.Tlv t : tlvs) {
                        if (t.tag == 1 && t.value.length == 4) {
                            total = readU32(t.value, 0);
                        } else if (t.tag == 2 && t.value.length == 4) {
                            recv = readU32(t.value, 0);
                        }
                    }
                    if (total > 0 && recv >= 0) {
                        int pc = (int) Math.min(100, recv * 100 / total);
                        // 设备上报的 total 不含 742 字节 App 头，与整包长度差 1 KB；
                        // 界面统一按整包长度显示，按比例把设备进度折算过来，避免 975/974 来回跳
                        long shown = sentBytes;
                        long scaled = recv * firmware.length / total;
                        if (scaled > shown) {
                            shown = scaled;
                        }
                        reportProgress(pc, shown, firmware.length);
                    }
                    break;
                }
                case SUB_VERIFY: {
                    // 只认 09 06 01 01 01（校验通过）；其余形态视为回显，忽略
                    boolean passed = p.length >= 5 && (p[2] & 0xFF) == 0x01
                            && (p[3] & 0xFF) == 0x01 && (p[4] & 0xFF) == 0x01;
                    if (!passed) {
                        break;
                    }
                    // 安全闸：数据没覆盖到包尾就来的「校验通过」不可信，不置成功标志；
                    // 断点续传（bitmap 非 0）时设备本就有前段数据，不能用连续覆盖判断
                    if (!resumeMode && coveredBytes < firmware.length - 2048) {
                        log("忽略提前到达的 09 06（已覆盖 " + coveredBytes + "/"
                                + firmware.length + "）");
                        break;
                    }
                    // 设备会连发 2–3 次，每次都必须回裸 09 06
                    channel.sendRaw(frame(SUB_VERIFY));
                    if (!verified) {
                        verified = true;
                        // 从这里开始设备在写 Flash，09 08 可能导致写入中断，禁止取消
                        writing = true;
                        writingStartedAt = System.currentTimeMillis();
                        verifyAt = System.currentTimeMillis();
                        stage("校验通过，耳机正在写入固件…");
                        main.post(callback::onWriting);
                    } else {
                        verifyAt = System.currentTimeMillis();
                    }
                    break;
                }
                case SUB_FAIL: {
                    int code = -1;
                    if (p.length >= 8 && (p[2] & 0xFF) == 0x7F && (p[3] & 0xFF) == 0x04) {
                        code = (int) readU32(p, 4);
                    }
                    finish(false, false, "刷写失败：" + describeCode(code));
                    return;
                }
                case SUB_CANCEL: {
                    // 设备侧取消升级
                    finish(false, false, "耳机侧已取消升级");
                    return;
                }
                case SUB_FOREGROUND: {
                    // 09 09 回执（App 前后台状态确认），无需处理
                    break;
                }
                case 0x0A: {
                    // 09 0A 01 01 01 放行确认，官方 App 同样忽略
                    break;
                }
                default:
                    break;
            }
        }
        finish(false, true, "已取消");
    }

    /** 进度只增不减：设备 09 05 与本地按已发字节的估算可能交替到达。 */
    private void reportProgress(int percent, long recv, long total) {
        int pc = Math.max(0, Math.min(100, percent));
        if (pc < lastPercent) {
            pc = lastPercent;
        }
        lastPercent = pc;
        final int fpc = pc;
        main.post(() -> callback.onProgress(fpc, recv, total));
    }

    /** 单个窗口应答结果。 */
    private static final class Reply {
        final long sent;
        final int progress;
        final long recv;
        final long total;

        Reply(long sent, int progress, long recv, long total) {
            this.sent = sent;
            this.progress = progress;
            this.recv = recv;
            this.total = total;
        }
    }

    /** 处理 {@code 09 03} 窗口：按 971 字节切片逐片下发，seq 每窗口从 0 起。 */
    private Reply sendWindow(byte[] p, int chunk) {
        List<MbbProtocol.Tlv> tlvs = MbbProtocol.parseTlvs(p, 2);
        long off = -1;
        long len = -1;
        byte[] bitmap = null;
        for (MbbProtocol.Tlv t : tlvs) {
            if (t.tag == 1 && t.value.length == 4) {
                off = readU32(t.value, 0);
            } else if (t.tag == 2 && t.value.length == 4) {
                len = readU32(t.value, 0);
            } else if (t.tag == 3) {
                bitmap = t.value;
            }
        }
        if (off < 0 || len <= 0) {
            return new Reply(0, -1, 0, 0);
        }
        long end = Math.min(off + len, firmware.length);
        if (off > firmware.length) {
            log("设备请求了超出固件范围的窗口：" + off + "/" + len + "，已忽略");
            return new Reply(0, -1, 0, 0);
        }
        if (bitmap != null) {
            for (byte b : bitmap) {
                if (b != 0) {
                    resumeMode = true;
                    break;
                }
            }
        }
        int seq = 0;
        long sent = 0;
        int chunkIndex = 0;
        // 只把「连续覆盖」计入已覆盖字节：bitmap 跳过的分片说明设备此前已收到，同样算覆盖；
        // 设备若报来一个越界/空洞窗口，不能让它把 coveredBytes 抬到包尾（否则可能误判 09 06 合法）
        if (off <= coveredBytes && end > coveredBytes) {
            coveredBytes = end;
        }
        for (long pos = off; pos < end; chunkIndex++) {
            int n = (int) Math.min(chunk, end - pos);
            boolean skip = false;
            if (bitmap != null && bitmap.length > 0) {
                int bit = chunkIndex;
                if (bit / 8 < bitmap.length) {
                    skip = ((bitmap[bit / 8] >> (bit % 8)) & 0x01) != 0;
                }
            }
            if (!skip) {
                byte[] payload = new byte[3 + n];
                payload[0] = CMD_OTA;
                payload[1] = SUB_DATA;
                payload[2] = (byte) (seq & 0xFF);
                System.arraycopy(firmware, (int) pos, payload, 3, n);
                channel.sendRawQuiet(MbbProtocol.frame(payload));
                seq = (seq + 1) & 0xFF;
                sent += n;
            }
            pos += n;
        }
        sentBytes += sent;
        int percent = firmware.length == 0 ? 0
                : (int) Math.min(99, sentBytes * 100 / firmware.length);
        return new Reply(sent, percent, sentBytes, firmware.length);
    }

    // ------------------------------------------------------------ 协商

    /** 等待 {@code 09 01} 应答，返回错误码（100000 表示准许）。 */
    private int awaitRequestAck(long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        List<byte[]> deferred = new ArrayList<>();
        try {
            while (System.currentTimeMillis() < deadline && !cancelled) {
                long left = Math.max(50, deadline - System.currentTimeMillis());
                byte[] p = inbox.poll(left, TimeUnit.MILLISECONDS);
                if (p == null) {
                    break;
                }
                if (p.length < 2) {
                    continue;
                }
                int sub = p[1] & 0xFF;
                if (sub == SUB_FAIL) {
                    return readError(p);
                }
                if (sub == SUB_REQUEST && p.length >= 8 && (p[2] & 0xFF) == 0x7F
                        && (p[3] & 0xFF) == 0x04) {
                    return (int) readU32(p, 4);
                }
                // 不是应答的帧（例如设备抢跑的窗口/进度）先留着，稍后交还传输循环
                deferred.add(p);
            }
            return -1;
        } finally {
            restore(deferred);
        }
    }

    /**
     * 等待 {@code 09 02} 参数帧。
     *
     * @return [窗口超时秒, 校验超时秒, 最大包长]；设备明确报错时返回 null
     */
    private int[] awaitParams(long timeoutMs) throws InterruptedException {
        int[] result = {150, 60, 980};
        long deadline = System.currentTimeMillis() + timeoutMs;
        List<byte[]> deferred = new ArrayList<>();
        try {
            while (System.currentTimeMillis() < deadline && !cancelled) {
                long left = Math.max(50, deadline - System.currentTimeMillis());
                byte[] p = inbox.poll(left, TimeUnit.MILLISECONDS);
                if (p == null) {
                    break;
                }
                if (p.length < 2) {
                    continue;
                }
                int sub = p[1] & 0xFF;
                if (sub == SUB_FAIL) {
                    failureCode = readError(p);
                    return null;
                }
                if (sub != SUB_PARAM) {
                    deferred.add(p);
                    continue;
                }
                for (MbbProtocol.Tlv t : MbbProtocol.parseTlvs(p, 2)) {
                    if (t.tag == 1 && t.value.length == 2) {
                        result[0] = ((t.value[0] & 0xFF) << 8) | (t.value[1] & 0xFF);
                    } else if (t.tag == 2 && t.value.length == 2) {
                        result[1] = ((t.value[0] & 0xFF) << 8) | (t.value[1] & 0xFF);
                    } else if (t.tag == 3 && t.value.length == 2) {
                        result[2] = ((t.value[0] & 0xFF) << 8) | (t.value[1] & 0xFF);
                    }
                }
                return result;
            }
            return result;
        } finally {
            restore(deferred);
        }
    }

    /** 把等待期间误收到的帧按原顺序放回队头，避免丢掉设备的第一窗口。 */
    private void restore(List<byte[]> frames) {
        for (int i = frames.size() - 1; i >= 0; i--) {
            inbox.offerFirst(frames.get(i));
        }
    }

    private static int readError(byte[] p) {
        if (p.length >= 8 && (p[2] & 0xFF) == 0x7F && (p[3] & 0xFF) == 0x04) {
            return (int) readU32(p, 4);
        }
        return -1;
    }

    // ------------------------------------------------------------ 帧构造

    /** {@code 09 01 01 <len> <版本> 02 02 32 00 03 01 00}。 */
    static byte[] otaRequestFrame(String version) {
        byte[] v = version.getBytes(StandardCharsets.US_ASCII);
        // 头部 4 字节（09 01 01 len）+ 版本串 + 尾部 7 字节（02 02 32 00 03 01 00）
        byte[] payload = new byte[4 + v.length + 7];
        int i = 0;
        payload[i++] = CMD_OTA;
        payload[i++] = SUB_REQUEST;
        payload[i++] = 0x01;
        payload[i++] = (byte) v.length;
        System.arraycopy(v, 0, payload, i, v.length);
        i += v.length;
        payload[i++] = 0x02;
        payload[i++] = 0x02;
        payload[i++] = 0x32;
        payload[i++] = 0x00;
        payload[i++] = 0x03;
        payload[i++] = 0x01;
        payload[i] = 0x00;
        return MbbProtocol.frame(payload);
    }

    /**
     * 组 {@code 09 <sub> <body...>} 帧。
     *
     * <p><b>第一个参数就是子命令</b>，SID {@code 09} 由本方法自动补上。不要写成
     * {@code frame(CMD_OTA, SUB_PARAM)}：那会生成 {@code 09 09 02}，设备按未知子命令拒绝
     * （1.2.6 之前刷机一直失败就是这个原因）。
     */
    static byte[] frame(int sub, int... body) {
        byte[] payload = new byte[2 + body.length];
        payload[0] = CMD_OTA;
        payload[1] = (byte) sub;
        for (int i = 0; i < body.length; i++) {
            payload[2 + i] = (byte) body[i];
        }
        return MbbProtocol.frame(payload);
    }

    // ------------------------------------------------------------ 工具

    private static long readU32(byte[] b, int off) {
        return ((long) (b[off] & 0xFF) << 24) | ((b[off + 1] & 0xFF) << 16)
                | ((b[off + 2] & 0xFF) << 8) | (b[off + 3] & 0xFF);
    }

    private static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 3);
        for (byte b : data) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(String.format("%02X", b));
        }
        return sb.toString();
    }

    /** 错误码转用户可读文案。 */
    public static String describeCode(int code) {
        switch (code) {
            case ERR_OK:
                return "准许升级";
            case ERR_NOT_IN_CASE:
                return "耳机不在充电盒内或盒盖未开启，请放回盒内并打开盒盖后重试";
            case ERR_DOWNGRADE:
                return "设备判定目标版本低于当前版本（本次上报的版本未被接受），请重新连接读取版本后再试";
            case ERR_BAD_VERSION:
                return "上报的版本号格式不被设备接受";
            case -1:
                return "设备未在超时内响应";
            case -2:
                return "耳机侧取消了升级";
            default:
                return "设备返回错误码 " + code;
        }
    }

    private void offerFrame(byte[] payload) {
        if (payload.length < 2 || (payload[0] & 0xFF) != CMD_OTA) {
            return;
        }
        // 队列满说明主循环卡住，丢弃最旧的一条避免无限堆积
        if (!inbox.offer(payload)) {
            inbox.poll();
            inbox.offer(payload);
        }
    }

    private void stage(String text) {
        main.post(() -> callback.onStage(text));
    }

    private void log(String msg) {
        main.post(() -> callback.onLog(msg));
    }

    private void finish(boolean success, boolean wasCancelled, String message) {
        if (finished) {
            return;
        }
        finished = true;
        if (!success && !wasCancelled) {
            // 失败时先取消升级会话再离开前台，避免设备停在半开的升级状态；
            // 成功时不发，避免干扰设备正在进行的 Flash 写入（取消路径已在 cancel() 里发过）
            channel.sendRaw(frame(SUB_CANCEL));
            channel.sendRaw(frame(SUB_FOREGROUND, 0x01, 0x01, 0x00));
        }
        main.post(() -> callback.onFinished(success, wasCancelled, message));
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}