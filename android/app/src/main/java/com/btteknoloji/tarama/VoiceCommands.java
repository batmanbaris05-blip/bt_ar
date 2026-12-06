package com.btteknoloji.tarama;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;
import java.util.Locale;

/** Sürekli dinleyen Türkçe sesli komut. Tüm çağrılar ana iş parçacığında. */
public class VoiceCommands implements RecognitionListener {
    public interface Listener { void onHeard(String text); boolean isTalking(); }

    final Context ctx; final Listener lis; final Handler h = new Handler(Looper.getMainLooper());
    SpeechRecognizer sr; boolean on; long mutedUntil;

    public VoiceCommands(Context c, Listener l) { ctx = c; lis = l; }

    public static boolean available(Context c) { return SpeechRecognizer.isRecognitionAvailable(c); }
    public boolean isOn() { return on; }

    public void start() {
        if (on) return;
        on = true;
        if (sr == null) { sr = SpeechRecognizer.createSpeechRecognizer(ctx); sr.setRecognitionListener(this); }
        listen();
    }
    public void stop() {
        on = false; h.removeCallbacksAndMessages(null);
        if (sr != null) { try { sr.cancel(); sr.destroy(); } catch (Exception ignored) {} sr = null; }
    }
    /** Uygulama konuşurken duyulanlar komut sayılmaz. */
    public void muteFor(long ms) { mutedUntil = System.currentTimeMillis() + ms; }

    void listen() {
        if (!on || sr == null) return;
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR");
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        try { sr.startListening(i); } catch (Exception e) { again(1500); }
    }
    void again(long ms) { h.removeCallbacksAndMessages(null); h.postDelayed(this::listen, ms); }

    @Override public void onResults(Bundle b) {
        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        boolean muted = System.currentTimeMillis() < mutedUntil || lis.isTalking();
        if (r != null && !r.isEmpty() && !muted) {
            StringBuilder all = new StringBuilder();
            for (String s : r) all.append(s.toLowerCase(new Locale("tr", "TR"))).append(" | ");
            lis.onHeard(all.toString());
        }
        again(250);
    }
    @Override public void onError(int e) {
        again(e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || e == SpeechRecognizer.ERROR_CLIENT ? 1200 : 300);
    }
    @Override public void onReadyForSpeech(Bundle b) {}
    @Override public void onBeginningOfSpeech() {}
    @Override public void onRmsChanged(float v) {}
    @Override public void onBufferReceived(byte[] b) {}
    @Override public void onEndOfSpeech() {}
    @Override public void onPartialResults(Bundle b) {}
    @Override public void onEvent(int t, Bundle b) {}

    /** Duyulan metinde anahtar kelimelerden biri var mı */
    public static boolean has(String heard, String... words) {
        for (String w : words) if (heard.contains(w)) return true;
        return false;
    }
}
