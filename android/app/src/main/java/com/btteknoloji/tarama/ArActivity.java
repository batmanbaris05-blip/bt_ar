package com.btteknoloji.tarama;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.hardware.*;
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
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Tarama akışı (yerin tanınmasına bağlı değil, hatlar asla kaybolmaz):
 * Halkaya basınca fotoğraf kendiliğinden çekilir, hatlar üstüne çizilir (aralık/uzunluk elle ayarlanır).
 * İlk başta bir kez kalibrasyon. Yürüyüş arka kameranın hareket takibiyle ölçülür; hat sonunda "tıt".
 */
public class ArActivity extends Activity implements SensorEventListener {
    static final int CAMERA = 0, PHOTO = 1, DRAWN = 2, SCAN = 3, RESULT = 4;
    static final int WAIT_CAL = 0, CAL = 1, WALK = 2, GOTO = 3;
    static final Locale TR = new Locale("tr", "TR");
    static String f(String fmt, Object... a) { return String.format(TR, fmt, a); }

    // ---- ayarlar
    int nLanes = 4, side = 1; float spacing = 0.5f, laneLen = 3f, stepLen = 0.55f;
    boolean guideOn = false, beepOn = false;
    // ---- görünümler
    GLSurfaceView gl; ImageView photoView; LaneView lanes; GroundRefView refView;
    TextView pillHat, segL, segR, statusTxt, lenTxt, startLbl, heardTxt, retakeBtn, captureBtn;
    Ui.RoundButton micBtn, btnRef, btnStart, btnNext;
    LinearLayout camBar, bottom; AnalysisPanel panel;
    // ---- kamera
    Session session; boolean installRequested; volatile boolean snapReq; Bitmap photo;
    // ---- sensörler
    SensorManager sm; Sensor mag, stepSensor;
    volatile float smooth, base = Float.NaN, noise = 0; volatile boolean has; volatile long lastRead;
    boolean refCollecting; final ArrayList<Float> refList = new ArrayList<>(); long refT0, refShowUntil;
    long lastTick, lastSample;
    TextToSpeech tts; boolean ttsOk;
    VoiceCommands voice; boolean voiceWanted = true;
    // ---- tarama durumu (hepsi ana iş parçacığında)
    int phase = CAMERA, lane = 0, laneState = WAIT_CAL; boolean paused, calibrated, originSet;
    volatile boolean camTrack; final float[] camP = new float[3], camF = {0, 0, -1};
    final float[] O = new float[3], D = {0, 0, -1}, Rv = {1, 0, 0}, laneO = new float[3];
    float maxS, curS, curOff; long lastWarn;
    ScanData data;
    final ArrayList<float[]> live = new ArrayList<>();   // yürüyen hat: {ilerleme 0..1, değer}
    float progress;
    Handler ui = new Handler(Looper.getMainLooper());

    int dp(float v) { return Ui.dp(this, v); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
        stepSensor = sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR);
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
        photoView = new ImageView(this); photoView.setScaleType(ImageView.ScaleType.FIT_XY); photoView.setVisibility(View.GONE);
        root.addView(photoView, new FrameLayout.LayoutParams(-1, -1));
        lanes = new LaneView(this);
        root.addView(lanes, new FrameLayout.LayoutParams(-1, -1));
        refView = new GroundRefView(this); refView.setVisibility(View.GONE);
        root.addView(refView, new FrameLayout.LayoutParams(-1, -1));

        // ---- üst
        LinearLayout top = new LinearLayout(this); top.setOrientation(LinearLayout.VERTICAL);
        top.setPadding(dp(16), dp(34), dp(16), 0);
        FrameLayout tr = new FrameLayout(this);
        pillHat = Ui.pillText(this, "", Ui.DARK, Color.WHITE, 0);
        tr.addView(pillHat, new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));
        micBtn = new Ui.RoundButton(this, Ui.RoundButton.MIC, 44);
        tr.addView(micBtn, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        Ui.RoundButton close = new Ui.RoundButton(this, Ui.RoundButton.CLOSE, 44);
        tr.addView(close, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL));
        top.addView(tr);
        LinearLayout seg = new LinearLayout(this); seg.setBackground(Ui.pill(this, Ui.DARK, 0));
        segL = Ui.pillText(this, "Soldan başla", Ui.GOLD, 0xFF1A1410, 0);
        segR = Ui.pillText(this, "Sağdan başla", 0, Color.WHITE, 0);
        seg.addView(segL); seg.addView(segR);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2); slp.gravity = Gravity.CENTER_HORIZONTAL; slp.topMargin = dp(12);
        top.addView(seg, slp);
        heardTxt = Ui.pillText(this, "", 0xCC201813, Ui.GOLD, 0); heardTxt.setTextSize(14); heardTxt.setVisibility(View.GONE);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2); hlp.gravity = Gravity.CENTER_HORIZONTAL; hlp.topMargin = dp(10);
        top.addView(heardTxt, hlp);
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // ---- alt
        LinearLayout lower = new LinearLayout(this); lower.setOrientation(LinearLayout.VERTICAL);
        captureBtn = Ui.pillText(this, "📷  Alanı çek", Ui.GOLD, 0xFF1A1410, 0); captureBtn.setTextSize(20);
        captureBtn.setPadding(dp(34), dp(14), dp(34), dp(14));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2); clp.gravity = Gravity.CENTER_HORIZONTAL; clp.bottomMargin = dp(14);
        lower.addView(captureBtn, clp);
        retakeBtn = Ui.pillText(this, "📷  Yeniden çek", Ui.DARK, Color.WHITE, 0);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-2, -2); rlp.gravity = Gravity.CENTER_HORIZONTAL; rlp.bottomMargin = dp(10);
        lower.addView(retakeBtn, rlp);
        camBar = new LinearLayout(this); camBar.setGravity(Gravity.CENTER);
        TextView anaBtn = Ui.pillText(this, "Analiz", Ui.GOLD, 0xFF1A1410, 0);
        TextView newBtn = Ui.pillText(this, "Yeni tarama", Ui.DARK, Ui.GOLD, Ui.GOLD);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2); cl.setMargins(dp(6), 0, dp(6), dp(18));
        camBar.addView(anaBtn, cl); camBar.addView(newBtn, cl);
        lower.addView(camBar);
        bottom = new LinearLayout(this); bottom.setOrientation(LinearLayout.VERTICAL); bottom.setBackgroundColor(Ui.DARK);
        bottom.setPadding(dp(12), dp(12), dp(12), dp(18));
        LinearLayout st = new LinearLayout(this); st.setGravity(Gravity.CENTER);
        statusTxt = Ui.text(this, "", 16, Color.WHITE, true); statusTxt.setGravity(Gravity.CENTER); statusTxt.setLines(2);
        statusTxt.setFontFeatureSettings("tnum");
        lenTxt = Ui.text(this, "", 16, Color.WHITE, true); lenTxt.setGravity(Gravity.END | Gravity.CENTER_VERTICAL); lenTxt.setFontFeatureSettings("tnum");
        st.addView(statusTxt, new LinearLayout.LayoutParams(0, -2, 1f)); st.addView(lenTxt, new LinearLayout.LayoutParams(dp(78), -2));
        bottom.addView(st);
        LinearLayout btns = new LinearLayout(this); btns.setPadding(0, dp(10), 0, 0);
        btnRef = new Ui.RoundButton(this, Ui.RoundButton.TARGET, 56);
        btnStart = new Ui.RoundButton(this, Ui.RoundButton.PLAY, 72);
        btnNext = new Ui.RoundButton(this, Ui.RoundButton.NEXT, 56);
        startLbl = Ui.text(this, "Başlat", 15, Color.WHITE, true);
        btns.addView(col(btnRef, Ui.text(this, "Kalibrasyon", 13, 0xFFCCCCCC, true)), new LinearLayout.LayoutParams(0, -2, 1f));
        btns.addView(col(btnStart, startLbl), new LinearLayout.LayoutParams(0, -2, 1f));
        btns.addView(col(btnNext, Ui.text(this, "Hat bitti", 15, Color.WHITE, true)), new LinearLayout.LayoutParams(0, -2, 1f));
        bottom.addView(btns);
        lower.addView(bottom);
        root.addView(lower, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        panel = new AnalysisPanel(this, new AnalysisPanel.Listener() {
            public void onBack() { panel.setVisibility(View.GONE); }
            public void onNew() { panel.setVisibility(View.GONE); newScan(); }
            public void onShowCamera() { panel.setVisibility(View.GONE); }
            public void onSave() { save(); }
        });
        panel.setVisibility(View.GONE);
        root.addView(panel, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        close.setOnClickListener(v -> finish());
        micBtn.setOnClickListener(v -> toggleVoice());
        pillHat.setOnClickListener(v -> { if (phase <= DRAWN) settings(); else toast("Tarama sırasında ayar değişmez"); });
        segL.setOnClickListener(v -> setSide(1));
        segR.setOnClickListener(v -> setSide(-1));
        captureBtn.setOnClickListener(v -> capture());
        retakeBtn.setOnClickListener(v -> retake());
        btnRef.setOnClickListener(v -> calibrateCmd());
        btnStart.setOnClickListener(v -> onStartBtn());
        btnNext.setOnClickListener(v -> { if (phase == SCAN && laneState == WALK) endLane(); else toast("Önce kalibrasyon yapıp yürümeye başlayın"); });
        anaBtn.setOnClickListener(v -> showPanel());
        newBtn.setOnClickListener(v -> newScan());

        voice = new VoiceCommands(this, new VoiceCommands.Listener() {
            public void onHeard(String t) { onVoice(t); }
            public boolean isTalking() { return tts != null && tts.isSpeaking(); }
        });
        ui.post(uiTick);
        ui.post(this::settings);
    }

    LinearLayout col(View b, TextView l) {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        c.addView(b); l.setPadding(0, dp(4), 0, 0); c.addView(l); return c;
    }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    void settings() {
        new SettingsSheet(this, nLanes, spacing, laneLen, stepLen, guideOn, beepOn, (n, sp, len, stp, g, bp) -> {
            nLanes = n; spacing = sp; laneLen = len; stepLen = stp; guideOn = g; beepOn = bp; lanes.invalidate();
        }).show();
    }
    void setSide(int s) {
        if (phase >= SCAN) { toast("Tarama başladı, yön değişmez"); return; }
        side = s;
        segL.setBackground(s > 0 ? Ui.pill(this, Ui.GOLD, 0) : null); segL.setTextColor(s > 0 ? 0xFF1A1410 : Color.WHITE);
        segR.setBackground(s < 0 ? Ui.pill(this, Ui.GOLD, 0) : null); segR.setTextColor(s < 0 ? 0xFF1A1410 : Color.WHITE);
        lanes.invalidate();
    }

    // =================================================================== fotoğraf
    void capture() {
        if (session == null) { toast("Kamera açılmadı"); return; }
        snapReq = true;
    }
    void onPhoto(Bitmap b) {
        photo = b; photoView.setImageBitmap(b); photoView.setVisibility(View.VISIBLE);
        Beeper.tone(1000, 60);
    }
    void retake() {
        if (phase >= SCAN) return;
        photoView.setVisibility(View.GONE); phase = CAMERA; lanes.reset();
    }
    void newScan() {
        data = null; lane = 0; laneState = WAIT_CAL; paused = false; live.clear(); originSet = false;
        retake();
    }

    // =================================================================== tarama
    void onStartBtn() {
        switch (phase) {
            case CAMERA: case PHOTO: toast("Halkaya basıp parmağınızı ileri sürükleyin"); break;
            case DRAWN: startScan(); break;
            case SCAN:
                if (laneState == WALK) setPaused(!paused);
                else if (laneState == GOTO) startWalk();
                else calibrateCmd();
                break;
            case RESULT: showPanel(); break;
        }
    }
    void startScan() {
        data = new ScanData(nLanes, spacing, laneLen, side);
        lane = 0; paused = false; live.clear(); phase = SCAN; originSet = false;
        if (!calibrated) { laneState = WAIT_CAL; startRef(); }
        else laneState = GOTO;
    }
    void calibrateCmd() {
        if (phase == DRAWN) { startScan(); return; }
        if (phase == SCAN && laneState == WALK) { toast("Yürürken kalibrasyon yapılmaz"); return; }
        startRef();
    }
    /** Hat başında yürüyüşü başlat; yol yönü ilk hatta kameranın baktığı yönden alınır */
    void startWalk() {
        if (!camTrack) { toast("Kamera takip etmiyor: telefonu yola doğru tutup biraz gezdirin"); return; }
        synchronized (camP) {
            if (!originSet) {
                System.arraycopy(camP, 0, O, 0, 3);
                float l = (float) Math.hypot(camF[0], camF[2]); D[0] = camF[0] / l; D[1] = 0; D[2] = camF[2] / l;
                Rv[0] = -D[2]; Rv[1] = 0; Rv[2] = D[0]; originSet = true;
            }
            System.arraycopy(camP, 0, laneO, 0, 3);
        }
        laneState = WALK; live.clear(); paused = false; maxS = 0; curS = 0; progress = 0;
        Beeper.tone(1200, 150); vib(80);
        say("Yürüyün");
    }
    void setPaused(boolean p) { paused = p; }
    /** Kameranın konumundan: bu hattaki ilerleme (m) ve hattan yana sapma (m) */
    void laneCoords() {
        float x, z; synchronized (camP) { x = camP[0]; z = camP[2]; }
        curS = (x - laneO[0]) * D[0] + (z - laneO[2]) * D[2];
        float ix = O[0] + Rv[0] * side * lane * spacing, iz = O[2] + Rv[2] * side * lane * spacing;
        curOff = (x - ix) * Rv[0] + (z - iz) * Rv[2];
    }
    float distToLaneStart(int i) {
        float x, z; synchronized (camP) { x = camP[0]; z = camP[2]; }
        float ix = O[0] + Rv[0] * side * i * spacing, iz = O[2] + Rv[2] * side * i * spacing;
        return (float) Math.hypot(x - ix, z - iz);
    }

    void endLane() {
        if (phase != SCAN || laneState != WALK) return;
        for (float[] q : live) data.add(lane, q[0] * laneLen, q[1], side * lane * spacing, 0.9f);
        data.done[lane] = true;
        Beeper.tone(1500, 160); vib(250);
        int ln = lane + 1;
        lane++; live.clear(); progress = 0; maxS = 0;
        if (lane >= nLanes) { lane = nLanes - 1; finishScan(); return; }
        laneState = GOTO;
        say("Hat " + ln + " bitti. Başa dönün");
    }
    void finishScan() {
        if (data.count == 0) { toast("Hiç ölçüm yok"); phase = DRAWN; data = null; lane = 0; return; }
        data.base = base; data.noise = noise;
        data.build(); phase = RESULT;
        Beeper.tone(1320, 250);
        say("Tarama bitti");
        lanes.invalidate();
        panel.setData(data, composeMap());
        showPanel();
    }
    Bitmap composeMap() {
        if (photo == null) return null;
        Bitmap b = Bitmap.createBitmap(photo.getWidth(), photo.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b); c.drawBitmap(photo, 0, 0, null);
        float sc = photo.getWidth() / (float) Math.max(1, lanes.getWidth());
        c.scale(sc, sc); lanes.draw(c);
        return b;
    }
    void showPanel() { if (data != null && data.grid != null) panel.setVisibility(View.VISIBLE); }
    @Override public void onBackPressed() { if (panel.getVisibility() == View.VISIBLE) panel.setVisibility(View.GONE); else super.onBackPressed(); }

    // ---- kalibrasyon (zemin referansı)
    void startRef() {
        if (refCollecting) return;
        if (mag == null || !has || SystemClock.elapsedRealtime() - lastRead > 1000) { toast("Manyetik sensör verisi yok"); return; }
        synchronized (refList) { refList.clear(); }
        refT0 = SystemClock.elapsedRealtime(); refCollecting = true;
        if (phase == SCAN && laneState != WALK) laneState = CAL;
        refView.mode = 1; refView.setVisibility(View.VISIBLE);
    }
    void finishRef() {
        refCollecting = false;
        float s = 0, s2 = 0; int n;
        synchronized (refList) { n = refList.size(); for (float v : refList) { s += v; s2 += v * v; } }
        if (n < 10) { refView.setVisibility(View.GONE); if (phase == SCAN) laneState = calibrated ? GOTO : WAIT_CAL; toast("Ölçüm alınamadı, tekrar deneyin"); return; }
        float m = s / n; base = m; noise = (float) Math.sqrt(Math.max(0, s2 / n - m * m));
        refView.mode = 2; refView.value = m; refView.noise = noise; refShowUntil = SystemClock.elapsedRealtime() + 1500;
        calibrated = true; Beeper.tone(1200, 120);
        if (phase == SCAN && lane == 0 && laneState != WALK) { laneState = GOTO; startWalk(); }
    }

    // =================================================================== döngü
    long lastTextUpd;
    static void setT(TextView t, String s) { if (!s.contentEquals(t.getText())) t.setText(s); }
    Runnable uiTick = new Runnable() { public void run() {
        long now = SystemClock.elapsedRealtime();
        if (refCollecting) { refView.progress = Math.min(1f, (now - refT0) / 3000f); refView.invalidate(); if (now - refT0 >= 3000) finishRef(); }
        else if (refView.mode == 2 && now > refShowUntil) { refView.mode = 0; refView.setVisibility(View.GONE); }

        if (phase == SCAN && laneState == WALK && camTrack && !paused) {
            laneCoords();
            if (curS > maxS) maxS = curS;
            progress = Math.max(0, Math.min(1f, maxS / laneLen));
            if (maxS >= laneLen) endLane();
            else if (Math.abs(curOff) > Math.max(0.25f, spacing * 0.6f) && now - lastWarn > 3000) { lastWarn = now; vib(60); }
            lanes.invalidate();
        }
        if (phase == SCAN && laneState == GOTO && originSet && camTrack) {
            float dd = distToLaneStart(lane);
            float hd = camF[0] * D[0] + camF[2] * D[2];
            if (dd < 0.35f && hd > 0.6f) startWalk();
        }

        String s;
        switch (phase) {
            case CAMERA: case PHOTO: s = "Alanı ekrana sığdırın, halkaya basıp parmağınızı ileri sürükleyin"; break;
            case DRAWN: s = "Kenardaki ↔ ile aralığı, uçtaki ● ile uzunluğu ayarlayın. Hazırsa 1. hattın başında ▶"; break;
            case SCAN:
                if (laneState == CAL || refCollecting) s = "Kalibrasyon… telefonu sabit tutun";
                else if (laneState == WAIT_CAL) s = "1. hattın başında \"kalibrasyon\" deyin ya da ◎";
                else if (!camTrack) s = "Kamera takibi yok: telefonu yola doğru tutup yavaşça gezdirin";
                else if (laneState == GOTO) s = originSet ? f("Hat %d başına gidin · %.1f m (varınca kendiliğinden başlar)", lane + 1, distToLaneStart(lane)) : "1. hattın başında ▶ basın";
                else if (paused) s = "Duraklatıldı · devam için ▶";
                else {
                    float d = has && !Float.isNaN(base) ? smooth - base : 0;
                    s = f("Hat %d · %.1f / %.0f m · %+.1f µT", lane + 1, Math.max(0, curS), laneLen, d)
                            + (Math.abs(curOff) > Math.max(0.25f, spacing * 0.6f) ? (curOff > 0 ? "\n◀ SOLA kayın" : "\nSAĞA kayın ▶") : "");
                }
                break;
            default: s = "Tarama bitti";
        }
        if (mag == null) s = "Bu telefonda manyetik sensör yok";
        if (now - lastTextUpd > 250) { lastTextUpd = now; setT(statusTxt, s); }
        setT(lenTxt, phase >= PHOTO ? f("%.0f m", laneLen) : "");
        setT(pillHat, f("Hat %d / %d", Math.min(nLanes, lane + 1), nLanes) + (phase <= DRAWN ? "  ›" : ""));
        captureBtn.setVisibility(View.GONE);
        retakeBtn.setVisibility(phase == PHOTO || phase == DRAWN ? View.VISIBLE : View.GONE);
        boolean panelOn = panel.getVisibility() == View.VISIBLE;
        camBar.setVisibility(phase == RESULT && !panelOn ? View.VISIBLE : View.GONE);
        bottom.setVisibility(phase == RESULT ? View.GONE : View.VISIBLE);
        btnStart.setFilled(phase == DRAWN || (phase == SCAN && (laneState == WAIT_CAL || laneState == GOTO)));
        btnStart.setIcon(phase == SCAN && laneState == WALK && !paused ? Ui.RoundButton.PAUSE : Ui.RoundButton.PLAY);
        setT(startLbl, phase == SCAN && laneState == WALK ? (paused ? "Devam" : "Duraklat") : "Başlat");
        btnRef.setFilled(refCollecting);
        ui.postDelayed(this, 100);
    }};

    // =================================================================== ses / sesli komut
    void say(String t) {
        if (!guideOn || !ttsOk) return;
        if (voice != null) voice.muteFor(2500 + t.length() * 70L);
        tts.speak(t, TextToSpeech.QUEUE_ADD, null, "bt" + SystemClock.elapsedRealtime());
    }
    void vib(long ms) { Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE); if (v != null) v.vibrate(ms); }

    void toggleVoice() {
        if (voice.isOn()) { voiceWanted = false; voice.stop(); micBtn.setOff(true); toast("Sesli komut kapalı"); return; }
        voiceWanted = true;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 2); return;
        }
        startVoice(true);
    }
    void startVoice(boolean tell) {
        if (!VoiceCommands.available(this)) { micBtn.setOff(true); if (tell) toast("Bu telefonda ses tanıma yok"); return; }
        voice.start(); micBtn.setOff(false);
        if (tell) toast("Sesli komut açık: \"çek\", \"kalibrasyon\", \"bitti\", \"dur\", \"devam\"");
    }
    static boolean word(String heard, String... stems) {
        for (String tok : heard.split("[^\\p{L}]+")) for (String st : stems) if (!tok.isEmpty() && tok.startsWith(st)) return true;
        return false;
    }
    void onVoice(String t) {
        String c = null;
        if (word(t, "yeniden") && word(t, "çek", "cek", "çiz", "ciz")) {
            c = "Yeniden"; retake();
        } else if (word(t, "kalibr", "referans", "sıfırla", "sifirla", "toprak")) {
            c = "Kalibrasyon"; calibrateCmd();
        } else if (word(t, "başla", "basla", "start") && phase == SCAN && laneState == GOTO) {
            c = "Başla"; startWalk();
        } else if (word(t, "bitti", "sonraki", "geç", "gec", "atla")) {
            if (phase == SCAN && laneState == WALK) { c = "Hat bitti"; endLane(); }
        } else if (word(t, "dur", "bekle", "duraklat", "stop")) {
            if (phase == SCAN && laneState == WALK) { c = "Dur"; setPaused(true); }
        } else if (word(t, "devam", "başla", "basla", "start")) {
            if (phase == SCAN && laneState == WALK) { c = "Devam"; setPaused(false); } else if (phase == DRAWN) { c = "Başlat"; startScan(); }
        } else if (word(t, "analiz", "sonuç", "sonuc")) {
            c = "Analiz"; showPanel();
        } else if (word(t, "yeniden") && word(t, "çek", "cek", "çiz", "ciz")) {
            c = "Yeniden"; retake();
        }
        if (c == null) return;
        Beeper.tone(1000, 60);
        heardTxt.setText("🎤 " + c); heardTxt.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideHeard); ui.postDelayed(hideHeard, 2000);
    }
    final Runnable hideHeard = () -> heardTxt.setVisibility(View.GONE);

    // =================================================================== sensörler
    @Override public void onSensorChanged(SensorEvent e) {
        float t = (float) Math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]);
        long now = SystemClock.elapsedRealtime();
        lastRead = now;
        smooth = !has ? t : smooth * 0.7f + t * 0.3f; has = true;
        if (refCollecting) synchronized (refList) { refList.add(t); }
        if (phase == SCAN && laneState == WALK && !paused && camTrack && !Float.isNaN(base) && now - lastSample >= 40) {
            lastSample = now;
            float d = smooth - base;
            laneCoords();
            if (curS < -0.1f) return;
            live.add(new float[]{Math.max(0, Math.min(1f, curS / laneLen)), d});
            float a = Math.abs(d), thr = Math.max(2f, noise * 3);
            if (beepOn && a > thr && now - lastTick > Math.max(90, 700 - a * 30)) { lastTick = now; Beeper.tone(600 + Math.min(a, 20) * 60, 55); }
        }
    }
    @Override public void onAccuracyChanged(Sensor s, int a) {}

    // =================================================================== kaydet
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

    // =================================================================== yaşam döngüsü
    boolean askedPerm, stepActive;
    @Override protected void onResume() {
        super.onResume();
        if (mag != null) sm.registerListener(this, mag, SensorManager.SENSOR_DELAY_GAME);
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            if (!askedPerm) {
                askedPerm = true;
                ArrayList<String> p = new ArrayList<>();
                p.add(Manifest.permission.CAMERA); p.add(Manifest.permission.RECORD_AUDIO);
                requestPermissions(p.toArray(new String[0]), 1);
            }
            if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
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
                c.setPlaneFindingMode(Config.PlaneFindingMode.DISABLED);
                c.setUpdateMode(Config.UpdateMode.LATEST_CAMERA_IMAGE);
                c.setFocusMode(Config.FocusMode.AUTO);
                session.configure(c);
            }
            session.resume(); gl.onResume();
        } catch (Exception e) { toast("Kamera açılamadı: " + e.getClass().getSimpleName()); }
    }
    @Override public void onRequestPermissionsResult(int rc, String[] p, int[] r) {
        if (rc == 2) { if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) startVoice(true); else micBtn.setOff(true); }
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

    // =================================================================== hat çizimi (ekrana sabit)
    class LaneView extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); final Path path = new Path();
        float dx, dy, gapPx = -1, topK = 0.5f; boolean drawn; int mode; float lx, ly;
        static final int NONE = 0, NEW = 1, END = 2, SPREAD_BOT = 3, SPREAD_TOP = 4;
        LaneView(Context c) { super(c); }
        void reset() { drawn = false; mode = NONE; gapPx = -1; topK = 0.5f; invalidate(); }
        float d() { return getResources().getDisplayMetrics().density; }
        float gap() {
            if (gapPx < 0) gapPx = Math.min(getWidth() * 0.2f, getWidth() * 0.78f / Math.max(1, nLanes - 1));
            return gapPx;
        }
        float baseY() { return getHeight() * 0.70f; }
        float[] startOf(int col) { float g = gap(), x0 = getWidth() / 2f - g * (nLanes - 1) / 2f; return new float[]{x0 + col * g, baseY()}; }
        float[] endOf(int col) {
            float[] s = startOf(col); float cx = getWidth() / 2f;
            return new float[]{cx + dx + (s[0] - cx) * topK, baseY() + dy};
        }
        int colOf(int laneIdx) { return side > 0 ? laneIdx : nLanes - 1 - laneIdx; }
        int laneAt(int col) { return side > 0 ? col : nLanes - 1 - col; }
        boolean near(float x, float y, float[] q) { return Math.hypot(x - q[0], y - q[1]) < 38 * d(); }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (phase > DRAWN) return false;
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (phase == CAMERA) { capture(); phase = PHOTO; }   // halkaya basınca fotoğraf kendiliğinden
                    mode = NEW;
                    if (drawn) {
                        float[] ec = {getWidth() / 2f + dx, baseY() + dy};
                        if (near(x, y, ec)) mode = END;
                        else if (near(x, y, endOf(0)) || near(x, y, endOf(nLanes - 1))) mode = SPREAD_TOP;
                        else if (near(x, y, startOf(0)) || near(x, y, startOf(nLanes - 1))) mode = SPREAD_BOT;
                    }
                    lx = x; ly = y; return true;
                case MotionEvent.ACTION_MOVE: {
                    float mx = x - lx, my = y - ly; float cx = getWidth() / 2f;
                    if (mode == NEW) { dx = mx; dy = Math.min(-dp(40), my); drawn = true; }
                    else if (mode == END) { dx += mx; dy = Math.min(-dp(40), dy + my); lx = x; ly = y; }
                    else if (mode == SPREAD_BOT) {
                        float sgn = x > cx ? 1 : -1;
                        gapPx = Math.max(dp(18), Math.min(getWidth() * 0.9f / Math.max(1, nLanes - 1), gap() + sgn * mx * 2f / Math.max(1, nLanes - 1)));
                        lx = x; ly = y;
                    } else if (mode == SPREAD_TOP) {
                        float sgn = x > cx + dx ? 1 : -1, half = gap() * (nLanes - 1) / 2f;
                        topK = Math.max(0.15f, Math.min(1.6f, topK + sgn * mx / Math.max(1, half)));
                        lx = x; ly = y;
                    }
                    invalidate(); return true;
                }
                case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                    if (mode == NEW) {
                        if (drawn && -dy > dp(80)) { phase = DRAWN; Beeper.tone(1000, 60); }
                        else if (!drawn || -dy <= dp(80)) { if (phase != DRAWN) { drawn = false; toast("Halkadan basılı tutup yukarı doğru uzun sürükleyin"); } }
                    }
                    mode = NONE; invalidate(); return true;
            }
            return true;
        }

        @Override protected void onDraw(Canvas c) {
            float dd = d();
            if (!drawn) {
                for (int col = 0; col < nLanes; col++) {
                    float[] s = startOf(col);
                    ring(c, s[0], s[1], col == colOf(0) ? Ui.GOLD : Color.WHITE, String.valueOf(laneAt(col) + 1));
                }
                p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE); p.setTextAlign(Paint.Align.CENTER); p.setTextSize(16 * dd); p.setFakeBoldText(true);
                p.setShadowLayer(5, 0, 0, Color.BLACK);
                c.drawText("Halkaya basın, ↑ ileri sürükleyin", getWidth() / 2f, baseY() + 56 * dd, p);
                p.setShadowLayer(0, 0, 0, 0);
                return;
            }
            float R = data != null && data.grid != null ? data.range(1f) : Math.max(3f, noise * 4);
            for (int col = 0; col < nLanes; col++) {
                int li = laneAt(col);
                float[] s = startOf(col), e = endOf(col);
                float w0 = 11 * dd, w1 = 6 * dd;
                strip(c, s, e, 0, 1, w0 + 3 * dd, w1 + 2 * dd, 0xCC111111);
                strip(c, s, e, 0, 1, w0, w1, 0xF0FFFFFF);
                if (phase == RESULT && data != null && data.grid != null) {
                    int bins = 40;
                    for (int k = 0; k < bins; k++) {
                        float v = data.grid[li][Math.min(data.rows - 1, Math.round(k / (bins - 1f) * (data.rows - 1)))];
                        strip(c, s, e, k / (float) bins, (k + 1f) / bins, w0 + dd, w1 + dd, ScanData.color(v, R));
                    }
                } else if (data != null && (data.done[li] || (phase == SCAN && li == lane && laneState == WALK))) {
                    float[] bv = new float[40]; int[] bc = new int[40]; float top;
                    if (data.done[li]) {
                        for (float[] q : data.pts[li]) { int k = Math.min(39, (int) (q[0] / laneLen * 40)); bv[k] += q[1]; bc[k]++; }
                        top = 1;
                    } else {
                        for (float[] q : live) { int k = Math.min(39, (int) (q[0] * 40)); bv[k] += q[1]; bc[k]++; }
                        top = progress;
                    }
                    float last = 0;
                    for (int k = 0; k < 40 && k / 40f < top; k++) {
                        if (bc[k] > 0) last = bv[k] / bc[k];
                        strip(c, s, e, k / 40f, Math.min(top, (k + 1) / 40f), w0 + dd, w1 + dd, ScanData.color(last, R));
                    }
                }
                arrow(c, s, e, dd);
                int rc = Color.WHITE;
                if (phase == DRAWN && li == 0) rc = Ui.GOLD;
                if (phase == SCAN && li == lane) rc = laneState == WALK ? Ui.GREEN : Ui.GOLD;
                if (data != null && data.done[li]) rc = Ui.GREEN;
                ring(c, s[0], s[1], rc, data != null && data.done[li] ? "✓" : String.valueOf(li + 1));
            }
            if (phase == DRAWN || phase == PHOTO) {   // ayar tutamaçları
                handle(c, getWidth() / 2f + dx, baseY() + dy, "↕");
                float[] a = endOf(nLanes - 1), b = startOf(nLanes - 1);
                handle(c, a[0] + 22 * dd, a[1], "↔"); handle(c, b[0] + 34 * dd, b[1], "↔");
            }
        }
        void handle(Canvas c, float x, float y, String t) {
            float dd = d();
            p.setStyle(Paint.Style.FILL); p.setColor(Ui.GOLD); c.drawCircle(x, y, 13 * dd, p);
            p.setColor(0xFF1A1410); p.setTextAlign(Paint.Align.CENTER); p.setTextSize(15 * dd); p.setFakeBoldText(true);
            c.drawText(t, x, y + 5 * dd, p);
        }
        void strip(Canvas c, float[] s, float[] e, float a, float b, float w0, float w1, int color) {
            float ax = s[0] + (e[0] - s[0]) * a, ay = s[1] + (e[1] - s[1]) * a, bx = s[0] + (e[0] - s[0]) * b, by = s[1] + (e[1] - s[1]) * b;
            float wa = w0 + (w1 - w0) * a, wb = w0 + (w1 - w0) * b;
            float vx = e[0] - s[0], vy = e[1] - s[1], l = (float) Math.hypot(vx, vy); if (l < 1) return;
            float nx = -vy / l, ny = vx / l;
            path.reset();
            path.moveTo(ax + nx * wa, ay + ny * wa); path.lineTo(bx + nx * wb, by + ny * wb);
            path.lineTo(bx - nx * wb, by - ny * wb); path.lineTo(ax - nx * wa, ay - ny * wa); path.close();
            p.setStyle(Paint.Style.FILL); p.setColor(color); c.drawPath(path, p);
        }
        void arrow(Canvas c, float[] s, float[] e, float dd) {
            float vx = e[0] - s[0], vy = e[1] - s[1], l = (float) Math.hypot(vx, vy); if (l < 1) return;
            vx /= l; vy /= l; float nx = -vy, ny = vx, a = 16 * dd;
            path.reset(); path.moveTo(e[0] + vx * a, e[1] + vy * a);
            path.lineTo(e[0] + nx * a * 0.8f, e[1] + ny * a * 0.8f); path.lineTo(e[0] - nx * a * 0.8f, e[1] - ny * a * 0.8f); path.close();
            p.setStyle(Paint.Style.FILL); p.setColor(0xF0FFFFFF); c.drawPath(path, p);
        }
        void ring(Canvas c, float x, float y, int col, String label) {
            float dd = d();
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(9 * dd); p.setColor(0x99000000);
            c.drawOval(x - 27 * dd, y - 17 * dd, x + 27 * dd, y + 17 * dd, p);
            p.setStrokeWidth(6 * dd); p.setColor(col);
            c.drawOval(x - 27 * dd, y - 17 * dd, x + 27 * dd, y + 17 * dd, p);
            p.setStyle(Paint.Style.FILL); p.setTextAlign(Paint.Align.CENTER); p.setTextSize(15 * dd); p.setFakeBoldText(true);
            p.setColor(Color.WHITE); p.setShadowLayer(4, 0, 0, Color.BLACK);
            c.drawText(label, x, y + 36 * dd, p);
            p.setShadowLayer(0, 0, 0, 0);
        }
    }

    // =================================================================== kalibrasyon göstergesi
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
                p.setStyle(Paint.Style.FILL); p.setTextSize(15 * d); p.setColor(Color.WHITE);
                c.drawText("Kalibrasyon", cx, cy + 5 * d, p);
                c.drawText("Telefonu sabit tutun", cx, cy + R + R * 0.25f, p);
            } else if (mode == 2) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(5 * d); p.setColor(Ui.GREEN); c.drawCircle(cx, cy, r, p);
                p.setStyle(Paint.Style.FILL); p.setFakeBoldText(true); p.setTextSize(r * 0.5f);
                c.drawText(String.format(TR, "%.1f", value), cx, cy + r * 0.12f, p);
                p.setTextSize(r * 0.24f); c.drawText("µT", cx, cy + r * 0.45f, p);
                p.setFakeBoldText(false); p.setTextSize(r * 0.17f); p.setColor(0xFFCCCCCC);
                c.drawText("Yürüyün", cx, cy + r * 0.72f, p);
            }
        }
    }

    // =================================================================== kamera görüntüsü + fotoğraf
    class Renderer implements GLSurfaceView.Renderer {
        int bgProg, bgTex, vw, vh; boolean vpChanged = true, texSet = false;
        FloatBuffer quad, tex, ndc;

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
            float[] q = {-1, -1, 1, -1, -1, 1, 1, 1};
            quad = fb(q); tex = fb(new float[8]); ndc = fb(q);
            texSet = false;
        }
        @Override public void onSurfaceChanged(GL10 g, int w, int h) { vw = w; vh = h; GLES20.glViewport(0, 0, w, h); vpChanged = true; }
        @Override public void onDrawFrame(GL10 g) {
            try {
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
                Session s = session; if (s == null) return;
                if (!texSet) { s.setCameraTextureName(bgTex); texSet = true; }
                if (vpChanged) { s.setDisplayGeometry(getWindowManager().getDefaultDisplay().getRotation(), vw, vh); vpChanged = false; }
                Frame fr = s.update();
                if (fr.hasDisplayGeometryChanged()) { ndc.position(0); tex.position(0); fr.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, ndc, Coordinates2d.TEXTURE_NORMALIZED, tex); }
                if (fr.getTimestamp() == 0) return;
                com.google.ar.core.Camera cam = fr.getCamera();
                camTrack = cam.getTrackingState() == TrackingState.TRACKING;
                if (camTrack) {
                    float[] t = cam.getPose().getTranslation();
                    Pose dpo = cam.getDisplayOrientedPose(); float[] zz = dpo.getZAxis(), yy = dpo.getYAxis();
                    float fx = -zz[0] + yy[0], fz = -zz[2] + yy[2], l = (float) Math.hypot(fx, fz);
                    synchronized (camP) { System.arraycopy(t, 0, camP, 0, 3); if (l > 1e-3f) { camF[0] = fx / l; camF[2] = fz / l; } }
                }
                GLES20.glUseProgram(bgProg);
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, bgTex);
                GLES20.glUniform1i(GLES20.glGetUniformLocation(bgProg, "uTex"), 0);
                int ap = GLES20.glGetAttribLocation(bgProg, "aPos"), at = GLES20.glGetAttribLocation(bgProg, "aTex");
                quad.position(0); tex.position(0);
                GLES20.glEnableVertexAttribArray(ap); GLES20.glVertexAttribPointer(ap, 2, GLES20.GL_FLOAT, false, 0, quad);
                GLES20.glEnableVertexAttribArray(at); GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, tex);
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
                GLES20.glDisableVertexAttribArray(ap); GLES20.glDisableVertexAttribArray(at);
                if (snapReq) { snapReq = false; grab(); }
            } catch (Throwable t) { CrashLog.save(ArActivity.this, t); }
        }
        void grab() {
            int w = vw, h = vh;
            ByteBuffer buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
            GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf);
            int[] px = new int[w * h]; buf.asIntBuffer().get(px);
            int[] out = new int[w * h];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int c = px[y * w + x];
                out[(h - 1 - y) * w + x] = 0xff000000 | (c & 0x0000ff00) | ((c & 0xff) << 16) | ((c >> 16) & 0xff);
            }
            final Bitmap bmp = Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888);
            ui.post(() -> onPhoto(bmp));
        }
        FloatBuffer fb(float[] a) { FloatBuffer b = ByteBuffer.allocateDirect(a.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer(); b.put(a); b.position(0); return b; }
        int prog(String vs, String fs) {
            int p = GLES20.glCreateProgram();
            for (int i = 0; i < 2; i++) { int s = GLES20.glCreateShader(i == 0 ? GLES20.GL_VERTEX_SHADER : GLES20.GL_FRAGMENT_SHADER); GLES20.glShaderSource(s, i == 0 ? vs : fs); GLES20.glCompileShader(s); GLES20.glAttachShader(p, s); }
            GLES20.glLinkProgram(p); return p;
        }
    }
}
