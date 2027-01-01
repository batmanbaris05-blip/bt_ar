package com.btteknoloji.tarama;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/** "Boşluk / Genel / Metal" mod düğmeleri; Genel hem eksiyi hem artıyı gösterir. Canlı Tarama ve Tarama ortak kullanır. */
public class ModeRow extends LinearLayout {
    private final TextView voidBtn, allBtn, metalBtn;

    public ModeRow(Context c, Runnable onChange) {
        super(c);
        setGravity(Gravity.CENTER); setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 4));
        voidBtn = button("Boşluk"); allBtn = button("Genel"); metalBtn = button("Metal");
        voidBtn.setOnClickListener(v -> { ScanData.mode = 1; paint(); onChange.run(); });
        allBtn.setOnClickListener(v -> { ScanData.mode = 0; paint(); onChange.run(); });
        metalBtn.setOnClickListener(v -> { ScanData.mode = 2; paint(); onChange.run(); });
        paint();
    }
    private TextView button(String label) {
        TextView t = Ui.text(getContext(), label, 11, Color.WHITE, true);
        t.setGravity(Gravity.CENTER); t.setSingleLine(true);
        int size = Ui.dp(getContext(), 52);                         // küçük yuvarlak: az yer tutsun
        LayoutParams l = new LayoutParams(size, size); l.setMargins(Ui.dp(getContext(), 10), 0, Ui.dp(getContext(), 10), 0);
        addView(t, l);
        return t;
    }
    public void paint() { paint(voidBtn, ScanData.mode == 1, 0xFF1E7BFF); paint(allBtn, ScanData.mode == 0, 0xFF1FA84A); paint(metalBtn, ScanData.mode == 2, 0xFFFF3B30); }
    private void paint(TextView t, boolean on, int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL); g.setColor(on ? color : 0xCC06181C); g.setStroke(Ui.dp(getContext(), 2), on ? Color.WHITE : color);
        t.setBackground(g);
    }
    @Override public void onVisibilityAggregated(boolean visible) { super.onVisibilityAggregated(visible); if (visible && voidBtn != null) paint(); }
}
