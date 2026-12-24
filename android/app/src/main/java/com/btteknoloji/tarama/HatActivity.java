package com.btteknoloji.tarama;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.*;
import android.hardware.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.*;
import android.widget.*;

import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * Kamerasız hat haritası. Hatlar ekranda sabittir; her hatta BAŞLA / BİTTİ'ye basılır,
 * aradaki ölçümler süreye göre hat boyunca yayılır (sabit hızla yürünmeli).
 */
public class HatActivity extends Activity implements SensorEventListener {
    static final Locale TR = new Locale("tr", "TR");
    int nLanes = 4; float spacing = 0.5f, length = 5f; boolean guide = true, beep = true, zigzag = false;
    float height = 0.2f;          // telefonun yerden yüksekliği (derinlik tahmini için)

    SensorManager sm; Sensor mag;
    final MagFilter filt = new MagFilter(15, 0.12f);
    float smooth, base = Float.NaN, noise; long lastRead, lastBeep;

    final ArrayList<Float> ref = new ArrayList<>(); boolean refOn; long refT0, refDoneAt; int refStep;
    boolean walking; long walkT0;
    final ArrayList<long[]> times = new ArrayList<>(); final ArrayList<Float> vals = new ArrayList<>();
    int lane = 0; ScanData data;

    final Handler h = new Handler(Looper.getMainLooper());
    TextView status, go, refBtn, redoBtn, setBtn, dirBtn, heightBtn, pointerBtn, resultBtn;
    MapView map; AnalysisPanel panel;
    TextureView preview; TextView camBtn; android.hardware.Camera cam; boolean camOn;
    VoiceCommands voice; TextView micBtn, voiceInfo; boolean voiceWanted = true;
    long lastDur;                       // bir önceki hattın süresi: canlı kareler buna göre ilerler

    int dp(float v) { return Ui.dp(this, v); }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);

        FrameLayout frame = new FrameLayout(this);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.PANEL); root.setPadding(dp(16), dp(34), dp(16), dp(18));
        TextView title = Ui.text(this, "Hat Haritası (kamerasız)", 22, Color.WHITE, true); title.setGravity(Gravity.CENTER);
        root.addView(title);
        status = Ui.text(this, "", 17, Color.WHITE, true); status.setGravity(Gravity.CENTER); status.setMinLines(4);
        status.setPadding(0, dp(8), 0, dp(8));
        root.addView(status);
        map = new MapView(this);
        FrameLayout area = new FrameLayout(this);
        preview = new TextureView(this); preview.setVisibility(View.INVISIBLE);
        preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) { openCam(); }
            public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) { fitPreview(); }
            public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { closeCam(); return true; }
            public void onSurfaceTextureUpdated(SurfaceTexture t) {}
        });
        area.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        area.addView(map, new FrameLayout.LayoutParams(-1, -1));
        root.addView(area, new LinearLayout.LayoutParams(-1, 0, 1f));

        go = Ui.pillText(this, "BAŞLA", Ui.GOLD, 0xFF1A1410, 0); go.setTextSize(26); go.setPadding(0, dp(18), 0, dp(18));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, -2); gl.topMargin = dp(10);
        root.addView(go, gl);

        refBtn = small("Zemin sıfırla"); redoBtn = small("Son hattı sil"); setBtn = small("Ayar");
        root.addView(row(refBtn, redoBtn, setBtn));
        dirBtn = small("Yürüyüş: tek yön"); resultBtn = small("Analiz"); heightBtn = small("Yükseklik: 20 cm");
        root.addView(row(dirBtn, heightBtn, resultBtn));
        pointerBtn = small("Pointer modu"); camBtn = small("Kamera: kapalı");
        micBtn = small("Sesli komut: kapalı");
        root.addView(row(micBtn, camBtn, pointerBtn));
        voiceInfo = Ui.text(this, "", 14, Ui.GOLD, false); voiceInfo.setGravity(android.view.Gravity.CENTER);
        root.addView(voiceInfo);
        voice = new VoiceCommands(this, new VoiceCommands.Listener() {
            public void onHeard(String t) { onVoice(t); }
            public boolean isTalking() { return false; }
            public void onStatus(String s) { voiceInfo.setText("🎤 " + s); }
        });
        if (!micAllowed()) requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 8);
        micBtn.setOnClickListener(v -> {
            if (voice.isOn()) { voiceWanted = false; voice.stop(); micBtn.setText("Sesli komut: kapalı"); voiceInfo.setText(""); return; }
            voiceWanted = true;
            if (micAllowed()) startVoice(); else requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 8);
        });
        camBtn.setOnClickListener(v -> {
            if (camOn) { setCam(false); return; }
            if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 7);
            else setCam(true);
        });
        pointerBtn.setOnClickListener(v -> {
            if (walking) { toast("Önce hattı bitirin"); return; }
            startActivity(new android.content.Intent(this, PointerActivity.class));   // tarama bu ekranda saklı kalır
        });
        frame.addView(root, new FrameLayout.LayoutParams(-1, -1));

        panel = new AnalysisPanel(this, new AnalysisPanel.Listener() {
            public void onBack() { panel.setVisibility(View.GONE); }
            public void onNew() { panel.setVisibility(View.GONE); reset(); }
            public void onShowCamera() { toast("Kamerasız modda fotoğraf yok: 2D veya 3D sekmesine bakın"); }
            public void onSave() { save(); }
        });
        panel.setVisibility(View.GONE);
        frame.addView(panel, new FrameLayout.LayoutParams(-1, -1));
        setContentView(frame);

        go.setOnClickListener(v -> { if (walking) endLane(); else startLane(); });
        refBtn.setOnClickListener(v -> startRef());
        redoBtn.setOnClickListener(v -> undo());
        setBtn.setOnClickListener(v -> settings());
        dirBtn.setOnClickListener(v -> {
            if (data != null) { toast("Tarama başladı, yürüyüş şekli değişmez"); return; }
            zigzag = !zigzag; dirBtn.setText(zigzag ? "Yürüyüş: zikzak" : "Yürüyüş: tek yön");
        });
        resultBtn.setOnClickListener(v -> showResult());
        heightBtn.setOnClickListener(v -> {
            if (data != null) { toast("Tarama başladı, yükseklik değişmez"); return; }
            int cm = Math.round(height * 100);
            cm = cm >= 50 ? 10 : cm >= 30 ? 50 : cm + 10;
            height = cm / 100f; heightBtn.setText("Yükseklik: " + cm + " cm");
        });
        h.post(tick);
        h.post(this::settings);
    }

    // ---- sesli komut: "kalibrasyon", "başla", "bitir", "sil"
    boolean micAllowed() { return checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED; }
    void startVoice() {
        if (!VoiceCommands.available(this)) { toast("Bu telefonda ses tanıma yok"); return; }
        voice.start(); micBtn.setText("Sesli komut: açık");
    }
    void onVoice(String t) {
        if (panel.getVisibility() == View.VISIBLE) return;
        String c = null;
        if (ArActivity.word(t, "kalibr", "referans", "sıfırla", "sifirla", "zemin", "toprak")) { c = "Kalibrasyon"; startRef(); }
        else if (ArActivity.word(t, "bitir", "bitti")) { if (walking) { c = "Bitir"; endLane(); } }
        else if (ArActivity.word(t, "başla", "basla", "start")) { if (!walking) { c = "Başla"; startLane(); } }
        else if (ArActivity.word(t, "sil", "iptal")) { c = "Sil"; undo(); }
        else if (ArActivity.word(t, "analiz", "sonuç", "sonuc")) { c = "Analiz"; showResult(); }
        else if (ArActivity.word(t, "kamera")) { c = "Kamera"; camBtn.performClick(); }
        else if (ArActivity.word(t, "pointer", "poınter", "pointır")) { c = "Pointer"; pointerBtn.performClick(); }
        else if (ArActivity.word(t, "ayar")) { c = "Ayar"; settings(); }
        if (c != null) toast("🎤 " + c);
    }

    // ---- arka kamera görüntüsü (yalnız arka plan; kareler ekrana sabittir)
    void setCam(boolean on) {
        camOn = on; camBtn.setText(on ? "Kamera: açık" : "Kamera: kapalı");
        preview.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
        if (on) openCam(); else closeCam();
        map.invalidate();
    }
    void openCam() {
        if (!camOn || cam != null || !preview.isAvailable()) return;
        try {
            cam = android.hardware.Camera.open();
            if (cam == null) throw new RuntimeException("arka kamera yok");
            android.hardware.Camera.Parameters prm = cam.getParameters();
            if (prm.getSupportedFocusModes().contains("continuous-picture")) { prm.setFocusMode("continuous-picture"); cam.setParameters(prm); }
            cam.setDisplayOrientation(90);
            cam.setPreviewTexture(preview.getSurfaceTexture());
            cam.startPreview();
            fitPreview();
        } catch (Exception e) { closeCam(); setCam(false); toast("Kamera açılamadı"); }
    }
    void closeCam() { if (cam != null) { try { cam.stopPreview(); } catch (Exception ignored) {} cam.release(); cam = null; } }
    /** Görüntüyü germeden alanı doldurur (kenarlardan kırpar) */
    void fitPreview() {
        if (cam == null || preview.getWidth() == 0) return;
        android.hardware.Camera.Size sz = cam.getParameters().getPreviewSize();
        float vw = preview.getWidth(), vh = preview.getHeight(), pw = sz.height, ph = sz.width;   // dik tutuş
        float k = Math.max(vw / pw, vh / ph);
        Matrix m = new Matrix(); m.setScale(pw * k / vw, ph * k / vh, vw / 2, vh / 2);
        preview.setTransform(m);
    }
    @Override public void onRequestPermissionsResult(int rc, String[] perms, int[] res) {
        if (res.length == 0 || res[0] != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        if (rc == 7) setCam(true); else if (rc == 8) startVoice();
    }

    TextView small(String s) {
        TextView t = Ui.pillText(this, s, 0xFF2A1F17, Color.WHITE, Ui.GOLD); t.setTextSize(14);
        t.setPadding(dp(6), dp(11), dp(6), dp(11)); return t;
    }
    LinearLayout row(View... views) {
        LinearLayout r = new LinearLayout(this); r.setPadding(0, dp(8), 0, 0);
        for (View v : views) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f); p.setMargins(dp(3), 0, dp(3), 0); r.addView(v, p); }
        return r;
    }

    void settings() {
        if (data != null) { toast("Ayar için önce yeni tarama: Analiz ekranı ya da hatları silin"); return; }
        new SettingsSheet(this, nLanes, spacing, length, 0.6f, guide, beep, (n, sp, len, step, g, bp) -> {
            nLanes = n; spacing = sp; length = len; guide = g; beep = bp; map.invalidate();
        }).show();
    }

    boolean alive() { return mag != null && lastRead > 0 && SystemClock.elapsedRealtime() - lastRead < 1000; }

    void startRef() {
        if (walking) { toast("Yürürken sıfırlanmaz"); return; }
        if (data != null) { toast("Tarama sürerken zemin değişmez"); return; }
        if (!alive()) { toast("Manyetik sensör verisi yok"); return; }
        ref.clear(); refOn = true; refT0 = SystemClock.elapsedRealtime(); refStep = -1; refDoneAt = 0;
    }

    void startLane() {
        if (data != null && lane >= nLanes) { showResult(); return; }
        if (refOn) return;
        if (Float.isNaN(base)) { startRef(); return; }
        if (!alive()) { toast("Manyetik sensör verisi yok"); return; }
        if (data == null) data = new ScanData(nLanes, spacing, length, 1);
        times.clear(); vals.clear();
        walking = true; walkT0 = SystemClock.elapsedRealtime();
        Beeper.tone(1200, 150);
    }

    void endLane() {
        long dur = SystemClock.elapsedRealtime() - walkT0;
        walking = false;
        if (dur < 2000 || vals.size() < 10) { toast("Çok kısa sürdü, bu hattı tekrar yürüyün"); times.clear(); vals.clear(); return; }
        boolean back = zigzag && lane % 2 == 1;
        for (int i = 0; i < vals.size(); i++) {
            float s = length * Math.min(1f, times.get(i)[0] / (float) dur);
            data.add(lane, back ? length - s : s, vals.get(i), lane * spacing, height);
        }
        data.done[lane] = true; lane++; lastDur = dur;
        times.clear(); vals.clear();
        Beeper.tone(1500, 180);
        if (lane >= nLanes) { data.base = base; data.noise = noise; data.build(); showResult(); }
    }

    /** Yürürken: hattı iptal eder. Dururken: son biten hattı siler. */
    void undo() {
        if (walking) { walking = false; times.clear(); vals.clear(); toast("Bu hat iptal edildi"); return; }
        if (data == null || lane == 0) return;
        lane--;
        ScanData old = data;
        data = lane == 0 ? null : new ScanData(nLanes, spacing, length, 1);
        for (int l = 0; l < lane; l++) {
            for (float[] p : old.pts[l]) data.add(l, p[0], p[1], p[2], height);
            data.done[l] = true;
        }
        toast("Hat " + (lane + 1) + " silindi");
    }

    void reset() { walking = false; data = null; lane = 0; times.clear(); vals.clear(); base = Float.NaN; map.invalidate(); }

    void showResult() {
        if (data == null || data.grid == null) { toast("Önce bütün hatları yürüyün"); return; }
        panel.setData(data, null); panel.setVisibility(View.VISIBLE);
    }

    final Runnable tick = new Runnable() { public void run() {
        long now = SystemClock.elapsedRealtime();
        if (refOn && (now - refT0) / 300 != refStep && now - refT0 < 3000) { refStep = (int) ((now - refT0) / 300); Beeper.tone(1500 + refStep * 60, 60); }
        if (refOn && now - refT0 >= 3000) {
            refOn = false; float s = 0, s2 = 0; int n = ref.size();
            for (float v : ref) { s += v; s2 += v * v; }
            if (n >= 10) { base = s / n; noise = (float) Math.sqrt(Math.max(0, s2 / n - base * base)); Beeper.tone(2200, 250); refDoneAt = now; }
            else toast("Ölçüm alınamadı, tekrar deneyin");
        }
        float d = Float.isNaN(base) ? 0 : smooth - base;
        if (walking && alive()) {
            times.add(new long[]{now - walkT0}); vals.add(d);
            float a = Math.abs(d), thr = Math.max(2f, noise * 3);
            if (beep && a > thr && now - lastBeep > Math.max(90, 600 - a * 25)) { lastBeep = now; Beeper.tone(500 + Math.min(a, 20) * 60, 45); }
        }
        String t;
        if (mag == null) t = "Bu telefonda manyetik sensör yok";
        else if (refOn) t = "Zemin ölçülüyor… telefonu sabit tutun";
        else if (walking) t = String.format(TR, "Hat %d yürünüyor · %+.1f µT\n%d sn · aynı hızla yürüyün\nHattın sonunda BİTTİ'ye basın", lane + 1, d, (now - walkT0) / 1000);
        else if (lane >= nLanes) t = "Tarama bitti. Analiz'e bakın";
        else if (Float.isNaN(base)) t = "Temiz bir yerde telefonu yürüyeceğiniz gibi tutup\n\"Zemin sıfırla\"ya basın";
        else {
            boolean back = zigzag && lane % 2 == 1;
            t = String.format(TR, "Hat %d / %d · %.0f m\nHattın %s ucunda durun (ilk hattan %d cm sağda)\nHazırsanız BAŞLA", lane + 1, nLanes, length,
                    back ? "UZAK" : "BAŞ", Math.round(spacing * 100) * lane);
        }
        if (!Float.isNaN(base) && !refOn) t += String.format(TR, "\nZemin: %.1f µT", base);
        status.setText(t);
        go.setText(walking ? "BİTTİ" : lane >= nLanes ? "ANALİZ" : "BAŞLA");
        map.invalidate();
        h.postDelayed(this, 50);
    }};

    /** Üstten görünüş, kare kare: başlangıç altta, hat 1 solda. Her kare o bölümün ortalama değeriyle boyanır. */
    class MapView extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        MapView(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), ht = getHeight(), top = dp(22), bot = ht - dp(22);
            float col = w / nLanes, half = col * 0.47f;
            float range = Math.max(3f, noise * 4);
            int cells = Math.max(4, Math.min(20, Math.round(length / 0.5f)));      // yaklaşık 50 cm'lik kareler
            float ch = (bot - top) / cells;
            p.setTextAlign(Paint.Align.CENTER); p.setFakeBoldText(true); p.setTextSize(dp(14));
            for (int l = 0; l < nLanes; l++) {
                float cx = col * (l + 0.5f);
                float[] sum = new float[cells]; int[] n = new int[cells]; int here = -1;
                if (data != null && l < lane)
                    for (float[] q : data.pts[l]) add(sum, n, q[0] / length, q[1]);
                if (walking && l == lane && !vals.isEmpty()) {
                    // yer süreden tahmin edilir: önceki hattın süresi, ilk hatta saniyede 25 cm
                    float dur = lastDur > 0 ? lastDur : length / 0.25f * 1000f;
                    boolean back = zigzag && lane % 2 == 1;
                    for (int i = 0; i < vals.size(); i++) {
                        float f = Math.min(1f, times.get(i)[0] / dur);
                        add(sum, n, back ? 1 - f : f, vals.get(i));
                    }
                    float f = Math.min(1f, times.get(times.size() - 1)[0] / dur);
                    here = Math.min(cells - 1, (int) ((back ? 1 - f : f) * cells));
                }
                for (int k = 0; k < cells; k++) {
                    float y1 = bot - ch * k, y0 = y1 - ch;
                    p.setStyle(Paint.Style.FILL);
                    if (n[k] > 0) {
                        float v = sum[k] / n[k];
                        p.setColor(AnalysisPanel.vivid(Math.abs(v) < range / 2 ? Ui.GREEN : ScanData.color(v, range * 2)));
                        p.setAlpha(camOn ? 150 : 255);
                    } else p.setColor(camOn ? 0x22000000 : 0xFF2A241E);
                    c.drawRect(cx - half, y0 + dp(1), cx + half, y1 - dp(1), p);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(dp(k == here ? 4 : 1.5f));
                    p.setColor(k == here ? Color.WHITE : l == lane ? Ui.GOLD : 0x99FFFFFF);
                    c.drawRect(cx - half, y0 + dp(1), cx + half, y1 - dp(1), p);
                }
                p.setStyle(Paint.Style.FILL); p.setShadowLayer(dp(3), 0, 0, Color.BLACK);
                p.setColor(l == lane ? Ui.GOLD : Color.WHITE); c.drawText("Hat " + (l + 1), cx, ht - dp(4), p);
                p.clearShadowLayer();
            }
            p.setStyle(Paint.Style.FILL); p.setColor(0xFFDDDDDD); c.drawText(String.format(TR, "%.0f m", length), w / 2, dp(14), p);
            long now = SystemClock.elapsedRealtime();
            boolean done = refDoneAt > 0 && now - refDoneAt < 1800;
            if (refOn || done) Ui.calibRing(c, p, w / 2, ht / 2, Math.min(w, ht) * 0.34f, refOn ? Math.min(1f, (now - refT0) / 3000f) : 1f, base);
        }
        void add(float[] sum, int[] n, float f, float v) {
            int k = Math.max(0, Math.min(n.length - 1, (int) (f * n.length)));
            sum[k] += v; n[k]++;
        }
    }

    @Override public void onSensorChanged(SensorEvent e) {
        float x = e.values[0], y = e.values[1], z = e.values[2];
        smooth = filt.add((float) Math.sqrt(x * x + y * y + z * z));
        lastRead = SystemClock.elapsedRealtime();
        if (refOn) ref.add(smooth);
    }
    @Override public void onAccuracyChanged(Sensor s, int a) {}
    @Override protected void onResume() { super.onResume(); if (mag != null) sm.registerListener(this, mag, SensorManager.SENSOR_DELAY_GAME); openCam(); if (voiceWanted && micAllowed()) startVoice(); }
    @Override protected void onPause() {
        super.onPause(); sm.unregisterListener(this); closeCam(); voice.stop();
        if (walking) { walking = false; times.clear(); vals.clear(); }
    }
    @Override protected void onDestroy() { super.onDestroy(); h.removeCallbacksAndMessages(null); }
    @Override public void onBackPressed() {
        if (panel.getVisibility() == View.VISIBLE) panel.setVisibility(View.GONE);
        else if (data != null) new android.app.AlertDialog.Builder(this).setMessage("Tarama silinsin ve çıkılsın mı?")
                .setPositiveButton("Çık", (a, b) -> finish()).setNegativeButton("Kal", null).show();
        else super.onBackPressed();
    }

    // ---- kaydetme: İndirilenler/BT Tarama
    interface Out { void to(OutputStream os) throws Exception; }
    void save() {
        final ScanData d = data; if (d == null) return;
        final Bitmap png = panel.render2D();
        final String stamp = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date());
        new Thread(() -> {
            String where;
            try {
                where = write("BT_Tarama_" + stamp + ".csv", "text/csv", os -> os.write(d.csv().getBytes("UTF-8")));
                write("BT_Tarama_" + stamp + "_2D.png", "image/png", os -> png.compress(Bitmap.CompressFormat.PNG, 100, os));
            } catch (Exception e) { where = null; }
            final String w = where;
            h.post(() -> toast(w == null ? "Kaydedilemedi" : "Kaydedildi: " + w));
        }).start();
    }
    String write(String name, String mime, Out out) throws Exception {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/BT Tarama");
            Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (u == null) throw new Exception("insert");
            try (OutputStream os = getContentResolver().openOutputStream(u)) { out.to(os); }
            return "İndirilenler/BT Tarama";
        }
        File dir = getExternalFilesDir(null);
        try (OutputStream os = new FileOutputStream(new File(dir, name))) { out.to(os); }
        return dir.getAbsolutePath();
    }
}
