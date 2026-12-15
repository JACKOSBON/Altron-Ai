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
import android.graphics.drawable.GradientDrawable;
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
    private TextView hudBubble;
    private SpeechRecognizer speechRecognizer;
    private AltronVoiceEngine voiceEngine;
    private AltronWakeWordEngine wakeWordEngine;
    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();

    private boolean isRecognizing = false;
    private boolean isCommandMode = false;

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
        int sensitivity = prefs.getInt("mic_sensitivity", 850);
        wakeWordEngine.setSensitivityThreshold(sensitivity);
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
            .setContentText("Boliye 'Hey Ultron' ya 'Hey Altron'")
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
        hudBubble.setText("A");
        hudBubble.setTextColor(Color.WHITE);
        hudBubble.setTextSize(19f);
        hudBubble.setGravity(Gravity.CENTER);
        setBubbleStyle("#8B5CF6");

        int layoutFlag = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            132, 132, layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 36;
        params.y = 340;

        hudBubble.setOnTouchListener(new View.OnTouchListener() {
            private int initialX, initialY;
            private float initialTouchX, initialTouchY;
            private long touchDownTime;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = params.x;
                        initialY = params.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        touchDownTime = System.currentTimeMillis();
                        return true;

                    case MotionEvent.ACTION_MOVE:
                        params.x = initialX + (int) (event.getRawX() - initialTouchX);
                        params.y = initialY + (int) (event.getRawY() - initialTouchY);
                        windowManager.updateViewLayout(hudBubble, params);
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
                                triggerWakeResponse("");
                            }
                        }
                        return true;
                }
                return false;
            }
        });

        windowManager.addView(hudBubble, params);
    }

    private void setBubbleStyle(String hexColor) {
        if (hudBubble == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.parseColor("#0D0D14"));
        bg.setStroke(6, Color.parseColor(hexColor));
        hudBubble.setBackground(bg);
    }

    private void triggerWakeResponse(String inlineCmd) {
        if (wakeWordEngine != null) wakeWordEngine.pause();
        stopSpeechRecognizer();

        setBubbleStyle("#06B6D4");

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
                if (inlineCmd != null && !inlineCmd.isEmpty()) {
                    executeFullCommand(inlineCmd);
                } else {
                    startSpeechRecognition(true);
                }
            });
        } else {
            startSpeechRecognition(true);
        }
    }

    private void startSpeechRecognition(boolean commandMode) {
        mainHandler.post(() -> {
            if (isRecognizing) return;
            isRecognizing = true;
            isCommandMode = commandMode;

            if (wakeWordEngine != null) wakeWordEngine.pause();
            if (commandMode) {
                setBubbleStyle("#06B6D4");
            }

            stopSpeechRecognizer();
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);

            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN");
            if (!commandMode) {
                intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
                intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L);
            } else {
                intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1600L);
            }

            speechRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {}
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float rmsdB) {}
                @Override public void onBufferReceived(byte[] buffer) {}

                @Override
                public void onEndOfSpeech() {
                    if (isCommandMode) setBubbleStyle("#F59E0B");
                }

                @Override
                public void onError(int error) {
                    isRecognizing = false;
                    setBubbleStyle("#8B5CF6");
                    resumeWakeEngineSafely();
                }

                @Override
                public void onResults(Bundle results) {
                    isRecognizing = false;
                    setBubbleStyle("#8B5CF6");
                    ArrayList<String> matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);

                    if (matches == null || matches.isEmpty()) {
                        resumeWakeEngineSafely();
                        return;
                    }

                    if (!isCommandMode) {
                        String wakeRemainder = matchWakeWord(matches);
                        if (wakeRemainder != null) {
                            triggerWakeResponse(wakeRemainder);
                        } else {
                            resumeWakeEngineSafely();
                        }
                    } else {
                        String command = matches.get(0);
                        executeFullCommand(command);
                    }
                }

                @Override public void onPartialResults(Bundle partialResults) {}
                @Override public void onEvent(int eventType, Bundle params) {}
            });

            try {
                speechRecognizer.startListening(intent);
            } catch (Exception e) {
                isRecognizing = false;
                resumeWakeEngineSafely();
            }
        });
    }

    private String matchWakeWord(ArrayList<String> hypotheses) {
        String[] wakeTokens = AltronOtaManager.getRemoteWakeTokens(this);

        for (String raw : hypotheses) {
            String lower = raw.toLowerCase().trim();
            for (String token : wakeTokens) {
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

        if (apiKey.isEmpty() && AltronOtaManager.matchRemoteCustomCommand(this, command) == null) {
            if (voiceEngine != null) {
                voiceEngine.speak("Boss, pehle Altron app me Gemini API key save karein.");
            }
            resumeWakeEngineSafely();
            return;
        }

        bgExecutor.execute(() -> {
            String jsonAction = AltronBrain.think(this, apiKey, command);
            mainHandler.post(() -> {
                AltronExecutor executor = new AltronExecutor(this, voiceEngine, apiKey, webhook);
                executor.execute(jsonAction);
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
        }, 450);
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
