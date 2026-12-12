package dev.linzhao.listen;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.database.Cursor;
import android.net.Uri;
import android.provider.Settings;
import androidx.core.content.FileProvider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

/** Application-owned controller; downloads survive closing the activity. */
final class AppUpdater {
    private final Context context;
    private final SharedPreferences prefs;
    private final DownloadManager downloads;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean busy = new AtomicBoolean();
    private volatile String status = "打开应用时自动检查更新";
    private volatile UpdateRelease release;
    private volatile boolean verified;
    private long lastPoll;

    static AppUpdater get(Context context) {
        if (context.getApplicationContext() instanceof WowListenApplication application) return application.updater();
        throw new IllegalStateException("Application not initialized");
    }

    AppUpdater(WowListenApplication context) {
        this.context = context;
        prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE);
        downloads = context.getSystemService(DownloadManager.class);
        try {
            String saved = prefs.getString("release", "");
            if (!saved.isEmpty()) release = new UpdateRelease(saved);
            if (release != null && !release.newerThan(installedCode())) {
                discard(); release = null;
            }
        } catch (RuntimeException | org.json.JSONException invalid) { discard(); release = null; }
    }

    long installedCode() {
        try { return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).getLongVersionCode(); }
        catch (PackageManager.NameNotFoundException impossible) { throw new IllegalStateException(impossible); }
    }

    String version() {
        try { return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException impossible) { return "未知"; }
    }
    String status() { return status; }
    UpdateRelease release() { return release; }
    boolean busy() { return busy.get(); }
    boolean ready() { return verified; }
    boolean downloading() { return prefs.getLong("download", -1) >= 0 && !verified; }
    boolean autoCheck() { return prefs.getBoolean("auto", true); }
    void setAutoCheck(boolean enabled) { prefs.edit().putBoolean("auto", enabled).apply(); }

    void check(boolean manual) {
        if (downloading() || verified) { poll(); return; }
        long now = System.currentTimeMillis(), last = prefs.getLong("lastCheck", 0);
        if (!manual && (!autoCheck() || (now >= last && now - last < 6 * 60 * 60 * 1000L))) return;
        if (!busy.compareAndSet(false, true)) return;
        status = "正在检查 GitHub 更新…";
        worker.execute(() -> {
            try {
                String body = fetch("https://api.github.com/repos/shenh10/WowListen/releases/latest", true);
                if (body == null) {
                    release = null;
                    status = "暂无已发布的正式版本";
                } else {
                    JSONObject latest = new JSONObject(body);
                    if (latest.optBoolean("draft") || latest.optBoolean("prerelease")) throw new IOException("版本尚未正式发布");
                    JSONArray assets = latest.getJSONArray("assets");
                    String manifest = null;
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject asset = assets.getJSONObject(i);
                        if ("update.json".equals(asset.getString("name"))) manifest = asset.getString("browser_download_url");
                    }
                    if (manifest == null || !UpdateRelease.validAsset(manifest)) throw new IOException("发布页缺少更新信息");
                    UpdateRelease candidate = new UpdateRelease(fetch(manifest, false));
                    boolean found = false;
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject asset = assets.getJSONObject(i);
                        if (candidate.url.equals(asset.getString("browser_download_url")) && candidate.size == asset.getLong("size")) found = true;
                    }
                    if (!found || !("v" + candidate.versionName).equals(latest.getString("tag_name"))) {
                        throw new IOException("发布版本与安装包信息不一致");
                    }
                    release = candidate.newerThan(installedCode()) ? candidate : null;
                    status = release == null ? "已是最新版本 " + version() : "发现新版本 " + release.versionName;
                }
                prefs.edit().putLong("lastCheck", System.currentTimeMillis())
                        .putString("release", release == null ? "" : release.json()).apply();
            } catch (Exception failure) {
                status = "检查失败，可重试：" + failure.getMessage();
                prefs.edit().putLong("lastCheck", System.currentTimeMillis()).apply();
            } finally { busy.set(false); }
        });
    }

    void download() {
        UpdateRelease selected = release;
        if (selected == null || verified || downloading() || !busy.compareAndSet(false, true)) return;
        worker.execute(() -> {
            try {
                File file = apk();
                if (file.exists() && !file.delete()) throw new IOException("无法清理旧下载");
                DownloadManager.Request request = new DownloadManager.Request(Uri.parse(selected.url))
                        .setTitle("WowListen " + selected.versionName).setDescription("下载应用更新")
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        .setAllowedOverRoaming(false).setDestinationUri(Uri.fromFile(file));
                long id = downloads.enqueue(request);
                prefs.edit().putLong("download", id).putString("release", selected.json()).apply();
                status = "开始下载，可在系统下载通知中查看进度";
            } catch (RuntimeException | IOException failure) { status = "下载失败：" + failure.getMessage(); }
            finally { busy.set(false); }
        });
    }

    void poll() {
        long id = prefs.getLong("download", -1);
        long now = android.os.SystemClock.elapsedRealtime();
        if (id < 0 || verified || now - lastPoll < 1000 || !busy.compareAndSet(false, true)) return;
        lastPoll = now;
        worker.execute(() -> {
            try (Cursor cursor = downloads.query(new DownloadManager.Query().setFilterById(id))) {
                if (cursor == null || !cursor.moveToFirst()) throw new IOException("下载已被移除，请重新下载");
                int state = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                if (state == DownloadManager.STATUS_SUCCESSFUL) {
                    status = "下载完成，正在校验安装包…";
                    verify(); verified = true; status = "安装包已校验，点击安装更新";
                } else if (state == DownloadManager.STATUS_FAILED) {
                    throw new IOException("系统下载失败（" + cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)) + "）");
                } else {
                    long bytes = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
                    long total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
                    status = state == DownloadManager.STATUS_PAUSED ? "下载已暂停，等待网络恢复"
                            : total > 0 ? "正在下载 " + (bytes * 100 / total) + "%" : "等待系统下载…";
                }
            } catch (Exception failure) { discard(); status = "更新未完成：" + failure.getMessage(); }
            finally { busy.set(false); }
        });
    }

    void cancel() {
        if (!busy.compareAndSet(false, true)) return;
        worker.execute(() -> {
            try { discard(); status = "下载已取消，可重新下载"; }
            finally { busy.set(false); }
        });
    }

    void install(Activity activity) {
        if (!verified || busy.get()) return;
        if (ListeningService.active) { status = "请先停止聆听，再安装更新"; return; }
        try {
            if (!context.getPackageManager().canRequestPackageInstalls()) {
                status = "请允许 WowListen 安装应用，返回后再次点击安装";
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + context.getPackageName())));
                return;
            }
            Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".updates", apk());
            activity.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            status = "请在系统页面确认安装；取消后可再次点击安装";
        } catch (RuntimeException | IOException failure) { status = "无法打开安装器：" + failure.getMessage(); }
    }

    private File apk() throws IOException {
        File directory = context.getExternalFilesDir("updates");
        if (directory == null || (!directory.isDirectory() && !directory.mkdirs())) throw new IOException("下载目录不可用");
        return new File(directory, "update.apk");
    }

    private void discard() {
        long id = prefs.getLong("download", -1);
        if (id >= 0) downloads.remove(id);
        prefs.edit().remove("download").apply(); verified = false;
        try { File file = apk(); if (file.exists()) file.delete(); } catch (IOException ignored) { /* No file to retain. */ }
    }

    private void verify() throws Exception {
        UpdateRelease selected = release;
        File file = apk();
        if (selected == null) throw new IOException("更新信息缺失");
        UpdateIntegrity.verify(file, selected.size, selected.sha256);
        PackageManager manager = context.getPackageManager();
        PackageInfo installed = manager.getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
        PackageInfo archive = manager.getPackageArchiveInfo(file.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
        if (archive == null || !context.getPackageName().equals(archive.packageName)
                || archive.getLongVersionCode() != selected.versionCode || !selected.newerThan(installed.getLongVersionCode())) {
            throw new IOException("安装包应用或版本不匹配");
        }
        if (archive.signingInfo == null || installed.signingInfo == null) throw new IOException("无法读取安装包签名");
        Signature[] expected = installed.signingInfo.getApkContentsSigners();
        Signature[] actual = archive.signingInfo.getApkContentsSigners();
        if (expected.length == 0 || expected.length != actual.length
                || !Arrays.asList(expected).containsAll(Arrays.asList(actual))) {
            throw new IOException("签名与当前应用不同，不能保留数据覆盖安装；请使用原签名发布包");
        }
    }

    private static String fetch(String address, boolean allowNotFound) throws IOException {
        URL url = new URL(address);
        for (int redirects = 0; redirects < 6; redirects++) {
            if (!"https".equals(url.getProtocol())) throw new IOException("拒绝不安全的下载地址");
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(15000); connection.setReadTimeout(20000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", "WowListen-Android-Updater");
            try {
                int code = connection.getResponseCode();
                if (code == 404 && allowNotFound) return null;
                if (code >= 300 && code < 400) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException("无效的下载跳转");
                    url = new URL(url, location); continue;
                }
                if (code != 200) throw new IOException("网络响应 " + code + "（请检查 GitHub 连接）");
                try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[8192]; int count;
                    while ((count = input.read(buffer)) != -1) {
                        if (output.size() + count > 512 * 1024) throw new IOException("更新信息过大");
                        output.write(buffer, 0, count);
                    }
                    return output.toString("UTF-8");
                }
            } finally { connection.disconnect(); }
        }
        throw new IOException("下载跳转过多");
    }
}
