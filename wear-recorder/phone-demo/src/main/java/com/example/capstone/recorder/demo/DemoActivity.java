package com.example.capstone.recorder.demo;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.*;
import android.text.InputType;
import android.widget.*;
import com.example.capstone.recorder.core.MultipartUpload;
import com.example.capstone.recorder.phone.WatchController;
import com.example.capstone.recorder.phone.DetectionCaptureDispatcher;
import org.json.JSONObject;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/** Optional test companion; existing Android apps can integrate the :phone library instead. */
public final class DemoActivity extends Activity {
    private EditText baseInput, childInput;
    private TextView status;
    private final List<Button> buttons = new ArrayList<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private SharedPreferences preferences;
    private long sessionId, childId, epochAnchor, elapsedAnchor, uncertainty, eventId;
    private String base, nodeId, detectedAt;
    private boolean capturePending;
    private final Handler captureHandler = new Handler(Looper.getMainLooper());
    private volatile boolean visible;
    private final java.util.concurrent.atomic.AtomicBoolean pollQueued = new java.util.concurrent.atomic.AtomicBoolean();
    private final Runnable pollCaptures = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            if (pollQueued.compareAndSet(false, true)) io.execute(() -> {
                try { pollCaptureRequest(); }
                catch (Exception failure) {
                    runOnUiThread(() -> { if (visible && !isDestroyed()) status.setText("감지·녹음 확보 요청 확인 실패. 연결과 워치 상태를 확인해주세요. 자동 재확인합니다."); });
                } finally { pollQueued.set(false); }
            });
            captureHandler.postDelayed(this, 2000);
        }
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved); preferences = getSharedPreferences("observer-demo", MODE_PRIVATE);
        sessionId = preferences.getLong("sessionId", 0); childId = preferences.getLong("childId", 0);
        epochAnchor = preferences.getLong("epochAnchor", 0); elapsedAnchor = preferences.getLong("elapsedAnchor", 0);
        uncertainty = preferences.getLong("uncertainty", 0); base = preferences.getString("base", ""); nodeId = preferences.getString("nodeId", "");
        eventId = preferences.getLong("eventId", 0); detectedAt = preferences.getString("detectedAt", ""); capturePending = preferences.getBoolean("capturePending", false);
        LinearLayout layout = new LinearLayout(this); layout.setOrientation(LinearLayout.VERTICAL); layout.setPadding(28,40,28,28);
        ScrollView scroll = new ScrollView(this); scroll.addView(layout);
        TextView heading = new TextView(this); heading.setText("관찰 시연 연결"); heading.setTextSize(24); layout.addView(heading);
        baseInput = new EditText(this); baseInput.setHint("서버 주소 (워치에서도 접속 가능한 주소)"); baseInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        baseInput.setText(base); layout.addView(baseInput);
        childInput = new EditText(this); childInput.setHint("등록한 아동 ID"); childInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        if (childId > 0) childInput.setText(Long.toString(childId)); layout.addView(childInput);
        status = new TextView(this); status.setTextSize(17); status.setPadding(0,16,0,16); layout.addView(status);
        Button connect = new Button(this); connect.setText("워치 연결·페어링"); layout.addView(connect); buttons.add(connect);
        connect.setOnClickListener(view -> startActivityForResult(new android.content.Intent(this, WatchConnectionActivity.class)
                .putExtra("nodeId", nodeId).putExtra("sessionId", sessionId), 100));
        add(layout, "워치 상태 확인", this::watchStatus);
        add(layout, "관찰 시작", this::start);
        add(layout, "시연용 사건 생성·녹음 확보", this::capture);
        add(layout, "스트레스 상황으로 보임", () -> confirm("DISTRESS_CONFIRMED"));
        add(layout, "오알림", () -> confirm("FALSE_ALARM"));
        add(layout, "판단 어려움", () -> confirm("UNCERTAIN"));
        add(layout, "사건 업로드·분석 상태 조회", this::eventStatus);
        add(layout, "관찰 종료", this::stop);
        setContentView(scroll);
        status.setText(sessionId == 0 ? "워치에서 관찰 준비를 켠 뒤 시작해주세요." : "저장된 세션 " + sessionId + " — 워치 상태를 확인해주세요.");
        configure(false);
    }
    private void add(LinearLayout layout, String text, Action action) {
        Button button = new Button(this); button.setText(text); layout.addView(button); buttons.add(button);
        button.setOnClickListener(view -> {
            configure(true);
            io.execute(() -> {
                String message;
                try { message = action.run(); }
                catch (Exception error) {
                    Throwable cause = error instanceof ExecutionException && error.getCause() != null ? error.getCause() : error;
                    message = cause.getMessage() == null ? "요청 결과를 확인하지 못했습니다." : cause.getMessage();
                }
                persist();
                String result = message;
                runOnUiThread(() -> { if (!isDestroyed()) { status.setText(result); configure(false); } });
            });
        });
    }
    private void configure(boolean busy) {
        for (Button button : buttons) button.setEnabled(!busy);
        baseInput.setEnabled(!busy && sessionId == 0); childInput.setEnabled(!busy && sessionId == 0);
    }
    private WatchController watch() throws Exception {
        nodeId = WatchController.findWatch(this, nodeId).get(15, TimeUnit.SECONDS);
        return new WatchController(this, nodeId);
    }
    @Override protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 100 && resultCode == RESULT_OK && data != null) {
            String chosen = data.getStringExtra("nodeId");
            if (chosen == null || chosen.isEmpty() || sessionId > 0 && nodeId != null && !nodeId.isEmpty() && !nodeId.equals(chosen)) return;
            nodeId = chosen;
            preferences.edit().putString("nodeId", nodeId).putString("nodeName", data.getStringExtra("nodeName")).apply();
            status.setText("워치 앱 연결 확인: " + data.getStringExtra("nodeName")
                    + (data.getBooleanExtra("armed", false) ? "\n관찰 준비 상태를 확인했습니다." : "\n워치에서 마이크 권한과 관찰 준비를 켜주세요."));
        }
    }
    private String watchStatus() throws Exception {
        JSONObject state = watch().status().get(15, TimeUnit.SECONDS);
        return state.optBoolean("recording") ? "워치 녹음 중 — 세션 " + state.optLong("sessionId")
                + "\nWESAD " + state.optString("replayStatus") + " · 서버 접수 " + state.optInt("sensorAcceptedBatches") + "개"
                : state.optBoolean("armed") ? "워치 준비 완료 (아직 녹음하지 않음)" : "워치에서 관찰 준비를 켜주세요.";
    }
    private String start() throws Exception {
        if (sessionId != 0) return "기존 세션을 종료·확인한 뒤 시작해주세요.";
        JSONObject ready = watch().status().get(15, TimeUnit.SECONDS);
        if (!ready.optBoolean("armed") || ready.optBoolean("recording")) return "워치의 준비·기존 녹음 상태를 확인해주세요.";
        // Views are read on the UI thread before the worker starts; values are copied via this method's helper.
        String[] inputs = new String[2]; CountDownLatch read = new CountDownLatch(1);
        runOnUiThread(() -> { inputs[0] = baseInput.getText().toString().trim(); inputs[1] = childInput.getText().toString().trim(); read.countDown(); });
        if (!read.await(2, TimeUnit.SECONDS)) throw new IllegalStateException("입력값을 확인하지 못했습니다.");
        boolean debug = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        base = MultipartUpload.validateBaseUrl(inputs[0], debug); childId = Long.parseLong(inputs[1]);
        if (childId <= 0) throw new IllegalArgumentException("아동 ID를 확인해주세요.");
        long sent = SystemClock.elapsedRealtimeNanos();
        JSONObject created = ApiClient.request(base, "POST", "/children/" + childId + "/sessions", null);
        long received = SystemClock.elapsedRealtimeNanos();
        sessionId = created.getLong("sessionId");
        Instant started = Instant.parse(created.getString("startedAt"));
        epochAnchor = started.toEpochMilli(); elapsedAnchor = sent + (received - sent) / 2;
        uncertainty = (received - sent) / 2_000_000 + 1;
        eventId = 0; capturePending = false; persist();
        try {
            JSONObject reply = watch().start(sessionId, started, base, elapsedAnchor, epochAnchor, uncertainty).get(20, TimeUnit.SECONDS);
            if (!reply.optBoolean("recording")) throw new IllegalStateException("워치 녹음을 확인하지 못했습니다.");
            return "관찰 중 — 워치 녹음·WESAD 재생 시작 확인\n세션 " + sessionId + "\n서버 수신은 상태 조회로 확인해주세요.";
        } catch (Exception failure) {
            // A lost START ACK does not prove the watch failed to start. Persist a STOP before closing this session.
            try { watch().stop(sessionId).get(15, TimeUnit.SECONDS); } catch (Exception ignored) { }
            throw new IllegalStateException("시작 결과를 확인하지 못했습니다. 관찰 종료로 워치와 서버 상태를 확인해주세요.");
        }
    }
    private String capture() throws Exception {
        requireSession();
        JSONObject live = watch().status().get(15, TimeUnit.SECONDS);
        if (!live.optBoolean("recording") || live.optLong("sessionId") != sessionId) return "해당 세션의 워치 녹음이 실행 중이 아닙니다.";
        if (!capturePending) {
            if (SystemClock.elapsedRealtimeNanos() < elapsedAnchor) throw new IllegalStateException("스마트폰 재부팅 후 시각 연결을 다시 설정해야 합니다.");
            Instant detection = Instant.ofEpochMilli(epochAnchor + (SystemClock.elapsedRealtimeNanos() - elapsedAnchor) / 1_000_000);
            JSONObject created = ApiClient.request(base, "POST", "/sessions/" + sessionId + "/events", new JSONObject().put("detectedAt", detection.toString()));
            eventId = created.getLong("eventId"); detectedAt = created.getString("detectedAt"); capturePending = true; persist();
        }
        JSONObject capture = watch().onIncidentDetected(sessionId, eventId, Instant.parse(detectedAt)).get(15, TimeUnit.SECONDS);
        capturePending = false;
        return "사건 " + eventId + " — " + capture.optString("message") + "\n서버 전송은 별도로 진행됩니다. 보호자 확인을 선택해주세요.";
    }
    private String confirm(String choice) throws Exception {
        if (eventId <= 0) return "먼저 사건을 생성해주세요.";
        ApiClient.request(base, "POST", "/events/" + eventId + "/confirmation", new JSONObject().put("confirmation", choice));
        return "최초 확인 저장: " + choice + "\n사건 " + eventId;
    }
    private String eventStatus() throws Exception {
        if (eventId <= 0) return "조회할 사건이 없습니다.";
        JSONObject result = ApiClient.request(base, "GET", "/events/" + eventId, null);
        JSONObject recording = result.optJSONObject("incidentAudio");
        return "사건 " + eventId + "\n처리 상태: " + result.optString("status")
                + "\n녹음: " + (recording == null ? "서버 도착 전" : recording.optString("status"))
                + "\n확인 결과: " + result.optString("initialConfirmation");
    }
    private String stop() throws Exception {
        requireSession();
        JSONObject stopped = watch().stop(sessionId).get(15, TimeUnit.SECONDS);
        if (!"STOPPED".equals(stopped.optString("status"))) return "워치 녹음 종료를 확인하지 못했습니다.";
        ApiClient.request(base, "PATCH", "/children/" + childId + "/sessions/" + sessionId + "/end", null);
        sessionId = 0; eventId = 0; capturePending = false;
        return "워치 녹음 종료와 서버 세션 종료를 확인했습니다.";
    }
    private void requireSession() { if (sessionId <= 0) throw new IllegalStateException("진행 중인 세션이 없습니다."); }
    private void persist() {
        preferences.edit().putLong("sessionId", sessionId).putLong("childId", childId).putString("base", base).putString("nodeId", nodeId)
                .putLong("epochAnchor", epochAnchor).putLong("elapsedAnchor", elapsedAnchor).putLong("uncertainty", uncertainty)
                .putLong("eventId", eventId).putString("detectedAt", detectedAt).putBoolean("capturePending", capturePending).apply();
    }
    private void pollCaptureRequest() throws Exception {
        if (!visible || sessionId <= 0 || base == null || base.isEmpty()) return;
        var requests = ApiClient.list(base, "/sessions/" + sessionId + "/capture-requests");
        if (requests.length() == 0 || !visible) return;
        JSONObject request = requests.getJSONObject(0);
        if (eventId == 0) {
            eventId = request.getLong("eventId"); detectedAt = request.getString("detectedAt"); persist();
        }
        var dispatcher = new DetectionCaptureDispatcher(
                (session, event, time) -> watch().onIncidentDetected(session, event, time).get(15, TimeUnit.SECONDS),
                (session, id, result) -> ApiClient.request(base, "POST", "/sessions/" + session + "/capture-requests/" + id + "/ack", result),
                new DetectionCaptureDispatcher.Store() {
                    public String get(String key) { return preferences.getString(key, null); }
                    public void put(String key, String value) {
                        if (!preferences.edit().putString(key, value).commit()) throw new IllegalStateException("CAPTURE_ACK_SAVE_FAILED");
                    }
                });
        String result = dispatcher.dispatch(sessionId, request);
        String label = "SIMULATION".equals(request.optString("origin")) ? "시연용 감지" : "스트레스 의심 감지";
        long selectedEvent = eventId;
        runOnUiThread(() -> { if (visible && !isDestroyed()) status.setText(label + " · 사건 " + request.optLong("eventId")
                + "\n녹음 확보: " + result + "\n현재 확인 버튼 대상: 사건 " + selectedEvent
                + "\n분석 전 보호자 최초 확인이 필요합니다."); });
    }
    @Override protected void onResume() { super.onResume(); visible = true; captureHandler.post(pollCaptures); }
    @Override protected void onPause() { visible = false; captureHandler.removeCallbacks(pollCaptures); super.onPause(); }
    @Override protected void onDestroy() { captureHandler.removeCallbacksAndMessages(null); io.shutdown(); super.onDestroy(); }
    private interface Action { String run() throws Exception; }
}
