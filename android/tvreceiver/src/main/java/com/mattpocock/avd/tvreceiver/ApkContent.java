package com.mattpocock.avd.tvreceiver;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 比對兩個 APK 除了版號與簽章以外的內容是否相同（OpenSpec tv-update-quiet D3）。
 * PrimeKey 與 AVD 同版號發布，但原始碼沒改時編出來的檔案逐檔相同，此時不必要求使用者再裝一次。
 * 純 Java，不碰 Android API；任何讀不到或看不懂的情況都回報「不同」（照舊更新）。
 */
final class ApkContent {

    private ApkContent() {
    }

    static final String MANIFEST = "AndroidManifest.xml";
    /** AndroidManifest.xml 的大小上限（防止異常檔案吃光記憶體）。 */
    private static final int MANIFEST_MAX = 4 * 1024 * 1024;

    /** 兩個 APK 內容相同回傳 null，否則為第一個不同之處（寫進 log）。 */
    static String difference(File a, File b) {
        try (ZipFile za = new ZipFile(a); ZipFile zb = new ZipFile(b)) {
            Map<String, String> ea = entries(za);
            Map<String, String> eb = entries(zb);
            for (Map.Entry<String, String> e : ea.entrySet()) {
                String other = eb.get(e.getKey());
                if (other == null) return "少了 " + e.getKey();
                if (!other.equals(e.getValue())) return e.getKey() + " 不同";
            }
            for (String name : eb.keySet()) {
                if (!ea.containsKey(name)) return "多了 " + name;
            }
            byte[] ma = canonicalManifest(read(za, MANIFEST));
            byte[] mb = canonicalManifest(read(zb, MANIFEST));
            return Arrays.equals(ma, mb) ? null : MANIFEST + " 不同";
        } catch (IOException | RuntimeException e) {
            return "無法比對（" + e.getMessage() + "）";
        }
    }

    /** 檔名 →「大小:CRC」；不含 AndroidManifest.xml 與簽章檔。 */
    private static Map<String, String> entries(ZipFile zip) {
        Map<String, String> out = new TreeMap<>();
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            String name = e.getName();
            if (e.isDirectory() || MANIFEST.equals(name) || isSignatureFile(name)) continue;
            out.put(name, e.getSize() + ":" + e.getCrc());
        }
        return out;
    }

    /** v1 簽章的檔案（v2 以上的簽章不在 ZIP 的檔案清單裡）。 */
    static boolean isSignatureFile(String name) {
        String n = name.toUpperCase(Locale.ROOT);
        if (!n.startsWith("META-INF/") || n.indexOf('/', 9) >= 0) return false;
        return n.equals("META-INF/MANIFEST.MF") || n.endsWith(".SF") || n.endsWith(".RSA") || n.endsWith(".DSA")
                || n.endsWith(".EC");
    }

    private static byte[] read(ZipFile zip, String name) throws IOException {
        ZipEntry e = zip.getEntry(name);
        if (e == null) throw new IOException("沒有 " + name);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = zip.getInputStream(e)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (out.size() + n > MANIFEST_MAX) throw new IOException(name + " 太大");
                out.write(buf, 0, n);
            }
        }
        return out.toByteArray();
    }

    /**
     * 把二進位的 AndroidManifest.xml 轉成只跟內容有關的位元組：依序是標籤與屬性（名稱、資源 ID、型別、值），
     * 略過 {@code <manifest>} 的 versionCode 與 versionName，也不含行號與字串池的排列方式。
     * 兩個檔案轉出來相同，表示除了版號以外宣告的內容相同。格式看不懂時丟 IOException。
     */
    static byte[] canonicalManifest(byte[] axml) throws IOException {
        try {
            return new Axml(axml).canonical();
        } catch (RuntimeException e) {
            throw new IOException(MANIFEST + " 格式無法解析", e);
        }
    }

    /** Android 二進位 XML（ResXMLTree）的最小解析器。 */
    private static final class Axml {
        private static final int RES_STRING_POOL = 0x0001;
        private static final int RES_XML = 0x0003;
        private static final int XML_START_NAMESPACE = 0x0100;
        private static final int XML_END_NAMESPACE = 0x0101;
        private static final int XML_START_ELEMENT = 0x0102;
        private static final int XML_END_ELEMENT = 0x0103;
        private static final int XML_CDATA = 0x0104;
        private static final int XML_RESOURCE_MAP = 0x0180;
        private static final int TYPE_STRING = 0x03;
        private static final int UTF8_FLAG = 0x100;
        /** android:versionCode、android:versionName 的資源 ID。 */
        private static final int ATTR_VERSION_CODE = 0x0101021b;
        private static final int ATTR_VERSION_NAME = 0x0101021c;
        private static final int NO_INDEX = -1;

        private final byte[] data;
        private final ByteBuffer buf;
        private String[] strings = new String[0];
        private int[] resourceIds = new int[0];

        Axml(byte[] data) {
            this.data = data;
            this.buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        }

        private int u16(int pos) {
            return buf.getShort(pos) & 0xffff;
        }

        private int i32(int pos) {
            return buf.getInt(pos);
        }

        byte[] canonical() throws IOException {
            if (u16(0) != RES_XML) throw new IllegalArgumentException("不是二進位 XML");
            int headerSize = u16(2);
            int total = i32(4);
            if (headerSize < 8 || total < headerSize || total > data.length) throw new IllegalArgumentException("長度不對");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(data.length);
            DataOutputStream out = new DataOutputStream(bytes);
            int depth = 0;
            int pos = headerSize;
            while (pos + 8 <= total) {
                int type = u16(pos);
                int hs = u16(pos + 2);
                int size = i32(pos + 4);
                if (hs < 8 || size < hs || size > total - pos) throw new IllegalArgumentException("區塊長度不對");
                int ext = pos + hs;
                switch (type) {
                    case RES_STRING_POOL:
                        strings = readStringPool(pos, hs, size);
                        break;
                    case XML_RESOURCE_MAP:
                        resourceIds = new int[(size - hs) / 4];
                        for (int i = 0; i < resourceIds.length; i++) resourceIds[i] = i32(ext + 4 * i);
                        break;
                    case XML_START_NAMESPACE:
                    case XML_END_NAMESPACE:
                        out.writeInt(type);
                        writeString(out, i32(ext));
                        writeString(out, i32(ext + 4));
                        break;
                    case XML_START_ELEMENT:
                        writeStartElement(out, type, ext, pos + size, depth == 0);
                        depth++;
                        break;
                    case XML_END_ELEMENT:
                        depth--;
                        out.writeInt(type);
                        writeString(out, i32(ext));
                        writeString(out, i32(ext + 4));
                        break;
                    case XML_CDATA:
                        out.writeInt(type);
                        writeString(out, i32(ext));
                        break;
                    default:
                        throw new IllegalArgumentException("不認得的區塊 0x" + Integer.toHexString(type));
                }
                pos += size;
            }
            if (depth != 0) throw new IllegalArgumentException("標籤沒有成對");
            out.flush();
            return bytes.toByteArray();
        }

        private void writeStartElement(DataOutputStream out, int type, int ext, int end, boolean root)
                throws IOException {
            int name = i32(ext + 4);
            int attrStart = u16(ext + 8);
            int attrSize = u16(ext + 10);
            int attrCount = u16(ext + 12);
            if (attrSize < 20 && attrCount > 0) throw new IllegalArgumentException("屬性長度不對");
            boolean manifest = root && "manifest".equals(string(name));
            out.writeInt(type);
            writeString(out, i32(ext));
            writeString(out, name);
            // id、class、style 屬性的位置
            out.writeInt(u16(ext + 14));
            out.writeInt(u16(ext + 16));
            out.writeInt(u16(ext + 18));
            for (int i = 0; i < attrCount; i++) {
                int a = ext + attrStart + i * attrSize;
                if (a + 20 > end) throw new IllegalArgumentException("屬性超出區塊");
                int attrName = i32(a + 4);
                int id = attrName >= 0 && attrName < resourceIds.length ? resourceIds[attrName] : 0;
                if (manifest && isVersionAttribute(id, string(attrName))) continue;
                int valueType = data[a + 15] & 0xff;
                int valueData = i32(a + 16);
                writeString(out, i32(a));
                writeString(out, attrName);
                out.writeInt(id);
                writeString(out, i32(a + 8));
                out.writeInt(valueType);
                if (valueType == TYPE_STRING) {
                    writeString(out, valueData);
                } else {
                    out.writeInt(valueData);
                }
            }
            out.writeInt(-1); // 屬性結束
        }

        private static boolean isVersionAttribute(int id, String name) {
            if (id == ATTR_VERSION_CODE || id == ATTR_VERSION_NAME) return true;
            return id == 0 && ("versionCode".equals(name) || "versionName".equals(name));
        }

        private String string(int index) {
            if (index == NO_INDEX) return null;
            if (index < 0 || index >= strings.length) throw new IllegalArgumentException("字串索引超出範圍");
            return strings[index];
        }

        private void writeString(DataOutputStream out, int index) throws IOException {
            String s = string(index);
            if (s == null) {
                out.writeInt(-1);
                return;
            }
            byte[] b = s.getBytes(StandardCharsets.UTF_8);
            out.writeInt(b.length);
            out.write(b);
        }

        private String[] readStringPool(int pos, int hs, int size) {
            int count = i32(pos + 8);
            int flags = i32(pos + 16);
            int stringsStart = i32(pos + 20);
            int end = pos + size;
            if (count < 0 || count > (size - hs) / 4 || stringsStart < hs || stringsStart > size) {
                throw new IllegalArgumentException("字串池不對");
            }
            boolean utf8 = (flags & UTF8_FLAG) != 0;
            String[] out = new String[count];
            for (int i = 0; i < count; i++) {
                int off = i32(pos + hs + 4 * i);
                if (off < 0 || off > size - stringsStart - 2) throw new IllegalArgumentException("字串位置不對");
                int p = pos + stringsStart + off;
                out[i] = utf8 ? readUtf8(p, end) : readUtf16(p, end);
            }
            return out;
        }

        private String readUtf16(int p, int end) {
            int len = u16(p);
            p += 2;
            if ((len & 0x8000) != 0) {
                len = (len & 0x7fff) << 16 | u16(p);
                p += 2;
            }
            if (len < 0 || len > (end - p) / 2) throw new IllegalArgumentException("字串超出字串池");
            return new String(data, p, len * 2, StandardCharsets.UTF_16LE);
        }

        private String readUtf8(int p, int end) {
            // 先是字元數（1 或 2 位元組，不使用），再是位元組數
            if ((data[p] & 0x80) != 0) p++;
            p++;
            int len = data[p++] & 0xff;
            if ((len & 0x80) != 0) len = (len & 0x7f) << 8 | data[p++] & 0xff;
            if (len > end - p) throw new IllegalArgumentException("字串超出字串池");
            return new String(data, p, len, StandardCharsets.UTF_8);
        }
    }
}
