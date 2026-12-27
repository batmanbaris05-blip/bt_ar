package com.btteknoloji.tarama;

import java.util.List;

/**
 * Nokta dipol uydurması (profesyonel manyetik yazılımlarının yöntemi): yakındaki bütün ölçüm noktalarına
 * birden en iyi uyan küçük mıknatıs cismin yeri, derinliği ve gücü aranır.
 * Koordinat: x = yanal (m), y = ileri (m), z = yukarı; zemin z=0. Ölçüm = {x, y, sinyal µT}.
 */
public final class DipoleFit {
    private DipoleFit() {}

    static final double INCL = Math.toRadians(55);      // Türkiye'de dünya alanının yere açısı (yaklaşık)

    public static final class Result {
        public double x, y, depth, min, max, r2;
    }

    /** h: telefonun zemine göre yüksekliği; (x0,y0): haritadaki tepe. Güvenilir değilse null. */
    public static Result fit(List<float[]> pts, double h, double x0, double y0) {
        int n = pts.size();
        if (n < 25) return null;
        double[][] p = new double[n][];
        double mean = 0;
        for (int i = 0; i < n; i++) { float[] q = pts.get(i); p[i] = new double[]{q[0], q[1], q[2]}; mean += q[2]; }
        mean /= n;
        double sst = 0;
        for (double[] q : p) sst += (q[2] - mean) * (q[2] - mean);
        if (sst < 1e-9) return null;

        double[] depths = new double[16];
        for (int i = 0; i < depths.length; i++) depths[i] = 0.02 * Math.pow(1.5 / 0.02, i / (depths.length - 1.0));
        double[] prof = new double[depths.length];          // her derinlikte ulaşılabilen en küçük hata
        double best = Double.MAX_VALUE, bx = x0, by = y0, ba = 0;
        int bd = 0;
        for (int k = 0; k < depths.length; k++) {
            prof[k] = Double.MAX_VALUE;
            for (int a = 0; a < 12; a++) {
                double az = a * Math.PI / 6;
                for (int i = -4; i <= 4; i++) for (int j = -4; j <= 4; j++) {
                    double x = x0 + i * 0.1, y = y0 + j * 0.1;
                    double e = sse(p, x, y, depths[k] + h, az);
                    if (e < prof[k]) prof[k] = e;
                    if (e < best) { best = e; bx = x; by = y; ba = az; bd = k; }
                }
            }
        }
        // en iyi noktanın çevresinde ince ayar
        double bz = depths[bd], step = 0.05, dz = Math.max(0.02, depths[bd] * 0.15), da = Math.PI / 12;
        for (int it = 0; it < 5; it++) {
            double cx = bx, cy = by, cz = bz, ca = ba;
            for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) for (int k = -1; k <= 1; k++) for (int a = -1; a <= 1; a++) {
                double z = Math.max(0.01, cz + k * dz);
                double e = sse(p, cx + i * step, cy + j * step, z + h, ca + a * da);
                if (e < best) { best = e; bx = cx + i * step; by = cy + j * step; bz = z; ba = ca + a * da; }
            }
            step /= 2; dz /= 2; da /= 2;
        }
        Result r = new Result();
        r.x = bx; r.y = by; r.depth = bz; r.r2 = 1 - best / sst;
        if (r.r2 < 0.75) return null;                        // tek cisme benzemiyor
        double limit = best * 1.3 + n * 0.01;                // hatası buna yakın olan derinlikler de mümkündür
        r.min = bz; r.max = bz;
        for (int k = 0; k < depths.length; k++) if (prof[k] <= limit) { r.min = Math.min(r.min, depths[k]); r.max = Math.max(r.max, depths[k]); }
        if (r.max >= depths[depths.length - 1] || r.max - r.min > Math.max(0.3, r.depth)) return null;   // belirsiz
        return r;
    }

    /** Verilen yer ve yön için mıknatıs momenti (3) + sabit kayma en küçük karelerle çözülür; kalan hata döner. */
    private static double sse(double[][] p, double sx, double sy, double up, double az) {
        double fx = Math.cos(INCL) * Math.sin(az), fy = Math.cos(INCL) * Math.cos(az), fz = -Math.sin(INCL);
        double[][] a = new double[4][5];
        double yy = 0;
        double[] g = new double[4];
        for (double[] q : p) {
            double rx = q[0] - sx, ry = q[1] - sy, rz = up;
            double r2 = rx * rx + ry * ry + rz * rz, r = Math.sqrt(r2), r3 = r2 * r;
            double fr = 3 * (fx * rx + fy * ry + fz * rz) / r2;
            g[0] = (fr * rx - fx) / r3; g[1] = (fr * ry - fy) / r3; g[2] = (fr * rz - fz) / r3; g[3] = 1;
            for (int i = 0; i < 4; i++) {
                for (int j = i; j < 4; j++) a[i][j] += g[i] * g[j];
                a[i][4] += g[i] * q[2];
            }
            yy += q[2] * q[2];
        }
        for (int i = 0; i < 4; i++) { for (int j = 0; j < i; j++) a[i][j] = a[j][i]; a[i][i] *= 1 + 1e-9; }
        double[] b = new double[4];
        for (int i = 0; i < 4; i++) b[i] = a[i][4];
        for (int i = 0; i < 4; i++) {                         // Gauss yok etme (simetrik, pozitif)
            if (Math.abs(a[i][i]) < 1e-12) return Double.MAX_VALUE;
            for (int k = i + 1; k < 4; k++) {
                double f = a[k][i] / a[i][i];
                for (int j = i; j < 5; j++) a[k][j] -= f * a[i][j];
            }
        }
        double[] x = new double[4];
        for (int i = 3; i >= 0; i--) {
            double s = a[i][4];
            for (int j = i + 1; j < 4; j++) s -= a[i][j] * x[j];
            x[i] = s / a[i][i];
        }
        double e = yy;
        for (int i = 0; i < 4; i++) e -= x[i] * b[i];
        return Math.max(0, e);
    }
}
