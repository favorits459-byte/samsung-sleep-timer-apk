
package com.samsung.sleeptimer;

import android.app.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.Locale;
import okhttp3.*;

public class MainActivity extends Activity {

    static final String PREF = "sleep_timer";
    static final String CHANNEL = "sleep_timer_channel";
    static final OkHttpClient CLIENT = new OkHttpClient();

    EditText ipInput;
    TextView status, countdown;
    Handler handler = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(32, 36, 32, 24);

        TextView title = new TextView(this);
        title.setText("Samsung TV miega taimeris V3");
        title.setTextSize(22);
        layout.addView(title);

        ipInput = new EditText(this);
        ipInput.setSingleLine(true);
        ipInput.setHint("TV IP adrese, piem. 192.168.1.100");
        ipInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        ipInput.setText(getPrefs().getString("ip", ""));
        layout.addView(ipInput);

        status = new TextView(this);
        status.setText("TV savienojums nav pārbaudīts");
        layout.addView(status);
        addButton(layout, "Pārbaudīt savienojumu",
            () -> sendCommand(false));

        addButton(layout, "Izslēgt TV tagad",
            () -> sendCommand(true));

        countdown = new TextView(this);
        countdown.setText("Taimeris nav palaists");
        countdown.setTextSize(19);
        countdown.setPadding(0, 30, 0, 20);
        layout.addView(countdown);

        int[] minutes = {1, 15, 30, 60, 90};

        for (int min : minutes) {
            addButton(layout, min + " minūtes",
                () -> startTimer(min));
        }

        addButton(layout, "Atcelt taimeri", () -> {
            Intent intent = new Intent(this, SleepService.class);
            intent.setAction("CANCEL");
            startService(intent);
            getPrefs().edit().putLong("end", 0).apply();
            status.setText("Taimeris atcelts");
        });

        ScrollView scroll = new ScrollView(this);
        scroll.addView(layout);
        setContentView(scroll);

        handler.post(new Runnable() {
            @Override
            public void run() {
                updateTime();
                handler.postDelayed(this, 1000);
            }
        });
    }

    android.content.SharedPreferences getPrefs() {
        return getSharedPreferences(PREF, MODE_PRIVATE);
    }

    void addButton(LinearLayout layout, String text,
                   Runnable action) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setOnClickListener(v -> action.run());
        layout.addView(button);
    }

    void updateTime() {
        String last = getPrefs().getString("last_result", "");
        if (!last.isEmpty()) { status.setText(last); getPrefs().edit().remove("last_result").apply(); }
        long end = getPrefs().getLong("end", 0);
        if (end == 0) { countdown.setText("Taimeris nav aktīvs"); return; }

        long remaining = Math.max(0,
            end - System.currentTimeMillis());

        long seconds = remaining / 1000;

        countdown.setText(String.format(Locale.getDefault(),
            "Atlikušais laiks: %02d:%02d:%02d",
            seconds / 3600,
            (seconds / 60) % 60,
            seconds % 60));
    }

    void startTimer(int minutes) {
        String ip = ipInput.getText().toString().trim();

        if (!validIp(ip)) {
            status.setText("Ievadi pareizu TV IP adresi");
            return;
        }

        getPrefs().edit().putString("ip", ip).apply();

        Intent intent = new Intent(this, SleepService.class);
        intent.setAction("START");
        intent.putExtra("minutes", minutes);

        startForegroundService(intent);
        status.setText("Taimeris palaists: " + minutes + " min");
    }

    boolean validIp(String ip) {
        if (!ip.matches("\\d{1,3}(\\.\\d{1,3}){3}"))
            return false;

        for (String part : ip.split("\\.")) {
            if (Integer.parseInt(part) > 255)
                return false;
        }
        return true;
    }

    void sendCommand(boolean power) {
        String ip = ipInput.getText().toString().trim();

        if (!validIp(ip)) {
            status.setText("Ievadi pareizu TV IP adresi");
            return;
        }

        getPrefs().edit().putString("ip", ip).apply();
        status.setText("Pieslēdzas televizoram...");

        TvRemote.connect(ip, power, message ->
            runOnUiThread(() -> status.setText(message)));
    }

    public static class TvRemote {

        interface Result {
            void message(String text);
        }

        static void connect(String ip, boolean power,
                            Result result) {

            String name = android.util.Base64.encodeToString(
                "Samsung Sleep Timer".getBytes(),
                android.util.Base64.NO_WRAP);

            String url = "ws://" + ip +
                ":8001/api/v2/channels/samsung.remote.control?name="
                + name;

            Request request = new Request.Builder()
                .url(url).build();

            CLIENT.newWebSocket(request, new WebSocketListener() {

                boolean sent = false;

                @Override
                public void onOpen(WebSocket ws,
                                   Response response) {
                    result.message(
                        "Savienojums atvērts. Pārbaudi TV atļauju.");
                }

                @Override
                public void onMessage(WebSocket ws, String text) {

                    if (text.contains("ms.channel.unauthorized")) {
                        result.message("TV noraidīja savienojumu");
                        ws.close(1000, "Unauthorized");
                        return;
                    }

                    if (text.contains("ms.channel.connect") && !sent) {
                        sent = true;

                        if (power) {
                            String json =
                                "{\"method\":\"ms.remote.control\","
                                + "\"params\":{\"Cmd\":\"Click\","
                                + "\"DataOfCmd\":\"KEY_POWER\","
                                + "\"Option\":\"false\","
                                + "\"TypeOfRemote\":\"SendRemoteKey\"}}";

                            boolean queued = ws.send(json);
                            result.message(queued ? "Izslēgšanas komanda nosūtīta (TV izslēgšana nav apstiprināta)" : "Komandu neizdevās nosūtīt");
                        } else {
                            result.message(
                                "TV savienojums apstiprināts");
                        }

                        ws.close(1000, "Done");
                    }
                }

                @Override
                public void onFailure(WebSocket ws,
                       Throwable error,
                       Response response) {
                    result.message("Savienojuma kļūda: "
                        + error.getMessage());
                }
            });
        }
    }

    public static class SleepService extends Service {

        Handler timerHandler =
            new Handler(Looper.getMainLooper());

        Runnable tick;
        long endTime;

        @Override
        public void onCreate() {
            super.onCreate();

            NotificationChannel channel =
                new NotificationChannel(
                    CHANNEL,
                    "Samsung miega taimeris",
                    NotificationManager.IMPORTANCE_LOW);

            ((NotificationManager)
                getSystemService(NOTIFICATION_SERVICE))
                .createNotificationChannel(channel);
        }

        Notification notification(String text) {
            return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(
                    android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("Samsung TV miega taimeris")
                .setContentText(text)
                .setOngoing(true)
                .build();
        }

        @Override
        public int onStartCommand(Intent intent, int flags,
                                  int startId) {

            if (intent == null)
                return START_NOT_STICKY;

            if ("CANCEL".equals(intent.getAction())) {

                if (tick != null)
                    timerHandler.removeCallbacks(tick);

                getSharedPreferences(PREF, MODE_PRIVATE)
                    .edit().putLong("end", 0).apply();

                stopForeground(true);
                stopSelf();

                return START_NOT_STICKY;
            }

            if (tick != null)
                timerHandler.removeCallbacks(tick);

            int minutes = intent.getIntExtra("minutes", 15);

            endTime = System.currentTimeMillis()
                + minutes * 60000L;

            getSharedPreferences(PREF, MODE_PRIVATE)
                .edit().putLong("end", endTime).apply();

            startForeground(1,
                notification("Atlikušas " + minutes + " minūtes"));

            tick = new Runnable() {

                @Override
                public void run() {

                    long remaining = endTime
                        - System.currentTimeMillis();

                    if (remaining <= 0) {

                        getSharedPreferences(PREF, MODE_PRIVATE)
                            .edit().putLong("end", 0).apply();

                        String ip = getSharedPreferences(
                            PREF, MODE_PRIVATE)
                            .getString("ip", "");

                        TvRemote.connect(ip, true,
                            message -> getSharedPreferences(PREF, MODE_PRIVATE).edit().putString("last_result", message).apply());

                        stopForeground(true);
                        stopSelf();

                    } else {
                        timerHandler.postDelayed(this, 1000);
                    }
                }
            };

            timerHandler.post(tick);
            return START_NOT_STICKY;
        }

        @Override
        public android.os.IBinder onBind(Intent intent) {
            return null;
        }

        @Override
        public void onDestroy() {
            if (tick != null)
                timerHandler.removeCallbacks(tick);

            super.onDestroy();
        }
    }
}
