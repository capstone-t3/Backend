package com.example.capstone.recorder.demo;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.widget.*;
import com.example.capstone.recorder.phone.WatchDiscovery;
import com.example.capstone.recorder.phone.WatchController;
import java.util.concurrent.*;

/** Pairing is performed by Android Studio/system setup; this screen verifies the app connection. */
public final class WatchConnectionActivity extends Activity {
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private LinearLayout devices;
    private TextView status;
    private Button refresh;
    private boolean busy;
    private long activeSession;
    private String selected;
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        activeSession = getIntent().getLongExtra("sessionId", 0);
        selected = getIntent().getStringExtra("nodeId");
        ScrollView scroll = new ScrollView(this); LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL); layout.setPadding(28, 40, 28, 28); scroll.addView(layout);
        TextView title = new TextView(this); title.setText("워치 연결·페어링"); title.setTextSize(23); layout.addView(title);
        TextView guide = new TextView(this);
        guide.setText("처음에는 Android Studio에서 스마트폰과 Wear OS 에뮬레이터를 페어링해주세요.\n그다음 두 기기에 관찰 앱을 설치하고 아래에서 연결을 확인합니다."); layout.addView(guide);
        Button help = new Button(this); help.setText("에뮬레이터 페어링 방법"); layout.addView(help);
        help.setOnClickListener(view -> new AlertDialog.Builder(this).setTitle("Android Studio에서 페어링")
                .setMessage("1. Device Manager에서 스마트폰·Wear OS 에뮬레이터를 실행합니다.\n2. 기기 메뉴(⋮)의 Pair Wearable을 선택합니다.\n3. 연결할 상대 기기를 고르고 안내를 완료합니다.\n4. 두 기기에 같은 패키지명·서명의 앱을 설치합니다.\n5. 이 화면에서 다시 검색합니다.\n\n스마트폰 이미지는 Android 11 이상·Google Play Store 지원이 필요합니다. 앱이 시스템 페어링을 자동 승인하지 않습니다.")
                .setPositiveButton("확인", null).show());
        status = new TextView(this); layout.addView(status);
        refresh = new Button(this); refresh.setText("워치 다시 검색"); layout.addView(refresh);
        refresh.setOnClickListener(view -> scan());
        devices = new LinearLayout(this); devices.setOrientation(LinearLayout.VERTICAL); layout.addView(devices);
        setContentView(scroll); scan();
    }
    private void scan() {
        if (busy) return;
        busy = true; refresh.setEnabled(false); devices.removeAllViews(); status.setText("연결 가능한 워치 앱 검색 중");
        io.execute(() -> {
            try {
                var snapshot = WatchDiscovery.inspect(this).get(10, TimeUnit.SECONDS);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    busy = false; refresh.setEnabled(true);
                    status.setText(snapshot.guidance() + "\n연결된 기기 " + snapshot.connectedDevices + "개 · 사용 가능한 워치 앱 " + snapshot.watches.size() + "개");
                    for (var device : snapshot.watches) {
                        Button choose = new Button(this);
                        choose.setText(device.name + (device.id.equals(selected) ? " (선택됨)" : "") + "\n연결 확인·선택");
                        devices.addView(choose); choose.setOnClickListener(view -> verify(device));
                    }
                });
            } catch (Exception error) { showError("워치 검색에 실패했습니다. Google Play services·페어링·기기 실행 상태를 확인해주세요."); }
        });
    }
    private void verify(WatchDiscovery.Device device) {
        if (busy) return;
        if (activeSession > 0 && selected != null && !selected.isEmpty() && !selected.equals(device.id)) {
            status.setText("관찰 중에는 다른 워치로 바꿀 수 없습니다. 기존 관찰을 종료해주세요."); return;
        }
        busy = true; refresh.setEnabled(false); status.setText(device.name + "의 앱 응답 확인 중");
        io.execute(() -> {
            try {
                var reply = new WatchController(this, device.id).status().get(12, TimeUnit.SECONDS);
                if (!"STATUS".equals(reply.optString("status"))) throw new IllegalStateException("INVALID_STATUS_REPLY");
                if (activeSession > 0 && reply.optBoolean("recording") && reply.optLong("sessionId") != activeSession)
                    throw new IllegalStateException("SESSION_MISMATCH");
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    setResult(RESULT_OK, new Intent().putExtra("nodeId", device.id).putExtra("nodeName", device.name)
                            .putExtra("armed", reply.optBoolean("armed")));
                    finish();
                });
            } catch (Exception error) { showError("워치의 앱 응답을 확인하지 못했습니다. 두 앱을 열고 패키지명·서명·관찰 세션을 확인해주세요."); }
        });
    }
    private void showError(String message) {
        runOnUiThread(() -> {
            if (isDestroyed() || isFinishing()) return;
            busy = false; refresh.setEnabled(true); status.setText(message);
        });
    }
    @Override protected void onDestroy() { io.shutdownNow(); super.onDestroy(); }
}
