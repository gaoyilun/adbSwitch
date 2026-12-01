package com.elleng.adbswitch.update;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;
import android.provider.Settings;
import android.util.Log;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 更新 APK 的下载与安装拉起。
 *
 * 下载：多直链并行测速择优 + 掉速/失败自动切源 + 强制 SHA-256 校验 + 200MB 体积上限 + 进程级互斥。
 * 安装：FileProvider + ACTION_INSTALL_PACKAGE（缺「安装未知应用」授权时先跳系统设置页）。
 *
 * 为什么不用 DownloadManager：需要边下边显示进度、且要在失败时把半截文件清掉。
 * 为什么写入 getExternalFilesDir：应用专属外部目录，无需任何存储权限；
 * 且与 res/xml/file_paths.xml 的 external-files-path 严格对应。
 * 为什么不做断点续传：SHA-256 是强制的，而续传时前段数据没参与摘要、哈希必然对不上；
 * APK 只有几 MB，重下成本可忽略，不值得为续传放弃完整性校验。
 *
 * 多源策略（GitHub 资产 + 蒲公英签名直链，两者同版本时各给一条）：
 *  1. 用户点「立刻更新」时才测速（不在检查更新阶段做）：用 Range 请求各拉一小段
 *     （默认 256KB，硬上限 4s）实测吞吐，按速度排序，测速数据丢弃；
 *  2. 按速度顺序下载，**选定之后全程不因速度切换**——慢就是慢，用户的网络环境
 *     不该被我们猜来猜去；只有当前这条**真的失败**（连接错误 / HTTP 非 200 /
 *     体积异常 / SHA-256 不符）才换下一条，此时反正没有可丢的进度；
 *  3. 全部源都失败才抛最后一次的异常。
 *  4. 成功源的主机名记进 update_prefs，下次测速时若它速度不低于最快源的
 *     {@link #PREFERRED_HOST_RATIO} 就继续用它，避免在两个相近速度的源之间来回跳。
 */
public final class UpdateDownloader {

    private static final String TAG = "UpdateDownloader";
    private static final String FILE_NAME = "update.apk";
    private static final String AUTHORITY_SUFFIX = ".fileprovider";
    private static final int TIMEOUT = 15000;
    /** 进度回调节流：200ms 一次，否则每收到一个包就 post 一次主线程，列表会卡。 */
    private static final long PROGRESS_INTERVAL_MS = 200L;
    /** 下载体积上限：正常 APK 只有几 MB，远超此值说明响应异常（错误页/被劫持），及时止损。 */
    private static final long MAX_DOWNLOAD_BYTES = 200L * 1024 * 1024;

    /**
     * 测速分两阶段：先各取 {@link #PROBE_STAGE1_BYTES} 粗测，速度差距达到
     * {@link #PROBE_DECISIVE_RATIO} 倍就定序（省下 3/4 流量），差距不足以分高下才补测到
     * {@link #PROBE_BYTES}。64KB 在常见 RTT 下已走完 TCP 慢启动，且固定开销（DNS/TLS/302）
     * 占比可接受；两个源速度相近时选谁都一样，此时才值得多花流量换精度。
     */
    private static final int PROBE_STAGE1_BYTES = 64 * 1024;
    /** 阶段一单源时限：超时即用已读字节判速。 */
    private static final long PROBE_STAGE1_DEADLINE_MS = 1500L;
    /** 阶段二补测到的累计取样字节数。 */
    private static final int PROBE_BYTES = 256 * 1024;
    /** 阶段二单源时限：超时即用已读字节判速。 */
    private static final long PROBE_DEADLINE_MS = 4000L;
    /** 最快与最慢源的速度比达到该倍数即判为可定序，不再补测。 */
    private static final double PROBE_DECISIVE_RATIO = 1.5;

    /** 上次成功源主机的速度达到最快源的该比例，就继续沿用（减少无谓切换）。 */
    private static final double PREFERRED_HOST_RATIO = 0.75;

    private static final String PREFS = "update_prefs";
    private static final String KEY_BEST_HOST = "best_download_host";

    /** 进程级互斥：同一时刻只允许一个下载，防止并发写同一个 .part 互相损坏。 */
    private static final AtomicBoolean DOWNLOADING = new AtomicBoolean(false);

    public static final class Progress {
        public final long downloadedBytes;
        public final long totalBytes;
        public final long speedBytesPerSec;

        Progress(long downloadedBytes, long totalBytes, long speedBytesPerSec) {
            this.downloadedBytes = downloadedBytes;
            this.totalBytes = totalBytes;
            this.speedBytesPerSec = speedBytesPerSec;
        }

        /** 0f..1f；总长未知时给 0f，由调用方用不确定样式进度条。 */
        public float fraction() {
            return totalBytes <= 0 ? 0f : Math.min(1f, (float) downloadedBytes / (float) totalBytes);
        }
    }

    public interface ProgressListener {
        void onProgress(Progress p);
    }

    private static final class Candidate {
        final String url;
        final String host;
        /**
         * 是否跳过测速。Gitee 附件忽略 Range（实测：请求 bytes=0-262143 仍返回 200 + 整包），
         * 让它参与测速等于每次白拉一个完整 APK，比省下的全部流量还多。这类源不测速，
         * 按加入顺序垫底，仅当前面的源全部失败时才轮到它。
         */
        final boolean noProbe;
        /** 测速线程写、主线程读；超时后孤儿线程仍可能写，volatile 消除可见性/有序性竞态。 */
        volatile long speed;
        volatile boolean probed;
        /** 累计有效采样字节数与耗时（阶段一 + 阶段二），用于算整体吞吐。 */
        volatile long probeBytes;
        volatile long probeMillis;
        /** 该源忽略 Range 返回整包，无法只取后半段，不再补测。 */
        volatile boolean rangeIgnored;

        Candidate(String url) {
            this.url = url;
            this.host = hostOf(url);
            this.noProbe = host.equals("gitee.com") || host.endsWith(".gitee.com");
        }
    }

    private UpdateDownloader() {
    }

    /** 下载目录：优先应用专属外部 Download 目录，未挂载时退回内部缓存。 */
    public static File targetDir(Context ctx) {
        File dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        return dir != null ? dir : new File(ctx.getCacheDir(), "download");
    }

    public static File downloadedFile(Context ctx) {
        return new File(targetDir(ctx), FILE_NAME);
    }

    /**
     * 下载 APK（阻塞，必须在后台线程调用）：多直链测速择优 + 失败/掉速自动切源。
     *
     * @param urls           候选直链（1~N 条），由 {@link UpdateChecker} 合并两个通道得到
     * @param expectedSha256 期望的 SHA-256（小写十六进制），**必填**：
     *                       缺失时直接拒绝下载——没有完整性依据的包绝不落盘、绝不安装。
     * @return 下载完成的文件
     */
    public static File download(Context ctx, List<String> urls, String expectedSha256,
                                ProgressListener listener) throws Exception {
        List<String> clean = normalize(urls);
        if (clean.isEmpty()) {
            throw new IllegalStateException("没有可用的下载直链");
        }
        if (expectedSha256 == null || expectedSha256.trim().isEmpty()) {
            throw new IllegalStateException("缺少 SHA-256，拒绝下载");
        }
        if (!DOWNLOADING.compareAndSet(false, true)) {
            throw new IllegalStateException("已有下载进行中");
        }
        try {
            return downloadLocked(ctx, clean, expectedSha256, listener);
        } finally {
            DOWNLOADING.set(false);
        }
    }

    private static List<String> normalize(List<String> urls) {
        List<String> out = new ArrayList<>();
        if (urls == null) {
            return out;
        }
        for (String u : urls) {
            if (u == null) {
                continue;
            }
            String v = u.trim();
            if (!v.isEmpty() && !out.contains(v)) {
                out.add(v);
            }
        }
        return out;
    }

    private static File downloadLocked(Context ctx, List<String> urls, String expectedSha256,
                                       ProgressListener listener) throws Exception {
        File dir = targetDir(ctx);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IllegalStateException("无法创建下载目录: " + dir);
        }

        List<Candidate> candidates = rankSources(ctx, urls);

        Exception last = null;
        for (int i = 0; i < candidates.size(); i++) {
            Candidate c = candidates.get(i);
            try {
                File out = downloadFrom(ctx, c, expectedSha256, listener);
                rememberBestHost(ctx, c.host);
                return out;
            } catch (Exception e) {
                last = e;
                Log.w(TAG, "源 " + (i + 1) + "/" + candidates.size() + " 失败（" + c.host + "）: "
                        + e.getMessage());
            }
        }
        throw last != null ? last : new IllegalStateException("下载失败");
    }

    // —— 选源 ——

    /**
     * 按实测吞吐排序候选源。只有一条时直接返回（不测速，省一次请求）。
     * 测速全部失败时保持原始顺序（仍然要试，测速失败不等于下载必然失败——
     * 例如源对 Range 请求不友好）。
     * Gitee 镜像不支持 Range，不参与测速，恒排在主源之后作为最后退路。
     */
    private static List<Candidate> rankSources(Context ctx, List<String> urls) {
        List<Candidate> list = new ArrayList<>();
        for (String u : urls) {
            list.add(new Candidate(u));
        }
        if (list.size() == 1) {
            return list;
        }
        // 阶段一：粗测；不可测速的源（Gitee）跳过，留待垫底
        runProbeStage(list, 0, PROBE_STAGE1_BYTES, PROBE_STAGE1_DEADLINE_MS);
        // 阶段二：只有「最快 / 最慢」差距不足以定序时才补测
        if (probeNeedsMore(list)) {
            Log.i(TAG, "测速差距不足 " + PROBE_DECISIVE_RATIO + " 倍，补测至 "
                    + (PROBE_BYTES / 1024) + "KB");
            runProbeStage(list, PROBE_STAGE1_BYTES, PROBE_BYTES, PROBE_DEADLINE_MS);
        }
        String preferred = preferredHost(ctx);

        // 排序：探测成功且更快的在前；未测速（Gitee 备用源）与探测失败的垫底。
        // 稳定排序保持原相对顺序，备用源最后加入，故必然排在所有主源之后。
        Collections.sort(list, new Comparator<Candidate>() {
            @Override
            public int compare(Candidate a, Candidate b) {
                if (a.probed != b.probed) {
                    return a.probed ? -1 : 1;
                }
                return Long.compare(b.speed, a.speed);
            }
        });

        // 上次成功的主机若速度不比最快源差太多，就继续用它，减少来回跳
        if (preferred != null && !list.isEmpty()) {
            Candidate fastest = list.get(0);
            for (int i = 1; i < list.size(); i++) {
                Candidate c = list.get(i);
                if (c.probed && c.host.equals(preferred)
                        && c.speed >= fastest.speed * PREFERRED_HOST_RATIO) {
                    list.remove(i);
                    list.add(0, c);
                    break;
                }
            }
        }

        StringBuilder sb = new StringBuilder();
        for (Candidate c : list) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(c.host).append('=').append(c.speed / 1024).append("KB/s")
                    .append(c.probed ? "" : "(未知)");
        }
        Log.i(TAG, "选源结果: " + sb);
        return list;
    }

    /** 一轮并行测速：各源取 [from, to) 区间，字节与耗时累加到自身统计，速度按累计值重算。 */
    private static void runProbeStage(List<Candidate> list, int from, int to, long deadlineMs) {
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(list.size(), 3));
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (Candidate c : list) {
                if (c.noProbe) {
                    continue;
                }
                if (from > 0 && (!c.probed || c.rangeIgnored)) {
                    // 上一阶段没测成、或该源不支持区间请求，补测没有意义
                    continue;
                }
                futures.add(pool.submit(() -> probe(c, from, to, deadlineMs)));
            }
            for (Future<?> f : futures) {
                try {
                    f.get(deadlineMs + 3000L, TimeUnit.MILLISECONDS);
                } catch (Throwable t) {
                    Log.w(TAG, "测速任务未按时完成", t);
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** 最快与最慢的有效样本差距是否仍不足以定序；是则需要补测。 */
    private static boolean probeNeedsMore(List<Candidate> list) {
        long max = 0L;
        long min = Long.MAX_VALUE;
        int n = 0;
        for (Candidate c : list) {
            if (!c.probed || c.speed <= 0L) {
                continue;
            }
            n++;
            if (c.speed > max) {
                max = c.speed;
            }
            if (c.speed < min) {
                min = c.speed;
            }
        }
        return n >= 2 && max < (long) (min * PROBE_DECISIVE_RATIO);
    }

    /** Range 请求拉 [from, to) 区间实测吞吐；失败只置 probed=false，不抛异常。 */
    private static void probe(Candidate c, int from, int to, long deadlineMs) {
        HttpURLConnection conn = null;
        long start = System.currentTimeMillis();
        long read = 0L;
        long target = to - from;
        try {
            conn = open(c.url);
            conn.setReadTimeout((int) Math.max(1000L, deadlineMs));
            conn.setRequestProperty("Range", "bytes=" + from + "-" + (to - 1));
            int code = conn.getResponseCode();
            // 206=按区间返回；200=服务器忽略 Range 返回整包
            if (code != HttpURLConnection.HTTP_OK && code != 206) {
                throw new IllegalStateException("HTTP " + code);
            }
            boolean wholeBody = code == HttpURLConnection.HTTP_OK;
            if (wholeBody && from > 0) {
                // 续测却拿到整包：该源不支持区间请求，无法只取后半段，放弃补测
                c.rangeIgnored = true;
                return;
            }
            c.rangeIgnored = wholeBody;
            byte[] buf = new byte[8192];
            long deadline = start + deadlineMs;
            try (InputStream in = conn.getInputStream()) {
                int n;
                while (read < target) {
                    long left = deadline - System.currentTimeMillis();
                    if (left <= 0) {
                        break;
                    }
                    conn.setReadTimeout((int) Math.min(TIMEOUT, Math.max(300L, left)));
                    n = in.read(buf, 0, (int) Math.min(buf.length, target - read));
                    if (n <= 0) {
                        break;
                    }
                    read += n;
                }
            }
            long elapsed = Math.max(1L, System.currentTimeMillis() - start);
            c.probeBytes += read;
            c.probeMillis += elapsed;
            c.speed = c.probeBytes * 1000L / Math.max(1L, c.probeMillis);
            c.probed = c.probeBytes > 0L;
        } catch (Throwable t) {
            Log.w(TAG, "测速失败（" + c.host + "）: " + t.getMessage());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    // —— 单源下载 ——

    private static File downloadFrom(Context ctx, Candidate c, String expectedSha256,
                                     ProgressListener listener) throws Exception {
        File dir = targetDir(ctx);
        File part = new File(dir, FILE_NAME + ".part");
        File dest = downloadedFile(ctx);
        // 不做续传：残留的半截文件一律丢弃重下（截断写入即使 delete 失败也能丢弃旧内容）
        if (part.exists() && !part.delete()) {
            Log.w(TAG, "删除残留 .part 失败（改用截断写入）: " + part);
        }

        HttpURLConnection conn = open(c.url);
        try {
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IllegalStateException("HTTP " + code);
            }
            long total = conn.getContentLengthLong();
            if (total > MAX_DOWNLOAD_BYTES) {
                throw new IllegalStateException("响应体积异常: " + total + " 字节");
            }

            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long downloaded = 0L;
            long lastReport = 0L;
            long lastBytes = 0L;
            try (InputStream in = conn.getInputStream();
                 OutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    downloaded += n;
                    if (downloaded > MAX_DOWNLOAD_BYTES) {
                        throw new IllegalStateException("下载体积超过上限 " + MAX_DOWNLOAD_BYTES + " 字节");
                    }
                    out.write(buf, 0, n);
                    digest.update(buf, 0, n);
                    long now = System.currentTimeMillis();
                    if (listener != null && now - lastReport >= PROGRESS_INTERVAL_MS) {
                        long speed = (now - lastReport) > 0
                                ? (downloaded - lastBytes) * 1000 / (now - lastReport) : 0;
                        listener.onProgress(new Progress(downloaded, total, speed));
                        lastReport = now;
                        lastBytes = downloaded;
                    }
                }
            }
            if (downloaded <= 0L) {
                throw new IllegalStateException("下载内容为空");
            }
            String actual = sha256Hex(digest);
            if (!actual.equalsIgnoreCase(expectedSha256)) {
                // 源被污染或下载损坏，绝不安装
                deleteQuietly(part);
                deleteQuietly(dest);
                throw new IllegalStateException("APK SHA-256 校验失败：期望 " + expectedSha256
                        + "，实际 " + actual);
            }
            // 先删掉旧的再 rename，否则 rename 可能失败
            deleteQuietly(dest);
            if (!part.renameTo(dest)) {
                throw new IllegalStateException("下载完成但重命名失败: " + part);
            }
            if (listener != null) {
                listener.onProgress(new Progress(downloaded, downloaded, 0));
            }
            return dest;
        } catch (Throwable t) {
            // 失败时清掉半截文件，避免残留
            deleteQuietly(part);
            if (t instanceof Exception) {
                throw (Exception) t;
            }
            throw new IllegalStateException(String.valueOf(t));
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(TIMEOUT);
        conn.setReadTimeout(TIMEOUT);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "AdbSwitch-Update");
        return conn;
    }

    // —— 上次最优主机 ——

    private static String preferredHost(Context ctx) {
        try {
            return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_BEST_HOST, null);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void rememberBestHost(Context ctx, String host) {
        if (host == null || host.isEmpty()) {
            return;
        }
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_BEST_HOST, host).apply();
        } catch (Throwable t) {
            Log.w(TAG, "记录最优主机失败", t);
        }
    }

    private static String hostOf(String url) {
        try {
            String h = new URL(url).getHost();
            return h == null ? "" : h.toLowerCase(Locale.ROOT);
        } catch (Throwable t) {
            return "";
        }
    }

    // —— 安装 ——

    /**
     * 拉起系统安装器。
     *
     * @return true 已成功拉起；false 表示缺少「安装未知应用」授权（已跳系统设置页，需用户授权后重试）
     */
    public static boolean install(Context ctx, File file) {
        // minSdk=27，canRequestPackageInstalls 必然可用，无需 SDK_INT 判断
        if (!ctx.getPackageManager().canRequestPackageInstalls()) {
            Log.w(TAG, "缺少安装未知应用授权，跳转设置页");
            try {
                ctx.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + ctx.getPackageName()))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable t) {
                Log.w(TAG, "跳转安装授权页失败", t);
            }
            return false;
        }
        try {
            Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + AUTHORITY_SUFFIX, file);
            ctx.startActivity(new Intent(Intent.ACTION_INSTALL_PACKAGE, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "拉起安装失败", t);
            return false;
        }
    }

    private static void deleteQuietly(File f) {
        if (f != null && f.exists() && !f.delete()) {
            Log.w(TAG, "删除失败: " + f);
        }
    }

    /** 供外部确认文件确实存在且非空（安装前的一道弱校验）。 */
    public static boolean looksValid(File f) {
        try {
            return f != null && f.isFile() && f.length() > 0L;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String sha256Hex(MessageDigest digest) {
        StringBuilder sb = new StringBuilder();
        for (byte b : digest.digest()) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    /**
     * 校验已下载文件的整体 SHA-256 是否与期望一致（阻塞读全文件；2MB 级 APK 耗时可忽略）。
     * 用于「复用上次已下载但没装上的 APK」前的完整性确认，防止把陈旧/损坏的旧包装出去。
     * 期望值为 null 时返回 false —— 没法确认是哪次的包，宁可不复用（调用方应回退重新下载）。
     */
    public static boolean sha256Matches(File f, String expectedSha256) {
        if (f == null || !f.isFile() || expectedSha256 == null) {
            return false;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    digest.update(buf, 0, n);
                }
            }
            return sha256Hex(digest).equalsIgnoreCase(expectedSha256);
        } catch (Throwable t) {
            Log.w(TAG, "SHA-256 校验异常: " + f, t);
            return false;
        }
    }
}
