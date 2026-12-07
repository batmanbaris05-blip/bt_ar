package com.btteknoloji.tarama;

import java.util.Arrays;

/** Telefon manyetometresi için gürültü süzgeci: kayan medyan (ani sıçramaları atar) + yumuşatma. */
public class MagFilter {
    final float[] buf; int n, i; float ema = Float.NaN; final float alpha;
    public MagFilter(int window, float alpha) { buf = new float[window]; this.alpha = alpha; }
    public float add(float v) {
        buf[i] = v; i = (i + 1) % buf.length; if (n < buf.length) n++;
        float[] c = Arrays.copyOf(buf, n); Arrays.sort(c);
        float med = c[n / 2];
        ema = Float.isNaN(ema) ? med : ema + (med - ema) * alpha;
        return ema;
    }
    public void reset() { n = 0; i = 0; ema = Float.NaN; }
}
