package com.example.capstone.recorder.core;

/** Maps the watch's boot clock to server UTC. Watch/phone wall clocks need not match. */
public final class SessionClock {
    private final long anchorElapsedNanos;
    private final long anchorEpochMillis;
    public final long uncertaintyMillis;

    public SessionClock(long elapsedNanos, long epochMillis, long uncertaintyMillis) {
        if (elapsedNanos < 0 || epochMillis < 0 || uncertaintyMillis < 0) throw new IllegalArgumentException("Invalid clock anchor");
        this.anchorElapsedNanos = elapsedNanos;
        this.anchorEpochMillis = epochMillis;
        this.uncertaintyMillis = uncertaintyMillis;
    }
    public long toEpochMillis(long elapsedNanos) {
        return Math.addExact(anchorEpochMillis, Math.floorDiv(Math.subtractExact(elapsedNanos, anchorElapsedNanos), 1_000_000));
    }
    public long toElapsedNanos(long epochMillis) {
        return Math.addExact(anchorElapsedNanos, Math.multiplyExact(Math.subtractExact(epochMillis, anchorEpochMillis), 1_000_000));
    }

    /** NTP-style estimate using phone send/receive and watch receive/reply boot timestamps. */
    public static SessionClock synchronizedClock(long phoneSentNanos, long phoneReceivedNanos,
            long watchReceivedNanos, long watchRepliedNanos, long serverEpochAtPhoneSend, long serverUncertaintyMillis) {
        long roundTrip = phoneReceivedNanos - phoneSentNanos;
        long processing = watchRepliedNanos - watchReceivedNanos;
        if (roundTrip < 0 || processing < 0 || processing > roundTrip || roundTrip > 10_000_000_000L)
            throw new IllegalArgumentException("Clock synchronization failed");
        long oneWay = (roundTrip - processing) / 2;
        return new SessionClock(watchReceivedNanos, serverEpochAtPhoneSend + oneWay / 1_000_000,
                serverUncertaintyMillis + (oneWay + 999_999) / 1_000_000 + 1);
    }
    public long anchorElapsedNanos() { return anchorElapsedNanos; }
    public long anchorEpochMillis() { return anchorEpochMillis; }
}
