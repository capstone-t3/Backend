package com.example.capstone.recorder.phone;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.Assert.*;

public class WatchDiscoveryTest {
    private final WatchDiscovery.Device first = new WatchDiscovery.Device("watch-a", "Watch A", true);
    private final WatchDiscovery.Device second = new WatchDiscovery.Device("watch-b", "Watch B", true);
    @Test public void onlyWatchCanBeResolvedWithoutPreviousSelection() {
        assertEquals("watch-a", WatchDiscovery.select(Collections.singletonList(first), null).id);
    }
    @Test public void multipleWatchesRequireExplicitSelection() {
        assertThrows(IllegalStateException.class, () -> WatchDiscovery.select(Arrays.asList(first, second), null));
    }
    @Test public void selectedWatchIsPreservedWhenOtherWatchesAppear() {
        assertEquals("watch-b", WatchDiscovery.select(Arrays.asList(first, second), "watch-b").id);
    }
    @Test public void disconnectedSelectedWatchNeverFallsBackToAnotherWatch() {
        assertThrows(IllegalStateException.class, () -> WatchDiscovery.select(Collections.singletonList(second), "watch-a"));
    }
    @Test public void emptyDiscoveryDoesNotInventAConnectedDevice() {
        assertThrows(IllegalStateException.class, () -> WatchDiscovery.select(Collections.emptyList(), null));
    }
}
