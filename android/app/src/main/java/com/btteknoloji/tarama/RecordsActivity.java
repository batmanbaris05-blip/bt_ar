package com.btteknoloji.tarama;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.*;
import android.widget.*;

import java.text.SimpleDateFormat;
import java.util.*;

/** Kayıtlı taramaların listesi; dokununca analiz ekranı açılır, basılı tutunca silinir. */
public class RecordsActivity extends Activity {
    FrameLayout page; LinearLayout list; AnalysisPanel panel;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        SettingsSheet.load(this);
        page = new FrameLayout(this); page.setBackgroundColor(0xFF020A0E);
        ScrollView sv = new ScrollView(this);
        list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 20); list.setPadding(pad, Ui.dp(this, 40), pad, pad);
        sv.addView(list); page.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        setContentView(page);
        fill();
    }

    void fill() {
        list.removeAllViews();
        TextView title = Ui.text(this, "Kayıtlar", 28, 0xFFEBFFFC, true); title.setPadding(0, 0, 0, Ui.dp(this, 20));
        list.addView(title);
        List<ScanStore.Entry> all = ScanStore.list(this);
        if (all.isEmpty()) list.addView(Ui.text(this, "Henüz kayıt yok. Tarama bitince \"Kaydet\"e basın.", 16, 0xFF96A5B9, false));
        else list.addView(Ui.text(this, "Açmak için dokunun, silmek için basılı tutun.", 13, 0xFF96A5B9, false));
        SimpleDateFormat df = new SimpleDateFormat("dd.MM.yyyy HH:mm", new Locale("tr", "TR"));
        for (ScanStore.Entry e : all) {
            LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
            int p = Ui.dp(this, 14); box.setPadding(p, p, p, p);
            GradientDrawable g = new GradientDrawable(); g.setColor(0xFF061215); g.setCornerRadius(Ui.dp(this, 14)); g.setStroke(Ui.dp(this, 2), Ui.GOLD);
            box.setBackground(g);
            box.addView(Ui.text(this, e.name, 20, 0xFFEBFFFC, true));
            box.addView(Ui.text(this, df.format(new Date(e.time)) + " · " + e.lanes + " hat · " + String.format(new Locale("tr", "TR"), "%.1f m", e.length), 13, Ui.GOLD, false));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.setMargins(0, Ui.dp(this, 12), 0, 0);
            list.addView(box, lp);
            box.setOnClickListener(v -> open(e));
            box.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this).setTitle("\"" + e.name + "\" silinsin mi?")
                        .setPositiveButton("Sil", (d, w) -> { ScanStore.delete(e.file); fill(); })
                        .setNegativeButton("Vazgeç", null).show();
                return true;
            });
        }
    }

    void open(ScanStore.Entry e) {
        try {
            ScanData d = ScanStore.load(e.file);
            panel = new AnalysisPanel(this, new AnalysisPanel.Listener() {
                public void onBack() { close(); }
                public void onNew() { close(); startActivity(new android.content.Intent(RecordsActivity.this, ArActivity.class)); }
                public void onShowCamera() { toast("Kayıtta canlı kamera yok: 2D veya 3D sekmesine bakın"); }
                public void onSave() { toast("Bu tarama zaten kayıtlı: " + e.name); }
            });
            page.addView(panel, new FrameLayout.LayoutParams(-1, -1));
            panel.setData(d, ScanStore.loadPhoto(e.file));
        } catch (Exception ex) { close(); toast("Kayıt açılamadı"); }
    }

    void close() { if (panel != null) { page.removeView(panel); panel = null; } }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    @Override public void onBackPressed() { if (panel != null) close(); else super.onBackPressed(); }
}
