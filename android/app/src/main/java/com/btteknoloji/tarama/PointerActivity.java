package com.btteknoloji.tarama;

import android.app.Activity;
import android.content.Context;
import android.graphics.*;
import android.hardware.*;
import android.media.*;
import android.os.*;
import android.view.*;
import android.widget.*;

public class PointerActivity extends Activity implements SensorEventListener {
    static final float NOISE = 2f, FULL = 20f;
    SensorManager sm; Sensor mag;
    float smooth = 0, base = Float.NaN, lastTotal = 0; boolean has = false;
    long lastRead = 0, lastTick = 0, lastBeep = 0;
    boolean sound = true;
    float[] hist = new float[20]; int hn = 0;
    float maxDev = 0;
    PointerView view; Button bZero, bSound;
    Handler h = new Handler(Looper.getMainLooper());

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        view = new PointerView(this);
        root.addView(view, new LinearLayout.LayoutParams(-1, 0, 1f));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        bZero = btn("SIFIRLA", 0xFF2A6AC0);
        bSound = btn("SES: AÇIK", 0xFF2A6AC0);
        Button bMax = btn("EN ÇOK SIFIRLA", 0xFF444444);
        row.addView(bZero); row.addView(bSound); row.addView(bMax);
        root.addView(row, new LinearLayout.LayoutParams(-1, -2));
        setContentView(root);
        bZero.setOnClickListener(v -> {
            if (hn < 5) { Toast.makeText(this, "Sensör verisi yok", 0).show(); return; }
            float s = 0; int n = Math.min(hn, hist.length);
            for (int i = 0; i < n; i++) s += hist[i];
            base = s / n; maxDev = 0;
            Toast.makeText(this, "Sıfırlandı. Telefonu hep aynı açıda tutun", 0).show();
        });
        bSound.setOnClickListener(v -> { sound = !sound; bSound.setText(sound ? "SES: AÇIK" : "SES: KAPALI"); });
        bMax.setOnClickListener(v -> maxDev = 0);
        h.post(tick);
    }

    Button btn(String t, int c) {
        Button b = new Button(this);
        b.setText(t); b.setTextColor(Color.WHITE); b.setBackgroundColor(c);
        b.setPadding(24, 20, 24, 20);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.setMargins(8, 8, 8, 24); b.setLayoutParams(p);
        return b;
    }

    @Override protected void onResume() {
        super.onResume();
        if (mag != null) sm.registerListener(this, mag, SensorManager.SENSOR_DELAY_GAME);
    }
    @Override protected void onPause() { super.onPause(); sm.unregisterListener(this); }

    @Override public void onSensorChanged(SensorEvent e) {
        float t = (float) Math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]);
        lastTotal = t; lastRead = SystemClock.elapsedRealtime(); has = true;
        smooth = hn == 0 ? t : smooth * 0.7f + t * 0.3f;
        hist[hn % hist.length] = t; hn++;
    }
    @Override public void onAccuracyChanged(Sensor s, int a) {}

    Runnable tick = new Runnable() { public void run() {
        boolean alive = has && SystemClock.elapsedRealtime() - lastRead < 1000;
        float dev = (alive && !Float.isNaN(base)) ? smooth - base : Float.NaN;
        if (!Float.isNaN(dev)) {
            maxDev = Math.max(maxDev, Math.abs(dev));
            float a = Math.abs(dev); long n = SystemClock.elapsedRealtime();
            if (a > NOISE && n - lastTick > Math.max(90, 700 - a * 30)) {
                lastTick = n;
                if (sound) beep(600 + Math.min(a, FULL) * 60);
                if (a > FULL * 0.5f && n - lastBeep > 250) { lastBeep = n; vib(); }
            }
        }
        view.set(mag == null ? -1 : (alive ? 1 : 0), lastTotal, dev, maxDev);
        h.postDelayed(this, 60);
    }};

    void vib() { Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE); if (v != null) v.vibrate(40); }

    void beep(final float f) {
        new Thread(() -> {
            try {
                int sr = 22050, n = sr / 18; short[] d = new short[n];
                for (int i = 0; i < n; i++) d[i] = (short) (Math.sin(2 * Math.PI * f * i / sr) * 12000 * (1 - (float) i / n));
                AudioTrack t = new AudioTrack(AudioManager.STREAM_MUSIC, sr, AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, n * 2, AudioTrack.MODE_STATIC);
                t.write(d, 0, n); t.play(); Thread.sleep(120); t.release();
            } catch (Exception ignored) {}
        }).start();
    }

    static class PointerView extends View {
        int state = 0; float total, dev = Float.NaN, max;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        PointerView(Context c) { super(c); }
        void set(int s, float t, float d, float m) { state = s; total = t; dev = d; max = m; invalidate(); }
        int col(float d) {
            float a = Math.abs(d);
            if (a < NOISE) return 0xFF22CC55;
            float t = Math.min(1, (a - NOISE) / (FULL - NOISE));
            return d > 0 ? Color.rgb(255, (int) (230 * (1 - t)), 0) : Color.rgb(0, (int) (200 * (1 - t)), 255);
        }
        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            c.drawColor(Color.BLACK);
            p.setTextAlign(Paint.Align.CENTER);
            p.setColor(0xFF4DB2FF); p.setTextSize(w * 0.05f); p.setFakeBoldText(true);
            c.drawText("BT TEKNOLOJİ · TARAMA", w / 2f, h * 0.06f, p);
            String main, sub = "";
            if (state < 0) main = "SENSÖR YOK";
            else if (state == 0) main = "VERİ GELMİYOR";
            else if (Float.isNaN(dev)) { main = String.format("%.1f µT", total); sub = "Boş bir yerde SIFIRLA'ya basın"; }
            else { main = String.format("%+.1f µT", dev); sub = Math.abs(dev) < NOISE ? "Normal" : "ANOMALİ"; }
            p.setColor(Float.isNaN(dev) ? Color.WHITE : col(dev)); p.setTextSize(w * 0.17f);
            c.drawText(main, w / 2f, h * 0.22f, p);
            p.setTextSize(w * 0.06f); p.setColor(Color.LTGRAY);
            c.drawText(sub, w / 2f, h * 0.28f, p);
            // yarım daire ibre
            float cx = w / 2f, cy = h * 0.70f, r = w * 0.40f;
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(w * 0.035f);
            RectF rect = new RectF(cx - r, cy - r, cx + r, cy + r);
            p.setColor(0xFF333333); c.drawArc(rect, 180, 180, false, p);
            p.setColor(0xFF22CC55); c.drawArc(rect, 270 - 90 * NOISE / FULL, 180 * NOISE / FULL, false, p);
            if (!Float.isNaN(dev)) {
                float v = Math.max(-1, Math.min(1, dev / FULL));
                double ang = Math.toRadians(270 + 90 * v);
                p.setColor(col(dev)); p.setStrokeWidth(w * 0.025f);
                c.drawLine(cx, cy, cx + (float) Math.cos(ang) * r * 0.95f, cy + (float) Math.sin(ang) * r * 0.95f, p);
            }
            p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE); c.drawCircle(cx, cy, w * 0.025f, p);
            p.setTextSize(w * 0.045f); p.setColor(Color.GRAY);
            c.drawText("-" + (int) FULL, cx - r, cy + w * 0.07f, p);
            c.drawText("+" + (int) FULL, cx + r, cy + w * 0.07f, p);
            p.setColor(Color.LTGRAY); p.setTextSize(w * 0.05f);
            c.drawText(String.format("En çok: %.1f µT", max), cx, h * 0.90f, p);
        }
    }
}
