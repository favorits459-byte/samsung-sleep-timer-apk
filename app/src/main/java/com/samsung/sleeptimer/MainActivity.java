package com.samsung.sleeptimer;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.media.AudioManager;
import android.content.Context;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable timer;
    private TextView status;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(40, 50, 40, 30);

        status = new TextView(this);
        status.setText("Samsung Sleep Timer");
        status.setTextSize(24);
        layout.addView(status);

        int[] minutes = {15, 30, 60};

        for (int min : minutes) {
            Button button = new Button(this);
            button.setText(min + " minutes");
            button.setOnClickListener(v -> startTimer(min));
            layout.addView(button);
        }

        Button cancel = new Button(this);
        cancel.setText("Cancel timer");
        cancel.setOnClickListener(v -> {
            if (timer != null) {
                handler.removeCallbacks(timer);
                timer = null;
            }
            status.setText("Timer cancelled");
        });
        layout.addView(cancel);

        setContentView(layout);
    }

    private void startTimer(int minutes) {
        if (timer != null) {
            handler.removeCallbacks(timer);
        }

        status.setText("Timer: " + minutes + " min");

        timer = () -> {
            AudioManager audio = (AudioManager)
                getSystemService(Context.AUDIO_SERVICE);

            audio.dispatchMediaKeyEvent(
                new android.view.KeyEvent(
                    android.view.KeyEvent.ACTION_DOWN,
                    android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
                )
            );
            audio.dispatchMediaKeyEvent(
                new android.view.KeyEvent(
                    android.view.KeyEvent.ACTION_UP,
                    android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
                )
            );

            status.setText("Timer finished");
            timer = null;
        };

        handler.postDelayed(timer, minutes * 60L * 1000L);
    }
}
