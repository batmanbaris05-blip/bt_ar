package com.btteknoloji.tarama;

import android.graphics.Color;

import java.util.ArrayList;
import java.util.Locale;

/** Bir taramanın tüm verisi: hatlar, ölçümler ve 5 cm'lik ızgara. */
public class ScanData {
    public static final float BIN = 0.05f;

    public final int nLanes, side, rows;
    public final float spacing, length;
    public final ArrayList<float[]>[] pts;          // her hat: {mesafe_m, fark_uT, yanal_m}
    public final float[][] sum; public final int[][] cnt;
    public final float[] maxS; public final boolean[] done;
    public float base, noise;
    public int count;
    float hSum; int hN;

    // build() sonrası
    public float[][] grid;                          // [hat][satır]
    public float vmin, vmax; public int peakLane, peakRow;

    @SuppressWarnings("unchecked")
    public ScanData(int n, float spacing, float length, int side) {
        this.nLanes = n; this.spacing = spacing; this.length = length; this.side = side;
        rows = Math.max(2, (int) Math.ceil(length / BIN) + 1);
        pts = new ArrayList[n];
        for (int i = 0; i < n; i++) pts[i] = new ArrayList<>();
        sum = new float[n][rows]; cnt = new int[n][rows];
        maxS = new float[n]; done = new boolean[n];
    }

    public int row(float s) { return Math.max(0, Math.min(rows - 1, Math.round(s / BIN))); }

    /** Şerit temizleme: her hattın kendi sabit kayması (orta değeri) çıkarılır. Ham ölçümler değişmez. */
    public static volatile boolean clean = true;
    public float[] offset;                           // build() doldurur: hattan çıkarılan µT

    static float laneOffset(ArrayList<float[]> p) {
        if (p.size() < 10) return 0;
        float[] v = new float[p.size()];
        for (int i = 0; i < v.length; i++) v[i] = p.get(i)[1];
        java.util.Arrays.sort(v);
        return Math.max(-10f, Math.min(10f, v[v.length / 2]));      // büyük fark gerçek cisim olabilir: sınırlı
    }

    /** Tepenin yeri: {başlangıçtan sağa (eksi = sola), ileri} metre; komşu nokta ve hatlarla araya denk getirilir */
    public float[] peakPos(int lane, int r) {
        float sg = Math.signum(grid[lane][r]), v = grid[lane][r] * sg;
        float dr = r > 0 && r < grid[lane].length - 1 ? shift(grid[lane][r - 1] * sg, v, grid[lane][r + 1] * sg) : 0;
        float dl = lane > 0 && lane < nLanes - 1 && hasLane(lane - 1) && hasLane(lane + 1) ? shift(grid[lane - 1][r] * sg, v, grid[lane + 1][r] * sg) : 0;
        return new float[]{side * (lane + dl) * spacing, (r + dr) * BIN};
    }
    /** Üç noktadan geçen parabolün tepesi ortadakinden ne kadar uzakta (-0.5..0.5 adım) */
    private static float shift(float a, float b, float c) {
        float k = a - 2 * b + c;
        return k >= -1e-6f ? 0 : Math.max(-0.5f, Math.min(0.5f, (a - c) / (2 * k)));
    }
    /** "1,2 m ileride, 30 cm sağda" */
    public static String where(float right, float forward) {
        int cm = Math.round(right * 20) * 5;                // 5 cm'ye yuvarlanır
        String side = cm == 0 ? "ilk hattın üstünde" : Math.abs(cm) + " cm " + (cm > 0 ? "sağda" : "solda");
        return String.format(new java.util.Locale("tr"), "%.2f m ileride, %s", Math.max(0, Math.round(forward * 20) / 20f), side);
    }

    public void add(int lane, float s, float v, float u, float h) {
        s = Math.max(0, Math.min(length, s));
        pts[lane].add(new float[]{s, v, u});
        int r = row(s); sum[lane][r] += v; cnt[lane][r]++;
        if (s > maxS[lane]) maxS[lane] = s;
        count++; hSum += h; hN++;
    }

    public float phoneHeight() { return hN > 0 ? hSum / hN : 0.8f; }
    public float width() { return nLanes * spacing; }
    /** Ekranda soldan sağa sütun -> hat numarası */
    public int laneAtCol(int c) { return side > 0 ? c : nLanes - 1 - c; }
    public boolean hasLane(int l) { return !pts[l].isEmpty(); }

    public void build() {
        grid = new float[nLanes][rows];
        boolean[] ok = new boolean[nLanes];
        for (int l = 0; l < nLanes; l++) {
            float[] g = grid[l]; int prev = -1;
            for (int r = 0; r < rows; r++) {
                if (cnt[l][r] == 0) { g[r] = Float.NaN; continue; }
                g[r] = sum[l][r] / cnt[l][r];
                if (prev < 0) for (int k = 0; k < r; k++) g[k] = g[r];
                else for (int k = prev + 1; k < r; k++) { float t = (k - prev) / (float) (r - prev); g[k] = g[prev] * (1 - t) + g[r] * t; }
                prev = r;
            }
            if (prev >= 0) { for (int k = prev + 1; k < rows; k++) g[k] = g[prev]; ok[l] = true; }
        }
        for (int l = 0; l < nLanes; l++) if (!ok[l]) {
            int best = -1;
            for (int d = 1; d < nLanes && best < 0; d++) {
                if (l - d >= 0 && ok[l - d]) best = l - d; else if (l + d < nLanes && ok[l + d]) best = l + d;
            }
            for (int r = 0; r < rows; r++) grid[l][r] = best < 0 ? 0 : grid[best][r];
        }
        offset = new float[nLanes];
        if (clean && nLanes > 1) for (int l = 0; l < nLanes; l++) if (ok[l]) {
            offset[l] = laneOffset(pts[l]);
            for (int r = 0; r < rows; r++) grid[l][r] -= offset[l];
        }
        if (mode != 0) for (float[] g : grid) for (int r = 0; r < rows; r++) g[r] = only(g[r]);   // ham ölçümler değişmez
        vmin = 0; vmax = 0; float pk = -1;
        for (int l = 0; l < nLanes; l++) for (int r = 0; r < rows; r++) {
            float v = grid[l][r];
            vmin = Math.min(vmin, v); vmax = Math.max(vmax, v);
            if (ok[l] && Math.abs(v) > pk) { pk = Math.abs(v); peakLane = l; peakRow = r; }
        }
    }

    public float maxAbs() { return Math.max(Math.abs(vmin), Math.abs(vmax)); }
    public float peak() { return grid[peakLane][peakRow]; }
    /** 0 = ikisi, 1 = boşluk (yalnız eksi), 2 = metal (yalnız artı); seçili moda uymayan sinyal zemin sayılır */
    public static volatile int mode = 0;
    public static float only(float v) { return mode == 1 ? Math.min(v, 0) : mode == 2 ? Math.max(v, 0) : v; }
    /** Hassasiyet 1..10 (5 = normal). Yükseldikçe küçük değişimler de renklenir. */
    public static volatile int sens = 5;
    /** 2D/3D kabartma miktarı 0..10 (yalnız görünüm, santim ölçmez) */
    public static volatile int depth = 2;
    public static float factor() { return (float) Math.pow(1.35, sens - 5); }
    /** Normal ölçeği hassasiyete göre daraltır ya da genişletir; gürültünün çok altına inmez. */
    public static float scale(float normal, float noise) { return Math.max(normal / factor(), Math.max(0.6f, noise * 1.5f)); }

    /** Renk ölçeği için aralık */
    public float range(float gain) { return scale(Math.max(maxAbs(), Math.max(3f, noise * 4)), noise) / gain; }

    /** cx: 0..nLanes-1 (soldan sağa sütun), ry: 0..rows-1 (başlangıçtan) */
    public float at(float cx, float ry) {
        cx = Math.max(0, Math.min(nLanes - 1, cx)); ry = Math.max(0, Math.min(rows - 1, ry));
        int c0 = (int) Math.floor(cx), r0 = (int) Math.floor(ry);
        int c1 = Math.min(nLanes - 1, c0 + 1), r1 = Math.min(rows - 1, r0 + 1);
        float fc = cx - c0, fr = ry - r0;
        float a = grid[laneAtCol(c0)][r0] * (1 - fr) + grid[laneAtCol(c0)][r1] * fr;
        float b = grid[laneAtCol(c1)][r0] * (1 - fr) + grid[laneAtCol(c1)][r1] * fr;
        return a * (1 - fc) + b * fc;
    }

    // ------------------------------------------------ yalnız görüntü için yumuşatılmış harita (ölçüm ve hesaplar değişmez)
    private float[][] soft, softOf;
    /** at() ile aynı, ama enine bantlar ve tekil sıçramalar giderilmiş (boyuna ~10 cm, komşu hatlardan az) */
    public float atSoft(float cx, float ry) {
        if (softOf != grid) {
            float[][] a = new float[nLanes][rows]; soft = new float[nLanes][rows];
            for (int l = 0; l < nLanes; l++) for (int r = 0; r < rows; r++) {
                float s = 0, ws = 0;
                for (int k = -5; k <= 5; k++) { float w = (float) Math.exp(-k * k / 8.0); s += w * grid[l][Math.max(0, Math.min(rows - 1, r + k))]; ws += w; }
                a[l][r] = s / ws;
            }
            for (int l = 0; l < nLanes; l++) for (int r = 0; r < rows; r++)
                soft[l][r] = .2f * a[Math.max(0, l - 1)][r] + .6f * a[l][r] + .2f * a[Math.min(nLanes - 1, l + 1)][r];
            softOf = grid;
        }
        cx = Math.max(0, Math.min(nLanes - 1, cx)); ry = Math.max(0, Math.min(rows - 1, ry));
        int c0 = (int) Math.floor(cx), r0 = (int) Math.floor(ry);
        int c1 = Math.min(nLanes - 1, c0 + 1), r1 = Math.min(rows - 1, r0 + 1);
        float fc = cx - c0, fr = ry - r0;
        float a = soft[laneAtCol(c0)][r0] * (1 - fr) + soft[laneAtCol(c0)][r1] * fr;
        float b = soft[laneAtCol(c1)][r0] * (1 - fr) + soft[laneAtCol(c1)][r1] * fr;
        return a * (1 - fc) + b * fc;
    }

    /** Yeşil = normal, mavi = eksi, sarı/kırmızı = artı */
    public static int color(float v, float R) {
        v = only(v);
        float t = Math.max(-1, Math.min(1, v / R));
        if (t < 0) {
            t = -t;
            return t < .5f ? mix(0xFF28D846, 0xFF1EC8DC, t * 2) : mix(0xFF1EC8DC, 0xFF1428FF, (t - .5f) * 2);
        }
        return t < .5f ? mix(0xFF28D846, 0xFFF0DC28, t * 2) : mix(0xFFF0DC28, 0xFFFF321E, (t - .5f) * 2);
    }
    static int mix(int a, int b, float t) {
        return Color.rgb((int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    public String csv() {
        StringBuilder sb = new StringBuilder();
        sb.append("# BT TEKNOLOJI tarama\n");
        sb.append(String.format(Locale.US, "# Alan: %.2f m x %.2f m, hat sayisi %d, hat araligi %.2f m, sensor yuksekligi %.2f m, zemin referansi %.2f uT, gurultu %.2f uT\n",
                length, width(), nLanes, spacing, phoneHeight(), base, noise));
        sb.append("Hat,Mesafe_m,Yanal_m,Fark_uT\n");
        for (int l = 0; l < nLanes; l++) for (float[] p : pts[l])
            sb.append(String.format(Locale.US, "%d,%.3f,%.3f,%.2f\n", l + 1, p[0], p[2], p[1]));
        if (grid != null) {
            sb.append("\n# Izgara (5 cm, bos yerler aradegerle dolduruldu)\nHat,Mesafe_m,Fark_uT\n");
            for (int l = 0; l < nLanes; l++) for (int r = 0; r < rows; r++)
                sb.append(String.format(Locale.US, "%d,%.2f,%.2f\n", l + 1, r * BIN, grid[l][r]));
        }
        return sb.toString();
    }
}
