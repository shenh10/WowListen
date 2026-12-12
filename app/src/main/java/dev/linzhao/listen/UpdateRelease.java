package dev.linzhao.listen;

import java.net.URI;
import java.util.Locale;
import org.json.JSONObject;

/** Strict repository-scoped metadata, independent of Android for testing. */
final class UpdateRelease {
    final long versionCode, size;
    final String versionName, url, sha256, notes;
    UpdateRelease(String json) throws org.json.JSONException {
        JSONObject value = new JSONObject(json);
        versionCode = value.getLong("versionCode");
        size = value.getLong("size");
        versionName = value.getString("versionName");
        url = value.getString("url");
        sha256 = value.getString("sha256").toLowerCase(Locale.ROOT);
        notes = value.optString("notes", "");
        if (versionCode <= 0 || size < 1 || size > 1024L * 1024 * 1024
                || !versionName.matches("[0-9]+\\.[0-9]+\\.[0-9]+")
                || !sha256.matches("[0-9a-f]{64}") || notes.length() > 8000
                || !validAsset(url) || !URI.create(url).getPath().endsWith(".apk")) {
            throw new IllegalArgumentException("更新信息不完整或来源不正确");
        }
    }

    static boolean validAsset(String url) {
        try {
            URI uri = URI.create(url);
            return "https".equals(uri.getScheme()) && "github.com".equals(uri.getHost())
                    && uri.getUserInfo() == null && uri.getPort() == -1
                    && uri.getQuery() == null && uri.getFragment() == null
                    && uri.getPath().startsWith("/shenh10/WowListen/releases/download/")
                    && !uri.getPath().contains("..") && !uri.getRawPath().contains("%");
        } catch (IllegalArgumentException invalid) { return false; }
    }

    boolean newerThan(long installed) { return versionCode > installed; }
    String json() {
        try {
        return new JSONObject().put("versionCode", versionCode).put("versionName", versionName)
                .put("size", size).put("url", url).put("sha256", sha256).put("notes", notes).toString();
        } catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
    }
}
