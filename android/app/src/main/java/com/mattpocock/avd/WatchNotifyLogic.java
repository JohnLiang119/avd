package com.mattpocock.avd;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/**
 * 手錶通知的純邏輯（OpenSpec watch-notify）：電視記憶體判斷與通知文字。不碰 Android API，JUnit 直接測。
 *
 * 電視端的回應格式見 tvreceiver 的 {@code MemLogic.toJson}；這裡只讀需要的欄位，
 * 缺欄位時以「不知道」處理，不丟例外（舊版電視沒有 autoClean）。
 */
final class WatchNotifyLogic {

    private WatchNotifyLogic() {
    }

    /** 電視記憶體查詢的開頭標記（與 tvreceiver {@code MemLogic.MAGIC} 相同）。 */
    static final byte[] TV_MAGIC = "AVDMEM01".getBytes(StandardCharsets.US_ASCII);
    /** 電視回應一行的上限：含 60 分鐘歷史，會超過影像握手的 4096 位元組。 */
    static final int TV_REPLY_MAX = 64 * 1024;
    /** 與電視紅燈門檻相同（tvreceiver {@code MemLogic.RED_BELOW_MB}），用來判斷歷史裡曾否紅燈。 */
    static final int RED_BELOW_MB = 300;
    /** 通知內文上限，超過以「…」截斷。 */
    static final int TEXT_MAX = 200;

    // ---- 電視 ----

    /** 上次詢問後記住的狀態；-1 表示還不知道（第一次詢問）。 */
    static final class TvState {
        final long cleanTs;
        final boolean redNotified;
        final long pollTs;

        TvState(long cleanTs, boolean redNotified, long pollTs) {
            this.cleanTs = cleanTs;
            this.redNotified = redNotified;
            this.pollTs = pollTs;
        }
    }

    static final TvState UNKNOWN = new TvState(-1, false, -1);

    /** 一次詢問的結果：新狀態、設定頁的一行說明，以及至多一則通知（title 為 null 表示不發）。 */
    static final class TvResult {
        final TvState state;
        final String summary;
        final String title;
        final String text;

        TvResult(TvState state, String summary, String title, String text) {
            this.state = state;
            this.summary = summary;
            this.title = title;
            this.text = text;
        }
    }

    /**
     * 判斷這次是否發通知（design.md D3）。依序只取第一個成立的：
     * 1. 有新的自動清理紀錄；2. 現在紅燈且這段紅燈還沒通知過；3. 上次詢問後的歷史曾低於紅燈門檻。
     *
     * @param offsetMs 手機時區位移，用來把電視回報的秒數換成 HH:mm
     */
    static TvResult evaluateTv(String json, TvState prev, long offsetMs) throws JSONException {
        JSONObject o = new JSONObject(json);
        int avail = o.optInt("avail", -1);
        String level = o.optString("state", "unknown");
        long ts = o.optLong("ts", 0);
        boolean red = "red".equals(level);
        String now = "現在剩 " + avail + " MB（" + levelLabel(level) + "）";

        JSONObject clean = o.optJSONObject("autoClean");
        long lastRunTs = clean == null ? 0 : clean.optLong("lastRunTs", 0);
        JSONArray killed = clean == null ? null : clean.optJSONArray("lastKilled");
        int killedCount = killed == null ? 0 : killed.length();
        int gain = clean == null ? 0 : clean.optInt("lastGainMB", 0);

        String title = null;
        String text = null;
        if (clean != null && prev.cleanTs >= 0 && lastRunTs > prev.cleanTs) {
            String at = hhmm(lastRunTs, offsetMs);
            if (killedCount > 0) {
                title = "電視已自動清理";
                text = at + " 清掉 " + killedCount + " 個 App" + (gain > 0 ? "，多出 " + gain + " MB" : "") + "；" + now;
            } else {
                title = "電視記憶體紅燈";
                text = at + " 沒有可清的 App；" + now;
            }
        } else if (red && !prev.redNotified) {
            title = "電視記憶體紅燈";
            text = "現在剩 " + avail + " MB";
        } else if (!red && !prev.redNotified && prev.pollTs > 0) {
            JSONArray history = o.optJSONArray("history");
            long minTs = 0;
            int min = Integer.MAX_VALUE;
            if (history != null) {
                for (int i = 0; i < history.length(); i++) {
                    JSONArray p = history.optJSONArray(i);
                    if (p == null || p.length() < 2) continue;
                    long t = p.optLong(0, 0);
                    int a = p.optInt(1, Integer.MAX_VALUE);
                    if (t > prev.pollTs && a < min) {
                        min = a;
                        minTs = t;
                    }
                }
            }
            if (min < RED_BELOW_MB) {
                title = "電視記憶體曾亮紅燈";
                text = hhmm(minTs, offsetMs) + " 最低剩 " + min + " MB；" + now;
            }
        }

        long cleanTs = clean == null ? prev.cleanTs : lastRunTs;
        TvState next = new TvState(cleanTs, red, ts > 0 ? ts : prev.pollTs);
        String summary = (ts > 0 ? hhmm(ts, offsetMs) + " " : "") + "電視" + levelLabel(level) + "，剩 " + avail + " MB";
        return new TvResult(next, summary, title, text == null ? null : clip(text));
    }

    /** 連不上電視時設定頁顯示的一行。 */
    static String unreachableSummary(long nowMs, long offsetMs, String host) {
        return hhmm(nowMs / 1000, offsetMs) + " 連不上電視（" + host + "）";
    }

    static String levelLabel(String level) {
        if ("red".equals(level)) return "紅燈";
        if ("yellow".equals(level)) return "黃燈";
        if ("green".equals(level)) return "綠燈";
        return "狀態不明";
    }

    /** 秒數（UTC）＋時區位移 → 24 小時制「HH:mm」。 */
    static String hhmm(long epochSec, long offsetMs) {
        long minutes = Math.floorDiv(epochSec * 1000 + offsetMs, 60_000L);
        long m = Math.floorMod(minutes, 1440);
        long h = m / 60;
        long mm = m % 60;
        return (h < 10 ? "0" : "") + h + (mm < 10 ? ":0" : ":") + mm;
    }

    // ---- 文字 ----

    /** 鬧鐘響起的內文：「頻道 播放中，預計 HH:mm 停止」。 */
    static String radioText(String channelName, String until) {
        String name = channelName == null || channelName.trim().isEmpty() ? "鬧鐘" : channelName.trim();
        return clip(name + " 播放中，預計 " + until + " 停止");
    }

    /** 超過 {@link #TEXT_MAX} 字以「…」截斷；null 視為空字串。 */
    static String clip(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.codePointCount(0, t.length()) <= TEXT_MAX) return t;
        int end = t.offsetByCodePoints(0, TEXT_MAX - 1);
        return t.substring(0, end) + "…";
    }
}
