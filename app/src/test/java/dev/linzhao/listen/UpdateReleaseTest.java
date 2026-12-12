package dev.linzhao.listen;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class UpdateReleaseTest {
    private JSONObject manifest() throws org.json.JSONException {
        return new JSONObject().put("versionCode", 40).put("versionName", "0.4.0")
                .put("size", 270000000).put("sha256", "ab".repeat(32))
                .put("url", "https://github.com/shenh10/WowListen/releases/download/v0.4.0/WowListen-0.4.0-arm64.apk")
                .put("notes", "新增应用内更新");
    }

    @Test public void onlyStrictlyNewerVersionCanInstall() throws Exception {
        UpdateRelease release = new UpdateRelease(manifest().toString());
        assertTrue(release.newerThan(3));
        assertFalse(release.newerThan(40));
        assertFalse(release.newerThan(41));
    }

    @Test public void metadataSurvivesProcessRestart() throws Exception {
        UpdateRelease original = new UpdateRelease(manifest().toString());
        UpdateRelease restored = new UpdateRelease(original.json());
        assertEquals(original.url, restored.url);
        assertEquals(original.size, restored.size);
        assertEquals(original.sha256, restored.sha256);
        assertEquals(original.notes, restored.notes);
    }

    @Test public void rejectsWrongHostAndRepository() {
        assertFalse(UpdateRelease.validAsset("http://github.com/shenh10/WowListen/releases/download/v1/app.apk"));
        assertFalse(UpdateRelease.validAsset("https://github.com.attacker.test/shenh10/WowListen/releases/download/v1/app.apk"));
        assertFalse(UpdateRelease.validAsset("https://github.com/other/WowListen/releases/download/v1/app.apk"));
        assertFalse(UpdateRelease.validAsset("https://user@github.com/shenh10/WowListen/releases/download/v1/app.apk"));
        assertFalse(UpdateRelease.validAsset("https://github.com:8443/shenh10/WowListen/releases/download/v1/app.apk"));
    }

    @Test public void rejectsTraversalQueriesAndFragments() {
        String prefix = "https://github.com/shenh10/WowListen/releases/download/";
        assertFalse(UpdateRelease.validAsset(prefix + "../app.apk"));
        assertFalse(UpdateRelease.validAsset(prefix + "%2e%2e/app.apk"));
        assertFalse(UpdateRelease.validAsset(prefix + "v1/app.apk?redirect=evil"));
        assertFalse(UpdateRelease.validAsset(prefix + "v1/app.apk#fragment"));
        assertFalse(UpdateRelease.validAsset("not a URL"));
        assertTrue(UpdateRelease.validAsset(prefix + "v0.4.0/update.json"));
    }

    @Test public void validatesSizeHashAndPackageExtension() throws Exception {
        reject(manifest().put("size", 0));
        reject(manifest().put("size", 2L * 1024 * 1024 * 1024));
        reject(manifest().put("sha256", "bad"));
        reject(manifest().put("sha256", "gg".repeat(32)));
        reject(manifest().put("versionCode", -1));
        reject(manifest().put("versionName", "latest"));
        reject(manifest().put("url", "https://github.com/shenh10/WowListen/releases/download/v0.4.0/source.zip"));
    }

    @Test public void missingFieldsDoNotBecomeSilentDefaults() throws Exception {
        JSONObject value = manifest(); value.remove("sha256"); reject(value);
        value = manifest(); value.remove("versionCode"); reject(value);
    }

    @Test public void oversizedNotesAreRejected() throws Exception {
        reject(manifest().put("notes", "a".repeat(8001)));
    }

    private void reject(JSONObject value) {
        try { new UpdateRelease(value.toString()); fail("Invalid manifest accepted"); }
        catch (IllegalArgumentException | org.json.JSONException expected) { }
    }
}
