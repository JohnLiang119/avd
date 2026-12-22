package com.mattpocock.avd.tvreceiver;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

public class CleanLogicTest {

    private static BufferedReader reader(String s) {
        return new BufferedReader(new StringReader(s));
    }

    // ---- 觸發判斷 ----

    private static int decide(long redFor, boolean enabled, boolean off, boolean dream, boolean streaming, long since,
                              boolean running) {
        return CleanLogic.decide(redFor, enabled, off, dream, streaming, since, running);
    }

    @Test
    public void decideWaitsThirtySecondsOfRed() {
        assertEquals(CleanLogic.NOT_RED, decide(-1, true, false, false, false, Long.MAX_VALUE, false));
        assertEquals(CleanLogic.HOLDING, decide(29_999, true, false, false, false, Long.MAX_VALUE, false));
        assertEquals(CleanLogic.RUN, decide(30_000, true, false, false, false, Long.MAX_VALUE, false));
    }

    @Test
    public void decideChecksSwitchScreenStreamingCooldownInOrder() {
        assertEquals(CleanLogic.SKIP_DISABLED, decide(60_000, false, true, true, true, 0, true));
        assertEquals(CleanLogic.SKIP_SCREEN_OFF, decide(60_000, true, true, true, true, 0, true));
        assertEquals(CleanLogic.SKIP_DREAMING, decide(60_000, true, false, true, true, 0, true));
        // 冷卻中開始串流也要記「串流中，略過」
        assertEquals(CleanLogic.SKIP_STREAMING, decide(60_000, true, false, false, true, 0, true));
        assertEquals(CleanLogic.COOLDOWN, decide(60_000, true, false, false, false, 119_999, false));
        assertEquals(CleanLogic.BUSY, decide(60_000, true, false, false, false, 120_000, true));
        assertEquals(CleanLogic.RUN, decide(60_000, true, false, false, false, 120_000, false));
    }

    @Test
    public void skipTextOnlyForLoggedReasons() {
        assertEquals("自動清理：紅燈持續 35 秒，串流中，略過",
                CleanLogic.prefix(35_900) + CleanLogic.skipText(CleanLogic.SKIP_STREAMING));
        assertEquals("總開關關閉，略過", CleanLogic.skipText(CleanLogic.SKIP_DISABLED));
        assertEquals("螢幕關閉，略過", CleanLogic.skipText(CleanLogic.SKIP_SCREEN_OFF));
        assertEquals("螢幕保護程式中，略過", CleanLogic.skipText(CleanLogic.SKIP_DREAMING));
        assertNull(CleanLogic.skipText(CleanLogic.HOLDING));
        assertNull(CleanLogic.skipText(CleanLogic.COOLDOWN));
        assertNull(CleanLogic.skipText(CleanLogic.BUSY));
        assertNull(CleanLogic.skipText(CleanLogic.RUN));
    }

    // ---- 絕對不殺清單 ----

    @Test
    public void neverKillListMatchesByPrefix() {
        for (String pkg : new String[]{
                "com.mattpocock.avd.tvreceiver", "com.mattpocock.primekey", "com.spocky.projengmenu",
                "com.google.android.tvlauncher", "android", "android.process.media", "com.android.systemui",
                "com.google.android.inputmethod.latin", "com.google.android.gms", "com.google.android.gsf",
                "com.xiaomi.mitv.upgrade", "com.mediatek.wwtv.tvcenter", "com.mitv.tvhome", "xiaomi.tvservice",
                "com.netflix.ninja", "org.smarttube.stable", "com.js.litv.home", "com.hgtv.star"}) {
            assertTrue(pkg, CleanLogic.isProtected(pkg, null));
        }
        for (String pkg : new String[]{
                "com.google.android.youtube.tv", "com.disney.disneyplus", "com.amazon.amazonvideo.livingroom",
                "org.xbmc.kodi"}) {
            assertFalse(pkg, CleanLogic.isProtected(pkg, null));
        }
        assertTrue(CleanLogic.isProtected(null, null));
        assertTrue(CleanLogic.isProtected("", null));
    }

    @Test
    public void extraProtectionFromPreferences() {
        List<String> extras = Arrays.asList(" com.disney. ", "", null, "org.xbmc.kodi");
        assertTrue(CleanLogic.isProtected("com.disney.disneyplus", extras));
        assertTrue(CleanLogic.isProtected("org.xbmc.kodi", extras));
        assertFalse(CleanLogic.isProtected("com.google.android.youtube.tv", extras)); // 空白項目不會比對到全部
    }

    // ---- dumpsys activity oom ----

    @Test
    public void parseUidForms() {
        assertEquals(1000, CleanLogic.parseUid("1000"));
        assertEquals(10050, CleanLogic.parseUid("u0a50"));
        assertEquals(1_010_003, CleanLogic.parseUid("u10a3"));
        assertEquals(10050, CleanLogic.parseUid("u0a50i3"));
        assertEquals(1000, CleanLogic.parseUid("u0s1000"));
        assertEquals(-1, CleanLogic.parseUid("x"));
        assertEquals(-1, CleanLogic.parseUid("u"));
        assertEquals(-1, CleanLogic.parseUid("u0"));
        assertEquals(-1, CleanLogic.parseUid("u0a"));
        assertEquals(-1, CleanLogic.parseUid(null));
    }

    private static final String OOM = ""
            + "ACTIVITY MANAGER RUNNING PROCESSES (dumpsys activity oom)\n"
            + "  OOM levels:\n"
            + "    -900: SYSTEM_ADJ (   73,728K)\n"
            + "  Process OOM control (12 total, non-act at 2, non-svc at 2):\n"
            + "    PERS #11: sys   F/ /PER  trm: 0 1023:system/1000 (fixed)\n"
            + "        oom: max=-900 curRaw=-900 setRaw=-900 cur=-900 set=-900\n"
            + "        state: cur=PER  set=PER  lastPss=180MB lastSwapPss=0.00 lastCachedPss=0.00\n"
            + "    PERS #10: pers  F/ /PER  trm: 0 1500:com.android.systemui/u0a20 (fixed)\n"
            + "    Proc # 0: fore  T/A/TOP  trm: 0 4567:com.hgtv.star/u0a50 (top-activity)\n"
            + "    Proc # 1: vis   F/ /IMPF trm: 0 3333:com.google.android.leanback.ime/u0a33 (service)\n"
            + "    Proc # 2: prcp  F/S/FGS  trm: 0 3000:com.mattpocock.avd.tvreceiver/u0a90 (fg-service)\n"
            + "    Proc # 3: svc   B/ /SVC  trm: 0 3100:com.example.service/u0a91 (started-services)\n"
            + "    Proc # 4: prev  B/ /LAST trm: 0 3200:com.example.prev/u0a92 (previous)\n"
            + "    Proc # 5: cch+ 5 B/ /CEM  trm: 0 2345:com.example.cached/u0a61 (cch-empty)\n"
            + "    Proc # 6: cch+15 B/ /CAC  trm:15 2400:com.example.cached:remote/u0a61 (cch-act)\n"
            + "    Proc # 7: cch+ 3 B/ /SVC  trm: 0 2500:com.example.oldsvc/u0a62 (cch-started-services)\n"
            + "    Proc # 8: cch+ 7 B/ /CEM  trm: 0 2600:com.example.sandbox:sandboxed_process0/u0a63i2 (cch-empty)\n"
            + "    Proc # 9: fore   T /A/TOP  LCM  t: 0 4800:com.example.newer/u0a70 (top-activity)\n";

    private static CleanLogic.ProcState find(CleanLogic.OomResult r, String name) {
        for (CleanLogic.ProcState p : r.procs) {
            if (p.processName.equals(name)) return p;
        }
        throw new AssertionError("找不到 " + name);
    }

    @Test
    public void parseOomStatesReadsEveryProcessLine() throws IOException {
        CleanLogic.OomResult r = CleanLogic.parseOomStates(reader(OOM));
        assertFalse(r.denied);
        assertEquals(12, r.procs.size());

        CleanLogic.ProcState system = find(r, "system");
        assertTrue(system.persistent);
        assertEquals(1000, system.uid);
        assertFalse(system.isIdle());

        CleanLogic.ProcState top = find(r, "com.hgtv.star");
        assertEquals("fore", top.adj);
        assertEquals('A', top.fg);
        assertEquals("TOP", top.procState);
        assertEquals(10050, top.uid);
        assertTrue(top.isForeground());
        assertFalse(top.isIdle());

        CleanLogic.ProcState fgs = find(r, "com.mattpocock.avd.tvreceiver");
        assertEquals('S', fgs.fg);
        assertFalse(fgs.isForeground());
        assertFalse(fgs.isIdle());

        assertFalse(find(r, "com.google.android.leanback.ime").isIdle()); // 可見
        assertFalse(find(r, "com.example.service").isIdle()); // 執行中的服務被殺會自動重啟
        assertFalse(find(r, "com.example.oldsvc").isIdle()); // 快取層級但程序狀態仍是服務
        assertTrue(find(r, "com.example.prev").isIdle());

        CleanLogic.ProcState cached = find(r, "com.example.cached");
        assertEquals("cch", cached.adj);
        assertEquals(' ', cached.fg);
        assertEquals("CEM", cached.procState);
        assertEquals(10061, cached.uid);
        assertTrue(cached.isIdle());
        assertFalse(cached.isForeground());
        assertTrue(find(r, "com.example.cached:remote").isIdle());

        CleanLogic.ProcState isolated = find(r, "com.example.sandbox:sandboxed_process0");
        assertEquals(10063, isolated.uid);
        assertTrue(isolated.isIdle());

        CleanLogic.ProcState newer = find(r, "com.example.newer"); // 新版格式（排程群組兩個字元、LCM、t:）
        assertEquals("TOP", newer.procState);
        assertTrue(newer.isForeground());
    }

    @Test
    public void parseOomStatesStopsOnPermissionDenial() throws IOException {
        CleanLogic.OomResult r = CleanLogic.parseOomStates(reader(
                "Permission Denial: can't dump ActivityManager from from pid=1, uid=10090 without permission "
                        + "android.permission.DUMP\n" + OOM));
        assertTrue(r.denied);
        assertTrue(r.procs.isEmpty());
        assertTrue(r.errorLine.startsWith("Permission Denial"));
    }

    @Test
    public void unknownAdjOrStateCountsAsBusy() {
        assertFalse(new CleanLogic.ProcState("a.b", 10001, "zzz", ' ', "CEM", false).isIdle());
        assertFalse(new CleanLogic.ProcState("a.b", 10001, "cch", ' ', "RCVR", false).isIdle());
        assertFalse(new CleanLogic.ProcState("a.b", 10001, "cch", ' ', "CEM", true).isIdle());
        assertTrue(new CleanLogic.ProcState("a.b", 10001, "cch", ' ', "CRE", false).isIdle());
    }

    // ---- dumpsys audio ----

    private static final String AUDIO = ""
            + "Audio event log: phone state (logged after successfull call to AudioSystem.setPhoneState(int))\n"
            + "\n"
            + "PlaybackActivityMonitor dump time: 3:07:30 PM\n"
            + "\n"
            + "  playback listeners:\n"
            + " (S)com.android.server.audio.PlaybackActivityMonitor$PlayMonitorClient@1\n"
            + "\n"
            + "\n"
            + "  players:\n"
            + "  ID:15 -- type:android.media.AudioTrack -- u/pid:10061/2345 -- state:started -- attr:AudioAttributes:"
            + " usage=USAGE_MEDIA content=CONTENT_TYPE_MOVIE flags=0x800 tags= bundle=null -- session ID:57\n"
            + "  ID:23 -- type:android.media.MediaPlayer -- u/pid:10092/3200 -- state:paused -- attr:AudioAttributes:"
            + " usage=USAGE_MEDIA content=CONTENT_TYPE_MUSIC flags=0x0 tags= bundle=null -- session ID:65\n"
            + "  ID:31 -- type:android.media.SoundPool -- u/pid:1000/1023 -- state:idle -- attr:AudioAttributes:"
            + " usage=USAGE_ASSISTANCE_SONIFICATION content=CONTENT_TYPE_SONIFICATION flags=0x0 tags= bundle=null"
            + " -- session ID:0\n"
            + "\n"
            + "  ducked players piids:\n"
            + "\n"
            + "  muted player piids:\n"
            + "\n"
            + "  banned uids:\n"
            + "\n"
            + "  new player piid:40 uid/pid:10077/9999 type:android.media.AudioTrack\n"
            + "  player piid:40 state:started\n";

    @Test
    public void parseAudioPlayersReturnsStartedUids() throws IOException {
        assertEquals(Collections.singleton(10061), CleanLogic.parseAudioPlayers(reader(AUDIO)));
    }

    @Test
    public void parseAudioPlayersOldFormat() throws IOException {
        Set<Integer> uids = CleanLogic.parseAudioPlayers(reader("  players:\n"
                + "  AudioPlaybackConfiguration piid:15 type:android.media.AudioTrack u/pid:10061/2345 state:started"
                + " attr:AudioAttributes: usage=USAGE_MEDIA sessionId:57\n"
                + "  AudioPlaybackConfiguration piid:16 type:android.media.AudioTrack u/pid:10062/2346 state:stopped"
                + " attr:AudioAttributes: usage=USAGE_MEDIA sessionId:58\n"));
        assertEquals(Collections.singleton(10061), uids);
    }

    @Test
    public void parseAudioPlayersUnavailable() throws IOException {
        assertNull(CleanLogic.parseAudioPlayers(reader("Audio event log\n  nothing here\n")));
        assertNull(CleanLogic.parseAudioPlayers(reader(
                "Permission Denial: can't dump audio from pid=1, uid=10090\n" + AUDIO)));
        assertNull(CleanLogic.parseAudioPlayers(reader("  players:\n  ID:1 -- u/pid:abc/1 -- state:started\n")));
        // 有段落但沒有任何播放者：確定沒有在播
        assertEquals(Collections.emptySet(), CleanLogic.parseAudioPlayers(reader("  players:\n\n  ducked players piids:\n")));
    }

    // ---- dumpsys notification ----

    private static final String NOTIFICATIONS = ""
            + "Current Notification Manager state:\n"
            + "  Notification List:\n"
            + "    NotificationRecord(0x0a1b2c3d: pkg=com.mattpocock.avd.tvreceiver user=UserHandle{0} id=1 tag=null "
            + "importance=2 key=0|com.mattpocock.avd.tvreceiver|1|null|10090appImportanceLocked=false: "
            + "Notification(channel=receiver pri=0 contentView=null vibrate=null sound=null defaults=0x0 flags=0x62 "
            + "color=0x00000000 vis=PRIVATE))\n"
            + "      uid=10090 userId=0\n"
            + "    NotificationRecord(0x0b1b2c3d: pkg=com.example.music user=UserHandle{0} id=7 tag=null importance=3 "
            + "key=0|com.example.music|7|null|10093appImportanceLocked=false: Notification(channel=playback pri=0 "
            + "contentView=null vibrate=null sound=null defaults=0x0 flags=0x2 color=0x00000000 vis=PUBLIC))\n"
            + "    NotificationRecord(0x0c1b2c3d: pkg=com.example.news user=UserHandle{0} id=9 tag=null importance=3 "
            + "key=0|com.example.news|9|null|10094appImportanceLocked=false: Notification(channel=news pri=0 "
            + "contentView=null vibrate=null sound=null defaults=0x0 flags=0x10 color=0x00000000 vis=PRIVATE))\n"
            + "  \n"
            + "  Archive (1 notification(s)):\n"
            + "    StatusBarNotification(pkg=com.example.old user=UserHandle{0} id=3 tag=null key=k: Notification("
            + "channel=x pri=0 contentView=null vibrate=null sound=null defaults=0x0 flags=0x2 color=0x0 vis=PRIVATE))\n";

    @Test
    public void parseOngoingNotificationsReadsCurrentRecordsOnly() throws IOException {
        Set<String> pkgs = CleanLogic.parseOngoingNotifications(reader(NOTIFICATIONS));
        assertEquals(new HashSet<>(Arrays.asList("com.mattpocock.avd.tvreceiver", "com.example.music")), pkgs);
    }

    @Test
    public void parseOngoingNotificationsUnavailable() throws IOException {
        assertNull(CleanLogic.parseOngoingNotifications(reader("  Notification List:\n")));
        assertNull(CleanLogic.parseOngoingNotifications(reader(
                "Permission Denial: can't dump NotificationManager from pid=1, uid=10090\n" + NOTIFICATIONS)));
        assertNull(CleanLogic.parseOngoingNotifications(reader(
                "Current Notification Manager state:\n    NotificationRecord(0x1: pkg=com.a user=x)\n")));
        // 沒有任何通知時不會印 Notification List
        assertEquals(Collections.emptySet(), CleanLogic.parseOngoingNotifications(reader(
                "Current Notification Manager state:\n\n  Policy access:\n")));
    }

    // ---- 候選 ----

    private static CleanLogic.AppInfo app(String pkg, int uid, long lastUsed) {
        CleanLogic.AppInfo a = new CleanLogic.AppInfo(pkg);
        a.uid = uid;
        a.lastUsed = lastUsed;
        return a;
    }

    @Test
    public void classifyInOrder() {
        Set<String> dynamic = Collections.singleton("com.google.android.leanback.ime");
        Set<String> recent = Collections.singleton("com.example.recent");
        Set<Integer> playing = new HashSet<>(Arrays.asList(10093, 1_010_095)); // 第二個是其他使用者的同一 App
        Set<String> ongoing = Collections.singleton("com.example.ongoing");
        List<String> extras = Collections.singletonList("org.xbmc.");

        assertEquals(CleanLogic.R_PROTECTED, CleanLogic.classify(app("com.netflix.ninja", 10061, 0), extras, dynamic,
                recent, playing, ongoing));
        assertEquals(CleanLogic.R_PROTECTED, CleanLogic.classify(app("org.xbmc.kodi", 10062, 0), extras, dynamic,
                recent, playing, ongoing));
        assertEquals(CleanLogic.R_PROTECTED, CleanLogic.classify(app("com.google.android.leanback.ime", 10033, 0),
                extras, dynamic, recent, playing, ongoing));
        assertEquals(CleanLogic.R_CORE, CleanLogic.classify(app("com.example.system", 1000, 0), extras, dynamic,
                recent, playing, ongoing));
        assertEquals(CleanLogic.R_CORE, CleanLogic.classify(app("com.example.unknown", -1, 0), extras, dynamic,
                recent, playing, ongoing));
        CleanLogic.AppInfo persistent = app("com.example.persistent", 10070, 0);
        persistent.core = true;
        assertEquals(CleanLogic.R_CORE, CleanLogic.classify(persistent, extras, dynamic, recent, playing, ongoing));
        CleanLogic.AppInfo fore = app("com.example.fore", 10071, 0);
        fore.foreground = true;
        fore.busy = true;
        assertEquals(CleanLogic.R_FOREGROUND, CleanLogic.classify(fore, extras, dynamic, recent, playing, ongoing));
        assertEquals(CleanLogic.R_FOREGROUND, CleanLogic.classify(app("com.example.recent", 10072, 0), extras,
                dynamic, recent, playing, ongoing));
        CleanLogic.AppInfo busy = app("com.example.busy", 10073, 0);
        busy.busy = true;
        assertEquals(CleanLogic.R_BUSY, CleanLogic.classify(busy, extras, dynamic, recent, playing, ongoing));
        assertEquals(CleanLogic.R_PLAYING, CleanLogic.classify(app("com.example.player", 10093, 0), extras, dynamic,
                recent, playing, ongoing));
        assertEquals(CleanLogic.R_PLAYING, CleanLogic.classify(app("com.example.player2", 10095, 0), extras, dynamic,
                recent, playing, ongoing));
        assertEquals(CleanLogic.R_ONGOING, CleanLogic.classify(app("com.example.ongoing", 10096, 0), extras, dynamic,
                recent, playing, ongoing));
        assertEquals(CleanLogic.R_CANDIDATE, CleanLogic.classify(app("com.example.idle", 10097, 0), extras, dynamic,
                recent, playing, ongoing));
        // 還沒查播放與通知時先不以這兩項排除
        assertEquals(CleanLogic.R_CANDIDATE, CleanLogic.classify(app("com.example.player", 10093, 0), extras, dynamic,
                recent, null, null));
    }

    @Test
    public void pickOldestFirstAtMostThree() {
        List<CleanLogic.AppInfo> in = new ArrayList<>(Arrays.asList(
                app("com.e", 10005, 500), app("com.d", 10004, 0), app("com.c", 10003, 300), app("com.b", 10002, 0),
                app("com.a", 10001, 900)));
        List<CleanLogic.AppInfo> picked = CleanLogic.pick(in, CleanLogic.MAX_KILL_PER_RUN);
        assertEquals(3, picked.size());
        assertEquals("com.b", picked.get(0).pkg); // 沒有紀錄（0）同時間依套件名
        assertEquals("com.d", picked.get(1).pkg);
        assertEquals("com.c", picked.get(2).pkg);
        assertEquals("com.e", in.get(0).pkg); // 不改動輸入
        assertTrue(CleanLogic.pick(new ArrayList<>(), 3).isEmpty());
    }

    // ---- 文字 ----

    @Test
    public void killedLogMatchesSpecFormat() {
        assertEquals("自動清理：紅燈持續 35 秒，可用 260M → 殺了 com.a、com.b、com.c（依序），3 秒後可用 410M，已回到 ≥ 300M",
                CleanLogic.killedLog(35_400, 260, Arrays.asList("com.a", "com.b", "com.c"), 410));
        assertEquals("自動清理：紅燈持續 160 秒，可用 250M → 殺了 com.a（依序），3 秒後可用 280M，仍低於 300M，120 秒後再評估",
                CleanLogic.killedLog(160_000, 250, Collections.singletonList("com.a"), 280));
        assertEquals("自動清理：紅燈持續 30 秒，可用 250M → 殺了 com.a（依序），3 秒後可用 （讀不到）",
                CleanLogic.killedLog(30_000, 250, Collections.singletonList("com.a"), -1));
        assertEquals("自動清理：紅燈持續 30 秒，沒有可清的背景 App", CleanLogic.noCandidateLog(30_000));
    }

    @Test
    public void detailLogListsNamesExceptProtectedAndSystem() {
        LinkedHashMap<String, Integer> reasons = new LinkedHashMap<>();
        reasons.put("com.netflix.ninja", CleanLogic.R_PROTECTED);
        reasons.put("com.android.systemui", CleanLogic.R_PROTECTED);
        reasons.put("com.example.system", CleanLogic.R_CORE);
        reasons.put("com.example.fore", CleanLogic.R_FOREGROUND);
        reasons.put("com.example.busy", CleanLogic.R_BUSY);
        reasons.put("com.example.idle", CleanLogic.R_CANDIDATE);
        assertEquals("自動清理明細：執行中的 App 6 個；保護 2、系統 1、前景 1（com.example.fore）、執行中 1（com.example.busy）"
                        + "、播放中 0、常駐通知 0；可清 1（com.example.idle）",
                CleanLogic.detailLog(CleanLogic.group(reasons)));
    }

    @Test
    public void panelLineIsTwentyFourHour() {
        long wall = 1_797_923_250_000L; // 2026-12-22 15:07:30（UTC+8）
        long tw = 8 * 3_600_000L;
        assertEquals("上次自動清理：15:07 殺 2 個，+312M", CleanLogic.panelLine(wall, tw, 2, 312));
        assertEquals("上次自動清理：07:07 殺 1 個，-5M", CleanLogic.panelLine(wall, 0, 1, -5));
        assertEquals("上次自動清理：15:07 沒有可清的 App", CleanLogic.panelLine(wall, tw, 0, 0));
        assertEquals("", CleanLogic.panelLine(0, tw, 0, 0));
    }
}
