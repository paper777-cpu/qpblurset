package com.example.qpblur;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.content.SharedPreferences;

public class MainActivity extends Activity {
    private TextView valueLabel;
    private SharedPreferences prefs;
    private int current = 100;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        current = Math.max(0, Math.min(100, prefs.getInt("blur_percent", 100)));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(28, 36, 28, 24);
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = new TextView(this);
        title.setText("QP Blur Tweak 2.2.0");
        title.setTextSize(22);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));

        TextView description = new TextView(this);
        description.setText("Atur intensitas blur Quick Panel dari 0% sampai 100%.");
        description.setTextSize(14);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(-1, -2);
        dp.topMargin = 18;
        root.addView(description, dp);

        valueLabel = new TextView(this);
        valueLabel.setTextSize(20);
        valueLabel.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = 28;
        root.addView(valueLabel, lp);

        SeekBar slider = new SeekBar(this);
        slider.setMax(100);
        slider.setProgress(current);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = 12;
        root.addView(slider, sp);
        updateLabel();

        TextView note = new TextView(this);
        note.setText("Nilai tersimpan otomatis. Perubahan diterapkan oleh LSPosed pada SystemUI. Jika belum berubah, restart SystemUI atau perangkat.");
        note.setTextSize(13);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, -2);
        np.topMargin = 28;
        root.addView(note, np);

        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                current = progress;
                updateLabel();
                if (fromUser) prefs.edit().putInt("blur_percent", progress).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        setContentView(root);
    }

    private void updateLabel() { valueLabel.setText("Intensitas Blur: " + current + "%"); }
}
