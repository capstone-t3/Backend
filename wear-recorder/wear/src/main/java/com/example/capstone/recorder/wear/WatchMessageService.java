package com.example.capstone.recorder.wear;

import android.content.Intent;
import com.example.capstone.recorder.core.Protocol;
import com.google.android.gms.wearable.*;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;

public final class WatchMessageService extends WearableListenerService {
    @Override public void onMessageReceived(MessageEvent event) {
        if (!Protocol.COMMAND.equals(event.getPath()) || event.getData().length > 16_384) return;
        try { receive(event.getSourceNodeId(), new JSONObject(new String(event.getData(), StandardCharsets.UTF_8))); }
        catch (Exception ignored) { }
    }
    @Override public void onDataChanged(DataEventBuffer events) {
        for (DataEvent event : events) {
            if (event.getType() != DataEvent.TYPE_CHANGED || !event.getDataItem().getUri().getPath().startsWith(Protocol.STOP)) continue;
            try {
                String command = DataMapItem.fromDataItem(event.getDataItem()).getDataMap().getString("command");
                JSONObject value = new JSONObject(command);
                if ("STOP".equals(value.optString("type"))) receive(event.getDataItem().getUri().getHost(), value);
            } catch (Exception ignored) { }
        }
    }
    private void receive(String node, JSONObject request) throws Exception {
        if (request.optInt("version") != Protocol.VERSION) return;
        java.util.UUID.fromString(request.getString("requestId"));
        String type = request.getString("type");
        if ("SYNC".equals(type)) {
            long received = android.os.SystemClock.elapsedRealtimeNanos();
            JSONObject timing = new JSONObject().put("receivedNanos", received).put("repliedNanos", android.os.SystemClock.elapsedRealtimeNanos());
            RecorderService.sendReply(this, node, request, "SYNCED", "시각 동기화 응답", timing); return;
        }
        RecorderService recorder = RecorderService.current;
        if ("STATUS".equals(type)) {
            JSONObject state = recorder == null ? new JSONObject().put("armed", false).put("recording", false).put("sessionId", 0) : recorder.state();
            RecorderService.sendReply(this, node, request, "STATUS", "워치 상태", state); return;
        }
        if (recorder == null) {
            if ("STOP".equals(type)) {
                RecorderService.rememberStopped(this, request.getLong("sessionId"));
                RecorderService.sendReply(this, node, request, "STOPPED", "실행 중인 녹음이 없습니다.", null);
            } else RecorderService.sendReply(this, node, request, "NEEDS_WATCH_PREPARATION", "워치 앱을 열고 관찰 준비를 켜주세요.", null);
            return;
        }
        RecorderService.dispatch(node, request);
    }
}
