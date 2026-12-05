package com.example.qpblur;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.content.SharedPreferences;

public class MainActivity extends Activity {
    private TextView valueLabel;
    private SharedPreferences prefs;
    private int current = 0;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        current = Math.max(0, Math.min(250, prefs.getInt("blur_percent", 0)));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(28, 36, 28, 24);
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = new TextView(this);
        title.setText("QPBlurSet 2.5.1");
        title.setTextSize(22);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));

        TextView description = new TextView(this);
        description.setText("Adjust Quick Panel blur from 0% to 250%. Every whole-number value is selectable in 1% increments.");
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
        slider.setMax(250);
        slider.setKeyProgressIncrement(1);
        slider.setProgress(current);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = 12;
        root.addView(slider, sp);
        updateLabel();

        TextView note = new TextView(this);
        note.setText("The selected whole-number value is saved immediately. Restart SystemUI after changing it to reload the setting.");
        note.setTextSize(13);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, -2);
        np.topMargin = 28;
        root.addView(note, np);

        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                current = Math.max(0, Math.min(250, progress));
                updateLabel();
                if (fromUser) saveSettings();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        setContentView(root);
    }

    private void saveSettings() {
        prefs.edit().putInt("blur_percent", current).commit();
    }

    private void updateLabel() {
        valueLabel.setText("Blur intensity: " + current + "%");
    }
}