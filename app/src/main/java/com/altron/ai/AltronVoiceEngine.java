package com.altron.ai;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * ElevenLabs Male Voice Engine for Altron AI.
 * Pre-configured with user's ElevenLabs API key and Male Voice ("George" - JBFqnCBsd6RMkjVDRZzb).
 */
public class AltronVoiceEngine {

    public static final String DEFAULT_PROVIDER = "elevenlabs";
    public static final String DEFAULT_VOICE_API_KEY = "sk_52b2596c4b31a5c2b241226c573ff2de6e302b1449e8e705";
    public static final String DEFAULT_VOICE_ID = "JBFqnCBsd6RMkjVDRZzb";

    public static class VoiceItem {
        public final String voiceName;
        public final String label;

        public VoiceItem(String voiceName, String label) {
            this.voiceName = voiceName;
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService audioExecutor = Executors.newSingleThreadExecutor();
    private final Map<String, byte[]> mp3Cache = new ConcurrentHashMap<>();
    private final Map<String, Runnable> fallbackCallbacks = new ConcurrentHashMap<>();

    private volatile MediaPlayer mediaPlayer;
    private volatile long activeSpeechToken = 0L;
    private String activeVoiceLabel = "ElevenLabs Male • George";

    private TextToSpeech offlineBackupTts;
    private volatile boolean backupReady = false;

    public AltronVoiceEngine(Context context, Runnable onReadyCallback) {
        this.context = context.getApplicationContext();
        applySavedVoiceSelection();

        offlineBackupTts = new TextToSpeech(this.context, status -> {
            if (status == TextToSpeech.SUCCESS) {
                offlineBackupTts.setLanguage(new Locale("en", "IN"));
                offlineBackupTts.setPitch(0.90f);
                offlineBackupTts.setSpeechRate(1.04f);
                offlineBackupTts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) {}
                    @Override public void onDone(String id) {
                        Runnable cb = fallbackCallbacks.remove(id);
                        if (cb != null) mainHandler.post(cb);
                    }
                    @Override public void onError(String id) {
                        Runnable cb = fallbackCallbacks.remove(id);
                        if (cb != null) mainHandler.post(cb);
                    }
                });
                backupReady = true;
            }
        });

        if (onReadyCallback != null) {
            mainHandler.post(onReadyCallback);
        }
    }

    private String getActiveProvider() {
        String p = AltronOtaManager.getCachedConfig(context).optString("voice_provider", "").trim().toLowerCase();
        return p.isEmpty() ? DEFAULT_PROVIDER : p;
    }

    private String getActiveVoiceApiKey() {
        SharedPreferences prefs = context.getSharedPreferences("AltronPrefs", Context.MODE_PRIVATE);
        String appBoxKey = prefs.getString("api_key", "").trim();
        if (appBoxKey.startsWith("sk_")) {
            return appBoxKey;
        }
        String otaKey = AltronOtaManager.getCachedConfig(context).optString("voice_api_key", "").trim();
        if (!otaKey.isEmpty()) {
            return otaKey;
        }
        return DEFAULT_VOICE_API_KEY.trim();
    }

    private boolean isValidSavedVoiceId(String id) {
        if (id == null) return false;
        String clean = id.trim();
        if (clean.isEmpty() || "OTA_VOICE".equals(clean) || "AUTO_BEST_MALE".equals(clean) ||
            "Charon".equals(clean) || "Puck".equals(clean) ||
            "Fenrir".equals(clean) || "Orus".equals(clean)) {
            return false;
        }
        return true;
    }

    private String getActiveVoiceId(String spinnerChoice) {
        String otaVoice = AltronOtaManager.getCachedConfig(context).optString("voice_id", "").trim();
        if (isValidSavedVoiceId(otaVoice)) return otaVoice;
        if (isValidSavedVoiceId(spinnerChoice)) return spinnerChoice.trim();
        return DEFAULT_VOICE_ID;
    }

    public String getSelectedVoiceInfo() {
        SharedPreferences prefs = context.getSharedPreferences("AltronPrefs", Context.MODE_PRIVATE);
        String spinnerChoice = prefs.getString("selected_tts_voice", "");
        String vId = getActiveVoiceId(spinnerChoice);
        if ("JBFqnCBsd6RMkjVDRZzb".equals(vId)) return "ElevenLabs Male • George";
        if ("pNInz6obpgDQGcFmaJgB".equals(vId)) return "ElevenLabs Male • Adam";
        if ("nPczCjzI2devNBz1zQrb".equals(vId)) return "ElevenLabs Male • Brian";
        String shortId = vId.length() > 12 ? vId.substring(0, 10) + "..." : vId;
        return getActiveProvider().toUpperCase() + " Male • " + shortId;
    }

    public List<VoiceItem> getAvailableVoices() {
        List<VoiceItem> items = new ArrayList<>();
        items.add(new VoiceItem("JBFqnCBsd6RMkjVDRZzb", "ElevenLabs Male • George (Deep & Warm - Default)"));
        items.add(new VoiceItem("pNInz6obpgDQGcFmaJgB", "ElevenLabs Male • Adam (Bold & Strong)"));
        items.add(new VoiceItem("nPczCjzI2devNBz1zQrb", "ElevenLabs Male • Brian (Calm Assistant)"));
        items.add(new VoiceItem("OTA_VOICE", "GitHub OTA Custom Male Voice ID"));
        return items;
    }

    public void applySavedVoiceSelection() {
        activeVoiceLabel = getSelectedVoiceInfo();
    }

    public void applySavedTtsParams() {
        applySavedVoiceSelection();
    }

    public void speakWakePhrase(String phrase, Runnable onComplete) {
        speak(phrase, onComplete);
    }

    public void speak(String text) {
        speak(text, null);
    }

    public void speak(String text, Runnable onComplete) {
        if (text == null || text.trim().isEmpty()) {
            if (onComplete != null) mainHandler.post(onComplete);
            return;
        }

        final String cleanText = text.trim();
        final long myToken = ++activeSpeechToken;
        stopPlayerSafely();

        SharedPreferences prefs = context.getSharedPreferences("AltronPrefs", Context.MODE_PRIVATE);
        String spinnerChoice = prefs.getString("selected_tts_voice", "");

        final String provider = getActiveProvider();
        final String voiceApiKey = getActiveVoiceApiKey();
        final String voiceId = getActiveVoiceId(spinnerChoice);

        if (voiceApiKey.isEmpty()) {
            speakOfflineBackup(cleanText, onComplete);
            return;
        }

        audioExecutor.execute(() -> {
            if (myToken != activeSpeechToken) return;

            String cacheKey = provider + "::" + voiceId + "::" + cleanText;
            byte[] mp3Bytes = mp3Cache.get(cacheKey);

            if (mp3Bytes == null) {
                if ("sarvam".equals(provider)) {
                    mp3Bytes = fetchSarvamAudio(voiceApiKey, voiceId, cleanText);
                } else {
                    mp3Bytes = fetchElevenLabsAudio(voiceApiKey, voiceId, cleanText);
                }
                if (mp3Bytes != null && mp3Bytes.length > 0 && cleanText.length() <= 50) {
                    mp3Cache.put(cacheKey, mp3Bytes);
                }
            }

            if (myToken != activeSpeechToken) return;

            if (mp3Bytes != null && mp3Bytes.length > 0) {
                playMp3Bytes(mp3Bytes, myToken, onComplete);
            } else {
                speakOfflineBackup(cleanText, onComplete);
            }
        });
    }

    private byte[] fetchElevenLabsAudio(String apiKey, String voiceId, String text) {
        String[] models = { "eleven_multilingual_v2", "eleven_flash_v2_5" };
        for (String modelId : models) {
            HttpURLConnection conn = null;
            try {
                String endpoint = "https://api.elevenlabs.io/v1/text-to-speech/"
                    + voiceId + "?output_format=mp3_44100_128";
                URL url = new URL(endpoint);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("xi-api-key", apiKey);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("Accept", "audio/mpeg");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(15000);
                conn.setDoOutput(true);

                JSONObject voiceSettings = new JSONObject();
                voiceSettings.put("stability", 0.50);
                voiceSettings.put("similarity_boost", 0.78);

                JSONObject body = new JSONObject();
                body.put("text", text);
                body.put("model_id", modelId);
                body.put("voice_settings", voiceSettings);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }

                int code = conn.getResponseCode();
                if (code >= 200 && code < 300) {
                    try (InputStream in = conn.getInputStream();
                         ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                        byte[] buf = new byte[4096];
                        int n;
                        while ((n = in.read(buf)) != -1) {
                            bos.write(buf, 0, n);
                        }
                        return bos.toByteArray();
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return null;
    }

    private byte[] fetchSarvamAudio(String apiKey, String speaker, String text) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://api.sarvam.ai/text-to-speech");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("api-subscription-key", apiKey);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setDoOutput(true);

            String model = speaker.contains("_") ? "bulbul:v4-flash" : "bulbul:v3";

            JSONObject body = new JSONObject();
            body.put("text", text);
            body.put("language_code", "hi-IN");
            body.put("model", model);
            body.put("speaker", speaker);
            body.put("output_audio_codec", "mp3");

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

                JSONObject json = new JSONObject(sb.toString());
                JSONArray audios = json.optJSONArray("audios");
                if (audios != null && audios.length() > 0) {
                    String b64 = audios.optString(0, "");
                    if (!b64.isEmpty()) {
                        return Base64.decode(b64, Base64.DEFAULT);
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    private void playMp3Bytes(byte[] mp3Bytes, long token, Runnable onComplete) {
        try {
            File tempFile = new File(context.getCacheDir(), "altron_voice_" + token + ".mp3");
            try (FileOutputStream fos = new FileOutputStream(tempFile)) {
                fos.write(mp3Bytes);
            }

            mainHandler.post(() -> {
                if (token != activeSpeechToken) {
                    tempFile.delete();
                    return;
                }
                stopPlayerSafely();
                try {
                    MediaPlayer mp = new MediaPlayer();
                    mp.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build());
                    mp.setDataSource(tempFile.getAbsolutePath());
                    mp.setOnCompletionListener(player -> {
                        stopPlayerSafely();
                        tempFile.delete();
                        if (onComplete != null) onComplete.run();
                    });
                    mp.setOnErrorListener((player, what, extra) -> {
                        stopPlayerSafely();
                        tempFile.delete();
                        if (onComplete != null) onComplete.run();
                        return true;
                    });
                    mediaPlayer = mp;
                    mp.prepare();
                    mp.start();
                } catch (Exception e) {
                    tempFile.delete();
                    if (onComplete != null) onComplete.run();
                }
            });
        } catch (Exception e) {
            if (onComplete != null) mainHandler.post(onComplete);
        }
    }

    private void stopPlayerSafely() {
        MediaPlayer mp = mediaPlayer;
        if (mp != null) {
            try {
                if (mp.isPlaying()) mp.stop();
                mp.release();
            } catch (Exception ignored) {}
            mediaPlayer = null;
        }
    }

    private void speakOfflineBackup(String text, Runnable onComplete) {
        if (backupReady && offlineBackupTts != null) {
            String id = "BACKUP_" + System.currentTimeMillis();
            if (onComplete != null) fallbackCallbacks.put(id, onComplete);
            offlineBackupTts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id);
        } else if (onComplete != null) {
            mainHandler.post(onComplete);
        }
    }

    public void shutdown() {
        activeSpeechToken++;
        stopPlayerSafely();
        audioExecutor.shutdownNow();
        if (offlineBackupTts != null) {
            offlineBackupTts.stop();
            offlineBackupTts.shutdown();
        }
    }
}
