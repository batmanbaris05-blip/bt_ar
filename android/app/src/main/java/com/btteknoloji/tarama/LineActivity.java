package com.btteknoloji.tarama;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.google.ar.core.*;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.ConcurrentLinkedQueue;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Sadece çizgi sabitleme testi: iki nokta, ikisi de gerçek zemine çapalı. Tahmini yerleştirme yok. */
public class LineActivity extends Activity implements GLSurfaceView.Renderer {
    private GLSurfaceView glView;
    private TextView info;
    private volatile Session session;
    private boolean installAsked, texSet, vpChanged = true;
    private volatile boolean resetAsked;
    private final ConcurrentLinkedQueue<float[]> taps = new ConcurrentLinkedQueue<>();
    private Anchor a, b;
    private int bgProg, bgTex, lnProg, vw, vh, frames, okFrames, pct;
    private long t0;
    private String warn = "", cfgName = "";
    private long lastUi;
    private int cfgIdx;
    private volatile boolean nextAsked;
    private final java.util.List<CameraConfig> cfgs = new java.util.ArrayList<>();
    private final java.util.Map<String, Integer> reasons = new java.util.HashMap<>();
    private final java.util.TreeMap<Integer, Integer> results = new java.util.TreeMap<>();
    private String reason = "-";
    private final float[] view = new float[16], proj = new float[16], vp = new float[16];
    private final FloatBuffer quad = buf(8), uv = buf(8), verts = buf(18);

    private static FloatBuffer buf(int n) {
        return ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        glView = new GLSurfaceView(this);
        glView.setPreserveEGLContextOnPause(true);
        glView.setEGLContextClientVersion(2);
        glView.setRenderer(this);
        glView.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) taps.add(new float[]{e.getX(), e.getY()});
            return true;
        });
        info = new TextView(this);
        info.setTextColor(Color.WHITE);
        info.setBackgroundColor(0xAA000000);
        info.setTextSize(18);
        info.setPadding(30, 80, 30, 30);
        Button reset = new Button(this);
        reset.setText("SİL");
        reset.setOnClickListener(v -> resetAsked = true);
        Button next = new Button(this);
        next.setText("AYAR");
        next.setOnClickListener(v -> nextAsked = true);
        FrameLayout root = new FrameLayout(this);
        root.addView(glView);
        root.addView(info, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        root.addView(reset, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        root.addView(next, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));
        setContentView(root);
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
    }

    @Override protected void onResume() {
        super.onResume();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            info.setText("Kamera izni gerekli");
            return;
        }
        try {
            if (session == null) {
                if (ArCoreApk.getInstance().requestInstall(this, !installAsked) == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                    installAsked = true;
                    return;
                }
                Session s = new Session(this);
                Config c = new Config(s);
                c.setPlaneFindingMode(Config.PlaneFindingMode.HORIZONTAL);
                c.setInstantPlacementMode(Config.InstantPlacementMode.DISABLED);
                c.setUpdateMode(Config.UpdateMode.LATEST_CAMERA_IMAGE);
                c.setFocusMode(Config.FocusMode.AUTO);
                s.configure(c);
                cfgs.clear();
                cfgs.addAll(s.getSupportedCameraConfigs(new CameraConfigFilter(s)));
                cfgIdx = 0;
                session = s;
                applySetting();
                texSet = false;
                vpChanged = true;
            }
            session.resume();
            glView.onResume();
        } catch (Exception e) {
            session = null;
            info.setText("AR açılamadı: " + e.getClass().getSimpleName());
        }
    }

    /** Her kamera ayarı iki odakla denenir: çift = otomatik, tek = sabit. Oturum duraklatılmışken çağrılır. */
    private void applySetting() {
        String focus = cfgIdx % 2 == 0 ? "otomatik odak" : "sabit odak";
        Config c = session.getConfig();
        c.setFocusMode(cfgIdx % 2 == 0 ? Config.FocusMode.AUTO : Config.FocusMode.FIXED);
        String cam = "varsayılan kamera";
        if (!cfgs.isEmpty()) {
            CameraConfig cc = cfgs.get(cfgIdx / 2);
            session.setCameraConfig(cc);
            cam = cc.getImageSize().getWidth() + "x" + cc.getImageSize().getHeight() + " " + cc.getFpsRange().getUpper() + "fps"
                    + (cc.getDepthSensorUsage() == CameraConfig.DepthSensorUsage.REQUIRE_AND_USE ? " derinlik sensörlü" : "");
        }
        session.configure(c);
        cfgName = "Ayar " + (cfgIdx + 1) + "/" + Math.max(1, cfgs.size()) * 2 + ": " + cam + ", " + focus;
    }

    private void nextSetting() {
        clearPoints();
        taps.clear();
        glView.onPause();
        session.pause();
        cfgIdx = (cfgIdx + 1) % (Math.max(1, cfgs.size()) * 2);
        try {
            applySetting();
        } catch (Exception e) {
            cfgName = "Ayar " + (cfgIdx + 1) + " açılamadı: " + e.getClass().getSimpleName();
        }
        try {
            session.resume();
        } catch (Exception e) {
            cfgName = "Kamera açılamadı, uygulamayı kapatıp açın";
        }
        texSet = false;
        vpChanged = true;
        frames = okFrames = pct = 0;
        t0 = System.currentTimeMillis();
        reasons.clear();
        reason = "-";
        glView.onResume();
    }

    @Override protected void onPause() {
        super.onPause();
        if (session != null) {
            glView.onPause();
            session.pause();
        }
    }

    @Override protected void onDestroy() {
        if (session != null) session.close();
        super.onDestroy();
    }

    @Override public void onSurfaceCreated(GL10 g, EGLConfig cfg) {
        int[] t = new int[1];
        GLES20.glGenTextures(1, t, 0);
        bgTex = t[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, bgTex);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        bgProg = prog("attribute vec2 p;attribute vec2 t;varying vec2 v;void main(){gl_Position=vec4(p,0.,1.);v=t;}",
                "#extension GL_OES_EGL_image_external : require\nprecision mediump float;varying vec2 v;uniform samplerExternalOES s;void main(){gl_FragColor=texture2D(s,v);}");
        lnProg = prog("uniform mat4 m;attribute vec3 p;void main(){gl_Position=m*vec4(p,1.);}",
                "precision mediump float;uniform vec4 c;void main(){gl_FragColor=c;}");
        quad.clear();
        quad.put(new float[]{-1, -1, 1, -1, -1, 1, 1, 1}).position(0);
        texSet = false;
    }

    private static int prog(String vs, String fs) {
        int p = GLES20.glCreateProgram();
        int[] types = {GLES20.GL_VERTEX_SHADER, GLES20.GL_FRAGMENT_SHADER};
        String[] src = {vs, fs};
        for (int i = 0; i < 2; i++) {
            int s = GLES20.glCreateShader(types[i]);
            GLES20.glShaderSource(s, src[i]);
            GLES20.glCompileShader(s);
            GLES20.glAttachShader(p, s);
        }
        GLES20.glLinkProgram(p);
        return p;
    }

    @Override public void onSurfaceChanged(GL10 g, int w, int h) {
        vw = w;
        vh = h;
        GLES20.glViewport(0, 0, w, h);
        vpChanged = true;
    }

    @Override public void onDrawFrame(GL10 g) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        Session s = session;
        if (s == null) return;
        try {
            if (!texSet) {
                s.setCameraTextureName(bgTex);
                texSet = true;
            }
            if (vpChanged) {
                s.setDisplayGeometry(getWindowManager().getDefaultDisplay().getRotation(), vw, vh);
                vpChanged = false;
            }
            Frame f = s.update();
            if (f.getTimestamp() == 0) return;
            quad.position(0);
            uv.position(0);
            f.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, quad, Coordinates2d.TEXTURE_NORMALIZED, uv);
            drawCamera();

            if (nextAsked) {
                nextAsked = false;
                runOnUiThread(this::nextSetting);
                return;
            }
            if (resetAsked) {
                resetAsked = false;
                clearPoints();
                taps.clear();
            }
            Camera cam = f.getCamera();
            boolean tracking = cam.getTrackingState() == TrackingState.TRACKING;
            frames++;
            if (tracking) okFrames++;
            else reasons.merge(why(cam.getTrackingFailureReason()), 1, Integer::sum);
            long now = System.currentTimeMillis();
            if (now - t0 >= 1000) {
                pct = okFrames * 100 / frames;
                results.put(cfgIdx + 1, pct);
                reason = "-";
                int most = 0;
                for (java.util.Map.Entry<String, Integer> r : reasons.entrySet())
                    if (r.getValue() > most) { most = r.getValue(); reason = r.getKey(); }
                reasons.clear();
                frames = okFrames = 0;
                t0 = now;
            }
            boolean floor = false;
            for (Plane p : s.getAllTrackables(Plane.class))
                if (p.getType() == Plane.Type.HORIZONTAL_UPWARD_FACING && p.getTrackingState() == TrackingState.TRACKING) floor = true;

            float[] tap;
            while ((tap = taps.poll()) != null) if (tracking) place(f, tap[0], tap[1]);

            // yazı saniyede iki kez yenilenir, okunabilsin
            if (now - lastUi >= 500) {
                lastUi = now;
                String step = pct < 90 ? "Takibi ölçüyorum. 10 sn yavaşça gezdirin, sonra AYAR"
                        : !floor ? "Zemin aranıyor, yürüyerek yavaşça gezdirin"
                        : a == null ? "1. noktaya dokunun"
                        : b == null ? "2. noktaya dokunun"
                        : "Çizgi sabit mi? Yürüyüp geri bakın";
                StringBuilder all = new StringBuilder("Sonuçlar:");
                for (java.util.Map.Entry<Integer, Integer> r : results.entrySet())
                    all.append("  ").append(r.getKey()).append("=%").append(r.getValue());
                String text = "Sürüm 1.2\n" + step + "\n" + cfgName + "\nTakip %" + pct + "  ·  Kopma: " + reason + "\n" + all
                        + (warn.isEmpty() ? "" : "\n" + warn);
                runOnUiThread(() -> info.setText(text));
            }

            if (!tracking) return;
            cam.getViewMatrix(view, 0);
            cam.getProjectionMatrix(proj, 0, 0.05f, 80f);
            Matrix.multiplyMM(vp, 0, proj, 0, view, 0);
            drawPoints();
        } catch (Exception e) {
            CrashLog.save(this, e);
        }
    }

    private static String why(TrackingFailureReason r) {
        switch (r) {
            case INSUFFICIENT_LIGHT: return "ışık az";
            case EXCESSIVE_MOTION: return "hareket hızlı";
            case INSUFFICIENT_FEATURES: return "desen yetersiz";
            case CAMERA_UNAVAILABLE: return "kamera kullanılamıyor";
            case BAD_STATE: return "AR hatası";
            default: return "sebep bildirilmedi";
        }
    }

    private void place(Frame f, float x, float y) {
        if (b != null) return;
        for (HitResult h : f.hitTest(x, y)) {
            Trackable t = h.getTrackable();
            if (t instanceof Plane && ((Plane) t).getType() == Plane.Type.HORIZONTAL_UPWARD_FACING
                    && ((Plane) t).isPoseInPolygon(h.getHitPose())) {
                if (a == null) a = h.createAnchor();
                else b = h.createAnchor();
                warn = "";
                return;
            }
        }
        warn = "Orada zemin bulunmadı, nokta konmadı";
    }

    private void clearPoints() {
        if (a != null) a.detach();
        if (b != null) b.detach();
        a = b = null;
        warn = "";
    }

    private void drawCamera() {
        GLES20.glUseProgram(bgProg);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, bgTex);
        int p = GLES20.glGetAttribLocation(bgProg, "p"), t = GLES20.glGetAttribLocation(bgProg, "t");
        quad.position(0);
        uv.position(0);
        GLES20.glVertexAttribPointer(p, 2, GLES20.GL_FLOAT, false, 0, quad);
        GLES20.glVertexAttribPointer(t, 2, GLES20.GL_FLOAT, false, 0, uv);
        GLES20.glEnableVertexAttribArray(p);
        GLES20.glEnableVertexAttribArray(t);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(t);
    }

    /** Uçlar her karede çapalardan okunur */
    private void drawPoints() {
        if (a == null || a.getTrackingState() != TrackingState.TRACKING) return;
        float[] p = a.getPose().getTranslation();
        square(p, 0.04f, 1f, 0.8f, 0f);
        if (b == null || b.getTrackingState() != TrackingState.TRACKING) return;
        float[] q = b.getPose().getTranslation();
        float dx = q[0] - p[0], dz = q[2] - p[2], len = (float) Math.hypot(dx, dz);
        if (len > 0.01f) {
            float ox = -dz / len * 0.015f, oz = dx / len * 0.015f;
            quad3(new float[]{p[0] + ox, p[1] + 0.005f, p[2] + oz, p[0] - ox, p[1] + 0.005f, p[2] - oz,
                    q[0] + ox, q[1] + 0.005f, q[2] + oz, q[0] - ox, q[1] + 0.005f, q[2] - oz}, 0.1f, 1f, 0.3f);
        }
        square(q, 0.04f, 1f, 0.3f, 0.2f);
    }

    private void square(float[] c, float r, float red, float green, float blue) {
        float y = c[1] + 0.008f;
        quad3(new float[]{c[0] - r, y, c[2] - r, c[0] + r, y, c[2] - r, c[0] - r, y, c[2] + r, c[0] + r, y, c[2] + r}, red, green, blue);
    }

    private void quad3(float[] v, float red, float green, float blue) {
        verts.clear();
        verts.put(v).position(0);
        GLES20.glUseProgram(lnProg);
        int p = GLES20.glGetAttribLocation(lnProg, "p");
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(lnProg, "m"), 1, false, vp, 0);
        GLES20.glUniform4f(GLES20.glGetUniformLocation(lnProg, "c"), red, green, blue, 1f);
        GLES20.glVertexAttribPointer(p, 3, GLES20.GL_FLOAT, false, 0, verts);
        GLES20.glEnableVertexAttribArray(p);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }
}
