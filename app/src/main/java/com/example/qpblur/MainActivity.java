package com.example.qpblur;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.content.SharedPreferences;
import java.io.BufferedReader;
import java.io.InputStreamReader;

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
        root.setPadding(28, 36, 28, 28);
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = new TextView(this);
        title.setText("QPBlurSet");
        title.setTextSize(25);
        title.setGravity(Gravity.CENTER);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));

        TextView subtitle = new TextView(this);
        subtitle.setText("QUICK PANEL BLUR CONTROL");
        subtitle.setTextSize(12);
        subtitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, -2);
        subParams.topMargin = 6;
        root.addView(subtitle, subParams);

        TextView description = new TextView(this);
        description.setText("Choose blur intensity from 0% to 250%. The slider changes in exact 1% increments.");
        description.setTextSize(14);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(-1, -2);
        dp.topMargin = 28;
        root.addView(description, dp);

        valueLabel = new TextView(this);
        valueLabel.setTextSize(24);
        valueLabel.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = 24;
        root.addView(valueLabel, lp);

        SeekBar slider = new SeekBar(this);
        slider.setMax(250);
        slider.setKeyProgressIncrement(1);
        slider.setProgress(current);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = 12;
        root.addView(slider, sp);
        updateLabel();

        TextView range = new TextView(this);
        range.setText("0%                                              250%");
        range.setTextSize(12);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.topMargin = 2;
        root.addView(range, rp);

        ViewDivider.add(root);

        TextView actionTitle = new TextView(this);
        actionTitle.setText("APPLY CHANGES");
        actionTitle.setTextSize(13);
        LinearLayout.LayoutParams atp = new LinearLayout.LayoutParams(-1, -2);
        atp.topMargin = 22;
        root.addView(actionTitle, atp);

        Button restartButton = new Button(this);
        restartButton.setText("Restart SystemUI");
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.topMargin = 8;
        root.addView(restartButton, bp);
        restartButton.setOnClickListener(v -> confirmRestart());

        TextView note = new TextView(this);
        note.setText("Your blur value is saved automatically. Restarting SystemUI briefly refreshes the Quick Panel; the screen may flicker for a moment.");
        note.setTextSize(12);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, -2);
        np.topMargin = 12;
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

    private void confirmRestart() {
        saveSettings();
        new AlertDialog.Builder(this)
            .setTitle("Restart SystemUI?")
            .setMessage("The Quick Panel and status bar may disappear briefly while Android restarts SystemUI. Continue?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Restart", (dialog, which) -> restartSystemUi())
            .show();
    }

    private void restartSystemUi() {
        Toast.makeText(this, "Requesting SystemUI restart…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            int exitCode = -1;
            String output = "";
            try {
                String command = "p=$(pidof com.android.systemui); if [ -z \"$p\" ]; then exit 3; fi; kill -TERM $p";
                Process process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true).start();
                StringBuilder result = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) result.append(line).append("\n");
                }
                exitCode = process.waitFor();
                output = result.toString().trim();
            } catch (Exception e) {
                output = e.toString();
            }
            final int code = exitCode;
            final String message = output;
            runOnUiThread(() -> {
                if (code == 0) {
                    Toast.makeText(this, "SystemUI restart command sent.", Toast.LENGTH_LONG).show();
                } else {
                    String detail = code == 3 ? "SystemUI process was not found." :
                        (message.isEmpty() ? "Root permission may have been denied." : message);
                    Toast.makeText(this, "Could not restart SystemUI: " + detail, Toast.LENGTH_LONG).show();
                }
            });
        }, "QPBlurSet-SystemUI-Restart").start();
    }
}
