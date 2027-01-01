package com.btteknoloji.tarama;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;

import java.util.Locale;

/** Tarama sonu analiz ekranı: Harita, 2D, 3D, Derinlik Analizi, hat profili. */
public class AnalysisPanel extends FrameLayout {
    public interface Listener { void onBack(); void onNew(); void onShowCamera(); void onSave(); }

    final Context ctx; final Listener lis;
    ScanData d; Bitmap snapshot;
    float gain = 1f, h2d = 0f, h3d = .6f, shape = 0f;
    boolean points = true; TextView pointBtn;            // 2D: yayılım yerine net hedef noktaları
    // seçili bölüm (ses kırpma gibi): hat boyunun 0..1 arası; selH yalnız bu bölümün 3D şeklini değiştirir
    float selA = 0f, selB = 1f, selL = 0f, selR = 1f;   // selL..selR: enine (soldan 0..1)
    TextView selTxt;   // selD: seçili bölümün kendi derinliği (-1 = genelle aynı)
    boolean hasSel() { return selA > 0.001f || selB < 0.999f || selL > 0.001f || selR < 0.999f; }
    boolean inSel(float across, float along) { return across >= selL && across <= selR && along >= selA && along <= selB; }
    LinearLayout rowSel; RangeBar range; int tab = 1, selLane = 0;

    TextView info, peakTxt, shapeTxt, laneSel, measured;
    TextView[] tabs = new TextView[4];
    ImageView snapImg; FrameLayout snapBox;
    Map2DView map2d; Map3DView map3d; ProfileView profile;
    LinearLayout row3d, rowShape;
    TextView v3d, vGain, vShape;

    static String f(String fmt, Object... a) { return String.format(new Locale("tr", "TR"), fmt, a); }

    public AnalysisPanel(Context c, Listener l) {
        super(c); ctx = c; lis = l;
        setBackgroundColor(Ui.PANEL); setClickable(true);
        ScrollView sv = new ScrollView(c);
        LinearLayout v = new LinearLayout(c); v.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16); v.setPadding(pad, dp(36), pad, dp(24));
        sv.addView(v); addView(sv, new LayoutParams(-1, -1));

        // başlık
        LinearLayout head = new LinearLayout(c); head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = Ui.text(c, "‹", 40, Color.WHITE, false); back.setPadding(dp(8), 0, dp(16), dp(4));
        TextView title = Ui.text(c, "Analiz", 26, Color.WHITE, true); title.setGravity(Gravity.CENTER);
        TextView save = Ui.text(c, "Kaydet", 18, Ui.GOLD, true); save.setPadding(dp(12), dp(8), dp(4), dp(8));
        head.addView(back); head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f)); head.addView(save);
        v.addView(head);
        back.setOnClickListener(x -> lis.onBack());
        save.setOnClickListener(x -> lis.onSave());

        // sekmeler
        LinearLayout tr = new LinearLayout(c); tr.setGravity(Gravity.CENTER); tr.setPadding(0, dp(10), 0, dp(10));
        String[] names = {"Harita", "2D", "3D", "Derinlik Analizi"};
        for (int i = 0; i < 4; i++) {
            final int k = i;
            TextView t = Ui.pillText(c, names[i], 0xFF0D2A2E, Color.WHITE, Ui.GOLD);
            t.setTextSize(i == 3 ? 14 : 16); t.setPadding(dp(i == 3 ? 12 : 16), dp(9), dp(i == 3 ? 12 : 16), dp(9));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.setMargins(dp(3), 0, dp(3), 0);
            tr.addView(t, lp); tabs[i] = t;
            t.setOnClickListener(x -> setTab(k));
        }
        v.addView(tr);
        info = Ui.text(c, "", 18, Color.WHITE, true); info.setGravity(Gravity.CENTER);
        v.addView(info);
        v.addView(new ModeRow(c, () -> { if (d != null) { d.build(); selLane = d.peakLane; redraw(); } }));

        // içerik
        FrameLayout content = new FrameLayout(c);
        content.setBackground(card());
        int ch = (int) (getResources().getDisplayMetrics().heightPixels * 0.68f);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, ch); clp.setMargins(0, dp(10), 0, dp(10));
        v.addView(content, clp);
        snapBox = new FrameLayout(c);
        snapImg = new ImageView(c); snapImg.setScaleType(ImageView.ScaleType.FIT_CENTER);
        snapBox.addView(snapImg, new LayoutParams(-1, -1));
        TextView camBtn = Ui.pillText(c, "Kamerada göster", 0xE0081A1E, Ui.GOLD, Ui.GOLD);
        LayoutParams cbl = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL); cbl.bottomMargin = dp(12);
        snapBox.addView(camBtn, cbl);
        camBtn.setOnClickListener(x -> lis.onShowCamera());
        map2d = new Map2DView(c); map3d = new Map3DView(c); 
        content.addView(snapBox, new LayoutParams(-1, -1));
        content.addView(map2d, new LayoutParams(-1, -1));
        content.addView(map3d, new LayoutParams(-1, -1));

        pointBtn = Ui.pillText(c, "", 0xFF0D2A2E, Color.WHITE, Ui.GOLD);
        LinearLayout.LayoutParams pbl = new LinearLayout.LayoutParams(-2, -2); pbl.gravity = Gravity.CENTER_HORIZONTAL; pbl.bottomMargin = dp(6);
        v.addView(pointBtn, pbl);
        pointBtn.setOnClickListener(x -> { points = !points; refresh(); });

        // kaydırıcılar
        v3d = Ui.text(c, "", 16, Color.WHITE, true); vGain = Ui.text(c, "", 16, Color.WHITE, true); vShape = Ui.text(c, "", 16, Color.WHITE, true);
        row3d = slider("Derinlik (2D ve 3D)", 100, 20, v3d, p -> { if (tab == 2) h3d = p / 100f; else h2d = p / 100f; refresh(); });
        v.addView(row3d);
        selTxt = Ui.pillText(c, "", 0xFF0D2A2E, Color.WHITE, Ui.GOLD); selTxt.setTextSize(14); selTxt.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sll = new LinearLayout.LayoutParams(-2, -2); sll.gravity = Gravity.CENTER_HORIZONTAL; sll.bottomMargin = dp(6);
        v.addView(selTxt, sll);
        selTxt.setOnClickListener(x -> { selA = selL = 0; selB = selR = 1; refresh(); });
        rowSel = new LinearLayout(c); rowSel.setGravity(Gravity.CENTER_VERTICAL);
        TextView sl = Ui.text(c, "Şekil alanı", 17, Color.WHITE, true); sl.setMinWidth(dp(120));
        range = new RangeBar(c); rowSel.addView(sl); rowSel.addView(range, new LinearLayout.LayoutParams(0, dp(48), 1f));
        v.addView(rowSel);
        v.addView(slider("Sinyal", 40, 0, vGain, p -> { gain = 1 + p / 10f; refresh(); }));
        rowShape = slider("Şekil", 100, 0, vShape, p -> { shape = p / 100f; refresh(); });
        v.addView(rowShape);
        peakTxt = Ui.text(c, "", 15, Color.WHITE, true); peakTxt.setGravity(Gravity.END);
        shapeTxt = Ui.text(c, "", 14, 0xFFCCCCCC, false); shapeTxt.setGravity(Gravity.END);
        v.addView(peakTxt); v.addView(shapeTxt);

        // hat profili
        LinearLayout pc = new LinearLayout(c); pc.setOrientation(LinearLayout.VERTICAL); pc.setBackground(card());
        pc.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout ph = new LinearLayout(c); ph.setGravity(Gravity.CENTER_VERTICAL);
        ph.addView(Ui.text(c, "Hat profili", 18, Color.WHITE, true), new LinearLayout.LayoutParams(0, -2, 1f));
        laneSel = Ui.text(c, "Hat 1 ▾", 18, Color.WHITE, true); laneSel.setPadding(dp(10), dp(6), dp(4), dp(6));
        ph.addView(laneSel); pc.addView(ph);
        profile = new ProfileView(c); pc.addView(profile, new LinearLayout.LayoutParams(-1, dp(150)));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2); plp.setMargins(0, dp(12), 0, dp(12));
        v.addView(pc, plp);
        laneSel.setOnClickListener(x -> {
            if (d == null) return;
            PopupMenu pm = new PopupMenu(c, laneSel);
            for (int i = 0; i < d.nLanes; i++) pm.getMenu().add(0, i, i, "Hat " + (i + 1));
            pm.setOnMenuItemClickListener(it -> { selLane = it.getItemId(); refresh(); return true; });
            pm.show();
        });

        // alt satır
        LinearLayout bot = new LinearLayout(c); bot.setGravity(Gravity.CENTER_VERTICAL);
        measured = Ui.text(c, "", 15, Color.WHITE, true);
        bot.addView(measured, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout nb = new LinearLayout(c); nb.setOrientation(LinearLayout.VERTICAL); nb.setGravity(Gravity.CENTER_HORIZONTAL);
        Ui.RoundButton again = new Ui.RoundButton(c, Ui.RoundButton.REFRESH, 54);
        nb.addView(again); nb.addView(Ui.text(c, "Yeni tarama", 13, Color.WHITE, true));
        bot.addView(nb);
        v.addView(bot);
        again.setOnClickListener(x -> lis.onNew());
    }

    interface IntCb { void on(int p); }
    LinearLayout slider(String label, int max, int val, TextView vt, IntCb cb) {
        LinearLayout r = new LinearLayout(ctx); r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding(0, dp(6), 0, dp(6));
        TextView l = Ui.text(ctx, label, 17, Color.WHITE, true); l.setMinWidth(dp(120));
        SeekBar s = Ui.seek(ctx, max, val);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int p, boolean u) { cb.on(p); }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        vt.setMinWidth(dp(56)); vt.setGravity(Gravity.END);
        r.addView(l); r.addView(s, new LinearLayout.LayoutParams(0, -2, 1f)); r.addView(vt);
        return r;
    }

    GradientDrawable card() {
        GradientDrawable g = new GradientDrawable(); g.setColor(0xFF0A1C20); g.setCornerRadius(dp(18)); g.setStroke(dp(1), 0xFF2E6660); return g;
    }
    int dp(float x) { return Ui.dp(ctx, x); }

    public void setData(ScanData data, Bitmap snap) {
        if (data.grid != null) data.build();          // seçili moda göre
        d = data; snapshot = snap; selLane = d.peakLane; gain = 1f; shape = 0f; h2d = 0f; h3d = .6f;
        selA = 0; selB = 1; selL = 0; selR = 1;
        map2d.cache = null; map2d.zoom = 1; map2d.panX = map2d.panY = 0; map3d.zoom = 1;
        setTab(snap != null ? 0 : 1);
    }
    /** Hassasiyet değişince renkler ve bulunanlar yeniden hesaplanır */
    public void redraw() { if (d != null) { map2d.cache = null; setTab(tab); map2d.invalidate(); map3d.invalidate(); } }
    public void setSnapshot(Bitmap b) { snapshot = b; snapImg.setImageBitmap(b); setTab(0); }

    void setTab(int t) {
        tab = t;
        for (int i = 0; i < 4; i++) {
            boolean on = i == t;
            tabs[i].setBackground(Ui.pill(ctx, on ? Ui.GOLD : 0xFF0D2A2E, Ui.GOLD));
            tabs[i].setTextColor(on ? 0xFF04181B : (i == 3 ? 0xFFB8FFF2 : Color.WHITE));
        }
        snapBox.setVisibility(t == 0 ? VISIBLE : GONE);
        map2d.setVisibility(t == 1 ? VISIBLE : GONE);
        map3d.setVisibility(t == 2 || t == 3 ? VISIBLE : GONE);
        pointBtn.setVisibility(t == 1 ? VISIBLE : GONE);
        row3d.setVisibility(t == 1 || t == 2 ? VISIBLE : GONE);
        selTxt.setVisibility(t == 1 || t == 2 ? VISIBLE : GONE); rowSel.setVisibility(t == 1 || t == 2 ? VISIBLE : GONE);
        if (t == 0) snapImg.setImageBitmap(snapshot);
        refresh();
    }

    void refresh() {
        if (d == null) return;
        pointBtn.setText(points ? "Görünüm: Nokta" : "Görünüm: Yayılım");
        selLabel();
        v3d.setText(f("%d%%", Math.round((tab == 2 ? h3d : h2d) * 100)));
        ((SeekBar) row3d.getChildAt(1)).setProgress(Math.round((tab == 2 ? h3d : h2d) * 100));
        ((TextView) row3d.getChildAt(0)).setText(tab == 2 ? "3D yüksekliği" : "Çukur derinliği");
        range.invalidate();
        vGain.setText(f("%.1f×", gain).replace(",0×", "×"));
        vShape.setText(shape <= 0 ? "Kapalı" : f("%d%%", Math.round(shape * 100)));
        info.setText(f("%.2f × %.2f m · %d ölçüm", d.length, d.width(), d.count));
        float pk = d.peak();
        peakTxt.setText(ScanData.mode != 0 && Math.abs(pk) < 0.05f ? (ScanData.mode == 1 ? "Boşluk sinyali yok" : "Metal sinyali yok")
                : f("En güçlü %s sinyal · %+.1f µT", pk < 0 ? "mavi" : "kırmızı", pk));
        laneSel.setText("Hat " + (selLane + 1) + " ▾");
        measured.setText(f("Ölçülen · %+.1f µT / %+.1f µT", d.vmin, d.vmax));
        map2d.cache = null; map2d.invalidate(); map3d.invalidate(); profile.invalidate();
        map2d.computeShape();
        shapeTxt.setText(shape <= 0 ? "" : (map2d.shapeArea < 0.0001f ? "Şekil boş" :
                f("Güçlü sinyal yeri: en ≈ %d cm, boy ≈ %d cm", Math.round(map2d.shapeW * 100), Math.round(map2d.shapeL * 100)) + (map2d.edge ? "\nŞekil ölçüm kenarına ulaşıyor" : "")));
    }

    void selLabel() {
        selTxt.setText(!hasSel() ? "Seçim: haritada kenarlardan tutup çekin"
                : f("Seçim %.2f–%.2f m · en %d cm  ✕ kaldır", selA * d.length, selB * d.length, Math.round((selR - selL) * d.width() * 100)));
    }

    boolean inShape(float v) {
        if (shape <= 0) return false;
        float pk = d.peak(), thr = d.maxAbs() * (0.3f + 0.4f * shape);
        return v * Math.signum(pk) >= thr && Math.abs(v) > 0.01f;
    }

    /** Bir noktadaki anomali için kaba derinlik: {en az, en çok} metre; sinyal zayıf ya da kenardaysa null */
    float[] depthAt(int lane, int r0) {
        float[] g = d.grid[lane];
        float[] sorted = g.clone(); java.util.Arrays.sort(sorted);
        float floor = sorted[sorted.length / 2];          // hattın kendi zemin seviyesi (kalibrasyon kayması elenir)
        float P = g[r0], sg = Math.signum(P), half = floor + (P - floor) / 2;
        if ((P - floor) * sg <= 0) return null;
        float xl = -1, xr = -1;
        for (int r = r0; r > 0; r--) if ((g[r - 1] - half) * sg <= 0) { float t = (g[r] - half) / (g[r] - g[r - 1]); xl = (r - t) * ScanData.BIN; break; }
        for (int r = r0; r < g.length - 1; r++) if ((g[r + 1] - half) * sg <= 0) { float t = (g[r] - half) / (g[r] - g[r + 1]); xr = (r + t) * ScanData.BIN; break; }
        if (xl < 0 || xr < 0) return null;
        float x2 = (xr - xl) / 2, h = d.phoneHeight();
        return new float[]{Math.max(0, 1.3f * x2 - h), Math.max(0, 2.2f * x2 - h)};
    }

    /** Yakındaki bütün ölçümlere nokta dipol uydurarak derinlik; güvenilir değilse null */
    float[] dipoleDepth(int lane, int r0) {
        float h = d.phoneHeight();
        if (Math.abs(h - 0.9f) < 1e-4f) return null;          // eski kayıtlarda yükseklik gerçek değil
        String key = System.identityHashCode(d) + ":" + d.count + ":" + ScanData.clean + ":" + lane + ":" + r0;
        if (fitCache.containsKey(key)) return fitCache.get(key);
        float x0 = d.side * lane * d.spacing, y0 = r0 * ScanData.BIN;
        java.util.List<float[]> near = new java.util.ArrayList<>();
        int lanes = 0;
        for (int l = 0; l < d.nLanes; l++) {
            int before = near.size();
            for (float[] p : d.pts[l]) if (Math.hypot(p[2] - x0, p[0] - y0) <= 1.0) near.add(new float[]{p[2], p[0], p[1] - (d.offset == null ? 0 : d.offset[l])});
            if (near.size() - before >= 5) lanes++;
        }
        int skip = near.size() / 250 + 1;                    // telefonda hızlı kalsın
        java.util.List<float[]> use = new java.util.ArrayList<>();
        for (int i = 0; i < near.size(); i += skip) use.add(near.get(i));
        DipoleFit.Result r = lanes >= 2 ? DipoleFit.fit(use, h, x0, y0) : null;
        float[] out = r == null ? null : new float[]{(float) r.min, (float) r.max, (float) r.x, (float) r.y, (float) r.depth};
        fitCache.put(key, out);
        return out;
    }
    private final java.util.HashMap<String, float[]> fitCache = new java.util.HashMap<>();

    /** En güçlü en fazla 4 ayrı anomali: {hat, satır, değer, en az, en çok} (derinlik bilinmiyorsa son ikisi -1) */
    java.util.List<float[]> anomalies() {
        float min = ScanData.scale(Math.max(2.5f, d.noise * 4), d.noise);
        java.util.List<float[]> all = new java.util.ArrayList<>(), out = new java.util.ArrayList<>();
        for (int l = 0; l < d.nLanes; l++) {
            if (!d.hasLane(l)) continue;
            float[] g = d.grid[l];
            for (int r = 1; r < g.length - 1; r++) {
                float v = g[r], a = Math.abs(v), sg = Math.signum(v);
                if (a >= min && a >= g[r - 1] * sg && a > g[r + 1] * sg) all.add(new float[]{l, r, v, -1, -1, 0, 0, 0, 0, -1}); // sağa, ileri (m), yer uydurmadan mı, yan iz mi
            }
        }
        java.util.Collections.sort(all, (a, b) -> Float.compare(Math.abs(b[2]), Math.abs(a[2])));
        for (float[] q : all) {
            boolean same = false;          // aynı cismin komşu hattaki ya da yakındaki tepesi
            for (float[] o : out) if (o[2] * q[2] > 0 && Math.abs(o[0] - q[0]) * d.spacing <= 0.55f && Math.abs(o[1] - q[1]) * ScanData.BIN < 0.6f) same = true;
            if (same) continue;
            float[] z = dipoleDepth((int) q[0], (int) q[1]);      // önce bütün noktalara uydurma
            if (z == null) z = depthAt((int) q[0], (int) q[1]);  // olmazsa genişlikten
            if (z != null) { q[3] = z[0]; q[4] = z[1]; q[9] = z.length > 4 ? z[4] : (z[0] + z[1]) / 2; }
            float[] at = z != null && z.length > 2 ? new float[]{z[2], z[3]} : d.peakPos((int) q[0], (int) q[1]);
            q[5] = at[0]; q[6] = at[1]; q[7] = z != null && z.length > 2 ? 1 : 0;
            // güçlü bir cismin yanındaki zayıf ters işaretli tepe çoğunlukla aynı cismin öbür kutbudur
            for (float[] o : out)
                if (o[2] * q[2] < 0 && Math.abs(q[2]) < 0.5f * Math.abs(o[2]) && Math.hypot(q[5] - o[5], q[6] - o[6]) < 0.9) q[8] = 1;
            out.add(q);
            if (out.size() == 4) break;
        }
        return out;
    }

    /** Hattın sağa doğru konumunu (m) haritanın 0..1 enine çevirir */
    float fracX(float right) { return ((d.side > 0 ? 0 : d.nLanes - 1) + right / d.spacing + .5f) / d.nLanes; }

    /** Rengi canlandırır: tam doygunluk ve parlaklık */
    static int vivid(int color) {
        float[] hsv = new float[3]; Color.colorToHSV(color, hsv);
        hsv[1] = Math.min(1f, hsv[1] * 1.35f); hsv[2] = Math.min(1f, hsv[2] * 1.15f);
        return Color.HSVToColor(hsv);
    }

    // ===================================================== 2D
    class Map2DView extends View {
        Bitmap cache; float shapeArea, shapeW, shapeL; boolean edge, handles = true;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), bp = new Paint(Paint.FILTER_BITMAP_FLAG);
        float zoom = 1f, panX, panY, lx, ly;
        float mx, my, mw, mh;          // haritanın ekrandaki yeri (büyütmeden önceki)
        int grab; float gx, gy;        // tutulan kenarlar (1 sol, 2 sağ, 4 üst, 8 alt; 16 bütün kutu)
        final ScaleGestureDetector pinch; final GestureDetector taps;
        Map2DView(Context c) {
            super(c);
            pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector g) { zoom = Math.max(0.5f, Math.min(5f, zoom * g.getScaleFactor())); invalidate(); return true; }
            });
            taps = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDoubleTap(MotionEvent e) { zoom = 1; panX = panY = 0; invalidate(); return true; }
            });
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            pinch.onTouchEvent(e); taps.onTouchEvent(e);
            if (crop(e)) return true;
            // büyütülmüşken ya da iki parmakta sayfa kaymasın
            getParent().requestDisallowInterceptTouchEvent(zoom > 1.01f || e.getPointerCount() > 1);
            if (e.getActionMasked() == MotionEvent.ACTION_MOVE && e.getPointerCount() == 1 && !pinch.isInProgress() && zoom > 1.01f) {
                panX += e.getX() - lx; panY += e.getY() - ly; invalidate();
            }
            int keep = e.getActionMasked() == MotionEvent.ACTION_POINTER_UP && e.getActionIndex() == 0 ? 1 : 0;
            lx = e.getX(keep); ly = e.getY(keep);
            return true;
        }

        /** Resim kırpar gibi: kenardan ya da köşeden tutup çek; kutunun içinden tutunca kutu kayar */
        boolean crop(MotionEvent e) {
            int a = e.getActionMasked();
            if (e.getPointerCount() > 1) { grab = 0; return false; }
            if (mw <= 0 || mh <= 0) return false;
            // parmağın haritadaki yeri: enine soldan 0..1, boyuna başlangıçtan 0..1
            float sx = (e.getX() - panX - getWidth() / 2f) / zoom + getWidth() / 2f;
            float sy = (e.getY() - panY - getHeight() / 2f) / zoom + getHeight() / 2f;
            float u = (sx - mx) / mw, v = 1 - (sy - my) / mh;
            if (a == MotionEvent.ACTION_DOWN) {
                grab = 0;
                float tx = dp(26) / (zoom * mw), ty = dp(26) / (zoom * mh);
                boolean inX = u > selL - tx && u < selR + tx, inY = v > selA - ty && v < selB + ty;
                if (inY && Math.abs(u - selL) < tx && Math.abs(u - selL) <= Math.abs(u - selR)) grab |= 1;
                else if (inY && Math.abs(u - selR) < tx) grab |= 2;
                if (inX && Math.abs(v - selB) < ty && Math.abs(v - selB) <= Math.abs(v - selA)) grab |= 4;
                else if (inX && Math.abs(v - selA) < ty) grab |= 8;
                if (grab == 0 && hasSel() && u > selL && u < selR && v > selA && v < selB) grab = 16;
                gx = u; gy = v;
                if (grab != 0) getParent().requestDisallowInterceptTouchEvent(true);
                return grab != 0;
            }
            if (grab == 0) return false;
            if (a == MotionEvent.ACTION_MOVE) {
                u = Math.max(0, Math.min(1, u)); v = Math.max(0, Math.min(1, v));
                if (grab == 16) {
                    float du = Math.max(-selL, Math.min(1 - selR, u - gx)), dv = Math.max(-selA, Math.min(1 - selB, v - gy));
                    selL += du; selR += du; selA += dv; selB += dv; gx = u; gy = v;
                } else {
                    float minU = Math.min(1, 0.1f / d.width()), minV = Math.min(1, 0.1f / d.length);   // en küçük 10 cm
                    if ((grab & 1) != 0) selL = Math.max(0, Math.min(u, selR - minU));
                    if ((grab & 2) != 0) selR = Math.min(1, Math.max(u, selL + minU));
                    if ((grab & 4) != 0) selB = Math.min(1, Math.max(v, selA + minV));
                    if ((grab & 8) != 0) selA = Math.max(0, Math.min(v, selB - minV));
                }
                selLabel(); invalidate();                  // sürüklerken hafif: resim parmak kalkınca yenilenir
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) { grab = 0; refresh(); }
            return true;
        }

        void computeShape() {
            shapeArea = 0; edge = false;
            if (d == null || shape <= 0) return;
            int bw = d.nLanes * 8, bh = Math.min(d.rows, 300);
            int in = 0, x1 = bw, x2 = -1, y1 = bh, y2 = -1;
            for (int y = 0; y < bh; y++) for (int x = 0; x < bw; x++) {
                float v = d.at((x + .5f) / bw * d.nLanes - .5f, (y + .5f) / bh * (d.rows - 1));
                if (inShape(v) && inSel((x + .5f) / bw, (y + .5f) / bh)) { in++; x1 = Math.min(x1, x); x2 = Math.max(x2, x); y1 = Math.min(y1, y); y2 = Math.max(y2, y); if (x == 0 || y == 0 || x == bw - 1 || y == bh - 1) edge = true; }
            }
            shapeArea = in * (d.width() / bw) * (d.length / bh);
            shapeW = in == 0 ? 0 : (x2 - x1 + 1) * (d.width() / bw); shapeL = in == 0 ? 0 : (y2 - y1 + 1) * (d.length / bh);
        }

        /** 2D'de çukur: harita yerinde kalır; eksi (mavi) yer aşağı çöker, artı yer kalkar. Seçim varsa yalnız orada. */
        float dent(float u, float along, float top) {
            if (hasSel() && !inSel(u, along)) return 0;
            float t = Math.max(-1, Math.min(1, d.atSoft(u * d.nLanes - .5f, along * (d.rows - 1)) / top * gain));
            return Math.signum(t) * Math.max(0, Math.abs(t) - .12f) / .88f;
        }
        Bitmap sink(Bitmap flat, int[] px, int bw, int bh, float top) {
            Bitmap out = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            c.drawBitmap(flat, 0, 0, null); c.drawColor(0xA0000000);   // yalnız çöken yerin arkasında görünür: çukurun duvarı
            int nx = 48, ny = 150;
            float amp = h2d * (1 + shape) * bw * .3f;
            float[][] z = new float[nx + 1][ny + 1];
            for (int i = 0; i <= nx; i++) for (int j = 0; j <= ny; j++) z[i][j] = dent(i / (float) nx, 1 - j / (float) ny, top);
            Paint q = new Paint(); Path path = new Path();
            for (int j = 0; j < ny; j++) for (int i = 0; i < nx; i++) {      // üstten alta: yakındaki uzaktakini örter
                float x0 = bw * i / (float) nx, x1 = bw * (i + 1) / (float) nx, y0 = bh * j / (float) ny, y1 = bh * (j + 1) / (float) ny;
                int col = px[Math.min(bh - 1, (int) ((y0 + y1) / 2)) * bw + Math.min(bw - 1, (int) ((x0 + x1) / 2))];
                // ışık sol üstten: çukurun duvarları gölgeli / aydınlık; dibe indikçe koyulaşır
                float lit = Math.max(-1, Math.min(1, ((z[i + 1][j] - z[i][j]) * 1.6f + (z[i][j + 1] - z[i][j]) * 4f) * 3 * h2d));
                col = lit < 0 ? ScanData.mix(col, 0xFF000000, -lit * .6f) : ScanData.mix(col, 0xFFFFFFFF, lit * .5f);
                float deepC = Math.max(0, -(z[i][j] + z[i + 1][j + 1]) / 2);
                col = ScanData.mix(col, 0xFF000000, deepC * .35f * h2d);
                path.reset();
                path.moveTo(x0 + z[i][j] * amp * .5f, y0 - z[i][j] * amp);
                path.lineTo(x1 + z[i + 1][j] * amp * .5f + .7f, y0 - z[i + 1][j] * amp);
                path.lineTo(x1 + z[i + 1][j + 1] * amp * .5f + .7f, y1 - z[i + 1][j + 1] * amp + .7f);
                path.lineTo(x0 + z[i][j + 1] * amp * .5f, y1 - z[i][j + 1] * amp + .7f);
                path.close(); q.setColor(col); c.drawPath(path, q);
            }
            // enine ince çizgiler (20 cm) ve hat çizgileri yüzeyle birlikte eğilir: çukur buradan belli olur
            q.setStyle(Paint.Style.STROKE); q.setStrokeWidth(1.5f); q.setColor(0x70FFFFFF); q.setAntiAlias(true);
            for (float m = .2f; m < d.length; m += .2f) {
                float along = m / d.length; path.reset();
                for (int i = 0; i <= nx; i++) {
                    float v = dent(i / (float) nx, along, top), x = bw * i / (float) nx + v * amp * .5f, y = bh * (1 - along) - v * amp;
                    if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
                }
                c.drawPath(path, q);
            }
            q.setStyle(Paint.Style.STROKE); q.setStrokeWidth(2.5f); q.setColor(0xCCFFFFFF); q.setAntiAlias(true);
            for (int k = 1; k < d.nLanes; k++) {
                float u = k / (float) d.nLanes; path.reset();
                for (int j = 0; j <= ny; j++) {
                    float v = dent(u, 1 - j / (float) ny, top), x = bw * u + v * amp * .5f, y = bh * j / (float) ny - v * amp;
                    if (j == 0) path.moveTo(x, y); else path.lineTo(x, y);
                }
                c.drawPath(path, q);
            }
            return out;
        }

        Bitmap build() {
            int bw = Math.min(480, d.nLanes * 80), bh = 900;                  // yüksek çözünürlük: piksel görünmez
            float top = 1f;                                  // seçili yerin en güçlü değeri: renk ve çukur ona göre
            for (int y = 0; y <= 100; y++) for (int x = 0; x <= 40; x++)
                if (!hasSel() || inSel(x / 40f, y / 100f)) top = Math.max(top, Math.abs(d.atSoft(x / 40f * d.nLanes - .5f, y / 100f * (d.rows - 1))));
            float R1 = d.range(1f), Rs = hasSel() ? Math.max(3f, top) / gain : d.range(gain);
            int[] px = new int[bw * bh]; boolean[] m = new boolean[bw * bh];
            for (int y = 0; y < bh; y++) for (int x = 0; x < bw; x++) {
                float v = d.atSoft((x + .5f) / bw * d.nLanes - .5f, (1 - (y + .5f) / bh) * (d.rows - 1));
                float R = hasSel() && !inSel((x + .5f) / bw, 1 - (y + .5f) / bh) ? R1 : Rs;
                px[y * bw + x] = vivid(ScanData.color(v, R)); m[y * bw + x] = inShape(v) && inSel((x + .5f) / bw, 1 - (y + .5f) / bh);
            }
            if (shape > 0) for (int y = 0; y < bh; y++) for (int x = 0; x < bw; x++) {
                int i = y * bw + x; if (!m[i]) continue;
                boolean border = x == 0 || y == 0 || x == bw - 1 || y == bh - 1 || !m[i - 1] || !m[i + 1] || !m[i - bw] || !m[i + bw];
                if (border) px[i] = Color.WHITE;
            }
            Bitmap flat = Bitmap.createBitmap(px, bw, bh, Bitmap.Config.ARGB_8888);
            return h2d > 0 ? sink(flat, px, bw, bh, top) : flat;
        }

        /** Yayılımı karartır; her cismi tahmin edilen yerinde artı işaretli tek nokta olarak gösterir */
        void drawPoints(Canvas c, float x0, float y0, float rw, float rh) {
            p.setStyle(Paint.Style.FILL);
            int no = 0, shown = 0;
            for (float[] q : anomalies()) {
                no++;
                if (q[8] > 0) continue;                       // yan iz: ayrı cisim gibi noktalanmaz
                shown++;
                float x = x0 + rw * Math.max(0, Math.min(1, fracX(q[5]))), y = y0 + rh * (1 - Math.max(0, Math.min(1, q[6] / d.length)));
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1.5f)); p.setColor(Color.WHITE);
                c.drawLine(x - dp(18), y, x + dp(18), y, p); c.drawLine(x, y - dp(18), x, y + dp(18), p);
                p.setStyle(Paint.Style.FILL); p.setColor(vivid(q[2] > 0 ? 0xFFFF3B28 : 0xFF2A7BFF)); c.drawCircle(x, y, dp(7), p);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2)); p.setColor(Color.WHITE); c.drawCircle(x, y, dp(7), p);
                p.setStyle(Paint.Style.FILL); p.setTextSize(dp(12)); p.setTextAlign(Paint.Align.CENTER); p.setShadowLayer(dp(3), 0, 0, Color.BLACK);
                String t = q[3] >= 0 ? f("%d · ≈ %d cm derin", no, Math.round(q[9] * 100)) : f("%d · derinlik ?", no);
                t += q[7] > 0 ? "" : " (kaba)";
                float half = p.measureText(t) / 2;
                c.drawText(t, Math.max(half + dp(2), Math.min(getWidth() - half - dp(2), x)), y + dp(32), p);
                p.clearShadowLayer();
            }
            if (shown == 0) {
                p.setColor(Color.WHITE); p.setTextSize(dp(13)); p.setTextAlign(Paint.Align.CENTER);
                c.drawText("Noktalanacak belirgin sinyal yok", x0 + rw / 2, y0 + rh / 2, p);
            }
        }

        @Override protected void onDraw(Canvas c) {
            if (d == null) return;
            c.save(); c.translate(panX, panY); c.scale(zoom, zoom, getWidth() / 2f, getHeight() / 2f);
            render(c, getWidth(), getHeight()); c.restore();
        }

        void render(Canvas c, float w, float h) {
            if (cache == null) cache = build();
            float W = d.width(), L = d.length, pad = dp(28);
            // uzun ince alanlarda da kartı doldur: en ve boy ayrı ölçeklenir (yazılı ölçüler gerçektir)
            float rw = w - pad * 2 - dp(18), rh = h - pad * 2, x0 = (w - rw) / 2, y0 = (h - rh) / 2;
            p.setStyle(Paint.Style.FILL); p.setColor(0x5528D846);
            p.setMaskFilter(null);
            RectF r = new RectF(x0, y0, x0 + rw, y0 + rh);
            c.drawBitmap(cache, null, r, bp);
            if (points) drawPoints(c, x0, y0, rw, rh);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1.2f)); p.setColor(0xDDFFFFFF);
            c.drawRect(r, p);
            if (h2d <= 0) for (int k = 1; k < d.nLanes; k++) { float x = x0 + rw * k / d.nLanes; c.drawLine(x, y0, x, y0 + rh, p); }
            p.setStyle(Paint.Style.FILL); p.setColor(0xFFBBBBBB); p.setTextSize(dp(11));
            p.setTextAlign(Paint.Align.LEFT);
            c.drawText(f("%.2f m", L), x0 + rw + dp(4), y0 + dp(10), p);
            c.drawText("0", x0 + rw + dp(4), y0 + rh, p);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText(f("▲ başlangıç · en %.2f m · iki parmakla büyüt", W), x0 + rw / 2, y0 + rh + dp(16), p);
            if (handles) {
                mx = x0; my = y0; mw = rw; mh = rh;
                float l = x0 + rw * selL, r2 = x0 + rw * selR, t = y0 + rh * (1 - selB), b = y0 + rh * (1 - selA);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2)); p.setColor(Ui.GOLD); c.drawRect(l, t, r2, b, p);
                p.setStrokeWidth(dp(7)); p.setStrokeCap(Paint.Cap.ROUND);       // tutamaklar
                float cx = (l + r2) / 2, cy = (t + b) / 2, k = dp(16);
                c.drawLine(cx - k, t, cx + k, t, p); c.drawLine(cx - k, b, cx + k, b, p);
                c.drawLine(l, cy - k, l, cy + k, p); c.drawLine(r2, cy - k, r2, cy + k, p);
                p.setStrokeCap(Paint.Cap.BUTT);
            }
        }
    }

    /** Şekil alanı: iki tutamaklı çubuk (baştan sona), haritadaki sarı çizgilerle aynı seçim */
    class RangeBar extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); int grab;
        RangeBar(Context c) { super(c); }
        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (d == null) return false;
            float pad = dp(14), u = Math.max(0, Math.min(1, (e.getX() - pad) / Math.max(1, getWidth() - 2 * pad)));
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                grab = Math.abs(u - selA) < Math.abs(u - selB) || (selA == selB && u < selA) ? 1 : 2;
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) { refresh(); return true; }
            float min = Math.min(1, 0.1f / d.length);
            if (grab == 1) selA = Math.max(0, Math.min(u, selB - min)); else selB = Math.min(1, Math.max(u, selA + min));
            selLabel(); invalidate(); map2d.invalidate(); map3d.invalidate();
            return true;
        }
        @Override protected void onDraw(Canvas c) {
            float pad = dp(14), w = getWidth() - 2 * pad, y = getHeight() / 2f;
            p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeWidth(dp(4));
            p.setColor(0xFF555F60); c.drawLine(pad, y, pad + w, y, p);
            p.setColor(Ui.GOLD); c.drawLine(pad + w * selA, y, pad + w * selB, y, p);
            c.drawCircle(pad + w * selA, y, dp(11), p); c.drawCircle(pad + w * selB, y, dp(11), p);
        }
    }

    // ===================================================== 3D
    class Map3DView extends View {
        float yaw = .35f, pitch = .95f, lx, ly, dx0, dy0;
        boolean under = false;                        // yer altı (tahmini derinlik) görünümü
        final RectF chip = new RectF();
        float zoom = 1f; boolean pinched; ScaleGestureDetector pinch;
        final Paint p = new Paint(), lp = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path = new Path();
        Map3DView(Context c) {
            super(c);
            pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector g) { zoom = Math.max(0.5f, Math.min(5f, zoom * g.getScaleFactor())); invalidate(); return true; }
            });
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            pinch.onTouchEvent(e);
            if (e.getPointerCount() > 1) { pinched = true; return true; }           // iki parmak: yalnız büyüt/küçült
            if (e.getAction() == MotionEvent.ACTION_DOWN) pinched = false;
            else if (pinched) return true;
            if (e.getAction() == MotionEvent.ACTION_UP && Math.hypot(e.getX() - dx0, e.getY() - dy0) < dp(10) && chip.contains(e.getX(), e.getY())) { under = !under; invalidate(); return true; }
            if (e.getAction() == MotionEvent.ACTION_DOWN) { dx0 = e.getX(); dy0 = e.getY(); lx = e.getX(); ly = e.getY(); getParent().requestDisallowInterceptTouchEvent(true); return true; }
            if (e.getAction() == MotionEvent.ACTION_MOVE) {
                yaw += (e.getX() - lx) * 0.01f; pitch = Math.max(0f, Math.min(1.45f, pitch + (e.getY() - ly) * 0.006f));
                lx = e.getX(); ly = e.getY(); invalidate();
            }
            return true;
        }

        /** Alan merkezine göre (x, y, z) noktasını ekrana yansıtır (yalnız yer altı görünümü) */
        float[] proj(float x, float y, float z, float sc) {
            float ca = (float) Math.cos(yaw), sa = (float) Math.sin(yaw), cb = (float) Math.cos(pitch), sb = (float) Math.sin(pitch);
            float x1 = x * ca - y * sa, y1 = x * sa + y * ca;
            return new float[]{getWidth() / 2f + x1 * sc, getHeight() * 0.36f - (y1 * cb + z * sb) * sc};
        }

        @Override protected void onDraw(Canvas c) {
            if (d == null) return;
            java.util.List<float[]> found = anomalies();
            boolean flat = tab == 3, ug = flat || under;      // Derinlik Analizi: düz ısı haritası + derinlikler
            float deepest = 0;
            for (float[] q : found) deepest = Math.max(deepest, q[4]);
            int per = Math.max(4, Math.min(12, 64 / d.nLanes)), C = d.nLanes * per, Rr = Math.min(Math.max(d.rows, 100), 130);
            float L = d.length, W = Math.max(d.width(), L * 0.75f), R = d.range(gain), M = Math.max(W, L);   // ince alan 3D'de genişletilir
            float[][] v = new float[C][Rr], X = new float[C][Rr], Y = new float[C][Rr], Z = new float[C][Rr];
            float ca = (float) Math.cos(yaw), sa = (float) Math.sin(yaw), cb = (float) Math.cos(pitch), sb = (float) Math.sin(pitch);
            float sc = Math.min(getWidth(), getHeight()) * 0.95f / M * zoom, cx = getWidth() / 2f, cy = getHeight() / 2f;
            // seçim + derinlik kaydırıcısı: seçili yerdeki güçlü bölge köşeli blok olur (mavi çöker, kırmızı yükselir)
            // seçim varsa yalnız seçili yer kabarır (sinyalin kendisi: eksi iner, artı kalkar), dışı dümdüz; "Şekil" abartır
            boolean sel = !flat && hasSel();
            float[][] H = new float[C][Rr];
            float R1 = d.range(1f), topV = 1f;              // topV: seçili yerin en güçlü değeri; yükseklik ona göre
            for (int i = 0; i < C; i++) for (int j = 0; j < Rr; j++) if (!sel || inSel((i + .5f) / C, j / (float) (Rr - 1)))
                topV = Math.max(topV, Math.abs(d.atSoft((i + .5f) / C * d.nLanes - .5f, j / (float) (Rr - 1) * (d.rows - 1))));
            for (int i = 0; i < C; i++) for (int j = 0; j < Rr; j++) {
                float val = d.atSoft((i + .5f) / C * d.nLanes - .5f, j / (float) (Rr - 1) * (d.rows - 1));
                v[i][j] = val;
                float x = (i + .5f) / C * W - W / 2, y = j / (float) (Rr - 1) * L - L / 2;
                float t = Math.max(-1, Math.min(1, val / topV * gain));
                float z = flat ? 0 : Math.signum(t) * Math.max(0, Math.abs(t) - .12f) / .88f * h3d * M * 0.3f;   // zayıf dalgalanma düz kalır
                float cyy = ug ? getHeight() * 0.36f : cy;
                float along = j / (float) (Rr - 1);
                if (!flat) {
                    if (sel && !inSel((i + .5f) / C, along)) z = 0;
                    else z *= 1 + 1.5f * shape;
                }
                H[i][j] = z;
                float x1 = x * ca - y * sa, y1 = x * sa + y * ca;
                X[i][j] = cx + x1 * sc; Y[i][j] = cyy - (y1 * cb + z * sb) * sc; Z[i][j] = y1 * sb - z * cb;
            }
            int nq = (C - 1) * (Rr - 1);
            // derinliğe göre sırala (uzak önce)
            Integer[] idx = new Integer[nq];
            final float[] dv = new float[nq];
            int k = 0;
            for (int i = 0; i < C - 1; i++) for (int j = 0; j < Rr - 1; j++) { dv[k] = Z[i][j] + Z[i + 1][j] + Z[i][j + 1] + Z[i + 1][j + 1]; idx[k] = k; k++; }
            java.util.Arrays.sort(idx, (a, b) -> Float.compare(dv[b], dv[a]));
            c.drawColor(0xFF000000);
            // yer altı kutusu ve tahmini kaynak (yüzeyden önce çizilir, yüzey yarı saydam)
            float zs = 0, deep = 0;
            if (ug) {
                deep = Math.max(0.5f, (float) Math.ceil(deepest * 12) / 10f);
                zs = M * 0.55f / deep;
                lp.setStyle(Paint.Style.STROKE); lp.setStrokeWidth(dp(1)); lp.setColor(0x99A08060);
                float[][] corner = {{-W / 2, -L / 2}, {W / 2, -L / 2}, {W / 2, L / 2}, {-W / 2, L / 2}};
                for (int a = 0; a < 4; a++) {
                    float[] t0 = proj(corner[a][0], corner[a][1], 0, sc), b0 = proj(corner[a][0], corner[a][1], -deep * zs, sc),
                            b1 = proj(corner[(a + 1) % 4][0], corner[(a + 1) % 4][1], -deep * zs, sc);
                    c.drawLine(t0[0], t0[1], b0[0], b0[1], lp); c.drawLine(b0[0], b0[1], b1[0], b1[1], lp);
                }
                lp.setTextSize(dp(10)); lp.setTextAlign(Paint.Align.LEFT);
                for (int step = 1; step <= 4; step++) {
                    float z = -deep * step / 4f * zs;
                    for (int a = 0; a < 4; a++) {
                        float[] q0 = proj(corner[a][0], corner[a][1], z, sc), q1 = proj(corner[(a + 1) % 4][0], corner[(a + 1) % 4][1], z, sc);
                        lp.setStyle(Paint.Style.STROKE); lp.setColor(0x55A08060); c.drawLine(q0[0], q0[1], q1[0], q1[1], lp);
                    }
                    float[] t = proj(corner[0][0], corner[0][1], z, sc);
                    lp.setStyle(Paint.Style.FILL); lp.setColor(0xFFBBBBBB); c.drawText(Math.round(deep * step / 4f * 100) + " cm", t[0] + dp(3), t[1], lp);
                }
            }
            if (!ug) {                                   // zemin seviyesi çerçevesi: çöken ve yükselen yer kıyaslansın
                lp.setStyle(Paint.Style.STROKE); lp.setStrokeWidth(dp(1)); lp.setColor(0x66FFFFFF);
                float[][] corner = {{-W / 2, -L / 2}, {W / 2, -L / 2}, {W / 2, L / 2}, {-W / 2, L / 2}};
                path.reset();
                for (int a = 0; a < 4; a++) {
                    float x1 = corner[a][0] * ca - corner[a][1] * sa, y1 = corner[a][0] * sa + corner[a][1] * ca;
                    float px = cx + x1 * sc, py = cy - y1 * cb * sc;
                    if (a == 0) path.moveTo(px, py); else path.lineTo(px, py);
                }
                path.close(); c.drawPath(path, lp);
            }
            p.setAntiAlias(false);
            for (int q : idx) {
                int i = q / (Rr - 1), j = q % (Rr - 1);
                float val = (v[i][j] + v[i + 1][j] + v[i][j + 1] + v[i + 1][j + 1]) / 4;
                // seçili yer kendi en güçlü değerine göre renklenir (zayıf mavi de belli olsun); dışı olduğu gibi kalır
                int col = vivid(ScanData.color(val, !hasSel() ? R : inSel((i + .5f) / C, (j + .5f) / (Rr - 1)) ? Math.max(3f, topV) / gain : R1));
                if (!flat) {                                  // hafif ışık: çukurun duvarları belli olsun
                    float lit = (H[i + 1][j + 1] - H[i][j]) / (M * 0.03f);
                    lit = Math.max(-1, Math.min(1, lit));
                    col = lit < 0 ? ScanData.mix(0xFF000000, col, 1 + lit * .22f) : ScanData.mix(col, 0xFFFFFFFF, lit * .18f);
                }
                path.reset();
                path.moveTo(X[i][j], Y[i][j]); path.lineTo(X[i + 1][j], Y[i + 1][j]); path.lineTo(X[i + 1][j + 1], Y[i + 1][j + 1]); path.lineTo(X[i][j + 1], Y[i][j + 1]); path.close();
                p.setStyle(Paint.Style.FILL); p.setColor(col); if (ug) p.setAlpha(flat ? 70 : 150); c.drawPath(path, p);
                if (!ug) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1f); c.drawPath(path, p); }   // aynı renk: ek yerleri kapanır, ızgara görünmez
            }
            // hat sınırları
            lp.setStyle(Paint.Style.STROKE); lp.setStrokeWidth(dp(1.2f)); lp.setColor(0xCCFFFFFF);
            for (int b = 0; b <= d.nLanes; b++) {
                int i = Math.min(C - 1, b * per - (b == d.nLanes ? 1 : 0)); if (b == 0) i = 0;
                path.reset(); path.moveTo(X[i][0], Y[i][0]);
                for (int j = 1; j < Rr; j++) path.lineTo(X[i][j], Y[i][j]);
                c.drawPath(path, lp);
            }
            if (!flat && hasSel()) {                     // seçim: yalnız çizgiler gelir, yüzey aynen kalır
                lp.setStyle(Paint.Style.STROKE); lp.setStrokeWidth(dp(3)); lp.setColor(Ui.GOLD);
                for (float at : new float[]{selA, selB}) {
                    int j = Math.round(at * (Rr - 1));
                    path.reset(); path.moveTo(X[0][j], Y[0][j]);
                    for (int i = 1; i < C; i++) path.lineTo(X[i][j], Y[i][j]);
                    c.drawPath(path, lp);
                }
            }
            if (ug) {                                   // her anomali kendi tahmini derinliğinde
                int no = 0;
                for (float[] q : found) {
                    no++;
                    float x = Math.max(0, Math.min(1, fracX(q[5]))) * W - W / 2;
                    float y = Math.max(0, Math.min(1, q[6] / d.length)) * L - L / 2;
                    boolean known = q[3] >= 0;
                    float[] s0 = proj(x, y, 0, sc), a = proj(x, y, -Math.max(0, q[3]) * zs, sc),
                            b = proj(x, y, -Math.max(0, q[4]) * zs, sc), m = proj(x, y, known ? -q[9] * zs : 0, sc);
                    int col = vivid(ScanData.color(q[2], R));
                    lp.setStyle(Paint.Style.STROKE); lp.setStrokeWidth(dp(1)); lp.setColor(Color.WHITE); c.drawLine(s0[0], s0[1], a[0], a[1], lp);
                    if (known) { lp.setStrokeWidth(dp(5)); lp.setColor(col); c.drawLine(a[0], a[1], b[0], b[1], lp); }
                    lp.setStyle(Paint.Style.FILL); lp.setColor(col); c.drawCircle(m[0], m[1], dp(10), lp);
                    lp.setStyle(Paint.Style.STROKE); lp.setStrokeWidth(dp(2)); lp.setColor(Color.WHITE); c.drawCircle(m[0], m[1], dp(10), lp);
                    lp.setStyle(Paint.Style.FILL); lp.setTextSize(dp(12)); lp.setTextAlign(Paint.Align.CENTER);
                    lp.setShadowLayer(dp(3), 0, 0, Color.BLACK);
                    String kind = f("%s %+.1f µT", q[2] > 0 ? "Artı" : "Eksi", q[2]);
                    c.drawText(known ? f("%s · ≈ %d cm", kind, Math.round(q[9] * 100)) : kind + " · derinlik ?", m[0], m[1] + dp(25), lp);
                    lp.setColor(Color.BLACK); c.drawText(String.valueOf(no), m[0], m[1] + dp(4), lp);
                    lp.clearShadowLayer();
                }
                // hedeflerin yeri: kazmadan önce ölçülecek mesafeler
                lp.setStyle(Paint.Style.FILL); lp.setTextAlign(Paint.Align.LEFT); lp.setTextSize(dp(13));
                float ly = getHeight() - dp(44) - (found.size() - 1) * dp(18);
                lp.setShadowLayer(dp(3), 0, 0, Color.BLACK); lp.setColor(Color.WHITE);
                for (int i2 = 0; i2 < found.size(); i2++) {
                    float[] q = found.get(i2);
                    c.drawText((i2 + 1) + ")  " + ScanData.where(q[5], q[6]) + (q[3] >= 0 ? f(" · derinlik ≈ %d cm", Math.round(q[9] * 100)) : "") + (q[8] > 0 ? "  (yan iz olabilir)" : q[7] > 0 ? "" : "  (kaba)"), dp(10), ly + i2 * dp(18), lp);
                }
                lp.clearShadowLayer(); lp.setTextAlign(Paint.Align.CENTER);
            }
            lp.setStyle(Paint.Style.FILL); lp.setColor(0xFFBBBBBB); lp.setTextSize(dp(11)); lp.setTextAlign(Paint.Align.CENTER);
            if (ug) c.drawText(found.isEmpty() ? "Belirgin sinyal yok: derinlik gösterilmiyor"
                    : f("Derinlikler kaba tahmin · kutu %d cm", Math.round(deep * 100)), getWidth() / 2f, getHeight() - dp(24), lp);
            float bx = getWidth() - dp(20), top = dp(56), bh = dp(150);
            for (int k2 = 0; k2 < 60; k2++) {
                lp.setColor(vivid(ScanData.color(R * (1 - k2 / 29.5f), R)));
                c.drawRect(bx, top + bh * k2 / 60f, bx + dp(10), top + bh * (k2 + 1) / 60f + 1, lp);
            }
            lp.setColor(Color.WHITE); lp.setTextSize(dp(10)); lp.setTextAlign(Paint.Align.RIGHT);
            c.drawText(f("%+.1f µT", R), bx + dp(10), top - dp(4), lp); c.drawText(f("%+.1f µT", -R), bx + dp(10), top + bh + dp(12), lp);
            lp.setTextAlign(Paint.Align.CENTER);
            if (flat) chip.setEmpty(); else chip.set(dp(8), dp(8), dp(140), dp(42));
            if (!flat) {
            lp.setColor(under ? Ui.GOLD : 0xFF0D2A2E); c.drawRoundRect(chip, dp(17), dp(17), lp);
            lp.setColor(under ? 0xFF04181B : Color.WHITE); lp.setTextSize(dp(13));
            c.drawText(under ? "Yer altı: AÇIK" : "Yer altı: KAPALI", chip.centerX(), chip.centerY() + dp(5), lp);
            }
            lp.setColor(0xFFBBBBBB); lp.setTextSize(dp(11));
            c.drawText("Sürükle: döndür · iki parmak: büyüt-küçült", getWidth() / 2f, getHeight() - dp(8), lp);
        }
    }

    // ===================================================== Hat profili
    class ProfileView extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        ProfileView(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) {
            if (d == null) return;
            drawProfile(c, getWidth(), getHeight(), d.grid[selLane], -1, -1, p);
        }
    }

    /** Ortak profil çizimi; hl/hr >= 0 ise yarı-genişlik işaretleri */
    void drawProfile(Canvas c, float w, float h, float[] g, float hl, float hr, Paint p) {
        float lo = Math.min(d.vmin, -1f), hi = Math.max(d.vmax, 1f), R = d.range(gain);
        float l = dp(8), r = w - dp(8), t = dp(8), b = h - dp(22);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1)); p.setColor(0xFF8A8278);
        for (int i = 0; i <= 4; i++) { float x = l + (r - l) * i / 4f; c.drawLine(x, t, x, b, p); }
        float yz = b - (0 - lo) / (hi - lo) * (b - t);
        p.setColor(0xFF4E9A70); c.drawLine(l, yz, r, yz, p);
        p.setStrokeWidth(dp(2.5f));
        int n = g.length; int mi = 0;
        for (int i = 0; i < n - 1; i++) {
            float x0 = l + (r - l) * i / (n - 1f), x1 = l + (r - l) * (i + 1) / (n - 1f);
            float y0 = b - (g[i] - lo) / (hi - lo) * (b - t), y1 = b - (g[i + 1] - lo) / (hi - lo) * (b - t);
            p.setColor(ScanData.mix(ScanData.color(g[i], R), Color.WHITE, .3f)); c.drawLine(x0, y0, x1, y1, p);
            if (Math.abs(g[i + 1]) > Math.abs(g[mi])) mi = i + 1;
        }
        float xm = l + (r - l) * mi / (n - 1f), ym = b - (g[mi] - lo) / (hi - lo) * (b - t);
        p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE); c.drawCircle(xm, ym, dp(5), p);
        p.setColor(0xFF0A1C20); c.drawCircle(xm, ym, dp(2.5f), p);
        if (hl >= 0 && hr >= 0) {
            p.setColor(Ui.GOLD); p.setStrokeWidth(dp(1.5f)); p.setStyle(Paint.Style.STROKE);
            float xa = l + (r - l) * hl / d.length, xb = l + (r - l) * hr / d.length, yh = b - (g[mi] / 2 - lo) / (hi - lo) * (b - t);
            c.drawLine(xa, yh, xb, yh, p); c.drawLine(xa, yh - dp(6), xa, yh + dp(6), p); c.drawLine(xb, yh - dp(6), xb, yh + dp(6), p);
        }
        p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE); p.setTextSize(dp(13)); p.setFakeBoldText(true);
        p.setTextAlign(Paint.Align.LEFT); c.drawText("0", l, h - dp(4), p);
        p.setTextAlign(Paint.Align.RIGHT); c.drawText(Math.round(d.length * 100) + " cm", r, h - dp(4), p);
        p.setFakeBoldText(false);
    }

    /** Kaydetmek için 2D harita görüntüsü */
    public Bitmap render2D() {
        Bitmap b = Bitmap.createBitmap(1080, 1500, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b); c.drawColor(Ui.PANEL);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); p.setColor(Color.WHITE); p.setTextSize(44); p.setFakeBoldText(true); p.setTextAlign(Paint.Align.CENTER);
        c.drawText("BT TEKNOLOJİ · Tarama", 540, 80, p);
        p.setTextSize(32); p.setFakeBoldText(false);
        c.drawText(f("%.2f × %.2f m · %d ölçüm · %+.1f / %+.1f µT", d.length, d.width(), d.count, d.vmin, d.vmax), 540, 130, p);
        map2d.cache = null;
        map2d.handles = false;                          // kaydedilen resimde seçim kutusu olmaz
        boolean pts0 = points; points = false;          // kaydedilen resim ölçülen yayılımı gösterir
        c.save(); c.translate(0, 160); map2d.render(c, 1080, 1300); c.restore();
        map2d.handles = true; points = pts0;
        map2d.cache = null;
        return b;
    }
}
