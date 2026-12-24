package com.btteknoloji.tarama;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;

public class MainActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setBackgroundColor(0xFF050810);
        root.setPadding(40, 80, 40, 40);
        ImageView logo = new ImageView(this); logo.setImageResource(R.drawable.bt_logo); logo.setAdjustViewBounds(true);
        int lw = (int) (getResources().getDisplayMetrics().widthPixels * 0.72f);
        root.addView(logo, new LinearLayout.LayoutParams(lw, lw));
        TextView t = new TextView(this);
        t.setText("BT TEKNOLOJİ · YERALTI TARAMA"); t.setTextColor(Color.WHITE); t.setTextSize(22); t.setGravity(Gravity.CENTER);
        t.setPadding(0, 10, 0, 60);
        root.addView(t);
        root.addView(big("AR TARAMA", 0xFF28B84C, ArActivity.class));
        root.addView(big("HAT HARİTASI (kamerasız)", 0xFFB8862B, HatActivity.class));
        root.addView(big("POINTER MODU", 0xFF2A6AC0, PointerActivity.class));
        root.addView(big("AR TEST (Google örneği)", 0xFF555555, com.google.ar.core.examples.java.helloar.HelloArActivity.class));
        String ver = "";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
        TextView vt = new TextView(this); vt.setText("Sürüm " + ver); vt.setTextColor(0xFF8899AA); vt.setTextSize(15); vt.setGravity(Gravity.CENTER);
        root.addView(vt);
        setContentView(root);
        CrashLog.install(this);
        String err = CrashLog.readAndClear(this);
        if (err != null) {
            TextView et = new TextView(this); et.setText("Son hata (bunun fotoğrafını gönderin):\n" + err);
            et.setTextColor(0xFFFF8080); et.setTextSize(11); et.setTextIsSelectable(true);
            ScrollView sv = new ScrollView(this); sv.addView(et);
            root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        }
    }
    Button big(String text, int color, final Class<?> cls) {
        Button b = new Button(this);
        b.setText(text); b.setTextColor(Color.WHITE); b.setTextSize(20); b.setBackgroundColor(color);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, 190);
        p.setMargins(0, 0, 0, 36); b.setLayoutParams(p);
        b.setOnClickListener(v -> startActivity(new Intent(this, cls)));
        return b;
    }
}
