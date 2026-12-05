package com.example.qpblur;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.content.SharedPreferences;
import java.io.File;

public class MainActivity extends Activity {
    private TextView valueLabel;
    private SharedPreferences prefs;
    private int current = 70;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        current = Math.max(10, Math.min(150, prefs.getInt("blur_percent", 70)));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(28, 36, 28, 24);
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = new TextView(this);
        title.setText("QPBlurSet 2.3.0");
        title.setTextSize(22);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));

        TextView description = new TextView(this);
        description.setText("Set the Quick Panel background blur intensity from 10% to 150%. The slider value is applied directly as the blur radius.");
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
        slider.setMax(140);
        slider.setProgress(current - 10);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = 12;
        root.addView(slider, sp);
        updateLabel();

        TextView note = new TextView(this);
        note.setText("Settings are saved automatically. LSPosed applies the value in SystemUI. If the blur does not change, restart SystemUI or reboot the device.");
        note.setTextSize(13);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, -2);
        np.topMargin = 28;
        root.addView(note, np);

        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                current = progress + 10;
                updateLabel();
                if (fromUser) saveSettings();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        setContentView(root);
        makePreferencesReadable();
    }

    private void saveSettings() {
        prefs.edit().putInt("blur_percent", current).commit();
        makePreferencesReadable();
    }

    private void makePreferencesReadable() {
        try {
            File prefsFile = new File(getApplicationInfo().dataDir, "shared_prefs/settings.xml");
            prefsFile.setReadable(true, false);
        } catch (Throwable ignored) {}
    }

    private void updateLabel() {
        valueLabel.setText("Blur intensity: " + current + "%");
    }
}
