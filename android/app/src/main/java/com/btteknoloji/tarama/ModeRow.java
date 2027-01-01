package com.btteknoloji.tarama;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/** "Boşluk modu / Metal modu" düğmeleri; seçili olana tekrar basınca normale döner. Canlı Tarama ve Tarama ortak kullanır. */
public class ModeRow extends LinearLayout {
    private final TextView voidBtn, metalBtn;

    public ModeRow(Context c, Runnable onChange) {
        super(c);
        setGravity(Gravity.CENTER); setPadding(0, 0, 0, Ui.dp(c, 8));
        voidBtn = button("Boşluk modu"); metalBtn = button("Metal modu");
        voidBtn.setOnClickListener(v -> { ScanData.mode = ScanData.mode == 1 ? 0 : 1; paint(); onChange.run(); });
        metalBtn.setOnClickListener(v -> { ScanData.mode = ScanData.mode == 2 ? 0 : 2; paint(); onChange.run(); });
        paint();
    }
    private TextView button(String label) {
        TextView t = Ui.text(getContext(), label, 15, Color.WHITE, true);
        t.setGravity(Gravity.CENTER); t.setPadding(0, Ui.dp(getContext(), 11), 0, Ui.dp(getContext(), 11));
        LayoutParams l = new LayoutParams(0, -2, 1f); l.setMargins(Ui.dp(getContext(), 6), 0, Ui.dp(getContext(), 6), 0);
        addView(t, l);
        return t;
    }
    public void paint() { paint(voidBtn, ScanData.mode == 1, 0xFF1E7BFF); paint(metalBtn, ScanData.mode == 2, 0xFFFF3B30); }
    private void paint(TextView t, boolean on, int color) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(Ui.dp(getContext(), 24)); g.setColor(on ? color : 0xCC06181C); g.setStroke(Ui.dp(getContext(), 2), on ? Color.WHITE : color);
        t.setBackground(g);
    }
    @Override public void onVisibilityAggregated(boolean visible) { super.onVisibilityAggregated(visible); if (visible && voidBtn != null) paint(); }
}
