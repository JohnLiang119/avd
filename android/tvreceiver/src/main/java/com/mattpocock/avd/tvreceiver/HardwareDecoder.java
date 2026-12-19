package com.mattpocock.avd.tvreceiver;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Build;
import android.util.Log;

import java.util.Locale;

/**
 * 查電視的 H.264 硬體解碼器（OpenSpec live-camera-4k D2）：名稱與可解的最大尺寸，交握時回報給手機。
 *
 * 軟體解碼器（OMX.google.*、c2.android.*）解 1080p 都跟不上，不列入；找不到硬體解碼器時回報空字串，手機不開放 4K。
 */
final class HardwareDecoder {

    /** 依序嘗試的尺寸，第一個支援的就是 maxDecode。 */
    private static final int[][] LADDER = {{3840, 2160}, {2560, 1440}, {1920, 1080}, {1280, 720}};

    final String name;
    final String maxDecode;

    private HardwareDecoder(String name, String maxDecode) {
        this.name = name;
        this.maxDecode = maxDecode;
    }

    private static volatile HardwareDecoder cached;

    static HardwareDecoder get() {
        HardwareDecoder d = cached;
        if (d == null) {
            d = find();
            cached = d;
        }
        return d;
    }

    private static HardwareDecoder find() {
        try {
            MediaCodecInfo[] infos = new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();
            for (MediaCodecInfo info : infos) {
                if (info.isEncoder() || isSoftware(info)) continue;
                for (String type : info.getSupportedTypes()) {
                    if (!MediaFormat.MIMETYPE_VIDEO_AVC.equalsIgnoreCase(type)) continue;
                    MediaCodecInfo.VideoCapabilities caps = info.getCapabilitiesForType(type).getVideoCapabilities();
                    String max = "";
                    if (caps != null) {
                        for (int[] s : LADDER) {
                            if (caps.isSizeSupported(s[0], s[1])) {
                                max = s[0] + "x" + s[1];
                                break;
                            }
                        }
                    }
                    Log.i(ReceiverService.TAG, "硬體解碼器：" + info.getName() + " maxDecode=" + max
                            + (caps == null ? "" : " 寬 " + caps.getSupportedWidths() + " 高 " + caps.getSupportedHeights()));
                    return new HardwareDecoder(info.getName(), max);
                }
            }
            Log.e(ReceiverService.TAG, "找不到 H.264 硬體解碼器");
        } catch (Exception e) {
            Log.e(ReceiverService.TAG, "查詢解碼器失敗", e);
        }
        return new HardwareDecoder("", "");
    }

    private static boolean isSoftware(MediaCodecInfo info) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return info.isSoftwareOnly();
        String n = info.getName().toLowerCase(Locale.ROOT);
        return n.startsWith("omx.google.") || n.startsWith("c2.android.") || n.contains(".sw.");
    }
}
