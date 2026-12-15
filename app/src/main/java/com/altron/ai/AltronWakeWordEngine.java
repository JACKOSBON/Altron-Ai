package com.altron.ai;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;

public class AltronWakeWordEngine {

    public interface VoiceTriggerListener {
        void onVoiceEnergyDetected();
    }

    private final Context context;
    private final VoiceTriggerListener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private volatile boolean isRunning = false;
    private volatile boolean isPaused = false;
    private volatile int energyThreshold = 850;
    private Thread monitorThread;

    public AltronWakeWordEngine(Context context, VoiceTriggerListener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    public void setSensitivityThreshold(int threshold) {
        this.energyThreshold = threshold;
    }

    public synchronized void start() {
        if (isRunning) {
            isPaused = false;
            return;
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return;
        }

        isRunning = true;
        isPaused = false;

        monitorThread = new Thread(this::audioGateLoop, "AltronLowPowerVAD");
        monitorThread.setPriority(Thread.MIN_PRIORITY + 1);
        monitorThread.start();
    }

    public void pause() {
        isPaused = true;
    }

    public void resume() {
        isPaused = false;
    }

    public synchronized void stop() {
        isRunning = false;
        isPaused = false;
        if (monitorThread != null) {
            monitorThread.interrupt();
            monitorThread = null;
        }
    }

    private void audioGateLoop() {
        final int sampleRate = 8000;
        int minBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) minBuf = 1600;

        short[] buffer = new short[minBuf / 2];
        AudioRecord recorder = null;

        try {
            while (isRunning && !Thread.currentThread().isInterrupted()) {
                if (isPaused) {
                    if (recorder != null) {
                        releaseRecorder(recorder);
                        recorder = null;
                    }
                    Thread.sleep(250);
                    continue;
                }

                if (recorder == null) {
                    recorder = new AudioRecord(
                        MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf
                    );
                    if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                        releaseRecorder(recorder);
                        recorder = null;
                        Thread.sleep(1000);
                        continue;
                    }
                    recorder.startRecording();
                }

                int read = recorder.read(buffer, 0, buffer.length);
                if (read > 0) {
                    long sum = 0;
                    for (int i = 0; i < read; i += 2) {
                        long s = buffer[i];
                        sum += s * s;
                    }
                    double rms = Math.sqrt((double) sum / (read / 2.0));

                    if (rms > energyThreshold) {
                        releaseRecorder(recorder);
                        recorder = null;
                        isPaused = true;
                        mainHandler.post(listener::onVoiceEnergyDetected);
                    } else {
                        Thread.sleep(40);
                    }
                } else {
                    Thread.sleep(100);
                }
            }
        } catch (InterruptedException ignored) {
        } catch (Exception ignored) {
        } finally {
            releaseRecorder(recorder);
        }
    }

    private void releaseRecorder(AudioRecord recorder) {
        if (recorder != null) {
            try {
                if (recorder.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                    recorder.stop();
                }
                recorder.release();
            } catch (Exception ignored) {}
        }
    }
}
