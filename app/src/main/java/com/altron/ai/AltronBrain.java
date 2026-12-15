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

        String addon = AltronOtaManager.getRemotePromptAddon(context);
        String fullPrompt = addon.isEmpty()
            ? BASE_SYSTEM_PROMPT
            : BASE_SYSTEM_PROMPT + "\n\nExtra Server Instructions:\n" + addon;

        String model = AltronOtaManager.getRemoteGeminiModel(context);
        return callGemini(model, apiKey, fullPrompt, userCommand, true);
    }

    public static String answerFromScreen(Context context, String apiKey, String question, String screenText) {
        String prompt = "You are Altron, a helpful personal AI assistant. Answer Boss's question in 1-2 short, clear Hinglish sentences based ONLY on this Android screen text:\n" + screenText;
        String model = AltronOtaManager.getRemoteGeminiModel(context);
        return callGemini(model, apiKey, prompt, question, false);
    }

    private static String callGemini(String modelName, String apiKey, String systemInstruction, String userText, boolean jsonMode) {
        HttpURLConnection conn = null;
        try {
            String endpoint = "https://generativelanguage.googleapis.com/v1beta/models/" + modelName + ":generateContent?key=" + apiKey.trim();
            URL url = new URL(endpoint);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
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
            body.put("system_instruction", sysObj);
            body.put("contents", new JSONArray().put(userContent));
            body.put("generationConfig", genConfig);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }

            int code = conn.getResponseCode();
            BufferedReader br = new BufferedReader(new InputStreamReader(
                code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream(), StandardCharsets.UTF_8));

            StringBuilder response = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                response.append(line);
            }
            br.close();

            if (code >= 200 && code < 300) {
                JSONObject json = new JSONObject(response.toString());
                String rawText = json.getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text");
                return rawText.replace("```json", "").replace("```", "").trim();
            } else {
                return jsonMode
                    ? "{\"action\":\"CHAT\",\"reply\":\"Boss, API error code " + code + " aaya hai.\"}"
                    : "Boss, API error code " + code + " aaya hai.";
            }
        } catch (Exception e) {
            return jsonMode
                ? "{\"action\":\"CHAT\",\"reply\":\"Boss, internet connection check kijiye.\"}"
                : "Boss, internet connection check kijiye.";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
