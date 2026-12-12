package com.mattpocock.avd;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 在區網搜尋 Chromecast 電視（design.md D2、D4）。
 *
 * 以 SSDP 搜尋 DIAL 服務：Chromecast 會回應描述檔網址（`:8008/ssdp/device-desc.xml`），讀描述檔取得名稱與 UDN。
 * 對**每個**可用的 IPv4 介面各送一次 M-SEARCH —— F8 當熱點主機時，預設路由走 4G，
 * 只從預設介面送出的 multicast 根本到不了連在熱點上的電視。
 */
final class CastDiscovery {

    private static final String TAG = "CastDiscovery";
    private static final int DESCRIPTION_TIMEOUT_MS = 2500;

    private CastDiscovery() {}

    /** 搜尋到的電視。 */
    static final class Device {
        final String name;
        final String host;
        final String udn;
        final String model;

        Device(String name, String host, String udn, String model) {
            this.name = name;
            this.host = host;
            this.udn = udn;
            this.model = model;
        }
    }

    /** 搜尋 timeoutMs 毫秒，回傳找到的電視（依 UDN 去重；無 UDN 時依 IP）。會阻塞呼叫端執行緒。 */
    static List<Device> discover(Context context, int timeoutMs) {
        WifiManager.MulticastLock lock = null;
        try {
            // F8 以 Wi-Fi 用戶端連線時，系統預設過濾 multicast，收不到電視的回應（D4）
            WifiManager wifi = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wifi != null) {
                lock = wifi.createMulticastLock("avd::castDiscovery");
                lock.setReferenceCounted(false);
                lock.acquire();
            }
        } catch (Exception e) {
            Log.w(TAG, "無法取得 MulticastLock，熱點模式下不影響", e);
        }

        Map<String, String> locations = Collections.synchronizedMap(new LinkedHashMap<>());
        List<Thread> threads = new ArrayList<>();
        try {
            for (NetworkInterface ni : usableInterfaces()) {
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    if (!(ia.getAddress() instanceof Inet4Address)) continue;
                    final InetAddress local = ia.getAddress();
                    Thread t = new Thread(() -> searchOn(ni, local, timeoutMs, locations), "cast-ssdp-" + ni.getName());
                    t.setDaemon(true);
                    t.start();
                    threads.add(t);
                }
            }
            for (Thread t : threads) {
                try {
                    t.join(timeoutMs + 1000L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        } finally {
            if (lock != null && lock.isHeld()) lock.release();
        }

        Map<String, Device> found = new LinkedHashMap<>();
        List<String> snapshot;
        synchronized (locations) {
            snapshot = new ArrayList<>(locations.keySet());
        }
        for (String location : snapshot) {
            String host = CastProtocol.hostOf(location);
            if (host == null) continue;
            CastProtocol.DeviceDescription d = CastProtocol.parseDeviceDescription(fetch(location));
            String name = !d.friendlyName.isEmpty() ? d.friendlyName : (!d.modelName.isEmpty() ? d.modelName : host);
            String key = !d.udn.isEmpty() ? d.udn : host;
            if (!found.containsKey(key)) found.put(key, new Device(name, host, d.udn, d.modelName));
        }
        return new ArrayList<>(found.values());
    }

    /** 本機所有可用 IPv4 位址與前綴長度，供挑選與電視同網段的位址（D4）。 */
    static List<CastProtocol.LocalAddress> localAddresses() {
        List<CastProtocol.LocalAddress> out = new ArrayList<>();
        for (NetworkInterface ni : usableInterfaces()) {
            for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                if (ia.getAddress() instanceof Inet4Address) {
                    out.add(new CastProtocol.LocalAddress(ia.getAddress().getHostAddress(), ia.getNetworkPrefixLength()));
                }
            }
        }
        return out;
    }

    private static List<NetworkInterface> usableInterfaces() {
        List<NetworkInterface> out = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> all = NetworkInterface.getNetworkInterfaces();
            if (all == null) return out;
            for (NetworkInterface ni : Collections.list(all)) {
                try {
                    if (ni.isUp() && !ni.isLoopback()) out.add(ni);
                } catch (Exception ignored) {
                    // 個別介面讀取失敗就略過
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "列舉網路介面失敗", e);
        }
        return out;
    }

    private static void searchOn(NetworkInterface ni, InetAddress local, int timeoutMs, Map<String, String> locations) {
        byte[] request = CastProtocol.mSearch(CastProtocol.SSDP_ST_DIAL).getBytes(StandardCharsets.US_ASCII);
        try (MulticastSocket socket = new MulticastSocket(new InetSocketAddress(local, 0))) {
            socket.setNetworkInterface(ni);
            socket.setTimeToLive(4);
            socket.setSoTimeout(250);
            InetSocketAddress group = new InetSocketAddress("239.255.255.250", 1900);
            long deadline = System.currentTimeMillis() + timeoutMs;
            long nextSend = 0;
            int sent = 0;
            byte[] buf = new byte[4096];
            while (System.currentTimeMillis() < deadline) {
                // UDP 可能遺失：送兩次，間隔 600 毫秒
                if (sent < 2 && System.currentTimeMillis() >= nextSend) {
                    socket.send(new DatagramPacket(request, request.length, group));
                    sent++;
                    nextSend = System.currentTimeMillis() + 600;
                }
                DatagramPacket packet = new DatagramPacket(buf, buf.length);
                try {
                    socket.receive(packet);
                } catch (SocketTimeoutException e) {
                    continue;
                }
                String raw = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
                Map<String, String> headers = CastProtocol.parseSsdpResponse(raw);
                if (headers != null && CastProtocol.looksLikeChromecast(headers)) {
                    String location = headers.get("location");
                    if (location != null && !location.isEmpty()) locations.put(location, local.getHostAddress());
                }
            }
        } catch (Exception e) {
            // 某些介面（例如 4G 的 rmnet）不允許 multicast，失敗是預期中的
            Log.d(TAG, "介面 " + ni.getName() + " 搜尋失敗：" + e.getMessage());
        }
    }

    private static String fetch(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(DESCRIPTION_TIMEOUT_MS);
            conn.setReadTimeout(DESCRIPTION_TIMEOUT_MS);
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0 && out.size() < 64 * 1024) out.write(buf, 0, n);
                return out.toString("UTF-8");
            }
        } catch (Exception e) {
            Log.d(TAG, "讀取描述檔失敗：" + url + "：" + e.getMessage());
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
