package com.btteknoloji.tarama;

/**
 * İki yükseklikten derinlik: küçük, demirli bir cismin etkisi uzaklığın küpüyle azalır (B ~ 1/r^3).
 * low/high = aynı nokta üstünde alçak ve yüksek okumadan temiz zemin değerleri çıkarılmış sinyal (µT).
 */
public final class DepthCalc {
    private DepthCalc() {}

    /** Telefondan cisme uzaklık (alçak konumda), m */
    static double distance(double low, double high, double step) {
        return step / (Math.cbrt(low / high) - 1);
    }

    /**
     * Dört okuma dünya eksenlerinde vektör (x,y,z µT). Güçlü sinyalde toplam alan farkı yanıltır
     * (mıknatıs dünya alanına ters düşebilir), o yüzden vektör farkı kullanılır.
     * @return {alçak sinyal, yüksek sinyal (ters yöndeyse eksi), okuma hatası}
     */
    public static double[] signals(float[] refLow, float[] refHigh, float[] low, float[] high, double noise) {
        double a = len(low) - len(refLow), b = len(high) - len(refHigh);
        double[] u = new double[3], v = new double[3];
        double va = 0, vb = 0, dot = 0;
        for (int i = 0; i < 3; i++) {
            u[i] = low[i] - refLow[i]; v[i] = high[i] - refHigh[i];
            va += u[i] * u[i]; vb += v[i] * v[i]; dot += u[i] * v[i];
        }
        va = Math.sqrt(va); vb = Math.sqrt(vb);
        if (va <= 10) return new double[]{a, b, Math.max(0.3, noise)};         // zayıf sinyal: toplam fark daha az gürültülü
        return new double[]{va, dot >= 0 ? vb : -vb, Math.max(1.0, noise)};
    }
    private static double len(float[] p) { return Math.sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2]); }

    /**
     * @param lowH alçak konumda telefonun yerden yüksekliği (m), step iki konum arası (m), err okuma hatası (µT)
     * @return {tahmin, en az, en çok} derinlik (m); söylenemiyorsa null
     */
    public static double[] depth(double low, double high, double lowH, double step, double err) {
        double a = Math.abs(low), b = Math.abs(high);
        if (low * high <= 0 || b < 3 * err || a - b < 2 * err) return null;
        double mid = distance(a, b, step);
        double near = distance(a + err, b - err, step);      // oran büyürse cisim yakın
        double far = distance(a - err, b + err, step);       // oran küçülürse uzak
        if (!(far > 0) || Double.isInfinite(far) || far - near > 1.0) return null;
        return new double[]{Math.max(0, mid - lowH), Math.max(0, near - lowH), Math.max(0, far - lowH)};
    }
}
