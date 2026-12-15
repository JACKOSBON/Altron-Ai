package com.altron.ai;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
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

public class AltronVoiceEngine {

    public static final String DEFAULT_GEMINI_VOICE = "Charon";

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
    private final Map<String, byte[]> phraseCache = new ConcurrentHashMap<>();
    private final Map<String, Runnable> fallbackCallbacks = new ConcurrentHashMap<>();

    private volatile AudioTrack currentTrack;
    private volatile long activeSpeechToken = 0L;
    private String activeVoiceLabel = "Gemini Male • Charon (Deep & Calm)";

    private TextToSpeech offlineBackupTts;
    private volatile boolean backupReady = false;

    public AltronVoiceEngine(Context context, Runnable onReadyCallback) {
        this.context = context.getApplicationContext();
        applySavedVoiceSelection();

        offlineBackupTts = new TextToSpeech(this.context, status -> {
            if (status == TextToSpeech.SUCCESS) {
                offlineBackupTts.setLanguage(new Locale("en", "IN"));
                offlineBackupTts.setPitch(0.92f);
                offlineBackupTts.setSpeechRate(1.05f);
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

    public String getSelectedVoiceInfo() {
        return activeVoiceLabel;
    }

    public List<VoiceItem> getAvailableVoices() {
        List<VoiceItem> items = new ArrayList<>();
        items.add(new VoiceItem("Charon", "Gemini Male • Charon (Deep & Calm - Default)"));
        items.add(new VoiceItem("Puck", "Gemini Male • Puck (Crisp & Friendly)"));
        items.add(new VoiceItem("Fenrir", "Gemini Male • Fenrir (Bold & Strong)"));
        items.add(new VoiceItem("Orus", "Gemini Male • Orus (Warm & Natural)"));
        return items;
    }

    public void applySavedVoiceSelection() {
        SharedPreferences prefs = context.getSharedPreferences("AltronPrefs", Context.MODE_PRIVATE);
        String saved = prefs.getString("selected_tts_voice", DEFAULT_GEMINI_VOICE);
        if (!"Charon".equals(saved) && !"Puck".equals(saved) &&
            !"Fenrir".equals(saved) && !"Orus".equals(saved)) {
            saved = DEFAULT_GEMINI_VOICE;
        }
        for (VoiceItem item : getAvailableVoices()) {
            if (item.voiceName.equals(saved)) {
                activeVoiceLabel = item.label;
                break;
            }
        }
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
        stopCurrentTrack();

        SharedPreferences prefs = context.getSharedPreferences("AltronPrefs", Context.MODE_PRIVATE);
        final String apiKey = prefs.getString("api_key", "").trim();
        String chosenVoice = prefs.getString("selected_tts_voice", DEFAULT_GEMINI_VOICE);
        if (!"Charon".equals(chosenVoice) && !"Puck".equals(chosenVoice) &&
            !"Fenrir".equals(chosenVoice) && !"Orus".equals(chosenVoice)) {
            chosenVoice = DEFAULT_GEMINI_VOICE;
        }
        final String voiceName = chosenVoice;
        final float speedRate = prefs.getFloat("voice_rate", 1.02f);

        if (apiKey.isEmpty()) {
            speakOfflineBackup(cleanText, onComplete);
            return;
        }

        audioExecutor.execute(() -> {
            if (myToken != activeSpeechToken) return;

            String cacheKey = voiceName + "::" + cleanText;
            byte[] pcmData = phraseCache.get(cacheKey);

            if (pcmData == null) {
                pcmData = fetchGeminiMaleAudio(apiKey, voiceName, cleanText);
                if (pcmData != null && pcmData.length > 0 && cleanText.length() <= 40) {
                    phraseCache.put(cacheKey, pcmData);
                }
            }

            if (myToken != activeSpeechToken) return;

            if (pcmData != null && pcmData.length > 0) {
                playRawPcm(pcmData, 24000, speedRate, myToken);
                if (onComplete != null) {
                    mainHandler.post(onComplete);
                }
            } else {
                speakOfflineBackup(cleanText, onComplete);
            }
        });
    }

    private byte[] fetchGeminiMaleAudio(String apiKey, String voiceName, String text) {
        String[] urls;
        if (apiKey.startsWith("AQ.")) {
            urls = new String[]{
                "https://aiplatform.googleapis.com/v1/publishers/google/models/gemini-2.5-flash:generateContent?key=" + apiKey,
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-preview-tts:generateContent?key=" + apiKey,
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=" + apiKey
            };
        } else {
            urls = new String[]{
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-preview-tts:generateContent?key=" + apiKey,
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=" + apiKey
            };
        }

        for (String endpoint : urls) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(endpoint);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(15000);
                conn.setDoOutput(true);

                JSONObject prebuilt = new JSONObject();
                prebuilt.put("voiceName", voiceName);

                JSONObject voiceConfig = new JSONObject();
                voiceConfig.put("prebuiltVoiceConfig", prebuilt);

                JSONObject speechConfig = new JSONObject();
                speechConfig.put("voiceConfig", voiceConfig);

                JSONArray modalities = new JSONArray();
                modalities.put("AUDIO");

                JSONObject genConfig = new JSONObject();
                genConfig.put("responseModalities", modalities);
                genConfig.put("speechConfig", speechConfig);

                JSONObject part = new JSONObject();
                part.put("text", "Speak this naturally in a clear Indian male assistant tone without adding any extra words: " + text);

                JSONObject content = new JSONObject();
                content.put("role", "user");
                content.put("parts", new JSONArray().put(part));

                JSONObject body = new JSONObject();
                body.put("contents", new JSONArray().put(content));
                body.put("generationConfig", genConfig);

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
                    JSONArray parts = json.getJSONArray("candidates")
                        .getJSONObject(0)
                        .getJSONObject("content")
                        .getJSONArray("parts");

                    for (int i = 0; i < parts.length(); i++) {
                        JSONObject p = parts.getJSONObject(i);
                        if (p.has("inlineData")) {
                            String b64 = p.getJSONObject("inlineData").optString("data", "");
                            if (!b64.isEmpty()) {
                                return Base64.decode(b64, Base64.DEFAULT);
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return null;
    }

    private void playRawPcm(byte[] rawBytes, int baseSampleRate, float speedRate, long token) {
        AudioTrack track = null;
        try {
            int offset = 0;
            if (rawBytes.length > 44 && rawBytes[0] == 'R' && rawBytes[1] == 'I' &&
                rawBytes[2] == 'F' && rawBytes[3] == 'F') {
                offset = 44;
            }
            int pcmLen = (rawBytes.length - offset) & ~1;
            if (pcmLen <= 0) return;

            int effectiveRate = Math.max(16000, Math.min(36000, Math.round(baseSampleRate * speedRate)));
            int minBuf = AudioTrack.getMinBufferSize(
                effectiveRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int bufSize = Math.max(minBuf, pcmLen);

            AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();

            AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(effectiveRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build();

            track = new AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufSize)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build();

            currentTrack = track;
            track.write(rawBytes, offset, pcmLen);
            if (token != activeSpeechToken) return;

            track.play();
            long durationMs = ((long) (pcmLen / 2) * 1000L) / effectiveRate;
            Thread.sleep(durationMs + 90L);
        } catch (Exception ignored) {
        } finally {
            if (track != null) {
                try {
                    track.stop();
                    track.release();
                } catch (Exception ignored) {}
            }
            if (currentTrack == track) {
                currentTrack = null;
            }
        }
    }

    private void stopCurrentTrack() {
        AudioTrack t = currentTrack;
        if (t != null) {
            try {
                t.stop();
                t.release();
            } catch (Exception ignored) {}
            currentTrack = null;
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
        stopCurrentTrack();
        audioExecutor.shutdownNow();
        if (offlineBackupTts != null) {
            offlineBackupTts.stop();
            offlineBackupTts.shutdown();
        }
    }
}
