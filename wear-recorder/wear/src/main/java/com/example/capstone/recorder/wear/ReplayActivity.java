package com.example.capstone.recorder.wear;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.example.capstone.recorder.core.SensorReplay;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Foreground-only replay test screen. Does not start microphone or server uploads. */
public final class ReplayActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private SensorReplay replay;
    private TextView status;
    private Button start, stop;
    private String subject = "";
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (replay == null || replay.state() != SensorReplay.State.RUNNING) return;
            replay.poll(SystemClock.elapsedRealtimeNanos());
            render();
            if (replay.state() == SensorReplay.State.RUNNING) handler.postDelayed(this, 100);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(28, 28, 28, 32);
        scroll.addView(layout);
        TextView heading = new TextView(this);
        heading.setText("WESAD 재생 테스트\n실측 센서값이 아닙니다.\n서버 전송·녹음은 실행하지 않습니다.");
        layout.addView(heading);
        status = new TextView(this);
        status.setTextSize(17);
        status.setText("데이터 읽는 중");
        layout.addView(status);
        start = new Button(this);
        start.setText("재생 시작");
        start.setEnabled(false);
        layout.addView(start);
        stop = new Button(this);
        stop.setText("재생 중지");
        stop.setEnabled(false);
        layout.addView(stop);
        Button back = new Button(this);
        back.setText("관찰 녹음 화면으로");
        layout.addView(back);
        back.setOnClickListener(view -> finish());
        start.setOnClickListener(view -> {
            if (replay == null || replay.state() == SensorReplay.State.RUNNING) return;
            replay.start(SystemClock.elapsedRealtimeNanos());
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            render();
            handler.post(tick);
        });
        stop.setOnClickListener(view -> stopReplay());
        setContentView(scroll);
        loader.execute(() -> {
            try (var input = getAssets().open("replay/wesad_demo.json")) {
                var dataset = ReplayDatasetLoader.load(input);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    subject = dataset.subjectId;
                    replay = new SensorReplay(dataset);
                    render();
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed())
                        status.setText("데이터를 읽지 못했습니다.\nassets/replay/wesad_demo.json을 생성하고 다시 빌드해주세요.");
                });
            }
        });
    }

    private void stopReplay() {
        handler.removeCallbacks(tick);
        if (replay != null) { replay.stop(); render(); }
    }
    private void render() {
        boolean running = replay.state() == SensorReplay.State.RUNNING;
        start.setEnabled(!running);
        stop.setEnabled(running);
        if (!running) getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        String label;
        switch (replay.state()) {
            case READY: label = "재생 준비 완료"; break;
            case RUNNING: label = "1초 배치 재생 중"; break;
            case STOPPED: label = "재생 중지됨 · 다시 시작하면 처음부터 재생"; break;
            case COMPLETED: label = "데이터 재생 완료"; break;
            default: label = "재생 지연·시계 오류로 중지됨 · 다시 시작해주세요";
        }
        status.setText(label + "\nWESAD " + subject + "\n" + replay.delivered() + " / " + replay.total()
                + "초\n배치당 BVP 64 · ACC 32 · EDA 4\n화면을 벗어나면 재생을 중지합니다.");
    }
    @Override public void onPause() { stopReplay(); super.onPause(); }
    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        loader.shutdownNow();
        super.onDestroy();
    }
}
