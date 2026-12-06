package com.btteknoloji.tarama;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.hardware.*;
import android.media.*;
import android.opengl.*;
import android.os.*;
import android.view.*;
import android.widget.*;

import com.google.ar.core.*;

import java.nio.*;
import java.util.List;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

public class ArActivity extends Activity implements SensorEventListener {
    static final float NOISE = 2f, FULL = 20f;
    // ---- ayarlar
    float en = 2f, boy = 5f, hat = 0.5f;
    TextView vEn, vBoy, vHat, msgView, magView;
    LinearLayout setup, resultBox;
    Button bPlace, bZero, bReset, bSound;
    GLSurfaceView gl;
    MapView map; TextView sum;
    // ---- ARCore
    Session session; boolean installRequested = false;
    volatile boolean placeReq = false, resetReq = false;
    // ---- manyetik
    SensorManager sm; Sensor mag;
    volatile float smooth, base = Float.NaN, total; volatile boolean has; volatile long lastRead;
    float[] hist = new float[20]; int hn = 0;
    boolean sound = true; long lastTick = 0;
    // ---- durum
    volatile String msg = "Yere bakın, halka çıkınca IZGARAYI KOY'a basın";
    Handler ui = new Handler(Looper.getMainLooper());
    String csv = "";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
        FrameLayout root = new FrameLayout(this);
        gl = new GLSurfaceView(this);
        gl.setPreserveEGLContextOnPause(true);
        gl.setEGLContextClientVersion(2);
        gl.setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        gl.setRenderer(new Renderer());
        gl.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
        root.addView(gl, new FrameLayout.LayoutParams(-1, -1));

        // üst bilgi
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL); top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(0xAA06101F); top.setPadding(16, 12, 16, 12);
        top.addView(new LogoView(this, true));
        LinearLayout tx = new LinearLayout(this); tx.setOrientation(LinearLayout.VERTICAL); tx.setPadding(20, 0, 0, 0);
        msgView = text("", 17, Color.WHITE, true);
        magView = text("SENSÖR YOK", 22, 0xFF22CC55, true);
        tx.addView(msgView); tx.addView(magView);
        top.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // alt panel
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setBackgroundColor(0xAA06101F); bottom.setPadding(16, 12, 16, 20);
        setup = new LinearLayout(this); setup.setOrientation(LinearLayout.VERTICAL);
        vEn = text("", 20, Color.WHITE, true); vBoy = text("", 20, Color.WHITE, true); vHat = text("", 20, Color.WHITE, true);
        setup.addView(row("En", vEn, () -> { en = Math.max(0.5f, en - 0.5f); refresh(); }, () -> { en = Math.min(20, en + 0.5f); refresh(); }));
        setup.addView(row("Boy", vBoy, () -> { boy = Math.max(0.5f, boy - 0.5f); refresh(); }, () -> { boy = Math.min(30, boy + 0.5f); refresh(); }));
        setup.addView(row("Hat", vHat, () -> { hat = Math.max(0.2f, hat - 0.1f); refresh(); }, () -> { hat = Math.min(1f, hat + 0.1f); refresh(); }));
        LinearLayout pre = new LinearLayout(this); pre.setGravity(Gravity.CENTER);
        pre.addView(preset("2×4 m", 2, 4)); pre.addView(preset("2×5 m", 2, 5)); pre.addView(preset("3×5 m", 3, 5)); pre.addView(preset("2×10 m", 2, 10));
        setup.addView(pre);
        bottom.addView(setup);
        LinearLayout btns = new LinearLayout(this); btns.setGravity(Gravity.CENTER);
        bPlace = btn("IZGARAYI KOY", 0xFF28B84C);
        bZero = btn("SIFIRLA", 0xFF2A6AC0);
        bSound = btn("SES", 0xFF2A6AC0);
        bReset = btn("RESET", 0xFF555555);
        btns.addView(bPlace); btns.addView(bZero); btns.addView(bSound); btns.addView(bReset);
        bottom.addView(btns);
        root.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        // sonuç
        resultBox = new LinearLayout(this);
        resultBox.setOrientation(LinearLayout.VERTICAL); resultBox.setGravity(Gravity.CENTER_HORIZONTAL);
        resultBox.setBackgroundColor(0xF006101F); resultBox.setPadding(24, 60, 24, 24);
        resultBox.addView(new LogoView(this, true));
        resultBox.addView(text("TARAMA BİTTİ", 24, 0xFF28B84C, true));
        map = new MapView(this);
        resultBox.addView(map, new LinearLayout.LayoutParams(-1, 0, 1f));
        sum = text("", 16, Color.WHITE, false); resultBox.addView(sum);
        LinearLayout rb = new LinearLayout(this); rb.setGravity(Gravity.CENTER);
        Button share = btn("CSV PAYLAŞ", 0xFF2A6AC0), again = btn("YENİ TARAMA", 0xFF28B84C);
        rb.addView(share); rb.addView(again); resultBox.addView(rb);
        resultBox.setVisibility(View.GONE);
        root.addView(resultBox, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        bPlace.setOnClickListener(v -> placeReq = true);
        bReset.setOnClickListener(v -> resetReq = true);
        bSound.setOnClickListener(v -> { sound = !sound; bSound.setText(sound ? "SES" : "SESSİZ"); });
        bZero.setOnClickListener(v -> {
            if (hn < 5) { toast("Sensör verisi yok"); return; }
            float s = 0; int n = Math.min(hn, hist.length);
            for (int i = 0; i < n; i++) s += hist[i];
            base = s / n; resetReq = false; toast("Sıfırlandı. Telefonu hep aynı açıda tutun");
        });
        share.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_SEND); i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT, "BT Tarama CSV"); i.putExtra(Intent.EXTRA_TEXT, csv);
            startActivity(Intent.createChooser(i, "Paylaş"));
        });
        again.setOnClickListener(v -> { resultBox.setVisibility(View.GONE); resetReq = true; });
        refresh();
        ui.post(uiTick);
    }

    // ---- küçük arayüz yardımcıları
    TextView text(String t, int sp, int c, boolean bold) {
        TextView v = new TextView(this); v.setText(t); v.setTextSize(sp); v.setTextColor(c);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD); return v;
    }
    Button btn(String t, int c) {
        Button b = new Button(this); b.setText(t); b.setTextColor(Color.WHITE); b.setBackgroundColor(c);
        b.setTextSize(13); b.setPadding(18, 14, 18, 14);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2); p.setMargins(6, 6, 6, 6); b.setLayoutParams(p);
        return b;
    }
    Button preset(final String t, final float e, final float bo) {
        Button b = btn(t, 0xFF444444); b.setTextSize(12);
        b.setOnClickListener(v -> { en = e; boy = bo; refresh(); }); return b;
    }
    LinearLayout row(String label, TextView val, final Runnable minus, final Runnable plus) {
        LinearLayout r = new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL);
        TextView l = text(label, 18, Color.LTGRAY, false); l.setWidth(150);
        Button m = btn("−", 0xFF2A6AC0), p = btn("+", 0xFF2A6AC0);
        m.setTextSize(22); p.setTextSize(22);
        m.setOnClickListener(v -> minus.run()); p.setOnClickListener(v -> plus.run());
        val.setGravity(Gravity.CENTER);
        r.addView(l); r.addView(m, new LinearLayout.LayoutParams(150, -2));
        r.addView(val, new LinearLayout.LayoutParams(0, -2, 1f));
        r.addView(p, new LinearLayout.LayoutParams(150, -2));
        return r;
    }
    void refresh() {
        vEn.setText(String.format("%.1f m", en)); vBoy.setText(String.format("%.1f m", boy)); vHat.setText(String.format("%d cm", Math.round(hat * 100)));
    }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    Runnable uiTick = new Runnable() { public void run() {
        msgView.setText(msg);
        boolean alive = has && SystemClock.elapsedRealtime() - lastRead < 1000;
        if (mag == null) { magView.setText("SENSÖR YOK"); magView.setTextColor(Color.RED); }
        else if (!alive) { magView.setText("VERİ GELMİYOR"); magView.setTextColor(Color.RED); }
        else {
            float d = dev();
            if (Float.isNaN(d)) { magView.setText(String.format("%.1f µT · SIFIRLA'ya basın", total)); magView.setTextColor(Color.WHITE); }
            else { magView.setText(String.format("%+.1f µT", d)); magView.setTextColor(col(d)); }
        }
        ui.postDelayed(this, 100);
    }};

    // ---- manyetik
    float dev() { return (has && !Float.isNaN(base)) ? smooth - base : Float.NaN; }
    static int col(float d) {
        float a = Math.abs(d);
        if (a < NOISE) return 0xFF22CC55;
        float t = Math.min(1, (a - NOISE) / (FULL - NOISE));
        return d > 0 ? Color.rgb(255, (int) (230 * (1 - t)), 0) : Color.rgb(0, (int) (200 * (1 - t)), 255);
    }
    @Override public void onSensorChanged(SensorEvent e) {
        float t = (float) Math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]);
        total = t; lastRead = SystemClock.elapsedRealtime();
        smooth = !has ? t : smooth * 0.7f + t * 0.3f; has = true;
        hist[hn % hist.length] = t; hn++;
        float d = dev();
        if (!Float.isNaN(d) && sound && placedAndWalking) {
            float a = Math.abs(d); long n = SystemClock.elapsedRealtime();
            if (a > NOISE && n - lastTick > Math.max(90, 700 - a * 30)) { lastTick = n; tone(600 + Math.min(a, FULL) * 60, 55); }
        }
    }
    @Override public void onAccuracyChanged(Sensor s, int a) {}
    volatile boolean placedAndWalking = false;

    void tone(final float f, final int ms) {
        new Thread(() -> {
            try {
                int sr = 22050, n = sr * ms / 1000; short[] d = new short[n];
                for (int i = 0; i < n; i++) d[i] = (short) (Math.sin(2 * Math.PI * f * i / sr) * 12000 * (1 - (float) i / n));
                AudioTrack t = new AudioTrack(AudioManager.STREAM_MUSIC, sr, AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, n * 2, AudioTrack.MODE_STATIC);
                t.write(d, 0, n); t.play(); Thread.sleep(ms + 80); t.release();
            } catch (Exception ignored) {}
        }).start();
    }
    void vib(long ms) { Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE); if (v != null) v.vibrate(ms); }

    // ---- yaşam döngüsü
    @Override protected void onResume() {
        super.onResume();
        if (mag != null) sm.registerListener(this, mag, SensorManager.SENSOR_DELAY_GAME);
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 1); return;
        }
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
                c.setInstantPlacementMode(Config.InstantPlacementMode.LOCAL_Y_UP);
                if (session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) c.setDepthMode(Config.DepthMode.AUTOMATIC);
                session.configure(c);
            }
            session.resume();
            gl.onResume();
        } catch (Exception e) {
            msg = "AR açılamadı: " + e.getClass().getSimpleName() + " " + e.getMessage();
        }
    }
    @Override public void onRequestPermissionsResult(int rc, String[] p, int[] r) {
        if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) return; // onResume tekrar çalışır
        msg = "Kamera izni verilmedi. Ayarlar > Uygulamalar > BT Tarama > İzinler";
    }
    @Override protected void onPause() {
        super.onPause(); sm.unregisterListener(this);
        gl.onPause(); if (session != null) session.pause();
    }

    // ---- sonuç haritası
    class MapView extends View {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        MapView(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) {
            if (cellSum == null) return;
            float w = getWidth(), h = getHeight();
            float cs = Math.min(w / nx, h / ny); float ox = (w - cs * nx) / 2, oy = (h - cs * ny) / 2;
            for (int i = 0; i < nx; i++) for (int j = 0; j < ny; j++) {
                int k = i * ny + j;
                p.setColor(cellCnt[k] == 0 ? 0xFF333333 : col(cellSum[k] / cellCnt[k]));
                c.drawRect(ox + i * cs + 1, oy + (ny - 1 - j) * cs + 1, ox + (i + 1) * cs - 1, oy + (ny - j) * cs - 1, p);
            }
        }
    }
    int nx, ny; float[] cellSum; int[] cellCnt;

    void showResult() {
        StringBuilder sb = new StringBuilder("Hat,Kare,X_m,Y_m,Fark_uT,Okuma\n");
        float best = 0; int bi = -1, bj = -1;
        for (int i = 0; i < nx; i++) for (int j = 0; j < ny; j++) {
            int k = i * ny + j; if (cellCnt[k] == 0) continue;
            float d = cellSum[k] / cellCnt[k];
            sb.append(i + 1).append(',').append(j + 1).append(',').append(String.format(java.util.Locale.US, "%.2f,%.2f,%.2f,%d\n", (i + .5f) * hat, (j + .5f) * hat, d, cellCnt[k]));
            if (Math.abs(d) > Math.abs(best)) { best = d; bi = i; bj = j; }
        }
        csv = sb.toString();
        sum.setText(bi < 0 ? "Manyetik veri kaydedilmedi. Önce SIFIRLA'ya basın." :
                Math.abs(best) < NOISE * 2 ? "Belirgin anomali yok." :
                String.format("En güçlü değişim: Hat %d, Kare %d (%+.1f µT). Tekrar tarayıp doğrulayın.", bi + 1, bj + 1, best));
        map.invalidate(); resultBox.setVisibility(View.VISIBLE);
    }

    // =====================================================================
    class Renderer implements GLSurfaceView.Renderer {
        int bgProg, bgTex, lnProg, vw, vh; boolean vpChanged = true, texSet = false;
        FloatBuffer quad, tex, ndc;
        float[] view = new float[16], proj = new float[16], vp = new float[16];
        Anchor anchor; HitResult lastHit;
        // ızgara
        float cell; int lane; boolean walking, done;
        float[] batch = new float[7 * 6 * 3000]; int bn;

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
        }
        @Override public void onSurfaceChanged(GL10 g, int w, int h) { vw = w; vh = h; GLES20.glViewport(0, 0, w, h); vpChanged = true; }

        @Override public void onDrawFrame(GL10 g) {
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
            Session s = session; if (s == null) return;
            if (!texSet) { s.setCameraTextureName(bgTex); texSet = true; }
            if (vpChanged) { s.setDisplayGeometry(getWindowManager().getDefaultDisplay().getRotation(), vw, vh); vpChanged = false; }
            Frame f;
            try { f = s.update(); } catch (Exception e) { return; }
            if (f.hasDisplayGeometryChanged()) { ndc.position(0); tex.position(0); f.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, ndc, Coordinates2d.TEXTURE_NORMALIZED, tex); }
            // arka plan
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

            com.google.ar.core.Camera cam = f.getCamera();
            if (resetReq) { resetReq = false; if (anchor != null) anchor.detach(); anchor = null; walking = done = false; lane = 0; placedAndWalking = false;
                ui.post(() -> { setup.setVisibility(View.VISIBLE); bPlace.setVisibility(View.VISIBLE); }); msg = "Yere bakın, halka çıkınca IZGARAYI KOY'a basın"; }
            if (cam.getTrackingState() != TrackingState.TRACKING) { if (anchor == null) msg = "Takip yok: telefonu yavaşça gezdirin"; if (placeReq) { placeReq = false; ui.post(() -> toast("Takip yok, telefonu gezdirin")); } return; }
            cam.getViewMatrix(view, 0); cam.getProjectionMatrix(proj, 0, 0.05f, 60f); android.opengl.Matrix.multiplyMM(vp, 0, proj, 0, view, 0);

            bn = 0;
            if (anchor == null) {
                // zemin ara: ekranın ortası
                lastHit = null; boolean exact = false;
                for (HitResult h : f.hitTest(vw / 2f, vh * 0.55f)) {
                    Trackable t = h.getTrackable();
                    if (t instanceof Plane && ((Plane) t).isPoseInPolygon(h.getHitPose()) && ((Plane) t).getType() == Plane.Type.HORIZONTAL_UPWARD_FACING) { lastHit = h; exact = true; break; }
                }
                if (lastHit == null) {
                    try { List<HitResult> ih = f.hitTestInstantPlacement(vw / 2f, vh * 0.55f, 1.2f); if (!ih.isEmpty()) lastHit = ih.get(0); } catch (Exception ignored) {}
                }
                if (lastHit == null) msg = "Zemin aranıyor... telefonu yavaşça gezdirin";
                else {
                    msg = exact ? "Zemin bulundu. Başlangıca getirip IZGARAYI KOY'a basın" : "Zemin tahmini (kesin değil). IZGARAYI KOY'a basabilirsiniz";
                    float[] p = lastHit.getHitPose().getTranslation(); ring(p[0], p[1], p[2], 0.06f, 0.09f, exact ? 1 : 1, exact ? 1 : .8f, exact ? 1 : 0, 0.9f);
                }
                if (placeReq) {
                    placeReq = false;
                    if (lastHit != null) place(cam, lastHit);
                    else { msg = "Izgara koyulamadı: zemin bulunamadı. Telefonu 1 metre yüksekte tutup yavaşça gezdirin"; ui.post(() -> toast("Zemin bulunamadı, telefonu gezdirin")); }
                }
            } else {
                placeReq = false;
                if (anchor.getTrackingState() == TrackingState.TRACKING) { track(cam); drawGrid(); }
                else msg = "Izgara takibi kayboldu, telefonu yavaşça gezdirin";
            }
            flush();
        }

        void place(com.google.ar.core.Camera cam, HitResult h) {
            Pose cp = cam.getPose(); float[] z = cp.getZAxis(), y = cp.getYAxis();
            float fx = -z[0] + y[0], fz = -z[2] + y[2]; float l = (float) Math.hypot(fx, fz); if (l < 1e-4f) { fx = 0; fz = -1; l = 1; } fx /= l; fz /= l;
            double th = Math.atan2(-fx, -fz);
            float[] t = h.getHitPose().getTranslation();
            anchor = s().createAnchor(new Pose(t, new float[]{0, (float) Math.sin(th / 2), 0, (float) Math.cos(th / 2)}));
            cell = hat; nx = Math.max(1, Math.round(en / cell)); ny = Math.max(1, Math.round(boy / cell));
            cellSum = new float[nx * ny]; cellCnt = new int[nx * ny]; lane = 0; walking = done = false; placedAndWalking = true;
            ui.post(() -> { setup.setVisibility(View.GONE); bPlace.setVisibility(View.GONE); });
            msg = "Hat 1: TURUNCU halkaya gidin";
        }
        Session s() { return session; }

        float[] local(float[] w) { return anchor.getPose().inverse().transformPoint(w); }
        float[] world(float u, float w, float h) { return anchor.getPose().transformPoint(new float[]{u, h, -w}); }

        void track(com.google.ar.core.Camera cam) {
            if (done) return;
            float[] c = local(cam.getPose().getTranslation()); float u = c[0], w = -c[2];
            float lu = (lane + .5f) * cell, off = u - lu;
            if (!walking) {
                float d = (float) Math.hypot(off, w);
                if (Math.abs(off) < cell * .5f && Math.abs(w) < .4f) { walking = true; tone(1200, 150); msg = "Hat " + (lane + 1) + " BAŞLADI, yürüyün"; }
                else msg = (lane + 1) + ". hat: TURUNCU halkaya gidin · " + String.format("%.1f m", d);
                return;
            }
            if (Math.abs(off) > cell * .3f) { msg = "HATTAN SAPMA: " + (off > 0 ? "SOLA ◀ " : "SAĞA ▶ ") + Math.round(Math.abs(off) * 100) + " cm"; long n = SystemClock.elapsedRealtime(); if (n - lastWarn > 700) { lastWarn = n; tone(440, 120); } return; }
            int j = (int) Math.floor(w / cell);
            if (j >= 0 && j < ny) { float d = dev(); if (!Float.isNaN(d)) { cellSum[lane * ny + j] += d; cellCnt[lane * ny + j]++; } visited(lane, j); }
            int n = 0; for (int k = 0; k < ny; k++) if (vis[lane * ny + k]) n++;
            boolean atEnd = w > ny * cell - cell * .5f;
            if (atEnd && vis[lane * ny + ny - 1] && n >= Math.ceil(ny * .8)) {
                lane++; walking = false;
                if (lane >= nx) { done = true; placedAndWalking = false; tone(1320, 200); vib(400); msg = "✔ TARAMA BİTTİ"; ui.post(ArActivity.this::showResult); }
                else { tone(1500, 100); vib(150); msg = "Hat " + lane + " bitti ✔ BAŞA DÖN: " + (lane + 1) + ". hattın TURUNCU halkası"; }
                return;
            }
            msg = atEnd ? "Eksik kare var, hattı baştan yürüyün · " + n + "/" + ny : "Hat " + (lane + 1) + "/" + nx + " · " + n + "/" + ny + " kare";
        }
        long lastWarn = 0; boolean[] vis = new boolean[0];
        void visited(int i, int j) { if (vis.length != nx * ny) vis = new boolean[nx * ny]; vis[i * ny + j] = true; }

        void drawGrid() {
            if (vis.length != nx * ny) vis = new boolean[nx * ny];
            float W = nx * cell, H = ny * cell, t = 0.006f;
            for (int i = 0; i < nx; i++) for (int j = 0; j < ny; j++) {
                int k = i * ny + j;
                float cr, cg, cb, ca;
                if (cellCnt[k] > 0) { int c = col(cellSum[k] / cellCnt[k]); cr = Color.red(c) / 255f; cg = Color.green(c) / 255f; cb = Color.blue(c) / 255f; ca = .6f; }
                else if (vis[k]) { cr = 0; cg = .8f; cb = .3f; ca = .4f; }
                else { cr = .6f; cg = .6f; cb = .6f; ca = .25f; }
                q(i * cell, j * cell, (i + 1) * cell, (j + 1) * cell, .002f, cr, cg, cb, ca);
            }
            for (int i = 0; i <= nx; i++) q(i * cell - t, 0, i * cell + t, H, .004f, .3f, .7f, 1, .9f);
            for (int j = 0; j <= ny; j++) q(0, j * cell - t, W, j * cell + t, .004f, .3f, .7f, 1, .9f);
            for (int i = 0; i < nx; i++) q((i + .5f) * cell - t, 0, (i + .5f) * cell + t, H, .006f, 1, .85f, 0, .9f);
            if (!done) {
                float[] p = world((lane + .5f) * cell, 0, .01f);
                if (walking) ring(p[0], p[1], p[2], .06f, .1f, .2f, 1, .3f, 1); else ring(p[0], p[1], p[2], .06f, .1f, 1, .5f, 0, 1);
                if (!walking) q((lane + .5f) * cell - .02f, 0, (lane + .5f) * cell + .02f, H, .008f, 1, .5f, 0, 1);
            }
        }

        // ---- çizim yardımcıları
        void v(float[] p, float r, float g, float b, float a) { if (bn + 7 > batch.length) return; batch[bn++] = p[0]; batch[bn++] = p[1]; batch[bn++] = p[2]; batch[bn++] = r; batch[bn++] = g; batch[bn++] = b; batch[bn++] = a; }
        void q(float u0, float w0, float u1, float w1, float h, float r, float g, float b, float a) {
            float[] p0 = world(u0, w0, h), p1 = world(u1, w0, h), p2 = world(u1, w1, h), p3 = world(u0, w1, h);
            v(p0, r, g, b, a); v(p1, r, g, b, a); v(p2, r, g, b, a); v(p0, r, g, b, a); v(p2, r, g, b, a); v(p3, r, g, b, a);
        }
        void ring(float x, float y, float z, float r0, float r1, float r, float g, float b, float a) {
            for (int i = 0; i < 24; i++) {
                double a0 = i / 24.0 * 6.2832, a1 = (i + 1) / 24.0 * 6.2832;
                float[] p0 = {x + (float) Math.cos(a0) * r0, y + .01f, z + (float) Math.sin(a0) * r0}, p1 = {x + (float) Math.cos(a0) * r1, y + .01f, z + (float) Math.sin(a0) * r1},
                        p2 = {x + (float) Math.cos(a1) * r1, y + .01f, z + (float) Math.sin(a1) * r1}, p3 = {x + (float) Math.cos(a1) * r0, y + .01f, z + (float) Math.sin(a1) * r0};
                v(p0, r, g, b, a); v(p1, r, g, b, a); v(p2, r, g, b, a); v(p0, r, g, b, a); v(p2, r, g, b, a); v(p3, r, g, b, a);
            }
        }
        void flush() {
            if (bn == 0) return;
            ByteBuffer bb = ByteBuffer.allocateDirect(bn * 4).order(ByteOrder.nativeOrder()); FloatBuffer fb = bb.asFloatBuffer(); fb.put(batch, 0, bn); fb.position(0);
            GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            GLES20.glUseProgram(lnProg);
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(lnProg, "uVP"), 1, false, vp, 0);
            int ap = GLES20.glGetAttribLocation(lnProg, "aPos"), ac = GLES20.glGetAttribLocation(lnProg, "aCol");
            fb.position(0); GLES20.glEnableVertexAttribArray(ap); GLES20.glVertexAttribPointer(ap, 3, GLES20.GL_FLOAT, false, 28, fb);
            fb.position(3); GLES20.glEnableVertexAttribArray(ac); GLES20.glVertexAttribPointer(ac, 4, GLES20.GL_FLOAT, false, 28, fb);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, bn / 7);
            GLES20.glDisableVertexAttribArray(ap); GLES20.glDisableVertexAttribArray(ac);
        }
        FloatBuffer fb(float[] a) { FloatBuffer b = ByteBuffer.allocateDirect(a.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer(); b.put(a); b.position(0); return b; }
        int prog(String vs, String fs) {
            int p = GLES20.glCreateProgram();
            for (int i = 0; i < 2; i++) { int s = GLES20.glCreateShader(i == 0 ? GLES20.GL_VERTEX_SHADER : GLES20.GL_FRAGMENT_SHADER); GLES20.glShaderSource(s, i == 0 ? vs : fs); GLES20.glCompileShader(s); GLES20.glAttachShader(p, s); }
            GLES20.glLinkProgram(p); return p;
        }
    }
}
