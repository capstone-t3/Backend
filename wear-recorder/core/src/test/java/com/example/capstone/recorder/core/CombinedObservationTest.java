package com.example.capstone.recorder.core;

import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

public class CombinedObservationTest {
    private CombinedObservation.Part part(String name, List<String> events, boolean fail) {
        return new CombinedObservation.Part() {
            public void start() { events.add(name + "+"); if (fail) throw new IllegalStateException("TEST_START_FAILED"); }
            public void stop() { events.add(name + "-"); }
        };
    }
    @Test public void startsRecordingThenReplayAndStopsBothExactlyOnce() throws Exception {
        List<String> events = new ArrayList<>();
        var session = new CombinedObservation(part("audio", events, false), part("replay", events, false));
        session.start(); session.stop(); session.stop();
        assertEquals(Arrays.asList("audio+", "replay+", "replay-", "audio-"), events);
    }
    @Test public void microphoneFailureDoesNotStartReplayAndRollsBack() {
        List<String> events = new ArrayList<>();
        var session = new CombinedObservation(part("audio", events, true), part("replay", events, false));
        assertThrows(IllegalStateException.class, session::start);
        assertEquals(Arrays.asList("audio+", "replay-", "audio-"), events);
    }
    @Test public void replayFailureRollsBackRecordingAndCannotRestartSameRun() {
        List<String> events = new ArrayList<>();
        var session = new CombinedObservation(part("audio", events, false), part("replay", events, true));
        assertThrows(IllegalStateException.class, session::start);
        assertEquals(Arrays.asList("audio+", "replay+", "replay-", "audio-"), events);
        assertThrows(IllegalStateException.class, session::start);
    }
}
