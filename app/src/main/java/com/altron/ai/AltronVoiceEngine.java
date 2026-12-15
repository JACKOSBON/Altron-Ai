package com.altron.ai;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Interactive Voice Picker & Clean TTS Engine.
 * Lists all installed voices on the device (Indian English, Hindi, UK/US Male & Female)
 * so the user can choose any voice right inside the app.
 */
public class AltronVoiceEngine {

    public static final String VOICE_AUTO_MALE = "AUTO_BEST_MALE";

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
    private final Map<String, Runnable> completionCallbacks = new ConcurrentHashMap<>();

    private TextToSpeech tts;
    private volatile boolean isReady = false;
    private String activeVoiceLabel = "Auto: Best Clean Male";

    public AltronVoiceEngine(Context context, Runnable onReadyCallback) {
        this.context = context.getApplicationContext();

        tts = new TextToSpeech(this.context, status -> {
            if (status == TextToSpeech.SUCCESS) {
                applySavedVoiceSelection();
                applySavedTtsParams();
                setupListener();
                isReady = true;
                if (onReadyCallback != null) {
                    mainHandler.post(onReadyCallback);
                }
            }
        });
    }

    public String getSelectedVoiceInfo() {
        return activeVoiceLabel;
    }

    /**
     * Returns all available offline TTS voices sorted with Indian English & Hindi at top.
     */
    public List<VoiceItem> getAvailableVoices() {
        List<VoiceItem> items = new ArrayList<>();
        items.add(new VoiceItem(VOICE_AUTO_MALE, "Auto: Best Clean Male (Recommended)"));

        if (tts == null || !isReady) return items;

        try {
            Set<Voice> voices = tts.getVoices();
            if (voices == null) return items;

            List<Voice> filtered = new ArrayList<>();
            for (Voice v : voices) {
                if (v.isNetworkConnectionRequired()) continue;
                String lang = v.getLocale().getLanguage().toLowerCase();
                if ("en".equals(lang) || "hi".equals(lang)) {
                    filtered.add(v);
                }
            }

            Collections.sort(filtered, new Comparator<Voice>() {
                @Override
                public int compare(Voice a, Voice b) {
                    int pa = getPriority(a);
                    int pb = getPriority(b);
                    if (pa != pb) return Integer.compare(pa, pb);
                    return a.getName().compareToIgnoreCase(b.getName());
                }

                private int getPriority(Voice v) {
                    String loc = v.getLocale().toString().toLowerCase();
                    if (loc.contains("en_in")) return 1;
                    if (loc.contains("hi_in") || loc.startsWith("hi")) return 2;
                    if (loc.contains("en_gb")) return 3;
                    if (loc.contains("en_us")) return 4;
                    return 5;
                }
            });

            for (Voice v : filtered) {
                items.add(new VoiceItem(v.getName(), formatFriendlyLabel(v)));
            }
        } catch (Exception ignored) {}

        return items;
    }

    private String formatFriendlyLabel(Voice v) {
        String loc = v.getLocale().toString();
        String name = v.getName();
        String lower = name.toLowerCase();

        String region;
        if (loc.equalsIgnoreCase("en_IN") || loc.equalsIgnoreCase("en-IN")) {
            region = "English (India)";
        } else if (loc.toLowerCase().startsWith("hi")) {
            region = "Hindi (India)";
        } else if (loc.equalsIgnoreCase("en_GB") || loc.equalsIgnoreCase("en-GB")) {
            region = "English (UK)";
        } else if (loc.equalsIgnoreCase("en_US") || loc.equalsIgnoreCase("en-US")) {
            region = "English (US)";
        } else {
            region = v.getLocale().getDisplayName();
        }

        String genderHint = "";
        if (lower.contains("end-local") || lower.contains("ene-local") ||
            lower.contains("hid-local") || lower.contains("hie-local") ||
            lower.contains("gbd-local") || lower.contains("iom-local") ||
            lower.contains("tpd-local") || lower.contains("rjs-local") ||
            lower.contains("male")) {
            genderHint = " • Male";
        } else if (lower.contains("ena-local") || lower.contains("enb-local") ||
                   lower.contains("hia-local") || lower.contains("hib-local") ||
                   lower.contains("female")) {
            genderHint = " • Female";
        }

        String shortCode = name.replace("-local", "");
        if (shortCode.length() > 16) {
            shortCode = shortCode.substring(shortCode.length() - 12);
        }

        return region + genderHint + " (" + shortCode + ")";
    }

    public void applySavedVoiceSelection() {
        if (tts == null) return;
        try {
            SharedPreferences prefs = context.getSharedPreferences("AltronPrefs", Context.MODE_PRIVATE);
            String savedVoiceName = prefs.getString("selected_tts_voice", VOICE_AUTO_MALE);

            Set<Voice> voices = tts.getVoices();
            if (voices != null && !VOICE_AUTO_MALE.equals(savedVoiceName)) {
                for (Voice v : voices) {
                    if (v.getName().equals(savedVoiceName)) {
                        tts.setVoice(v);
                        activeVoiceLabel = formatFriendlyLabel(v);
                        return;
                    }
                }
            }

            // Default Auto Clean Male (Indian English / Hindi)
            tts.setLanguage(new Locale("en", "IN"));
            if (voices != null) {
                Voice bestMale = null;
                for (Voice v : voices) {
                    if (v.isNetworkConnectionRequired()) continue;
                    String name = v.getName().toLowerCase();
                    String loc = v.getLocale().toString().toLowerCase();
                    boolean isMale = name.contains("male")
                        || name.contains("end-local")
                        || name.contains("ene-local")
                        || name.contains("hid-local")
                        || name.contains("hie-local")
                        || name.contains("gbd-local")
                        || name.contains("iom-local")
                        || name.contains("tpd-local");

                    if (isMale && (loc.startsWith("en") || loc.startsWith("hi"))) {
                        bestMale = v;
                        if (loc.contains("en_in")) break;
                    }
                }
                if (bestMale != null) {
                    tts.setVoice(bestMale);
                    activeVoiceLabel = formatFriendlyLabel(bestMale);
                } else {
                    activeVoiceLabel = "Default System Voice";
                }
            }
        } catch (Exception ignored) {}
    }

    public void applySavedTtsParams() {
        if (tts == null) return;
        SharedPreferences prefs = context.getSharedPreferences("AltronPrefs", Context.MODE_PRIVATE);
        float pitch = prefs.getFloat("voice_pitch", 0.92f);
        float rate = prefs.getFloat("voice_rate", 1.05f);
        tts.setPitch(pitch);
        tts.setSpeechRate(rate);
    }

    public void speakWakePhrase(String phrase, Runnable onComplete) {
        speak(phrase, onComplete);
    }

    public void speak(String text) {
        speak(text, null);
    }

    public void speak(String text, Runnable onComplete) {
        if (!isReady || tts == null || text == null || text.trim().isEmpty()) {
            if (onComplete != null) mainHandler.post(onComplete);
            return;
        }

        applySavedVoiceSelection();
        applySavedTtsParams();

        String uttId = "ALTRON_" + System.currentTimeMillis();
        if (onComplete != null) {
            completionCallbacks.put(uttId, onComplete);
        }
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, uttId);
    }

    private void setupListener() {
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String utteranceId) {}

            @Override
            public void onDone(String utteranceId) {
                Runnable cb = completionCallbacks.remove(utteranceId);
                if (cb != null) mainHandler.post(cb);
            }

            @Override
            public void onError(String utteranceId) {
                Runnable cb = completionCallbacks.remove(utteranceId);
                if (cb != null) mainHandler.post(cb);
            }
        });
    }

    public void shutdown() {
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
    }
}
