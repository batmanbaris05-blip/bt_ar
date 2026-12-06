package com.btteknoloji.tarama;

import android.content.Context;
import android.graphics.*;
import android.view.View;

public class LogoView extends View {
    boolean small;
    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    public LogoView(Context c, boolean small) { super(c); this.small = small; }
    @Override protected void onMeasure(int w, int h) {
        float d = getResources().getDisplayMetrics().density;
        int sz = (int) ((small ? 52 : 150) * d);
        setMeasuredDimension(small ? sz : MeasureSpec.getSize(w), small ? sz : (int) (sz * 1.5f));
    }
    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), cx = w / 2f, r = small ? w * 0.46f : getHeight() * 0.30f, cy = small ? getHeight() / 2f : r + 8;
        p.setShader(new LinearGradient(cx - r, cy - r, cx + r, cy + r, 0xFF00E5FF, 0xFF2A6AC0, Shader.TileMode.CLAMP));
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(r * 0.14f);
        c.drawCircle(cx, cy, r, p);
        p.setShader(null); p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF0A1A33); c.drawCircle(cx, cy, r * 0.92f, p);
        p.setColor(Color.WHITE); p.setTextAlign(Paint.Align.CENTER); p.setFakeBoldText(true);
        p.setTextSize(r * 0.95f);
        c.drawText("BT", cx, cy + r * 0.33f, p);
        if (!small) {
            p.setColor(0xFF4DB2FF); p.setTextSize(r * 0.36f);
            c.drawText("BT TEKNOLOJİ", cx, cy + r + r * 0.55f, p);
        }
    }
}
