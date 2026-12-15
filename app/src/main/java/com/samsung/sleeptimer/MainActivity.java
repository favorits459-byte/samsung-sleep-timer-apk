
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
        title.setText("Samsung TV miega taimeris V5");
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

        TvRemote.connect(getPrefs(), ip, power, message ->
            runOnUiThread(() -> status.setText(message)));
    }

    public static class TvRemote {

        interface Result {
            void message(String text);
        }

        // Samsung TVs use a locally issued certificate, often without an IP SAN.
        // Trust on first use, then require the same certificate for this TV IP.
        static OkHttpClient secureClient(SharedPreferences prefs, String ip) throws Exception {
            javax.net.ssl.X509TrustManager trust = new javax.net.ssl.X509TrustManager() {
                public java.security.cert.X509Certificate[] getAcceptedIssuers() {
                    return new java.security.cert.X509Certificate[0];
                }
                public void checkClientTrusted(java.security.cert.X509Certificate[] c, String a)
                    throws java.security.cert.CertificateException {
                    throw new java.security.cert.CertificateException("Client certificate unsupported");
                }
                public void checkServerTrusted(java.security.cert.X509Certificate[] c, String a)
                    throws java.security.cert.CertificateException {
                    if (c == null || c.length == 0) throw new java.security.cert.CertificateException("Missing TV certificate");
                    try {
                        String pin = android.util.Base64.encodeToString(
                            java.security.MessageDigest.getInstance("SHA-256").digest(c[0].getEncoded()),
                            android.util.Base64.NO_WRAP);
                        synchronized (TvRemote.class) {
                            String old = prefs.getString("cert_" + ip, "");
                            if (!old.isEmpty() && !old.equals(pin))
                                throw new java.security.cert.CertificateException("TV sertifikāts ir mainījies");
                            if (old.isEmpty() && !prefs.edit().putString("cert_" + ip, pin).commit())
                                throw new java.security.cert.CertificateException("Cannot save TV certificate");
                        }
                    } catch (java.security.GeneralSecurityException e) {
                        throw new java.security.cert.CertificateException(e);
                    }
                }
            };
            javax.net.ssl.SSLContext ssl = javax.net.ssl.SSLContext.getInstance("TLS");
            ssl.init(null, new javax.net.ssl.TrustManager[]{trust}, new java.security.SecureRandom());
            return CLIENT.newBuilder().sslSocketFactory(ssl.getSocketFactory(), trust)
                .hostnameVerifier((host, session) -> ip.equals(host)).build();
        }

        static void connect(SharedPreferences prefs, String ip, boolean power, Result result) {
            attempt(prefs, ip, power, result, true);
        }

        static void attempt(SharedPreferences prefs, String ip, boolean power, Result result, boolean secure) {
            String name = android.util.Base64.encodeToString(
                "Samsung Sleep Timer".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                android.util.Base64.NO_WRAP);
            String token = prefs.getString("token_" + ip, "");
            String url = (secure ? "wss://" : "ws://") + ip +
                (secure ? ":8002" : ":8001") + "/api/v2/channels/samsung.remote.control?name=" +
                android.net.Uri.encode(name) + (secure && !token.isEmpty() ? "&token=" + android.net.Uri.encode(token) : "");
            final OkHttpClient client;
            try {
                client = secure ? secureClient(prefs, ip) : CLIENT;
            } catch (Exception e) {
                result.message("TLS kļūda: " + e.getMessage());
                return;
            }
            Handler timer = new Handler(Looper.getMainLooper());
            client.newWebSocket(new Request.Builder().url(url).build(), new WebSocketListener() {
                boolean finished = false;
                boolean opened = false;
                Runnable timeout;
                synchronized void finish(WebSocket ws, String message) {
                    if (finished) return;
                    finished = true;
                    if (timeout != null) timer.removeCallbacks(timeout);
                    result.message(message);
                    ws.close(1000, "Done");
                }
                synchronized void failed(WebSocket ws, String message, boolean fallback) {
                    if (finished) return;
                    finished = true;
                    if (timeout != null) timer.removeCallbacks(timeout);
                    ws.cancel();
                    if (secure && fallback && !opened && token.isEmpty()
                        && prefs.getString("cert_" + ip, "").isEmpty()) {
                        result.message("Mēģina TV portu 8001...");
                        attempt(prefs, ip, power, result, false);
                    } else {
                        result.message("Savienojuma kļūda (" + (secure ? "8002" : "8001") + "): " + message);
                    }
                }
                @Override public synchronized void onOpen(WebSocket ws, Response response) {
                    if (finished) return;
                    opened = true;
                    result.message("Savienojums atvērts. Apstiprini atļauju TV ekrānā.");
                    timeout = () -> failed(ws, "TV neatbildēja 45 sekundēs", false);
                    timer.postDelayed(timeout, 45000);
                }
                @Override public synchronized void onMessage(WebSocket ws, String text) {
                    if (finished) return;
                    try {
                        org.json.JSONObject msg = new org.json.JSONObject(text);
                        String event = msg.optString("event");
                        if ("ms.channel.unauthorized".equals(event)) {
                            prefs.edit().remove("token_" + ip).apply();
                            finish(ws, "TV noraidīja savienojumu. Pārbaudi TV ierīču atļaujas.");
                        } else if ("ms.channel.connect".equals(event)) {
                            org.json.JSONObject data = msg.optJSONObject("data");
                            if (secure && data != null && !data.optString("token").isEmpty())
                                prefs.edit().putString("token_" + ip, data.optString("token")).apply();
                            if (power) {
                                boolean queued = ws.send("{\"method\":\"ms.remote.control\",\"params\":{\"Cmd\":\"Click\",\"DataOfCmd\":\"KEY_POWER\",\"Option\":\"false\",\"TypeOfRemote\":\"SendRemoteKey\"}}");
                                finish(ws, queued ? "Izslēgšanas komanda nosūtīta (TV izslēgšana nav apstiprināta)" : "Komandu neizdevās nosūtīt");
                            } else finish(ws, "TV savienojums apstiprināts (" + (secure ? "8002" : "8001") + ")");
                        }
                    } catch (org.json.JSONException ignored) { }
                }
                @Override public synchronized void onClosing(WebSocket ws, int code, String reason) {
                    if (!finished) finish(ws, "TV aizvēra savienojumu (" + code + "). Pārbaudi TV atļaujas.");
                    else ws.close(1000, "Done");
                }
                @Override public synchronized void onFailure(WebSocket ws, Throwable error, Response response) {
                    String message = String.valueOf(error.getMessage());
                    if (message.contains("1005")) message = "TV aizvēra savienojumu bez derīga koda (1005). Pārbaudi TV atļaujas.";
                    failed(ws, message, error instanceof java.net.ConnectException || error instanceof java.net.SocketTimeoutException);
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

                        TvRemote.connect(getSharedPreferences(PREF, MODE_PRIVATE), ip, true,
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
