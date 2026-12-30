package com.mattpocock.avd.tvreceiver;

/**
 * 電視自動更新「何時可以跳安裝畫面、安裝畫面後來怎麼了」的純邏輯（OpenSpec tv-update-quiet D1、D2）。
 * 不碰 Android API，JUnit 直接測。
 */
final class UpdatePolicy {

    private UpdatePolicy() {
    }

    /** 要閒置多久才跳安裝畫面（看完一部片回桌面挑下一部、或剛喚醒電視時不打斷）。 */
    static final long DWELL_MS = 3 * 60_000L;
    /**
     * 安裝畫面多久沒有出現在前景，視為沒有開成功（放棄這次，之後再試）。
     * 刻意放寬：萬一某台電視的安裝畫面套件認不出來，使用者仍有這麼久可以按「安裝」。
     */
    static final long DIALOG_APPEAR_MS = 10 * 60_000L;
    /** 比對前景事件與送出時間時容許的誤差。 */
    static final long DIALOG_EVENT_SLACK_MS = 5_000L;
    /** 離開安裝畫面多久才認定是使用者把它關掉（避免把一閃而過的系統畫面當成離開）。 */
    static final long DIALOG_LEFT_MS = 30_000L;
    /** 無法判斷前景 App 時，安裝畫面多久沒有結果視同取消。 */
    static final long DIALOG_BLIND_MS = 10 * 60_000L;

    /** 判斷當下電視狀態所需的資訊。 */
    static final class Screen {
        boolean interactive = true;
        boolean dreaming;
        boolean casting;
        boolean musicActive;
        /** 是否有使用記錄存取權（才知道前景是哪個 App）。 */
        boolean usageAccess;
        /** 前景 App 的套件；還不知道為 null。 */
        String foreground;
        /** 前景 App 何時到前景（System.currentTimeMillis）。 */
        long foregroundSinceMs;
        /** 前景是桌面或 TVReceiver 自己的畫面。 */
        boolean foregroundIdle;
        /** TVReceiver 自己的畫面何時開始顯示；沒有在顯示為 0。 */
        long selfResumedSinceMs;
        /**
         * 呼叫端已經連續多久看到「沒有不能跳的原因」（螢幕剛亮、螢幕保護剛結束、聲音剛停時從 0 算起）。
         * 這些狀態改變時前景 App 不一定有新事件，所以要另外計時。
         */
        long quietForMs;
    }

    /**
     * 現在不能跳安裝畫面的原因（不含「閒置還不夠久」）；沒有時回傳 null。
     *
     * @param forced adb 要求立即安裝：只要螢幕亮著就跳
     */
    static String blocker(Screen s, boolean forced) {
        if (!s.interactive) return "螢幕關著";
        if (forced) return null;
        if (s.dreaming) return "螢幕保護中";
        if (s.casting) return "手機投放中";
        if (s.musicActive) return "正在播放聲音";
        if (s.usageAccess) {
            if (s.foreground == null) return "還不知道前景是哪個 App";
            if (!s.foregroundIdle) return "前景是 " + s.foreground;
        } else if (s.selfResumedSinceMs <= 0) {
            // 取不到資訊時視為有在看（保守）；只有自己的畫面開著時才確定沒有在看別的
            return "無法判斷前景 App（沒有使用記錄存取權），開著 TVReceiver 畫面時才安裝";
        }
        return null;
    }

    /**
     * 現在不適合跳安裝畫面的原因；可以跳時回傳 null。
     * 除了 {@link #blocker} 的條件，還要已經閒置 {@link #DWELL_MS}：
     * 前景換成桌面（或自己的畫面）夠久，而且呼叫端連續看到沒有其他原因也夠久。
     */
    static String busyReason(Screen s, long nowMs, boolean forced) {
        String blocker = blocker(s, forced);
        if (blocker != null || forced) return blocker;
        long since = s.usageAccess ? s.foregroundSinceMs : s.selfResumedSinceMs;
        // 系統時間倒退（since 在未來）時不以前景時間擋
        long idleFor = nowMs >= since ? Math.min(nowMs - since, s.quietForMs) : s.quietForMs;
        return idleFor < DWELL_MS ? "閒置還不到 3 分鐘" : null;
    }

    /** 前景是否算閒置：桌面，或 TVReceiver 自己。 */
    static boolean isIdleForeground(String foreground, String self, java.util.Set<String> homes) {
        return foreground != null && (foreground.equals(self) || homes != null && homes.contains(foreground));
    }

    /** 由前景事件（依時間先後餵入）記住目前的前景 App。 */
    static final class Foreground {
        String pkg;
        long sinceMs;

        /** 一個「移到前景」事件；比已知更舊的（重複查詢的重疊部分）略過。 */
        void onEvent(String eventPkg, long timeMs) {
            if (eventPkg == null || eventPkg.isEmpty() || timeMs < sinceMs) return;
            pkg = eventPkg;
            sinceMs = timeMs;
        }

        void clear() {
            pkg = null;
            sinceMs = 0;
        }
    }

    /** 繼續等使用者按。 */
    static final int DIALOG_WAIT = 0;
    /** 使用者離開了安裝畫面（按 Home 或開了別的 App）：視同取消。 */
    static final int DIALOG_LEFT = 1;
    /** 安裝畫面沒有出現：這次放棄，之後再試。 */
    static final int DIALOG_NEVER_SHOWN = 2;
    /** 無法判斷前景，而且太久沒有結果：視同取消。 */
    static final int DIALOG_NO_ANSWER = 3;

    /** 一個已經送出、正在等使用者按的安裝畫面。 */
    static final class Dialog {
        /** 安裝畫面所屬的套件；系統還沒告知時為 null。 */
        String pkg;
        /** 送出的時間（SystemClock.elapsedRealtime），用來算等了多久。 */
        final long startedAtMs;
        /** 送出的時間（System.currentTimeMillis），用來對前景事件。 */
        final long startedWallMs;
        /** 安裝畫面是否曾經在前景。 */
        boolean seen;

        Dialog(long startedAtMs, long startedWallMs) {
            this.startedAtMs = startedAtMs;
            this.startedWallMs = startedWallMs;
        }

        /** 一個「移到前景」事件：送出之後安裝畫面到過前景就記下來（即使使用者馬上又離開）。 */
        void onForegroundEvent(String eventPkg, long wallMs) {
            if (pkg != null && pkg.equals(eventPkg) && wallMs >= startedWallMs - DIALOG_EVENT_SLACK_MS) seen = true;
        }

        /**
         * @param usageAccess 是否有使用記錄存取權
         * @param fg          目前的前景（usageAccess 為 false 時不看）
         * @param watching    螢幕亮著且不在螢幕保護（否則不下「離開」的結論）
         * @param elapsedMs   SystemClock.elapsedRealtime
         * @param wallMs      System.currentTimeMillis（與前景事件同一個時鐘）
         */
        int state(boolean usageAccess, Foreground fg, boolean watching, long elapsedMs, long wallMs) {
            long waited = elapsedMs - startedAtMs;
            if (!usageAccess || pkg == null || fg == null || fg.pkg == null) {
                return waited >= DIALOG_BLIND_MS ? DIALOG_NO_ANSWER : DIALOG_WAIT;
            }
            if (fg.pkg.equals(pkg)) {
                seen = true;
                return DIALOG_WAIT;
            }
            if (!seen) return waited >= DIALOG_APPEAR_MS ? DIALOG_NEVER_SHOWN : DIALOG_WAIT;
            if (!watching) return DIALOG_WAIT;
            long away = wallMs - fg.sinceMs;
            return away < 0 || away >= DIALOG_LEFT_MS ? DIALOG_LEFT : DIALOG_WAIT;
        }
    }
}
