package com.mattpocock.avd.appupdate;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 自動更新的純邏輯（OpenSpec app-auto-update D1）：解析 GitHub Release、比版本、挑附件、退避判斷。
 * 手機 AVD 與電視 TVReceiver 共用；不碰 Android API，JUnit 直接測。
 */
public final class UpdateLogic {

    private UpdateLogic() {
    }

    public static final String LATEST_RELEASE_API = "https://api.github.com/repos/JohnLiang119/avd/releases/latest";

    /** 附件前綴（Release 檔名為「前綴＋版號＋….apk」）。 */
    public static final String PREFIX_AVD = "AVD_";
    public static final String PREFIX_TV_RECEIVER = "TVReceiver_";
    public static final String PREFIX_PRIME_KEY = "PrimeKey_";

    /** 使用者在安裝畫面按「取消」後，同一版多久內不再跳出。 */
    public static final long DECLINE_BACKOFF_MS = 6 * 3_600_000L;
    /** 其他安裝失敗後多久再試。 */
    public static final long FAILURE_BACKOFF_MS = 3_600_000L;

    public static final class Asset {
        public final String name;
        public final String url;
        public final long size;

        public Asset(String name, String url, long size) {
            this.name = name;
            this.url = url;
            this.size = size;
        }
    }

    public static final class Release {
        public final String version;
        public final String title;
        public final List<Asset> assets;

        Release(String version, String title, List<Asset> assets) {
            this.version = version;
            this.title = title;
            this.assets = assets;
        }
    }

    /** 解析 `releases/latest` 的回應；格式錯誤丟 JSONException，沒有版號回 null。 */
    public static Release parseRelease(String json) throws JSONException {
        JSONObject o = new JSONObject(json);
        String version = versionFromTag(o.optString("tag_name", ""));
        if (version.isEmpty()) return null;
        List<Asset> assets = new ArrayList<>();
        JSONArray arr = o.optJSONArray("assets");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject a = arr.optJSONObject(i);
                if (a == null) continue;
                String name = a.optString("name", "");
                String url = a.optString("browser_download_url", "");
                if (name.isEmpty() || !url.startsWith("https://")) continue;
                assets.add(new Asset(name, url, a.optLong("size", -1)));
            }
        }
        return new Release(version, o.optString("name", ""), Collections.unmodifiableList(assets));
    }

    /** 「v1.0.196」→「1.0.196」；取不到回空字串。 */
    public static String versionFromTag(String tag) {
        if (tag == null) return "";
        int i = 0;
        while (i < tag.length() && !Character.isDigit(tag.charAt(i))) i++;
        return tag.substring(i).trim();
    }

    /** 逐段比數字：a 較新回正數，相同 0，較舊負數。非數字段視為 0。 */
    public static int compareVersions(String a, String b) {
        String[] pa = versionFromTag(a).split("\\.");
        String[] pb = versionFromTag(b).split("\\.");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            int x = i < pa.length ? parsePart(pa[i]) : 0;
            int y = i < pb.length ? parsePart(pb[i]) : 0;
            if (x != y) return x > y ? 1 : -1;
        }
        return 0;
    }

    private static int parsePart(String s) {
        int end = 0;
        while (end < s.length() && Character.isDigit(s.charAt(end))) end++;
        if (end == 0) return 0;
        try {
            return Integer.parseInt(s.substring(0, end));
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }

    /** 依前綴挑附件（前綴大小寫須相符，結尾 .apk）；沒有回 null。 */
    public static Asset pickAsset(Release release, String prefix) {
        if (release == null) return null;
        for (Asset a : release.assets) {
            if (a.name.startsWith(prefix) && a.name.toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) return a;
        }
        return null;
    }

    /** 遠端版本是否比已安裝的新；已安裝版本未知（null）時視為不需要。 */
    public static boolean isNewer(String remote, String installed) {
        return installed != null && !installed.isEmpty() && compareVersions(remote, installed) > 0;
    }

    /** 退避期間是否已過：沒有紀錄（0）或時間倒退（改過系統時間）都視為已過。 */
    public static boolean backoffElapsed(long since, long backoffMs, long now) {
        return since <= 0 || now < since || now - since >= backoffMs;
    }

    /** 檔名只留安全字元，避免附件名稱帶路徑。 */
    public static String safeFileName(String name) {
        String s = name == null ? "" : name.replaceAll("[^A-Za-z0-9._-]", "_");
        return s.isEmpty() ? "update.apk" : s;
    }
}
