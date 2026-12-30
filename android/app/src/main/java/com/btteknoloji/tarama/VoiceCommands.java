package com.btteknoloji.tarama;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognitionService;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;
import java.util.Locale;

/** Sürekli dinleyen Türkçe sesli komut. Tüm çağrılar ana iş parçacığında. */
public class VoiceCommands implements RecognitionListener {
    public interface Listener {
        void onHeard(String text); boolean isTalking();
        /** Tanıyıcının durumu ekranda gösterilsin (dinliyor / duydum / hata) */
        default void onStatus(String s) {}
    }

    final Context ctx; final Listener lis; final Handler h = new Handler(Looper.getMainLooper());
    SpeechRecognizer sr; boolean on, onDevice, muted, deviceFailed; long mutedUntil;
    // teşhis: bu dinleme turunda ses geldi mi, yarım metin ne
    float loudest; boolean spoke; String partial = ""; String lastProblem = "";
    AudioManager am;
    // tanıyıcının "tık" sesleri: sesli komut açıkken müzik kanalı kısık kalır, yalnız uygulama ses çıkarırken açılır
    static VoiceCommands active; long soundUntil; int errorRun;
    final Handler q = new Handler(Looper.getMainLooper());
    final Runnable quiet = new Runnable() { @Override public void run() {
        if (!on) return;
        muteMusic(System.currentTimeMillis() >= soundUntil && !lis.isTalking());
        q.postDelayed(this, 150);
    } };
    /** Uygulama bip çalacak ya da konuşacak: sesi aç. Ana iş parçacığında. */
    public static void appSound(long ms) {
        VoiceCommands c = active; if (c == null || !c.on) return;
        c.soundUntil = Math.max(c.soundUntil, System.currentTimeMillis() + ms);
        c.muteMusic(false);
    }

    public VoiceCommands(Context c, Listener l) { ctx = c; lis = l; }

    public static boolean available(Context c) { return SpeechRecognizer.isRecognitionAvailable(c); }
    public boolean isOn() { return on; }

    public void start() {
        if (on) return;
        on = true;
        am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        muteSystem(true);   // tanıma başlarken çıkan "tık" sesleri sistem/bildirim kanalından gelir
        // önce normal tanıyıcı (Türkçe'de en güveniliri); internet yoksa cihaz içine geçilir
        deviceFailed = false; errorRun = 0;
        active = this; quiet.run();
        if (sr == null) create(false);
        lis.onStatus("Ses tanıma başlıyor…");
        listen();
    }
    /** Cihaz içi tanıyıcı (sessiz, internetsiz) varsa onu kullan */
    void create(boolean device) {
        if (sr != null) { try { sr.destroy(); } catch (Exception ignored) {} }
        onDevice = device;
        if (device && Build.VERSION.SDK_INT >= 31) sr = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx);
        else {
            // telefonun varsayılanı yerine Google'ın tanıyıcısı (Google mikrofonu bu telefonda duyuyor)
            ComponentName g = google();
            sr = g != null ? SpeechRecognizer.createSpeechRecognizer(ctx, g) : SpeechRecognizer.createSpeechRecognizer(ctx);
        }
        sr.setRecognitionListener(this);
    }
    ComponentName google() {
        ComponentName found = null;
        for (ResolveInfo r : ctx.getPackageManager().queryIntentServices(new Intent(RecognitionService.SERVICE_INTERFACE), 0)) {
            String pk = r.serviceInfo.packageName;
            if (pk.equals("com.google.android.googlequicksearchbox")) return new ComponentName(pk, r.serviceInfo.name);
            if (pk.startsWith("com.google.")) found = new ComponentName(pk, r.serviceInfo.name);
        }
        return found;
    }
    public void stop() {
        on = false; h.removeCallbacksAndMessages(null); q.removeCallbacksAndMessages(null);
        if (active == this) active = null;
        if (sr != null) { try { sr.cancel(); sr.destroy(); } catch (Exception ignored) {} sr = null; }
        muteSystem(false); muteMusic(false);
    }
    void muteSystem(boolean m) {
        if (am == null || muted == m) return; muted = m;
        int d = m ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE;
        try { am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, d, 0); } catch (Exception ignored) {}
        try { am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, d, 0); } catch (Exception ignored) {}
    }
    boolean musicMuted;
    void muteMusic(boolean m) {
        if (am == null || musicMuted == m) return; musicMuted = m;
        try { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, m ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE, 0); } catch (Exception ignored) {}
    }
    /** Uygulama konuşurken duyulanlar komut sayılmaz. */
    public void muteFor(long ms) { mutedUntil = System.currentTimeMillis() + ms; }

    void listen() {
        if (!on || sr == null) return;
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR");
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.getPackageName());
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        loudest = -100; spoke = false; partial = "";
        try { sr.startListening(i); } catch (Exception e) { again(1500); }
    }
    void again(long ms) { h.removeCallbacksAndMessages(null); h.postDelayed(this::listen, ms); }

    @Override public void onResults(Bundle b) {
        errorRun = 0;
        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        boolean muted = System.currentTimeMillis() < mutedUntil || lis.isTalking();
        if (r != null && !r.isEmpty() && !muted) {
            StringBuilder all = new StringBuilder();
            for (String s : r) all.append(s.toLowerCase(new Locale("tr", "TR"))).append(" | ");
            lastProblem = "";
            lis.onStatus("Duydum: " + r.get(0));
            lis.onHeard(all.toString());
        }
        again(250);
    }
    @Override public void onError(int e) {
        // cihaz içi Türkçe yoksa normal tanıyıcıya geç
        if (onDevice && (e == 12 || e == 13 || e == SpeechRecognizer.ERROR_CLIENT)) { deviceFailed = true; create(false); again(500); return; }
        boolean network = e == SpeechRecognizer.ERROR_NETWORK || e == SpeechRecognizer.ERROR_NETWORK_TIMEOUT || e == SpeechRecognizer.ERROR_SERVER;
        if (network && !onDevice && !deviceFailed && Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) {
            create(true); again(500); return;
        }
        if (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
            if (!partial.isEmpty() && System.currentTimeMillis() >= mutedUntil && !lis.isTalking()) {
                lastProblem = ""; lis.onStatus("Duydum: " + partial);
                lis.onHeard(partial.toLowerCase(new Locale("tr", "TR")));
            } else if (inCall()) lastProblem = "Açık bir görüşme mikrofonu tutuyor, kapat";
            else if (spoke || loudest > 4) lastProblem = "Ses geliyor ama anlaşılmadı";
            else lastProblem = "Mikrofondan ses gelmiyor";
        }
        // gerçek hatalar da ekrana yazılır
        if (e != SpeechRecognizer.ERROR_NO_MATCH && e != SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
            lis.onStatus(network ? "Ses tanıma internet istiyor (hata " + e + ")"
                    : e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ? "Google uygulamasının mikrofon izni kapalı (hata 9)"
                    : e == SpeechRecognizer.ERROR_AUDIO ? "Mikrofon başka yerde kullanılıyor (hata 3)"
                    : "Ses tanıma hatası " + e);
        // sessizlik normaldir; gerçek hata üst üste gelirse giderek daha seyrek dene (en çok 8 sn)
        if (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) { errorRun = 0; again(300); }
        else again(Math.min(8000, 1000L << Math.min(errorRun++, 3)));
    }
    @Override public void onReadyForSpeech(Bundle b) { status(0); }
    @Override public void onBeginningOfSpeech() { spoke = true; }
    @Override public void onRmsChanged(float v) { loudest = Math.max(loudest, v); status(v); }
    /** "Dinliyorum" + ses seviyesi çubuğu + son sorun */
    void status(float v) {
        StringBuilder bar = new StringBuilder();
        for (int k = 0; k < 8; k++) bar.append(v > k * 1.25f ? '▮' : '▯');
        lis.onStatus("Dinliyorum " + bar + (lastProblem.isEmpty() ? "" : "\n" + lastProblem));
    }
    boolean inCall() {
        return am != null && (am.getMode() == AudioManager.MODE_IN_COMMUNICATION || am.getMode() == AudioManager.MODE_IN_CALL);
    }
    @Override public void onBufferReceived(byte[] b) {}
    @Override public void onEndOfSpeech() {}
    @Override public void onPartialResults(Bundle b) {
        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (r != null && !r.isEmpty() && !r.get(0).isEmpty()) partial = r.get(0);
    }
    @Override public void onEvent(int t, Bundle b) {}

    /** Duyulan metinde anahtar kelimelerden biri var mı */
    public static boolean has(String heard, String... words) {
        for (String w : words) if (heard.contains(w)) return true;
        return false;
    }
}
