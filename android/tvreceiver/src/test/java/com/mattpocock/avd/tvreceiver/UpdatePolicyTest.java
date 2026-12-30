package com.mattpocock.avd.tvreceiver;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import org.junit.Test;

public class UpdatePolicyTest {

    private static final long MIN = 60_000L;
    private static final long NOW = 1_800_000_000_000L;
    private static final String HOME = "com.google.android.tvlauncher";
    private static final String INSTALLER = "com.google.android.packageinstaller";

    /** 在桌面停留 10 分鐘、什麼都沒在播：可以跳。 */
    private static UpdatePolicy.Screen idle() {
        UpdatePolicy.Screen s = new UpdatePolicy.Screen();
        s.usageAccess = true;
        s.foreground = HOME;
        s.foregroundIdle = true;
        s.foregroundSinceMs = NOW - 10 * MIN;
        s.quietForMs = 10 * MIN;
        return s;
    }

    @Test
    public void idleOnHomeScreenMayPrompt() {
        assertNull(UpdatePolicy.busyReason(idle(), NOW, false));
    }

    @Test
    public void watchingAnotherAppIsBusy() {
        UpdatePolicy.Screen s = idle();
        s.foreground = "com.netflix.ninja";
        s.foregroundIdle = false;
        s.foregroundSinceMs = NOW - 90 * MIN; // 看了很久也一樣不跳
        assertEquals("前景是 com.netflix.ninja", UpdatePolicy.busyReason(s, NOW, false));
    }

    @Test
    public void castingDreamingScreenOffAndSoundAreBusy() {
        UpdatePolicy.Screen s = idle();
        s.casting = true;
        assertEquals("手機投放中", UpdatePolicy.busyReason(s, NOW, false));
        s = idle();
        s.dreaming = true;
        assertEquals("螢幕保護中", UpdatePolicy.busyReason(s, NOW, false));
        s = idle();
        s.interactive = false;
        assertEquals("螢幕關著", UpdatePolicy.busyReason(s, NOW, false));
        // 在桌面但有 App 在背景或子母畫面播放
        s = idle();
        s.musicActive = true;
        assertEquals("正在播放聲音", UpdatePolicy.busyReason(s, NOW, false));
    }

    @Test
    public void justReturnedToHomeWaitsThreeMinutes() {
        UpdatePolicy.Screen s = idle();
        s.foregroundSinceMs = NOW - 2 * MIN;
        assertNotNull(UpdatePolicy.busyReason(s, NOW, false));
        s.foregroundSinceMs = NOW - UpdatePolicy.DWELL_MS + 1;
        assertNotNull(UpdatePolicy.busyReason(s, NOW, false));
        s.foregroundSinceMs = NOW - UpdatePolicy.DWELL_MS;
        assertNull(UpdatePolicy.busyReason(s, NOW, false));
        // 系統時間倒退（事件時間在未來）不能永遠擋住
        s.foregroundSinceMs = NOW + 60 * MIN;
        assertNull(UpdatePolicy.busyReason(s, NOW, false));
    }

    @Test
    public void justWokenUpWaitsEvenIfHomeHasBeenForegroundForHours() {
        // 螢幕保護剛結束：前景一直是桌面（沒有新的前景事件），但才剛有人回來
        UpdatePolicy.Screen s = idle();
        s.foregroundSinceMs = NOW - 600 * MIN;
        s.quietForMs = 0;
        assertEquals("閒置還不到 3 分鐘", UpdatePolicy.busyReason(s, NOW, false));
        s.quietForMs = 2 * MIN;
        assertNotNull(UpdatePolicy.busyReason(s, NOW, false));
        s.quietForMs = 3 * MIN;
        assertNull(UpdatePolicy.busyReason(s, NOW, false));
        // 沒有其他原因時 blocker 為 null，只是閒置還不夠久
        s.quietForMs = 0;
        assertNull(UpdatePolicy.blocker(s, false));
        s.dreaming = true;
        assertEquals("螢幕保護中", UpdatePolicy.blocker(s, false));
    }

    @Test
    public void unknownForegroundIsTreatedAsBusy() {
        UpdatePolicy.Screen s = idle();
        s.foreground = null;
        s.foregroundIdle = false;
        assertEquals("還不知道前景是哪個 App", UpdatePolicy.busyReason(s, NOW, false));
    }

    @Test
    public void withoutUsageAccessOnlyOwnScreenCounts() {
        UpdatePolicy.Screen s = new UpdatePolicy.Screen();
        s.usageAccess = false;
        // 不知道在看什麼：保守起見不跳
        assertTrue(UpdatePolicy.busyReason(s, NOW, false).startsWith("無法判斷前景 App"));
        // 自己的畫面開著，但才剛開
        s.selfResumedSinceMs = NOW - MIN;
        assertNotNull(UpdatePolicy.busyReason(s, NOW, false));
        // 開著滿 3 分鐘
        s.selfResumedSinceMs = NOW - 3 * MIN;
        s.quietForMs = 3 * MIN;
        assertNull(UpdatePolicy.busyReason(s, NOW, false));
        // 沒有存取權時不採用可能過期的前景資訊
        s.foreground = "com.netflix.ninja";
        s.foregroundIdle = false;
        assertNull(UpdatePolicy.busyReason(s, NOW, false));
        // 投放中仍然不跳
        s.casting = true;
        assertEquals("手機投放中", UpdatePolicy.busyReason(s, NOW, false));
    }

    @Test
    public void forcedOnlyNeedsTheScreenOn() {
        UpdatePolicy.Screen s = idle();
        s.foreground = "com.netflix.ninja";
        s.foregroundIdle = false;
        s.musicActive = true;
        s.casting = true;
        s.dreaming = true;
        assertNull(UpdatePolicy.busyReason(s, NOW, true));
        s.interactive = false;
        assertEquals("螢幕關著", UpdatePolicy.busyReason(s, NOW, true));
    }

    @Test
    public void idleForegroundIsHomeOrSelf() {
        Set<String> homes = new HashSet<>(Arrays.asList(HOME, "com.spocky.projengmenu"));
        String self = "com.mattpocock.avd.tvreceiver";
        assertTrue(UpdatePolicy.isIdleForeground(HOME, self, homes));
        assertTrue(UpdatePolicy.isIdleForeground("com.spocky.projengmenu", self, homes)); // 另外安裝的桌面
        assertTrue(UpdatePolicy.isIdleForeground(self, self, homes));
        assertFalse(UpdatePolicy.isIdleForeground("com.netflix.ninja", self, homes));
        assertFalse(UpdatePolicy.isIdleForeground(null, self, homes));
        assertFalse(UpdatePolicy.isIdleForeground(HOME, self, null));
    }

    @Test
    public void foregroundKeepsLatestEvent() {
        UpdatePolicy.Foreground fg = new UpdatePolicy.Foreground();
        assertNull(fg.pkg);
        fg.onEvent(HOME, 1000);
        fg.onEvent("com.netflix.ninja", 5000);
        assertEquals("com.netflix.ninja", fg.pkg);
        assertEquals(5000, fg.sinceMs);
        // 重複查詢的重疊部分（較舊的事件）不能把前景改回去
        fg.onEvent(HOME, 1000);
        assertEquals("com.netflix.ninja", fg.pkg);
        fg.onEvent(null, 9000);
        fg.onEvent("", 9000);
        assertEquals("com.netflix.ninja", fg.pkg);
        // 同一個 App 再次到前景：時間更新（代表剛剛還在操作）
        fg.onEvent("com.netflix.ninja", 8000);
        assertEquals(8000, fg.sinceMs);
        fg.clear();
        assertNull(fg.pkg);
        assertEquals(0, fg.sinceMs);
    }

    // ---- 安裝畫面開著之後 ----

    private static final long T0 = 500_000L; // elapsedRealtime

    private static UpdatePolicy.Dialog dialog() {
        UpdatePolicy.Dialog d = new UpdatePolicy.Dialog(T0, NOW);
        d.pkg = INSTALLER;
        return d;
    }

    private static UpdatePolicy.Foreground fg(String pkg, long sinceWall) {
        UpdatePolicy.Foreground f = new UpdatePolicy.Foreground();
        f.onEvent(pkg, sinceWall);
        return f;
    }

    @Test
    public void dialogStillShowingWaitsForever() {
        UpdatePolicy.Dialog d = dialog();
        UpdatePolicy.Foreground f = fg(INSTALLER, NOW + 300);
        assertEquals(UpdatePolicy.DIALOG_WAIT, d.state(true, f, true, T0 + MIN, NOW + MIN));
        assertTrue(d.seen);
        // 三天沒人按也不重開、不放棄
        long days = 3 * 24 * 60 * MIN;
        assertEquals(UpdatePolicy.DIALOG_WAIT, d.state(true, f, true, T0 + days, NOW + days));
    }

    @Test
    public void pressingHomeCountsAsCancel() {
        UpdatePolicy.Dialog d = dialog();
        assertEquals(UpdatePolicy.DIALOG_WAIT, d.state(true, fg(INSTALLER, NOW + 300), true, T0 + MIN, NOW + MIN));
        // 回到桌面才 10 秒：先不下結論
        UpdatePolicy.Foreground home = fg(HOME, NOW + 2 * MIN - 10_000);
        assertEquals(UpdatePolicy.DIALOG_WAIT, d.state(true, home, true, T0 + 2 * MIN, NOW + 2 * MIN));
        // 離開超過 30 秒：視同取消
        assertEquals(UpdatePolicy.DIALOG_LEFT, d.state(true, home, true, T0 + 3 * MIN, NOW + 3 * MIN));
    }

    @Test
    public void leavingQuicklyIsStillDetectedFromEvents() {
        // 安裝畫面出現 5 秒就按 Home：下一次查看時前景已經是桌面，但事件裡看得到安裝畫面到過前景
        UpdatePolicy.Dialog d = dialog();
        d.onForegroundEvent(INSTALLER, NOW + 300);
        assertTrue(d.seen);
        assertEquals(UpdatePolicy.DIALOG_LEFT, d.state(true, fg(HOME, NOW + 5_000), true, T0 + MIN, NOW + MIN));
    }

    @Test
    public void eventsBeforeTheDialogDoNotCount() {
        UpdatePolicy.Dialog d = dialog();
        d.onForegroundEvent(INSTALLER, NOW - MIN); // 上次安裝留下的舊事件
        d.onForegroundEvent(HOME, NOW + 300);
        assertFalse(d.seen);
        // 送出前幾秒內的事件算（連續第二個安裝畫面，時鐘有些微誤差）
        d.onForegroundEvent(INSTALLER, NOW - 2_000);
        assertTrue(d.seen);
        // 還不知道安裝畫面是哪個套件時不記
        UpdatePolicy.Dialog unknown = new UpdatePolicy.Dialog(T0, NOW);
        unknown.onForegroundEvent(INSTALLER, NOW + 300);
        assertFalse(unknown.seen);
    }

    @Test
    public void screenOffOrScreensaverDoesNotCountAsLeaving() {
        UpdatePolicy.Dialog d = dialog();
        d.seen = true;
        // 有些電視的螢幕保護是一般畫面，會變成前景
        UpdatePolicy.Foreground saver = fg("com.vendor.screensaver", NOW + MIN);
        assertEquals(UpdatePolicy.DIALOG_WAIT, d.state(true, saver, false, T0 + 30 * MIN, NOW + 30 * MIN));
        // 回到安裝畫面後繼續等
        UpdatePolicy.Foreground back = fg(INSTALLER, NOW + 31 * MIN);
        assertEquals(UpdatePolicy.DIALOG_WAIT, d.state(true, back, true, T0 + 32 * MIN, NOW + 32 * MIN));
    }

    @Test
    public void dialogThatNeverAppearedIsRetriedLater() {
        UpdatePolicy.Dialog d = dialog();
        UpdatePolicy.Foreground home = fg(HOME, NOW - 20 * MIN);
        assertEquals(UpdatePolicy.DIALOG_WAIT, d.state(true, home, true, T0 + MIN, NOW + MIN));
        assertEquals(UpdatePolicy.DIALOG_WAIT,
                d.state(true, home, true, T0 + UpdatePolicy.DIALOG_APPEAR_MS - 1, NOW + 9 * MIN));
        assertEquals(UpdatePolicy.DIALOG_NEVER_SHOWN,
                d.state(true, home, true, T0 + UpdatePolicy.DIALOG_APPEAR_MS, NOW + 10 * MIN));
        assertFalse(d.seen);
    }

    @Test
    public void withoutForegroundInfoGiveUpAfterTenMinutes() {
        // 沒有使用記錄存取權
        UpdatePolicy.Dialog d = dialog();
        assertEquals(UpdatePolicy.DIALOG_WAIT, d.state(false, null, true, T0 + 9 * MIN, NOW + 9 * MIN));
        assertEquals(UpdatePolicy.DIALOG_NO_ANSWER, d.state(false, null, true, T0 + 10 * MIN, NOW + 10 * MIN));
        // 不知道安裝畫面是哪個套件
        UpdatePolicy.Dialog unknown = new UpdatePolicy.Dialog(T0, NOW);
        assertEquals(UpdatePolicy.DIALOG_WAIT, unknown.state(true, fg(HOME, NOW + MIN), true, T0 + 2 * MIN, NOW + 2 * MIN));
        assertEquals(UpdatePolicy.DIALOG_NO_ANSWER,
                unknown.state(true, fg(HOME, NOW + MIN), true, T0 + 10 * MIN, NOW + 10 * MIN));
        // 還沒有任何前景事件
        assertEquals(UpdatePolicy.DIALOG_NO_ANSWER,
                dialog().state(true, new UpdatePolicy.Foreground(), true, T0 + 10 * MIN, NOW + 10 * MIN));
    }
}
