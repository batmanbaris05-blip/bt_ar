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
    static final float RANGE = 20f;
    SensorManager sm; Sensor mag;
    volatile float smooth, base = Float.NaN, noise = 0; volatile boolean has; volatile long lastRead;
    final MagFilter filt = new MagFilter(15, 0.12f);
    Sensor acc; final float[] grav = new float[3], gRef = new float[3]; boolean gOk; long calmSince;
    float shown = 0, peak = 0;
    boolean sound = true, collecting; long refT0, lastBeep;
    final java.util.ArrayList<Float> ref = new java.util.ArrayList<>();
    Gauge gauge; TextView hint; Ui.RoundButton bRef, bSound, bMic; VoiceCommands voice; boolean voiceWanted = true;
    Handler h = new Handler(Looper.getMainLooper());

    int dp(float v) { return Ui.dp(this, v); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);

        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.PANEL); root.setPadding(dp(16), dp(34), dp(16), dp(18));
        FrameLayout top = new FrameLayout(this);
        Ui.RoundButton close = new Ui.RoundButton(this, Ui.RoundButton.CLOSE, 44);
        top.addView(close, new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));
        top.addView(Ui.text(this, "Pointer", 24, Color.WHITE, true), new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        bMic = new Ui.RoundButton(this, Ui.RoundButton.MIC, 44);
        top.addView(bMic, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL));
        root.addView(top);

        gauge = new Gauge(this);
        root.addView(gauge, new LinearLayout.LayoutParams(-1, 0, 1f));
        hint = Ui.text(this, "", 16, Color.WHITE, true); hint.setGravity(Gravity.CENTER); hint.setLines(2);
        root.addView(hint);

        LinearLayout bar = new LinearLayout(this); bar.setPadding(0, dp(12), 0, 0);
        bRef = new Ui.RoundButton(this, Ui.RoundButton.TARGET, 64);
        bSound = new Ui.RoundButton(this, Ui.RoundButton.PLAY, 64);
        Ui.RoundButton bPeak = new Ui.RoundButton(this, Ui.RoundButton.REFRESH, 64);
        bar.addView(col(bRef, "Zemin ref."), new LinearLayout.LayoutParams(0, -2, 1f));
        bar.addView(col(bPeak, "En yüksek sıfırla"), new LinearLayout.LayoutParams(0, -2, 1f));
        bar.addView(col(bSound, "Ses"), new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(bar);
        setContentView(root);

        close.setOnClickListener(v -> finish());
        bRef.setOnClickListener(v -> startRef());
        bPeak.setOnClickListener(v -> peak = 0);
        bSound.setOnClickListener(v -> { sound = !sound; bSound.setOff(!sound); });
        voice = new VoiceCommands(this, new VoiceCommands.Listener() {
            public void onHeard(String t) { onVoice(t); }
            public boolean isTalking() { return false; }
        });
        bMic.setOnClickListener(v -> {
            if (voice.isOn()) { voiceWanted = false; voice.stop(); bMic.setOff(true); return; }
            voiceWanted = true;
            if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 2);
            else startVoice();
        });
        h.post(tick);
    }

    void startVoice() {
        if (!VoiceCommands.available(this)) { bMic.setOff(true); return; }
        voice.start(); bMic.setOff(false);
    }
    @Override public void onRequestPermissionsResult(int rc, String[] p, int[] r) {
        if (r.length > 0 && r[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) startVoice(); else bMic.setOff(true);
    }
    void onVoice(String t) {
        String c = null;
        if (ArActivity.word(t, "referans", "sıfırla", "sifirla", "kalibr", "toprak", "reset")) { c = "Referans"; startRef(); }
        else if (ArActivity.word(t, "yüksek", "yuksek", "tepe")) { c = "En yüksek sıfırlandı"; peak = 0; }
        else if (ArActivity.word(t, "sessiz")) { c = "Sessiz"; sound = false; bSound.setOff(true); }
        else if (ArActivity.word(t, "ses") && ArActivity.word(t, "aç", "ac")) { c = "Ses açık"; sound = true; bSound.setOff(false); }
        if (c == null) return;
        Beeper.tone(1000, 60);
        Toast.makeText(this, "🎤 " + c, Toast.LENGTH_SHORT).show();
    }

    LinearLayout col(View b, String label) {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.addView(b); TextView l = Ui.text(this, label, 13, Color.WHITE, true); l.setPadding(0, dp(4), 0, 0); c.addView(l); return c;
    }

    void startRef() {
        if (!alive()) { Toast.makeText(this, "Manyetik sensör verisi yok", Toast.LENGTH_SHORT).show(); return; }
        synchronized (ref) { ref.clear(); }
        refT0 = SystemClock.elapsedRealtime(); collecting = true;
    }
    boolean alive() { return mag != null && has && SystemClock.elapsedRealtime() - lastRead < 1000; }

    Runnable tick = new Runnable() { public void run() {
        long now = SystemClock.elapsedRealtime();
        if (collecting && now - refT0 >= 3000) {
            collecting = false; float s = 0, s2 = 0; int n;
            synchronized (ref) { n = ref.size(); for (float v : ref) { s += v; s2 += v * v; } }
            if (n >= 10) {
                base = s / n; noise = (float) Math.sqrt(Math.max(0, s2 / n - base * base)); shown = 0; peak = 0;
                System.arraycopy(grav, 0, gRef, 0, 3); Beeper.tone(1200, 120);
            }
        }
        boolean ok = alive();
        float d = Float.isNaN(base) ? 0 : smooth - base;
        float thr = Math.max(0.8f, noise * 3);
        boolean tilted = tilt() > 15;                      // sıfırlandığı açıdan çok farklı tutuluyor
        if (!tilted && !collecting) {
            if (Math.abs(d) < thr) {
                d = 0;                                       // gürültü bandı: sıfır göster
                if (calmSince == 0) calmSince = now;
                if (now - calmSince > 3000 && !Float.isNaN(base)) base += (smooth - base) * 0.002f;   // yavaş kaymayı izle
            } else calmSince = 0;
            shown = shown + (d - shown) * 0.25f;
        }
        if (Math.abs(shown) > Math.abs(peak)) peak = shown;
        gauge.ok = ok; gauge.ready = !Float.isNaN(base); gauge.value = shown; gauge.total = smooth; gauge.peak = peak;
        gauge.progress = collecting ? Math.min(1f, (now - refT0) / 3000f) : -1; gauge.noise = noise;
        gauge.invalidate();
        String t = mag == null ? "Bu telefonda manyetik sensör yok" : !ok ? "Sensör verisi gelmiyor"
                : collecting ? "Zemin ölçülüyor… telefonu sabit tutun"
                : Float.isNaN(base) ? "Temiz bir yerde Zemin ref. düğmesine basın"
                : tilted ? "Telefonu sıfırladığınız açıda tutun (değer donduruldu)" : "Telefonu aynı açıda, yere paralel gezdirin";
        if (!t.contentEquals(hint.getText())) hint.setText(t);
        bRef.setFilled(collecting);
        // ses: sapma büyüdükçe hızlanan ve incelen bip
        float a = Math.abs(shown);
        if (sound && gauge.ready && !collecting && a > thr && now - lastBeep > Math.max(80, 650 - a * 30)) {
            lastBeep = now; Beeper.tone(500 + Math.min(a, RANGE) * 60, 45);
        }
        h.postDelayed(this, 50);
    }};

    @Override public void onSensorChanged(SensorEvent e) {
        if (e.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            for (int k = 0; k < 3; k++) grav[k] = grav[k] * 0.9f + e.values[k] * 0.1f; gOk = true; return;
        }
        float t = (float) Math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]);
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

    /** Yuvarlak gösterge */
    static class Gauge extends View {
        boolean ok, ready; float value, total, peak, progress = -1, noise;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF rf = new RectF();
        Gauge(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) {
            float dn = getResources().getDisplayMetrics().density;
            float cx = getWidth() / 2f, cy = getHeight() / 2f, R = Math.min(getWidth(), getHeight()) * 0.42f;
            float ringW = R * 0.2f;
            // dış halka
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(ringW); p.setColor(0x33EDEDF5);
            c.drawCircle(cx, cy, R, p);
            int col = !ready ? 0xFF888888 : Math.abs(value) < Math.max(1.5f, noise * 3) ? Ui.GREEN : ScanData.color(value, RANGE);
            rf.set(cx - R, cy - R, cx + R, cy + R);
            if (progress >= 0) {
                p.setColor(0xFFFF9A3C); c.drawArc(rf, -90, 360 * progress, false, p);
            } else if (ready) {
                float sweep = Math.max(-1, Math.min(1, value / RANGE)) * 360;
                p.setColor(col); p.setStrokeCap(Paint.Cap.ROUND); c.drawArc(rf, -90, sweep, false, p); p.setStrokeCap(Paint.Cap.BUTT);
                // en yüksek işareti
                float pa = (float) Math.toRadians(-90 + Math.max(-1, Math.min(1, peak / RANGE)) * 360);
                p.setStrokeWidth(3 * dn); p.setColor(Color.WHITE);
                c.drawLine(cx + (R - ringW / 2) * (float) Math.cos(pa), cy + (R - ringW / 2) * (float) Math.sin(pa),
                        cx + (R + ringW / 2) * (float) Math.cos(pa), cy + (R + ringW / 2) * (float) Math.sin(pa), p);
            }
            // iç daire
            float r = R * 0.62f;
            p.setStyle(Paint.Style.FILL); p.setColor(0xFF0D0B09); c.drawCircle(cx, cy, r, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(6 * dn); p.setColor(col); c.drawCircle(cx, cy, r, p);
            p.setStyle(Paint.Style.FILL); p.setTextAlign(Paint.Align.CENTER); p.setFakeBoldText(true);
            p.setColor(ready ? col : Color.WHITE);
            String big = !ok ? "--" : ready ? String.format(TR, "%+.1f", value).replace('-', '−') : String.format(TR, "%.1f", total);
            p.setTextSize(r * 0.5f); c.drawText(big, cx, cy + r * 0.12f, p);
            p.setTextSize(r * 0.2f); c.drawText("µT", cx, cy + r * 0.42f, p);
            p.setFakeBoldText(false); p.setColor(0xFFCCCCCC); p.setTextSize(r * 0.13f);
            c.drawText(ready ? String.format(TR, "en yüksek %+.1f", peak) : "toplam alan", cx, cy + r * 0.66f, p);
            // alt açıklama
            p.setTextSize(13 * dn); p.setColor(0xFFAAAAAA);
            c.drawText("yeşil = normal   ·   mavi = eksi   ·   kırmızı = artı", cx, cy + R + ringW + 22 * dn, p);
        }
    }
}
