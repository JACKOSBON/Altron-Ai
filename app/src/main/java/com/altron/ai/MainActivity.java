package com.altron.ai;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    private EditText apiKeyInput, webhookInput, cmdInput;
    private Spinner voiceSpinner, wakeReplySpinner, sensitivitySpinner;
    private SeekBar pitchSeek, rateSeek;
    private TextView pitchValLabel, rateValLabel, statusBanner, terminalLog;
    private CheckBox screenOffCheck;
    private Button installApkBtn;
    private String pendingApkUrl = "";
    private AltronVoiceEngine voiceEngine;
    private List<AltronVoiceEngine.VoiceItem> availableVoices = new ArrayList<>();
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("AltronPrefs", MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#08080E"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(42, 52, 42, 60);

        TextView title = new TextView(this);
        title.setText("ALTRON AI // CLOUD OS");
        title.setTextColor(Color.parseColor("#A855F7"));
        title.setTextSize(22f);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("GitHub Auto-Sync Connected • Multi-Voice Picker • Low-Battery HUD");
        subtitle.setTextColor(Color.parseColor("#22D3EE"));
        subtitle.setTextSize(11.5f);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setPadding(0, 6, 0, 22);
        root.addView(subtitle);

        statusBanner = new TextView(this);
        statusBanner.setTextColor(Color.parseColor("#E5E7EB"));
        statusBanner.setTextSize(13f);
        statusBanner.setPadding(28, 22, 28, 22);
        GradientDrawable statusBg = new GradientDrawable();
        statusBg.setColor(Color.parseColor("#12121F"));
        statusBg.setCornerRadius(18f);
        statusBg.setStroke(2, Color.parseColor("#4C1D95"));
        statusBanner.setBackground(statusBg);
        root.addView(statusBanner);

        // GitHub OTA Sync Button (URL hardcoded in AltronOtaManager.java)
        Button syncOtaBtn = createStyledButton("SYNC LATEST UPDATE FROM GITHUB", "#0D9488");
        syncOtaBtn.setOnClickListener(v -> triggerManualOtaSync());
        root.addView(syncOtaBtn);

        installApkBtn = createStyledButton("DOWNLOAD & INSTALL NEW APK UPDATE", "#E11D48");
        installApkBtn.setVisibility(View.GONE);
        installApkBtn.setOnClickListener(v -> {
            if (!pendingApkUrl.isEmpty()) {
                terminalLog.setText("> Downloading APK update...");
                AltronOtaManager.downloadAndInstallApk(this, pendingApkUrl, (ok, msg, avail, url) -> {
                    terminalLog.setText("> " + msg);
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                });
            }
        });
        root.addView(installApkBtn);

        apiKeyInput = createDarkInput("1. Gemini AI Studio API Key (Required)");
        apiKeyInput.setText(prefs.getString("api_key", ""));
        root.addView(apiKeyInput);

        // Voice Picker Dropdown (Lists all available phone TTS voices)
        root.addView(createLabel("Choose Altron Voice (Select Male / Female / Hindi / English):"));
        voiceSpinner = new Spinner(this);
        voiceSpinner.setBackgroundColor(Color.parseColor("#18182B"));
        root.addView(voiceSpinner);

        Button moreVoicesBtn = createStyledButton("DOWNLOAD MORE SYSTEM VOICES (GOOGLE TTS)", "#374151");
        moreVoicesBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            }
        });
        root.addView(moreVoicesBtn);

        // Pitch Slider
        float savedPitch = prefs.getFloat("voice_pitch", 0.92f);
        pitchValLabel = createLabel(String.format("Voice Pitch: %.2fx (0.92x = Clean Male)", savedPitch));
        root.addView(pitchValLabel);

        pitchSeek = new SeekBar(this);
        pitchSeek.setMax(40); // 0.75 to 1.15
        pitchSeek.setProgress(Math.max(0, Math.min(40, Math.round((savedPitch - 0.75f) * 100))));
        pitchSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float p = 0.75f + (progress / 100f);
                pitchValLabel.setText(String.format("Voice Pitch: %.2fx (0.92x = Clean Male)", p));
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        root.addView(pitchSeek);

        // Speed Slider
        float savedRate = prefs.getFloat("voice_rate", 1.05f);
        rateValLabel = createLabel(String.format("Voice Speed: %.2fx (1.05x = Crisp & Natural)", savedRate));
        root.addView(rateValLabel);

        rateSeek = new SeekBar(this);
        rateSeek.setMax(40); // 0.80 to 1.20
        rateSeek.setProgress(Math.max(0, Math.min(40, Math.round((savedRate - 0.80f) * 100))));
        rateSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float r = 0.80f + (progress / 100f);
                rateValLabel.setText(String.format("Voice Speed: %.2fx (1.05x = Crisp & Natural)", r));
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        root.addView(rateSeek);

        Button testVoiceBtn = createStyledButton("TEST SELECTED VOICE", "#0284C7");
        testVoiceBtn.setOnClickListener(v -> {
            saveConfig(false);
            if (voiceEngine != null) {
                voiceEngine.speak("Bolo boss, main Altron hoon. Aapne jo voice select ki hai ab main usi me baat kar raha hoon.");
            }
        });
        root.addView(testVoiceBtn);

        // Wake-Word Reply Mode
        root.addView(createLabel("Wake-Word Reply (Hey Ultron / Hey Altron bolne par):"));
        wakeReplySpinner = new Spinner(this);
        String[] replyModes = {
            "Random / GitHub Replies (\"Bolo boss\" / \"Hmm\")",
            "Hamesha \"Bolo boss\"",
            "Hamesha \"Hmm\""
        };
        wakeReplySpinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, replyModes));
        wakeReplySpinner.setSelection(prefs.getInt("wake_reply_mode", 0));
        wakeReplySpinner.setBackgroundColor(Color.parseColor("#18182B"));
        root.addView(wakeReplySpinner);

        // Mic Battery Gate Sensitivity
        root.addView(createLabel("Mic Battery Gate Sensitivity:"));
        sensitivitySpinner = new Spinner(this);
        String[] sensModes = {
            "Balanced (Recommended - Low Battery)",
            "High Sensitivity (Door se sunega)",
            "Strict (Sirf paas se bolne par - Max Battery Save)"
        };
        sensitivitySpinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, sensModes));
        int savedSens = prefs.getInt("mic_sensitivity", 850);
        sensitivitySpinner.setSelection(savedSens <= 600 ? 1 : (savedSens >= 1200 ? 2 : 0));
        sensitivitySpinner.setBackgroundColor(Color.parseColor("#18182B"));
        root.addView(sensitivitySpinner);

        screenOffCheck = new CheckBox(this);
        screenOffCheck.setText("Screen Off hone par bhi 'Hey Ultron' sune (Off = ~85% Battery Save)");
        screenOffCheck.setTextColor(Color.parseColor("#D1D5DB"));
        screenOffCheck.setChecked(prefs.getBoolean("listen_screen_off", false));
        screenOffCheck.setPadding(0, 18, 0, 10);
        root.addView(screenOffCheck);

        webhookInput = createDarkInput("Optional Google Apps Script Webhook URL");
        webhookInput.setText(prefs.getString("webhook_url", ""));
        root.addView(webhookInput);

        Button saveBtn = createStyledButton("1. SAVE CONFIG & SELECTED VOICE", "#7C3AED");
        saveBtn.setOnClickListener(v -> saveConfig(true));
        root.addView(saveBtn);

        Button permBtn = createStyledButton("2. GRANT MIC, CALL & CONTACTS PERMISSIONS", "#2563EB");
        permBtn.setOnClickListener(v -> requestAllPermissions());
        root.addView(permBtn);

        Button accBtn = createStyledButton("3. ENABLE SCREEN CONTROL (ACCESSIBILITY)", "#0891B2");
        accBtn.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        root.addView(accBtn);

        Button batBtn = createStyledButton("4. ALLOW BACKGROUND RUN (NO OS KILL)", "#D97706");
        batBtn.setOnClickListener(v -> requestIgnoreBatteryOptimization());
        root.addView(batBtn);

        Button startHudBtn = createStyledButton("5. ACTIVATE ALTRON FLOATING HUD & WAKE-WORD", "#059669");
        startHudBtn.setOnClickListener(v -> startAltronService());
        root.addView(startHudBtn);

        Button stopHudBtn = createStyledButton("STOP ALTRON SERVICE (0% BATTERY)", "#4B5563");
        stopHudBtn.setOnClickListener(v -> {
            stopService(new Intent(this, AltronFloatingService.class));
            Toast.makeText(this, "Altron Service Stopped", Toast.LENGTH_SHORT).show();
        });
        root.addView(stopHudBtn);

        cmdInput = createDarkInput("Direct Test Command (e.g., ota test karo / Flashlight on karo)");
        root.addView(cmdInput);

        Button runBtn = createStyledButton("EXECUTE TEST COMMAND", "#9333EA");
        runBtn.setOnClickListener(v -> runTestCommand());
        root.addView(runBtn);

        terminalLog = new TextView(this);
        terminalLog.setText("> Altron v" + AltronOtaManager.getInstalledVersionCode(this) + " GitHub OTA Ready...");
        terminalLog.setTextColor(Color.parseColor("#22D3EE"));
        terminalLog.setTextSize(13f);
        terminalLog.setPadding(20, 22, 20, 22);
        root.addView(terminalLog);

        scroll.addView(root);
        setContentView(scroll);

        // Initialize TTS & populate voice picker dropdown once ready
        voiceEngine = new AltronVoiceEngine(this, () -> {
            populateVoiceSpinner();
            updateStatusBanner();
        });

        // Auto-sync GitHub OTA on app launch
        triggerManualOtaSync();
    }

    private void populateVoiceSpinner() {
        if (voiceEngine == null) return;
        availableVoices = voiceEngine.getAvailableVoices();
        ArrayAdapter<AltronVoiceEngine.VoiceItem> adapter = new ArrayAdapter<>(
            this, android.R.layout.simple_spinner_dropdown_item, availableVoices);
        voiceSpinner.setAdapter(adapter);

        String savedVoice = prefs.getString("selected_tts_voice", AltronVoiceEngine.VOICE_AUTO_MALE);
        for (int i = 0; i < availableVoices.size(); i++) {
            if (availableVoices.get(i).voiceName.equals(savedVoice)) {
                voiceSpinner.setSelection(i);
                break;
            }
        }

        voiceSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < availableVoices.size()) {
                    String chosen = availableVoices.get(position).voiceName;
                    prefs.edit().putString("selected_tts_voice", chosen).apply();
                    voiceEngine.applySavedVoiceSelection();
                    updateStatusBanner();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (voiceEngine != null) {
            populateVoiceSpinner();
        }
        updateStatusBanner();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (voiceEngine != null) voiceEngine.shutdown();
    }

    private void triggerManualOtaSync() {
        terminalLog.setText("> Syncing with JACKOSBON/Ultron-ai...");
        AltronOtaManager.syncFromServer(this, (success, message, apkAvail, apkUrl) -> {
            terminalLog.setText("> " + message);
            updateStatusBanner();
            if (apkAvail && !apkUrl.isEmpty()) {
                pendingApkUrl = apkUrl;
                installApkBtn.setVisibility(View.VISIBLE);
            } else {
                installApkBtn.setVisibility(View.GONE);
            }
        });
    }

    private void updateStatusBanner() {
        boolean overlayOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this);
        boolean accOk = AltronAccessibilityService.instance != null;
        int otaVer = AltronOtaManager.getCachedConfig(this).optInt("ota_config_version", 0);
        String activeModel = AltronOtaManager.getRemoteGeminiModel(this);
        String voiceInfo = voiceEngine != null ? voiceEngine.getSelectedVoiceInfo() : "Auto Clean Male";

        String status = "SYSTEM STATUS (APK v" + AltronOtaManager.getInstalledVersionCode(this) + "):\n" +
            "• Floating Overlay: " + (overlayOk ? "ACTIVE" : "PENDING") + "\n" +
            "• Screen Control (Accessibility): " + (accOk ? "CONNECTED" : "OFF (Tap Step 3)") + "\n" +
            "• GitHub OTA: " + (otaVer > 0 ? ("v" + otaVer + " (" + activeModel + ")") : "JACKOSBON/Ultron-ai") + "\n" +
            "• Active Voice: " + voiceInfo;
        statusBanner.setText(status);
    }

    private void saveConfig(boolean showToast) {
        int sensPos = sensitivitySpinner.getSelectedItemPosition();
        int threshold = sensPos == 1 ? 550 : (sensPos == 2 ? 1250 : 850);
        float pitch = 0.75f + (pitchSeek.getProgress() / 100f);
        float rate = 0.80f + (rateSeek.getProgress() / 100f);

        String selectedVoice = AltronVoiceEngine.VOICE_AUTO_MALE;
        int vPos = voiceSpinner.getSelectedItemPosition();
        if (vPos >= 0 && vPos < availableVoices.size()) {
            selectedVoice = availableVoices.get(vPos).voiceName;
        }

        prefs.edit()
            .putString("api_key", apiKeyInput.getText().toString().trim())
            .putString("webhook_url", webhookInput.getText().toString().trim())
            .putString("selected_tts_voice", selectedVoice)
            .putFloat("voice_pitch", pitch)
            .putFloat("voice_rate", rate)
            .putInt("wake_reply_mode", wakeReplySpinner.getSelectedItemPosition())
            .putInt("mic_sensitivity", threshold)
            .putBoolean("listen_screen_off", screenOffCheck.isChecked())
            .apply();

        if (voiceEngine != null) {
            voiceEngine.applySavedVoiceSelection();
            voiceEngine.applySavedTtsParams();
            updateStatusBanner();
        }

        if (showToast) {
            Toast.makeText(this, "Altron Config & Voice Saved!", Toast.LENGTH_SHORT).show();
        }
    }

    private void startAltronService() {
        saveConfig(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Intent overlayIntent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
            startActivity(overlayIntent);
            Toast.makeText(this, "Display over other apps allow karein", Toast.LENGTH_LONG).show();
            return;
        }
        Intent svc = new Intent(this, AltronFloatingService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(svc);
        } else {
            startService(svc);
        }
        Toast.makeText(this, "Altron Online! Boliye 'Hey Ultron'", Toast.LENGTH_SHORT).show();
    }

    private void requestIgnoreBatteryOptimization() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } else {
                Toast.makeText(this, "Background battery permission pehle se active hai!", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void requestAllPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestPermissions(new String[]{
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.CALL_PHONE,
                    Manifest.permission.READ_CONTACTS,
                    Manifest.permission.CAMERA,
                    Manifest.permission.POST_NOTIFICATIONS
                }, 100);
            } else {
                requestPermissions(new String[]{
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.CALL_PHONE,
                    Manifest.permission.READ_CONTACTS,
                    Manifest.permission.CAMERA
                }, 100);
            }
        }
    }

    private void runTestCommand() {
        String cmd = cmdInput.getText().toString().trim();
        String key = apiKeyInput.getText().toString().trim();
        String hook = webhookInput.getText().toString().trim();
        if (cmd.isEmpty()) {
            Toast.makeText(this, "Command daalein", Toast.LENGTH_SHORT).show();
            return;
        }

        terminalLog.setText("> Processing: " + cmd);
        new Thread(() -> {
            String json = AltronBrain.think(this, key, cmd);
            runOnUiThread(() -> {
                terminalLog.setText("> JSON: " + json);
                new AltronExecutor(this, voiceEngine, key, hook).execute(json);
            });
        }).start();
    }

    private TextView createLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#C4B5FD"));
        tv.setTextSize(13f);
        tv.setPadding(4, 18, 0, 6);
        return tv;
    }

    private EditText createDarkInput(String hint) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(Color.parseColor("#6B7280"));
        et.setTextColor(Color.WHITE);
        et.setPadding(28, 24, 28, 24);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor("#141422"));
        gd.setCornerRadius(16f);
        gd.setStroke(2, Color.parseColor("#4C1D95"));
        et.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 16, 0, 8);
        et.setLayoutParams(lp);
        return et;
    }

    private Button createStyledButton(String text, String colorHex) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setTextColor(Color.WHITE);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(colorHex));
        gd.setCornerRadius(16f);
        btn.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 12, 0, 12);
        btn.setLayoutParams(lp);
        return btn;
    }
}
