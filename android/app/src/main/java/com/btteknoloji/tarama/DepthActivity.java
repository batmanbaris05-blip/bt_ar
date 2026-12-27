package com.btteknoloji.tarama;

import android.app.Activity;
import android.graphics.Color;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;

/** Derinlik ölçümü: temiz zeminde alçak+yüksek, sonra bulunan noktada alçak+yüksek okuma. */
public class DepthActivity extends Activity implements SensorEventListener {
    static final float LOW = 0.10f, HIGH = 0.40f;      // telefonun yerden yüksekliği (m)
    static final String[] STEPS = {
            "1/4  Temiz zeminde, yerden 10 cm",
            "2/4  Aynı yerde, yerden 40 cm",
            "3/4  Bulunan noktada, yerden 10 cm",
            "4/4  Aynı noktada, yerden 40 cm"};

    private SensorManager sm;
    private Sensor mag, rot;
    private final MagReader reader = new MagReader();
    private final float[] matrix = new float[9];
    private boolean haveRot;
    private final Handler ui = new Handler();
    private final ArrayList<float[]> samples = new ArrayList<>();
    private final float[][] value = new float[4][];
    private float noise;
    private int step;
    private boolean busy;
    private TextView title, live, result, go;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        mag = MagReader.sensor(sm);
        rot = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);      // pusulasız yön: mıknatıstan etkilenmez
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        v.setBackgroundColor(0xFF030D10);
        v.setPadding(Ui.dp(this, 24), Ui.dp(this, 48), Ui.dp(this, 24), Ui.dp(this, 24));
        v.addView(center("DERİNLİK", 30, Color.WHITE, true));
        v.addView(center("Telefonu düz ve hep aynı yöne tutun. Temiz zemin, cisimden en az 3 m uzak olsun. Üstünüzdeki anahtar gibi metalleri uzaklaştırın.", 15, 0xFFA3BFBC, false));
        title = center("", 22, Ui.GOLD, true);
        title.setPadding(0, Ui.dp(this, 36), 0, Ui.dp(this, 12));
        v.addView(title);
        live = center("", 40, Color.WHITE, true);
        v.addView(live);
        result = center("", 20, Color.WHITE, true);
        result.setPadding(0, Ui.dp(this, 20), 0, 0);
        v.addView(result, new LinearLayout.LayoutParams(-1, 0, 1f));
        go = Ui.pillText(this, "", Ui.GOLD, 0xFF04181B, 0);
        go.setTextSize(20);
        go.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 16));
        go.setOnClickListener(x -> press());
        v.addView(go, new LinearLayout.LayoutParams(-1, -2));
        setContentView(v);
        show();
        if (mag == null || rot == null) { title.setText("Bu telefonda gerekli sensör yok"); go.setEnabled(false); }
    }

    private TextView center(String s, int size, int color, boolean bold) {
        TextView t = Ui.text(this, s, size, color, bold);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private void show() {
        title.setText(step < 4 ? STEPS[step] : "Sonuç");
        go.setText(step < 4 ? "ÖLÇ" : "YENİDEN");
    }

    private void press() {
        if (busy) return;
        if (step >= 4) { reader.release(); step = 0; noise = 0; result.setText(""); show(); return; }
        busy = true;
        if (step == 0) reader.freeze();   // dört okuma aynı düzeltmeyle yapılır
        go.setText("Sabit tutun…");
        // düğmeye basarken oluşan sarsıntı okumaya girmesin diye 1 sn beklenir
        ui.postDelayed(() -> { samples.clear(); ui.postDelayed(this::finishStep, 2500); }, 1000);
    }

    private void finishStep() {
        busy = false;
        if (samples.size() < 20) { show(); result.setText("Sensör okunamadı, tekrar deneyin"); return; }
        float[] median = new float[3];
        float spread = 0;
        float[] a = new float[samples.size()];
        for (int k = 0; k < 3; k++) {
            for (int i = 0; i < a.length; i++) a[i] = samples.get(i)[k];
            Arrays.sort(a);
            median[k] = a[a.length / 2];
            spread = Math.max(spread, (a[a.length * 9 / 10] - a[a.length / 10]) / 2);
        }
        if (spread > 1.5f) { show(); result.setText("Telefon oynadı, aynı adımı tekrar ölçün"); Beeper.tone(400, 200); return; }
        value[step] = median;
        noise = Math.max(noise, spread);
        Beeper.tone(1200, 150);
        step++;
        result.setText("");
        if (step == 4) finishAll();
        show();
    }

    private void finishAll() {
        double[] s = DepthCalc.signals(value[0], value[1], value[2], value[3], noise);
        double low = s[0], high = s[1], err = s[2];
        double[] d = DepthCalc.depth(low, high, LOW, HIGH - LOW, err);
        String signal = String.format(java.util.Locale.US, "Sinyal: altta %+.1f · üstte %+.1f µT", low, high);
        result.setText(d == null
                ? "Derinlik söylenemiyor: sinyal zayıf ya da tutarsız.\n\n" + signal
                : "Yaklaşık " + Math.round(d[0] * 100) + " cm\n(" + Math.round(d[1] * 100) + " – " + Math.round(d[2] * 100) + " cm arası)\n\n"
                + signal + "\n\nKüçük demir parçası için tahmindir; büyük cisimde yanılır.");
    }

    @Override protected void onResume() {
        super.onResume();
        if (mag != null) sm.registerListener(this, mag, SensorManager.SENSOR_DELAY_GAME);
        if (rot != null) sm.registerListener(this, rot, SensorManager.SENSOR_DELAY_GAME);
    }

    @Override protected void onPause() {
        super.onPause();
        sm.unregisterListener(this);
        ui.removeCallbacksAndMessages(null);
        if (busy) { busy = false; show(); }
    }

    @Override public void onSensorChanged(SensorEvent e) {
        if (e.sensor.getType() == Sensor.TYPE_GAME_ROTATION_VECTOR) {
            SensorManager.getRotationMatrixFromVector(matrix, e.values);
            haveRot = true;
            return;
        }
        if (!haveRot) return;
        float t = reader.read(e);
        float[] w = new float[3];                 // telefon eksenlerinden sabit (dünya) eksenlerine
        for (int k = 0; k < 3; k++) w[k] = matrix[3 * k] * reader.v[0] + matrix[3 * k + 1] * reader.v[1] + matrix[3 * k + 2] * reader.v[2];
        samples.add(w);
        if (samples.size() > 400) samples.remove(0);
        live.setText(String.format(java.util.Locale.US, "%.1f µT", t));
    }

    @Override public void onAccuracyChanged(Sensor s, int a) {}
}
