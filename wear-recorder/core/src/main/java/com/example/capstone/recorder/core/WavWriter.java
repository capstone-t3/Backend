package com.example.capstone.recorder.core;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

public final class WavWriter {
    private WavWriter() { }
    public static void write(OutputStream output, short[] samples, int sampleRate) throws IOException {
        if (sampleRate <= 0 || samples.length > (Integer.MAX_VALUE - 44) / 2) throw new IllegalArgumentException("Invalid WAV input");
        int bytes = samples.length * 2;
        output.write("RIFF".getBytes(StandardCharsets.US_ASCII)); little(output, 36 + bytes, 4);
        output.write("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)); little(output, 16, 4);
        little(output, 1, 2); little(output, 1, 2); little(output, sampleRate, 4);
        little(output, sampleRate * 2, 4); little(output, 2, 2); little(output, 16, 2);
        output.write("data".getBytes(StandardCharsets.US_ASCII)); little(output, bytes, 4);
        byte[] buffer = new byte[8192];
        for (int offset = 0; offset < samples.length;) {
            int count = Math.min(buffer.length / 2, samples.length - offset);
            for (int index = 0; index < count; index++) {
                short value = samples[offset + index];
                buffer[2 * index] = (byte) value;
                buffer[2 * index + 1] = (byte) (value >>> 8);
            }
            output.write(buffer, 0, count * 2);
            offset += count;
        }
    }
    private static void little(OutputStream output, int value, int count) throws IOException {
        for (int index = 0; index < count; index++) output.write((value >>> (index * 8)) & 255);
    }
}
