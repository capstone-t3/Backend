package com.example.capstone.recorder.core;

import org.junit.Test;
import static org.junit.Assert.*;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

public class RecordingCoreTest {
    private static final long SECOND = 1_000_000_000L;
    @Test public void keepsExactlyFiveMinutesAndNeverReturnsPostDetectionSamples() {
        PcmRingBuffer buffer = new PcmRingBuffer(10, 300);
        for (int second = 0; second < 400; second++) {
            short[] values = new short[10]; Arrays.fill(values, (short) second);
            buffer.append(second * SECOND, values, values.length);
        }
        assertEquals(3000, buffer.sampleCount());
        PcmRingBuffer.Clip clip = buffer.extractBefore(399 * SECOND, 400 * SECOND);
        assertEquals(2990, clip.samples.length);
        assertEquals(100 * SECOND, clip.startedNanos);
        assertEquals(399 * SECOND, clip.endedNanos);
        assertEquals(1000, clip.missingBeforeMillis);
        for (short value : clip.samples) assertTrue(value < 399);
    }
    @Test public void initialSessionUsesAvailableAudioWithoutPadding() {
        PcmRingBuffer buffer = new PcmRingBuffer(10, 300);
        short[] audio = new short[850]; Arrays.fill(audio, (short) 7);
        buffer.append(5 * SECOND, audio, audio.length);
        PcmRingBuffer.Clip clip = buffer.extractBefore(90 * SECOND, 90 * SECOND);
        assertEquals(850, clip.samples.length);
        assertEquals(5 * SECOND, clip.startedNanos);
        assertTrue(clip.isPartial());
    }
    @Test public void snapshotSurvivesContinuedRecording() {
        PcmRingBuffer buffer = new PcmRingBuffer(10, 5);
        buffer.append(0, new short[]{1,2,3,4,5,6,7,8,9,10}, 10);
        PcmRingBuffer.Clip clip = buffer.extractBefore(SECOND, SECOND);
        buffer.append(SECOND, new short[100], 100);
        assertArrayEquals(new short[]{1,2,3,4,5,6,7,8,9,10}, clip.samples);
        assertEquals(50, buffer.sampleCount());
    }
    @Test public void recordingGapResetsInsteadOfConcatenatingInventedContinuity() {
        PcmRingBuffer buffer = new PcmRingBuffer(10, 300);
        buffer.append(0, new short[10], 10);
        buffer.append(10 * SECOND, new short[]{7,8}, 2);
        PcmRingBuffer.Clip clip = buffer.extractBefore(11 * SECOND, 11 * SECOND);
        assertArrayEquals(new short[]{7,8}, clip.samples);
        assertEquals(1, clip.discontinuities);
        assertTrue(clip.missingAfterMillis > 0);
    }
    @Test public void detectionOutsideBufferIsNotReplacedWithTheNewestRecording() {
        PcmRingBuffer buffer = new PcmRingBuffer(10, 5);
        buffer.append(10 * SECOND, new short[50], 50);
        assertThrows(IllegalStateException.class, () -> buffer.extractBefore(5 * SECOND, 15 * SECOND));
    }
    @Test public void durationAndBoundarySampleRoundingStayInsideTargetInterval() {
        PcmRingBuffer buffer = new PcmRingBuffer(16000, 300);
        buffer.append(10, new short[16000], 16000);
        PcmRingBuffer.Clip clip = buffer.extractBefore(500_000_000, SECOND);
        assertTrue(clip.endedNanos <= 500_000_000);
        assertEquals(7999, clip.samples.length);
    }
    @Test public void noAudioIsAnErrorRatherThanSilentAudio() {
        assertThrows(IllegalStateException.class, () -> new PcmRingBuffer(16000, 300).extractBefore(SECOND, SECOND));
    }
    @Test public void sessionClockDoesNotDependOnWatchWallClock() {
        SessionClock clock = new SessionClock(5 * SECOND, 1_000_000, 20);
        assertEquals(1_002_000, clock.toEpochMillis(7 * SECOND));
        assertEquals(7 * SECOND, clock.toElapsedNanos(1_002_000));
        assertEquals(999_999, clock.toEpochMillis(5 * SECOND - 1));
    }
    @Test public void clockExchangeAccountsForProcessingAndNetworkUncertainty() {
        SessionClock clock = SessionClock.synchronizedClock(0, 100_000_000,
                2_000_000_000, 2_020_000_000, 1_000_000, 10);
        assertEquals(1_000_040, clock.toEpochMillis(2 * SECOND));
        assertEquals(51, clock.uncertaintyMillis);
    }
    @Test public void invalidClockExchangeIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> SessionClock.synchronizedClock(100, 0, 0, 0, 100, 0));
        assertThrows(IllegalArgumentException.class, () -> SessionClock.synchronizedClock(0, 10, 0, 20, 100, 0));
    }
    @Test public void wavIsPlayablePcmWithCorrectSizeAndSignedLittleEndianData() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WavWriter.write(output, new short[]{Short.MIN_VALUE, 0, Short.MAX_VALUE}, 16000);
        byte[] wav = output.toByteArray();
        assertEquals(50, wav.length);
        assertEquals("RIFF", new String(wav, 0, 4, java.nio.charset.StandardCharsets.US_ASCII));
        ByteBuffer values = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(42, values.getInt(4)); assertEquals(16000, values.getInt(24));
        assertEquals(6, values.getInt(40)); assertEquals(Short.MIN_VALUE, values.getShort(44));
        assertEquals(Short.MAX_VALUE, values.getShort(48));
    }
}
