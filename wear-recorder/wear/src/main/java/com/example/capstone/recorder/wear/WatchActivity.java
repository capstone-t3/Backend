package com.example.capstone.recorder.wear;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.*;
import android.widget.*;

public final class WatchActivity extends Activity {
    private TextView status;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable update = new Runnable() {
        @Override public void run() {
            RecorderService service = RecorderService.current;
            if (service == null) status.setText("관찰 준비를 켜주세요.\n스마트폰에서 관찰 시작 후 녹음합니다.");
            else {
                var state = service.state();
                status.setText((state.optBoolean("recording") ? "최근 5분 순환 녹음 중\n세션 " + state.optLong("sessionId") : "스마트폰 관찰 시작 대기")
                        + "\nWESAD " + state.optString("replayStatus", "NOT_STARTED")
                        + " · 서버 접수 " + state.optInt("sensorAcceptedBatches") + "/" + state.optInt("sensorTotalBatches") + "개"
                        + "\n미전송 파일 " + state.optInt("pendingUploads") + "개\n" + state.optString("error"));
            }
            handler.postDelayed(this, 1000);
        }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this); LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL); layout.setPadding(28,28,28,32); scroll.addView(layout);
        status = new TextView(this); status.setTextSize(17); layout.addView(status);
        Button prepare = new Button(this); prepare.setText("관찰 준비"); layout.addView(prepare); prepare.setOnClickListener(view -> prepare());
        Button stop = new Button(this); stop.setText("녹음 중지·준비 해제"); layout.addView(stop);
        stop.setOnClickListener(view -> startService(new Intent(this, RecorderService.class).setAction(RecorderService.DISARM)));
        Button retry = new Button(this); retry.setText("전송 재시도"); layout.addView(retry);
        retry.setOnClickListener(view -> new Outbox(this).retryAll(this));
        Button replay = new Button(this); replay.setText("WESAD 재생 테스트"); layout.addView(replay);
        replay.setOnClickListener(view -> startActivity(new Intent(this, ReplayActivity.class)));
        setContentView(scroll);
    }
    private void prepare() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
                || Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(Build.VERSION.SDK_INT >= 33 ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                    : new String[]{Manifest.permission.RECORD_AUDIO}, 10); return;
        }
        startForegroundService(new Intent(this, RecorderService.class).setAction(RecorderService.ARM));
    }
    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(requestCode, permissions, grants);
        if (requestCode == 10 && grants.length > 0) {
            for (int granted : grants) if (granted != PackageManager.PERMISSION_GRANTED) { status.setText("마이크·녹음 상태 알림 권한을 허용해주세요."); return; }
            prepare();
        }
    }
    @Override public void onResume() { super.onResume(); handler.post(update); }
    @Override public void onPause() { handler.removeCallbacks(update); super.onPause(); }
}
