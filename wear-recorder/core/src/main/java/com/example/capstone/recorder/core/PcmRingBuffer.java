package com.example.capstone.recorder.core;

/** PCM16 mono rolling window. Missing samples are never replaced with invented silence. */
public final class PcmRingBuffer {
    private final short[] data;
    private final int sampleRate;
    private int head;
    private int size;
    private long firstSampleNanos;
    private long resets;

    public PcmRingBuffer(int sampleRate, int seconds) {
        if (sampleRate <= 0 || seconds <= 0) throw new IllegalArgumentException("Invalid buffer configuration");
        this.sampleRate = sampleRate;
        data = new short[Math.multiplyExact(sampleRate, seconds)];
    }
    public synchronized void append(long startNanos, short[] samples, int count) {
        if (startNanos < 0 || count < 0 || count > samples.length) throw new IllegalArgumentException("Invalid PCM block");
        if (count == 0) return;
        if (size > 0 && Math.abs(startNanos - timeAt(size)) > 50_000_000L) {
            // Recorder discontinuity: keep the new continuous portion, do not concatenate across the gap.
            clear(); resets++;
        }
        if (size == 0) firstSampleNanos = startNanos;
        for (int index = 0; index < count; index++) {
            if (size == data.length) {
                head = (head + 1) % data.length;
                firstSampleNanos += 1_000_000_000L / sampleRate;
                size--;
            }
            data[(head + size) % data.length] = samples[index];
            size++;
        }
    }
    private long timeAt(int index) { return firstSampleNanos + index * 1_000_000_000L / sampleRate; }
    public synchronized Clip extractBefore(long detectedNanos, long nowNanos) {
        if (detectedNanos < 0 || nowNanos < 0) throw new IllegalArgumentException("Invalid event time");
        long requestedStart = detectedNanos - (long) data.length * 1_000_000_000L / sampleRate;
        // A delayed command cannot recover audio already overwritten by the rolling window.
        long cutoff = nowNanos - (long) data.length * 1_000_000_000L / sampleRate;
        long start = Math.max(Math.max(requestedStart, cutoff), firstSampleNanos);
        long end = Math.min(detectedNanos, timeAt(size));
        if (size == 0 || end <= start) throw new IllegalStateException("NO_AUDIO_FOR_EVENT");
        int from = (int) Math.min(size, Math.max(0, ceilSamples(start - firstSampleNanos)));
        int to = (int) Math.min(size, Math.max(0, (end - firstSampleNanos) * sampleRate / 1_000_000_000L));
        if (to <= from) throw new IllegalStateException("NO_AUDIO_FOR_EVENT");
        short[] copy = new short[to - from];
        for (int index = 0; index < copy.length; index++) copy[index] = data[(head + from + index) % data.length];
        return new Clip(copy, timeAt(from), timeAt(to),
                Math.max(0, timeAt(from) - requestedStart) / 1_000_000,
                Math.max(0, detectedNanos - timeAt(to)) / 1_000_000, resets);
    }
    private long ceilSamples(long nanos) { return (nanos * sampleRate + 999_999_999L) / 1_000_000_000L; }
    public synchronized void clear() { head = 0; size = 0; firstSampleNanos = 0; }
    public synchronized int sampleCount() { return size; }
    public int capacity() { return data.length; }

    public static final class Clip {
        public final short[] samples;
        public final long startedNanos, endedNanos, missingBeforeMillis, missingAfterMillis, discontinuities;
        Clip(short[] samples, long start, long end, long before, long after, long resets) {
            this.samples = samples; startedNanos = start; endedNanos = end;
            missingBeforeMillis = before; missingAfterMillis = after; discontinuities = resets;
        }
        public boolean isPartial() { return missingBeforeMillis > 0 || missingAfterMillis > 0; }
    }
}
