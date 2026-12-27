package com.btteknoloji.tarama;

import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorManager;

/**
 * Manyetik okuma: ham (kalibresiz) sensörden, telefonun kendi düzeltmesi (bias) bir kez dondurulur.
 * Android normal okumada bu düzeltmeyi ölçüm sırasında da değiştirir; o an değer sebepsiz sıçrar.
 */
final class MagReader {
    private final float[] bias = new float[3], latest = new float[3];
    private boolean frozen;
    final float[] v = new float[3];        // düzeltilmiş µT

    static Sensor sensor(SensorManager sm) {
        Sensor s = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED);
        return s != null ? s : sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
    }

    /** Toplam alan (µT) */
    float read(SensorEvent e) {
        boolean raw = e.sensor.getType() == Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED;
        for (int k = 0; k < 3; k++) {
            if (raw) { latest[k] = e.values[3 + k]; if (!frozen) bias[k] = latest[k]; }
            v[k] = raw ? e.values[k] - bias[k] : e.values[k];
        }
        return (float) Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
    }
    /** Zemin sıfırlanırken: o anki düzeltme sabit kalır */
    void freeze() { System.arraycopy(latest, 0, bias, 0, 3); frozen = true; }
    /** Yeni ölçüm: telefonun güncel düzeltmesi yeniden alınır */
    void release() { frozen = false; }
}
