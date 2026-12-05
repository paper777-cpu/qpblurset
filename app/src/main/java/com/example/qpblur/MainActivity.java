package com.example.qpblur;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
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

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable roundedBackground(int color, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radiusDp));
        return shape;
    }

    private TextView makeText(String value, float size, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        if (bold) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return text;
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        current = Math.max(0, Math.min(250, prefs.getInt("blur_percent", 0)));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Color.rgb(245, 246, 250));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(22), dp(42), dp(22), dp(30));

        TextView title = makeText("QPBlurSet", 32, Color.rgb(24, 28, 38), true);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));

        TextView subtitle = makeText("Quick Panel blur settings", 15, Color.rgb(105, 112, 126), false);
        LinearLayout.LayoutParams subtitleParams = new LinearLayout.LayoutParams(-1, -2);
        subtitleParams.topMargin = dp(5);
        root.addView(subtitle, subtitleParams);

        LinearLayout sliderCard = new LinearLayout(this);
        sliderCard.setOrientation(LinearLayout.VERTICAL);
        sliderCard.setPadding(dp(20), dp(20), dp(20), dp(18));
        sliderCard.setBackground(roundedBackground(Color.WHITE, 24));
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
        cardParams.topMargin = dp(34);
        root.addView(sliderCard, cardParams);

        TextView sliderHeading = makeText("Blur intensity", 18, Color.rgb(32, 36, 46), true);
        sliderCard.addView(sliderHeading, new LinearLayout.LayoutParams(-1, -2));

        TextView sliderDescription = makeText("Adjust the Quick Panel background blur", 13, Color.rgb(112, 118, 130), false);
        LinearLayout.LayoutParams descParams = new LinearLayout.LayoutParams(-1, -2);
        descParams.topMargin = dp(5);
        sliderCard.addView(sliderDescription, descParams);

        valueLabel = makeText(current + "%", 30, Color.rgb(32, 92, 190), true);
        valueLabel.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams valueParams = new LinearLayout.LayoutParams(-1, -2);
        valueParams.topMargin = dp(22);
        sliderCard.addView(valueLabel, valueParams);

        SeekBar slider = new SeekBar(this);
        slider.setMax(250);
        slider.setKeyProgressIncrement(1);
        slider.setProgress(current);
        LinearLayout.LayoutParams seekParams = new LinearLayout.LayoutParams(-1, -2);
        seekParams.topMargin = dp(10);
        sliderCard.addView(slider, seekParams);

        LinearLayout rangeLabels = new LinearLayout(this);
        rangeLabels.setOrientation(LinearLayout.HORIZONTAL);
        rangeLabels.setGravity(Gravity.CENTER_VERTICAL);
        TextView min = makeText("0%", 12, Color.rgb(125, 130, 140), false);
        TextView max = makeText("250%", 12, Color.rgb(125, 130, 140), false);
        rangeLabels.addView(min, new LinearLayout.LayoutParams(0, -2, 1));
        max.setGravity(Gravity.END);
        rangeLabels.addView(max, new LinearLayout.LayoutParams(0, -2, 1));
        sliderCard.addView(rangeLabels);

        LinearLayout restartCard = new LinearLayout(this);
        restartCard.setOrientation(LinearLayout.VERTICAL);
        restartCard.setPadding(dp(20), dp(20), dp(20), dp(18));
        restartCard.setBackground(roundedBackground(Color.WHITE, 24));
        LinearLayout.LayoutParams restartCardParams = new LinearLayout.LayoutParams(-1, -2);
        restartCardParams.topMargin = dp(16);
        root.addView(restartCard, restartCardParams);

        TextView restartHeading = makeText("Restart SystemUI", 18, Color.rgb(32, 36, 46), true);
        restartCard.addView(restartHeading, new LinearLayout.LayoutParams(-1, -2));

        TextView restartDescription = makeText("Apply the selected blur value by restarting the system interface.", 13, Color.rgb(112, 118, 130), false);
        LinearLayout.LayoutParams restartDescParams = new LinearLayout.LayoutParams(-1, -2);
        restartDescParams.topMargin = dp(5);
        restartCard.addView(restartDescription, restartDescParams);

        Button restartButton = new Button(this);
        restartButton.setText("Restart SystemUI");
        restartButton.setAllCaps(false);
        restartButton.setTextSize(15);
        restartButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        restartButton.setTextColor(Color.WHITE);
        restartButton.setBackground(roundedBackground(Color.rgb(42, 105, 205), 16));
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(-1, dp(52));
        buttonParams.topMargin = dp(16);
        restartCard.addView(restartButton, buttonParams);
        restartButton.setOnClickListener(v -> confirmRestart());

        TextView footer = makeText("Changes are saved automatically. Restarting SystemUI may briefly refresh the status bar and Quick Panel.", 12, Color.rgb(125, 130, 140), false);
        LinearLayout.LayoutParams footerParams = new LinearLayout.LayoutParams(-1, -2);
        footerParams.topMargin = dp(20);
        root.addView(footer, footerParams);

        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                current = Math.max(0, Math.min(250, progress));
                updateLabel();
                if (fromUser) saveSettings();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        scroll.addView(root);
        setContentView(scroll);
    }

    private void saveSettings() {
        prefs.edit().putInt("blur_percent", current).commit();
    }

    private void updateLabel() {
        valueLabel.setText(current + "%");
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
