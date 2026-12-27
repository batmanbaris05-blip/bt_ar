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
import android.app.AlertDialog;
import android.widget.EditText;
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
    volatile int nLanes = 1, side = 1; volatile int wantLanes = 4;   // ayarlarda seçilen hat sayısı
   
    static final int MAX_LANES = 20;
    final float[] laneU = new float[MAX_LANES], laneW = new float[MAX_LANES];   // her hattın yana ve ileri başlangıcı (m)
    volatile float spacing = 0.3f, laneLen = 3f; float stepLen = 0.55f;
    boolean guideOn = true, beepOn = false;
    // ---- görünümler
    GLSurfaceView gl; HintView hint; MiniMap mini; GroundRefView refView;
    LinearLayout sensBar; TextView sensTxt;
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
    final MagReader reader = new MagReader();
    final MagFilter recFilt = new MagFilter(5, 0.5f);      // kayıt için: az gecikme, sinyal yol boyunca yayılmaz
    TextToSpeech tts; boolean ttsOk;
    VoiceCommands voice; boolean voiceWanted = true;
    // ---- durum
    volatile int phase = CAMERA; volatile int lane = 0, laneState = WAIT_CAL; volatile boolean paused; boolean calibrated;
    // çizgiden önce zemini tanıma: telefon alana doğru tutulur, halka dolunca "HAZIR"
    volatile boolean armed, sheetOpen;           // kullanıcı BAŞLA demeden zemin tanıma başlamaz
    volatile boolean ready; volatile float warm; long warmT, warmStart, readyAt;
    static final float WARM_MS = 6000;
    volatile boolean camTrack; volatile String dbg = "", camInfo = "";
    final float[] camP = new float[3], camF = {0, 0, -1};
    // hat geometrisi (dünya koordinatı): O = 1. hattın başı (zeminde), D = ileri, Rv = sağ
    final float[] O = new float[3], D = {0, 0, -1}, Rv = {1, 0, 0};
    volatile float curS, curOff, maxS, progress;
    long lastStepT;
    final float[] labelVp = new float[16];      // sonuç haritasındaki değer etiketleri için kamera matrisi
    volatile boolean lineOk = true;    // başlangıç çapası takipte mi; değilse çizgi gösterilmez
    volatile float camH = 0.3f;        // telefonun zemine göre yüksekliği (m)
    volatile long lastPoseT;      // son geçerli kamera konumu: eskiyse ölçüm kaydedilmez
    ScanData data;
    volatile float dragLen;                      // çizgi uzatılırken şimdiki uzunluk (m)
    volatile long jumpUntil;                     // takip sıçradıysa bu ana kadar ölçüm kaydedilmez
    float[] refPos;                              // sıfırlama noktası, başlangıç çapasına göre (sağa, ileri)
    boolean checking;                            // kayma kontrolü ölçümü sürüyor
    float scanH = Float.NaN; long lastHWarn;     // taramanın yürüme yüksekliği
    TextView driftBtn;
    volatile java.util.List<float[]> targets;    // tarama sonucu hedefler (AnalysisPanel.anomalies)
    volatile int selTarget; boolean arrived; float seenPeak; int seenSel = -1;
    volatile float[][] bSum; volatile int[][] bCnt;      // canlı renkler için 10 cm'lik kutular
    long lastWarn;
    volatile boolean onRing; long ringSince;      // telefon başlangıç halkasının tam üstünde mi
    Handler ui = new Handler(Looper.getMainLooper());

    int dp(float v) { return Ui.dp(this, v); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        guideOn = getPreferences(MODE_PRIVATE).getBoolean("rehber", true);
        sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        mag = MagReader.sensor(sm);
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
        segL = Ui.pillText(this, "Soldan başla", Ui.GOLD, 0xFF04181B, 0);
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
        dbgTxt.setVisibility(View.GONE);
        heardTxt = Ui.pillText(this, "", 0xCC081A1E, Ui.GOLD, 0); heardTxt.setTextSize(14); heardTxt.setVisibility(View.GONE);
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
        sensBar = new LinearLayout(this); sensBar.setGravity(Gravity.CENTER);
        TextView less = Ui.pillText(this, "  −  ", Ui.DARK, Color.WHITE, Ui.GOLD), more = Ui.pillText(this, "  +  ", Ui.DARK, Color.WHITE, Ui.GOLD);
        sensTxt = Ui.pillText(this, "", Ui.DARK, Color.WHITE, 0);
        less.setTextSize(20); more.setTextSize(20);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2); sl.setMargins(dp(4), 0, dp(4), dp(8));
        sensBar.addView(less, sl); sensBar.addView(sensTxt, sl); sensBar.addView(more, sl);
        lower.addView(sensBar);
        less.setOnClickListener(v -> setSens(ScanData.sens - 1));
        more.setOnClickListener(v -> setSens(ScanData.sens + 1));
        SettingsSheet.load(this); setSens(ScanData.sens);
        camBar = new LinearLayout(this); camBar.setGravity(Gravity.CENTER);
        TextView anaBtn = Ui.pillText(this, "Analiz", Ui.GOLD, 0xFF04181B, 0);
        TextView newBtn = Ui.pillText(this, "Yeni tarama", Ui.DARK, Ui.GOLD, Ui.GOLD);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2); cl.setMargins(dp(3), 0, dp(3), dp(18));
        driftBtn = Ui.pillText(this, "Kayma testi", Ui.DARK, Color.WHITE, Ui.GOLD);
        camBar.addView(anaBtn, cl); camBar.addView(driftBtn, cl); camBar.addView(newBtn, cl);
        driftBtn.setOnClickListener(v -> driftCheck());
        lower.addView(camBar);
        bottom = new LinearLayout(this); bottom.setOrientation(LinearLayout.VERTICAL); 
        bottom.setPadding(dp(12), 0, dp(12), dp(6));
        LinearLayout st = new LinearLayout(this); st.setGravity(Gravity.CENTER);
        statusTxt = Ui.text(this, "", 16, Color.WHITE, true); statusTxt.setGravity(Gravity.CENTER); statusTxt.setLines(2);
        statusTxt.setFontFeatureSettings("tnum");
        lenTxt = Ui.text(this, "", 15, Color.WHITE, true); lenTxt.setGravity(Gravity.END | Gravity.CENTER_VERTICAL); lenTxt.setFontFeatureSettings("tnum"); lenTxt.setLines(2);
        st.addView(statusTxt, new LinearLayout.LayoutParams(0, -2, 1f)); st.addView(lenTxt, new LinearLayout.LayoutParams(dp(84), -2));
        bottom.addView(st);
        st.setVisibility(View.GONE);
        LinearLayout btns = new LinearLayout(this); btns.setPadding(0, 0, 0, 0); btns.setGravity(Gravity.BOTTOM);
        btnRef = new Ui.RoundButton(this, Ui.RoundButton.TARGET, 40);
        btnStart = new Ui.RoundButton(this, Ui.RoundButton.PLAY, 48);
        btnNext = new Ui.RoundButton(this, Ui.RoundButton.NEXT, 40);
        startLbl = Ui.text(this, "Başlat", 15, Color.WHITE, true);
        btns.addView(col(btnRef, Ui.text(this, "Kalibrasyon", 13, 0xFFCCCCCC, true)), new LinearLayout.LayoutParams(0, -2, 1f));
        btns.addView(col(btnStart, startLbl), new LinearLayout.LayoutParams(0, -2, 1f));
        btns.addView(col(btnNext, Ui.text(this, "Hat bitti", 15, Color.WHITE, true)), new LinearLayout.LayoutParams(0, -2, 1f));
        bottom.addView(btns);
        // düğme altı yazıları gizli
        for (int i = 0; i < btns.getChildCount(); i++) ((LinearLayout) btns.getChildAt(i)).getChildAt(1).setVisibility(View.GONE);
        lower.addView(bottom);
        root.addView(lower, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        panel = new AnalysisPanel(this, new AnalysisPanel.Listener() {
            public void onBack() { panel.setVisibility(View.GONE); }
            public void onNew() { panel.setVisibility(View.GONE); newScan(); settings(); }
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
        btnNext.setOnClickListener(v -> { if (phase == SCAN && laneState == WALK) endLane("düğme"); else toast("Yürürken kullanılır"); });
        anaBtn.setOnClickListener(v -> showPanel());
        newBtn.setOnClickListener(v -> { newScan(); settings(); });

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
        SettingsSheet sheet = new SettingsSheet(this, wantLanes, spacing, laneLen, stepLen, guideOn, beepOn, (n, sp, len, stp, g, bp) -> {
            if (!armed) { resetWarm(); armed = true; }
            wantLanes = Math.max(1, Math.min(MAX_LANES, n)); spacing = sp; laneLen = len; stepLen = stp; guideOn = g; beepOn = bp;
            getPreferences(MODE_PRIVATE).edit().putBoolean("rehber", g).apply();
        });
        sheet.setOnDismissListener(x -> { sheetOpen = false; setSens(ScanData.sens); });
        sheetOpen = true;
        sheet.show();
    }
    void setSide(int s) {
        if (phase >= SCAN) { toast("Tarama başladı, yön değişmez"); return; }
        side = s;
        segL.setBackground(s > 0 ? Ui.pill(this, Ui.GOLD, 0) : null); segL.setTextColor(s > 0 ? 0xFF04181B : Color.WHITE);
        segR.setBackground(s < 0 ? Ui.pill(this, Ui.GOLD, 0) : null); segR.setTextColor(s < 0 ? 0xFF04181B : Color.WHITE);
        hint.invalidate();
    }
    void resetWarm() { ready = false; warm = 0; warmT = 0; warmStart = 0; }
    void retake() { if (phase >= SCAN) return; phase = CAMERA; }
    void newScan() { targets = null; selTarget = 0; armed = false; refCollecting = false; checking = false; if (refView != null) refView.setVisibility(View.GONE); refPos = null; scanH = Float.NaN; reader.release(); calibrated = false; base = Float.NaN; resetWarm(); data = null; bSum = null; bCnt = null; lane = 0; laneState = WAIT_CAL; paused = false; phase = CAMERA; }

    // =================================================================== ARCore ayar modları (takip yüzdesini canlı karşılaştırmak için)
    static final String[] MODES = {"varsayılan", "odak otomatik", "derinlik kapalı", "görüntü sabitleme (EIS)", "odak otomatik + derinlik kapalı", "sade (ARCore varsayılanı)"};
    int modeIdx = 0;
    Config buildConfig(int m) {
        // sahada noktayı bırakmayan çizgi testiyle birebir aynı ayar
        Config c = new Config(session);
        c.setPlaneFindingMode(Config.PlaneFindingMode.HORIZONTAL);
        c.setInstantPlacementMode(Config.InstantPlacementMode.DISABLED);
        c.setUpdateMode(Config.UpdateMode.LATEST_CAMERA_IMAGE);
        c.setFocusMode(Config.FocusMode.AUTO);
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
            case CAMERA: case DRAG:
                if (!armed) { arm(); break; }
                toast("Yere basıp parmağınızı ileri sürükleyin"); break;
            case DRAWN: startScan(); break;
            case SCAN:
                if (laneState == WALK) paused = !paused;
                else if (laneState == GOTO) startWalk();
                else calibrateCmd();
                break;
            case RESULT: showPanel(); break;
        }
    }
    void arm() { if (armed) return; resetWarm(); armed = true; Beeper.tone(1200, 120); }
    void startScan() {
        data = new ScanData(nLanes, spacing, laneLen, side);
        int bins = (int) Math.ceil(laneLen / 0.1f) + 1;
        bSum = new float[nLanes][bins]; bCnt = new int[nLanes][bins];
        lane = 0; paused = false; scanH = Float.NaN; phase = SCAN;
        if (!calibrated) { laneState = WAIT_CAL; startRef(); } else laneState = GOTO;
    }
    void calibrateCmd() {
        if (phase == SCAN && laneState == WALK) { toast("Yürürken kalibrasyon yapılmaz"); return; }
        startRef();
    }
    void setPaused(boolean p) { paused = p; }
    void startWalk() {
        if (!camTrack) { toast("Kamera takip etmiyor: telefonu yola doğru tutup biraz gezdirin"); return; }
        if (!lineOk) { toast("Çizgi aranıyor: başlangıç noktasına bakın"); return; }
        laneCoords();
        if (Math.hypot(curS, curOff) > RING_R) { toast("Halkanın tam üstüne gelin"); return; }
        onRing = false; ringSince = 0;
        laneState = WALK; paused = false; maxS = 0; progress = 0;
        maxS = Math.max(0, Math.min(curS, RING_R)); lastStepT = SystemClock.elapsedRealtime();
        Beeper.tone(1200, 150);
        say("Yürüyün");
    }
    static final float RING_R = 0.18f;          // halkanın dış yarıçapı kadar (m)
    /** Kameranın (telefonun) konumundan: bu hattaki ilerleme ve yana sapma (metre) */
    void laneCoords() {
        float x, z; synchronized (camP) { x = camP[0]; z = camP[2]; }
        synchronized (O) {
            float u = laneU[lane], w0 = laneW[lane];
            float sx = O[0] + Rv[0] * u + D[0] * w0, sz = O[2] + Rv[2] * u + D[2] * w0;
            curS = (x - sx) * D[0] + (z - sz) * D[2];
            curOff = (x - sx) * Rv[0] + (z - sz) * Rv[2];
        }
    }
    void endLane(String why) {
        if (phase != SCAN || laneState != WALK) return;
        data.done[lane] = true;
        Beeper.tone(1500, 160);
        int ln = lane + 1;
        toast("Hat " + ln + " bitti: " + why);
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
        panel.setData(data, null);          // ekran kamerada kalır; "Analiz" ile ayrıntı ve Kaydet açılır
        targets = panel.anomalies(); selTarget = 0; arrived = false;
        snapReq = true;
    }
    void setSens(int v) {
        ScanData.sens = Math.max(1, Math.min(10, v));
        sensTxt.setText("Hassasiyet " + ScanData.sens);
        SettingsSheet.save(this);
        if (phase == RESULT && data != null && panel != null) targets = panel.anomalies();
    }
    void showPanel() { if (data != null && data.grid != null) { panel.redraw(); panel.setVisibility(View.VISIBLE); } }
    @Override public void onBackPressed() { if (panel.getVisibility() == View.VISIBLE) panel.setVisibility(View.GONE); else super.onBackPressed(); }

    // ---- kalibrasyon (zemin referansı)
    void startRef() {
        if (refCollecting) return;
        if (phase == RESULT) { toast("Kayma testi ya da yeni tarama seçin"); return; }
        if (mag == null || !has || SystemClock.elapsedRealtime() - lastRead > 1000) { toast("Manyetik sensör verisi yok"); return; }
        reader.freeze();            // kalibrasyondan itibaren telefonun düzeltmesi değişmez
        synchronized (refList) { refList.clear(); }
        refT0 = SystemClock.elapsedRealtime(); refCollecting = true;
        if (phase == SCAN && laneState != WALK) laneState = CAL;
        refView.mode = 1; refView.setVisibility(View.VISIBLE);
    }
    void finishRef() {
        refCollecting = false;
        float s = 0, s2 = 0; int n;
        synchronized (refList) { n = refList.size(); for (float v : refList) { s += v; s2 += v * v; } }
        if (checking) {
            checking = false;
            if (n < 10) { refView.setVisibility(View.GONE); toast("Ölçüm alınamadı, tekrar deneyin"); return; }
            float diff = s / n - base, lim = Math.max(2f, noise * 3);
            refView.mode = 2; refView.value = diff; refView.noise = noise; refShowUntil = SystemClock.elapsedRealtime() + 3000;
            boolean ok = Math.abs(diff) <= lim;
            Beeper.tone(ok ? 1320 : 400, ok ? 150 : 600);
            String msg = ok ? "Sıfır noktası yerinde: kayma görünmüyor" : "Değer kaymış: taramayı tekrarlayın";
            toast(msg + String.format(TR, " (%+.1f µT)", diff)); say(msg);
            return;
        }
        if (n < 10) { refView.setVisibility(View.GONE); if (phase == SCAN) laneState = calibrated ? GOTO : WAIT_CAL; toast("Ölçüm alınamadı, tekrar deneyin"); return; }
        float m = s / n; base = m; noise = (float) Math.sqrt(Math.max(0, s2 / n - m * m));
        refView.mode = 2; refView.value = m; refView.noise = noise; refShowUntil = SystemClock.elapsedRealtime() + 3000;
        calibrated = true; Beeper.tone(1200, 120);
        refPos = null;
        if (phase >= DRAWN && lineOk && camTrack) refPos = fromOrigin();
        if (m < 20 || m > 75) toast("Zemin değeri olağan dışı: metalden uzaklaşın, havada 8 çizip yeni tarama açın");
        if (phase == DRAWN) startScan();                 // Başlat'a basmaya gerek yok
        else if (phase == SCAN && laneState != WALK) laneState = GOTO;
    }

    /** Telefonun başlangıç çapasına göre yeri: (sağa, ileri) metre */
    float[] fromOrigin() {
        float x, z, fx, fz; synchronized (camP) { x = camP[0]; z = camP[2]; fx = camF[0]; fz = camF[2]; }
        synchronized (O) {
            float dx = x - O[0], dz = z - O[2];      // {sağa, ileri, bakış yönü sağa, bakış yönü ileri}
            return new float[]{dx * Rv[0] + dz * Rv[2], dx * D[0] + dz * D[2], fx * Rv[0] + fz * Rv[2], fx * D[0] + fz * D[2]};
        }
    }
    /** Tarama sonunda sıfırlama noktasına dönüp aynı değeri okuyor muyuz */
    void driftCheck() {
        if (phase != RESULT || refCollecting || Float.isNaN(base)) return;
        if (mag == null || !has || SystemClock.elapsedRealtime() - lastRead > 1000) { toast("Manyetik sensör verisi yok"); return; }
        if (refPos != null) {
            if (!camTrack || !lineOk) { toast("Çizgi aranıyor: başlangıç noktasına bakın"); return; }
            float[] p = fromOrigin();
            float dist = (float) Math.hypot(p[0] - refPos[0], p[1] - refPos[1]);
            if (dist > 0.3f) { toast(String.format(TR, "Sıfırladığınız noktaya dönün (%.1f m uzaktasınız)", dist)); return; }
            if (p[2] * refPos[2] + p[3] * refPos[3] < 0.87f) { toast("Sıfırlarken baktığınız yöne dönün"); return; }
        } else toast("Sıfırladığınız yerde, aynı tutuşla bekleyin");
        synchronized (refList) { refList.clear(); }          // düzeltme aynı kalır: freeze çağrılmaz
        refT0 = SystemClock.elapsedRealtime(); checking = true; refCollecting = true;
        refView.mode = 1; refView.setVisibility(View.VISIBLE);
    }

    // =================================================================== döngü
    long lastTextUpd;
    static void setT(TextView t, String s) { if (!s.contentEquals(t.getText())) t.setText(s); }
    Runnable uiTick = new Runnable() { public void run() {
        long now = SystemClock.elapsedRealtime();
        if (refCollecting) { refView.progress = Math.min(1f, (now - refT0) / 3000f); refView.invalidate(); if (now - refT0 >= 3000) finishRef(); }
        else if (refView.mode == 2 && now > refShowUntil) { refView.mode = 0; refView.setVisibility(View.GONE); }

        int ph = phase;
        if (!lineOk) { ringSince = 0; onRing = false; }
        if (ph == SCAN && camTrack && lineOk) {
            laneCoords();
            if (laneState == WALK && !paused) {
                // konumu en çok 1,5 m/sn ile izler: ani sıçrama hattı doldurmaz, geride de kalmaz
                float can = 1.5f * Math.min(200, now - lastStepT) / 1000f; lastStepT = now;
                if (curS > maxS) maxS = Math.min(curS, maxS + can);
                progress = Math.max(0, Math.min(1f, maxS / laneLen));
                if (Float.isNaN(scanH) && maxS > 0.4f) scanH = camH;
                if (!Float.isNaN(scanH) && Math.abs(camH - scanH) > 0.12f && now - lastHWarn > 5000) {
                    lastHWarn = now; Beeper.tone(500, 200);
                    String w = camH > scanH ? "Telefonu biraz indirin" : "Telefonu biraz kaldırın";
                    toast(w); say(w);
                }
                if (maxS >= laneLen) endLane("yürüyüş tamam");
                else if (Math.abs(curOff) > Math.max(0.25f, spacing * 0.6f) && now - lastWarn > 2500) { lastWarn = now; Beeper.tone(400, 80); }
            } else if (laneState == GOTO) {
                float hd = camF[0] * D[0] + camF[2] * D[2];
                // halka yeşile döner; üstünde yarım saniyeden biraz uzun durunca yürüme başlar
                onRing = Math.hypot(curS, curOff) <= RING_R;
                if (!onRing || hd <= 0.3f) ringSince = 0;
                else if (ringSince == 0) ringSince = now;
                else if (now - ringSince >= 700) startWalk();
            }
        }
        if (ph >= DRAWN) mini.invalidate();

        String s; String r = "";
        switch (ph) {
            case CAMERA: s = ""; break;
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
        int total = ph < DRAWN ? wantLanes : nLanes;
        setT(pillHat, f("Hat %d / %d", Math.min(total, lane + 1), total) + (ph <= DRAWN ? "  ›" : ""));
        hint.setVisibility(ph == CAMERA || ph == DRAG || ph == DRAWN || !lineOk || (!camTrack && ph != RESULT) || (ph == RESULT && camTrack && panel.getVisibility() != View.VISIBLE) ? View.VISIBLE : View.GONE);
        hint.lost = !camTrack; hint.invalidate();
        retakeBtn.setVisibility(ph == DRAWN ? View.VISIBLE : View.INVISIBLE);
        mini.setVisibility(ph >= DRAWN ? View.VISIBLE : View.INVISIBLE);
        boolean panelOn = panel.getVisibility() == View.VISIBLE;
        camBar.setVisibility(ph == RESULT && !panelOn ? View.VISIBLE : View.GONE);
        sensBar.setVisibility(ph >= DRAWN && !panelOn ? View.VISIBLE : View.GONE);
        bottom.setVisibility(ph == RESULT ? View.GONE : View.VISIBLE);
        btnStart.setFilled((ph == CAMERA && !armed) || ph == DRAWN || (ph == SCAN && (laneState == WAIT_CAL || laneState == GOTO)));
        btnStart.setIcon(ph == SCAN && laneState == WALK && !paused ? Ui.RoundButton.PAUSE : Ui.RoundButton.PLAY);
        setT(startLbl, ph == SCAN && laneState == WALK ? (paused ? "Devam" : "Duraklat") : "Başlat");
        btnRef.setFilled(refCollecting);
        ui.postDelayed(this, 100);
    }};

    // =================================================================== sensörler
    @Override public void onSensorChanged(SensorEvent e) {
        float t = reader.read(e);
        long now = SystemClock.elapsedRealtime();
        lastRead = now;
        smooth = filt.add(t); has = true;
        float quick = recFilt.add(t);
        if (refCollecting && now - refT0 >= 500) synchronized (refList) { refList.add(smooth); }   // süzgeç otursun
        if (phase == SCAN && laneState == WALK && !paused && camTrack && lineOk && now - lastPoseT <= 150 && now >= jumpUntil && !Float.isNaN(base) && now - lastSample >= 40) {
            lastSample = now;
            float d = quick - base;
            laneCoords();
            if (curS < -0.15f || curS > laneLen + 0.2f) return;
            if (Math.abs(curOff) > Math.max(0.4f, spacing)) return;      // hattan çok uzak: kaydetme
            float s = Math.max(0, Math.min(laneLen, curS));
            data.add(lane, s, d, laneU[lane] + curOff, camH);   // derinlik hesabı gerçek telefon yüksekliğini kullanır
            int k = Math.min(bSum[lane].length - 1, (int) (s / 0.1f));
            bSum[lane][k] += d; bCnt[lane][k]++;
            float a = Math.abs(d), thr = ScanData.scale(Math.max(2f, noise * 3), noise);   // hassasiyet bip eşiğini de değiştirir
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
        /** Yerdeki renkli haritanın üstüne, hat boyunca 50 cm'de bir ölçülen değer */
        void values(Canvas c) {
            ScanData sd = data; if (sd == null || sd.grid == null || !camTrack || !lineOk) return;
            float d = getResources().getDisplayMetrics().density, w = getWidth(), h = getHeight();
            float[] m = new float[16]; synchronized (labelVp) { System.arraycopy(labelVp, 0, m, 0, 16); }
            float[] in = new float[4], out = new float[4];
            p.setTypeface(Ui.font(getContext(), true)); p.setTextAlign(Paint.Align.CENTER); p.setStyle(Paint.Style.FILL);
            for (int l = 0; l < sd.nLanes; l++) for (float at = 0.25f; at < sd.length; at += 0.5f) {
                float u = laneU[l], wd = laneW[l] + at;
                synchronized (O) { in[0] = O[0] + Rv[0] * u + D[0] * wd; in[1] = O[1] + 0.01f; in[2] = O[2] + Rv[2] * u + D[2] * wd; }
                in[3] = 1;
                android.opengl.Matrix.multiplyMV(out, 0, m, 0, in, 0);
                if (out[3] <= 0.2f) continue;                       // arkada ya da çok yakın
                float x = (out[0] / out[3] + 1) / 2 * w, y = (1 - out[1] / out[3]) / 2 * h;
                if (x < 0 || x > w || y < 0 || y > h) continue;
                float v = sd.grid[l][sd.row(at)];
                float k = Math.max(0.6f, Math.min(1.2f, 1.6f / out[3]));   // uzaktaki etiket küçülür
                String t = String.format(new Locale("tr", "TR"), "%+.1f", v);
                p.setTextSize(15 * d * k);
                float half = p.measureText(t) / 2 + 6 * d * k;
                int col = ScanData.color(v, sd.range(1f));
                p.setColor(0xD0000000 | (col & 0x00FFFFFF)); c.drawRoundRect(x - half, y - 12 * d * k, x + half, y + 9 * d * k, 8 * d, 8 * d, p);
                // açık zeminde koyu, koyu zeminde beyaz yazı
                boolean light = Color.red(col) * 0.3f + Color.green(col) * 0.6f + Color.blue(col) * 0.1f > 130;
                p.setColor(light ? 0xFF04181B : Color.WHITE); c.drawText(t, x, y + 4 * d * k, p);
            }
            guide(c, m);
        }
        /** Hedefleri yerde işaretler; seçili hedefe telefonun baktığı yöne göre yol tarif eder */
        void guide(Canvas c, float[] m) {
            java.util.List<float[]> list = targets; if (list == null || list.isEmpty()) return;
            float d = getResources().getDisplayMetrics().density, w = getWidth(), h = getHeight();
            int sel = selTarget % list.size();
            float[] in = new float[4], out = new float[4];
            float tx = 0, tz = 0;
            for (int i = 0; i < list.size(); i++) {
                float[] q = list.get(i);
                synchronized (O) { in[0] = O[0] + Rv[0] * q[5] + D[0] * q[6]; in[1] = O[1] + 0.01f; in[2] = O[2] + Rv[2] * q[5] + D[2] * q[6]; }
                in[3] = 1;
                if (i == sel) { tx = in[0]; tz = in[2]; }
                android.opengl.Matrix.multiplyMV(out, 0, m, 0, in, 0);
                if (out[3] <= 0.2f) continue;
                float x = (out[0] / out[3] + 1) / 2 * w, y = (1 - out[1] / out[3]) / 2 * h;
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth((i == sel ? 5 : 2) * d); p.setColor(i == sel ? Ui.GOLD : Color.WHITE);
                c.drawCircle(x, y, (i == sel ? 24 : 16) * d, p);
                p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE); p.setTextSize(18 * d);
                p.setShadowLayer(4 * d, 0, 0, Color.BLACK); c.drawText(String.valueOf(i + 1), x, y - 30 * d, p); p.clearShadowLayer();
            }
            float px, pz, fx, fz;
            synchronized (camP) { px = camP[0]; pz = camP[2]; fx = camF[0]; fz = camF[2]; }
            float dx = tx - px, dz = tz - pz, ahead = dx * fx + dz * fz, right = -dx * fz + dz * fx, dist = (float) Math.hypot(dx, dz);
            String go;
            if (dist <= 0.12f) {
                go = "TAM BURASI";
                if (!arrived) { arrived = true; Beeper.tone(1500, 250); vib(150); say("Tam burası"); }
            } else {
                if (dist > 0.3f) arrived = false;
                go = "";
                if (Math.abs(ahead) >= 0.08f) go = far(Math.abs(ahead)) + (ahead > 0 ? " ileri" : " geri");
                if (Math.abs(right) >= 0.08f) go += (go.isEmpty() ? "" : " · ") + far(Math.abs(right)) + (right > 0 ? " sağa" : " sola");
                if (go.isEmpty()) go = "Çok yakın: " + far(dist);
            }
            p.setStyle(Paint.Style.FILL); p.setShadowLayer(5 * d, 0, 0, Color.BLACK);
            p.setColor(dist <= 0.12f ? Ui.GREEN : Color.WHITE); p.setTextSize(24 * d); c.drawText(go, w / 2, h * 0.24f, p);
            p.setColor(Ui.GOLD); p.setTextSize(14 * d);
            c.drawText("Hedef " + (sel + 1) + "/" + list.size() + (list.get(sel)[3] >= 0 ? " · derinlik ≈ " + Math.round(list.get(sel)[9] * 100) + " cm" : "") + (list.get(sel)[8] > 0 ? " (yan iz olabilir)" : list.get(sel)[7] > 0 ? "" : " (kaba)") + (list.size() > 1 ? " · ekrana dokun: sıradaki" : ""), w / 2, h * 0.24f + 24 * d, p);
            // hedefin yanında canlı değer: artı şeklinde geçip en güçlü yeri bulmak için
            if (sel != seenSel || dist > 0.6f) { seenSel = sel; seenPeak = 0; }
            if (dist <= 0.5f && has && !Float.isNaN(base)) {
                float v = smooth - base;
                if (Math.abs(v) > Math.abs(seenPeak)) seenPeak = v;
                p.setColor(Color.WHITE); p.setTextSize(17 * d);
                c.drawText(String.format(new Locale("tr", "TR"), "Şimdi %+.1f · en güçlü %+.1f µT", v, seenPeak), w / 2, h * 0.24f + 50 * d, p);
                p.setTextSize(13 * d); c.drawText("Aynı yükseklikte artı çizerek gezdirin", w / 2, h * 0.24f + 70 * d, p);
            }
            p.clearShadowLayer();
        }
        String far(float m) { return m < 1 ? Math.round(m * 20) * 5 + " cm" : String.format(new Locale("tr", "TR"), "%.1f m", m); }
        @Override protected void onDraw(Canvas c) {
            if (phase == RESULT) { values(c); return; }
            if (phase != CAMERA) {
                // şerit metre: yalnız çizgiyi çekerken ve bıraktıktan sonra (yürürken yazmaz)
                String meter = null; Locale tr = new Locale("tr", "TR");
                if (phase == DRAG) {
                    meter = String.format(tr, "%.1f m", dragLen);
                } else if (phase == DRAWN) meter = String.format(tr, "Hat boyu %.1f m", laneLen);
                if (meter != null) {
                    float d = getResources().getDisplayMetrics().density;
                    p.setStyle(Paint.Style.FILL); p.setTextAlign(Paint.Align.CENTER); p.setTypeface(Ui.font(getContext(), true));
                    // en üstte, düğmelerin üzerindeki boş şeritte; açık renkli zeminde de okunsun diye koyu kutuda
                    int[] a = new int[2], b = new int[2]; pillHat.getLocationOnScreen(a); getLocationOnScreen(b);
                    float gap = Math.max(34 * d, a[1] - b[1]), size = Math.min(28 * d, gap - 12 * d), cy = gap / 2;
                    p.setTextSize(size);
                    float half = p.measureText(meter) / 2 + 14 * d;
                    p.setColor(0xD0061215); c.drawRoundRect(getWidth() / 2f - half, cy - size * 0.68f, getWidth() / 2f + half, cy + size * 0.68f, size, size, p);
                    p.setColor(Color.WHITE); c.drawText(meter, getWidth() / 2f, cy + size * 0.36f, p);
                }
                if ((lost || !lineOk) && phase != RESULT) {      // çizgiler neden kayboldu belli olsun
                    float d = getResources().getDisplayMetrics().density;
                    p.setStyle(Paint.Style.FILL); p.setTextAlign(Paint.Align.CENTER); p.setTypeface(Ui.font(getContext(), true));
                    p.setColor(Color.WHITE); p.setTextSize(18 * d); p.setShadowLayer(4 * d, 0, 0, Color.BLACK);
                    c.drawText(lost ? "Takip koptu: zemine doğru tutun" : "Çizgi aranıyor: başlangıç noktasına bakın", getWidth() / 2f, getHeight() * 0.42f, p);
                    p.clearShadowLayer();
                }
                return;
            }
            if (!armed) {                                   // zemin tanıma için BAŞLA bekleniyor
                float d = getResources().getDisplayMetrics().density;
                p.setStyle(Paint.Style.FILL); p.setTextAlign(Paint.Align.CENTER); p.setTypeface(Ui.font(getContext(), true));
                p.setColor(Color.WHITE); p.setTextSize(18 * d); p.setShadowLayer(4 * d, 0, 0, Color.BLACK);
                c.drawText("Hazır olunca ▶ Başlat'a basın", getWidth() / 2f, getHeight() * 0.42f, p);
                p.clearShadowLayer();
                return;
            }
            long since = SystemClock.elapsedRealtime() - readyAt;
            if (ready && since > 2000) return;
            float d = getResources().getDisplayMetrics().density, cx = getWidth() / 2f, cy = getHeight() * 0.42f, R = 74 * d;
            p.setStyle(Paint.Style.FILL); p.setColor(0x99020A0E); c.drawCircle(cx, cy, R * 1.12f, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(10 * d); p.setColor(0x55FFFFFF); c.drawCircle(cx, cy, R, p);
            p.setStrokeCap(Paint.Cap.ROUND); p.setColor(ready ? Ui.GREEN : Ui.GOLD);
            c.drawArc(cx - R, cy - R, cx + R, cy + R, -90, 360 * (ready ? 1f : warm), false, p);
            p.setStrokeCap(Paint.Cap.BUTT);
            p.setStyle(Paint.Style.FILL); p.setTextAlign(Paint.Align.CENTER); p.setTypeface(Ui.font(getContext(), true));
            p.setColor(Color.WHITE); p.setTextSize((ready ? 32 : 30) * d);
            c.drawText(ready ? "HAZIR" : "%" + Math.round(warm * 100), cx, cy + 11 * d, p);
            if (!ready) {
                String t = lost ? "Zemine doğru tutun" : warm < 0.4f ? "Zemine doğru sabit tutun"
                        : warm < 0.7f ? "Hafifçe sağa çevirin" : "Hafifçe sola çevirin";
                p.setTextSize(17 * d); p.setShadowLayer(4 * d, 0, 0, Color.BLACK);
                c.drawText(t, cx, cy + R + 36 * d, p);
                p.clearShadowLayer();
            }
        }
    }
    float tx0, ty0, lastTx, lastTy;
    @SuppressLint("ClickableViewAccessibility")
    void installTouch(View v) {
        v.setOnTouchListener((vv, e) -> {
            int a = e.getActionMasked(); float x = e.getX(), y = e.getY();
            if (phase == RESULT && a == MotionEvent.ACTION_DOWN) { selTarget++; arrived = false; return true; }
            if (phase == CAMERA || phase == DRAG) {
                int k = a == MotionEvent.ACTION_DOWN ? 1 : a == MotionEvent.ACTION_MOVE ? 2 : (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) ? 3 : 0;
                if (k > 0) touches.add(new float[]{k, x, y});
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
            p.setStyle(Paint.Style.FILL); p.setColor(0xCC061215); c.drawRoundRect(0, 0, w, h, 14 * d, 14 * d, p);
            int n = nLanes; float sp = spacing, L = laneLen;
            float lo = 0, hi = 0;
            for (int i = 0; i < n; i++) { lo = Math.min(lo, laneU[i]); hi = Math.max(hi, laneU[i]); }
            float mid = (lo + hi) / 2, W = hi - lo + 1.0f, H = L + 1.2f, sc = Math.min((w - 12 * d) / W, (h - 12 * d) / H);
            float cx = w / 2, by = h - 6 * d - 0.6f * sc;   // hatların başı
            for (int i = 0; i < n; i++) {
                float u = laneU[i], x = cx + (u - mid) * sc;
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
                float x = cx + (u - mid) * sc, y = by - s * sc;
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
        if (voice.isOn()) { voiceWanted = false; voice.stop(); micBtn.setOff(true); heardTxt.setVisibility(View.GONE); toast("Sesli komut kapalı"); return; }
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
        } else if (word(t, "başla", "basla", "start") && phase == CAMERA && !armed) {
            c = "Başla"; arm();
        } else if (word(t, "başla", "basla", "start") && phase == SCAN && laneState == GOTO) {
            c = "Başla"; startWalk();
        } else if (word(t, "bitti", "sonraki", "geç", "gec", "atla")) {
            if (phase == SCAN && laneState == WALK && maxS >= laneLen * 0.5f) { c = "Hat bitti"; endLane("sesli komut"); }   // yürünmeden sesle bitmez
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
        heardTxt.setText("🎤 " + c);
    }
    final Runnable hideHeard = () -> heardTxt.setVisibility(View.GONE);

    // =================================================================== kaydet
    void save() {
        final ScanData d = data; if (d == null) return;
        final EditText in = new EditText(this);
        in.setSingleLine(); in.setText("Deneme " + (ScanStore.list(this).size() + 1)); in.setSelectAllOnFocus(true);
        AlertDialog dlg = new AlertDialog.Builder(this).setTitle("Taramaya isim verin").setView(in)
                .setPositiveButton("Kaydet", (x, w) -> {
                    String n = in.getText().toString().trim();
                    store(d, n.isEmpty() ? "Deneme" : n);
                })
                .setNegativeButton("Vazgeç", null).create();
        dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        dlg.show();
        in.requestFocus();
    }
    void store(final ScanData d, final String name) {
        final Bitmap png = panel.render2D(); final Bitmap snap = panel.snapshot;
        final String stamp = name.replaceAll("[\\\\/:*?\"<>|]", "_") + "_" + new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date());
        new Thread(() -> {
            String where;
            try {
                ScanStore.save(this, name, d, snap);
                where = write("BT_Tarama_" + stamp + ".csv", "text/csv", os -> os.write(d.csv().getBytes("UTF-8")));
                write("BT_Tarama_" + stamp + "_2D.png", "image/png", os -> png.compress(Bitmap.CompressFormat.PNG, 100, os));
                if (snap != null) write("BT_Tarama_" + stamp + "_harita.jpg", "image/jpeg", os -> snap.compress(Bitmap.CompressFormat.JPEG, 90, os));
            } catch (Exception e) { where = null; }
            final String w = where;
            ui.post(() -> toast(w == null ? "Kaydedilemedi" : "\"" + name + "\" kaydedildi"));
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
                java.util.List<CameraConfig> first = session.getSupportedCameraConfigs(new CameraConfigFilter(session));
                if (!first.isEmpty()) session.setCameraConfig(first.get(0));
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
            float w = getWidth(), cx = w / 2f, cy = getHeight() / 2f, R = w * 0.34f, d = getResources().getDisplayMetrics().density;
            p.setStyle(Paint.Style.FILL); p.setColor(0x66101010); c.drawCircle(cx, cy, R, p);
            p.setStrokeCap(Paint.Cap.ROUND); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(14 * d); p.setColor(0x66FFFFFF);
            c.drawCircle(cx, cy, R, p);
            if (mode == 1) {
                p.setColor(0xFFFF9A3C);
                c.drawArc(cx - R, cy - R, cx + R, cy + R, -90, 360 * progress, false, p);
            } else if (mode == 2) {
                p.setColor(Ui.GREEN);
                c.drawCircle(cx, cy, R, p);
                p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE); p.setTextAlign(Paint.Align.CENTER);
                p.setFakeBoldText(true); p.setTextSize(R * .5f);
                c.drawText(String.format(TR, "%.1f", value), cx, cy + R * .08f, p);
                p.setTextSize(R * .2f);
                c.drawText("µT", cx, cy + R * .42f, p);
                p.setFakeBoldText(false);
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
        /** Kamera zemine bakıyor ve takip sürüyorken dolar. Zemin küçük görünse de 20 sn sonra hazır sayılır. */
        void warmUp(Frame fr, long now) {
            long dt = warmT == 0 ? 0 : Math.min(200, now - warmT); warmT = now;
            if (lookDown > -0.35f) return;
            HitResult h = floorHit(fr, vw * 0.5f, vh * 0.6f);
            if (h == null) return;
            if (warmStart == 0) warmStart = now;
            Plane pl = (Plane) h.getTrackable();
            boolean wide = pl.getExtentX() * pl.getExtentZ() >= 0.8f;
            warm = Math.min(wide ? 1f : 0.9f, warm + dt / WARM_MS);
            if (warm >= 1f || (warm >= 0.9f && now - warmStart >= 20000)) {
                warm = 1f; ready = true; readyAt = now;
                ui.post(() -> { Beeper.tone(1320, 200); say("Hazır"); });
            }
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
            if (tr) { lastOk = now; okFrames++; if (!sameFrame) lastPoseT = now; }
            else {
                lastReason = cam.getTrackingState().name() + "/" + cam.getTrackingFailureReason().name();
                Integer c0 = reasons.get(lastReason); reasons.put(lastReason, c0 == null ? 1 : c0 + 1);
            }
            // anlık kopmalar yok sayılır: son 0,8 sn içinde takip olduysa "var" kabul
            camTrack = now - lastOk < 800;
            dbg = "Takip %" + trackPct + " · " + fps + " fps · kopma: " + topReason + "\n" + camInfo;
            if (!tr) {
                // takip yokken çizgi çizilmez: eski kamera açısıyla çizilen çizgi ekrana yapışıp sizinle yürür
                if (!camTrack) { touches.clear(); if (!ready) { warm = 0; warmStart = 0; } }
                warmT = 0;
                return;   // kısa kopmada dokunuşlar kuyrukta bekler
            }
            float[] t = cam.getPose().getTranslation(); camY = t[1];
            if (phase >= DRAWN && lineOk) camH = Math.max(0.05f, Math.min(1.6f, camY - O[1]));
            Pose dpo = cam.getDisplayOrientedPose(); float[] zz = dpo.getZAxis(), yy = dpo.getYAxis();
            lookDown = -zz[1];
            float fx = -zz[0] + yy[0], fz = -zz[2] + yy[2], l = (float) Math.hypot(fx, fz);
            synchronized (camP) { System.arraycopy(t, 0, camP, 0, 3); if (l > 1e-3f) { camF[0] = fx / l; camF[2] = fz / l; } }
            cam.getViewMatrix(view, 0); cam.getProjectionMatrix(proj, 0, 0.05f, 80f);
            android.opengl.Matrix.multiplyMM(vp, 0, proj, 0, view, 0);
            android.opengl.Matrix.invertM(inv, 0, vp, 0);

            if (armed && !sheetOpen && !ready && phase == CAMERA) warmUp(fr, now);
            else warmT = 0;
            float[] tc; while ((tc = touches.poll()) != null) onTouch(fr, (int) tc[0], tc[1], tc[2]);

            bn = 0;
            int ph = phase;
            // tahmini zemin kullanıldıysa gerçek zemin bulununca yükseklik bir kez düzeltilir
            if (ph == DRAWN && anchor != null && (builtSide != side || builtCount != wantLanes || builtSpacing != spacing)) buildLanes();
            if (ph >= DRAWN) followAnchor();
            lineOk = ph < DRAWN || anchor == null || anchor.getTrackingState() == TrackingState.TRACKING;
            if (ph == SCAN && lineOk && !sameFrame) {
                // iki kare arasında telefon çizgiye göre yürünemeyecek kadar yer değiştirdiyse takip sıçramıştır
                float[] p = fromOrigin();
                if (prevRel != null && now - prevRelT < 100 && Math.hypot(p[0] - prevRel[0], p[1] - prevRel[1]) > 0.25f) jumpUntil = now + 500;
                prevRel = p; prevRelT = now;
            }
            if (ph == DRAG && anchor != null && anchor.getTrackingState() == TrackingState.TRACKING) {
                // çizgiyi uzatırken de iki uç çapadan okunur: ARCore dünyayı düzeltse bile çizgi zeminde sabit kalır
                Pose ap = anchor.getPose();
                // şerit metre gibi: parmak dururken telefonu kaldırıp ileri tutunca da uç parmağın altındaki zemine gider
                float[] tip = rayFloor(lastX, lastY, ap.ty());
                if (tip != null && Math.hypot(tip[0] - ap.tx(), tip[2] - ap.tz()) < 20) System.arraycopy(ap.inverse().transformPoint(tip), 0, P1l, 0, 3);
                float[] o = ap.getTranslation(), q = ap.transformPoint(P1l);
                System.arraycopy(o, 0, P0, 0, 3);
                System.arraycopy(q, 0, P1, 0, 3);
            }
            if (ph == DRAG) {
                setFrame(P0, P1);
                dragLen = (float) Math.hypot(P1[0] - P0[0], P1[2] - P0[2]);
                drawFirst(dragLen);
            } else if (ph >= DRAWN && !lineOk) {
                hint.postInvalidate();
            } else if (ph >= DRAWN) {
                if (ph == RESULT) {
                    drawHeat();
                    synchronized (labelVp) { System.arraycopy(vp, 0, labelVp, 0, 16); }
                    hint.postInvalidate();
                } else drawLanes(laneLen);
            }
            flush();
            if (snapReq) { snapReq = false; grab(); }
        }

        float[] prevRel; long prevRelT;
        Anchor anchor; Pose anchor0; final float[] Dl = new float[3]; final float[] P1l = new float[3];   // P1l: bitiş ucu, çapaya göre
        void onTouch(Frame fr, int a, float x, float y) {
            if (a == 1 && phase == CAMERA) {
                if (!ready) { ui.post(() -> toast(armed ? "Önce \"HAZIR\" yazmasını bekleyin" : "Önce ▶ Başlat'a basın")); return; }
                if (lookDown > -0.35f) { ui.post(() -> toast("Telefonu yere doğru eğin (ekranda zemin görünsün), sonra basın")); return; }
                HitResult h = floorHit(fr, x, y);
                if (h == null) { ui.post(() -> toast("Zemin bulunamadı: telefonu yerinde döndürmeyin, 1-2 adım yana ve ileri yürüyerek yavaşça gezdirin")); return; }
                // nokta, ölçüm uygulamalarındaki gibi gerçek zemine çapa ile sabitlenir
                clearAnchors(); refPos = null;
                anchor = h.createAnchor(); floorPlane = (Plane) h.getTrackable(); lanes.add(anchor); nLanes = 1; laneU[0] = laneW[0] = 0;
                anchor0 = anchor.getPose();
                float[] p = anchor0.getTranslation();
                System.arraycopy(p, 0, P0, 0, 3); System.arraycopy(p, 0, P1, 0, 3);
                P1l[0] = P1l[1] = P1l[2] = 0;
                lastX = x; lastY = y;
                phase = DRAG;
            } else if (a == 2 && phase == DRAG) {
                lastX = x; lastY = y;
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
                // bitiş ucu da ayrı çapa: yön iki sabit noktadan okunur
                HitResult eh = floorHit(fr, lastX, lastY);
                endAnchor = eh != null ? eh.createAnchor() : session.createAnchor(Pose.makeTranslation(P1[0], P1[1], P1[2]));
                buildLanes();
                phase = DRAWN;
                ui.post(() -> Beeper.tone(1000, 70));
            }
        }
        final java.util.ArrayList<Anchor> lanes = new java.util.ArrayList<>(); Anchor endAnchor; float lastX, lastY;
        int builtSide, builtCount; float builtSpacing;
        Plane floorPlane;
        /** Yan hatlar da ilk nokta gibi zemin düzlemine bağlanır; düzlem yoksa serbest çapa */
        Anchor floorAnchor(Pose pose) {
            Plane pl = floorPlane;
            while (pl != null && pl.getSubsumedBy() != null) pl = pl.getSubsumedBy();
            return pl != null && pl.getTrackingState() == TrackingState.TRACKING ? pl.createAnchor(pose) : session.createAnchor(pose);
        }
        /** İlk çizgiden, seçilen sayı ve aralıkla bütün hatlar; her biri kendi çapasında */
        void buildLanes() {
            for (Anchor a : lanes) if (a != anchor) a.detach();
            lanes.clear(); lanes.add(anchor);
            builtSide = side; builtCount = wantLanes; builtSpacing = spacing;
            for (int i = 1; i < builtCount; i++) {
                float u = builtSide * i * builtSpacing;
                lanes.add(floorAnchor(Pose.makeTranslation(O[0] + Rv[0] * u, O[1], O[2] + Rv[2] * u)));
            }
            nLanes = builtCount;
            for (int i = 0; i < nLanes; i++) { laneU[i] = builtSide * i * builtSpacing; laneW[i] = 0; }
        }
        void clearAnchors() {
            for (Anchor a : lanes) a.detach();
            lanes.clear();
            if (endAnchor != null) endAnchor.detach();
            anchor = null; endAnchor = null;
        }
        /** Her hat kendi çapasından okunur; yön ilk çizginin iki ucundan */
        void followAnchor() {
            if (anchor == null || endAnchor == null) return;
            if (anchor.getTrackingState() != TrackingState.TRACKING) return;
            float[] o = anchor.getPose().getTranslation();
            synchronized (O) {
                System.arraycopy(o, 0, O, 0, 3);
                if (endAnchor.getTrackingState() == TrackingState.TRACKING) {      // yön: iki uç da görülüyorsa güncellenir
                    float[] e = endAnchor.getPose().getTranslation();
                    float dx = e[0] - o[0], dz = e[2] - o[2], l = (float) Math.hypot(dx, dz);
                    if (l >= 0.05f) { D[0] = dx / l; D[1] = 0; D[2] = dz / l; Rv[0] = -D[2]; Rv[1] = 0; Rv[2] = D[0]; }
                }
            }
            // tarama başlamadan önce hatlar yürüme yönüne göre sıralanır
            if (phase == DRAWN) java.util.Collections.sort(lanes, (p, q) -> Float.compare(side * across(p), side * across(q)));
            int n = Math.min(lanes.size(), MAX_LANES);
            for (int i = 0; i < n; i++) {
                if (lanes.get(i).getTrackingState() != TrackingState.TRACKING) continue;
                float[] t = lanes.get(i).getPose().getTranslation();
                laneU[i] = across(lanes.get(i));
                laneW[i] = (t[0] - O[0]) * D[0] + (t[2] - O[2]) * D[2];
            }
            if (n > 0) nLanes = n;
        }
        float across(Anchor a) {
            float[] t = a.getPose().getTranslation();
            return (t[0] - O[0]) * Rv[0] + (t[2] - O[2]) * Rv[2];
        }
        /** Sadece gerçek zemin düzlemi (tahmin yok) */
        HitResult floorHit(Frame fr, float x, float y) {
            for (HitResult h : fr.hitTest(x, y)) {
                Trackable t = h.getTrackable();
                if (t instanceof Plane && ((Plane) t).getType() == Plane.Type.HORIZONTAL_UPWARD_FACING
                        && ((Plane) t).isPoseInPolygon(h.getHitPose())) return h;
            }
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
            synchronized (O) {
                if (l > 0.02f) { D[0] = dx / l; D[1] = 0; D[2] = dz / l; }
                Rv[0] = -D[2]; Rv[1] = 0; Rv[2] = D[0];
                System.arraycopy(a, 0, O, 0, 3);
            }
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
            float R = ScanData.scale(Math.max(3f, noise * 4), noise);
            for (int i = 0; i < n; i++) {
                float u = laneU[i], w0 = laneW[i];
                quadUV(u - hw - .014f, w0, u + hw + .014f, w0 + len, .002f, .08f, .08f, .08f, .75f);
                quadUV(u - hw, w0, u + hw, w0 + len, .003f, 1, 1, 1, .9f);
                arrow(u, w0 + len, .004f, 1, 1, 1, .95f);
                if (bs != null && bc != null && i < bs.length && phase == SCAN) {
                    boolean cur = i == lane && laneState == WALK;
                    if (d != null && (d.done[i] || cur)) {
                        float last = 0; float top = d.done[i] ? len : Math.min(len, maxS);
                        for (int k = 0; k < bs[i].length && k * 0.1f < top; k++) {
                            if (bc[i][k] > 0) last = bs[i][k] / bc[i][k];
                            int col = ScanData.color(last, R);
                            quadUV(u - hw - .008f, w0 + k * .1f, u + hw + .008f, w0 + Math.min(top, (k + 1) * .1f), .005f, Color.red(col) / 255f, Color.green(col) / 255f, Color.blue(col) / 255f, .95f);
                        }
                    }
                }
                float rr = 1, rg = 1, rb = 1;
                if ( (phase == SCAN && i == lane && laneState != WALK)) { rr = .95f; rg = .76f; rb = .3f; }
                if (phase == SCAN && i == lane && laneState == WALK) { rr = .16f; rg = .85f; rb = .27f; }
                if (d != null && d.done[i]) { rr = .16f; rg = .85f; rb = .27f; }
                if (phase == SCAN && i == lane && laneState == GOTO && onRing) { rr = .16f; rg = .85f; rb = .27f; }
                ring(u, w0, .07f, .11f, .006f, rr, rg, rb, 1f);
            }
            // telefonun yerdeki izdüşümü: "buradasınız"
            float px, pz; synchronized (camP) { px = camP[0]; pz = camP[2]; }
            float pu = (px - O[0]) * Rv[0] + (pz - O[2]) * Rv[2], pw = (px - O[0]) * D[0] + (pz - O[2]) * D[2];
            ring(pu, pw, .05f, .09f, .008f, .18f, .6f, 1f, .95f);
        }
        void drawHeat() {
            ScanData d = data; if (d == null || d.grid == null) return;
            int n = d.nLanes, cols = n * 3, rws = Math.max(2, Math.min(60, d.rows));
            float sp = d.spacing, R = d.range(1f), L = d.length;
            for (int ci = 0; ci < cols; ci++) for (int rj = 0; rj < rws; rj++) {
                int l = d.laneAtCol(ci / 3);
                float x0 = laneU[l] - sp / 2 + sp * (ci % 3) / 3, x1 = x0 + sp / 3, w0 = L * rj / rws, w1 = L * (rj + 1) / rws;
                int col = ScanData.color(d.at((ci + .5f) / cols * n - .5f, (rj + .5f) / rws * (d.rows - 1)), R);
                quadUV(x0, laneW[l] + w0, x1, laneW[l] + w1, .003f, Color.red(col) / 255f, Color.green(col) / 255f, Color.blue(col) / 255f, .5f);
            }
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
