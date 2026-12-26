package com.btteknoloji.tarama;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

/** Ortak görünüm: koyu zemin, turkuaz vurgu (GOLD adı eski temadan kaldı). */
public final class Ui {
    public static final int GOLD = 0xFF00E5C8, DARK = 0xF0081A1E, PANEL = 0xFF061215, GREEN = 0xFF28D846;
    private Ui() {}

    private static Typeface regular, heavy;
    /** Exo 2 yazı tipi (assets/fonts) */
    public static Typeface font(Context c, boolean bold) {
        if (regular == null) {
            regular = Typeface.createFromAsset(c.getAssets(), "fonts/exo2_500.ttf");
            heavy = Typeface.createFromAsset(c.getAssets(), "fonts/exo2_700.ttf");
        }
        return bold ? heavy : regular;
    }

    public static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    public static GradientDrawable pill(Context c, int fill, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill); g.setCornerRadius(dp(c, 40));
        if (stroke != 0) g.setStroke(dp(c, 1.5f), stroke);
        return g;
    }

    public static TextView text(Context c, String t, float sp, int color, boolean bold) {
        TextView v = new TextView(c); v.setText(t); v.setTextSize(sp); v.setTextColor(color);
        v.setTypeface(font(c, bold));
        return v;
    }

    public static TextView pillText(Context c, String t, int fill, int textColor, int stroke) {
        TextView v = text(c, t, 16, textColor, true);
        v.setBackground(pill(c, fill, stroke)); v.setGravity(Gravity.CENTER);
        v.setPadding(dp(c, 18), dp(c, 9), dp(c, 18), dp(c, 9));
        return v;
    }

    public static SeekBar seek(Context c, int max, int val) {
        SeekBar s = new SeekBar(c); s.setMax(max); s.setProgress(val);
        s.setThumbTintList(ColorStateList.valueOf(GOLD));
        s.setProgressTintList(ColorStateList.valueOf(GOLD));
        s.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF666666));
        return s;
    }

    /** Kalibrasyon halkası: progress 0..1 dolar ve yüzde yazar; bitince (value) ölçülen zemin değeri yazılır */
    public static void calibRing(Canvas c, Paint p, float cx, float cy, float R, float progress, float value) {
        boolean done = progress >= 1f;
        p.setStyle(Paint.Style.FILL); p.setColor(0xF0030D10); c.drawCircle(cx, cy, R * 1.12f, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(R * 0.14f); p.setColor(0xFF1E3A3F); c.drawCircle(cx, cy, R, p);
        p.setStrokeCap(Paint.Cap.ROUND); p.setColor(done ? GREEN : GOLD);
        c.drawArc(new RectF(cx - R, cy - R, cx + R, cy + R), -90, 360 * Math.min(1f, progress), false, p);
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setStyle(Paint.Style.FILL); p.setTextAlign(Paint.Align.CENTER); p.setFakeBoldText(true); p.setColor(Color.WHITE);
        p.setTextSize(R * 0.42f);
        c.drawText(done ? String.format(new java.util.Locale("tr", "TR"), "%.1f", value) : "%" + Math.round(progress * 100), cx, cy + R * 0.14f, p);
        p.setFakeBoldText(false); p.setTextSize(R * 0.14f); p.setColor(0xFFCCCCCC);
        c.drawText(done ? "µT · zemin hazır" : "kalibrasyon", cx, cy + R * 0.45f, p);
    }

    /** Yuvarlak simge düğmesi */
    public static class RoundButton extends View {
        public static final int TARGET = 0, PLAY = 1, PAUSE = 2, NEXT = 3, MIC = 4, CLOSE = 5, REFRESH = 6, CAMERA = 7, STOP = 8, SPEAKER = 9;
        int icon; boolean filled, off; final int size;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); final Path pt = new Path();
        public RoundButton(Context c, int icon, int sizeDp) { super(c); this.icon = icon; size = dp(c, sizeDp); setClickable(true); }
        public void setIcon(int i) { if (icon != i) { icon = i; invalidate(); } }
        public void setFilled(boolean f) { if (filled != f) { filled = f; invalidate(); } }
        public void setOff(boolean o) { if (off != o) { off = o; invalidate(); } }
        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(size, size); }
        @Override protected void onDraw(Canvas c) {
            float r = size / 2f, cx = r, cy = r, sw = size * 0.035f + 1;
            p.setStyle(Paint.Style.FILL); p.setColor(filled ? GOLD : 0xFF04181B); c.drawCircle(cx, cy, r - sw, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(sw); p.setColor(filled ? GOLD : 0xFFEBFFFC); c.drawCircle(cx, cy, r - sw, p);
            int ic = filled ? 0xFF04181B : GOLD; float k = r * 0.42f;
            p.setColor(ic); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeWidth(size * 0.06f);
            pt.reset();
            switch (icon) {
                case TARGET:
                    p.setStyle(Paint.Style.STROKE); c.drawCircle(cx, cy, k * .7f, p);
                    p.setStyle(Paint.Style.FILL); c.drawCircle(cx, cy, k * .32f, p);
                    p.setStyle(Paint.Style.STROKE);
                    c.drawLine(cx - k, cy, cx - k * .75f, cy, p); c.drawLine(cx + k * .75f, cy, cx + k, cy, p);
                    c.drawLine(cx, cy - k, cx, cy - k * .75f, p); c.drawLine(cx, cy + k * .75f, cx, cy + k, p);
                    break;
                case PLAY:
                    p.setStyle(Paint.Style.FILL);
                    pt.moveTo(cx - k * .45f, cy - k * .6f); pt.lineTo(cx + k * .65f, cy); pt.lineTo(cx - k * .45f, cy + k * .6f); pt.close(); c.drawPath(pt, p);
                    break;
                case PAUSE:
                    p.setStyle(Paint.Style.FILL);
                    c.drawRect(cx - k * .5f, cy - k * .55f, cx - k * .15f, cy + k * .55f, p); c.drawRect(cx + k * .15f, cy - k * .55f, cx + k * .5f, cy + k * .55f, p);
                    break;
                case NEXT:
                    p.setStyle(Paint.Style.FILL);
                    pt.moveTo(cx - k * .55f, cy - k * .5f); pt.lineTo(cx + k * .2f, cy); pt.lineTo(cx - k * .55f, cy + k * .5f); pt.close(); c.drawPath(pt, p);
                    c.drawRect(cx + k * .3f, cy - k * .5f, cx + k * .5f, cy + k * .5f, p);
                    break;
                case MIC:
                    p.setStyle(Paint.Style.FILL); c.drawRoundRect(cx - k * .28f, cy - k * .75f, cx + k * .28f, cy + k * .15f, k * .28f, k * .28f, p);
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(size * 0.05f);
                    c.drawArc(cx - k * .5f, cy - k * .45f, cx + k * .5f, cy + k * .4f, 0, 180, false, p);
                    c.drawLine(cx, cy + k * .4f, cx, cy + k * .7f, p);
                    if (off) { p.setColor(0xFFFF5040); c.drawLine(cx - k * .7f, cy - k * .7f, cx + k * .7f, cy + k * .7f, p); }
                    break;
                case CLOSE:
                    p.setStyle(Paint.Style.STROKE); p.setColor(0xFFEBFFFC);
                    c.drawLine(cx - k * .5f, cy - k * .5f, cx + k * .5f, cy + k * .5f, p); c.drawLine(cx + k * .5f, cy - k * .5f, cx - k * .5f, cy + k * .5f, p);
                    break;
                case REFRESH:
                    p.setStyle(Paint.Style.STROKE);
                    c.drawArc(cx - k * .6f, cy - k * .6f, cx + k * .6f, cy + k * .6f, 30, 290, false, p);
                    p.setStyle(Paint.Style.FILL);
                    pt.moveTo(cx + k * .75f, cy - k * .05f); pt.lineTo(cx + k * .3f, cy - k * .05f); pt.lineTo(cx + k * .6f, cy + k * .4f); pt.close(); c.drawPath(pt, p);
                    break;
                case STOP:
                    p.setStyle(Paint.Style.FILL); c.drawRoundRect(cx - k * .45f, cy - k * .45f, cx + k * .45f, cy + k * .45f, k * .1f, k * .1f, p);
                    break;
                case SPEAKER:
                    p.setStyle(Paint.Style.FILL); c.drawRect(cx - k * .65f, cy - k * .25f, cx - k * .3f, cy + k * .25f, p);
                    pt.moveTo(cx - k * .3f, cy - k * .25f); pt.lineTo(cx + k * .1f, cy - k * .6f); pt.lineTo(cx + k * .1f, cy + k * .6f); pt.lineTo(cx - k * .3f, cy + k * .25f); pt.close(); c.drawPath(pt, p);
                    p.setStyle(Paint.Style.STROKE); c.drawArc(cx - k * .2f, cy - k * .5f, cx + k * .65f, cy + k * .5f, -55, 110, false, p);
                    if (off) { p.setColor(0xFFFF5040); c.drawLine(cx - k * .7f, cy - k * .7f, cx + k * .7f, cy + k * .7f, p); }
                    break;
                case CAMERA:
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(size * 0.05f);
                    c.drawRoundRect(cx - k * .75f, cy - k * .45f, cx + k * .75f, cy + k * .55f, k * .15f, k * .15f, p);
                    c.drawCircle(cx, cy + k * .05f, k * .28f, p);
                    break;
            }
        }
    }
}
