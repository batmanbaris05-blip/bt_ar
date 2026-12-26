package com.btteknoloji.tarama;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.*;
import android.widget.*;

public class MainActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        FrameLayout page = new FrameLayout(this);
        page.setBackgroundColor(0xFF020A0E);
        ImageView bg = new ImageView(this); bg.setImageResource(R.drawable.main_bg); bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        page.addView(bg, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(Ui.dp(this, 24), Ui.dp(this, 24), Ui.dp(this, 24), Ui.dp(this, 24));
        page.addView(root, new FrameLayout.LayoutParams(-1, -1));
        root.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 3.2f));   // üstte arka plandaki logo görünür
        TextView t = Ui.text(this, "BT TEKNOLOJİ", 30, 0xFFEBFFFC, true); t.setGravity(Gravity.CENTER);
        root.addView(t);
        TextView st = Ui.text(this, "YERALTI TARAMA", 17, Ui.GOLD, false); st.setGravity(Gravity.CENTER);
        root.addView(st);
        root.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1f));
        root.addView(big("AR TARAMA", "Çizgi çiz, tara", ArActivity.class));
        root.addView(big("POINTER MODU", "Nokta arama", PointerActivity.class));
        root.addView(big("KAYITLAR", "Eski taramalar", RecordsActivity.class));
        root.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 0.7f));
        String ver = "";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
        TextView vt = Ui.text(this, "Sürüm " + ver, 15, 0xFF96A5B9, false); vt.setGravity(Gravity.CENTER);
        root.addView(vt);
        setContentView(page);
        CrashLog.install(this);
        String err = CrashLog.readAndClear(this);
        if (err != null) {
            TextView et = new TextView(this); et.setText("Son hata (bunun fotoğrafını gönderin):\n" + err);
            et.setTextColor(0xFFFF8080); et.setTextSize(11); et.setTextIsSelectable(true);
            ScrollView sv = new ScrollView(this); sv.addView(et);
            root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 2f));
        }
    }

    View big(String title, String sub, final Class<?> cls) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL); box.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xCC020A0E); g.setCornerRadius(Ui.dp(this, 14)); g.setStroke(Ui.dp(this, 2), Ui.GOLD);
        box.setBackground(g);
        TextView a = Ui.text(this, title, 24, 0xFFEBFFFC, true); a.setGravity(Gravity.CENTER);
        TextView s = Ui.text(this, sub, 14, Ui.GOLD, false); s.setGravity(Gravity.CENTER);
        box.addView(a); box.addView(s);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, Ui.dp(this, 84));
        p.setMargins(0, 0, 0, Ui.dp(this, 16)); box.setLayoutParams(p);
        box.setClickable(true);
        box.setOnClickListener(v -> startActivity(new Intent(this, cls)));
        return box;
    }
}
