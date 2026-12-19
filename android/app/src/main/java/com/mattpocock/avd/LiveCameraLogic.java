package com.mattpocock.avd;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 即時鏡頭（OpenSpec live-camera-tv）的純函式：方向換算、狀態文字、檔名。
 *
 * 不碰 Android 類別，方便 JVM 單元測試。旋轉值與 {@code android.view.Surface.ROTATION_*} 相同（0–3）。
 */
final class LiveCameraLogic {

    static final int ROTATION_0 = 0;
    static final int ROTATION_90 = 1;
    static final int ROTATION_180 = 2;
    static final int ROTATION_270 = 3;

    /** {@code OrientationEventListener.ORIENTATION_UNKNOWN}：手機平放，無法判斷方向。 */
    static final int ORIENTATION_UNKNOWN = -1;

    /** 換方向前要多轉過 45° 邊界的角度，避免拿在邊界附近時畫面來回翻轉。 */
    static final int HYSTERESIS_DEGREES = 10;

    static final String NO_DISPLAY_STATUS = "電視：未連線";
    static final String NO_DISPLAY_HINT = "請在電視上開啟「AVD 鏡頭接收」（經熱點，不必投屏），或從控制中心按「投屏」連上 Android TV";
    static final String TV_LOST_WHILE_RECORDING = "電視已中斷，錄影繼續";

    private LiveCameraLogic() {}

    static final String NO_4K_HINT = "此手機不支援 4K，已改用 1080p";

    /**
     * 經熱點連上電視接收端時的狀態列文字（live-camera-4k D6）：顯示實際送出的尺寸與每秒影格數，
     * 不是電視回報的畫面層大小。還沒開始送時只顯示名稱。
     */
    static String describeLink(String name, int sentWidth, int sentHeight, int fps) {
        String n = name == null || name.trim().isEmpty() ? "AVD 鏡頭接收" : name.trim();
        if (sentWidth > 0 && sentHeight > 0) {
            return "電視：" + n + "　送出 " + sentWidth + "×" + sentHeight + (fps > 0 ? " @" + fps : "");
        }
        return "電視：" + n + "（熱點）";
    }

    static final String NO_4K_STREAM_HINT = "手機無法同時 4K 錄影與 4K 送電視，電視改送 1080p（錄影仍是 4K）";

    // ---- 微距（OpenSpec live-camera-uhd-macro）----

    /** 一顆後鏡頭（邏輯鏡頭本身，或邏輯鏡頭底下的實體鏡頭）的對焦相關規格。 */
    static final class Lens {
        final String cameraId;
        /** 實體鏡頭 ID；邏輯鏡頭本身為 null。 */
        final String physicalId;
        final float focalMm;
        /** 最近對焦距離（屈光度，1/公尺）；0 表示定焦。 */
        final float minFocusDiopters;
        /** 支援 CONTROL_AF_MODE_MACRO。 */
        final boolean macroAf;
        final float megapixels;

        Lens(String cameraId, String physicalId, float focalMm, float minFocusDiopters, boolean macroAf, float megapixels) {
            this.cameraId = cameraId;
            this.physicalId = physicalId;
            this.focalMm = focalMm;
            this.minFocusDiopters = minFocusDiopters;
            this.macroAf = macroAf;
            this.megapixels = megapixels;
        }

        /** 最近對焦距離（公分）；定焦回傳 0。 */
        int closestCm() {
            return minFocusDiopters > 0 ? Math.round(100f / minFocusDiopters) : 0;
        }

        /** 近拍時的放大程度：焦距 ÷ 最近對焦距離（數值越大，同樣大小的東西在畫面上越大）。 */
        float closeUpScore() {
            return focalMm * minFocusDiopters;
        }
    }

    /**
     * 挑最適合微距的鏡頭：近拍放大程度（焦距 × 屈光度）最大的；一樣時優先支援微距自動對焦的。
     * 定焦（無法對焦）的鏡頭不列入；都沒有時回傳 null。
     */
    static Lens pickMacroLens(java.util.List<Lens> lenses) {
        Lens best = null;
        if (lenses == null) return null;
        for (Lens l : lenses) {
            if (l == null || l.minFocusDiopters <= 0 || l.focalMm <= 0) continue;
            if (best == null || l.closeUpScore() > best.closeUpScore() + 0.01f
                    || (Math.abs(l.closeUpScore() - best.closeUpScore()) <= 0.01f && l.macroAf && !best.macroAf)) {
                best = l;
            }
        }
        return best;
    }

    /** 「鏡頭 0／實體 2：焦距 6.9mm、最近約 8cm、50MP、微距對焦」 */
    static String describeLens(Lens l) {
        StringBuilder b = new StringBuilder("鏡頭 ").append(l.cameraId);
        if (l.physicalId != null) b.append("／實體 ").append(l.physicalId);
        b.append("：焦距 ").append(String.format(java.util.Locale.ROOT, "%.1f", l.focalMm)).append("mm、");
        b.append(l.closestCm() > 0 ? "最近約 " + l.closestCm() + "cm" : "定焦");
        if (l.megapixels > 0) b.append("、").append(Math.round(l.megapixels)).append("MP");
        if (l.macroAf) b.append("、微距對焦");
        return b.toString();
    }

    /** 要求 4K 時鏡頭實際給的尺寸是否真的是 4K（長邊 ≥ 3840、短邊 ≥ 2160）；不是就要退回 1080p。 */
    static boolean isUhd(int width, int height) {
        return Math.max(width, height) >= 3840 && Math.min(width, height) >= 2160;
    }

    /**
     * 方向感測器角度（0＝手機直立、順時針增加）換成鏡頭的 targetRotation。
     *
     * 與 CameraX 文件的對應相同：手機向右轉 90°（角度約 90）時，螢幕座標相對世界是 ROTATION_270。
     * 平放（未知）時沿用 previous；靠近 45° 邊界時需多轉 {@link #HYSTERESIS_DEGREES} 才換。
     */
    static int rotationForOrientation(int degrees, int previous) {
        if (degrees == ORIENTATION_UNKNOWN) return previous;
        int d = ((degrees % 360) + 360) % 360;
        int candidate = bucket(d);
        if (candidate == previous) return previous;
        if (previous >= ROTATION_0 && previous <= ROTATION_270) {
            int center = centerDegrees(previous);
            int diff = Math.abs(d - center);
            if (diff > 180) diff = 360 - diff;
            if (diff < 45 + HYSTERESIS_DEGREES) return previous;
        }
        return candidate;
    }

    private static int bucket(int d) {
        if (d >= 45 && d < 135) return ROTATION_270;
        if (d >= 135 && d < 225) return ROTATION_180;
        if (d >= 225 && d < 315) return ROTATION_90;
        return ROTATION_0;
    }

    /** 某個 targetRotation 對應的感測器角度中心。 */
    private static int centerDegrees(int rotation) {
        switch (rotation) {
            case ROTATION_270: return 90;
            case ROTATION_180: return 180;
            case ROTATION_90: return 270;
            default: return 0;
        }
    }

    /**
     * AVD 自己建立的虛擬螢幕（螢幕錄影 AVDScreenRecord、網頁錄影 AVDWebRecord）不是電視，
     * 網頁錄影進行中也不能把鏡頭畫面放到那裡。
     */
    static boolean isOwnVirtualDisplay(String name) {
        return name != null && name.startsWith("AVD");
    }

    /** 手機是否橫拿（電視畫面會填滿）。 */
    static boolean isLandscape(int rotation) {
        return rotation == ROTATION_90 || rotation == ROTATION_270;
    }

    /** 連線狀態列，例如「電視：Xiaomi TV 1920×1080」。 */
    static String describeDisplay(String name, int width, int height) {
        String n = name == null ? "" : name.trim();
        if (n.isEmpty()) n = "外接螢幕";
        if (width <= 0 || height <= 0) return "電視：" + n;
        return "電視：" + n + " " + width + "×" + height;
    }

    /** 錄影檔名；以 AVD 開頭，既有錄影檔清單才會列出（RecordingLibrary）。 */
    static String fileName(Date date, TimeZone zone) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
        fmt.setTimeZone(zone);
        return "AVD鏡頭_" + fmt.format(date) + ".mp4";
    }

    /** 錄影計時：未滿一小時為 mm:ss，否則 h:mm:ss。 */
    static String formatElapsed(long millis) {
        long s = Math.max(0, millis) / 1000;
        long h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, sec);
        return String.format(Locale.US, "%02d:%02d", m, sec);
    }

    /**
     * 錄影結束時檔案是否可用（CameraX {@code VideoRecordEvent.Finalize} 的錯誤碼）。
     * 達到大小／時長上限、空間不足、鏡頭停止送畫面時，已錄的部分仍會存成可播放的檔案。
     */
    static boolean isSaved(int error) {
        switch (error) {
            case 0: // ERROR_NONE
            case 2: // ERROR_FILE_SIZE_LIMIT_REACHED
            case 3: // ERROR_INSUFFICIENT_STORAGE
            case 4: // ERROR_SOURCE_INACTIVE
            case 9: // ERROR_DURATION_LIMIT_REACHED
                return true;
            default:
                return false;
        }
    }

    /** 錄影結束的訊息。 */
    static String finishMessage(int error, String fileName) {
        if (isSaved(error)) {
            String base = "已存檔：Movies/AVD/" + fileName;
            if (error == 3) return base + "（儲存空間不足，已提前停止）";
            return base;
        }
        if (error == 8) return "錄影太短或沒有錄到畫面，未存檔";
        return "錄影失敗（錯誤碼 " + error + "），未存檔";
    }
}
