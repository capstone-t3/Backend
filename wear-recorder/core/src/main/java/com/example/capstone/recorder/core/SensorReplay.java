package com.example.capstone.recorder.core;

import java.util.List;

/** Local dataset playback only. No sensor measurement, networking, or stress detection. */
public final class SensorReplay {
    public enum State { READY, RUNNING, STOPPED, COMPLETED, FAILED }
    public static final long SECOND_NANOS = 1_000_000_000L;

    public static final class Batch {
        public final int sequence;
        public final long startOffsetMillis;
        private final double[] bvp, eda;
        private final double[][] acc;

        public Batch(int sequence, long startOffsetMillis, double[] bvp, double[][] acc, double[] eda) {
            if (sequence < 0 || startOffsetMillis != sequence * 1000L || bvp.length != 64 || acc.length != 32 || eda.length != 4)
                throw new IllegalArgumentException("INVALID_BATCH_SHAPE");
            this.sequence = sequence;
            this.startOffsetMillis = startOffsetMillis;
            this.bvp = checkedCopy(bvp);
            this.eda = checkedCopy(eda);
            this.acc = new double[32][];
            for (int i = 0; i < acc.length; i++) {
                if (acc[i].length != 3) throw new IllegalArgumentException("INVALID_ACC_SHAPE");
                this.acc[i] = checkedCopy(acc[i]);
            }
        }
        private static double[] checkedCopy(double[] values) {
            for (double value : values) if (!Double.isFinite(value)) throw new IllegalArgumentException("NON_FINITE_SIGNAL");
            return values.clone();
        }
        public double[] bvp() { return bvp.clone(); }
        public double[] eda() { return eda.clone(); }
        public double[][] acc() {
            double[][] copy = new double[acc.length][];
            for (int i = 0; i < acc.length; i++) copy[i] = acc[i].clone();
            return copy;
        }
    }

    public static final class Dataset {
        public final String subjectId;
        public final long sourceStartOffsetMillis;
        public final List<Batch> batches;

        public Dataset(String subjectId, long sourceStartOffsetMillis, List<Batch> batches) {
            if (subjectId == null || subjectId.trim().isEmpty() || subjectId.length() > 255
                    || sourceStartOffsetMillis < 0 || batches.isEmpty() || batches.size() > 3600)
                throw new IllegalArgumentException("INVALID_DATASET");
            for (int i = 0; i < batches.size(); i++) {
                if (batches.get(i).sequence != i) throw new IllegalArgumentException("NON_CONTIGUOUS_BATCHES");
            }
            this.subjectId = subjectId;
            this.sourceStartOffsetMillis = sourceStartOffsetMillis;
            this.batches = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(batches));
        }
    }

    private final Dataset dataset;
    private State state = State.READY;
    private int delivered;
    private long startedNanos, lastPollNanos;

    public SensorReplay(Dataset dataset) { this.dataset = dataset; }
    public void start(long nowNanos) {
        if (state == State.RUNNING) throw new IllegalStateException("ALREADY_RUNNING");
        delivered = 0;
        startedNanos = lastPollNanos = nowNanos;
        state = State.RUNNING;
    }
    public Batch poll(long nowNanos) {
        if (state != State.RUNNING) return null;
        if (nowNanos < lastPollNanos) { state = State.FAILED; return null; }
        lastPollNanos = nowNanos;
        long elapsed = nowNanos - startedNanos;
        long due = (delivered + 1L) * SECOND_NANOS;
        // Do not flood a live observation session with stale batches after a stall.
        if (elapsed - due >= SECOND_NANOS) { state = State.FAILED; return null; }
        if (elapsed < due) return null;
        Batch batch = dataset.batches.get(delivered++);
        if (delivered == dataset.batches.size()) state = State.COMPLETED;
        return batch;
    }
    public void stop() { if (state == State.RUNNING) state = State.STOPPED; }
    public State state() { return state; }
    public int delivered() { return delivered; }
    public int total() { return dataset.batches.size(); }
}
