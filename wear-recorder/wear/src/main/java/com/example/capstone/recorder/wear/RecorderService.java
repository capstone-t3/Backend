package com.example.capstone.recorder.wear;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.*;
import com.example.capstone.recorder.core.*;
import com.google.android.gms.wearable.Wearable;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class RecorderService extends Service {
    static final String ARM = "recorder.ARM", DISARM = "recorder.DISARM";
    private static final String CHANNEL = "observation-recording";
    static volatile RecorderService current;
    private final ExecutorService commands = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile AudioEngine engine;
    private volatile boolean armed;
    private volatile long sessionId;
    private volatile String lastError = "";
    private String owner, backendUrl;
    private Instant sessionStartedAt;
    private SessionClock clock;
    private PowerManager.WakeLock wakeLock;
    private final Runnable renew = new Runnable() {
        @Override public void run() {
            if (engine != null && engine.isRecording()) wakeLock.acquire(60_000L);
            handler.postDelayed(this, 30_000L);
        }
    };

    @Override public void onCreate() {
        super.onCreate(); current = this;
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "관찰 녹음 상태", NotificationManager.IMPORTANCE_LOW));
        wakeLock = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "capstone:observation-audio");
        wakeLock.setReferenceCounted(false);
        handler.post(renew);
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) { stopSelf(); return START_NOT_STICKY; }
        if (DISARM.equals(intent.getAction())) {
            commands.execute(() -> {
                long stoppedSession = sessionId;
                try { stopRecording(); rememberStopped(this, stoppedSession); }
                finally { armed = false; stopSelf(); }
            });
            return START_NOT_STICKY;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { stopSelf(); return START_NOT_STICKY; }
        try {
            startForeground(1, notification("스마트폰 관찰 시작 대기"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            armed = true; lastError = "";
            new Outbox(this).resumePending(this);
        } catch (SecurityException | IllegalStateException failure) {
            armed = false; lastError = "워치 화면에서 권한과 관찰 준비를 확인해주세요."; stopSelf();
        }
        return START_NOT_STICKY;
    }
    static void dispatch(String node, JSONObject request) {
        RecorderService service = current;
        if (service == null || !service.armed && !"STOP".equals(request.optString("type"))) {
            replyMissing(service, node, request); return;
        }
        service.commands.execute(() -> service.handle(node, request));
    }
    private static void replyMissing(RecorderService service, String node, JSONObject request) {
        // A listener must never attempt to bypass background microphone restrictions.
        if (service != null) service.reply(node, request, "NEEDS_WATCH_PREPARATION", "워치에서 관찰 준비를 켜주세요.", null);
    }
    private void handle(String node, JSONObject request) {
        try {
            String type = request.getString("type");
            long requestedSession = request.getLong("sessionId");
            if (requestedSession <= 0) throw new IllegalArgumentException("INVALID_SESSION");
            if ("START".equals(type)) {
                if (wasStopped(this, requestedSession)) throw new IllegalStateException("SESSION_ALREADY_STOPPED");
                if (engine != null && engine.isRecording()) {
                    if (sessionId != requestedSession || !node.equals(owner)) throw new IllegalStateException("ANOTHER_SESSION_IS_RECORDING");
                    reply(node, request, "RECORDING", "녹음 중", state()); return;
                }
                String url = MultipartUpload.validateBaseUrl(request.getString("backendUrl"), BuildConfig.DEBUG);
                SessionClock mapping = new SessionClock(request.getLong("anchorElapsedNanos"), request.getLong("anchorEpochMillis"),
                        request.getLong("clockUncertaintyMillis"));
                long anchorAge = SystemClock.elapsedRealtimeNanos() - mapping.anchorElapsedNanos();
                if (anchorAge < 0 || anchorAge > 30_000_000_000L || mapping.uncertaintyMillis > 5000) throw new IllegalArgumentException("CLOCK_SYNC_REQUIRED");
                sessionStartedAt = Instant.parse(request.getString("sessionStartedAt"));
                clock = mapping; owner = node; backendUrl = url; sessionId = requestedSession;
                engine = new AudioEngine(this, error -> commands.execute(() -> {
                    lastError = error; stopRecording(); updateNotification("녹음 중단: 워치를 확인해주세요.");
                }));
                wakeLock.acquire(60_000L);
                engine.start(); lastError = ""; updateNotification("최근 5분을 순환 녹음 중");
                reply(node, request, "RECORDING", "녹음 시작 확인", state());
            } else {
                if (sessionId != 0 && (requestedSession != sessionId || !node.equals(owner))) throw new IllegalStateException("SESSION_OR_PHONE_MISMATCH");
                if ("STOP".equals(type)) {
                    stopRecording(); rememberStopped(this, requestedSession); updateNotification("스마트폰 관찰 시작 대기");
                    reply(node, request, "STOPPED", "녹음 종료 확인", state());
                } else if ("CAPTURE".equals(type)) {
                    if (engine == null || !engine.isRecording() || requestedSession != sessionId) throw new IllegalStateException("NOT_RECORDING");
                    long eventId = request.getLong("eventId");
                    if (eventId <= 0) throw new IllegalArgumentException("INVALID_EVENT");
                    Instant detection = Instant.parse(request.getString("detectedAt"));
                    Outbox outbox = new Outbox(this);
                    JSONObject entry = outbox.existing(sessionId, eventId);
                    if (entry == null) {
                        long detectedNanos = clock.toElapsedNanos(detection.toEpochMilli());
                        long now = SystemClock.elapsedRealtimeNanos();
                        if (detectedNanos > now + Math.max(1_000, clock.uncertaintyMillis) * 1_000_000)
                            throw new IllegalArgumentException("DETECTION_CLOCK_MISMATCH");
                        PcmRingBuffer.Clip clip = engine.buffer.extractBefore(detectedNanos, now);
                        entry = outbox.save(sessionId, eventId, detection, backendUrl, owner, clip, clock, engine.timestampSource);
                    } else if (!detection.toString().equals(entry.getString("detectedAt"))) throw new IllegalArgumentException("EVENT_TIME_MISMATCH");
                    if (!"UPLOADED".equals(entry.optString("state"))) UploadWorker.enqueue(this, sessionId, eventId);
                    boolean partial = entry.optLong("missingBeforeMillis") > 0 || entry.optLong("missingAfterMillis") > 0;
                    reply(node, request, partial ? "CAPTURED_PARTIAL" : "CAPTURED", partial ? "확보 가능한 구간을 저장했습니다." : "사건 녹음을 저장했습니다.", entry);
                } else throw new IllegalArgumentException("UNKNOWN_COMMAND");
            }
        } catch (Exception error) {
            if ("START".equals(request.optString("type")) && engine != null && !engine.isRecording()) stopRecording();
            String code = error.getMessage();
            reply(node, request, "ERROR_COMMAND", code != null && code.matches("[A-Z0-9_]{1,64}") ? code : "워치 명령을 처리하지 못했습니다.", null);
        }
    }
    private synchronized void stopRecording() {
        AudioEngine active = engine; engine = null;
        if (active != null) active.stop();
        sessionId = 0;
        if (wakeLock.isHeld()) wakeLock.release();
    }
    JSONObject state() {
        JSONObject value = new JSONObject();
        try { value.put("armed", armed).put("recording", engine != null && engine.isRecording()).put("sessionId", sessionId)
                .put("error", lastError).put("pendingUploads", new Outbox(this).pendingCount()); }
        catch (Exception ignored) { }
        return value;
    }
    private Notification notification(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, WatchActivity.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, RecorderService.class).setAction(DISARM), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("관찰 녹음")
                .setContentText(text).setContentIntent(open).setOngoing(true).addAction(new Notification.Action.Builder(null, "녹음 중지", stop).build()).build();
    }
    private void updateNotification(String text) { getSystemService(NotificationManager.class).notify(1, notification(text)); }
    void reply(String node, JSONObject request, String status, String message, JSONObject details) {
        sendReply(this, node, request, status, message, details);
    }
    static void sendReply(Context context, String node, JSONObject request, String status, String message, JSONObject details) {
        try {
            JSONObject reply = new JSONObject().put("version", Protocol.VERSION).put("requestId", request.getString("requestId"))
                    .put("status", status).put("message", message);
            if (details != null) for (Iterator<String> keys = details.keys(); keys.hasNext();) { String key = keys.next(); reply.put(key, details.get(key)); }
            Wearable.getMessageClient(context).sendMessage(node, Protocol.REPLY, reply.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) { }
    }
    static boolean wasStopped(Context context, long id) {
        return context.getSharedPreferences("recorder", MODE_PRIVATE).getStringSet("stoppedSessions", Collections.emptySet()).contains(Long.toString(id));
    }
    static void rememberStopped(Context context, long id) {
        if (id <= 0) return;
        var preferences = context.getSharedPreferences("recorder", MODE_PRIVATE);
        TreeSet<Long> recent = new TreeSet<>();
        for (String value : preferences.getStringSet("stoppedSessions", Collections.emptySet())) {
            try { long parsed = Long.parseLong(value); if (parsed > 0) recent.add(parsed); } catch (NumberFormatException ignored) { }
        }
        recent.add(id);
        while (recent.size() > 100) recent.pollFirst();
        Set<String> previous = new HashSet<>(); for (Long value : recent) previous.add(value.toString());
        preferences.edit().putStringSet("stoppedSessions", previous).commit();
    }
    @Override public void onDestroy() {
        armed = false; current = null; handler.removeCallbacksAndMessages(null);
        stopRecording(); commands.shutdownNow(); super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
