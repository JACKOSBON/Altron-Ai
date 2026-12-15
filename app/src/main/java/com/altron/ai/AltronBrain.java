package com.altron.ai;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class AltronBrain {

    private static final String BASE_SYSTEM_PROMPT =
        "You are Altron, a smart, polite, friendly personal AI assistant for Android, loyal to Boss. " +
        "Keep 'reply' natural, crisp, and helpful in everyday Hinglish (always address the user as Boss). " +
        "Convert Boss's command into STRICT JSON ONLY (no markdown, no extra text).\n" +
        "Supported actions:\n" +
        "1. OPEN_APP -> target: app name (e.g., WhatsApp, YouTube, Instagram, Chrome, Camera, Settings, Gallery)\n" +
        "2. CALL -> target: contact name or phone number\n" +
        "3. WHATSAPP -> target: contact name or number, payload: message text\n" +
        "4. CLICK_TEXT -> target: exact button or text visible on screen to tap\n" +
        "5. TYPE_TEXT -> payload: text to type into active input box\n" +
        "6. SCROLL -> target: DOWN or UP\n" +
        "7. SYSTEM_ACTION -> target: HOME, BACK, RECENTS, NOTIFICATIONS, QUICK_SETTINGS, SCREENSHOT, LOCK, FLASHLIGHT_ON, FLASHLIGHT_OFF, VOLUME_UP, VOLUME_DOWN, MUTE, WIFI_SETTINGS, BLUETOOTH_SETTINGS\n" +
        "8. READ_SCREEN -> target: Boss's question about current screen\n" +
        "9. YOUTUBE -> target: search query to play on YouTube\n" +
        "10. GOOGLE_SEARCH -> target: search query for browser\n" +
        "11. OPEN_URL -> target: full https:// URL to open\n" +
        "12. ALARM -> target: HH:MM (24-hour format), payload: label\n" +
        "13. TIMER -> target: seconds as integer string (e.g. 300 for 5 min), payload: label\n" +
        "14. WEBHOOK -> payload: JSON or text data to send to cloud webhook\n" +
        "15. OTA_SYNC -> trigger when Boss asks to update Altron system or sync server code\n" +
        "16. CHAT -> normal helpful conversational answer in short Hinglish\n\n" +
        "Output JSON format:\n" +
        "{\"action\":\"ACTION_NAME\",\"target\":\"...\",\"payload\":\"...\",\"reply\":\"Ji boss, ho gaya.\"}";

    public static String think(Context context, String apiKey, String userCommand) {
        String remoteMatched = AltronOtaManager.matchRemoteCustomCommand(context, userCommand);
        if (remoteMatched != null) {
            return remoteMatched;
        }

        String localAction = tryLocalCommandParse(userCommand);
        if (localAction != null) {
            return localAction;
        }

        String addon = AltronOtaManager.getRemotePromptAddon(context);
        String fullPrompt = addon.isEmpty()
            ? BASE_SYSTEM_PROMPT
            : BASE_SYSTEM_PROMPT + "\n\nExtra Server Instructions:\n" + addon;

        String model = AltronOtaManager.getRemoteGeminiModel(context);
        String cleanKey = apiKey == null ? "" : apiKey.trim();

        if (!cleanKey.isEmpty() && !cleanKey.startsWith("sk_")) {
            String geminiResult = callGeminiWithFallback(context, model, cleanKey, fullPrompt, userCommand, true);
            if (geminiResult != null) {
                return geminiResult;
            }
        }

        return callFreeFallbackBrain(fullPrompt, userCommand, true);
    }

    public static String answerFromScreen(Context context, String apiKey, String question, String screenText) {
        String prompt = "You are Altron, a helpful personal AI assistant. Answer Boss's question in 1-2 short, clear Hinglish sentences based ONLY on this Android screen text:\n" + screenText;
        String model = AltronOtaManager.getRemoteGeminiModel(context);
        String cleanKey = apiKey == null ? "" : apiKey.trim();

        if (!cleanKey.isEmpty() && !cleanKey.startsWith("sk_")) {
            String geminiResult = callGeminiWithFallback(context, model, cleanKey, prompt, question, false);
            if (geminiResult != null) {
                return geminiResult;
            }
        }
        return callFreeFallbackBrain(prompt, question, false);
    }

    private static String tryLocalCommandParse(String rawCmd) {
        if (rawCmd == null) return null;
        String cmd = rawCmd.trim();
        String lower = cmd.toLowerCase();

        try {
            if (lower.contains("flashlight") || lower.contains("torch") || lower.contains("flash light")) {
                if (lower.contains("off") || lower.contains("band")) {
                    return buildJson("SYSTEM_ACTION", "FLASHLIGHT_OFF", "", "Ji boss, flashlight band kar di hai.");
                }
                return buildJson("SYSTEM_ACTION", "FLASHLIGHT_ON", "", "Ji boss, flashlight on kar di hai.");
            }

            if (lower.contains("volume up") || lower.contains("awaz badha") || lower.contains("sound badha")) {
                return buildJson("SYSTEM_ACTION", "VOLUME_UP", "", "Ji boss, volume badha diya hai.");
            }
            if (lower.contains("volume down") || lower.contains("awaz kam") || lower.contains("sound kam")) {
                return buildJson("SYSTEM_ACTION", "VOLUME_DOWN", "", "Ji boss, volume kam kar diya hai.");
            }
            if (lower.equals("mute") || lower.contains("phone mute") || lower.contains("silent karo")) {
                return buildJson("SYSTEM_ACTION", "MUTE", "", "Ji boss, phone mute kar diya hai.");
            }

            if (lower.equals("go home") || lower.equals("home screen") || lower.equals("home jao")) {
                return buildJson("SYSTEM_ACTION", "HOME", "", "Ji boss, home screen par aa gaye.");
            }
            if (lower.equals("go back") || lower.equals("back karo") || lower.equals("peeche jao")) {
                return buildJson("SYSTEM_ACTION", "BACK", "", "Ji boss.");
            }
            if (lower.contains("screenshot")) {
                return buildJson("SYSTEM_ACTION", "SCREENSHOT", "", "Ji boss, screenshot le raha hoon.");
            }
            if (lower.contains("wifi") || lower.contains("wi-fi")) {
                return buildJson("SYSTEM_ACTION", "WIFI_SETTINGS", "", "Ji boss, Wi-Fi settings khol raha hoon.");
            }
            if (lower.contains("bluetooth")) {
                return buildJson("SYSTEM_ACTION", "BLUETOOTH_SETTINGS", "", "Ji boss, Bluetooth settings khol raha hoon.");
            }
            if (lower.contains("scroll down") || lower.contains("neeche scroll")) {
                return buildJson("SCROLL", "DOWN", "", "Ji boss, neeche scroll kar raha hoon.");
            }
            if (lower.contains("scroll up") || lower.contains("upar scroll")) {
                return buildJson("SCROLL", "UP", "", "Ji boss, upar scroll kar raha hoon.");
            }
            if (lower.contains("update altron") || lower.contains("ota sync") || lower.contains("system update")) {
                return buildJson("OTA_SYNC", "", "", "Ji boss, update check kar raha hoon.");
            }

            if (lower.startsWith("play ") && lower.contains("youtube")) {
                String q = cmd.replaceAll("(?i)^play\\s+", "").replaceAll("(?i)\\s+on\\s+youtube.*$", "").trim();
                if (!q.isEmpty()) {
                    return buildJson("YOUTUBE", q, "", "Ji boss, YouTube par " + q + " chala raha hoon.");
                }
            }
            if (lower.startsWith("youtube par ") || lower.startsWith("youtube pe ")) {
                String q = cmd.replaceAll("(?i)^youtube\\s+(par|pe)\\s+", "").replaceAll("(?i)\\s+(chalao|search karo|lagao)$", "").trim();
                if (!q.isEmpty()) {
                    return buildJson("YOUTUBE", q, "", "Ji boss, YouTube par " + q + " search kar raha hoon.");
                }
            }

            if (lower.startsWith("google par ") || lower.startsWith("google pe ") || lower.startsWith("search ")) {
                String q = cmd.replaceAll("(?i)^(google\\s+(par|pe)|search)\\s+", "").replaceAll("(?i)\\s+(karo|search karo)$", "").trim();
                if (!q.isEmpty()) {
                    return buildJson("GOOGLE_SEARCH", q, "", "Ji boss, Google par " + q + " search kar raha hoon.");
                }
            }

            if (lower.startsWith("open ") || lower.startsWith("launch ")) {
                String app = cmd.replaceAll("(?i)^(open|launch)\\s+", "").replaceAll("(?i)\\s+app$", "").trim();
                if (!app.isEmpty() && !app.contains("http") && app.split("\\s+").length <= 3) {
                    return buildJson("OPEN_APP", app, "", "Ji boss, " + app + " khol raha hoon.");
                }
            }
            Matcher kholoMatcher = Pattern.compile("(?i)^(.+?)\\s+(kholo|open karo|chalu karo)$").matcher(cmd);
            if (kholoMatcher.find()) {
                String app = kholoMatcher.group(1).trim();
                if (!app.isEmpty() && app.split("\\s+").length <= 3) {
                    return buildJson("OPEN_APP", app, "", "Ji boss, " + app + " khol raha hoon.");
                }
            }

            if (lower.startsWith("call ")) {
                String target = cmd.substring(5).trim();
                if (!target.isEmpty() && target.split("\\s+").length <= 3) {
                    return buildJson("CALL", target, "", "Ji boss, " + target + " ko call laga raha hoon.");
                }
            }
            Matcher callHinglish = Pattern.compile("(?i)^(.+?)\\s+ko\\s+call\\s+(karo|lagao)$").matcher(cmd);
            if (callHinglish.find()) {
                String target = callHinglish.group(1).trim();
                if (!target.isEmpty() && target.split("\\s+").length <= 3) {
                    return buildJson("CALL", target, "", "Ji boss, " + target + " ko call laga raha hoon.");
                }
            }
        } catch (Exception ignored) {}

        return null;
    }

    private static String buildJson(String action, String target, String payload, String reply) throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("action", action);
        obj.put("target", target);
        obj.put("payload", payload);
        obj.put("reply", reply);
        return obj.toString();
    }

    private static String sanitizeModelName(String rawModel) {
        String m = rawModel == null ? "" : rawModel.trim();
        if (m.startsWith("models/")) {
            m = m.substring("models/".length());
        }
        return m.isEmpty() ? "gemini-2.5-flash" : m;
    }

    private static String[] buildCandidateEndpoints(Context context, String model, String cleanKey) {
        if (context != null) {
            String customTpl = AltronOtaManager.getCachedConfig(context)
                .optString("api_endpoint_template", "").trim();
            if (!customTpl.isEmpty() && customTpl.contains("{model}") && customTpl.contains("{key}")) {
                return new String[]{ customTpl.replace("{model}", model).replace("{key}", cleanKey) };
            }
        }

        String vertexUrl = "https://aiplatform.googleapis.com/v1/publishers/google/models/"
            + model + ":generateContent?key=" + cleanKey;
        String studioUrl = "https://generativelanguage.googleapis.com/v1beta/models/"
            + model + ":generateContent?key=" + cleanKey;

        if (cleanKey.startsWith("AQ.")) {
            return new String[]{ vertexUrl, studioUrl };
        }
        return new String[]{ studioUrl, vertexUrl };
    }

    private static String callGeminiWithFallback(Context context, String primaryModel, String cleanKey, String systemInstruction, String userText, boolean jsonMode) {
        Set<String> models = new LinkedHashSet<>();
        models.add(sanitizeModelName(primaryModel));
        models.add("gemini-2.5-flash");
        models.add("gemini-2.5-flash-lite");
        models.add("gemini-2.0-flash");

        for (String model : models) {
            String[] endpoints = buildCandidateEndpoints(context, model, cleanKey);
            for (String endpoint : endpoints) {
                HttpURLConnection conn = null;
                try {
                    URL url = new URL(endpoint);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("POST");
                    conn.setRequestProperty("Content-Type", "application/json");
                    conn.setRequestProperty("x-goog-api-key", cleanKey);
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(12000);
                    conn.setDoOutput(true);

                    JSONObject sysPart = new JSONObject().put("text", systemInstruction);
                    JSONObject sysObj = new JSONObject().put("parts", new JSONArray().put(sysPart));

                    JSONObject userPart = new JSONObject().put("text", userText);
                    JSONObject userContent = new JSONObject().put("role", "user").put("parts", new JSONArray().put(userPart));

                    JSONObject genConfig = new JSONObject();
                    genConfig.put("temperature", 0.3);
                    genConfig.put("maxOutputTokens", 256);
                    if (jsonMode) {
                        genConfig.put("responseMimeType", "application/json");
                    }

                    JSONObject body = new JSONObject();
                    body.put("systemInstruction", sysObj);
                    body.put("contents", new JSONArray().put(userContent));
                    body.put("generationConfig", genConfig);

                    try (OutputStream os = conn.getOutputStream()) {
                        os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                    }

                    int code = conn.getResponseCode();
                    if (code >= 200 && code < 300) {
                        BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
                        StringBuilder response = new StringBuilder();
                        String line;
                        while ((line = br.readLine()) != null) {
                            response.append(line);
                        }
                        br.close();

                        JSONObject json = new JSONObject(response.toString());
                        String rawText = json.getJSONArray("candidates")
                            .getJSONObject(0)
                            .getJSONObject("content")
                            .getJSONArray("parts")
                            .getJSONObject(0)
                            .getString("text");
                        return rawText.replace("```json", "").replace("```", "").trim();
                    }
                } catch (Exception ignored) {
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
        }
        return null;
    }

    private static String callFreeFallbackBrain(String systemInstruction, String userText, boolean jsonMode) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://text.pollinations.ai/openai");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setDoOutput(true);

            JSONArray messages = new JSONArray();
            messages.put(new JSONObject().put("role", "system").put("content", systemInstruction));
            messages.put(new JSONObject().put("role", "user").put("content", userText));

            JSONObject body = new JSONObject();
            body.put("model", "openai");
            body.put("messages", messages);
            if (jsonMode) {
                body.put("response_format", new JSONObject().put("type", "json_object"));
            }

            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }

            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line);
                }
                br.close();

                JSONObject resJson = new JSONObject(sb.toString());
                String content = resJson.getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content")
                    .replace("```json", "")
                    .replace("```", "")
                    .trim();
                return content;
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }

        return jsonMode
            ? "{\"action\":\"CHAT\",\"reply\":\"Ji boss, internet connection thoda slow hai, ek baar phir boliye.\"}"
            : "Ji boss, internet connection check kijiye.";
    }
}
