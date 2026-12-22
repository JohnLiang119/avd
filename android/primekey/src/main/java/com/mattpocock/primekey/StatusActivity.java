package com.mattpocock.primekey;

import android.app.Activity;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 電視桌面入口（OpenSpec tv-prime-key D4）：App 名稱、版號、無障礙服務是否已啟用、按鍵說明。
 * 沒有設定頁；在獨立程序 :ui 執行，常駐的服務程序不載入畫面。
 */
public class StatusActivity extends Activity {

    private TextView status;
    private TextView hint;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(0xFF0B1220);
        root.addView(text(getString(R.string.app_name), 40, Color.WHITE));
        root.addView(text(versionLabel(), 20, 0xFF94A3B8));
        status = text("", 26, Color.WHITE);
        root.addView(status);
        root.addView(text("單按 → " + PrimeKeyService.SINGLE_NAME + "　雙按 → " + PrimeKeyService.DOUBLE_NAME,
                24, 0xFFCBD5E1));
        hint = text("請到電視的無障礙設定開啟「" + getString(R.string.service_label) + "」", 18, 0xFFFCA5A5);
        root.addView(hint);
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 從設定開啟服務後回到這裡要更新
        String setting = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        boolean on = EnabledServices.contains(setting, getPackageName(), PrimeKeyService.class.getName());
        status.setText(on ? "無障礙服務：已啟用" : "無障礙服務：未啟用");
        status.setTextColor(on ? 0xFF22C55E : 0xFFEF4444);
        hint.setVisibility(on ? View.GONE : View.VISIBLE);
    }

    /** 「v1.0.178（版本碼 215）」：取自安裝的套件資訊，不寫死。 */
    @SuppressWarnings("deprecation")
    private String versionLabel() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return "v" + info.versionName + "（版本碼 " + info.versionCode + "）";
        } catch (Exception e) {
            return "";
        }
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setGravity(Gravity.CENTER);
        int pad = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 8,
                getResources().getDisplayMetrics()));
        t.setPadding(pad, pad, pad, pad);
        return t;
    }
}
