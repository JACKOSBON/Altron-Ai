package com.altron.ai;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class AltronFloatingService extends Service {

    private WindowManager windowManager;
    private WindowManager.LayoutParams bubbleParams;
    private TextView hudBubble;
    private SpeechRecognizer speechRecognizer;
    private AltronVoiceEngine voiceEngine;
    private AltronWakeWordEngine wakeWordEngine;
    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();

    private boolean isRecognizing = false;
    private boolean isCommandMode = false;
    private boolean wakeChimePlayedInSession = false;
    private int commandRetryCount = 0;

    private final BroadcastReceiver screenStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            SharedPreferences prefs = getSharedPreferences("AltronPrefs", MODE_PRIVATE);
            boolean listenScreenOff = prefs.getBoolean("listen_screen_off", false);

            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                if (!listenScreenOff && wakeWordEngine != null) {
                    wakeWordEngine.pause();
                }
            } else if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                if (wakeWordEngine != null && !isRecognizing) {
                    wakeWordEngine.resume();
                }
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        startForegroundNotification();

        bgExecutor.execute(() -> AltronExecutor.refreshAppCache(this));
        AltronOtaManager.syncFromServer(this, null);

        voiceEngine = new AltronVoiceEngine(this, null);

        setupFloatingBubble();
        setupWakeWordEngine();

        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(screenStateReceiver, filter);
        }
    }

    private void setupWakeWordEngine() {
        wakeWordEngine = new AltronWakeWordEngine(this, () -> {
            if (!isRecognizing) {
                startSpeechRecognition(false);
            }
        });

        SharedPreferences prefs = getSharedPreferences("AltronPrefs", MODE_PRIVATE);
        int savedSens = prefs.getInt("mic_sensitivity", 850);
        int siriThreshold = (savedSens == 850) ? 280 : (savedSens <= 600 ? 220 : 420);
        wakeWordEngine.setSensitivityThreshold(siriThreshold);
        wakeWordEngine.start();

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        boolean listenScreenOff = prefs.getBoolean("listen_screen_off", false);
        if (pm != null && !pm.isInteractive() && !listenScreenOff) {
            wakeWordEngine.pause();
        }
    }

    private void startForegroundNotification() {
        String channelId = "altron_hud_channel";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                channelId, "Altron AI Service", NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new Notification.Builder(this, channelId)
            .setContentTitle("Altron AI Online")
            .setContentText("Boliye 'Hey Altron' ya 'Hey Ultron'")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pi)
            .setOngoing(true)
            .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(101, notification);
        }
    }

    private void setupFloatingBubble() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);

        hudBubble = new TextView(this);
        hudBubble.setTypeface(Typeface.DEFAULT_BOLD);
        hudBubble.setGravity(Gravity.CENTER);

        int layoutFlag = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;

        bubbleParams = new WindowManager.LayoutParams(
            132, 132, layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        );
        bubbleParams.gravity = Gravity.TOP | Gravity.START;
        bubbleParams.x = 36;
        bubbleParams.y = 340;

        setHudState("IDLE", "A");

        hudBubble.setOnTouchListener(new View.OnTouchListener() {
            private int initialX, initialY;
            private float initialTouchX, initialTouchY;
            private long touchDownTime;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = bubbleParams.x;
                        initialY = bubbleParams.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        touchDownTime = System.currentTimeMillis();
                        return true;

                    case MotionEvent.ACTION_MOVE:
                        bubbleParams.x = initialX + (int) (event.getRawX() - initialTouchX);
                        bubbleParams.y = initialY + (int) (event.getRawY() - initialTouchY);
                        windowManager.updateViewLayout(hudBubble, bubbleParams);
                        return true;

                    case MotionEvent.ACTION_UP:
                        long duration = System.currentTimeMillis() - touchDownTime;
                        float dx = Math.abs(event.getRawX() - initialTouchX);
                        float dy = Math.abs(event.getRawY() - initialTouchY);
                        if (dx < 15 && dy < 15) {
                            if (duration > 650) {
                                Intent i = new Intent(AltronFloatingService.this, MainActivity.class);
                                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                startActivity(i);
                            } else {
                                commandRetryCount = 0;
                                triggerWakeResponse("");
                            }
                        }
                        return true;
                }
                return false;
            }
        });

        windowManager.addView(hudBubble, bubbleParams);
    }

    private void setHudState(String state, String labelText) {
        if (hudBubble == null) return;
        mainHandler.post(() -> {
            try {
                GradientDrawable bg = new GradientDrawable();
                if ("LISTENING".equals(state)) {
                    bg.setShape(GradientDrawable.RECTANGLE);
                    bg.setCornerRadius(66f);
                    bg.setColor(Color.parseColor("#0B132B"));
                    bg.setStroke(6, Color.parseColor("#06B6D4"));
                    hudBubble.setText(labelText != null ? labelText : "Listening...");
                    hudBubble.setTextColor(Color.parseColor("#22D3EE"));
                    hudBubble.setTextSize(13.5f);
                    hudBubble.setPadding(28, 0, 28, 0);
                    if (bubbleParams != null && windowManager != null) {
                        bubbleParams.width = WindowManager.LayoutParams.WRAP_CONTENT;
                        bubbleParams.height = 124;
                        windowManager.updateViewLayout(hudBubble, bubbleParams);
                    }
                } else if ("THINKING".equals(state)) {
                    bg.setShape(GradientDrawable.RECTANGLE);
                    bg.setCornerRadius(66f);
                    bg.setColor(Color.parseColor("#1A120B"));
                    bg.setStroke(6, Color.parseColor("#F59E0B"));
                    hudBubble.setText(labelText != null ? labelText : "Thinking...");
                    hudBubble.setTextColor(Color.parseColor("#FBBF24"));
                    hudBubble.setTextSize(13.5f);
                    hudBubble.setPadding(28, 0, 28, 0);
                    if (bubbleParams != null && windowManager != null) {
                        bubbleParams.width = WindowManager.LayoutParams.WRAP_CONTENT;
                        bubbleParams.height = 124;
                        windowManager.updateViewLayout(hudBubble, bubbleParams);
                    }
                } else {
                    bg.setShape(GradientDrawable.OVAL);
                    bg.setColor(Color.parseColor("#0D0D14"));
                    bg.setStroke(6, Color.parseColor("#8B5CF6"));
                    hudBubble.setText("A");
                    hudBubble.setTextColor(Color.WHITE);
                    hudBubble.setTextSize(19f);
                    hudBubble.setPadding(0, 0, 0, 0);
                    if (bubbleParams != null && windowManager != null) {
                        bubbleParams.width = 132;
                        bubbleParams.height = 132;
                        windowManager.updateViewLayout(hudBubble, bubbleParams);
                    }
                }
                hudBubble.setBackground(bg);
            } catch (Exception ignored) {}
        });
    }

    private void playSiriActivationChime() {
        try {
            ToneGenerator toneGen = new ToneGenerator(AudioManager.STREAM_ASSISTANT, 80);
            toneGen.startTone(ToneGenerator.TONE_PROP_BEEP2, 130);
            mainHandler.postDelayed(toneGen::release, 250);
        } catch (Exception ignored) {}
    }

    private void triggerWakeResponse(String inlineCmd) {
        if (wakeWordEngine != null) wakeWordEngine.pause();
        stopSpeechRecognizer();

        setHudState("LISTENING", "Listening...");
        playSiriActivationChime();

        if (inlineCmd != null && !inlineCmd.isEmpty()) {
            executeFullCommand(inlineCmd);
            return;
        }

        SharedPreferences prefs = getSharedPreferences("AltronPrefs", MODE_PRIVATE);
        int replyMode = prefs.getInt("wake_reply_mode", 0);
        String wakePhrase;
        if (replyMode == 1) {
            wakePhrase = "Bolo boss";
        } else if (replyMode == 2) {
            wakePhrase = "Hmm";
        } else {
            String[] remoteReplies = AltronOtaManager.getRemoteWakeReplies(this);
            wakePhrase = remoteReplies[random.nextInt(remoteReplies.length)];
        }

        if (voiceEngine != null) {
            voiceEngine.speakWakePhrase(wakePhrase, () -> {
                commandRetryCount = 0;
                startSpeechRecognition(true);
            });
        } else {
            commandRetryCount = 0;
            startSpeechRecognition(true);
        }
    }

    private void startSpeechRecognition(boolean commandMode) {
        mainHandler.post(() -> {
            if (isRecognizing) return;
            isRecognizing = true;
            isCommandMode = commandMode;
            wakeChimePlayedInSession = false;

            if (wakeWordEngine != null) wakeWordEngine.pause();
            if (commandMode) {
                setHudState("LISTENING", "Listening...");
            }

            stopSpeechRecognizer();
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);

            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN");
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "en-IN");
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);

            if (!commandMode) {
                intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L);
                intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 900L);
            } else {
                intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L);
                intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1400L);
                intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 2500L);
            }

            speechRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {
                    if (isCommandMode) {
                        setHudState("LISTENING", "Listening...");
                    }
                }

                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float rmsdB) {}
                @Override public void onBufferReceived(byte[] buffer) {}

                @Override
                public void onEndOfSpeech() {
                    if (isCommandMode) {
                        setHudState("THINKING", "Thinking...");
                    }
                }

                @Override
                public void onPartialResults(Bundle partialResults) {
                    ArrayList<String> partials = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (partials == null || partials.isEmpty()) return;

                    if (!isCommandMode) {
                        String matched = matchWakeWord(partials);
                        if (matched != null && !wakeChimePlayedInSession) {
                            wakeChimePlayedInSession = true;
                            playSiriActivationChime();
                            setHudState("LISTENING", matched.isEmpty() ? "Listening..." : matched);
                        }
                    } else {
                        String liveText = partials.get(0).trim();
                        if (!liveText.isEmpty()) {
                            String display = liveText.length() > 22 ? liveText.substring(0, 22) + "..." : liveText;
                            setHudState("LISTENING", display);
                        }
                    }
                }

                @Override
                public void onError(int error) {
                    isRecognizing = false;
                    if (isCommandMode && commandRetryCount < 1 &&
                        (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                        commandRetryCount++;
                        startSpeechRecognition(true);
                        return;
                    }
                    commandRetryCount = 0;
                    setHudState("IDLE", "A");
                    resumeWakeEngineSafely();
                }

                @Override
                public void onResults(Bundle results) {
                    isRecognizing = false;
                    ArrayList<String> matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);

                    if (matches == null || matches.isEmpty()) {
                        setHudState("IDLE", "A");
                        resumeWakeEngineSafely();
                        return;
                    }

                    if (!isCommandMode) {
                        String wakeRemainder = matchWakeWord(matches);
                        if (wakeRemainder != null) {
                            triggerWakeResponse(wakeRemainder);
                        } else {
                            setHudState("IDLE", "A");
                            resumeWakeEngineSafely();
                        }
                    } else {
                        commandRetryCount = 0;
                        String command = matches.get(0);
                        setHudState("THINKING", "Thinking...");
                        executeFullCommand(command);
                    }
                }

                @Override public void onEvent(int eventType, Bundle params) {}
            });

            try {
                speechRecognizer.startListening(intent);
            } catch (Exception e) {
                isRecognizing = false;
                setHudState("IDLE", "A");
                resumeWakeEngineSafely();
            }
        });
    }

    private String matchWakeWord(ArrayList<String> hypotheses) {
        String[] remoteTokens = AltronOtaManager.getRemoteWakeTokens(this);
        String[] fallbackPhonetics = {
            "hey altron", "hey ultron", "hay altron", "hay ultron",
            "hi altron", "hi ultron", "ok altron", "ok ultron",
            "hello altron", "hello ultron", "altron", "ultron",
            "altran", "ultran", "all tron", "electron"
        };

        for (String raw : hypotheses) {
            String lower = raw.toLowerCase().trim();
            for (String token : remoteTokens) {
                int idx = lower.indexOf(token);
                if (idx != -1) {
                    return lower.substring(idx + token.length()).trim();
                }
            }
            for (String token : fallbackPhonetics) {
                int idx = lower.indexOf(token);
                if (idx != -1) {
                    return lower.substring(idx + token.length()).trim();
                }
            }
        }
        return null;
    }

    private void executeFullCommand(String command) {
        SharedPreferences prefs = getSharedPreferences("AltronPrefs", MODE_PRIVATE);
        String apiKey = prefs.getString("api_key", "");
        String webhook = prefs.getString("webhook_url", "");

        bgExecutor.execute(() -> {
            String jsonAction = AltronBrain.think(this, apiKey, command);
            mainHandler.post(() -> {
                AltronExecutor executor = new AltronExecutor(this, voiceEngine, apiKey, webhook);
                executor.execute(jsonAction);
                setHudState("IDLE", "A");
                resumeWakeEngineSafely();
            });
        });
    }

    private void resumeWakeEngineSafely() {
        mainHandler.postDelayed(() -> {
            if (!isRecognizing && wakeWordEngine != null) {
                SharedPreferences prefs = getSharedPreferences("AltronPrefs", MODE_PRIVATE);
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                boolean listenScreenOff = prefs.getBoolean("listen_screen_off", false);
                if (pm == null || pm.isInteractive() || listenScreenOff) {
                    wakeWordEngine.resume();
                }
            }
        }, 250);
    }

    private void stopSpeechRecognizer() {
        if (speechRecognizer != null) {
            try {
                speechRecognizer.destroy();
            } catch (Exception ignored) {}
            speechRecognizer = null;
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        try {
            unregisterReceiver(screenStateReceiver);
        } catch (Exception ignored) {}
        if (wakeWordEngine != null) wakeWordEngine.stop();
        if (hudBubble != null && windowManager != null) windowManager.removeView(hudBubble);
        stopSpeechRecognizer();
        if (voiceEngine != null) voiceEngine.shutdown();
        bgExecutor.shutdownNow();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
