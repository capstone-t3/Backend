package com.example.capstone.recorder.wear;

import android.app.Application;

public final class RecorderApplication extends Application {
    @Override public void onCreate() {
        super.onCreate();
        // Resume durable uploads only. Never restart the microphone from application/background startup.
        new Thread(() -> new Outbox(this).resumePending(this), "resume-recording-outbox").start();
    }
}
