package com.btteknoloji.tarama;

import android.app.Activity;
import android.content.Context;
import android.graphics.*;
import android.hardware.*;
import android.os.*;
import android.view.*;
import android.widget.*;

import java.util.Locale;

/** Pointer: yaklaştıkça eksi/artı değer gösteren yuvarlak gösterge (yeşil = normal, mavi = eksi, kırmızı = artı). */
public class PointerActivity extends Activity implements SensorEventListener {
    static final Locale TR = new Locale("tr", "TR");
    static final float RANGE = 10f;          // kadranın iki ucu: ∓10 µT
    SensorManager sm; Sensor mag;
    volatile float smooth, base = Float.NaN, noise = 0; volatile boolean has; volatile long lastRead;
    final MagFilter filt = new MagFilter(15, 0.12f);
    Sensor acc; final float[] grav = new float[3], gRef = new float[3]; boolean gOk; long calmSince;
    float shown = 0, peak = 0;
    ModeRow modeRow; TextView sensTxt;
    boolean sound = true, collecting, running; long refT0, lastBeep, refDoneAt; int refStep;
    final java.util.ArrayList<Float> ref = new java.util.ArrayList<>();
    Gauge gauge; TextView hint; Ui.RoundButton bRef, bRun, bSound, bMic; TextView runLbl; VoiceCommands voice; TextView voiceInfo; boolean voiceWanted = true;
    Handler h = new Handler(Looper.getMainLooper());

    int dp(float v) { return Ui.dp(this, v); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        SettingsSheet.load(this);                                  // kayıtlı hassasiyet
        sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        mag = MagReader.sensor(sm);

        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(30), dp(16), dp(18));
        // en üstte BT logosu
        ImageView logo = new ImageView(this); logo.setImageResource(R.drawable.bt_logo);
        android.graphics.drawable.GradientDrawable ring = new android.graphics.drawable.GradientDrawable();
        ring.setShape(android.graphics.drawable.GradientDrawable.OVAL); ring.setColor(0xFF050810); logo.setBackground(ring);
        logo.setClipToOutline(true); logo.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        LinearLayout.LayoutParams lg = new LinearLayout.LayoutParams(dp(56), dp(56)); lg.gravity = Gravity.CENTER_HORIZONTAL; lg.bottomMargin = dp(8);
        root.addView(logo, lg);
        FrameLayout top = new FrameLayout(this);
        Ui.RoundButton close = new Ui.RoundButton(this, Ui.RoundButton.CLOSE, 44);
        top.addView(close, new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));
        top.addView(Ui.text(this, "Canlı Tarama", 20, Color.WHITE, true), new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        bMic = new Ui.RoundButton(this, Ui.RoundButton.MIC, 44);
        top.addView(bMic, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL));
        root.addView(top);

        gauge = new Gauge(this);
        root.addView(gauge, new LinearLayout.LayoutParams(-1, 0, 1f));
        modeRow = new ModeRow(this, () -> peak = 0);
        hint = Ui.text(this, "", 16, Color.WHITE, true); hint.setGravity(Gravity.CENTER); hint.setLines(2);
        root.addView(hint);
        voiceInfo = Ui.text(this, "", 14, Color.WHITE, false); voiceInfo.setGravity(Gravity.CENTER);
        root.addView(voiceInfo);

        LinearLayout bar = new LinearLayout(this); bar.setPadding(0, dp(12), 0, 0);
        bRef = new Ui.RoundButton(this, Ui.RoundButton.TARGET, 64);
        bRun = new Ui.RoundButton(this, Ui.RoundButton.PLAY, 82);
        Ui.RoundButton bStop = new Ui.RoundButton(this, Ui.RoundButton.STOP, 64);
        bar.addView(col(bRef, "Zemin ayarı"), new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout run = col(bRun, "Başlat"); runLbl = (TextView) run.getChildAt(1);
        bar.addView(run, new LinearLayout.LayoutParams(0, -2, 1f));
        bar.addView(col(bStop, "Bitir"), new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(bar);
        root.addView(modeRow);                     // en altta üç küçük yuvarlak
        LinearLayout sensRow = new LinearLayout(this); sensRow.setGravity(Gravity.CENTER);
        TextView less = Ui.text(this, "−", 24, Color.WHITE, true), more = Ui.text(this, "+", 24, Color.WHITE, true);
        sensTxt = Ui.text(this, "", 14, Color.WHITE, true);
        for (TextView b2 : new TextView[]{less, more}) { b2.setGravity(Gravity.CENTER); b2.setPadding(dp(22), 0, dp(22), dp(2)); }
        sensRow.addView(less); sensRow.addView(sensTxt); sensRow.addView(more);
        root.addView(sensRow);
        less.setOnClickListener(v -> setSens(ScanData.sens - 1));
        more.setOnClickListener(v -> setSens(ScanData.sens + 1));
        setSens(ScanData.sens);
        bSound = new Ui.RoundButton(this, Ui.RoundButton.SPEAKER, 44);
        top.addView(bSound, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL));
        ((FrameLayout.LayoutParams) bSound.getLayoutParams()).rightMargin = dp(54);
        // arkada manzara; yazılar okunsun diye hafif karartılır
        FrameLayout screen = new FrameLayout(this);
        ImageView bg = new ImageView(this); bg.setImageResource(R.drawable.pointer_bg); bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bg.setColorFilter(0x44000000, PorterDuff.Mode.SRC_ATOP);
        screen.addView(bg, new FrameLayout.LayoutParams(-1, -1));
        screen.addView(root, new FrameLayout.LayoutParams(-1, -1));
        setContentView(screen);

        close.setOnClickListener(v -> finish());
        bStop.setOnClickListener(v -> finish());
        bRef.setOnClickListener(v -> startRef());
        bRun.setOnClickListener(v -> {
            if (running) { running = false; return; }
            running = true; peak = 0;
            if (Float.isNaN(base)) startRef();           // önce zemin ayarı, bitince kendiliğinden başlar
        });
        bSound.setOnClickListener(v -> { sound = !sound; bSound.setOff(!sound); });
        voice = new VoiceCommands(this, new VoiceCommands.Listener() {
            public void onHeard(String t) { onVoice(t); }
            public boolean isTalking() { return false; }
            public void onStatus(String s) { voiceInfo.setText(s.contains("hata") ? "🎤 " + s : ""); }   // yalnız hata görünür
        });
        bMic.setOnClickListener(v -> {
            if (voice.isOn()) { voiceWanted = false; voice.stop(); bMic.setOff(true); voiceInfo.setText(""); return; }
            voiceWanted = true;
            if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 2);
            else startVoice();
        });
        h.post(tick);
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 2);
    }

    void setSens(int v) {
        ScanData.sens = Math.max(1, Math.min(10, v)); SettingsSheet.save(this);
        sensTxt.setText("Hassasiyet " + ScanData.sens);
    }
    /** Bunun altı "zemin" sayılır (µT): 1'de yaklaşık 2,7, 5'te 0,8, 10'da 0,3; gürültünün altına inmez */
    float threshold() { return Math.max(Math.max(0.3f, noise * 1.2f), Math.max(0.8f, noise * 3) / ScanData.factor()); }

    void setMode(int m) { ScanData.mode = m; peak = 0; modeRow.paint(); }

    void startVoice() {
        if (!VoiceCommands.available(this)) { bMic.setOff(true); return; }
        voice.start(); bMic.setOff(false);
    }
    @Override public void onRequestPermissionsResult(int rc, String[] p, int[] r) {
        if (r.length > 0 && r[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) startVoice(); else bMic.setOff(true);
    }
    void onVoice(String t) {
        String c = null;
        if (ArActivity.word(t, "bitir", "kapat")) { finish(); return; }
        if (ArActivity.word(t, "başla", "basla", "start")) {
            if (!running) { running = true; peak = 0; if (Float.isNaN(base)) startRef(); }
            Toast.makeText(this, "🎤 Başlat", Toast.LENGTH_SHORT).show(); return;
        }
        if (ArActivity.word(t, "dur")) { running = false; Toast.makeText(this, "🎤 Dur", Toast.LENGTH_SHORT).show(); return; }
        if (ArActivity.word(t, "boşluk", "bosluk")) { c = "Boşluk modu"; setMode(1); }
        else if (ArActivity.word(t, "metal")) { c = "Metal modu"; setMode(2); }
        else if (ArActivity.word(t, "genel", "normal")) { c = "Genel mod"; setMode(0); }
        else if (ArActivity.word(t, "referans", "sıfırla", "sifirla", "kalibr", "toprak", "zemin", "reset")) { c = "Referans"; startRef(); }
        else if (ArActivity.word(t, "yüksek", "yuksek", "tepe")) { c = "En yüksek sıfırlandı"; peak = 0; }
        else if (ArActivity.word(t, "sessiz")) { c = "Sessiz"; sound = false; bSound.setOff(true); }
        else if (ArActivity.word(t, "ses") && ArActivity.word(t, "aç", "ac")) { c = "Ses açık"; sound = true; bSound.setOff(false); }
        if (c == null) return;
        Beeper.tone(1000, 60);
        Toast.makeText(this, "🎤 " + c, Toast.LENGTH_SHORT).show();
    }

    LinearLayout col(View b, String label) {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.addView(b); TextView l = Ui.text(this, label, 13, Color.WHITE, true); l.setPadding(0, dp(4), 0, 0); l.setGravity(Gravity.CENTER); c.addView(l); return c;
    }

    void startRef() {
        if (!alive()) { Toast.makeText(this, "Manyetik sensör verisi yok", Toast.LENGTH_SHORT).show(); return; }
        reader.freeze();
        synchronized (ref) { ref.clear(); }
        refT0 = SystemClock.elapsedRealtime(); collecting = true; refStep = -1; refDoneAt = 0;
    }
    boolean alive() { return mag != null && has && SystemClock.elapsedRealtime() - lastRead < 1000; }

    Runnable tick = new Runnable() { public void run() {
        long now = SystemClock.elapsedRealtime();
        if (collecting && (now - refT0) / 300 != refStep && now - refT0 < 3000) { refStep = (int) ((now - refT0) / 300); Beeper.tone(1500 + refStep * 60, 60); }   // ting ting
        if (collecting && now - refT0 >= 3000) {
            collecting = false; float s = 0, s2 = 0; int n;
            synchronized (ref) { n = ref.size(); for (float v : ref) { s += v; s2 += v * v; } }
            if (n >= 10) {
                base = s / n; noise = (float) Math.sqrt(Math.max(0, s2 / n - base * base)); shown = 0; peak = 0;
                System.arraycopy(grav, 0, gRef, 0, 3); Beeper.tone(2200, 250); refDoneAt = now;
                running = true;                              // ayar bitti: kendiliğinden başlar
            }
        }
        boolean ok = alive();
        float d = Float.isNaN(base) ? 0 : smooth - base;
        float thr = threshold();
        boolean tilted = tilt() > 15;                      // sıfırlandığı açıdan çok farklı tutuluyor
        if (running && !tilted && !collecting) {
            if (Math.abs(d) < thr) {
                d = 0;                                       // gürültü bandı: sıfır göster
                if (calmSince == 0) calmSince = now;
                if (Math.abs(smooth - base) < Math.max(0.8f, noise * 3) && now - calmSince > 3000 && !Float.isNaN(base)) base += (smooth - base) * 0.002f;   // yavaş kaymayı izle
            } else calmSince = 0;
            shown = shown + (d - shown) * 0.25f;
        }
        // seçili moda uymayan sinyal yokmuş gibi gösterilir
        float view = ScanData.only(shown);
        if (Math.abs(view) > Math.abs(peak)) peak = view;
        gauge.ok = ok; gauge.ready = !Float.isNaN(base); gauge.value = view; gauge.total = smooth; gauge.peak = peak;
        gauge.progress = collecting ? Math.min(1f, (now - refT0) / 3000f) : -1; gauge.noise = noise; gauge.running = running;
        gauge.done = refDoneAt > 0 && now - refDoneAt < 1800; gauge.base = base;
        gauge.zeroBand = thr; gauge.range = RANGE / ScanData.factor();
        gauge.invalidate();
        float zero = thr;
        String t = mag == null ? "Bu telefonda manyetik sensör yok" : !ok ? "Sensör verisi gelmiyor"
                : collecting ? "Zemin ayarlanıyor… telefonu sabit tutun"
                : Float.isNaN(base) ? "Zemin ayarını yapın"
                : !running ? "Zemin ayarı hazır · Başlat'a basın"
                : tilted ? "Telefonu ayar yaptığınız açıda tutun"
                : Math.abs(view) < zero ? "Zemin normal" : ScanData.mode == 1 ? "Boşluk sinyali" : ScanData.mode == 2 ? "Metal sinyali" : view > 0 ? "Artı sinyal" : "Eksi sinyal";
        if (!t.contentEquals(hint.getText())) hint.setText(t);
        bRef.setFilled(collecting);
        bRun.setIcon(running ? Ui.RoundButton.PAUSE : Ui.RoundButton.PLAY); bRun.setFilled(running);
        String rl = running ? "Dur" : "Başlat"; if (!rl.contentEquals(runLbl.getText())) runLbl.setText(rl);
        // ses: sapma büyüdükçe hızlanan ve incelen bip
        float a = Math.abs(view);
        if (sound && running && gauge.ready && !collecting && a > thr && now - lastBeep > Math.max(80, 650 - a * ScanData.factor() * 30)) {
            lastBeep = now;
            if (view > 0) Beeper.tone(1100 + Math.min(a * ScanData.factor(), RANGE) * 110, 45);      // artı (kırmızı): ince, kısa
            else Beeper.tone(260 + Math.min(a * ScanData.factor(), RANGE) * 18, 110);                 // eksi (mavi): kalın, uzun
        }
        h.postDelayed(this, 50);
    }};

    final MagReader reader = new MagReader();
    @Override public void onSensorChanged(SensorEvent e) {
        if (e.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            for (int k = 0; k < 3; k++) grav[k] = grav[k] * 0.9f + e.values[k] * 0.1f; gOk = true; return;
        }
        float t = reader.read(e);
        lastRead = SystemClock.elapsedRealtime();
        smooth = filt.add(t); has = true;
        if (collecting) synchronized (ref) { ref.add(smooth); }
    }
    /** Sıfırlama anındaki duruşa göre eğim farkı (derece) */
    float tilt() {
        if (!gOk || Float.isNaN(base)) return 0;
        float a = (float) Math.sqrt(grav[0] * grav[0] + grav[1] * grav[1] + grav[2] * grav[2]), b = (float) Math.sqrt(gRef[0] * gRef[0] + gRef[1] * gRef[1] + gRef[2] * gRef[2]);
        if (a < 1 || b < 1) return 0;
        float c = (grav[0] * gRef[0] + grav[1] * gRef[1] + grav[2] * gRef[2]) / (a * b);
        return (float) Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, c))));
    }
    @Override public void onAccuracyChanged(Sensor s, int a) {}
    @Override protected void onResume() {
        super.onResume(); if (mag != null) sm.registerListener(this, mag, SensorManager.SENSOR_DELAY_GAME);
        acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER); if (acc != null) sm.registerListener(this, acc, SensorManager.SENSOR_DELAY_GAME);
        if (voiceWanted && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) startVoice();
        else bMic.setOff(true);
    }
    @Override protected void onPause() { super.onPause(); sm.unregisterListener(this); voice.stop(); }
    @Override protected void onDestroy() { super.onDestroy(); h.removeCallbacksAndMessages(null); }

    /** Yuvarlak kadran: ortada büyük değer, eksi mavi / artı kırmızı ışıma, kenarda sıfırı saat 12'de olan ibre */
    static class Gauge extends View {
        static final float HALF = 135f;
        static final int BLUE = 0xFF1E7BFF, RED = 0xFFFF3B30;
        boolean ok, ready, running, done; float zeroBand = 0.8f, range = RANGE; float base; float value, total, peak, progress = -1, noise;
        float phase; long last;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF rf = new RectF();
        Gauge(Context c) { super(c); }

        float angle(float v) { return -90 + Math.max(-1, Math.min(1, v / range)) * HALF; }

        @Override protected void onDraw(Canvas c) {
            float dn = getResources().getDisplayMetrics().density;
            float cx = getWidth() / 2f, cy = getHeight() / 2f, R = Math.min(getWidth(), getHeight()) * 0.45f;
            boolean zero = !ready || Math.abs(value) < zeroBand;
            int col = !ready ? 0xFF8A8278 : zero ? Ui.GREEN : value < 0 ? BLUE : RED;
            // ışıma
            p.setStyle(Paint.Style.FILL);
            p.setShader(new RadialGradient(cx, cy, R * 0.86f, new int[]{ScanData.mix(col, Color.BLACK, .15f), ScanData.mix(col, Color.BLACK, .7f), 0xFF0A0807},
                    new float[]{0f, .6f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, R * 0.86f, p);
            p.setShader(null);
            // dışa yayılan dalgalar: sinyal güçlendikçe hızlanır
            long now = SystemClock.elapsedRealtime(); float dt = last == 0 ? 0 : Math.min(0.1f, (now - last) / 1000f); last = now;
            if (running) phase = (phase + dt * (0.25f + Math.min(Math.abs(value), range) / range * 1.5f)) % 1f;
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * dn);
            for (int k = 0; k < 4; k++) {
                float f = (phase + k / 4f) % 1f;
                p.setColor(Color.argb(Math.round(150 * (1 - f)), 255, 255, 255));
                c.drawCircle(cx, cy, R * (0.34f + 0.5f * f), p);
            }
            rf.set(cx - R * 0.88f, cy - R * 0.88f, cx + R * 0.88f, cy + R * 0.88f);
            p.setStrokeWidth(2.5f * dn); p.setColor(Ui.GOLD); c.drawCircle(cx, cy, R * 0.88f, p);
            // ibre noktası
            if (ready && ok && progress < 0) {
                float a = (float) Math.toRadians(angle(value));
                p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE);
                c.drawCircle(cx + R * 0.88f * (float) Math.cos(a), cy + R * 0.88f * (float) Math.sin(a), 9 * dn, p);
                p.setColor(col); c.drawCircle(cx + R * 0.88f * (float) Math.cos(a), cy + R * 0.88f * (float) Math.sin(a), 6 * dn, p);
            }
            // değer
            p.setStyle(Paint.Style.FILL); p.setTextAlign(Paint.Align.CENTER); p.setFakeBoldText(true); p.setColor(Color.WHITE);
            // küçük değerler ondalıklı görünür
            float av = Math.abs(value);
            String big = !ok || !ready ? "–" : av < 0.05f ? "0" : (value > 0 ? "+" : "−") + (av < 10 ? String.format(TR, "%.1f", av) : String.valueOf(Math.round(av)));
            p.setTextSize(R * 0.5f); c.drawText(big, cx, cy + R * 0.17f, p);
            p.setFakeBoldText(false); p.setTextSize(R * 0.09f); p.setColor(0xFFCCCCCC);
            c.drawText(ready ? String.format(TR, "µT · zemin %.1f", base) : "µT", cx, cy + R * 0.34f, p);   // ölçülen yer değeri hep görünür
            if (ready) c.drawText(String.format(TR, "en yüksek %+.1f", peak), cx, cy + R * 0.5f, p);
            if (progress >= 0 || done) Ui.calibRing(c, p, cx, cy, R * 0.84f, progress >= 0 ? progress : 1f, base);
        }
    }
}
