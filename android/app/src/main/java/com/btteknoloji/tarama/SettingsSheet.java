package com.btteknoloji.tarama;

import android.app.Dialog;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;

import java.util.Locale;

/** Şık tarama ayarı penceresi: canlı önizleme, büyük sayılar, altın düğmeler. */
public class SettingsSheet extends Dialog {
    public interface Done { void on(int lanes, float spacing, float length, float step, boolean guide, boolean beep); }

    int n; float sp, len, step; boolean guide, beep;
    final Context c; Preview prev;
    static final Locale TR = new Locale("tr", "TR");

    public SettingsSheet(Context ctx, int n0, float sp0, float len0, float step0, boolean guide0, boolean beep0, Done done) {
        super(ctx); c = ctx; n = n0; sp = sp0; len = len0; step = step0; guide = guide0; beep = beep0;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView sv = new ScrollView(c);
        LinearLayout v = new LinearLayout(c); v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(18), dp(10), dp(18), dp(4));
        LinearLayout root = new LinearLayout(c); root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF0D2A2E, 0xFF030D10});
        bg.setCornerRadius(dp(26)); bg.setStroke(dp(1), 0x6600E5C8);
        root.setBackground(bg);
        sv.addView(v);
        root.addView(sv, new LinearLayout.LayoutParams(-1, -2, 1f));   // sığmazsa yalnız bu kısım kayar

        LinearLayout head = new LinearLayout(c); head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView lg = new ImageView(c); lg.setImageResource(R.drawable.bt_logo);
        GradientDrawable lb = new GradientDrawable(); lb.setShape(GradientDrawable.OVAL); lb.setColor(0xFF050810); lg.setBackground(lb);
        lg.setClipToOutline(true); lg.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        head.addView(lg, new LinearLayout.LayoutParams(dp(36), dp(36)));
        LinearLayout ht = new LinearLayout(c); ht.setOrientation(LinearLayout.VERTICAL); ht.setPadding(dp(12), 0, 0, 0);
        ht.addView(Ui.text(c, "Tarama Ayarı", 20, Color.WHITE, true));
        head.addView(ht);
        v.addView(head);

        prev = new Preview(c);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-1, dp(104)); pl.setMargins(0, dp(8), 0, 0);
        v.addView(prev, pl);

        v.addView(stepper("HAT SAYISI", () -> n + " hat", () -> n = Math.max(2, n - 1), () -> n = Math.min(10, n + 1)));
        v.addView(stepper("HAT ARALIĞI", () -> Math.round(sp * 100) + " cm", () -> sp = Math.max(0.2f, sp - 0.1f), () -> sp = Math.min(1f, sp + 0.1f)));
        v.addView(stepper("HAT UZUNLUĞU", () -> String.format(TR, "%.0f m", len), () -> len = Math.max(1, len - 1), () -> len = Math.min(30, len + 1)));
        v.addView(stepper("ADIM BOYU (yavaş yürüyüş)", () -> Math.round(step * 100) + " cm", () -> step = Math.max(0.3f, step - 0.05f), () -> step = Math.min(0.9f, step + 0.05f)));

        LinearLayout tg = new LinearLayout(c); tg.setPadding(0, dp(6), 0, 0);
        tg.addView(toggle("🔊 Sesli rehber", () -> guide, x -> guide = x), new LinearLayout.LayoutParams(0, -2, 1f));
        tg.addView(toggle("📳 Metal bip", () -> beep, x -> beep = x), new LinearLayout.LayoutParams(0, -2, 1f));
        v.addView(tg);

        TextView go = Ui.pillText(c, "BAŞLA", Ui.GOLD, 0xFF04181B, 0); go.setTextSize(20);
        go.setPadding(0, dp(12), 0, dp(12));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, -2); gl.setMargins(dp(18), dp(8), dp(18), dp(14));
        root.addView(go, gl);
        go.setOnClickListener(x -> { dismiss(); done.on(n, sp, len, step, guide, beep); });

        setContentView(root);
        Window w = getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(c.getResources().getDisplayMetrics().widthPixels - dp(24), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    /** Ana menüdeki AYARLAR penceresi: hassasiyet ve derinlik */
    static void showGeneral(Context ctx) { new SettingsSheet(ctx).show(); }
    private SettingsSheet(Context ctx) {
        super(ctx); c = ctx; load(c);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout v = new LinearLayout(c); v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(20), dp(18), dp(20), dp(20));
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF0D2A2E, 0xFF030D10});
        bg.setCornerRadius(dp(26)); bg.setStroke(dp(1), 0x6600E5C8);
        v.setBackground(bg);
        v.addView(Ui.text(c, "Ayarlar", 24, Color.WHITE, true));
        v.addView(stepper("HASSASİYET (1-10)", () -> ScanData.sens + (ScanData.sens == 5 ? " · normal" : ""),
                () -> { ScanData.sens = Math.max(1, ScanData.sens - 1); save(c); }, () -> { ScanData.sens = Math.min(10, ScanData.sens + 1); save(c); }));
        v.addView(stepper("DERİNLİK (2D ve 3D)", () -> ScanData.depth == 0 ? "Düz" : String.valueOf(ScanData.depth),
                () -> { ScanData.depth = Math.max(0, ScanData.depth - 1); save(c); }, () -> { ScanData.depth = Math.min(10, ScanData.depth + 1); save(c); }));
        View sc = toggle("Şerit temizleme", () -> ScanData.clean, x -> { ScanData.clean = x; save(c); });
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2); sl.topMargin = dp(10);
        v.addView(sc, sl);
        TextView ok = Ui.pillText(c, "TAMAM", Ui.GOLD, 0xFF04181B, 0); ok.setTextSize(20);
        ok.setPadding(0, dp(14), 0, dp(14));
        LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(-1, -2); ol.topMargin = dp(18);
        v.addView(ok, ol);
        ok.setOnClickListener(x -> dismiss());
        ScrollView sv = new ScrollView(c); sv.addView(v); setContentView(sv);
        Window w = getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(c.getResources().getDisplayMetrics().widthPixels - dp(24), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    static void load(Context c) {
        android.content.SharedPreferences p = c.getSharedPreferences("ayar", Context.MODE_PRIVATE);
        ScanData.sens = p.getInt("hassas", 5); ScanData.depth = p.getInt("derinlik", 2); ScanData.clean = p.getBoolean("serit", true);
    }
    static void save(Context c) {
        c.getSharedPreferences("ayar", Context.MODE_PRIVATE).edit().putInt("hassas", ScanData.sens).putInt("derinlik", ScanData.depth).putBoolean("serit", ScanData.clean).apply();
    }

    int dp(float x) { return Ui.dp(c, x); }
    interface Str { String get(); }
    interface Bool { boolean get(); }
    interface SetB { void set(boolean b); }

    View stepper(String label, Str val, Runnable minus, Runnable plus) {
        LinearLayout r = new LinearLayout(c); r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding(dp(14), dp(5), dp(10), dp(5));
        GradientDrawable g = new GradientDrawable(); g.setColor(0x22FFFFFF); g.setCornerRadius(dp(16)); r.setBackground(g);
        LinearLayout t = new LinearLayout(c); t.setOrientation(LinearLayout.VERTICAL);
        t.addView(Ui.text(c, label, 12, 0xFFA3BFBC, true));
        TextView tv = Ui.text(c, val.get(), 22, Color.WHITE, true); t.addView(tv);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView m = circle("−"), p = circle("+");
        r.addView(m); LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(dp(50), dp(50)); pp.leftMargin = dp(10); r.addView(p, pp);
        m.setOnClickListener(x -> { minus.run(); tv.setText(val.get()); if (prev != null) prev.invalidate(); });
        p.setOnClickListener(x -> { plus.run(); tv.setText(val.get()); if (prev != null) prev.invalidate(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.topMargin = dp(6); r.setLayoutParams(lp);
        return r;
    }
    TextView circle(String s) {
        TextView t = Ui.text(c, s, 26, Ui.GOLD, true); t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable(); g.setShape(GradientDrawable.OVAL); g.setColor(0xFF04181B); g.setStroke(dp(2), Ui.GOLD);
        t.setBackground(g); t.setLayoutParams(new LinearLayout.LayoutParams(dp(50), dp(50)));
        return t;
    }
    View toggle(String label, Bool get, SetB set) {
        TextView t = Ui.pillText(c, label, 0, Color.WHITE, 0); t.setTextSize(15);
        Runnable paint = () -> {
            boolean on = get.get();
            t.setBackground(Ui.pill(c, on ? Ui.GOLD : 0x22FFFFFF, on ? 0 : 0x55FFFFFF));
            t.setTextColor(on ? 0xFF04181B : 0xFFDDDDDD);
        };
        paint.run();
        t.setOnClickListener(x -> { set.set(!get.get()); paint.run(); });
        LinearLayout f = new LinearLayout(c); f.setPadding(dp(4), 0, dp(4), 0); f.addView(t, new LinearLayout.LayoutParams(-1, -2));
        return f;
    }

    /** Ayarın canlı küçük çizimi */
    class Preview extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Preview(Context x) { super(x); }
        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), d = getResources().getDisplayMetrics().density;
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF3A4A38, 0xFF5B5A50});
            g.setCornerRadius(16 * d); g.setBounds(0, 0, (int) w, (int) h); g.draw(cv);
            float gap = Math.min(w * 0.8f / Math.max(1, n - 1), 60 * d);
            float x0 = w / 2 - gap * (n - 1) / 2, yb = h - 26 * d, yt = 18 * d;
            for (int i = 0; i < n; i++) {
                float xb = x0 + i * gap, xt = w / 2 + (xb - w / 2) * 0.55f;
                p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeWidth(8 * d); p.setColor(0x99000000); cv.drawLine(xb, yb, xt, yt + 8 * d, p);
                p.setStrokeWidth(5 * d); p.setColor(Color.WHITE); cv.drawLine(xb, yb, xt, yt + 8 * d, p);
                p.setStyle(Paint.Style.FILL); Path a = new Path();
                a.moveTo(xt, yt - 4 * d); a.lineTo(xt - 7 * d, yt + 10 * d); a.lineTo(xt + 7 * d, yt + 10 * d); a.close(); cv.drawPath(a, p);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3 * d); p.setColor(i == 0 ? Ui.GOLD : Color.WHITE);
                cv.drawOval(xb - 11 * d, yb - 6 * d, xb + 11 * d, yb + 6 * d, p);
            }
            p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE); p.setTextSize(12 * d); p.setFakeBoldText(true);
            p.setTextAlign(Paint.Align.CENTER); p.setShadowLayer(3, 0, 0, Color.BLACK);
            cv.drawText(String.format(TR, "%d hat · %d cm arayla · %.0f m · alan %.1f × %.0f m", n, Math.round(sp * 100), len, n * sp, len), w / 2, h - 6 * d, p);
            p.setShadowLayer(0, 0, 0, 0);
        }
    }
}
