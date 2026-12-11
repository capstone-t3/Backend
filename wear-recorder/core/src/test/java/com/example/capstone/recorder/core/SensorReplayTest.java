package com.example.capstone.recorder.core;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

public class SensorReplayTest {
    private SensorReplay.Batch batch(int index) {
        double[] bvp = new double[64];
        Arrays.fill(bvp, index + 0.5);
        return new SensorReplay.Batch(index, index * 1000L, bvp, new double[32][3], new double[4]);
    }
    private SensorReplay replay() {
        return new SensorReplay(new SensorReplay.Dataset("S2", 600000, Arrays.asList(batch(0), batch(1), batch(2))));
    }
    @Test public void emitsExactlyOneBatchPerSecondAndEndsWithoutLooping() {
        SensorReplay replay = replay();
        replay.start(100);
        assertNull(replay.poll(100 + SensorReplay.SECOND_NANOS - 1));
        for (int i = 0; i < 3; i++) {
            long now = 100 + (i + 1L) * SensorReplay.SECOND_NANOS;
            SensorReplay.Batch batch = replay.poll(now);
            assertEquals(i, batch.sequence);
            assertEquals(i * 1000L, batch.startOffsetMillis);
            assertEquals(i + 0.5, batch.bvp()[0], 0);
            assertNull(replay.poll(now));
        }
        assertEquals(SensorReplay.State.COMPLETED, replay.state());
        assertEquals(3, replay.delivered());
        assertNull(replay.poll(100 * SensorReplay.SECOND_NANOS));
    }
    @Test public void stopBlocksFutureBatchesAndRestartStartsFromZero() {
        SensorReplay replay = replay(); replay.start(0);
        replay.poll(SensorReplay.SECOND_NANOS); replay.stop();
        assertNull(replay.poll(2 * SensorReplay.SECOND_NANOS));
        assertEquals(SensorReplay.State.STOPPED, replay.state());
        replay.start(10 * SensorReplay.SECOND_NANOS);
        assertEquals(0, replay.poll(11 * SensorReplay.SECOND_NANOS).sequence);
    }
    @Test public void stalledClockFailsWithoutFloodingOldData() {
        SensorReplay replay = replay(); replay.start(0);
        assertNull(replay.poll(2 * SensorReplay.SECOND_NANOS));
        assertEquals(SensorReplay.State.FAILED, replay.state());
        assertEquals(0, replay.delivered());
    }
    @Test public void clockGoingBackwardsFails() {
        SensorReplay replay = replay(); replay.start(100);
        assertNull(replay.poll(99));
        assertEquals(SensorReplay.State.FAILED, replay.state());
    }
    @Test public void activeReplayCannotBeStartedTwice() {
        SensorReplay replay = replay(); replay.start(0);
        assertThrows(IllegalStateException.class, () -> replay.start(1));
    }
    @Test public void missingOrUnorderedBatchesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new SensorReplay.Dataset("S2", 0, Arrays.asList(batch(0), batch(2))));
        assertThrows(IllegalArgumentException.class, () -> new SensorReplay.Dataset("", 0, Arrays.asList(batch(0))));
    }
    @Test public void shapeAndFiniteValuesAreValidated() {
        assertThrows(IllegalArgumentException.class, () -> new SensorReplay.Batch(0, 0, new double[63], new double[32][3], new double[4]));
        double[] invalid = new double[64]; invalid[0] = Double.NaN;
        assertThrows(IllegalArgumentException.class, () -> new SensorReplay.Batch(0, 0, invalid, new double[32][3], new double[4]));
    }
    @Test public void returnedArraysCannotModifyFutureReplayData() {
        SensorReplay.Batch batch = batch(0);
        batch.bvp()[0] = 123;
        batch.acc()[0][0] = 123;
        assertEquals(0.5, batch.bvp()[0], 0);
        assertEquals(0, batch.acc()[0][0], 0);
    }
}
