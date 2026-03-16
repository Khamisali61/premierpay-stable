package com.topwise.premierpay.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.app.KeyguardManager;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.google.gson.Gson;
import com.topwise.manager.AppLog;
import com.topwise.premierpay.MainActivity;
import com.topwise.premierpay.R;
import com.topwise.premierpay.app.TopApplication;
import com.topwise.premierpay.trans.model.Device;
import com.topwise.premierpay.trans.model.EUIParamKeys;
import com.topwise.premierpay.utils.Utils;

import org.json.JSONObject;

import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

public class IntegrationService extends Service {
    private static final String TAG = "IntegrationService";
    private static final String CHANNEL_ID = "IntegrationServiceChannel";
    private static final String BASE_WS_URL = "ws://212.22.185.4:18425/api/erp/bridge";

    private OkHttpClient client;
    private WebSocket webSocket;
    private PowerManager.WakeLock wakeLock;
    private KeyguardManager.KeyguardLock keyguardLock;
    private Gson gson = new Gson();

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        startForeground(1, getNotification());
        client = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .pingInterval(30, TimeUnit.SECONDS)
                .build();
        initWebSocket();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel serviceChannel = new NotificationChannel(
                    CHANNEL_ID,
                    "ERP Integration Service Channel",
                    NotificationManager.IMPORTANCE_DEFAULT
            );
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(serviceChannel);
            }
        }
    }

    private Notification getNotification() {
        Intent notificationIntent = new Intent(this, MainActivity.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pendingIntent = PendingIntent.getActivity(this,
                0, notificationIntent, flags);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("ERP Integration Service")
                .setContentText("Running...")
                .setSmallIcon(R.mipmap.premier_pay_logo)
                .setContentIntent(pendingIntent)
                .build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    private void initWebSocket() {
        String sn = Device.getSn();
        if (sn == null || sn.isEmpty()) {
            AppLog.d(TAG, "Serial Number not ready for connection, retrying in 1s...");
            new android.os.Handler(getMainLooper()).postDelayed(this::initWebSocket, 1000);
            return;
        }

        String fullUrl = BASE_WS_URL + "?sn=" + sn;
        AppLog.d("ERP_Bridge", "Attempting connection to: " + fullUrl);
        Request request = new Request.Builder()
                .url(fullUrl)
                .addHeader("User-Agent", "PremierPay T6 Terminal")
                .addHeader("Host", "212.22.185.4")
                .build();

        webSocket = client.newWebSocket(request, new IntegrationWebSocketListener());
    }

    private class IntegrationWebSocketListener extends WebSocketListener {
        @Override
        public void onOpen(WebSocket webSocket, Response response) {
            AppLog.d(TAG, "WebSocket Opened");
            sendSerialNumber(webSocket);
        }

        @Override
        public void onMessage(WebSocket webSocket, String text) {
            AppLog.d(TAG, "Receiving: " + text);
            handleMessage(text);
        }

        @Override
        public void onClosing(WebSocket webSocket, int code, String reason) {
            webSocket.close(1000, null);
            AppLog.d(TAG, "Closing: " + code + " / " + reason);
        }

        @Override
        public void onFailure(WebSocket webSocket, Throwable t, @Nullable Response response) {
            String errorMessage = (t != null) ? t.getMessage() : "Unknown error";
            int responseCode = (response != null) ? response.code() : -1;
            String responseBody = "";
            try {
                if (response != null && response.body() != null) {
                    responseBody = response.body().string();
                }
            } catch (Exception e) {}
            AppLog.e("ERP_Bridge", "Connect Fail: " + errorMessage + " (Code: " + responseCode + ") Body: " + responseBody);
            // Retry connection after some time
            new android.os.Handler(getMainLooper()).postDelayed(() -> initWebSocket(), 10000); // Increased retry delay
        }
    }

    private void sendSerialNumber(WebSocket webSocket) {
        try {
            String sn = Device.getSn();
            JSONObject regJson = new JSONObject();
            regJson.put("sn", sn != null ? sn : "UNKNOWN");
            regJson.put("action", "REGISTER");
            webSocket.send(regJson.toString());
            AppLog.d(TAG, "Sent SN Registration: " + regJson.toString());
        } catch (Exception e) {
            AppLog.e(TAG, "Failed to send registration: " + e.getMessage());
        }
    }

    private void handleMessage(String text) {
        try {
            SaleCommand command = gson.fromJson(text, SaleCommand.class);
            if (command != null && "REMOTE_SALE".equals(command.getAction())) {
                wakeUpAndLaunchSale(command.getAmount(), command.getRef());
            }
        } catch (Exception e) {
            AppLog.e(TAG, "Error parsing message: " + e.getMessage());
        }
    }

    private void wakeUpAndLaunchSale(String amount, String ref) {
        AppLog.d(TAG, "wakeUpAndLaunchSale raw amount: " + amount + ", ref: " + ref);
        // Sanitize amount: convert "1.00" to "100" for the SDK
        String sanitizedAmount = Utils.Yuntof(amount);
        AppLog.d(TAG, "wakeUpAndLaunchSale sanitized amount: " + sanitizedAmount);

        // Wake Lock
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.FULL_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP | PowerManager.ON_AFTER_RELEASE, "premierpay:ERPIntegrationWakeLock");
        }
        if (!wakeLock.isHeld()) {
            wakeLock.acquire(10 * 1000L /*10 seconds*/);
        }

        // Keyguard Lock
        KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        if (keyguardLock == null) {
            keyguardLock = km.newKeyguardLock("premierpay:ERPIntegrationKeyguardLock");
        }
        keyguardLock.disableKeyguard();

        // Use PendingIntent with explicit component targeting to maintain process identity and resolve SecurityException
        TopApplication.isRemoteSale = true;
        Intent intent = new Intent();
        intent.setClassName(getPackageName(), "com.topwise.premierpay.MainActivity");
        intent.setAction("REMOTE_SALE");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra(EUIParamKeys.TRANS_AMOUNT.toString(), sanitizedAmount);
        intent.putExtra("ERP_REF", ref);

        int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pendingFlags |= PendingIntent.FLAG_IMMUTABLE;
        }

        try {
            AppLog.d(TAG, "Dispatching REMOTE_SALE via PendingIntent. Component: " + intent.getComponent());
            PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, intent, pendingFlags);
            pendingIntent.send();
        } catch (Exception e) {
            AppLog.e(TAG, "PendingIntent dispatch failed: " + e.getMessage());
            // Final Fallback
            try {
                intent.setClass(this, MainActivity.class);
                startActivity(intent);
            } catch (Exception e2) {
                AppLog.e(TAG, "startActivity fallback failed: " + e2.getMessage());
            }
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (webSocket != null) {
            webSocket.close(1000, "Service Destroyed");
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        if (keyguardLock != null) {
            keyguardLock.reenableKeyguard();
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private static class SaleCommand {
        private String action;
        private String amount;
        private String ref;

        public String getAction() {
            return action;
        }

        public String getAmount() {
            return amount;
        }

        public String getRef() {
            return ref;
        }
    }
}
