package com.example.capstone.recorder.core;

public final class Protocol {
    private Protocol() { }
    public static final int VERSION = 1;
    public static final String COMMAND = "/capstone/recorder/v1/command";
    public static final String REPLY = "/capstone/recorder/v1/reply";
    public static final String STOP = "/capstone/recorder/v1/stop/";
    public static final String CAPABILITY = "capstone_audio_recorder";
}
