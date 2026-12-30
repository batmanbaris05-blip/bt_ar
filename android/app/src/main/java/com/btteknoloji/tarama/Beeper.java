package com.btteknoloji.tarama;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Tek iş parçacığında bip sesi; meşgulse yeni bip atlanır, telefon kasmaz. */
public final class Beeper {
    private static final ExecutorService EX = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);
    private Beeper() {}

    public static void tone(final float fr, final int ms) {
        if (!BUSY.compareAndSet(false, true)) return;
        VoiceCommands.appSound(ms + 250);
        EX.execute(() -> {
            AudioTrack t = null;
            try {
                int sr = 22050, n = sr * ms / 1000; short[] d = new short[n];
                for (int i = 0; i < n; i++) d[i] = (short) (Math.sin(2 * Math.PI * fr * i / sr) * 12000 * (1 - (float) i / n));
                t = new AudioTrack(AudioManager.STREAM_MUSIC, sr, AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, n * 2, AudioTrack.MODE_STATIC);
                t.write(d, 0, n); t.play(); Thread.sleep(ms + 30);
            } catch (Exception ignored) {
            } finally {
                if (t != null) t.release();
                BUSY.set(false);
            }
        });
    }
}
