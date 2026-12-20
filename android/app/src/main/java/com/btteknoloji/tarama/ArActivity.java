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
import java.util.concurrent.ConcurrentLinkedQueue;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Canlı kamera, hatlar yere çizilir (çapa yok: doğrudan kameranın takip ettiği dünyaya konur, kaybolmaz).
 * Halkaya bas, ileri sürükle -> hatlar yerde. Sağa-sola sürükle = aralık, yukarı-aşağı = uzunluk.
 * Başlat: bir kez kalibrasyon. Hat başına gelince kayıt kendiliğinden başlar; ilerleme ve sapma kamera takibinden.
 */
public class ArActivity extends Activity implements SensorEventListener {
    static final int CAMERA = 0, DRAG = 1, DRAWN = 2, SCAN = 3, RESULT = 4;
    static final int WAIT_CAL = 0, CAL = 1, WALK = 2, GOTO = 3;
    static final Locale TR = new Locale("tr", "TR");
    static String f(String fmt, Object... a) { return String.format(TR, fmt, a); }

    // ---- ayarlar
    volatile int nLanes = 4, side = 1; volatile float spacing = 0.5f, laneLen = 3f; float stepLen = 0.55f;
    boolean guideOn = false, beepOn = false;
    // ---- görünümler
    GLSurfaceView gl; HintView hint; MiniMap mini; GroundRefView refView;
    TextView pillHat, segL, segR, statusTxt, lenTxt, startLbl, heardTxt, retakeBtn, dbgTxt;
    Ui.RoundButton micBtn, btnRef, btnStart, btnNext;
    LinearLayout camBar, bottom; AnalysisPanel panel;
    // ---- kamera
    Session session; boolean installRequested; volatile boolean snapReq;
    final ConcurrentLinkedQueue<float[]> touches = new ConcurrentLinkedQueue<>();
    // ---- sensörler
    SensorManager sm; Sensor mag;
    volatile float smooth, base = Float.NaN, noise = 0; volatile boolean has; volatile long lastRead;
    boolean refCollecting; final ArrayList<Float> refList = new ArrayList<>(); long refT0, refShowUntil;
    long lastTick, lastSample; final MagFilter filt = new MagFilter(15, 0.12f);
    TextToSpeech tts; boolean ttsOk;
    VoiceCommands voice; boolean voiceWanted = true;
    // ---- durum
    volatile int phase = CAMERA; volatile int lane = 0, laneState = WAIT_CAL; volatile boolean paused; boolean calibrated;
    volatile boolean camTrack; volatile String dbg = "", camInfo = "";
    final float[] camP = new float[3], camF = {0, 0, -1};
    // hat geometrisi (dünya koordinatı): O = 1. hattın başı (zeminde), D = ileri, Rv = sağ
    final float[] O = new float[3], D = {0, 0, -1}, Rv = {1, 0, 0};
    volatile float curS, curOff, maxS, progress;
    ScanData data;
    volatile float[][] bSum; volatile int[][] bCnt;      // canlı renkler için 10 cm'lik kutular
    long lastWarn;
    Handler ui = new Handler(Looper.getMainLooper());

    int dp(float v) { return Ui.dp(this, v); }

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
        installTouch(gl);
        hint = new HintView(this);
        root.addView(hint, new FrameLayout.LayoutParams(-1, -1));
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
        dbgTxt = Ui.text(this, "", 12, 0xFFFFFFFF, true); dbgTxt.setShadowLayer(4, 0, 0, Color.BLACK); dbgTxt.setGravity(Gravity.CENTER);
        dbgTxt.setBackground(Ui.pill(this, 0x99000000, 0)); dbgTxt.setPadding(dp(12), dp(6), dp(12), dp(6));
        dbgTxt.setOnClickListener(v -> nextCamConfig());
        dbgTxt.setOnLongClickListener(v -> { nextMode(); return true; });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, -2); dlp.gravity = Gravity.CENTER_HORIZONTAL; dlp.topMargin = dp(6);
        top.addView(dbgTxt, dlp);
        heardTxt = Ui.pillText(this, "", 0xCC201813, Ui.GOLD, 0); heardTxt.setTextSize(14); heardTxt.setVisibility(View.GONE);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2); hlp.gravity = Gravity.CENTER_HORIZONTAL; hlp.topMargin = dp(8);
        top.addView(heardTxt, hlp);
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // ---- alt
        LinearLayout lower = new LinearLayout(this); lower.setOrientation(LinearLayout.VERTICAL);
        FrameLayout midRow = new FrameLayout(this);
        retakeBtn = Ui.pillText(this, "✎  Yeniden çiz", Ui.DARK, Color.WHITE, 0);
        midRow.addView(retakeBtn, new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.BOTTOM));
        mini = new MiniMap(this);
        midRow.addView(mini, new FrameLayout.LayoutParams(dp(120), dp(150), Gravity.END | Gravity.BOTTOM));
        midRow.setPadding(dp(12), 0, dp(12), dp(10));
        lower.addView(midRow, new LinearLayout.LayoutParams(-1, -2));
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
        lenTxt = Ui.text(this, "", 15, Color.WHITE, true); lenTxt.setGravity(Gravity.END | Gravity.CENTER_VERTICAL); lenTxt.setFontFeatureSettings("tnum"); lenTxt.setLines(2);
        st.addView(statusTxt, new LinearLayout.LayoutParams(0, -2, 1f)); st.addView(lenTxt, new LinearLayout.LayoutParams(dp(84), -2));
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
        retakeBtn.setOnClickListener(v -> retake());
        btnRef.setOnClickListener(v -> calibrateCmd());
        btnStart.setOnClickListener(v -> onStartBtn());
        btnNext.setOnClickListener(v -> { if (phase == SCAN && laneState == WALK) endLane(); else toast("Yürürken kullanılır"); });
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
            nLanes = n; spacing = sp; laneLen = len; stepLen = stp; guideOn = g; beepOn = bp;
        }).show();
    }
    void setSide(int s) {
        if (phase >= SCAN) { toast("Tarama başladı, yön değişmez"); return; }
        side = s;
        segL.setBackground(s > 0 ? Ui.pill(this, Ui.GOLD, 0) : null); segL.setTextColor(s > 0 ? 0xFF1A1410 : Color.WHITE);
        segR.setBackground(s < 0 ? Ui.pill(this, Ui.GOLD, 0) : null); segR.setTextColor(s < 0 ? 0xFF1A1410 : Color.WHITE);
        hint.invalidate();
    }
    void retake() { if (phase >= SCAN) return; phase = CAMERA; }
    void newScan() { data = null; bSum = null; bCnt = null; lane = 0; laneState = WAIT_CAL; paused = false; phase = CAMERA; }

    // =================================================================== ARCore ayar modları (takip yüzdesini canlı karşılaştırmak için)
    static final String[] MODES = {"varsayılan", "odak otomatik", "derinlik kapalı", "görüntü sabitleme (EIS)", "odak otomatik + derinlik kapalı", "sade (ARCore varsayılanı)"};
    int modeIdx = 0;
    Config buildConfig(int m) {
        Config c = new Config(session);
        c.setInstantPlacementMode(Config.InstantPlacementMode.LOCAL_Y_UP);   // zemin düzlemi yokken de nokta konabilsin
        if (m == 5) return c;                                                // ARCore'un kendi varsayılanları
        c.setPlaneFindingMode(Config.PlaneFindingMode.HORIZONTAL);
        c.setUpdateMode(Config.UpdateMode.BLOCKING);
        c.setLightEstimationMode(Config.LightEstimationMode.DISABLED);
        c.setFocusMode((m == 1 || m == 4) ? Config.FocusMode.AUTO : Config.FocusMode.FIXED);
        boolean depth = !(m == 2 || m == 4);
        c.setDepthMode(depth && session.isDepthModeSupported(Config.DepthMode.AUTOMATIC) ? Config.DepthMode.AUTOMATIC : Config.DepthMode.DISABLED);
        if (m == 3) {
            try { if (session.isImageStabilizationModeSupported(Config.ImageStabilizationMode.EIS)) c.setImageStabilizationMode(Config.ImageStabilizationMode.EIS); }
            catch (Throwable ignored) { }
        }
        return c;
    }
    /** Bilgi kutusuna uzun basınca: sıradaki ARCore ayar modunu dene */
    void nextMode() {
        if (session == null || phase >= SCAN) return;
        modeIdx = (modeIdx + 1) % MODES.length;
        try {
            session.pause();
            session.configure(buildConfig(modeIdx));
            session.resume();
            getPreferences(MODE_PRIVATE).edit().putInt("mode", modeIdx).apply();
            phase = CAMERA;
        } catch (Exception e) { toast("Bu mod açılamadı: " + e.getClass().getSimpleName()); }
        updateCamInfo();
        toast("Mod " + (modeIdx + 1) + "/" + MODES.length + ": " + MODES[modeIdx] + " — 5 sn bekleyip yüzdeye bakın");
    }

    // =================================================================== kamera ayarı denemesi
    final java.util.ArrayList<CameraConfig> camCfgs = new java.util.ArrayList<>(); int camIdx = -1;
    void loadCamConfigs() {
        camCfgs.clear();
        try {
            CameraConfigFilter f = new CameraConfigFilter(session);
            f.setTargetFps(java.util.EnumSet.allOf(CameraConfig.TargetFps.class));
            f.setDepthSensorUsage(java.util.EnumSet.allOf(CameraConfig.DepthSensorUsage.class));
            camCfgs.addAll(session.getSupportedCameraConfigs(f));
        } catch (Exception ignored) {}
    }
    void updateCamInfo() {
        try {
            CameraConfig cc = session.getCameraConfig();
            camInfo = "Kamera ayarı " + (camIdx < 0 ? "varsayılan" : (camIdx + 1) + "/" + camCfgs.size()) + ": "
                    + cc.getImageSize().getWidth() + "x" + cc.getImageSize().getHeight() + " · " + cc.getFpsRange().getUpper() + "fps · "
                    + (cc.getDepthSensorUsage() == CameraConfig.DepthSensorUsage.REQUIRE_AND_USE ? "derinlik sensörü" : "sensörsüz")
                    + "\nMod " + (modeIdx + 1) + "/" + MODES.length + ": " + MODES[modeIdx]
                    + "\n(dokun: kamera · uzun bas: mod)";
        } catch (Exception e) { camInfo = "Kamera ayarı okunamadı"; }
    }
    /** Kutuya her dokunuşta sıradaki kamera ayarını dene; en iyisi kaydedilir */
    void nextCamConfig() {
        if (session == null || camCfgs.isEmpty() || phase >= SCAN) return;
        camIdx = (camIdx + 1) % camCfgs.size();
        try {
            session.pause();
            session.setCameraConfig(camCfgs.get(camIdx));
            session.resume();
            getPreferences(MODE_PRIVATE).edit().putInt("camcfg", camIdx).apply();
            phase = CAMERA;
        } catch (Exception e) { toast("Bu ayar açılamadı: " + e.getClass().getSimpleName()); }
        updateCamInfo();
        toast("Kamera ayarı " + (camIdx + 1) + "/" + camCfgs.size() + " — 5 sn bekleyip yüzdeye bakın");
    }

    // =================================================================== tarama
    void onStartBtn() {
        switch (phase) {
            case CAMERA: case DRAG: toast("Halkaya basıp parmağınızı ileri sürükleyin"); break;
            case DRAWN: startScan(); break;
            case SCAN:
                if (laneState == WALK) paused = !paused;
                else if (laneState == GOTO) startWalk();
                else calibrateCmd();
                break;
            case RESULT: showPanel(); break;
        }
    }
    void startScan() {
        data = new ScanData(nLanes, spacing, laneLen, side);
        int bins = (int) Math.ceil(laneLen / 0.1f) + 1;
        bSum = new float[nLanes][bins]; bCnt = new int[nLanes][bins];
        lane = 0; paused = false; phase = SCAN;
        if (!calibrated) { laneState = WAIT_CAL; startRef(); } else laneState = GOTO;
    }
    void calibrateCmd() {
        if (phase == DRAWN) { startScan(); return; }
        if (phase == SCAN && laneState == WALK) { toast("Yürürken kalibrasyon yapılmaz"); return; }
        startRef();
    }
    void setPaused(boolean p) { paused = p; }
    void startWalk() {
        if (!camTrack) { toast("Kamera takip etmiyor: telefonu yola doğru tutup biraz gezdirin"); return; }
        laneState = WALK; paused = false; maxS = 0; progress = 0;
        Beeper.tone(1200, 150); vib(80);
        say("Yürüyün");
    }
    /** Kameranın (telefonun) konumundan: bu hattaki ilerleme ve yana sapma (metre) */
    void laneCoords() {
        float x, z; synchronized (camP) { x = camP[0]; z = camP[2]; }
        float u = side * lane * spacing;
        float sx = O[0] + Rv[0] * u, sz = O[2] + Rv[2] * u;
        curS = (x - sx) * D[0] + (z - sz) * D[2];
        curOff = (x - sx) * Rv[0] + (z - sz) * Rv[2];
    }
    void endLane() {
        if (phase != SCAN || laneState != WALK) return;
        data.done[lane] = true;
        Beeper.tone(1500, 160); vib(250);
        int ln = lane + 1;
        lane++; progress = 0; maxS = 0;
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
        panel.setData(data, null);
        showPanel();
        snapReq = true;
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
        if (phase == SCAN && laneState != WALK) laneState = GOTO;
    }

    // =================================================================== döngü
    long lastTextUpd;
    static void setT(TextView t, String s) { if (!s.contentEquals(t.getText())) t.setText(s); }
    Runnable uiTick = new Runnable() { public void run() {
        long now = SystemClock.elapsedRealtime();
        if (refCollecting) { refView.progress = Math.min(1f, (now - refT0) / 3000f); refView.invalidate(); if (now - refT0 >= 3000) finishRef(); }
        else if (refView.mode == 2 && now > refShowUntil) { refView.mode = 0; refView.setVisibility(View.GONE); }

        int ph = phase;
        if (ph == SCAN && camTrack) {
            laneCoords();
            if (laneState == WALK && !paused) {
                if (curS > maxS) maxS = curS;
                progress = Math.max(0, Math.min(1f, maxS / laneLen));
                if (maxS >= laneLen) endLane();
                else if (Math.abs(curOff) > Math.max(0.25f, spacing * 0.6f) && now - lastWarn > 2500) { lastWarn = now; vib(60); }
            } else if (laneState == GOTO) {
                float hd = camF[0] * D[0] + camF[2] * D[2];
                if (Math.abs(curOff) < 0.3f && curS > -0.45f && curS < 0.35f && hd > 0.5f) startWalk();
            }
        }
        if (ph >= DRAWN) mini.invalidate();

        String s; String r = "";
        switch (ph) {
            case CAMERA: s = "Telefonu yere doğru tutun. Halkaya basıp parmağınızı ileri sürükleyin"; break;
            case DRAG: s = "İleri sürükleyin, sonra bırakın"; break;
            case DRAWN: s = "Hatlar yerde ✔  Sağa-sola sürükle: aralık · yukarı-aşağı: uzunluk. Hazırsa ▶"; break;
            case SCAN:
                if (!camTrack) s = "Kamera takibi yok: telefonu yola doğru tutup yavaşça gezdirin";
                else if (laneState == CAL || refCollecting) s = "Kalibrasyon… telefonu sabit tutun";
                else if (laneState == WAIT_CAL) s = "\"Kalibrasyon\" deyin ya da ◎";
                else if (laneState == GOTO) {
                    float dist = (float) Math.hypot(curS, curOff);
                    s = f("Hat %d başındaki halkaya gidin · %.1f m", lane + 1, dist);
                } else if (paused) s = "Duraklatıldı · devam için ▶";
                else {
                    float d = has && !Float.isNaN(base) ? smooth - base : 0;
                    s = f("Hat %d · %+.1f µT", lane + 1, d);
                    float tol = Math.max(0.15f, spacing * 0.3f);
                    s += curOff > tol ? f("\n◀ SOLA %d cm", Math.round(curOff * 100)) : curOff < -tol ? f("\nSAĞA ▶ %d cm", Math.round(-curOff * 100)) : "\nÇizginin üstündesiniz ✔";
                    r = f("%.1f / %.0f m", Math.max(0, curS), laneLen);
                }
                break;
            default: s = "Tarama bitti";
        }
        if (mag == null) s = "Bu telefonda manyetik sensör yok";
        if (r.isEmpty() && ph >= DRAG) r = f("%.1f m\n%d cm ara", laneLen, Math.round(spacing * 100));
        if (now - lastTextUpd > 250) { lastTextUpd = now; setT(statusTxt, s); setT(lenTxt, r); setT(dbgTxt, dbg); }
        setT(pillHat, f("Hat %d / %d", Math.min(nLanes, lane + 1), nLanes) + (ph <= DRAWN ? "  ›" : ""));
        hint.setVisibility(ph == CAMERA || (!camTrack && ph != RESULT) ? View.VISIBLE : View.GONE);
        hint.lost = !camTrack; hint.invalidate();
        retakeBtn.setVisibility(ph == DRAWN ? View.VISIBLE : View.INVISIBLE);
        mini.setVisibility(ph >= DRAWN ? View.VISIBLE : View.INVISIBLE);
        boolean panelOn = panel.getVisibility() == View.VISIBLE;
        camBar.setVisibility(ph == RESULT && !panelOn ? View.VISIBLE : View.GONE);
        bottom.setVisibility(ph == RESULT ? View.GONE : View.VISIBLE);
        btnStart.setFilled(ph == DRAWN || (ph == SCAN && (laneState == WAIT_CAL || laneState == GOTO)));
        btnStart.setIcon(ph == SCAN && laneState == WALK && !paused ? Ui.RoundButton.PAUSE : Ui.RoundButton.PLAY);
        setT(startLbl, ph == SCAN && laneState == WALK ? (paused ? "Devam" : "Duraklat") : "Başlat");
        btnRef.setFilled(refCollecting);
        ui.postDelayed(this, 100);
    }};

    // =================================================================== sensörler
    @Override public void onSensorChanged(SensorEvent e) {
        float t = (float) Math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]);
        long now = SystemClock.elapsedRealtime();
        lastRead = now;
        smooth = filt.add(t); has = true;
        if (refCollecting) synchronized (refList) { refList.add(smooth); }
        if (phase == SCAN && laneState == WALK && !paused && camTrack && !Float.isNaN(base) && now - lastSample >= 40) {
            lastSample = now;
            float d = smooth - base;
            laneCoords();
            if (curS < -0.15f || curS > laneLen + 0.2f) return;
            if (Math.abs(curOff) > Math.max(0.4f, spacing)) return;      // hattan çok uzak: kaydetme
            float s = Math.max(0, Math.min(laneLen, curS));
            data.add(lane, s, d, side * lane * spacing + curOff, 0.9f);
            int k = Math.min(bSum[lane].length - 1, (int) (s / 0.1f));
            bSum[lane][k] += d; bCnt[lane][k]++;
            float a = Math.abs(d), thr = Math.max(2f, noise * 3);
            if (beepOn && a > thr && now - lastTick > Math.max(90, 700 - a * 30)) { lastTick = now; Beeper.tone(600 + Math.min(a, 20) * 60, 55); }
        }
    }
    @Override public void onAccuracyChanged(Sensor s, int a) {}

    // =================================================================== başlangıç ipucu ve dokunma
    class HintView extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        HintView(Context c) { super(c); }
        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) { return false; }
        boolean lost;
        @Override protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density, w = getWidth(), y = getHeight() * 0.68f;
            if (lost) {
                p.setStyle(Paint.Style.FILL); p.setColor(0xB0000000); c.drawRoundRect(w * 0.08f, getHeight() * 0.36f, w * 0.92f, getHeight() * 0.52f, 20 * d, 20 * d, p);
                p.setColor(0xFFFFC04A); p.setTextAlign(Paint.Align.CENTER); p.setTextSize(19 * d); p.setFakeBoldText(true);
                c.drawText("Kamera yeri göremiyor", w / 2, getHeight() * 0.41f, p);
                p.setColor(Color.WHITE); p.setTextSize(14 * d); p.setFakeBoldText(false);
                c.drawText("Telefonu yere eğin, yavaşça gezdirin.", w / 2, getHeight() * 0.45f, p);
                c.drawText("Işık yeterli ve zemin desenli olmalı.", w / 2, getHeight() * 0.48f, p);
                if (phase != CAMERA) return;
            }
            float g = Math.min(w * 0.2f, w * 0.78f / Math.max(1, nLanes - 1)), x0 = w / 2 - g * (nLanes - 1) / 2;
            for (int i = 0; i < nLanes; i++) {
                float x = x0 + i * g; boolean first = side > 0 ? i == 0 : i == nLanes - 1;
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(9 * d); p.setColor(0x99000000);
                c.drawOval(x - 26 * d, y - 16 * d, x + 26 * d, y + 16 * d, p);
                p.setStrokeWidth(6 * d); p.setColor(first ? Ui.GOLD : Color.WHITE);
                c.drawOval(x - 26 * d, y - 16 * d, x + 26 * d, y + 16 * d, p);
            }
            p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE); p.setTextAlign(Paint.Align.CENTER); p.setTextSize(16 * d); p.setFakeBoldText(true);
            p.setShadowLayer(5, 0, 0, Color.BLACK);
            c.drawText("Halkaya basın, ↑ ileri sürükleyin", w / 2, y + 52 * d, p);
            p.setShadowLayer(0, 0, 0, 0);
        }
    }
    float tx0, ty0, lastTx, lastTy;
    @SuppressLint("ClickableViewAccessibility")
    void installTouch(View v) {
        v.setOnTouchListener((vv, e) -> {
            int a = e.getActionMasked(); float x = e.getX(), y = e.getY();
            if (phase == CAMERA || phase == DRAG) {
                int k = a == MotionEvent.ACTION_DOWN ? 1 : a == MotionEvent.ACTION_MOVE ? 2 : (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) ? 3 : 0;
                if (k > 0) touches.add(new float[]{k, x, y});
                return true;
            }
            if (phase == DRAWN) {   // sağa-sola: aralık, yukarı-aşağı: uzunluk
                if (a == MotionEvent.ACTION_DOWN) { lastTx = x; lastTy = y; tx0 = x; ty0 = y; }
                else if (a == MotionEvent.ACTION_MOVE) {
                    float dx = x - lastTx, dy = y - lastTy; lastTx = x; lastTy = y;
                    if (Math.abs(x - tx0) > Math.abs(y - ty0)) spacing = Math.max(0.15f, Math.min(1.5f, spacing + dx / v.getWidth() * 0.8f * side));
                    else laneLen = Math.max(1f, Math.min(15f, laneLen - dy / v.getHeight() * 3f));
                }
                return true;
            }
            return false;
        });
    }

    // =================================================================== küçük harita: neredeyim
    class MiniMap extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        MiniMap(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density, w = getWidth(), h = getHeight();
            p.setStyle(Paint.Style.FILL); p.setColor(0xCC14100D); c.drawRoundRect(0, 0, w, h, 14 * d, 14 * d, p);
            int n = nLanes; float sp = spacing, L = laneLen;
            float W = (n - 1) * sp + 1.0f, H = L + 1.2f, sc = Math.min((w - 12 * d) / W, (h - 12 * d) / H);
            float cx = w / 2, by = h - 6 * d - 0.6f * sc;   // hatların başı
            float span = (n - 1) * sp;
            for (int i = 0; i < n; i++) {
                float u = side * i * sp, x = cx + (u - side * span / 2) * sc;
                boolean done = data != null && data.done[i], cur = phase == SCAN && i == lane;
                p.setStrokeWidth(4 * d); p.setStyle(Paint.Style.STROKE);
                p.setColor(done ? Ui.GREEN : cur ? Ui.GOLD : 0xCCFFFFFF);
                c.drawLine(x, by, x, by - L * sc, p);
                if (cur && laneState == WALK) { p.setColor(Ui.GREEN); c.drawLine(x, by, x, by - progress * L * sc, p); }
                p.setStrokeWidth(2 * d); c.drawCircle(x, by, 5 * d, p);
            }
            if (camTrack) {
                float px, pz; synchronized (camP) { px = camP[0] - O[0]; pz = camP[2] - O[2]; }
                float u = px * Rv[0] + pz * Rv[2], s = px * D[0] + pz * D[2];
                float x = cx + (u - side * span / 2) * sc, y = by - s * sc;
                x = Math.max(4 * d, Math.min(w - 4 * d, x)); y = Math.max(4 * d, Math.min(h - 4 * d, y));
                float hu = camF[0] * Rv[0] + camF[2] * Rv[2], hs = camF[0] * D[0] + camF[2] * D[2];
                p.setStyle(Paint.Style.FILL); p.setColor(0xFF2E9BFF); c.drawCircle(x, y, 6 * d, p);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.5f * d); c.drawLine(x, y, x + hu * 16 * d, y - hs * 16 * d, p);
            }
            p.setStyle(Paint.Style.FILL); p.setColor(0xFFBBBBBB); p.setTextSize(10 * d); p.setTextAlign(Paint.Align.CENTER);
            c.drawText("● siz", w / 2, 12 * d, p);
        }
    }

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
    boolean askedPerm;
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
                modeIdx = getPreferences(MODE_PRIVATE).getInt("mode", 0);
                if (modeIdx < 0 || modeIdx >= MODES.length) modeIdx = 0;
                session.configure(buildConfig(modeIdx));
                loadCamConfigs();
                int saved = getPreferences(MODE_PRIVATE).getInt("camcfg", -1);
                if (saved >= 0 && saved < camCfgs.size()) { camIdx = saved; session.setCameraConfig(camCfgs.get(saved)); }
                updateCamInfo();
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

    // =================================================================== kamera + yerdeki hatlar (çapasız)
    class Renderer implements GLSurfaceView.Renderer {
        int bgProg, bgTex, lnProg, vw, vh; boolean vpChanged = true, texSet = false;
        FloatBuffer quad, tex, ndc, vbuf;
        float[] view = new float[16], proj = new float[16], vp = new float[16], inv = new float[16];
        final float[] batch = new float[7 * 6 * 14000]; int bn;
        final float[] COS = new float[29], SIN = new float[29];
        float[] P0 = new float[3], P1 = new float[3]; boolean dragOK; float camY; volatile float lookDown; long fpsT0, lastOk, lastTs; boolean lastTr; int frames, fps, okFrames, trackPct; String lastReason = "", topReason = "-"; final java.util.HashMap<String, Integer> reasons = new java.util.HashMap<>();

        @Override public void onSurfaceCreated(GL10 g, EGLConfig c) {
            for (int i = 0; i <= 28; i++) { COS[i] = (float) Math.cos(i * Math.PI * 2 / 28); SIN[i] = (float) Math.sin(i * Math.PI * 2 / 28); }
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
            try { frame(); } catch (com.google.ar.core.exceptions.SessionPausedException ignored) { } catch (Throwable t) { CrashLog.save(ArActivity.this, t); }
        }
        void frame() throws Exception {
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            Session s = session; if (s == null) return;
            if (!texSet) { s.setCameraTextureName(bgTex); texSet = true; }
            if (vpChanged) { s.setDisplayGeometry(getWindowManager().getDefaultDisplay().getRotation(), vw, vh); vpChanged = false; }
            Frame fr = s.update();
            if (fr.hasDisplayGeometryChanged()) { ndc.position(0); tex.position(0); fr.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, ndc, Coordinates2d.TEXTURE_NORMALIZED, tex); }
            if (fr.getTimestamp() == 0) return;
            // aynı kamera karesi tekrar geldiyse takip durumu yeniden sayılmaz (yanıp sönmeyi önler)
            boolean sameFrame = fr.getTimestamp() == lastTs; lastTs = fr.getTimestamp();
            drawBackground();
            long now = SystemClock.elapsedRealtime();
            frames++; if (now - fpsT0 >= 1000) {
                fps = frames; trackPct = frames > 0 ? okFrames * 100 / frames : 0; frames = 0; okFrames = 0; fpsT0 = now;
                String top = ""; int best = 0;
                for (java.util.Map.Entry<String, Integer> en : reasons.entrySet()) if (en.getValue() > best) { best = en.getValue(); top = en.getKey(); }
                topReason = best > 0 ? top + " ×" + best : "-"; reasons.clear();
            }

            com.google.ar.core.Camera cam = fr.getCamera();
            boolean tr = cam.getTrackingState() == TrackingState.TRACKING;
            if (sameFrame) tr = lastTr; lastTr = tr;
            if (tr) { lastOk = now; okFrames++; }
            else {
                lastReason = cam.getTrackingState().name() + "/" + cam.getTrackingFailureReason().name();
                Integer c0 = reasons.get(lastReason); reasons.put(lastReason, c0 == null ? 1 : c0 + 1);
            }
            // anlık kopmalar yok sayılır: son 0,8 sn içinde takip olduysa "var" kabul
            camTrack = now - lastOk < 800;
            dbg = "Takip %" + trackPct + " · " + fps + " fps · kopma: " + topReason + "\n" + camInfo;
            if (!tr) {
                if (camTrack && phase >= DRAG && phase != RESULT) { bn = 0; drawLanes(phase == DRAG ? laneLen : laneLen); flush(); }
                if (!camTrack) touches.clear();
                return;   // kısa kopmada dokunuşlar kuyrukta bekler
            }
            float[] t = cam.getPose().getTranslation(); camY = t[1];
            Pose dpo = cam.getDisplayOrientedPose(); float[] zz = dpo.getZAxis(), yy = dpo.getYAxis();
            lookDown = -zz[1];
            float fx = -zz[0] + yy[0], fz = -zz[2] + yy[2], l = (float) Math.hypot(fx, fz);
            synchronized (camP) { System.arraycopy(t, 0, camP, 0, 3); if (l > 1e-3f) { camF[0] = fx / l; camF[2] = fz / l; } }
            cam.getViewMatrix(view, 0); cam.getProjectionMatrix(proj, 0, 0.05f, 80f);
            android.opengl.Matrix.multiplyMM(vp, 0, proj, 0, view, 0);
            android.opengl.Matrix.invertM(inv, 0, vp, 0);

            float[] tc; while ((tc = touches.poll()) != null) onTouch(fr, (int) tc[0], tc[1], tc[2]);

            bn = 0;
            int ph = phase;
            // tahmini zemin kullanıldıysa gerçek zemin bulununca yükseklik bir kez düzeltilir
            if (ph >= DRAWN) followAnchor();
            if (ph == DRAG && anchor != null && anchor.getTrackingState() == TrackingState.TRACKING) {
                // çizgiyi uzatırken de iki uç çapadan okunur: ARCore dünyayı düzeltse bile çizgi zeminde sabit kalır
                Pose ap = anchor.getPose();
                float[] o = ap.getTranslation(), q = ap.transformPoint(P1l);
                System.arraycopy(o, 0, P0, 0, 3);
                System.arraycopy(q, 0, P1, 0, 3);
            }
            if (ph == DRAG) {
                setFrame(P0, P1);
                drawFirst((float) Math.hypot(P1[0] - P0[0], P1[2] - P0[2]));
            } else if (ph >= DRAWN) {
                if (ph == RESULT) drawHeat(); else drawLanes(laneLen);
            }
            flush();
            if (snapReq) { snapReq = false; grab(); }
        }

        Anchor anchor; Pose anchor0; final float[] Dl = new float[3]; final float[] P1l = new float[3];   // P1l: bitiş ucu, çapaya göre
        void onTouch(Frame fr, int a, float x, float y) {
            if (a == 1 && phase == CAMERA) {
                if (lookDown > -0.35f) { ui.post(() -> toast("Telefonu yere doğru eğin (ekranda zemin görünsün), sonra basın")); return; }
                HitResult h = floorHit(fr, x, y);
                if (h == null) { ui.post(() -> toast("Zemin bulunamadı: telefonu yerinde döndürmeyin, 1-2 adım yana ve ileri yürüyerek yavaşça gezdirin")); return; }
                // nokta, ölçüm uygulamalarındaki gibi gerçek zemine çapa ile sabitlenir
                if (anchor != null) anchor.detach();
                anchor = h.createAnchor(); anchor0 = anchor.getPose();
                float[] p = anchor0.getTranslation();
                System.arraycopy(p, 0, P0, 0, 3); System.arraycopy(p, 0, P1, 0, 3);
                P1l[0] = P1l[1] = P1l[2] = 0;
                phase = DRAG;
            } else if (a == 2 && phase == DRAG) {
                float[] p = rayFloor(x, y, P0[1]);
                if (p != null && Math.hypot(p[0] - P0[0], p[2] - P0[2]) < 20) {
                    System.arraycopy(p, 0, P1, 0, 3);
                    if (anchor != null) { float[] l = anchor.getPose().inverse().transformPoint(p); System.arraycopy(l, 0, P1l, 0, 3); }
                }
            } else if (a == 3 && phase == DRAG) {
                float len = (float) Math.hypot(P1[0] - P0[0], P1[2] - P0[2]);
                if (len < 0.5f) { phase = CAMERA; ui.post(() -> toast("Noktadan basılı tutup parmağınızı ileri doğru çekin")); return; }
                laneLen = Math.round(len * 10) / 10f;
                setFrame(P0, P1);
                float[] dl = (anchor != null ? anchor.getPose() : anchor0).inverse().rotateVector(new float[]{D[0], 0, D[2]});
                System.arraycopy(dl, 0, Dl, 0, 3);
                phase = DRAWN;
                ui.post(() -> Beeper.tone(1000, 70));
            }
        }
        /** Çapa nereye düzeltildiyse hatlar da oraya: O ve D her karede çapadan */
        void followAnchor() {
            if (anchor == null || anchor.getTrackingState() != TrackingState.TRACKING) return;   // takip yoksa son yerinde kalır
            Pose ap = anchor.getPose();
            float[] o = ap.getTranslation(), d = ap.rotateVector(Dl);
            float l = (float) Math.hypot(d[0], d[2]); if (l < 1e-4f) return;
            System.arraycopy(o, 0, O, 0, 3);
            D[0] = d[0] / l; D[1] = 0; D[2] = d[2] / l; Rv[0] = -D[2]; Rv[1] = 0; Rv[2] = D[0];
        }
        /** Gerçek zemin noktası: düzlem > derinlik ölçümü (tahmin yok) */
        HitResult floorHit(Frame fr, float x, float y) {
            HitResult depth = null;
            for (HitResult h : fr.hitTest(x, y)) {
                Trackable t = h.getTrackable();
                if (t instanceof Plane) {
                    Plane pl = (Plane) t;
                    if (pl.getType() == Plane.Type.HORIZONTAL_UPWARD_FACING && pl.isPoseInPolygon(h.getHitPose())) return h;
                } else if (t instanceof DepthPoint && depth == null) {
                    if (camY - h.getHitPose().ty() > 0.2f && h.getDistance() < 6f) depth = h;
                }
            }
            if (depth != null) return depth;
            // ölçüm uygulamalarındaki gibi: düzlem henüz yoksa hemen yaklaşık zemine koy, ARCore zemini bulunca çapa kendiliğinden düzelir
            try {
                for (HitResult h : fr.hitTestInstantPlacement(x, y, approxDist(x, y)))
                    if (h.getTrackable() instanceof InstantPlacementPoint) return h;
            } catch (Throwable ignored) { }
            return null;
        }
        /** Dokunulan ışın boyunca, 1,2 m yükseklikteki zemine yaklaşık uzaklık (m) */
        float approxDist(float x, float y) {
            float nx = 2 * x / vw - 1, ny = 1 - 2 * y / vh;
            float[] A = new float[4], B = new float[4];
            android.opengl.Matrix.multiplyMV(A, 0, inv, 0, new float[]{nx, ny, -1, 1}, 0);
            android.opengl.Matrix.multiplyMV(B, 0, inv, 0, new float[]{nx, ny, 1, 1}, 0);
            for (int i = 0; i < 3; i++) { A[i] /= A[3]; B[i] /= B[3]; }
            float dx = B[0] - A[0], dy = B[1] - A[1], dz = B[2] - A[2];
            float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            float sin = len > 1e-6f ? -dy / len : 0.5f;
            if (sin < 0.25f) sin = 0.25f;
            float d = 1.2f / sin;
            return Math.max(0.6f, Math.min(d, 5f));
        }
        boolean estimated, lastEst;
        /** Hat çerçevesini sabitle: O = 1. hattın başı, D = ileri, Rv = sağ */
        void setFrame(float[] a, float[] b) {
            float dx = b[0] - a[0], dz = b[2] - a[2], l = (float) Math.hypot(dx, dz);
            if (l > 0.02f) { D[0] = dx / l; D[1] = 0; D[2] = dz / l; }
            Rv[0] = -D[2]; Rv[1] = 0; Rv[2] = D[0];
            System.arraycopy(a, 0, O, 0, 3);
        }
        /** Dokunulan yerin zemindeki noktası: düzlem > derinlik ölçümü > telefonun 1 m altı */
        float[] floorAt(Frame fr, float x, float y) {
            for (HitResult h : fr.hitTest(x, y)) {
                Trackable t = h.getTrackable();
                if (t instanceof Plane && ((Plane) t).getType() == Plane.Type.HORIZONTAL_UPWARD_FACING) { lastEst = false; return h.getHitPose().getTranslation(); }
            }
            for (HitResult h : fr.hitTest(x, y)) {
                if (h.getTrackable() instanceof DepthPoint) {
                    float[] q = h.getHitPose().getTranslation();
                    if (camY - q[1] > 0.3f && h.getDistance() < 10f) return q;
                }
            }
            float py = planeY();
            if (!Float.isNaN(py)) { lastEst = false; return rayFloor(x, y, py); }
            lastEst = true;
            return rayFloor(x, y, camY - 1.1f);
        }
        /** Bulunan en büyük yatay zeminin yüksekliği (yoksa NaN) */
        float planeY() {
            Plane best = null; float area = 0;
            for (Plane pl : session.getAllTrackables(Plane.class)) {
                if (pl.getType() != Plane.Type.HORIZONTAL_UPWARD_FACING || pl.getTrackingState() != TrackingState.TRACKING || pl.getSubsumedBy() != null) continue;
                float ar = pl.getExtentX() * pl.getExtentZ(); if (ar > area) { area = ar; best = pl; }
            }
            return best == null ? Float.NaN : best.getCenterPose().ty();
        }
        float[] rayFloor(float x, float y, float fy) {
            float nx = 2 * x / vw - 1, ny = 1 - 2 * y / vh;
            float[] A = new float[4], B = new float[4];
            android.opengl.Matrix.multiplyMV(A, 0, inv, 0, new float[]{nx, ny, -1, 1}, 0);
            android.opengl.Matrix.multiplyMV(B, 0, inv, 0, new float[]{nx, ny, 1, 1}, 0);
            for (int i = 0; i < 3; i++) { A[i] /= A[3]; B[i] /= B[3]; }
            float dy = B[1] - A[1]; if (Math.abs(dy) < 1e-6f) return null;
            float t = (fy - A[1]) / dy; if (t <= 0 || t > 1) return null;
            return new float[]{A[0] + t * (B[0] - A[0]), fy, A[2] + t * (B[2] - A[2])};
        }

        /** Çizerken: sadece 1. hat, bastığınız noktadan parmağınıza kadar */
        void drawFirst(float len) {
            if (len > 0.05f) {
                quadUV(-.074f, 0, .074f, len, .002f, .08f, .08f, .08f, .75f);
                quadUV(-.06f, 0, .06f, len, .003f, 1, 1, 1, .9f);
                arrow(0, len, .004f, 1, 1, 1, .95f);
            }
            ring(0, 0, .14f, .19f, .006f, .95f, .76f, .3f, 1f);
        }
        void drawLanes(float len) {
            int n = nLanes; float hw = 0.06f;
            float[][] bs = bSum; int[][] bc = bCnt; ScanData d = data;
            float R = Math.max(3f, noise * 4);
            for (int i = 0; i < n; i++) {
                float u = side * i * spacing;
                quadUV(u - hw - .014f, 0, u + hw + .014f, len, .002f, .08f, .08f, .08f, .75f);
                quadUV(u - hw, 0, u + hw, len, .003f, 1, 1, 1, .9f);
                arrow(u, len, .004f, 1, 1, 1, .95f);
                if (bs != null && bc != null && i < bs.length && phase == SCAN) {
                    boolean cur = i == lane && laneState == WALK;
                    if (d != null && (d.done[i] || cur)) {
                        float last = 0; float top = d.done[i] ? len : Math.min(len, maxS);
                        for (int k = 0; k < bs[i].length && k * 0.1f < top; k++) {
                            if (bc[i][k] > 0) last = bs[i][k] / bc[i][k];
                            int col = ScanData.color(last, R);
                            quadUV(u - hw - .008f, k * .1f, u + hw + .008f, Math.min(top, (k + 1) * .1f), .005f, Color.red(col) / 255f, Color.green(col) / 255f, Color.blue(col) / 255f, .95f);
                        }
                    }
                }
                float rr = 1, rg = 1, rb = 1;
                if ((phase == DRAWN && i == 0) || (phase == SCAN && i == lane && laneState != WALK)) { rr = .95f; rg = .76f; rb = .3f; }
                if (phase == SCAN && i == lane && laneState == WALK) { rr = .16f; rg = .85f; rb = .27f; }
                if (d != null && d.done[i]) { rr = .16f; rg = .85f; rb = .27f; }
                ring(u, 0, .14f, .19f, .006f, rr, rg, rb, 1f);
            }
            // telefonun yerdeki izdüşümü: "buradasınız"
            float px, pz; synchronized (camP) { px = camP[0]; pz = camP[2]; }
            float pu = (px - O[0]) * Rv[0] + (pz - O[2]) * Rv[2], pw = (px - O[0]) * D[0] + (pz - O[2]) * D[2];
            ring(pu, pw, .05f, .09f, .008f, .18f, .6f, 1f, .95f);
        }
        void drawHeat() {
            ScanData d = data; if (d == null || d.grid == null) return;
            int n = d.nLanes, cols = n * 3, rws = Math.max(2, Math.min(60, d.rows));
            float W = d.width(), sp = d.spacing, uMin = d.side > 0 ? -sp / 2 : -(W - sp / 2), R = d.range(1f), L = d.length;
            for (int ci = 0; ci < cols; ci++) for (int rj = 0; rj < rws; rj++) {
                float x0 = uMin + W * ci / cols, x1 = uMin + W * (ci + 1) / cols, w0 = L * rj / rws, w1 = L * (rj + 1) / rws;
                int col = ScanData.color(d.at((ci + .5f) / cols * n - .5f, (rj + .5f) / rws * (d.rows - 1)), R);
                quadUV(x0, w0, x1, w1, .003f, Color.red(col) / 255f, Color.green(col) / 255f, Color.blue(col) / 255f, .65f);
            }
            for (int k = 0; k <= n; k++) { float x = uMin + W * k / n; quadUV(x - .006f, 0, x + .006f, L, .005f, 1, 1, 1, .9f); }
        }

        void quadUV(float u0, float w0, float u1, float w1, float h, float r, float g, float b, float a) {
            vx(u0, w0, h, r, g, b, a); vx(u1, w0, h, r, g, b, a); vx(u1, w1, h, r, g, b, a);
            vx(u0, w0, h, r, g, b, a); vx(u1, w1, h, r, g, b, a); vx(u0, w1, h, r, g, b, a);
        }
        void arrow(float u, float w, float h, float r, float g, float b, float a) {
            vx(u - .14f, w - .02f, h, r, g, b, a); vx(u + .14f, w - .02f, h, r, g, b, a); vx(u, w + .22f, h, r, g, b, a);
        }
        void ring(float u, float w, float r0, float r1, float h, float r, float g, float b, float a) {
            for (int i = 0; i < 28; i++) {
                float c0 = COS[i], s0 = SIN[i], c1 = COS[i + 1], s1 = SIN[i + 1];
                vx(u + c0 * r0, w + s0 * r0, h, r, g, b, a); vx(u + c0 * r1, w + s0 * r1, h, r, g, b, a); vx(u + c1 * r1, w + s1 * r1, h, r, g, b, a);
                vx(u + c0 * r0, w + s0 * r0, h, r, g, b, a); vx(u + c1 * r1, w + s1 * r1, h, r, g, b, a); vx(u + c1 * r0, w + s1 * r0, h, r, g, b, a);
            }
        }
        void vx(float u, float w, float h, float r, float g, float b, float a) {
            if (bn + 7 > batch.length) return;
            batch[bn++] = O[0] + Rv[0] * u + D[0] * w; batch[bn++] = O[1] + h; batch[bn++] = O[2] + Rv[2] * u + D[2] * w;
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
            GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glDisable(GLES20.GL_BLEND);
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
            final Bitmap bmp = Bitmap.createScaledBitmap(Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888), w / 2, h / 2, true);
            ui.post(() -> panel.setSnapshot(bmp));
        }
        FloatBuffer fb(float[] a) { FloatBuffer b = ByteBuffer.allocateDirect(a.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer(); b.put(a); b.position(0); return b; }
        int prog(String vs, String fs) {
            int p = GLES20.glCreateProgram();
            for (int i = 0; i < 2; i++) { int s = GLES20.glCreateShader(i == 0 ? GLES20.GL_VERTEX_SHADER : GLES20.GL_FRAGMENT_SHADER); GLES20.glShaderSource(s, i == 0 ? vs : fs); GLES20.glCompileShader(s); GLES20.glAttachShader(p, s); }
            GLES20.glLinkProgram(p); return p;
        }
    }
}
