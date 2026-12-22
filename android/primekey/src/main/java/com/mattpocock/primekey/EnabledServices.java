package com.mattpocock.primekey;

/**
 * 解析 Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES（OpenSpec tv-prime-key D4）：以「:」分隔的元件名稱，
 * 完整寫法「套件/類別」或簡寫「套件/.類別」。純 Java，可在電腦上用 JUnit 測。
 */
final class EnabledServices {
    private EnabledServices() {
    }

    static boolean contains(String setting, String pkg, String cls) {
        if (setting == null || setting.isEmpty() || pkg == null || cls == null) return false;
        String full = pkg + "/" + cls;
        String shortForm = cls.startsWith(pkg + ".") ? pkg + "/" + cls.substring(pkg.length()) : null;
        for (String entry : setting.split(":")) {
            String e = entry.trim();
            if (e.equals(full) || e.equals(shortForm)) return true;
        }
        return false;
    }
}
