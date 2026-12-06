package com.btteknoloji.tarama;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.hardware.*;
import android.media.*;
import android.net.Uri;
import android.opengl.*;
import android.os.*;
import android.provider.MediaStore;
import android.speech.tts.TextToSpeech;
import android.view.*;
import android.widget.*;

import com.google.ar.core.*;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.*;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * AR tarama:
 * 1) Başlangıç noktasına dokunup oku sürükle (yön + uzunluk)
 * 2) Zemin referansı (toprak ayarı)
 * 3) Başlat: her hattın başlangıç halkasına git, yürü; hat yeşile boyanır
 * 4) Son hat bitince Analiz (Harita / 2D / 3D / Derinlik)
 */
public class ArActivity extends Activity implements SensorEventListener {
    static final int SEARCH = 0, DRAG = 1, PLACED = 2, SCAN = 3, RESULT = 4;
    static final Locale TR = new Locale("tr", "TR");
    static String f(String fmt, Object... a) { return String.format(TR, fmt, a); }

    // ---- ayarlar
    volatile int nLanes = 4, side = 1; volatile float spacing = 0.5f, defLen = 3f;
    VoiceCommands voice; boolean voiceWanted = true; TextView heardTxt;
    // ---- görünümler
    GLSurfaceView gl;
    TextView pillHat, segL, segR, replaceBtn, statusTxt, lenTxt, startLbl;
    Ui.RoundButton micBtn, btnRef, btnStart, btnNext;
    GroundRefView refView; LinearLayout camBar, bottom; AnalysisPanel panel;
    // ---- ARCore
    Session session; boolean installRequested = false;
    // ---- manyetik
    SensorManager sm; Sensor mag;
    volatile float smooth, total, base = Float.NaN, noise = 0; volatile boolean has; volatile long lastRead;
    volatile boolean holdPlace = true, atRing; volatile long calibAt, ringAt;
    volatile boolean refCollecting; final java.util.ArrayList<Float> refList = new java.util.ArrayList<>(); long refT0, refShowUntil;
    volatile boolean soundOn = true, guideOn = false, beepOn = false, recordingNow = false; int announcedLane = -1; long lastTick = 0, lastWarn = 0, lastSay = 0;
    TextToSpeech tts; boolean ttsOk;
    // ---- tarama durumu (GL iş parçacığı yazar, arayüz okur)
    volatile int phase = SEARCH, lane = 0; volatile boolean waitRing = true, paused = false;
    volatile String status = "Telefonu yavaşça gezdirin", dbg = "";
    TextView dbgTxt; volatile float shownLen = 0;
    volatile ScanData data;
    // ---- komutlar
    volatile boolean cmdReset, cmdStart, cmdNext, cmdSnap;
    final ConcurrentLinkedQueue<float[]> touches = new ConcurrentLinkedQueue<>();
    Handler ui = new Handler(Looper.getMainLooper());

    int dp(float v) { return Ui.dp(this, v); }

    @SuppressLint("ClickableViewAccessibility")
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
        tts = new TextToSpeech(this, st -> {
            if (st == TextToSpeech.SUCCESS) { ttsOk = tts.setLanguage(TR) >= TextToSpeech.LANG_AVAILABLE; tts.setSpeechRate(0.9f); }
        });

        FrameLayout root = new FrameLayout(this);
        gl = new GLSurfaceView(this);
        gl.setPreserveEGLContextOnPause(true);
        gl.setEGLContextClientVersion(2);
        gl.setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        gl.setRenderer(new Renderer());
        gl.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
        root.addView(gl, new FrameLayout.LayoutParams(-1, -1));
        gl.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            int k = a == MotionEvent.ACTION_DOWN ? 1 : a == MotionEvent.ACTION_MOVE ? 2 : (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) ? 3 : 0;
            if (k > 0 && phase <= DRAG) touches.add(new float[]{k, e.getX(), e.getY()});
            return true;
        });

        startRing = new StartRingView(this);
        root.addView(startRing, new FrameLayout.LayoutParams(-1, -1));
        refView = new GroundRefView(this); refView.setVisibility(View.GONE);
        root.addView(refView, new FrameLayout.LayoutParams(-1, -1));

        // ---- üst
        LinearLayout top = new LinearLayout(this); top.setOrientation(LinearLayout.VERTICAL);
        top.setPadding(dp(16), dp(34), dp(16), 0);
        FrameLayout tr = new FrameLayout(this);
        pillHat = Ui.pillText(this, "Hat 1 / 4  ›", Ui.DARK, Color.WHITE, 0);
        tr.addView(pillHat, new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));
        micBtn = new Ui.RoundButton(this, Ui.RoundButton.MIC, 44);
        tr.addView(micBtn, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        Ui.RoundButton close = new Ui.RoundButton(this, Ui.RoundButton.CLOSE, 44);
        tr.addView(close, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL));
        top.addView(tr);
        LinearLayout seg = new LinearLayout(this); seg.setBackground(Ui.pill(this, Ui.DARK, 0));
        segL = Ui.pillText(this, "Soldan başla", Ui.GOLD, 0xFF1A1410, 0);
        segR = Ui.pillText(this, "Sağdan başla", 0x00000000, Color.WHITE, 0);
        seg.addView(segL); seg.addView(segR);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2); slp.gravity = Gravity.CENTER_HORIZONTAL; slp.topMargin = dp(12);
        top.addView(seg, slp);
        dbgTxt = Ui.text(this, "", 11, 0xCCFFFFFF, false); dbgTxt.setShadowLayer(3, 0, 0, Color.BLACK);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, -2); dlp.gravity = Gravity.CENTER_HORIZONTAL; dlp.topMargin = dp(6);
        top.addView(dbgTxt, dlp);
        heardTxt = Ui.pillText(this, "", 0xCC201813, Ui.GOLD, 0); heardTxt.setTextSize(14); heardTxt.setVisibility(View.GONE);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2); hlp.gravity = Gravity.CENTER_HORIZONTAL; hlp.topMargin = dp(10);
        top.addView(heardTxt, hlp);
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // ---- alt
        LinearLayout lower = new LinearLayout(this); lower.setOrientation(LinearLayout.VERTICAL);
        replaceBtn = Ui.pillText(this, "⛶  Alanı yeniden yerleştir", Ui.DARK, Color.WHITE, 0);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-2, -2); rlp.gravity = Gravity.CENTER_HORIZONTAL; rlp.bottomMargin = dp(10);
        lower.addView(replaceBtn, rlp);
        camBar = new LinearLayout(this); camBar.setGravity(Gravity.CENTER);
        TextView snapBtn = Ui.pillText(this, "Haritayı çek", Ui.GOLD, 0xFF1A1410, 0);
        TextView anaBtn = Ui.pillText(this, "Analiz", Ui.DARK, Ui.GOLD, Ui.GOLD);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2); cl.setMargins(dp(6), 0, dp(6), dp(14));
        camBar.addView(snapBtn, cl); camBar.addView(anaBtn, cl); camBar.setVisibility(View.GONE);
        lower.addView(camBar);
        bottom = new LinearLayout(this); bottom.setOrientation(LinearLayout.VERTICAL); bottom.setBackgroundColor(Ui.DARK);
        bottom.setPadding(dp(12), dp(12), dp(12), dp(18));
        LinearLayout st = new LinearLayout(this); st.setGravity(Gravity.CENTER);
        statusTxt = Ui.text(this, "", 16, Color.WHITE, true); statusTxt.setGravity(Gravity.CENTER); statusTxt.setLines(2);
        statusTxt.setFontFeatureSettings("tnum");
        lenTxt = Ui.text(this, "", 16, Color.WHITE, true); lenTxt.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        lenTxt.setFontFeatureSettings("tnum");
        st.addView(statusTxt, new LinearLayout.LayoutParams(0, -2, 1f)); st.addView(lenTxt, new LinearLayout.LayoutParams(dp(78), -2));
        bottom.addView(st);
        LinearLayout btns = new LinearLayout(this); btns.setPadding(0, dp(10), 0, 0);
        btnRef = new Ui.RoundButton(this, Ui.RoundButton.TARGET, 56);
        btnStart = new Ui.RoundButton(this, Ui.RoundButton.PLAY, 72);
        btnNext = new Ui.RoundButton(this, Ui.RoundButton.NEXT, 56);
        startLbl = Ui.text(this, "Başlat", 15, Color.WHITE, true);
        btns.addView(col(btnRef, Ui.text(this, "Zemin ref.", 13, 0xFFCCCCCC, true)), new LinearLayout.LayoutParams(0, -2, 1f));
        btns.addView(col(btnStart, startLbl), new LinearLayout.LayoutParams(0, -2, 1f));
        btns.addView(col(btnNext, Ui.text(this, "Sonraki hat", 15, Color.WHITE, true)), new LinearLayout.LayoutParams(0, -2, 1f));
        bottom.addView(btns);
        lower.addView(bottom);
        root.addView(lower, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        // ---- analiz
        panel = new AnalysisPanel(this, new AnalysisPanel.Listener() {
            public void onBack() { hidePanel(); }
            public void onNew() { panel.setVisibility(View.GONE); cmdReset = true; }
            public void onShowCamera() { hidePanel(); }
            public void onSave() { save(); }
        });
        panel.setVisibility(View.GONE);
        root.addView(panel, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        // ---- olaylar
        close.setOnClickListener(v -> finish());
        micBtn.setOnClickListener(v -> toggleVoice());
        pillHat.setOnClickListener(v -> { if (phase <= PLACED) settings(); else toast("Tarama sırasında hat ayarı değişmez"); });
        segL.setOnClickListener(v -> setSide(1));
        segR.setOnClickListener(v -> setSide(-1));
        replaceBtn.setOnClickListener(v -> cmdReset = true);
        btnRef.setOnClickListener(v -> startRef());
        btnStart.setOnClickListener(v -> onStartBtn());
        btnNext.setOnClickListener(v -> { if (phase == SCAN) cmdNext = true; else toast("Önce Başlat'a basın"); });
        snapBtn.setOnClickListener(v -> cmdSnap = true);
        anaBtn.setOnClickListener(v -> showPanel());
        voice = new VoiceCommands(this, new VoiceCommands.Listener() {
            public void onHeard(String t) { onVoice(t); }
            public boolean isTalking() { return tts != null && tts.isSpeaking(); }
        });
        ui.post(uiTick);
        ui.post(this::settings);
    }

    // ---- sesli komut
    void toggleVoice() {
        if (voice.isOn()) { voiceWanted = false; voice.stop(); micBtn.setOff(true); toast("Sesli komut kapalı"); return; }
        voiceWanted = true;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 2); return;
        }
        startVoice(true);
    }
    void startVoice(boolean tell) {
        if (!VoiceCommands.available(this)) { micBtn.setOff(true); if (tell) toast("Bu telefonda ses tanıma yok (Google uygulamasını güncelleyin)"); return; }
        voice.start(); micBtn.setOff(false);
        if (tell) toast("Sesli komut açık: \"referans\", \"başlat\", \"dur\", \"sonraki\", \"yeniden yerleştir\"");
    }
    static boolean word(String heard, String... stems) {
        for (String tok : heard.split("[^\\p{L}]+")) for (String st : stems) if (!tok.isEmpty() && tok.startsWith(st)) return true;
        return false;
    }
    void onVoice(String t) {
        String c = null;
        if (word(t, "referans", "sıfırla", "sifirla", "kalibr", "toprak")) {
            c = "Referans"; startRef();
        } else if (word(t, "yeniden") && word(t, "yerleştir", "yerlestir")) {
            c = "Yeniden yerleştir"; panel.setVisibility(View.GONE); cmdReset = true; say("Alan silindi, yeniden yerleştirin", false);
        } else if (word(t, "sonraki", "geç", "gec", "atla")) {
            c = "Sonraki hat"; if (phase == SCAN) cmdNext = true;
        } else if (word(t, "dur", "bekle", "duraklat", "stop")) {
            c = "Dur"; if (phase == SCAN && !paused) { paused = true; say("Duraklatıldı", false); }
        } else if (word(t, "başla", "basla", "devam", "start")) {
            c = "Başlat";
            if (phase == SCAN) { if (paused) { paused = false; say("Devam", false); } } else onStartBtn();
        } else if (word(t, "analiz", "sonuç", "sonuc")) {
            c = "Analiz"; showPanel();
        } else if (word(t, "sessiz")) {
            c = "Sessiz"; soundOn = false;
        } else if (word(t, "ses") && word(t, "aç", "ac")) {
            c = "Ses açık"; soundOn = true;
        }
        if (c == null) return;
        Beeper.tone(1000, 60);
        heardTxt.setText("🎤 " + c); heardTxt.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideHeard); ui.postDelayed(hideHeard, 2000);
    }
    final Runnable hideHeard = () -> heardTxt.setVisibility(View.GONE);

    LinearLayout col(View b, TextView l) {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        c.addView(b); l.setPadding(0, dp(4), 0, 0); c.addView(l); return c;
    }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    void setSide(int s) {
        if (phase > PLACED) { toast("Tarama başladı, yön değişmez"); return; }
        side = s;
        segL.setBackground(s > 0 ? Ui.pill(this, Ui.GOLD, 0) : null); segL.setTextColor(s > 0 ? 0xFF1A1410 : Color.WHITE);
        segR.setBackground(s < 0 ? Ui.pill(this, Ui.GOLD, 0) : null); segR.setTextColor(s < 0 ? 0xFF1A1410 : Color.WHITE);
    }

    void settings() {
        LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.VERTICAL); v.setPadding(dp(20), dp(16), dp(20), dp(8));
        final int[] n = {nLanes}; final float[] s = {spacing}, dl = {defLen};
        TextView tn = Ui.text(this, "", 22, Color.BLACK, true), ts = Ui.text(this, "", 22, Color.BLACK, true), tl = Ui.text(this, "", 20, Color.BLACK, true);
        Runnable upd = () -> { tn.setText(n[0] + " hat"); ts.setText(Math.round(s[0] * 100) + " cm aralık"); tl.setText(f("%.0f m uzunluk", dl[0])); };
        v.addView(stepRow(tn, () -> { n[0] = Math.max(2, n[0] - 1); upd.run(); }, () -> { n[0] = Math.min(10, n[0] + 1); upd.run(); }));
        v.addView(stepRow(ts, () -> { s[0] = Math.max(0.25f, s[0] - 0.25f); upd.run(); }, () -> { s[0] = Math.min(1f, s[0] + 0.25f); upd.run(); }));
        v.addView(stepRow(tl, () -> { dl[0] = Math.max(1, dl[0] - 1); upd.run(); }, () -> { dl[0] = Math.min(20, dl[0] + 1); upd.run(); }));
        CheckBox cs = new CheckBox(this); cs.setText("Sesli rehber (uygulama konuşsun)"); cs.setChecked(guideOn); cs.setTextSize(17); v.addView(cs);
        CheckBox cb = new CheckBox(this); cb.setText("Metal bulunca bip"); cb.setChecked(beepOn); cb.setTextSize(17); v.addView(cb);
        TextView hint = Ui.text(this, "Tamam deyince telefonu yere tutun; zemin bulununca oklar önünüze konur. Her hattın başında \"kalibrasyon\" deyin, sonuna kadar yavaş yürüyün, bip sesinde başa dönün. Elle koymak için ekrana dokunup sürükleyin.", 14, 0xFF555555, false);
        hint.setPadding(0, dp(10), 0, 0); v.addView(hint);
        upd.run();
        holdPlace = true;
        new AlertDialog.Builder(this).setTitle("Tarama ayarı: hat sayısı, aralık, uzunluk").setView(v)
                .setOnDismissListener(x -> holdPlace = false)
                .setPositiveButton("Tamam", (d, w) -> { nLanes = n[0]; spacing = s[0]; defLen = dl[0]; guideOn = cs.isChecked(); beepOn = cb.isChecked(); })
                .setNegativeButton("Vazgeç", null).show();
    }
    LinearLayout stepRow(TextView val, Runnable minus, Runnable plus) {
        LinearLayout r = new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding(0, dp(6), 0, dp(6));
        Button m = new Button(this), p = new Button(this); m.setText("−"); p.setText("+"); m.setTextSize(22); p.setTextSize(22);
        m.setOnClickListener(x -> minus.run()); p.setOnClickListener(x -> plus.run());
        val.setGravity(Gravity.CENTER);
        r.addView(m, new LinearLayout.LayoutParams(dp(64), -2)); r.addView(val, new LinearLayout.LayoutParams(0, -2, 1f)); r.addView(p, new LinearLayout.LayoutParams(dp(64), -2));
        return r;
    }

    void onStartBtn() {
        switch (phase) {
            case SEARCH: case DRAG: toast("Önce başlangıç noktasına dokunup oku sürükleyin"); break;
            case PLACED:
                cmdStart = true; break;
            case SCAN: paused = !paused; say(paused ? "Duraklatıldı" : "Devam", false); break;
            case RESULT: showPanel(); break;
        }
    }

    // ---- zemin referansı
    void startRef() {
        if (phase == SCAN && !waitRing && !paused) { toast("Yürürken kalibrasyon yapılmaz; hat başında yapın"); return; }
        if (mag == null || !has || SystemClock.elapsedRealtime() - lastRead > 1000) { toast("Manyetik sensör verisi yok"); return; }
        synchronized (refList) { refList.clear(); }
        refT0 = SystemClock.elapsedRealtime(); refCollecting = true;
        refView.mode = 1; refView.setVisibility(View.VISIBLE);
        say("Telefonu tarama yapacağınız gibi tutun ve sabit bekleyin");
    }
    void finishRef() {
        refCollecting = false;
        float s = 0, s2 = 0; int n;
        synchronized (refList) { n = refList.size(); for (float v : refList) { s += v; s2 += v * v; } }
        if (n < 10) { refView.setVisibility(View.GONE); toast("Yeterli ölçüm alınamadı, tekrar deneyin"); return; }
        float m = s / n; base = m; noise = (float) Math.sqrt(Math.max(0, s2 / n - m * m));
        refView.mode = 2; refView.value = m; refView.noise = noise; refShowUntil = SystemClock.elapsedRealtime() + 2500;
        calibAt = SystemClock.elapsedRealtime();
        if (phase == SCAN && waitRing && atRing) { Beeper.tone(1200, 150); say("Kalibrasyon tamam. Yavaşça yürüyün"); }
        else say("Kalibrasyon tamam");
    }

    // ---- arayüz döngüsü
    Runnable uiTick = new Runnable() { public void run() {
        long now = SystemClock.elapsedRealtime();
        if (refCollecting) { refView.progress = Math.min(1f, (now - refT0) / 3000f); refView.invalidate(); if (now - refT0 >= 3000) finishRef(); }
        else if (refView.mode == 2 && now > refShowUntil) { refView.mode = 0; refView.setVisibility(View.GONE); }
        int ph = phase;
        String s = status;
        if (ph == PLACED) s = refCollecting ? "Kalibrasyon yapılıyor" : "1. hattın başındaki halkaya gidin";
        if (mag == null && ph >= PLACED) s = "Bu telefonda manyetik sensör yok";
        if (now - lastTextUpd > 300 || !s.startsWith(lastStatusHead(statusTxt))) {
            lastTextUpd = now;
            setT(statusTxt, s);
            setT(lenTxt, shownLen > 0 && ph >= DRAG ? f("%.2f m", shownLen) : "");
        }
        int n = ph >= SCAN && data != null ? data.nLanes : nLanes;
        setT(dbgTxt, dbg);
        startRing.setVisibility(ph == SEARCH ? View.VISIBLE : View.GONE);
        setT(pillHat, f("Hat %d / %d", Math.min(n, lane + 1), n) + (ph <= PLACED ? "  ›" : ""));
        replaceBtn.setVisibility(ph == PLACED ? View.VISIBLE : View.GONE);
        boolean ready = ph == PLACED && !refCollecting;
        btnStart.setFilled(ready || ph == RESULT);
        btnStart.setIcon(ph == SCAN && !paused ? Ui.RoundButton.PAUSE : Ui.RoundButton.PLAY);
        setT(startLbl, ph == SCAN ? (paused ? "Devam" : "Duraklat") : ph == RESULT ? "Analiz" : "Başlat");
        btnRef.setFilled(refCollecting);
        boolean panelOn = panel.getVisibility() == View.VISIBLE;
        camBar.setVisibility(ph == RESULT && !panelOn ? View.VISIBLE : View.GONE);
        bottom.setVisibility(ph == RESULT ? View.GONE : View.VISIBLE);
        ui.postDelayed(this, 100);
    }};

    long lastTextUpd;
    /** Sadece değiştiyse yaz: gereksiz yeniden düzen = titreme */
    static void setT(TextView t, String s) { if (!s.contentEquals(t.getText())) t.setText(s); }
    /** Durum mesajının sayı öncesi kısmı; mesaj türü değişince hemen göster */
    static String lastStatusHead(TextView t) {
        String c = t.getText().toString(); int i = 0;
        while (i < c.length() && !Character.isDigit(c.charAt(i)) && c.charAt(i) != '+' && c.charAt(i) != '-') i++;
        return c.substring(0, Math.min(i, 6));
    }
    void showPanel() { if (data != null) { panel.setVisibility(View.VISIBLE); } }
    void hidePanel() { panel.setVisibility(View.GONE); }
    @Override public void onBackPressed() {
        if (panel.getVisibility() == View.VISIBLE) hidePanel(); else super.onBackPressed();
    }

    // ---- ses
    void say(String t) { say(t, true); }
    /** Önemli mesajlar sıraya girer; önemsizler konuşma sürerken atlanır (üst üste konuşma olmaz). */
    void say(String t, boolean important) {
        if (!guideOn) return;
        if (!soundOn || !ttsOk) return;
        if (!important && tts.isSpeaking()) return;
        lastSay = SystemClock.elapsedRealtime();
        if (voice != null) voice.muteFor(2500 + t.length() * 70L);
        tts.speak(t, important ? TextToSpeech.QUEUE_ADD : TextToSpeech.QUEUE_FLUSH, null, "bt" + lastSay);
    }
    void tone(final float fr, final int ms) { if (soundOn) Beeper.tone(fr, ms); }
    void vib(long ms) { Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE); if (v != null) v.vibrate(ms); }

    // ---- manyetik
    float dev() { return (has && !Float.isNaN(base)) ? smooth - base : Float.NaN; }
    @Override public void onSensorChanged(SensorEvent e) {
        float t = (float) Math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]);
        total = t; lastRead = SystemClock.elapsedRealtime();
        smooth = !has ? t : smooth * 0.7f + t * 0.3f; has = true;
        if (refCollecting) synchronized (refList) { refList.add(t); }
        float d = dev();
        if (recordingNow && beepOn && !Float.isNaN(d)) {
            float a = Math.abs(d), thr = Math.max(2f, noise * 3); long n = SystemClock.elapsedRealtime();
            if (a > thr && n - lastTick > Math.max(90, 700 - a * 30)) { lastTick = n; tone(600 + Math.min(a, 20) * 60, 55); }
        }
    }
    @Override public void onAccuracyChanged(Sensor s, int a) {}

    // ---- kaydet
    void save() {
        final ScanData d = data; if (d == null) return;
        final Bitmap png = panel.render2D(); final Bitmap snap = panel.snapshot;
        final String stamp = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date());
        new Thread(() -> {
            String where;
            try {
                where = write("BT_Tarama_" + stamp + ".csv", "text/csv", os -> os.write(d.csv().getBytes("UTF-8")));
                write("BT_Tarama_" + stamp + "_2D.png", "image/png", os -> png.compress(Bitmap.CompressFormat.PNG, 100, os));
                if (snap != null) write("BT_Tarama_" + stamp + "_harita.jpg", "image/jpeg", os -> snap.compress(Bitmap.CompressFormat.JPEG, 90, os));
            } catch (Exception e) { where = null; }
            final String w = where;
            ui.post(() -> toast(w == null ? "Kaydedilemedi" : "Kaydedildi: " + w));
        }).start();
    }
    interface Out { void to(OutputStream os) throws Exception; }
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

    // ---- yaşam döngüsü
    @Override protected void onResume() {
        super.onResume();
        if (mag != null) sm.registerListener(this, mag, SensorManager.SENSOR_DELAY_GAME);
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            if (!askedPerm) { askedPerm = true; requestPermissions(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO}, 1); }
            return;
        }
        if (voiceWanted && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startVoice(false);
        else micBtn.setOff(true);
        try {
            if (session == null) {
                switch (ArCoreApk.getInstance().requestInstall(this, !installRequested)) {
                    case INSTALL_REQUESTED: installRequested = true; return;
                    case INSTALLED: break;
                }
                session = new Session(this);
                Config c = new Config(session);
                c.setPlaneFindingMode(Config.PlaneFindingMode.HORIZONTAL);
                c.setUpdateMode(Config.UpdateMode.LATEST_CAMERA_IMAGE);
                if (session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) c.setDepthMode(Config.DepthMode.AUTOMATIC);
                session.configure(c);
            }
            session.resume();
            gl.onResume();
        } catch (Exception e) {
            status = "AR açılamadı: " + e.getClass().getSimpleName();
        }
    }
    boolean askedPerm;
    @Override public void onRequestPermissionsResult(int rc, String[] p, int[] r) {
        if (rc == 2) { if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) startVoice(true); else { micBtn.setOff(true); toast("Mikrofon izni verilmedi"); } return; }
        if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) return;
        status = "Kamera izni verilmedi. Ayarlar > Uygulamalar > BT Tarama > İzinler";
    }
    @Override protected void onPause() {
        super.onPause(); sm.unregisterListener(this);
        if (voice != null) voice.stop();
        gl.onPause(); if (session != null) session.pause();
    }
    @Override protected void onDestroy() {
        super.onDestroy();
        if (tts != null) tts.shutdown();
        if (session != null) session.close();
    }

    // ===================================================================== görünümler
    static class CrossView extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        CrossView(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, k = getResources().getDisplayMetrics().density * 12;
            p.setColor(0xDDFFFFFF); p.setStrokeWidth(k / 5);
            c.drawLine(cx - k, cy, cx + k, cy, p); c.drawLine(cx, cy - k, cx, cy + k, p);
        }
    }

    StartRingView startRing;
    /** Açılır açılmaz görünen başlangıç halkası (ekranın alt ortası) */
    static class StartRingView extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        StartRingView(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density, cx = getWidth() / 2f, cy = getHeight() * 0.66f;
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(7 * d); p.setColor(0xEEFFFFFF);
            c.drawCircle(cx, cy, 34 * d, p);
            p.setStrokeWidth(3 * d); p.setColor(0xCCF2C14E);
            c.drawLine(cx, cy - 50 * d, cx, cy - 120 * d, p);
            c.drawLine(cx, cy - 120 * d, cx - 12 * d, cy - 104 * d, p); c.drawLine(cx, cy - 120 * d, cx + 12 * d, cy - 104 * d, p);
            p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE); p.setTextAlign(Paint.Align.CENTER); p.setTextSize(15 * d); p.setFakeBoldText(true);
            p.setShadowLayer(4, 0, 0, Color.BLACK);
            c.drawText("Bas ve ileri sürükle", cx, cy + 62 * d, p);
        }
    }

    static class GroundRefView extends View {
        int mode; float progress, value, noise;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        GroundRefView(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), cx = w / 2f, cy = getHeight() / 2f, R = w * 0.42f, d = getResources().getDisplayMetrics().density;
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(R * 0.22f); p.setColor(0xCCEDEDF5);
            c.drawCircle(cx, cy, R, p);
            float r = w * 0.17f;
            p.setStyle(Paint.Style.FILL); p.setColor(0xF0101010); c.drawCircle(cx, cy, r, p);
            p.setTextAlign(Paint.Align.CENTER);
            if (mode == 1) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(4 * d); p.setColor(0xFFFF9A3C);
                c.drawArc(cx - r, cy - r, cx + r, cy + r, -90, 360 * progress, false, p);
                p.setColor(Color.WHITE); p.setStrokeWidth(3.5f * d);
                float k = r * .45f;
                c.drawCircle(cx, cy, k * .6f, p);
                c.drawLine(cx - k, cy, cx - k * .75f, cy, p); c.drawLine(cx + k * .75f, cy, cx + k, cy, p);
                c.drawLine(cx, cy - k, cx, cy - k * .75f, p); c.drawLine(cx, cy + k * .75f, cx, cy + k, p);
                p.setStyle(Paint.Style.FILL); p.setTextSize(15 * d); p.setColor(Color.WHITE);
                c.drawText("Telefonu sabit tutun", cx, cy + R + R * 0.25f, p);
            } else if (mode == 2) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(5 * d); p.setColor(Ui.GREEN); c.drawCircle(cx, cy, r, p);
                p.setStyle(Paint.Style.FILL); p.setFakeBoldText(true); p.setTextSize(r * 0.5f);
                c.drawText(String.format(TR, "%.1f", value), cx, cy + r * 0.12f, p);
                p.setTextSize(r * 0.24f); c.drawText("µT", cx, cy + r * 0.45f, p);
                p.setFakeBoldText(false); p.setTextSize(r * 0.17f); p.setColor(0xFFCCCCCC);
                c.drawText(String.format(TR, "gürültü ±%.1f", noise), cx, cy + r * 0.72f, p);
            }
        }
    }

    // ===================================================================== AR çizim + mantık
    class Renderer implements GLSurfaceView.Renderer {
        int bgProg, bgTex, lnProg, vw, vh; boolean vpChanged = true, texSet = false;
        FloatBuffer quad, tex, ndc, vbuf;
        float[] view = new float[16], proj = new float[16], vp = new float[16], inv = new float[16];
        final float[] batch = new float[7 * 6 * 16000]; int bn;
        final float[] COS = new float[29], SIN = new float[29];
        { for (int i = 0; i <= 28; i++) { COS[i] = (float) Math.cos(i * Math.PI * 2 / 28); SIN[i] = (float) Math.sin(i * Math.PI * 2 / 28); } }
        // alan çerçevesi
        Anchor anchor; Plane hitPlane;
        float[] P0 = new float[3], P1 = new float[3], O = new float[3], D = {0, 0, -1}, Rt = {1, 0, 0};
        float L, floorY; boolean snapReq; long lastLost; final float[] camFwd = new float[3];

        @Override public void onSurfaceCreated(GL10 g, EGLConfig c) {
            GLES20.glClearColor(0, 0, 0, 1);
            int[] t = new int[1]; GLES20.glGenTextures(1, t, 0); bgTex = t[0];
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, bgTex);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            bgProg = prog("attribute vec4 aPos;attribute vec2 aTex;varying vec2 vTex;void main(){gl_Position=aPos;vTex=aTex;}",
                    "#extension GL_OES_EGL_image_external : require\nprecision mediump float;varying vec2 vTex;uniform samplerExternalOES uTex;void main(){gl_FragColor=texture2D(uTex,vTex);}");
            lnProg = prog("uniform mat4 uVP;attribute vec3 aPos;attribute vec4 aCol;varying vec4 vCol;void main(){gl_Position=uVP*vec4(aPos,1.0);vCol=aCol;}",
                    "precision mediump float;varying vec4 vCol;void main(){gl_FragColor=vec4(vCol.rgb*vCol.a,vCol.a);}");
            float[] q = {-1, -1, 1, -1, -1, 1, 1, 1};
            quad = fb(q); tex = fb(new float[8]); ndc = fb(q);
            vbuf = ByteBuffer.allocateDirect(batch.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
            texSet = false;
        }
        @Override public void onSurfaceChanged(GL10 g, int w, int h) { vw = w; vh = h; GLES20.glViewport(0, 0, w, h); vpChanged = true; }

        @Override public void onDrawFrame(GL10 g) {
            try { frame(); }
            catch (Throwable t) {
                status = "Hata: " + t.getClass().getSimpleName() + " " + t.getMessage();
                CrashLog.save(ArActivity.this, t);
            }
        }
        float[] lastRet; long lastRetT; boolean floorReady;
        long lastGood, lastCamOk, fpsT0; int frames, fps;
        String trName(TrackingState t) { return t == TrackingState.TRACKING ? "TAKİP" : t == TrackingState.PAUSED ? "BEKLİYOR" : "DURDU"; }
        int planeCount() { int n = 0; for (Plane pl : session.getAllTrackables(Plane.class)) if (pl.getTrackingState() == TrackingState.TRACKING && pl.getSubsumedBy() == null) n++; return n; }
        void frame() {
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
            Session s = session; if (s == null) return;
            if (!texSet) { s.setCameraTextureName(bgTex); texSet = true; }
            if (vpChanged) { s.setDisplayGeometry(getWindowManager().getDefaultDisplay().getRotation(), vw, vh); vpChanged = false; }
            Frame fr;
            try { fr = s.update(); } catch (Exception e) { return; }
            if (fr.hasDisplayGeometryChanged()) { ndc.position(0); tex.position(0); fr.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, ndc, Coordinates2d.TEXTURE_NORMALIZED, tex); }
            drawBackground();

            if (cmdReset) { cmdReset = false; reset(); }
            com.google.ar.core.Camera cam = fr.getCamera();
            boolean camOk = cam.getTrackingState() == TrackingState.TRACKING;
            long tnow = SystemClock.elapsedRealtime();
            frames++; if (tnow - fpsT0 >= 1000) { fps = frames; frames = 0; fpsT0 = tnow; }
            dbg = "AR " + trName(cam.getTrackingState()) + " · çapa " + (anchor == null ? "-" : trName(anchor.getTrackingState()))
                    + " · düzlem " + planeCount() + " · " + fps + " fps";
            if (camOk) lastCamOk = tnow;
            if (!camOk && phase >= PLACED && phase != RESULT && tnow - lastCamOk < 500 && anchor != null) {
                // çok kısa kopmalarda son görüntüyle çiz (yanıp sönmesin)
                bn = 0; drawLanes(L, data); flush(); return;
            }
            if (!camOk) {
                boolean down = false; for (float[] t : touches) if (t[0] == 1) down = true;
                if (down && phase == SEARCH) ui.post(() -> toast("Kamera hazırlanıyor, telefonu 2 saniye yavaşça gezdirip tekrar deneyin"));
                recordingNow = false; touches.clear();
                trackSince = 0;
                String why = reason(cam.getTrackingFailureReason());
                status = (phase == SCAN ? "Takip kayboldu (kayıt durdu): " : phase >= PLACED ? "Takip zayıf: " : "AR başlıyor: ") + why;
                return;
            }
            cam.getViewMatrix(view, 0); cam.getProjectionMatrix(proj, 0, 0.05f, 80f);
            android.opengl.Matrix.multiplyMM(vp, 0, proj, 0, view, 0);
            android.opengl.Matrix.invertM(inv, 0, vp, 0);
            bn = 0;

            Pose dop = cam.getDisplayOrientedPose(); float[] zz = dop.getZAxis(), yy = dop.getYAxis();
            camFwd[0] = -zz[0] + yy[0]; camFwd[2] = -zz[2] + yy[2];
            camY = cam.getPose().ty(); lastEst = false;
            long t0 = SystemClock.elapsedRealtime();
            if (trackSince == 0) trackSince = t0;
            // zemin "hazır": takip en az 2 sn kesintisiz ve gerçek bir yatay düzlem bulunmuş
            floorReady = t0 - trackSince >= 2000 && !Float.isNaN(floorHeight());
            float[] touch; while ((touch = touches.poll()) != null) onTouch(fr, (int) touch[0], touch[1], touch[2]);

            long now = SystemClock.elapsedRealtime();
            if (trackSince == 0) trackSince = now;
            if (phase <= DRAG) drawFeatures(fr);
            if (phase == SEARCH) {
                float[] p = floorAt(fr, vw / 2f, vh / 2f);
                float fy = floorHeight();
                if (p != null) { lastRet = p; lastRetT = now; }
                status = "Halkaya basın, parmağınızı ileri (yukarı) sürükleyin";
            } else if (phase == DRAG) {
                frameFromPoints(); L = dist2(P0, P1); shownLen = L;
                status = "Bitiş noktasına sürükleyin, sonra bırakın";
                drawLanes(L, null);
            } else {
                boolean aOk = anchor != null && anchor.getTrackingState() != TrackingState.STOPPED;
                if (!aOk) {
                    recordingNow = false;
                    if (phase == SCAN) status = "Alan takibi zayıf: başlangıç bölgesine bakın";
                    if (phase == PLACED) status = "Alan takibi zayıf: çizdiğiniz yere doğru tutun";
                } else {
                    if (estimated) {
                        float fy = floorHeight();
                        if (!Float.isNaN(fy) && Math.abs(fy - O[1]) > 0.08f) {
                            Pose old = anchor.getPose(); float[] t = old.getTranslation(); t[1] = fy;
                            try { Anchor na = session.createAnchor(new Pose(t, old.getRotationQuaternion())); anchor.detach(); anchor = na; smoothInit = false; } catch (Exception ignored) {}
                            estimated = false;
                        } else if (!Float.isNaN(fy)) estimated = false;
                    }
                    frameFromAnchor();
                    if (cmdStart) { cmdStart = false; startScan(); }
                    if (phase == PLACED) {
                        float[] c = cam.getPose().getTranslation();
                        float rx = c[0] - O[0], rz = c[2] - O[2];
                        if (Math.hypot(rx * Rt[0] + rz * Rt[2], rx * D[0] + rz * D[2]) < 0.35f) startScan();
                    }
                    if (phase == SCAN) {
                        if (cmdNext) { cmdNext = false; laneDone(true); }
                        if (phase == SCAN) track(cam);
                    }
                    if (phase == RESULT) drawHeat(); else drawLanes(L, data);
                }
            }
            flush();
            if (snapReq) { snapReq = false; capture(); }
        }

        // ---------- dokunma: başlangıç + ok
        void onTouch(Frame fr, int a, float x, float y) {
            if (a == 1 && phase == SEARCH) {
                float[] p = floorAt(fr, x, y);
                if (p == null) { ui.post(() -> toast("Orada zemin henüz tanınmadı. Ortadaki beyaz halka görünen yere dokunun")); return; }
                System.arraycopy(p, 0, P0, 0, 3); System.arraycopy(p, 0, P1, 0, 3); floorY = p[1]; startEst = lastEst;
                phase = DRAG;
            } else if (a == 2 && phase == DRAG) {
                float[] p = rayFloor(x, y, floorY);
                if (p != null && dist2(P0, p) < 30f) System.arraycopy(p, 0, P1, 0, 3);
            } else if (a == 3 && phase == DRAG) {
                float len = dist2(P0, P1);
                if (len < 0.5f) { phase = SEARCH; shownLen = 0; ui.post(() -> toast("Parmağınızı basılı tutup yukarı doğru en az 50 cm sürükleyin")); return; }
                frameFromPoints();
                estimated = startEst;
                makeAnchor(len);
            }
        }

        long trackSince, floorSince, resetAt; boolean estimated, lastEst, startEst; float camY;
        /** Anchor'ı P0 ve D yönüne göre kur, alanı PLACED yap */
        boolean makeAnchor(float len) {
            double th = Math.atan2(-D[0], -D[2]);
            Pose pose = new Pose(P0, new float[]{0, (float) Math.sin(th / 2), 0, (float) Math.cos(th / 2)});
            try { anchor = session.createAnchor(pose); }
            catch (Exception e) {
                try { anchor = hitPlane.createAnchor(pose); }
                catch (Exception e2) { phase = SEARCH; shownLen = 0; return false; }
            }
            smoothInit = false;
            L = Math.round(len * 100) / 100f; shownLen = L;
            phase = PLACED; lane = 0;
            ui.post(() -> { tone(1000, 80); say("Hatlar hazır. Birinci hattın başına gidin", false); });
            return true;
        }
        /** Önünüze otomatik alan: başlangıç ayağınızın 40 cm önü, yön baktığınız yer */
        void autoPlace(com.google.ar.core.Camera cam, float fy, boolean est) {
            float l = (float) Math.hypot(camFwd[0], camFwd[2]); if (l < 1e-3f) return;
            float fx = camFwd[0] / l, fz = camFwd[2] / l; float[] c = cam.getPose().getTranslation();
            P0[0] = c[0] + fx * 0.4f; P0[1] = fy; P0[2] = c[2] + fz * 0.4f;
            P1[0] = P0[0] + fx * defLen; P1[1] = fy; P1[2] = P0[2] + fz * defLen;
            frameFromPoints(); estimated = est; floorY = fy;
            makeAnchor(defLen);
        }
        /** En büyük yatay zemin düzleminin yüksekliği; yoksa NaN */
        float floorHeight() {
            Plane best = null; float area = 0;
            for (Plane pl : session.getAllTrackables(Plane.class)) {
                if (pl.getType() != Plane.Type.HORIZONTAL_UPWARD_FACING || pl.getTrackingState() != TrackingState.TRACKING || pl.getSubsumedBy() != null) continue;
                float ar = pl.getExtentX() * pl.getExtentZ(); if (ar > area) { area = ar; best = pl; }
            }
            return best == null || area < 0.05f ? Float.NaN : best.getCenterPose().ty();
        }
        String reason(TrackingFailureReason r) {
            switch (r) {
                case INSUFFICIENT_LIGHT: return "ışık yetersiz";
                case EXCESSIVE_MOTION: return "telefonu daha yavaş hareket ettirin";
                case INSUFFICIENT_FEATURES: return "zeminde desen az, desenli yere tutun";
                case CAMERA_UNAVAILABLE: return "kamera başka uygulamada, onu kapatın";
                default: return "telefonu yavaşça gezdirin";
            }
        }

        /** Ekran noktasının zemindeki karşılığı: önce gerçek düzlem, yoksa en büyük yatay düzlemin yüksekliği */
        float[] floorAt(Frame fr, float x, float y) {
            for (HitResult h : fr.hitTest(x, y)) {
                Trackable t = h.getTrackable();
                if (t instanceof Plane) {
                    Plane pl = (Plane) t;
                    if (pl.getType() == Plane.Type.HORIZONTAL_UPWARD_FACING && pl.getTrackingState() == TrackingState.TRACKING && pl.getSubsumedBy() == null) {
                        hitPlane = pl; lastEst = false; return h.getHitPose().getTranslation();
                    }
                }
            }
            Plane best = null; float area = 0;
            for (Plane pl : session.getAllTrackables(Plane.class)) {
                if (pl.getType() != Plane.Type.HORIZONTAL_UPWARD_FACING || pl.getTrackingState() != TrackingState.TRACKING || pl.getSubsumedBy() != null) continue;
                float ar = pl.getExtentX() * pl.getExtentZ();
                if (ar > area) { area = ar; best = pl; }
            }
            if (best == null) {
                // düzlem yoksa: derinlik sensöründen gerçek yüzey noktası (tahmin yok)
                for (HitResult h : fr.hitTest(x, y)) {
                    if (h.getTrackable() instanceof DepthPoint) {
                        float[] q = h.getHitPose().getTranslation();
                        if (camY - q[1] > 0.25f && h.getDistance() < 8f) { hitPlane = null; return q; }
                    }
                }
                // zemin henüz bulunmadı: telefon bel hizasında varsayılır, zemin bulununca kendiliğinden düzelir
                float[] q = rayFloor(x, y, camY - 1.0f);
                lastEst = q != null; return q;
            }
            float[] p = rayFloor(x, y, best.getCenterPose().ty());
            if (p != null) hitPlane = best;
            return p;
        }
        float[] rayFloor(float x, float y, float fy) {
            float nx = 2 * x / vw - 1, ny = 1 - 2 * y / vh;
            float[] A = new float[4], B = new float[4];
            android.opengl.Matrix.multiplyMV(A, 0, inv, 0, new float[]{nx, ny, -1, 1}, 0);
            android.opengl.Matrix.multiplyMV(B, 0, inv, 0, new float[]{nx, ny, 1, 1}, 0);
            for (int i = 0; i < 3; i++) { A[i] /= A[3]; B[i] /= B[3]; }
            float dy = B[1] - A[1]; if (Math.abs(dy) < 1e-6f) return null;
            float t = (fy - A[1]) / dy; if (t <= 0 || t > 1) return null;
            float[] p = {A[0] + t * (B[0] - A[0]), fy, A[2] + t * (B[2] - A[2])};
            return Math.hypot(p[0] - A[0], p[2] - A[2]) > 25 ? null : p;
        }
        float dist2(float[] a, float[] b) { return (float) Math.hypot(a[0] - b[0], a[2] - b[2]); }

        void frameFromPoints() {
            float dx = P1[0] - P0[0], dz = P1[2] - P0[2], l = (float) Math.hypot(dx, dz);
            if (l > 0.02f) { D[0] = dx / l; D[1] = 0; D[2] = dz / l; }
            Rt[0] = -D[2]; Rt[1] = 0; Rt[2] = D[0];
            System.arraycopy(P0, 0, O, 0, 3);
        }
        boolean smoothInit;
        /** Çapadan çerçeve; küçük titremeler yumuşatılır, büyük düzeltmeler hemen uygulanır. */
        void frameFromAnchor() {
            Pose ap = anchor.getPose();
            float[] o = ap.getTranslation();
            float[] d = ap.rotateVector(new float[]{0, 0, -1}); float l = (float) Math.hypot(d[0], d[2]);
            if (l < 1e-4f) return;
            float dx = d[0] / l, dz = d[2] / l;
            float jump = (float) Math.sqrt((o[0] - O[0]) * (o[0] - O[0]) + (o[1] - O[1]) * (o[1] - O[1]) + (o[2] - O[2]) * (o[2] - O[2]));
            float k = (!smoothInit || jump > 0.3f) ? 1f : 0.15f;
            smoothInit = true;
            for (int i = 0; i < 3; i++) O[i] += (o[i] - O[i]) * k;
            D[0] += (dx - D[0]) * k; D[2] += (dz - D[2]) * k; D[1] = 0;
            float m = (float) Math.hypot(D[0], D[2]); D[0] /= m; D[2] /= m;
            Rt[0] = -D[2]; Rt[1] = 0; Rt[2] = D[0];
        }
        float laneU(int i) { return side * i * spacing; }

        void reset() {
            if (anchor != null) anchor.detach();
            anchor = null; phase = SEARCH; lane = 0; waitRing = true; paused = false; recordingNow = false;
            data = null; shownLen = 0; touches.clear(); floorSince = 0; estimated = false;
            resetAt = SystemClock.elapsedRealtime();
        }

        // ---------- tarama
        void startScan() {
            ScanData d = new ScanData(nLanes, spacing, L, side);
            d.base = base; d.noise = noise;
            data = d; lane = 0; waitRing = true; atRing = false; announcedLane = -1; paused = false; phase = SCAN;
        }

        void track(com.google.ar.core.Camera cam) {
            ScanData d = data;
            float[] c = cam.getPose().getTranslation();
            float rx = c[0] - O[0], rz = c[2] - O[2];
            float u = rx * Rt[0] + rz * Rt[2], w = rx * D[0] + rz * D[2], hgt = c[1] - O[1];
            float ui0 = laneU(lane);
            if (paused) { recordingNow = false; status = "Duraklatıldı · devam için ▶"; return; }
            if (waitRing) {
                recordingNow = false;
                float dist = (float) Math.hypot(u - ui0, w);
                long now = SystemClock.elapsedRealtime();
                if (dist < 0.35f) {
                    final int ln = lane + 1;
                    if (!atRing) atRing = true;
                    if (announcedLane != lane) {     // her hat için sadece bir kez
                        announcedLane = lane; ringAt = now;
                        ui.post(() -> { vib(80); say("Hat " + ln + " başı. Kalibrasyon deyin"); });
                    }
                    if (calibAt > ringAt) {
                        waitRing = false; atRing = false;
                    } else status = refCollecting ? "Kalibrasyon yapılıyor… sabit durun" : f("Hat %d başı: \"kalibrasyon\" deyin ya da ◎ düğmesine basın", ln);
                } else {
                    if (dist > 0.5f) atRing = false;
                    status = f("Hat %d: başlangıç halkasına gidin · %.1f m", lane + 1, dist);
                }
                return;
            }
            float off = u - ui0, tol = Math.max(0.2f, spacing * 0.6f);
            if (Math.abs(off) > tol) {
                recordingNow = false;
                final boolean left = off > 0;
                status = f("HATTAN SAPMA: %s %d cm", left ? "◀ SOLA" : "SAĞA ▶", Math.round(Math.abs(off) * 100));
                long n = SystemClock.elapsedRealtime();
                if (n - lastWarn > 4000) { lastWarn = n; ui.post(() -> { tone(440, 150); say(left ? "Sola" : "Sağa", false); }); }
                return;
            }
            recordingNow = true;
            float dv = dev();
            if (!Float.isNaN(dv) && w > -0.15f && w < L + 0.25f) d.add(lane, w, dv, u, hgt);
            status = f("Hat %d · %.2f / %.2f m · %+.1f µT", lane + 1, Math.max(0, Math.min(L, w)), L, Float.isNaN(dv) ? 0f : dv);
            if (d.maxS[lane] >= L - 0.08f) laneDone(false);
        }

        void laneDone(boolean manual) {
            ScanData d = data; d.done[lane] = true; recordingNow = false;
            final int ln = lane + 1;
            lane++;
            if (lane >= d.nLanes) { lane = d.nLanes - 1; finish(); return; }
            waitRing = true;
            final int nx = lane + 1;
            ui.post(() -> { tone(1500, 120); vib(200); say("Hat " + ln + " bitti. Başa dönün, hat " + nx); });
        }

        void finish() {
            ScanData d = data;
            if (d.count == 0) { phase = PLACED; data = null; lane = 0; ui.post(() -> toast("Hiç ölçüm kaydedilmedi")); return; }
            d.build(); phase = RESULT; recordingNow = false;
            ui.post(() -> { tone(1320, 250); vib(400); say("Tarama bitti"); panel.setData(d, null); showPanel(); });
            snapReq = true;
        }

        void capture() {
            int w = vw, h = vh;
            ByteBuffer buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
            GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf);
            int[] px = new int[w * h]; buf.asIntBuffer().get(px);
            int[] out = new int[w * h];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int c = px[y * w + x];
                out[(h - 1 - y) * w + x] = 0xff000000 | (c & 0x0000ff00) | ((c & 0xff) << 16) | ((c >> 16) & 0xff);
            }
            Bitmap full = Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888);
            final Bitmap bmp = Bitmap.createScaledBitmap(full, w / 2, h / 2, true);
            ui.post(() -> { panel.setSnapshot(bmp); showPanel(); });
        }

        // ---------- çizim
        final float[] ret = new float[3]; boolean retInit;
        void reticle(float[] p) {
            float jump = (float) Math.hypot(p[0] - ret[0], p[2] - ret[2]);
            float k = (!retInit || jump > 0.6f) ? 1f : 0.2f; retInit = true;
            for (int i = 0; i < 3; i++) ret[i] += (p[i] - ret[i]) * k;
            O[0] = ret[0]; O[1] = ret[1]; O[2] = ret[2]; D[0] = 0; D[2] = -1; Rt[0] = 1; Rt[2] = 0;
            ring(0, 0, .10f, .15f, .005f, 1, 1, 1, .95f); quadUV(-.2f, -.008f, .2f, .008f, .005f, 1, 1, 1, .95f); quadUV(-.008f, -.2f, .008f, .2f, .005f, 1, 1, 1, .95f);
        }

        void drawLanes(float len, ScanData d) {
            int n = d != null ? d.nLanes : nLanes;
            float hw = 0.06f;
            for (int i = 0; i < n; i++) {
                float u = laneU(i);
                strip(u, 0, len, hw + .012f, .002f, 0.08f, 0.08f, 0.08f, .75f);
                strip(u, 0, len, hw, .003f, 1, 1, 1, .85f);
                arrow(u, len, .004f, 1, 1, 1, .9f);
                if (d != null) {
                    float R = d.range(1f);
                    for (int r = 0; r < d.rows; r += 2) {
                        int c = d.cnt[i][r] + (r + 1 < d.rows ? d.cnt[i][r + 1] : 0);
                        if (c == 0) continue;
                        float sv = d.sum[i][r] + (r + 1 < d.rows ? d.sum[i][r + 1] : 0);
                        int col = ScanData.color(sv / c, R);
                        strip(u, r * ScanData.BIN - .025f, Math.min(len, (r + 2) * ScanData.BIN), hw + .01f, .004f,
                                Color.red(col) / 255f, Color.green(col) / 255f, Color.blue(col) / 255f, .95f);
                    }
                }
                boolean cur = d != null ? (i == lane && phase == SCAN) : i == 0;
                if (cur && (d == null || waitRing)) ring(u, 0, .12f, .16f, .006f, 0.95f, 0.76f, 0.3f, 1f);
                else if (cur) ring(u, 0, .12f, .16f, .006f, 0.16f, 0.85f, 0.27f, 1f);
                else ring(u, 0, .12f, .15f, .005f, 1, 1, 1, .8f);
            }
        }

        void drawHeat() {
            ScanData d = data; if (d == null || d.grid == null) return;
            int n = d.nLanes, cols = n * 3, rws = Math.max(2, Math.min(60, d.rows));
            float W = d.width(), uMin = side > 0 ? -spacing / 2 : -(W - spacing / 2), R = d.range(1f);
            for (int ci = 0; ci < cols; ci++) for (int rj = 0; rj < rws; rj++) {
                float x0 = uMin + W * ci / cols, x1 = uMin + W * (ci + 1) / cols;
                float w0 = L * rj / rws, w1 = L * (rj + 1) / rws;
                float v = d.at((ci + .5f) / cols * n - .5f, (rj + .5f) / rws * (d.rows - 1));
                int col = ScanData.color(v, R);
                quadUV(x0, w0, x1, w1, .003f, Color.red(col) / 255f, Color.green(col) / 255f, Color.blue(col) / 255f, .65f);
            }
            for (int k = 0; k <= n; k++) { float x = uMin + W * k / n; quadUV(x - .006f, 0, x + .006f, L, .005f, 1, 1, 1, .9f); }
            quadUV(uMin, -.006f, uMin + W, .006f, .005f, 1, 1, 1, .9f);
            quadUV(uMin, L - .006f, uMin + W, L + .006f, .005f, 1, 1, 1, .9f);
        }

        /** Bulunan zemin düzlemlerini soluk göster (zemin bulundu mu belli olsun) */
        void drawPlanes() {
            for (Plane pl : session.getAllTrackables(Plane.class)) {
                if (pl.getType() != Plane.Type.HORIZONTAL_UPWARD_FACING || pl.getTrackingState() != TrackingState.TRACKING || pl.getSubsumedBy() != null) continue;
                FloatBuffer poly = pl.getPolygon(); Pose cp = pl.getCenterPose();
                int m = poly.limit() / 2; if (m < 3) continue;
                float[] c = cp.getTranslation(), prev = null, first = null;
                for (int i = 0; i <= m; i++) {
                    int k = (i % m) * 2;
                    float[] q = cp.transformPoint(new float[]{poly.get(k), 0, poly.get(k + 1)});
                    if (prev != null) { raw(c, .9f, .95f, 1, .12f); raw(prev, .9f, .95f, 1, .12f); raw(q, .9f, .95f, 1, .12f); }
                    prev = q; if (first == null) first = q;
                }
            }
        }
        /** ARCore'un yakaladığı noktalar: sarı noktalar çoğaldıkça zemin tanınıyor demektir */
        void drawFeatures(Frame fr) {
            try (PointCloud pc = fr.acquirePointCloud()) {
                FloatBuffer pts = pc.getPoints(); int n = Math.min(400, pts.limit() / 4);
                for (int i = 0; i < n; i++) {
                    float x = pts.get(i * 4), y = pts.get(i * 4 + 1), z = pts.get(i * 4 + 2), c = pts.get(i * 4 + 3);
                    if (c < 0.3f) continue; float r = 0.008f;
                    float[] a = {x - r, y, z - r}, b = {x + r, y, z - r}, d = {x + r, y, z + r}, e = {x - r, y, z + r};
                    raw(a, 1, .85f, .2f, .9f); raw(b, 1, .85f, .2f, .9f); raw(d, 1, .85f, .2f, .9f);
                    raw(a, 1, .85f, .2f, .9f); raw(d, 1, .85f, .2f, .9f); raw(e, 1, .85f, .2f, .9f);
                }
            } catch (Exception ignored) {}
        }
        void raw(float[] p, float r, float g, float b, float a) {
            if (bn + 7 > batch.length) return;
            batch[bn++] = p[0]; batch[bn++] = p[1] + .001f; batch[bn++] = p[2]; batch[bn++] = r; batch[bn++] = g; batch[bn++] = b; batch[bn++] = a;
        }
        void strip(float u, float w0, float w1, float hw, float h, float r, float g, float b, float a) { quadUV(u - hw, w0, u + hw, w1, h, r, g, b, a); }
        void quadUV(float u0, float w0, float u1, float w1, float h, float r, float g, float b, float a) {
            vx(u0, w0, h, r, g, b, a); vx(u1, w0, h, r, g, b, a); vx(u1, w1, h, r, g, b, a);
            vx(u0, w0, h, r, g, b, a); vx(u1, w1, h, r, g, b, a); vx(u0, w1, h, r, g, b, a);
        }
        void arrow(float u, float w, float h, float r, float g, float b, float a) {
            vx(u - .13f, w - .02f, h, r, g, b, a); vx(u + .13f, w - .02f, h, r, g, b, a); vx(u, w + .2f, h, r, g, b, a);
        }
        void ring(float u, float w, float r0, float r1, float h, float r, float g, float b, float a) {
            for (int i = 0; i < 28; i++) {
                float c0 = COS[i], s0 = SIN[i], c1 = COS[i + 1], s1 = SIN[i + 1];
                vx(u + c0 * r0, w + s0 * r0, h, r, g, b, a); vx(u + c0 * r1, w + s0 * r1, h, r, g, b, a); vx(u + c1 * r1, w + s1 * r1, h, r, g, b, a);
                vx(u + c0 * r0, w + s0 * r0, h, r, g, b, a); vx(u + c1 * r1, w + s1 * r1, h, r, g, b, a); vx(u + c1 * r0, w + s1 * r0, h, r, g, b, a);
            }
        }
        /** Yerel (yanal u, ileri w, yükseklik h) noktayı doğrudan tampona yazar; her karede çöp üretmez. */
        void vx(float u, float w, float h, float r, float g, float b, float a) {
            if (bn + 7 > batch.length) return;
            batch[bn++] = O[0] + Rt[0] * u + D[0] * w; batch[bn++] = O[1] + h; batch[bn++] = O[2] + Rt[2] * u + D[2] * w;
            batch[bn++] = r; batch[bn++] = g; batch[bn++] = b; batch[bn++] = a;
        }
        void flush() {
            if (bn == 0) return;
            vbuf.clear(); vbuf.put(batch, 0, bn);
            GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            GLES20.glUseProgram(lnProg);
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(lnProg, "uVP"), 1, false, vp, 0);
            int ap = GLES20.glGetAttribLocation(lnProg, "aPos"), ac = GLES20.glGetAttribLocation(lnProg, "aCol");
            vbuf.position(0); GLES20.glEnableVertexAttribArray(ap); GLES20.glVertexAttribPointer(ap, 3, GLES20.GL_FLOAT, false, 28, vbuf);
            vbuf.position(3); GLES20.glEnableVertexAttribArray(ac); GLES20.glVertexAttribPointer(ac, 4, GLES20.GL_FLOAT, false, 28, vbuf);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, bn / 7);
            GLES20.glDisableVertexAttribArray(ap); GLES20.glDisableVertexAttribArray(ac);
            GLES20.glDisable(GLES20.GL_BLEND);
        }
        void drawBackground() {
            GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glDepthMask(false); GLES20.glDisable(GLES20.GL_BLEND);
            GLES20.glUseProgram(bgProg);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, bgTex);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(bgProg, "uTex"), 0);
            int ap = GLES20.glGetAttribLocation(bgProg, "aPos"), at = GLES20.glGetAttribLocation(bgProg, "aTex");
            quad.position(0); tex.position(0);
            GLES20.glEnableVertexAttribArray(ap); GLES20.glVertexAttribPointer(ap, 2, GLES20.GL_FLOAT, false, 0, quad);
            GLES20.glEnableVertexAttribArray(at); GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, tex);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            GLES20.glDisableVertexAttribArray(ap); GLES20.glDisableVertexAttribArray(at);
        }
        FloatBuffer fb(float[] a) { FloatBuffer b = ByteBuffer.allocateDirect(a.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer(); b.put(a); b.position(0); return b; }
        int prog(String vs, String fs) {
            int p = GLES20.glCreateProgram();
            for (int i = 0; i < 2; i++) { int s = GLES20.glCreateShader(i == 0 ? GLES20.GL_VERTEX_SHADER : GLES20.GL_FRAGMENT_SHADER); GLES20.glShaderSource(s, i == 0 ? vs : fs); GLES20.glCompileShader(s); GLES20.glAttachShader(p, s); }
            GLES20.glLinkProgram(p); return p;
        }
    }
}
