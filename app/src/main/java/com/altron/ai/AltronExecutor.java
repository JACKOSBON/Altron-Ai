package com.altron.ai;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.provider.AlarmClock;
import android.provider.ContactsContract;
import android.provider.Settings;
import org.json.JSONObject;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class AltronExecutor {

    private final Context context;
    private final AltronVoiceEngine voiceEngine;
    private final String apiKey;
    private final String webhookUrl;

    private static final Map<String, String> appPackageCache = new HashMap<>();

    public AltronExecutor(Context context, AltronVoiceEngine voiceEngine, String apiKey, String webhookUrl) {
        this.context = context.getApplicationContext();
        this.voiceEngine = voiceEngine;
        this.apiKey = apiKey;
        this.webhookUrl = webhookUrl;
    }

    public static void refreshAppCache(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        List<ApplicationInfo> apps = pm.getInstalledApplications(PackageManager.GET_META_DATA);
        synchronized (appPackageCache) {
            appPackageCache.clear();
            for (ApplicationInfo app : apps) {
                if (pm.getLaunchIntentForPackage(app.packageName) != null) {
                    String label = pm.getApplicationLabel(app).toString().toLowerCase().trim();
                    appPackageCache.put(label, app.packageName);
                }
            }
        }
    }

    public String execute(String jsonStr) {
        try {
            JSONObject obj = new JSONObject(jsonStr);
            String action = obj.optString("action", "CHAT");
            String target = obj.optString("target", "");
            String payload = obj.optString("payload", "");
            String code = obj.optString("code", "");
            String reply = obj.optString("reply", "Ji boss, ho gaya.");

            if (!"READ_SCREEN".equals(action) && !"JS_EVAL".equals(action) && !"OTA_SYNC".equals(action)) {
                speak(reply);
            }

            switch (action) {
                case "OPEN_APP":
                    if (!launchAppByName(target)) {
                        speak("Boss, " + target + " app phone me nahi mila.");
                    }
                    break;

                case "OPEN_URL":
                    if (!target.isEmpty()) {
                        String u = target.startsWith("http") ? target : "https://" + target;
                        Intent urlIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(u));
                        urlIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        context.startActivity(urlIntent);
                    }
                    break;

                case "JS_EVAL":
                    if (!reply.isEmpty()) speak(reply);
                    AltronOtaManager.evaluateDynamicJs(context, code, result -> {
                        if (result != null && !result.isEmpty() && !"null".equals(result)) {
                            speak(result);
                        }
                    });
                    break;

                case "OTA_SYNC":
                    speak("Boss, GitHub server se latest update check kar raha hoon.");
                    AltronOtaManager.syncFromServer(context, (success, message, apkAvail, apkUrl) -> {
                        speak(message);
                        if (apkAvail && !apkUrl.isEmpty()) {
                            AltronOtaManager.downloadAndInstallApk(context, apkUrl, null);
                        }
                    });
                    break;

                case "CALL":
                    String callNum = resolvePhoneNumber(target);
                    if (!callNum.isEmpty()) {
                        Intent callIntent = new Intent(Intent.ACTION_CALL, Uri.parse("tel:" + callNum));
                        callIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        context.startActivity(callIntent);
                    } else {
                        speak("Boss, " + target + " ka number contacts me nahi mila.");
                    }
                    break;

                case "WHATSAPP":
                    String waNum = formatWhatsAppNumber(resolvePhoneNumber(target));
                    if (!waNum.isEmpty()) {
                        AltronAccessibilityService.pendingWhatsAppSend = true;
                        String url = "https://api.whatsapp.com/send?phone=" + waNum + "&text=" + URLEncoder.encode(payload, "UTF-8");
                        Intent waIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                        waIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        context.startActivity(waIntent);
                    } else {
                        speak("Boss, " + target + " ka WhatsApp number nahi mila.");
                    }
                    break;

                case "CLICK_TEXT":
                    if (AltronAccessibilityService.instance != null) {
                        boolean clicked = AltronAccessibilityService.instance.clickByText(target);
                        if (!clicked) speak("Boss, " + target + " screen par nahi dikha.");
                    } else {
                        speak("Boss, pehle Accessibility service on kijiye.");
                    }
                    break;

                case "TYPE_TEXT":
                    if (AltronAccessibilityService.instance != null) {
                        AltronAccessibilityService.instance.typeTextInFocused(payload);
                    }
                    break;

                case "SCROLL":
                    if (AltronAccessibilityService.instance != null) {
                        AltronAccessibilityService.instance.scrollScreen(!"UP".equalsIgnoreCase(target));
                    }
                    break;

                case "SYSTEM_ACTION":
                    handleSystemAction(target);
                    break;

                case "READ_SCREEN":
                    if (AltronAccessibilityService.instance != null) {
                        String screenData = AltronAccessibilityService.instance.dumpScreenText();
                        String answer = AltronBrain.answerFromScreen(context, apiKey, target, screenData);
                        speak(answer);
                        return answer;
                    } else {
                        speak("Boss, screen padhne ke liye Accessibility on karein.");
                    }
                    break;

                case "YOUTUBE":
                    Intent yt = new Intent(Intent.ACTION_SEARCH);
                    yt.setPackage("com.google.android.youtube");
                    yt.putExtra("query", target);
                    yt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(yt);
                    break;

                case "GOOGLE_SEARCH":
                    String searchUrl = "https://www.google.com/search?q=" + URLEncoder.encode(target, "UTF-8");
                    Intent browser = new Intent(Intent.ACTION_VIEW, Uri.parse(searchUrl));
                    browser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(browser);
                    break;

                case "ALARM":
                    String[] parts = target.split(":");
                    if (parts.length == 2) {
                        Intent alarm = new Intent(AlarmClock.ACTION_SET_ALARM);
                        alarm.putExtra(AlarmClock.EXTRA_HOUR, Integer.parseInt(parts[0].trim()));
                        alarm.putExtra(AlarmClock.EXTRA_MINUTES, Integer.parseInt(parts[1].trim()));
                        alarm.putExtra(AlarmClock.EXTRA_MESSAGE, payload.isEmpty() ? "Altron Alarm" : payload);
                        alarm.putExtra(AlarmClock.EXTRA_SKIP_UI, true);
                        alarm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        context.startActivity(alarm);
                    }
                    break;

                case "TIMER":
                    int secs = Integer.parseInt(target.replaceAll("[^0-9]", ""));
                    Intent timer = new Intent(AlarmClock.ACTION_SET_TIMER);
                    timer.putExtra(AlarmClock.EXTRA_LENGTH, secs);
                    timer.putExtra(AlarmClock.EXTRA_MESSAGE, payload.isEmpty() ? "Altron Timer" : payload);
                    timer.putExtra(AlarmClock.EXTRA_SKIP_UI, true);
                    timer.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(timer);
                    break;

                case "WEBHOOK":
                    sendWebhook(payload);
                    break;
            }
            return reply;
        } catch (Exception e) {
            speak("Boss, command execute nahi ho payi.");
            return "Error: " + e.getMessage();
        }
    }

    private boolean launchAppByName(String appName) {
        PackageManager pm = context.getPackageManager();

        String remotePkg = AltronOtaManager.resolveRemoteAppAlias(context, appName);
        if (remotePkg != null && !remotePkg.isEmpty()) {
            Intent launch = pm.getLaunchIntentForPackage(remotePkg);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(launch);
                return true;
            }
        }

        if (appPackageCache.isEmpty()) {
            refreshAppCache(context);
        }
        String query = appName.toLowerCase().trim();
        String matchedPkg = null;

        synchronized (appPackageCache) {
            if (appPackageCache.containsKey(query)) {
                matchedPkg = appPackageCache.get(query);
            } else {
                for (Map.Entry<String, String> entry : appPackageCache.entrySet()) {
                    if (entry.getKey().contains(query)) {
                        matchedPkg = entry.getValue();
                        break;
                    }
                }
            }
        }

        if (matchedPkg != null) {
            Intent launch = pm.getLaunchIntentForPackage(matchedPkg);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(launch);
                return true;
            }
        }
        return false;
    }

    private String resolvePhoneNumber(String input) {
        String clean = input.replaceAll("[^0-9+]", "");
        if (clean.length() >= 10) return clean;

        Cursor cursor = null;
        try {
            cursor = context.getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone.NUMBER},
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
                new String[]{"%" + input.trim() + "%"},
                null
            );
            if (cursor != null && cursor.moveToFirst()) {
                return cursor.getString(0).replaceAll("[^0-9+]", "");
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
        return "";
    }

    private String formatWhatsAppNumber(String num) {
        String digits = num.replaceAll("[^0-9]", "");
        if (digits.length() == 10) return "91" + digits;
        return digits;
    }

    private void handleSystemAction(String cmd) {
        AltronAccessibilityService acc = AltronAccessibilityService.instance;
        AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);

        switch (cmd.toUpperCase()) {
            case "HOME":
                if (acc != null) acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
                break;
            case "BACK":
                if (acc != null) acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
                break;
            case "RECENTS":
                if (acc != null) acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS);
                break;
            case "NOTIFICATIONS":
                if (acc != null) acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS);
                break;
            case "QUICK_SETTINGS":
                if (acc != null) acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS);
                break;
            case "SCREENSHOT":
                if (acc != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT);
                }
                break;
            case "LOCK":
                if (acc != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN);
                }
                break;
            case "FLASHLIGHT_ON":
                toggleFlashlight(true);
                break;
            case "FLASHLIGHT_OFF":
                toggleFlashlight(false);
                break;
            case "VOLUME_UP":
                if (audio != null) audio.adjustVolume(AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
                break;
            case "VOLUME_DOWN":
                if (audio != null) audio.adjustVolume(AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
                break;
            case "MUTE":
                if (audio != null) audio.adjustVolume(AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI);
                break;
            case "WIFI_SETTINGS":
                Intent wifi = new Intent(Settings.ACTION_WIFI_SETTINGS);
                wifi.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(wifi);
                break;
            case "BLUETOOTH_SETTINGS":
                Intent bt = new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);
                bt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(bt);
                break;
        }
    }

    private void toggleFlashlight(boolean state) {
        try {
            CameraManager cm = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
            String cameraId = cm.getCameraIdList()[0];
            cm.setTorchMode(cameraId, state);
        } catch (Exception ignored) {}
    }

    private void sendWebhook(String data) {
        if (webhookUrl == null || webhookUrl.isEmpty()) return;
        HttpURLConnection conn = null;
        try {
            URL url = new URL(webhookUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setConnectTimeout(8000);
            conn.setDoOutput(true);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(data.getBytes(StandardCharsets.UTF_8));
            }
            conn.getResponseCode();
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public void speak(String text) {
        if (voiceEngine != null && text != null && !text.isEmpty()) {
            voiceEngine.speak(text);
        }
    }
}
