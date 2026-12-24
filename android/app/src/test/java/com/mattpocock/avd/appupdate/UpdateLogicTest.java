package com.mattpocock.avd.appupdate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class UpdateLogicTest {

    private static final String RELEASE = "{\"tag_name\":\"v1.0.196\",\"name\":\"手錶通知\",\"assets\":["
            + "{\"name\":\"PrimeKey_1.0.196.apk\",\"browser_download_url\":\"https://github.com/x/PrimeKey_1.0.196.apk\",\"size\":74843},"
            + "{\"name\":\"AVD_1.0.196_x64_zh-TW.msi\",\"browser_download_url\":\"https://github.com/x/a.msi\",\"size\":66514944},"
            + "{\"name\":\"TVReceiver_1.0.196.apk\",\"browser_download_url\":\"https://github.com/x/TVReceiver_1.0.196.apk\",\"size\":127536},"
            + "{\"name\":\"AVD_1.0.196_arm64-v8a.apk\",\"browser_download_url\":\"https://github.com/x/AVD.apk\",\"size\":67779366},"
            + "{\"name\":\"evil.apk\",\"browser_download_url\":\"http://insecure/evil.apk\",\"size\":1}"
            + "]}";

    @Test
    public void compareVersions() {
        assertTrue(UpdateLogic.compareVersions("1.0.196", "1.0.195") > 0);
        assertTrue(UpdateLogic.compareVersions("1.0.99", "1.0.100") < 0);
        assertTrue(UpdateLogic.compareVersions("1.1", "1.0.300") > 0);
        assertEquals(0, UpdateLogic.compareVersions("v1.0.5", "1.0.5"));
        assertEquals(0, UpdateLogic.compareVersions("1.0", "1.0.0"));
        assertTrue(UpdateLogic.compareVersions("1.0.5-beta", "1.0.4") > 0);
    }

    @Test
    public void isNewerNeedsKnownInstalledVersion() {
        assertTrue(UpdateLogic.isNewer("1.0.196", "1.0.195"));
        assertFalse(UpdateLogic.isNewer("1.0.195", "1.0.195"));
        assertFalse(UpdateLogic.isNewer("1.0.194", "1.0.195"));
        assertFalse(UpdateLogic.isNewer("1.0.196", null)); // 沒安裝（例如 PrimeKey）不算要更新
        assertFalse(UpdateLogic.isNewer("1.0.196", ""));
    }

    @Test
    public void parseReleaseAndPickAssets() throws Exception {
        UpdateLogic.Release r = UpdateLogic.parseRelease(RELEASE);
        assertEquals("1.0.196", r.version);
        assertEquals("手錶通知", r.title);
        assertEquals(4, r.assets.size()); // 非 https 的附件略過

        UpdateLogic.Asset avd = UpdateLogic.pickAsset(r, UpdateLogic.PREFIX_AVD);
        assertEquals("AVD_1.0.196_arm64-v8a.apk", avd.name); // 不會挑到 MSI
        assertEquals(67779366, avd.size);
        assertEquals("TVReceiver_1.0.196.apk", UpdateLogic.pickAsset(r, UpdateLogic.PREFIX_TV_RECEIVER).name);
        assertEquals("PrimeKey_1.0.196.apk", UpdateLogic.pickAsset(r, UpdateLogic.PREFIX_PRIME_KEY).name);
        assertNull(UpdateLogic.pickAsset(r, "Missing_"));
        assertNull(UpdateLogic.pickAsset(null, UpdateLogic.PREFIX_AVD));
    }

    @Test
    public void releaseWithoutTagOrAssets() throws Exception {
        assertNull(UpdateLogic.parseRelease("{\"name\":\"x\"}"));
        UpdateLogic.Release r = UpdateLogic.parseRelease("{\"tag_name\":\"v2.0.0\"}");
        assertEquals("2.0.0", r.version);
        assertTrue(r.assets.isEmpty());
        assertNull(UpdateLogic.pickAsset(r, UpdateLogic.PREFIX_AVD)); // 附件還沒上傳完
    }

    @Test(expected = org.json.JSONException.class)
    public void malformedJsonThrows() throws Exception {
        UpdateLogic.parseRelease("<html>rate limited</html>");
    }

    @Test
    public void backoff() {
        long h = 3_600_000L;
        assertTrue(UpdateLogic.backoffElapsed(0, UpdateLogic.DECLINE_BACKOFF_MS, 10 * h));
        assertFalse(UpdateLogic.backoffElapsed(10 * h, UpdateLogic.DECLINE_BACKOFF_MS, 15 * h));
        assertTrue(UpdateLogic.backoffElapsed(10 * h, UpdateLogic.DECLINE_BACKOFF_MS, 16 * h));
        assertTrue(UpdateLogic.backoffElapsed(10 * h, UpdateLogic.DECLINE_BACKOFF_MS, 9 * h)); // 改過系統時間
    }

    @Test
    public void versionFromTagAndSafeFileName() {
        assertEquals("1.0.196", UpdateLogic.versionFromTag("v1.0.196"));
        assertEquals("", UpdateLogic.versionFromTag("latest"));
        assertEquals("", UpdateLogic.versionFromTag(null));
        assertEquals("AVD_1.0.196_arm64-v8a.apk", UpdateLogic.safeFileName("AVD_1.0.196_arm64-v8a.apk"));
        assertEquals(".._.._x.apk", UpdateLogic.safeFileName("../../x.apk"));
        assertEquals("update.apk", UpdateLogic.safeFileName(null));
    }
}
