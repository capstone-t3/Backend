package com.example.capstone.recorder.wear;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.*;
import android.os.SystemClock;
import com.example.capstone.recorder.core.PcmRingBuffer;
import java.util.function.Consumer;

final class AudioEngine {
    static final int RATE = 16000;
    final PcmRingBuffer buffer = new PcmRingBuffer(RATE, 300);
    private final AudioRecord recorder;
    private final Consumer<String> error;
    private Thread thread;
    private volatile boolean recording;
    volatile String timestampSource = "READ_COMPLETION_ESTIMATE";

    @SuppressLint("MissingPermission") // Started only after WatchActivity runtime permission checks.
    AudioEngine(Context context, Consumer<String> error) {
        this.error = error;
        AudioManager manager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        boolean unprocessed = "true".equals(manager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED));
        int minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minimum <= 0) throw new IllegalStateException("MICROPHONE_UNAVAILABLE");
        recorder = new AudioRecord.Builder().setAudioSource(unprocessed ? MediaRecorder.AudioSource.UNPROCESSED : MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(Math.max(minimum, RATE * 2)).setPrivacySensitive(true).build();
        if (recorder.getState() != AudioRecord.STATE_INITIALIZED) { recorder.release(); throw new IllegalStateException("MICROPHONE_UNAVAILABLE"); }
    }
    void start() {
        recorder.startRecording();
        if (recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException("MICROPHONE_START_FAILED");
        recording = true;
        thread = new Thread(this::read, "watch-pcm-recorder"); thread.start();
    }
    private void read() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
        short[] block = new short[1600];
        long framesRead = 0;
        try {
            while (recording) {
                int count = recorder.read(block, 0, block.length, AudioRecord.READ_BLOCKING);
                if (!recording) break;
                if (count <= 0) throw new IllegalStateException("MICROPHONE_READ_FAILED");
                AudioRecordingConfiguration configuration = recorder.getActiveRecordingConfiguration();
                if (configuration != null && configuration.isClientSilenced()) throw new IllegalStateException("MICROPHONE_SILENCED");
                AudioTimestamp timestamp = new AudioTimestamp();
                long first;
                if (recorder.getTimestamp(timestamp, AudioTimestamp.TIMEBASE_BOOTTIME) == AudioRecord.SUCCESS) {
                    first = timestamp.nanoTime + (framesRead - timestamp.framePosition) * 1_000_000_000L / RATE;
                    timestampSource = "HARDWARE_BOOTTIME";
                } else {
                    first = SystemClock.elapsedRealtimeNanos() - count * 1_000_000_000L / RATE;
                    timestampSource = "READ_COMPLETION_ESTIMATE";
                }
                buffer.append(Math.max(0, first), block, count);
                framesRead += count;
            }
        } catch (RuntimeException failure) {
            if (recording) error.accept(failure instanceof SecurityException ? "MICROPHONE_PERMISSION_LOST" : "MICROPHONE_INTERRUPTED");
        } finally { recording = false; }
    }
    boolean isRecording() { return recording && thread != null && thread.isAlive(); }
    void stop() {
        recording = false;
        try { recorder.stop(); } catch (IllegalStateException ignored) { }
        if (thread != null && thread != Thread.currentThread()) {
            try { thread.join(2000); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }
        recorder.release(); buffer.clear();
    }
}
