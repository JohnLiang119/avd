package com.mattpocock.avd;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 投放到電視的協定細節 —— 純函式，不碰網路與 Android API，供 JUnit 釘住（design.md D9）。
 *
 * 內容分四塊：Cast 的 JSON 訊息組裝與解析（D3、D7）、SSDP 回應與裝置描述檔解析（D2）、
 * 依電視 IP 挑選同網段的本機位址（D4）、串流伺服器的 Range 與 MIME 判斷（D5）。
 */
final class CastProtocol {

    private CastProtocol() {}

    // ---- Cast 命名空間與常數 ----

    static final String NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection";
    static final String NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat";
    static final String NS_RECEIVER = "urn:x-cast:com.google.cast.receiver";
    static final String NS_MEDIA = "urn:x-cast:com.google.cast.media";

    static final String SENDER_ID = "sender-0";
    static final String RECEIVER_ID = "receiver-0";

    /** Google 的預設媒體接收器（Default Media Receiver）。實測於 MiTV-MSSP3 可播放 MP4 並支援快轉。 */
    static final String DEFAULT_MEDIA_RECEIVER = "CC1AD845";

    /** Chromecast 的控制埠。 */
    static final int CAST_PORT = 8009;

    /** SSDP 搜尋目標：Chromecast 以 DIAL 服務回應（實測 `Chromecast/1.6.18`）。 */
    static final String SSDP_ST_DIAL = "urn:dial-multiscreen-org:service:dial:1";

    // ---- Cast JSON 訊息 ----

    static JSONObject simple(String type) {
        return put(new JSONObject(), "type", type);
    }

    static JSONObject launch(int requestId, String appId) {
        JSONObject o = simple("LAUNCH");
        put(o, "requestId", requestId);
        put(o, "appId", appId);
        return o;
    }

    /** 關閉接收器上的 App（電視回到原本畫面）。 */
    static JSONObject stopReceiverApp(int requestId, String sessionId) {
        JSONObject o = simple("STOP");
        put(o, "requestId", requestId);
        put(o, "sessionId", sessionId);
        return o;
    }

    static JSONObject load(int requestId, String url, String contentType, String title) {
        return load(requestId, url, contentType, title, 0);
    }

    /** 載入媒體並從 startSeconds 開始播放（切換「只聽聲音」時接續目前位置）。 */
    static JSONObject load(int requestId, String url, String contentType, String title, double startSeconds) {
        JSONObject metadata = new JSONObject();
        put(metadata, "metadataType", 0);
        put(metadata, "title", title == null ? "" : title);

        JSONObject media = new JSONObject();
        put(media, "contentId", url);
        put(media, "contentType", contentType);
        put(media, "streamType", "BUFFERED");
        put(media, "metadata", metadata);

        JSONObject o = simple("LOAD");
        put(o, "requestId", requestId);
        put(o, "media", media);
        put(o, "autoplay", true);
        put(o, "currentTime", Double.isNaN(startSeconds) ? 0 : Math.max(0, startSeconds));
        return o;
    }

    /**
     * 「只聽聲音」時告訴電視的類型：影片檔改宣告為音訊，預設媒體接收器就只播音軌、畫面為黑底加標題
     * （MiTV-MSSP3 實測 audio/mp4、audio/mpeg 皆可，且可快轉）。本來就是音訊的檔案不變。
     */
    static String audioOnlyMime(String mime) {
        String m = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
        if (m.startsWith("audio/")) return mime;
        if (m.equals("video/webm")) return "audio/webm";
        return "audio/mp4";
    }

    /** PLAY／PAUSE／STOP 等需要 mediaSessionId 的媒體指令。 */
    static JSONObject mediaCommand(String type, int requestId, int mediaSessionId) {
        JSONObject o = simple(type);
        put(o, "requestId", requestId);
        put(o, "mediaSessionId", mediaSessionId);
        return o;
    }

    /** 跳到指定位置（秒）。播放狀態維持不變（暫停中跳轉後仍暫停）。 */
    static JSONObject seek(int requestId, int mediaSessionId, double positionSeconds) {
        JSONObject o = mediaCommand("SEEK", requestId, mediaSessionId);
        put(o, "currentTime", Math.max(0, positionSeconds));
        return o;
    }

    static JSONObject getStatus(int requestId) {
        JSONObject o = simple("GET_STATUS");
        put(o, "requestId", requestId);
        return o;
    }

    /** 接收器上某個 App 的連線資訊。 */
    static final class AppInfo {
        final String transportId;
        final String sessionId;

        AppInfo(String transportId, String sessionId) {
            this.transportId = transportId;
            this.sessionId = sessionId;
        }
    }

    /** 設定電視播放器的音量（0–1），與用電視遙控器調整相同。送往接收器（receiver-0）。 */
    static JSONObject setVolume(int requestId, double level) {
        JSONObject volume = new JSONObject();
        put(volume, "level", Math.max(0, Math.min(1, level)));
        JSONObject o = simple("SET_VOLUME");
        put(o, "requestId", requestId);
        put(o, "volume", volume);
        return o;
    }

    /** 切換靜音；不改變音量大小，取消靜音即回到原本音量。 */
    static JSONObject setMuted(int requestId, boolean muted) {
        JSONObject volume = new JSONObject();
        put(volume, "muted", muted);
        JSONObject o = simple("SET_VOLUME");
        put(o, "requestId", requestId);
        put(o, "volume", volume);
        return o;
    }

    /** 電視回報的音量。 */
    static final class Volume {
        /** 0–1 */
        final double level;
        final boolean muted;

        Volume(double level, boolean muted) {
            this.level = level;
            this.muted = muted;
        }
    }

    /** 從 RECEIVER_STATUS 取出音量；沒有回報音量時為 null。 */
    static Volume parseReceiverVolume(JSONObject receiverStatus) {
        JSONObject status = receiverStatus.optJSONObject("status");
        JSONObject volume = status == null ? null : status.optJSONObject("volume");
        if (volume == null) return null;
        double level = volume.optDouble("level", Double.NaN);
        if (Double.isNaN(level)) return null;
        return new Volume(Math.max(0, Math.min(1, level)), volume.optBoolean("muted", false));
    }

    /** 從 RECEIVER_STATUS 找出指定 appId 的 App；不在執行中回傳 null。 */
    static AppInfo findApp(JSONObject receiverStatus, String appId) {
        JSONObject status = receiverStatus.optJSONObject("status");
        JSONArray apps = status == null ? null : status.optJSONArray("applications");
        if (apps == null) return null;
        for (int i = 0; i < apps.length(); i++) {
            JSONObject app = apps.optJSONObject(i);
            if (app != null && appId.equals(app.optString("appId"))) {
                String transport = app.optString("transportId", "");
                if (transport.isEmpty()) return null;
                return new AppInfo(transport, app.optString("sessionId", ""));
            }
        }
        return null;
    }

    /** MEDIA_STATUS 中與面板有關的欄位。 */
    static final class MediaState {
        final int mediaSessionId;
        final String playerState;
        final String idleReason;
        final double currentTime;
        /** 影片總長度（秒）；電視尚未回報時為 -1。 */
        final double duration;

        MediaState(int mediaSessionId, String playerState, String idleReason, double currentTime, double duration) {
            this.mediaSessionId = mediaSessionId;
            this.playerState = playerState;
            this.idleReason = idleReason;
            this.currentTime = currentTime;
            this.duration = duration;
        }

        /** 播放已結束（播完、被取消或出錯）。IDLE 但沒有原因時是載入前的空檔，不算結束（D7）。 */
        boolean isEnded() {
            return "IDLE".equals(playerState) && idleReason != null
                    && ("FINISHED".equals(idleReason) || "CANCELLED".equals(idleReason)
                        || "ERROR".equals(idleReason) || "INTERRUPTED".equals(idleReason));
        }

        boolean isError() {
            return "IDLE".equals(playerState) && "ERROR".equals(idleReason);
        }
    }

    /**
     * 解析 MEDIA_STATUS。status 陣列為空代表目前沒有媒體（例如已被停止），回傳 null。
     * 電視不一定每次都附上 media（總長度只在部分訊息出現），故 duration 取不到時為 -1，由呼叫端保留前值。
     */
    static MediaState parseMediaStatus(JSONObject message) {
        JSONArray list = message.optJSONArray("status");
        if (list == null || list.length() == 0) return null;
        JSONObject s = list.optJSONObject(0);
        if (s == null) return null;
        JSONObject media = s.optJSONObject("media");
        double duration = media == null ? -1 : media.optDouble("duration", -1);
        if (Double.isNaN(duration)) duration = -1;
        String idle = s.has("idleReason") ? s.optString("idleReason") : null;
        return new MediaState(
                s.optInt("mediaSessionId", -1),
                s.optString("playerState", ""),
                idle,
                s.optDouble("currentTime", 0),
                duration);
    }

    private static JSONObject put(JSONObject o, String key, Object value) {
        try {
            o.put(key, value);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        return o;
    }

    // ---- SSDP 與裝置描述檔 ----

    static String mSearch(String searchTarget) {
        return "M-SEARCH * HTTP/1.1\r\n"
                + "HOST: 239.255.255.250:1900\r\n"
                + "MAN: \"ssdp:discover\"\r\n"
                + "MX: 2\r\n"
                + "ST: " + searchTarget + "\r\n"
                + "\r\n";
    }

    /** 解析 SSDP 回應的標頭；鍵一律轉小寫。不是 HTTP 200 回應時回傳 null。 */
    static Map<String, String> parseSsdpResponse(String raw) {
        if (raw == null) return null;
        String[] lines = raw.split("\r?\n");
        if (lines.length == 0 || !lines[0].toUpperCase(Locale.ROOT).startsWith("HTTP/1.1 200")) return null;
        Map<String, String> headers = new HashMap<>();
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0) continue;
            headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT),
                    lines[i].substring(colon + 1).trim());
        }
        return headers;
    }

    /** SSDP 回應是否來自 Chromecast（SERVER 標頭含 Chromecast，或描述檔在 Chromecast 慣用的 8008 埠路徑）。 */
    static boolean looksLikeChromecast(Map<String, String> headers) {
        String server = headers.getOrDefault("server", "");
        String location = headers.getOrDefault("location", "");
        return server.toLowerCase(Locale.ROOT).contains("chromecast")
                || location.endsWith(":8008/ssdp/device-desc.xml");
    }

    /** 由 LOCATION 網址取出主機 IP；格式不對回傳 null。 */
    static String hostOf(String location) {
        try {
            String host = new URI(location).getHost();
            return host == null || host.isEmpty() ? null : host;
        } catch (Exception e) {
            return null;
        }
    }

    /** 裝置描述檔中與選單有關的欄位。 */
    static final class DeviceDescription {
        final String friendlyName;
        final String udn;
        final String modelName;

        DeviceDescription(String friendlyName, String udn, String modelName) {
            this.friendlyName = friendlyName;
            this.udn = udn;
            this.modelName = modelName;
        }
    }

    /** 以正規式寬鬆讀取描述檔；描述檔很小且格式固定，不值得為此引入 XML 解析器的命名空間處理。 */
    static DeviceDescription parseDeviceDescription(String xml) {
        if (xml == null) return new DeviceDescription("", "", "");
        return new DeviceDescription(
                xmlText(xml, "friendlyName"), xmlText(xml, "UDN"), xmlText(xml, "modelName"));
    }

    private static String xmlText(String xml, String tag) {
        Matcher m = Pattern.compile("<(?:\\w+:)?" + tag + "\\s*>([^<]*)</(?:\\w+:)?" + tag + "\\s*>").matcher(xml);
        return m.find() ? unescapeXml(m.group(1).trim()) : "";
    }

    static String unescapeXml(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&apos;", "'").replace("&amp;", "&");
    }

    // ---- 網路位址 ----

    /** 本機的一個 IPv4 位址與其網路前綴長度。 */
    static final class LocalAddress {
        final String ip;
        final int prefixLength;

        LocalAddress(String ip, int prefixLength) {
            this.ip = ip;
            this.prefixLength = prefixLength;
        }
    }

    /**
     * 從本機位址中挑出與電視同一網段者（design.md D4）。F8 當熱點主機時，第一個 IPv4 可能是 4G 行動網路的位址，
     * 不能直接用。多個位址都符合時取前綴最長（網段最精確）者；都不符合回傳 null。
     */
    static String pickSameSubnet(List<LocalAddress> locals, String targetIp) {
        long target = ipv4ToLong(targetIp);
        if (target < 0) return null;
        String best = null;
        int bestPrefix = -1;
        for (LocalAddress a : locals) {
            long local = ipv4ToLong(a.ip);
            if (local < 0 || a.prefixLength <= 0 || a.prefixLength > 32) continue;
            long mask = a.prefixLength == 0 ? 0 : (0xFFFFFFFFL << (32 - a.prefixLength)) & 0xFFFFFFFFL;
            if ((local & mask) == (target & mask) && a.prefixLength > bestPrefix) {
                best = a.ip;
                bestPrefix = a.prefixLength;
            }
        }
        return best;
    }

    /** IPv4 字串轉為 0～2^32-1；格式不對回傳 -1。 */
    static long ipv4ToLong(String ip) {
        if (ip == null) return -1;
        String[] parts = ip.trim().split("\\.");
        if (parts.length != 4) return -1;
        long v = 0;
        for (String p : parts) {
            int n;
            try {
                n = Integer.parseInt(p);
            } catch (NumberFormatException e) {
                return -1;
            }
            if (n < 0 || n > 255) return -1;
            v = (v << 8) | n;
        }
        return v;
    }

    // ---- 串流伺服器 ----

    /**
     * 解析單一區段的 Range 標頭，回傳含頭含尾的 {start, end}。
     * 沒有 Range 標頭回傳 null（送整個檔案）；格式不對或超出檔案範圍回傳 {-1, -1}（應回 416）。
     * 支援 `bytes=100-`、`bytes=100-199`、`bytes=-500`（最後 500 位元組）；多區段只取第一段。
     */
    static long[] parseRange(String header, long length) {
        if (header == null || header.trim().isEmpty()) return null;
        String h = header.trim().toLowerCase(Locale.ROOT);
        if (!h.startsWith("bytes=") || length <= 0) return new long[]{-1, -1};
        String spec = h.substring("bytes=".length());
        int comma = spec.indexOf(',');
        if (comma >= 0) spec = spec.substring(0, comma);
        spec = spec.trim();
        int dash = spec.indexOf('-');
        if (dash < 0) return new long[]{-1, -1};
        String a = spec.substring(0, dash).trim();
        String b = spec.substring(dash + 1).trim();
        try {
            long start, end;
            if (a.isEmpty()) {
                if (b.isEmpty()) return new long[]{-1, -1};
                long suffix = Long.parseLong(b);
                if (suffix <= 0) return new long[]{-1, -1};
                start = Math.max(0, length - suffix);
                end = length - 1;
            } else {
                start = Long.parseLong(a);
                end = b.isEmpty() ? length - 1 : Math.min(Long.parseLong(b), length - 1);
            }
            if (start < 0 || start >= length || end < start) return new long[]{-1, -1};
            return new long[]{start, end};
        } catch (NumberFormatException e) {
            return new long[]{-1, -1};
        }
    }

    /** 依檔名副檔名判斷 MIME；預設媒體接收器以此決定如何播放。 */
    static String mimeForName(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".mp4") || n.endsWith(".m4v")) return "video/mp4";
        if (n.endsWith(".webm")) return "video/webm";
        if (n.endsWith(".mkv")) return "video/x-matroska";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".m4a") || n.endsWith(".aac")) return "audio/mp4";
        if (n.endsWith(".ogg") || n.endsWith(".opus")) return "audio/ogg";
        if (n.endsWith(".wav")) return "audio/wav";
        return "application/octet-stream";
    }

    /** MIME 對應的副檔名，用於組串流網址的檔名部分（電視端只拿來顯示或判斷格式）。 */
    static String extensionForMime(String mime) {
        if (mime == null) return "bin";
        switch (mime.toLowerCase(Locale.ROOT)) {
            case "video/mp4": return "mp4";
            case "video/webm": return "webm";
            case "video/x-matroska": return "mkv";
            case "audio/mpeg": return "mp3";
            case "audio/mp4": return "m4a";
            case "audio/ogg": return "ogg";
            case "audio/wav": return "wav";
            default: return "bin";
        }
    }
}
