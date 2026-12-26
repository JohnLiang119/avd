package com.mattpocock.avd.tvreceiver;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;

import org.junit.Test;

public class NetSpeedTest {

    private static final long MB = 1024L * 1024L;
    private static final double EPS = 1e-9;

    @Test
    public void formatRules() {
        assertEquals("0.0", NetSpeed.format(0));
        assertEquals("0.0", NetSpeed.format(0.09));
        assertEquals("0.0", NetSpeed.format(0.0999));
        assertEquals("0.0", NetSpeed.format(Double.NaN));
        assertEquals("0.0", NetSpeed.format(-3));
        assertEquals("0.1", NetSpeed.format(0.1));
        assertEquals("0.3", NetSpeed.format(0.26));
        assertEquals("1.2", NetSpeed.format(1.2));
        assertEquals("9.9", NetSpeed.format(9.94));
        assertEquals("10", NetSpeed.format(9.96)); // 四捨五入後到 10 就顯示整數
        assertEquals("12", NetSpeed.format(12.4));
        assertEquals("13", NetSpeed.format(12.5));
        assertEquals("99", NetSpeed.format(99.4));
        assertEquals("999", NetSpeed.format(5000)); // 不超出固定寬度
    }

    @Test
    public void firstSampleIsBaselineOnly() {
        NetSpeed s = new NetSpeed();
        s.update(10 * MB, 5 * MB, 1_000);
        assertEquals(0, s.downMbps(), EPS);
        assertEquals(0, s.upMbps(), EPS);
    }

    @Test
    public void usesActualElapsedTime() {
        NetSpeed s = new NetSpeed();
        s.update(0, 0, 1_000);
        // 1.25 秒收了 2.5 MB、送了 0.5 MB → 2.0 與 0.4 MB/s
        s.update(5 * MB / 2, MB / 2, 2_250);
        assertEquals(2.0, s.downMbps(), EPS);
        assertEquals(0.4, s.upMbps(), EPS);
    }

    @Test
    public void smoothsOverLastTwoSamples() {
        NetSpeed s = new NetSpeed();
        s.update(0, 0, 0);
        s.update(4 * MB, 0, 1_000);    // 4 MB/s（沒有上一次，直接用）
        assertEquals(4.0, s.downMbps(), EPS);
        s.update(6 * MB, 0, 2_000);    // 2 MB/s → (4 + 2) / 2
        assertEquals(3.0, s.downMbps(), EPS);
        s.update(6 * MB, 0, 3_000);    // 0 → (2 + 0) / 2
        assertEquals(1.0, s.downMbps(), EPS);
        s.update(6 * MB, 0, 4_000);
        assertEquals(0.0, s.downMbps(), EPS);
    }

    @Test
    public void counterDecreaseShowsZeroWithoutSpike() {
        NetSpeed s = new NetSpeed();
        s.update(100 * MB, 50 * MB, 0);
        s.update(108 * MB, 51 * MB, 1_000);   // 8 MB/s、1 MB/s
        assertEquals(8.0, s.downMbps(), EPS);
        s.update(2 * MB, 52 * MB, 2_000);     // 接收計數器歸零：下載當次 0，上傳照常
        assertEquals(0.0, s.downMbps(), EPS);
        assertEquals(1.0, s.upMbps(), EPS);
        s.update(5 * MB, 53 * MB, 3_000);     // 從新值重新算，不與歸零前平均
        assertEquals(3.0, s.downMbps(), EPS);
        assertTrue(s.downMbps() >= 0 && s.upMbps() >= 0);
    }

    @Test
    public void ignoresNonPositiveElapsedAndResets() {
        NetSpeed s = new NetSpeed();
        s.update(0, 0, 1_000);
        s.update(MB, MB, 1_000); // 經過 0 毫秒：略過，基準不變
        assertEquals(0, s.downMbps(), EPS);
        s.update(MB, MB, 2_000);
        assertEquals(1.0, s.downMbps(), EPS);
        s.reset();
        assertEquals(0, s.downMbps(), EPS);
        s.update(500 * MB, 500 * MB, 3_000); // 重設後只記基準，不會用舊基準算出暴衝
        assertEquals(0, s.downMbps(), EPS);
        assertEquals(0, s.upMbps(), EPS);
    }

    private static final String NET_DEV =
            "Inter-|   Receive                                                |  Transmit\n"
            + " face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed\n"
            + "    lo: 9999999   100    0    0    0     0          0         0  9999999   100    0    0    0     0       0          0\n"
            + "  eth0: 1000      10    0    0    0     0          0         0     200       2    0    0    0     0       0          0\n"
            + " wlan0:12345678  9000    0    0    0     0          0         0  654321    3000    0    0    0     0       0          0\n"
            + "dummy0:       0       0    0    0    0     0          0         0        0       0    0    0    0     0       0          0\n";

    @Test
    public void parsesNetDevExcludingLoopback() {
        byte[] b = NET_DEV.getBytes(StandardCharsets.US_ASCII);
        long[] out = new long[2];
        assertTrue(NetSpeed.parseNetDev(b, b.length, out));
        assertArrayEquals(new long[]{1000 + 12345678, 200 + 654321}, out);
    }

    @Test
    public void netDevWithoutInterfacesFails() {
        String onlyHeaderAndLo = NET_DEV.substring(0, NET_DEV.indexOf("  eth0"));
        byte[] b = onlyHeaderAndLo.getBytes(StandardCharsets.US_ASCII);
        long[] out = {7, 7};
        assertFalse(NetSpeed.parseNetDev(b, b.length, out));
        assertArrayEquals(new long[]{7, 7}, out); // 失敗時不改輸出
        assertFalse(NetSpeed.parseNetDev(new byte[0], 0, out));
    }

    @Test
    public void netDevTruncatedLineIsSkipped() {
        // 緩衝區剛好在一行中間結束：欄位不足 9 個的行不算，不會把半截數字算進去
        String s = "  eth0: 1000 10 0 0 0 0 0 0 200 2 0 0 0 0 0 0\n wlan0: 5000 1 0";
        byte[] b = s.getBytes(StandardCharsets.US_ASCII);
        long[] out = new long[2];
        assertTrue(NetSpeed.parseNetDev(b, b.length, out));
        assertArrayEquals(new long[]{1000, 200}, out);
    }

    // ---- 連線名稱（tv-overlay-net-name）----

    @Test
    public void cleanSsidStripsQuotesAndRejectsUnknown() {
        assertEquals("客廳5G", NetSpeed.cleanSsid("\"客廳5G\""));
        assertEquals("Home WiFi", NetSpeed.cleanSsid("  \"Home WiFi\" "));
        assertEquals("0x4142ff", NetSpeed.cleanSsid("0x4142ff")); // 非 UTF-8 的 SSID 以十六進位表示，原樣顯示
        assertEquals("\"", NetSpeed.cleanSsid("\"")); // 只有一個引號不是成對的
        assertNull(NetSpeed.cleanSsid(null));
        assertNull(NetSpeed.cleanSsid(""));
        assertNull(NetSpeed.cleanSsid("\"\""));
        assertNull(NetSpeed.cleanSsid("<unknown ssid>"));
        assertNull(NetSpeed.cleanSsid("0x"));
    }

    @Test
    public void connectionNameByType() {
        assertEquals("未連線", NetSpeed.connectionName(false, NetSpeed.TYPE_WIFI, "\"客廳5G\"", null));
        assertEquals("客廳5G", NetSpeed.connectionName(true, NetSpeed.TYPE_WIFI, "\"客廳5G\"", null));
        // extraInfo 取不到時用 WifiInfo 的 SSID，都取不到顯示 Wi-Fi
        assertEquals("書房", NetSpeed.connectionName(true, NetSpeed.TYPE_WIFI, null, "\"書房\""));
        assertEquals("Wi-Fi", NetSpeed.connectionName(true, NetSpeed.TYPE_WIFI, "<unknown ssid>", "<unknown ssid>"));
        assertEquals("有線網路", NetSpeed.connectionName(true, NetSpeed.TYPE_ETHERNET, null, null));
        assertEquals("行動網路", NetSpeed.connectionName(true, NetSpeed.TYPE_MOBILE, "internet", null));
        assertEquals("行動網路", NetSpeed.connectionName(true, 5, null, null)); // TYPE_MOBILE_HIPRI
        assertEquals("VPN", NetSpeed.connectionName(true, NetSpeed.TYPE_VPN, null, null));
        assertEquals("網路", NetSpeed.connectionName(true, NetSpeed.TYPE_BLUETOOTH, null, null));
        assertEquals("網路", NetSpeed.connectionName(true, 13, null, null)); // TYPE_WIFI_P2P
    }

    // ---- dumpsys wifi（tv-overlay-wifi-ssid）----

    private static String ssidFromDump(String dump) throws IOException {
        return NetSpeed.parseDumpsysWifiSsid(new BufferedReader(new StringReader(dump)));
    }

    @Test
    public void parseDumpsysWifiSsidFromMWifiInfo() throws IOException {
        String dump = "Wi-Fi is enabled\n"
                + "Verbose logging is off\n"
                + "WifiStateMachine:\n"
                + " total records=3\n"
                + " rec[0]: time=12-23 21:00:00.000 processed=ConnectModeState what=CMD_RSSI_POLL SSID: other\n"
                + "mLinkProperties {InterfaceName: wlan0 LinkAddresses: [192.168.1.20/24]}\n"
                + "mWifiInfo SSID: F8, BSSID: aa:bb:cc:dd:ee:ff, MAC: 02:00:00:00:00:00, Supplicant state: COMPLETED,"
                + " RSSI: -48, Link speed: 433Mbps, Frequency: 5745MHz, Net ID: 0, Metered hint: false, score: 60\n"
                + "mNetworkInfo [type: WIFI[], state: CONNECTED/CONNECTED, reason: (unspecified), extra: (none)]\n"
                + "mWifiInfo SSID: later, BSSID: x\n";
        assertEquals("F8", ssidFromDump(dump));
    }

    @Test
    public void parseDumpsysWifiSsidVariants() throws IOException {
        // 新版加引號；SSID 含空白與中文
        assertEquals("客廳 5G", ssidFromDump("  mWifiInfo SSID: \"客廳 5G\", BSSID: aa:bb, MAC: x\n"));
        // 沒有 BSSID 欄位時取到下一個逗號
        assertEquals("F8", ssidFromDump("mWifiInfo SSID: F8, Supplicant state: COMPLETED\n"));
        assertNull(ssidFromDump("mWifiInfo SSID: <unknown ssid>, BSSID: <none>, Supplicant state: DISCONNECTED\n"));
        assertNull(ssidFromDump("Wi-Fi is enabled\nmNetworkInfo [type: WIFI[]]\n"));
        assertNull(ssidFromDump("Permission Denial: can't dump WifiService from pid=1, uid=10090\n"
                + "mWifiInfo SSID: F8, BSSID: x\n"));
        assertNull(ssidFromDump("Can't find service: wifi\n"));
    }

    @Test
    public void rssiValidity() {
        assertTrue(NetSpeed.rssiValid(-63));
        assertTrue(NetSpeed.rssiValid(-1));
        assertTrue(NetSpeed.rssiValid(-126));
        assertFalse(NetSpeed.rssiValid(NetSpeed.RSSI_INVALID)); // -127
        assertFalse(NetSpeed.rssiValid(0));
        assertFalse(NetSpeed.rssiValid(5));
        assertFalse(NetSpeed.rssiValid(NetSpeed.RSSI_NONE));
        assertEquals("-63", NetSpeed.rssiText(-63));
        assertEquals("", NetSpeed.rssiText(-127));
        assertEquals("", NetSpeed.rssiText(NetSpeed.RSSI_NONE));
    }

    @Test
    public void rssiColorBoundaries() {
        assertEquals(NetSpeed.RSSI_COLOR_GOOD, NetSpeed.rssiColor(-40));
        assertEquals(NetSpeed.RSSI_COLOR_GOOD, NetSpeed.rssiColor(-60));
        assertEquals(NetSpeed.RSSI_COLOR_FAIR, NetSpeed.rssiColor(-61));
        assertEquals(NetSpeed.RSSI_COLOR_FAIR, NetSpeed.rssiColor(-63));
        assertEquals(NetSpeed.RSSI_COLOR_FAIR, NetSpeed.rssiColor(-75));
        assertEquals(NetSpeed.RSSI_COLOR_WEAK, NetSpeed.rssiColor(-76));
        assertEquals(NetSpeed.RSSI_COLOR_WEAK, NetSpeed.rssiColor(-95));
    }
}
