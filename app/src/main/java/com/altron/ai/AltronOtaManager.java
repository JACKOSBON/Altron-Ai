package com.altron.ai;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.webkit.WebView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Hardcoded GitHub OTA Live Update & In-App APK Self-Updater Engine.
 * Directly connected to: https://github.com/JACKOSBON/Ultron-ai/blob/main/altron_ota.json
 */
public class AltronOtaManager {

    // Raw endpoint for https://github.com/JACKOSBON/Ultron-ai/blob/main/altron_ota.json
    public static final String OTA_SERVER_URL =
        "https://raw.githubusercontent.com/JACKOSBON/Ultron-ai/main/altron_ota.json";

    public interface OtaCallback {
        void onComplete(boolean success, String message, boolean apkUpdateAvailable, String apkUrl);
    }

    public interface JsCallback {
        void onResult(String result);
    }

    private static final String PREF_NAME = "AltronPrefs";
    private static final String KEY_OTA_JSON = "cached_ota_json";

    public static int getInstalledVersionCode(Context ctx) {
        try {
            PackageInfo pInfo = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return (int) pInfo.getLongVersionCode();
            } else {
                return pInfo.versionCode;
            }
        } catch (Exception e) {
            return 7;
        }
    }

    public static void syncFromServer(Context context, OtaCallback callback) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);

        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                String fetchUrl = OTA_SERVER_URL + "?t=" + System.currentTimeMillis();
                URL url = new URL(fetchUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(12000);
                conn.setUseCaches(false);

                int code = conn.getResponseCode();
                if (code >= 200 && code < 300) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line);
                    }
                    br.close();

                    String rawJson = sb.toString().trim();
                    JSONObject obj = new JSONObject(rawJson);

                    prefs.edit().putString(KEY_OTA_JSON, obj.toString()).apply();

                    int cfgVer = obj.optInt("ota_config_version", 1);
                    int remoteApkVer = obj.optInt("app_version_code", 0);
                    String apkUrl = obj.optString("apk_download_url", "").trim();
                    int localVer = getInstalledVersionCode(context);

                    boolean hasApkUpdate = (remoteApkVer > localVer) && !apkUrl.isEmpty();
                    String msg = "GitHub OTA v" + cfgVer + " synced! " +
                        (hasApkUpdate ? ("Naya APK v" + remoteApkVer + " available hai.") : "System up-to-date hai.");

                    if (callback != null) {
                        new Handler(Looper.getMainLooper()).post(() ->
                            callback.onComplete(true, msg, hasApkUpdate, apkUrl));
                    }
                } else {
                    if (callback != null) {
                        new Handler(Looper.getMainLooper()).post(() ->
                            callback.onComplete(false, "GitHub sync error: HTTP " + code, false, ""));
                    }
                }
            } catch (Exception e) {
                if (callback != null) {
                    new Handler(Looper.getMainLooper()).post(() ->
                        callback.onComplete(false, "GitHub OTA sync fail: " + e.getMessage(), false, ""));
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    public static JSONObject getCachedConfig(Context context) {
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
            String raw = prefs.getString(KEY_OTA_JSON, "");
            if (!raw.isEmpty()) {
                return new JSONObject(raw);
            }
        } catch (Exception ignored) {}
        return new JSONObject();
    }

    public static String getRemoteGeminiModel(Context context) {
        JSONObject obj = getCachedConfig(context);
        String model = obj.optString("gemini_model", "gemini-2.5-flash").trim();
        return model.isEmpty() ? "gemini-2.5-flash" : model;
    }

    public static String getRemotePromptAddon(Context context) {
        JSONObject obj = getCachedConfig(context);
        return obj.optString("system_prompt_addon", "").trim();
    }

    public static String[] getRemoteWakeTokens(Context context) {
        JSONObject obj = getCachedConfig(context);
        JSONArray arr = obj.optJSONArray("wake_tokens");
        if (arr != null && arr.length() > 0) {
            List<String> list = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                String t = arr.optString(i, "").toLowerCase().trim();
                if (!t.isEmpty()) list.add(t);
            }
            if (!list.isEmpty()) return list.toArray(new String[0]);
        }
        return new String[]{
            "hey ultron", "hey altron", "hay ultron", "hay altron",
            "hello ultron", "hello altron", "ok ultron", "ok altron",
            "ultron", "altron", "altran", "ultran", "electron"
        };
    }

    public static String[] getRemoteWakeReplies(Context context) {
        JSONObject obj = getCachedConfig(context);
        JSONArray arr = obj.optJSONArray("wake_replies");
        if (arr != null && arr.length() > 0) {
            List<String> list = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                String r = arr.optString(i, "").trim();
                if (!r.isEmpty()) list.add(r);
            }
            if (!list.isEmpty()) return list.toArray(new String[0]);
        }
        return new String[]{"Bolo boss", "Hmm"};
    }

    public static String resolveRemoteAppAlias(Context context, String query) {
        JSONObject obj = getCachedConfig(context);
        JSONObject apps = obj.optJSONObject("custom_apps");
        if (apps == null) return null;
        String q = query.toLowerCase().trim();
        if (apps.has(q)) return apps.optString(q, null);

        Iterator<String> keys = apps.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            if (q.contains(k.toLowerCase())) {
                return apps.optString(k, null);
            }
        }
        return null;
    }

    public static String matchRemoteCustomCommand(Context context, String userCommand) {
        JSONObject obj = getCachedConfig(context);
        JSONArray cmds = obj.optJSONArray("custom_commands");
        if (cmds == null) return null;

        String lowerCmd = userCommand.toLowerCase().trim();
        for (int i = 0; i < cmds.length(); i++) {
            JSONObject item = cmds.optJSONObject(i);
            if (item == null) continue;
            String trigger = item.optString("trigger", "").toLowerCase().trim();
            if (!trigger.isEmpty() && lowerCmd.contains(trigger)) {
                try {
                    JSONObject actionJson = new JSONObject();
                    actionJson.put("action", item.optString("action", "CHAT"));
                    actionJson.put("target", item.optString("target", ""));
                    actionJson.put("payload", item.optString("payload", ""));
                    actionJson.put("code", item.optString("code", ""));
                    actionJson.put("reply", item.optString("reply", "Ji boss."));
                    return actionJson.toString();
                } catch (Exception ignored) {}
            }
        }
        return null;
    }

    public static void evaluateDynamicJs(Context context, String jsCode, JsCallback callback) {
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                WebView webView = new WebView(context.getApplicationContext());
                webView.getSettings().setJavaScriptEnabled(true);
                webView.evaluateJavascript(jsCode, value -> {
                    String clean = value != null ? value : "";
                    if (clean.startsWith(""") && clean.endsWith(""") && clean.length() >= 2) {
                        clean = clean.substring(1, clean.length() - 1);
                    }
                    webView.destroy();
                    if (callback != null) callback.onResult(clean);
                });
            } catch (Exception e) {
                if (callback != null) callback.onResult("JS error: " + e.getMessage());
            }
        });
    }

    public static void downloadAndInstallApk(Context context, String apkUrl, OtaCallback statusCallback) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!context.getPackageManager().canRequestPackageInstalls()) {
                Intent permIntent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + context.getPackageName()));
                permIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(permIntent);
                if (statusCallback != null) {
                    new Handler(Looper.getMainLooper()).post(() ->
                        statusCallback.onComplete(false, "Pehle 'Install unknown apps' allow karein, phir dobara Update dabayein.", true, apkUrl));
                }
                return;
            }
        }

        new Thread(() -> {
            HttpURLConnection conn = null;
            PackageInstaller.Session session = null;
            try {
                URL url = new URL(apkUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);

                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    throw new Exception("HTTP " + code);
                }

                PackageInstaller packageInstaller = context.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                int sessionId = packageInstaller.createSession(params);
                session = packageInstaller.openSession(sessionId);

                try (InputStream in = conn.getInputStream();
                     OutputStream out = session.openWrite("AltronOtaUpdate", 0, -1)) {
                    byte[] buffer = new byte[8192];
                    int bytesRead;
                    while ((bytesRead = in.read(buffer)) != -1) {
                        out.write(buffer, 0, bytesRead);
                    }
                    session.fsync(out);
                }

                Intent callbackIntent = new Intent(context, UpdateInstallReceiver.class);
                int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE
                    : PendingIntent.FLAG_UPDATE_CURRENT;
                PendingIntent pendingIntent = PendingIntent.getBroadcast(
                    context, sessionId, callbackIntent, flags);

                session.commit(pendingIntent.getIntentSender());

                if (statusCallback != null) {
                    new Handler(Looper.getMainLooper()).post(() ->
                        statusCallback.onComplete(true, "APK download ho gaya! Install popup confirm karein.", false, ""));
                }
            } catch (Exception e) {
                if (session != null) {
                    try { session.abandon(); } catch (Exception ignored) {}
                }
                if (statusCallback != null) {
                    new Handler(Looper.getMainLooper()).post(() ->
                        statusCallback.onComplete(false, "APK download fail: " + e.getMessage(), true, apkUrl));
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }
}
