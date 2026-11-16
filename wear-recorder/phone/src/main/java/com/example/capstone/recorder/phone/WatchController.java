package com.example.capstone.recorder.phone;

import android.content.Context;
import android.net.Uri;
import android.os.SystemClock;
import com.example.capstone.recorder.core.Protocol;
import com.example.capstone.recorder.core.SessionClock;
import com.google.android.gms.wearable.*;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;

/** Android host-app integration. Futures complete only on watch ACK, not sendMessage success. */
public final class WatchController {
    private static final Map<String, Pending> PENDING = new ConcurrentHashMap<>();
    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor();
    private final Context context;
    private final String nodeId;
    public WatchController(Context context, String nodeId) {
        this.context = context.getApplicationContext(); this.nodeId = nodeId;
    }
    public static CompletableFuture<String> findSingleWatch(Context context) {
        CompletableFuture<String> result = new CompletableFuture<>();
        Wearable.getCapabilityClient(context).getCapability(Protocol.CAPABILITY, CapabilityClient.FILTER_REACHABLE)
                .addOnSuccessListener(info -> {
                    Set<Node> nodes = info.getNodes();
                    if (nodes.size() != 1) result.completeExceptionally(new IllegalStateException(nodes.isEmpty() ? "연결된 워치 앱이 없습니다." : "사용할 워치를 선택해야 합니다."));
                    else result.complete(nodes.iterator().next().getId());
                }).addOnFailureListener(result::completeExceptionally);
        return result;
    }
    public CompletableFuture<JSONObject> status() { return rpc(command("STATUS"), false); }

    public CompletableFuture<JSONObject> start(long sessionId, Instant startedAt, String backendUrl,
            long phoneAnchorElapsedNanos, long serverAnchorEpochMillis, long serverUncertaintyMillis) {
        if (sessionId <= 0) throw new IllegalArgumentException("sessionId");
        return status().thenCompose(state -> {
            if (!state.optBoolean("armed")) return failed("워치에서 관찰 준비를 켜주세요.");
            JSONObject sync = command("SYNC");
            long sent = SystemClock.elapsedRealtimeNanos();
            long epochAtSend = serverAnchorEpochMillis + (sent - phoneAnchorElapsedNanos) / 1_000_000;
            return rpc(sync, false).thenCompose(reply -> {
                long received = SystemClock.elapsedRealtimeNanos();
                SessionClock clock = SessionClock.synchronizedClock(sent, received, reply.optLong("receivedNanos"),
                        reply.optLong("repliedNanos"), epochAtSend, serverUncertaintyMillis);
                JSONObject start = command("START");
                put(start, "sessionId", sessionId); put(start, "sessionStartedAt", startedAt.toString());
                put(start, "backendUrl", backendUrl); put(start, "anchorElapsedNanos", clock.anchorElapsedNanos());
                put(start, "anchorEpochMillis", clock.anchorEpochMillis()); put(start, "clockUncertaintyMillis", clock.uncertaintyMillis);
                return rpc(start, false).thenApply(startReply -> {
                    if (!"RECORDING".equals(startReply.optString("status")) || !startReply.optBoolean("recording")
                            || !startReply.optBoolean("replaying") || startReply.optString("sensorStreamId").isEmpty())
                        throw new CompletionException(new IllegalStateException("워치의 녹음·WESAD 재생 시작을 확인하지 못했습니다."));
                    return startReply;
                });
            });
        });
    }
    /** Call with the server's event ID and mapped detection UTC, not notification receipt time. */
    public CompletableFuture<JSONObject> onIncidentDetected(long sessionId, long eventId, Instant detectedAt) {
        if (sessionId <= 0 || eventId <= 0) throw new IllegalArgumentException("Invalid event/session ID");
        JSONObject command = command("CAPTURE");
        put(command, "sessionId", sessionId); put(command, "eventId", eventId); put(command, "detectedAt", detectedAt.toString());
        return rpc(command, false);
    }
    public CompletableFuture<JSONObject> stop(long sessionId) {
        if (sessionId <= 0) throw new IllegalArgumentException("Invalid session ID");
        JSONObject stop = command("STOP"); put(stop, "sessionId", sessionId);
        return rpc(stop, true).thenApply(reply -> {
            Wearable.getDataClient(context).deleteDataItems(Uri.parse("wear://*" + Protocol.STOP + sessionId));
            return reply;
        });
    }
    private CompletableFuture<JSONObject> rpc(JSONObject command, boolean durableStop) {
        String id = command.optString("requestId");
        CompletableFuture<JSONObject> result = new CompletableFuture<>();
        PENDING.put(id, new Pending(nodeId, result));
        TIMER.schedule(() -> {
            Pending pending = PENDING.remove(id);
            if (pending != null) pending.future.completeExceptionally(new TimeoutException("워치 응답을 확인하지 못했습니다. 연결 상태를 확인해주세요."));
        }, 10, TimeUnit.SECONDS);
        if (durableStop) {
            PutDataMapRequest item = PutDataMapRequest.create(Protocol.STOP + command.optLong("sessionId"));
            item.getDataMap().putString("command", command.toString());
            Wearable.getDataClient(context).putDataItem(item.asPutDataRequest().setUrgent());
        }
        Wearable.getMessageClient(context).sendMessage(nodeId, Protocol.COMMAND, command.toString().getBytes(StandardCharsets.UTF_8))
                .addOnFailureListener(error -> {
                    Pending pending = PENDING.remove(id);
                    if (pending != null) pending.future.completeExceptionally(error);
                });
        return result;
    }
    static void deliver(String source, JSONObject reply) {
        String id = reply.optString("requestId");
        Pending pending = PENDING.get(id);
        if (pending == null || !pending.nodeId.equals(source) || reply.optInt("version") != Protocol.VERSION) return;
        PENDING.remove(id);
        if (reply.optString("status").startsWith("ERROR") || reply.optString("status").equals("NEEDS_WATCH_PREPARATION"))
            pending.future.completeExceptionally(new IllegalStateException(reply.optString("message", reply.optString("status"))));
        else pending.future.complete(reply);
    }
    private static JSONObject command(String type) {
        JSONObject json = new JSONObject(); put(json, "version", Protocol.VERSION);
        put(json, "requestId", UUID.randomUUID().toString()); put(json, "type", type); return json;
    }
    private static void put(JSONObject json, String key, Object value) {
        try { json.put(key, value); } catch (org.json.JSONException error) { throw new IllegalArgumentException(error); }
    }
    private static <T> CompletableFuture<T> failed(String message) {
        CompletableFuture<T> result = new CompletableFuture<>(); result.completeExceptionally(new IllegalStateException(message)); return result;
    }
    private static final class Pending {
        final String nodeId; final CompletableFuture<JSONObject> future;
        Pending(String nodeId, CompletableFuture<JSONObject> future) { this.nodeId = nodeId; this.future = future; }
    }
}
