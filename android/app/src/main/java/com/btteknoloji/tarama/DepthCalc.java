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
