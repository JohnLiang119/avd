package com.mattpocock.avd.tvreceiver;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ApkContentTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    // ---- 測試用：產生最小的二進位 AndroidManifest.xml ----

    private static final int TYPE_STRING = 0x03;
    private static final int TYPE_INT = 0x10;
    private static final int TYPE_BOOL = 0x12;
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";

    private static final class Axml {
        private final boolean utf8;
        private final List<String> pool = new ArrayList<>();
        private final List<Integer> ids = new ArrayList<>();
        private final ByteArrayOutputStream body = new ByteArrayOutputStream();
        private final int lineStep;
        private int line = 1;

        Axml(boolean utf8, int lineStep) {
            this.utf8 = utf8;
            this.lineStep = lineStep;
            // 有資源 ID 的屬性名稱必須排在字串池最前面
            attrName("versionCode", 0x0101021b);
            attrName("versionName", 0x0101021c);
            attrName("name", 0x01010003);
            attrName("label", 0x01010001);
            attrName("debuggable", 0x0101000f);
        }

        private void attrName(String name, int id) {
            pool.add(name);
            ids.add(id);
        }

        int str(String s) {
            if (s == null) return -1;
            int i = pool.indexOf(s);
            if (i >= 0) return i;
            pool.add(s);
            return pool.size() - 1;
        }

        /** android: 命名空間的字串屬性。 */
        int[] text(String name, String value) {
            return new int[] {str(ANDROID), str(name), str(value), TYPE_STRING, str(value)};
        }

        /** 沒有命名空間的字串屬性（package、platformBuildVersionCode）。 */
        int[] plain(String name, String value) {
            return new int[] {-1, str(name), str(value), TYPE_STRING, str(value)};
        }

        int[] number(String name, int value) {
            return new int[] {str(ANDROID), str(name), -1, TYPE_INT, value};
        }

        int[] flag(String name, boolean value) {
            return new int[] {str(ANDROID), str(name), -1, TYPE_BOOL, value ? -1 : 0};
        }

        private ByteBuffer node(int type, int extSize) {
            ByteBuffer b = ByteBuffer.allocate(16 + extSize).order(ByteOrder.LITTLE_ENDIAN);
            b.putShort((short) type).putShort((short) 16).putInt(16 + extSize).putInt(line).putInt(-1);
            line += lineStep;
            return b;
        }

        Axml namespace(boolean start) {
            ByteBuffer b = node(start ? 0x0100 : 0x0101, 8);
            b.putInt(str("android")).putInt(str(ANDROID));
            body.write(b.array(), 0, b.capacity());
            return this;
        }

        Axml start(String name, int[]... attrs) {
            ByteBuffer b = node(0x0102, 20 + 20 * attrs.length);
            b.putInt(-1).putInt(str(name));
            b.putShort((short) 20).putShort((short) 20).putShort((short) attrs.length);
            b.putShort((short) 0).putShort((short) 0).putShort((short) 0);
            for (int[] a : attrs) {
                b.putInt(a[0]).putInt(a[1]).putInt(a[2]);
                b.putShort((short) 8).put((byte) 0).put((byte) a[3]).putInt(a[4]);
            }
            body.write(b.array(), 0, b.capacity());
            return this;
        }

        Axml end(String name) {
            ByteBuffer b = node(0x0103, 8);
            b.putInt(-1).putInt(str(name));
            body.write(b.array(), 0, b.capacity());
            return this;
        }

        byte[] build() {
            ByteArrayOutputStream strings = new ByteArrayOutputStream();
            int[] offsets = new int[pool.size()];
            for (int i = 0; i < pool.size(); i++) {
                offsets[i] = strings.size();
                String s = pool.get(i);
                if (utf8) {
                    byte[] b = s.getBytes(StandardCharsets.UTF_8);
                    writeUtf8Length(strings, s.length());
                    writeUtf8Length(strings, b.length);
                    strings.write(b, 0, b.length);
                    strings.write(0);
                } else {
                    strings.write(s.length() & 0xff);
                    strings.write(s.length() >> 8);
                    byte[] b = s.getBytes(StandardCharsets.UTF_16LE);
                    strings.write(b, 0, b.length);
                    strings.write(0);
                    strings.write(0);
                }
            }
            while (strings.size() % 4 != 0) strings.write(0);
            int poolSize = 28 + 4 * pool.size() + strings.size();
            int mapSize = 8 + 4 * ids.size();
            int total = 8 + poolSize + mapSize + body.size();
            ByteBuffer out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
            out.putShort((short) 0x0003).putShort((short) 8).putInt(total);
            out.putShort((short) 0x0001).putShort((short) 28).putInt(poolSize);
            out.putInt(pool.size()).putInt(0).putInt(utf8 ? 0x100 : 0).putInt(28 + 4 * pool.size()).putInt(0);
            for (int o : offsets) out.putInt(o);
            out.put(strings.toByteArray());
            out.putShort((short) 0x0180).putShort((short) 8).putInt(mapSize);
            for (int id : ids) out.putInt(id);
            out.put(body.toByteArray());
            return out.array();
        }

        private static void writeUtf8Length(ByteArrayOutputStream out, int len) {
            if (len > 0x7f) out.write(len >> 8 | 0x80);
            out.write(len & 0xff);
        }
    }

    /** 可調整的 manifest：預設值代表「同一份原始碼」。 */
    private static final class Spec {
        boolean utf8;
        int lineStep = 1;
        int versionCode = 199;
        String versionName = "1.0.199";
        String label = "Prime 鍵對應";
        boolean debuggable = true;
        int metaVersionCode = 7;
        String[] permissions = {"android.permission.INTERNET"};

        byte[] build() {
            Axml x = new Axml(utf8, lineStep);
            x.namespace(true);
            x.start("manifest", x.number("versionCode", versionCode), x.text("versionName", versionName),
                    x.plain("package", "com.example.app"), x.plain("platformBuildVersionCode", "36"));
            for (String p : permissions) x.start("uses-permission", x.text("name", p)).end("uses-permission");
            x.start("application", x.text("label", label), x.flag("debuggable", debuggable));
            // 不是 <manifest> 上的 versionCode 不能被略過
            x.start("meta-data", x.text("name", "com.example.DATA"), x.number("versionCode", metaVersionCode))
                    .end("meta-data");
            x.end("application").end("manifest").namespace(false);
            return x.build();
        }
    }

    private static byte[] canonical(Spec s) throws IOException {
        return ApkContent.canonicalManifest(s.build());
    }

    private static void assertSame(Spec a, Spec b) throws IOException {
        assertArrayEquals(canonical(a), canonical(b));
    }

    private static void assertDifferent(Spec a, Spec b) throws IOException {
        assertFalse(Arrays.equals(canonical(a), canonical(b)));
    }

    // ---- AndroidManifest.xml ----

    @Test
    public void manifestIgnoresOnlyTheVersion() throws IOException {
        Spec a = new Spec();
        Spec b = new Spec();
        b.versionCode = 200;
        b.versionName = "1.0.200";
        assertFalse(Arrays.equals(a.build(), b.build())); // 原始位元組不同
        assertSame(a, b);
        // 版號字串長度不同，字串池後面的位置全部位移
        a.versionName = "1.0.999";
        b.versionName = "1.0.1000";
        assertFalse(a.build().length == b.build().length);
        assertSame(a, b);
        // 轉出來的內容不含版號，但含其他宣告
        String text = new String(canonical(a), StandardCharsets.UTF_8);
        assertFalse(text.contains("1.0.999"));
        assertTrue(text.contains("android.permission.INTERNET"));
        assertTrue(text.contains("com.example.app"));
        assertTrue(text.contains("Prime 鍵對應"));
    }

    @Test
    public void manifestIgnoresLineNumbersAndStringEncoding() throws IOException {
        Spec a = new Spec();
        Spec b = new Spec();
        b.lineStep = 3; // 原始檔多了幾行註解
        assertSame(a, b);
        Spec utf8 = new Spec();
        utf8.utf8 = true;
        assertSame(a, utf8);
        // UTF-8 字串池裡超過 127 位元組的字串（長度用兩個位元組表示）
        StringBuilder longName = new StringBuilder("android.permission.");
        while (longName.length() < 300) longName.append("VERY_LONG_");
        a.permissions = new String[] {longName.toString()};
        utf8.permissions = new String[] {longName.toString()};
        assertSame(a, utf8);
        assertTrue(new String(canonical(utf8), StandardCharsets.UTF_8).contains(longName));
    }

    @Test
    public void manifestDetectsRealChanges() throws IOException {
        Spec base = new Spec();
        Spec s = new Spec();
        s.permissions = new String[] {"android.permission.INTERNET", "android.permission.CAMERA"};
        assertDifferent(base, s); // 多一個權限
        s = new Spec();
        s.permissions = new String[] {"android.permission.CAMERA"};
        assertDifferent(base, s); // 權限換了
        s = new Spec();
        s.permissions = new String[0];
        assertDifferent(base, s); // 少一個權限
        s = new Spec();
        s.label = "Prime 鍵";
        assertDifferent(base, s);
        s = new Spec();
        s.debuggable = false;
        assertDifferent(base, s); // 非字串的屬性值
        s = new Spec();
        s.metaVersionCode = 8;
        assertDifferent(base, s); // 其他標籤上的 versionCode 照常比對
    }

    @Test
    public void manifestVersionSharingTextWithAnotherValue() throws IOException {
        // 名稱剛好跟版號同字（字串池裡是同一個字串）
        Spec a = new Spec();
        a.label = "1.0.199";
        Spec b = new Spec();
        b.label = "1.0.199";
        b.versionCode = 200;
        b.versionName = "1.0.200";
        assertSame(a, b);
        b.label = "1.0.200";
        assertDifferent(a, b);
    }

    @Test
    public void manifestGarbageIsRejectedNotCrashing() throws IOException {
        byte[] good = new Spec().build();
        assertNotNull(ApkContent.canonicalManifest(good));
        // 任何長度的截斷
        for (int len = 0; len < good.length; len++) {
            try {
                ApkContent.canonicalManifest(Arrays.copyOf(good, len));
                fail("截斷到 " + len + " 位元組應該失敗");
            } catch (IOException expected) {
                // 預期
            }
        }
        // 任一位元組損壞：可以解析成功或回報格式錯誤，但不能丟其他例外或卡住
        for (int i = 0; i < good.length; i++) {
            for (int v : new int[] {0x00, 0x7f, 0xff}) {
                byte[] bad = good.clone();
                bad[i] = (byte) v;
                try {
                    ApkContent.canonicalManifest(bad);
                } catch (IOException expected) {
                    // 預期
                }
            }
        }
        try {
            ApkContent.canonicalManifest("<manifest/>".getBytes(StandardCharsets.UTF_8)); // 純文字 XML
            fail();
        } catch (IOException expected) {
            // 預期
        }
    }

    // ---- 整個 APK ----

    private File apk(String name, Map<String, byte[]> entries) throws IOException {
        File f = tmp.newFile(name);
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(f))) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        }
        return f;
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** 一個「發布檔」：版號與簽章每版不同，其餘相同。 */
    private static Map<String, byte[]> release(int versionCode, String versionName) {
        Spec m = new Spec();
        m.versionCode = versionCode;
        m.versionName = versionName;
        Map<String, byte[]> e = new LinkedHashMap<>();
        e.put("AndroidManifest.xml", m.build());
        e.put("classes.dex", bytes("dex-code-0001"));
        e.put("resources.arsc", bytes("resources"));
        e.put("res/drawable/banner.png", bytes("png"));
        e.put("META-INF/com/android/build/gradle/app-metadata.properties", bytes("agp=8.13.0"));
        e.put("META-INF/MANIFEST.MF", bytes("digests of " + versionName));
        e.put("META-INF/CERT.SF", bytes("signature file of " + versionName));
        e.put("META-INF/CERT.RSA", bytes("signature of " + versionName));
        return e;
    }

    @Test
    public void sameSourceDifferentVersionIsUnchanged() throws IOException {
        File installed = apk("PrimeKey_1.0.199.apk", release(199, "1.0.199"));
        assertNull(ApkContent.difference(installed, apk("PrimeKey_1.0.200.apk", release(200, "1.0.200"))));
        assertNull(ApkContent.difference(installed, apk("PrimeKey_1.0.1000.apk", release(1000, "1.0.1000"))));
        assertNull(ApkContent.difference(installed, installed));
    }

    @Test
    public void changedCodeOrFilesAreReported() throws IOException {
        File installed = apk("old.apk", release(199, "1.0.199"));
        Map<String, byte[]> e = release(200, "1.0.200");
        e.put("classes.dex", bytes("dex-code-0002")); // 長度相同、內容不同
        assertEquals("classes.dex 不同", ApkContent.difference(installed, apk("dex.apk", e)));

        e = release(200, "1.0.200");
        e.put("classes2.dex", bytes("more code"));
        assertEquals("多了 classes2.dex", ApkContent.difference(installed, apk("more.apk", e)));

        e = release(200, "1.0.200");
        e.remove("res/drawable/banner.png");
        assertEquals("少了 res/drawable/banner.png", ApkContent.difference(installed, apk("less.apk", e)));

        // 編譯工具換版：不是簽章檔，要比
        e = release(200, "1.0.200");
        e.put("META-INF/com/android/build/gradle/app-metadata.properties", bytes("agp=9.0.0"));
        assertEquals("META-INF/com/android/build/gradle/app-metadata.properties 不同",
                ApkContent.difference(installed, apk("agp.apk", e)));

        Spec m = new Spec();
        m.versionCode = 200;
        m.versionName = "1.0.200";
        m.permissions = new String[] {"android.permission.INTERNET", "android.permission.RECORD_AUDIO"};
        e = release(200, "1.0.200");
        e.put("AndroidManifest.xml", m.build());
        assertEquals("AndroidManifest.xml 不同", ApkContent.difference(installed, apk("perm.apk", e)));
    }

    @Test
    public void unreadableFilesCountAsChanged() throws IOException {
        File installed = apk("old.apk", release(199, "1.0.199"));
        File notZip = tmp.newFile("broken.apk");
        try (FileOutputStream out = new FileOutputStream(notZip)) {
            out.write(bytes("this is not an apk"));
        }
        assertTrue(ApkContent.difference(installed, notZip).startsWith("無法比對"));
        assertTrue(ApkContent.difference(notZip, installed).startsWith("無法比對"));
        assertTrue(ApkContent.difference(installed, new File(tmp.getRoot(), "missing.apk")).startsWith("無法比對"));

        Map<String, byte[]> e = release(199, "1.0.199");
        e.remove("AndroidManifest.xml");
        File noManifest = apk("nomanifest.apk", e);
        assertTrue(ApkContent.difference(noManifest, noManifest).startsWith("無法比對"));

        e = release(200, "1.0.200");
        e.put("AndroidManifest.xml", bytes("<manifest/>"));
        assertTrue(ApkContent.difference(installed, apk("textmanifest.apk", e)).startsWith("無法比對"));
    }

    @Test
    public void onlyTopLevelSignatureFilesAreSkipped() {
        assertTrue(ApkContent.isSignatureFile("META-INF/MANIFEST.MF"));
        assertTrue(ApkContent.isSignatureFile("META-INF/CERT.SF"));
        assertTrue(ApkContent.isSignatureFile("META-INF/CERT.RSA"));
        assertTrue(ApkContent.isSignatureFile("META-INF/ANDROIDD.DSA"));
        assertTrue(ApkContent.isSignatureFile("META-INF/key.EC"));
        assertTrue(ApkContent.isSignatureFile("meta-inf/cert.rsa"));
        assertFalse(ApkContent.isSignatureFile("META-INF/com/android/build/gradle/app-metadata.properties"));
        assertFalse(ApkContent.isSignatureFile("META-INF/services/CERT.RSA"));
        assertFalse(ApkContent.isSignatureFile("assets/CERT.RSA"));
        assertFalse(ApkContent.isSignatureFile("classes.dex"));
        assertFalse(ApkContent.isSignatureFile("AndroidManifest.xml"));
    }
}
