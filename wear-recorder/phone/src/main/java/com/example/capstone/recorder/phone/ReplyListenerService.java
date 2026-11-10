package com.example.capstone.recorder.phone;

import com.example.capstone.recorder.core.Protocol;
import com.google.android.gms.wearable.MessageEvent;
import com.google.android.gms.wearable.WearableListenerService;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;

public final class ReplyListenerService extends WearableListenerService {
    @Override public void onMessageReceived(MessageEvent event) {
        if (!Protocol.REPLY.equals(event.getPath()) || event.getData().length > 16_384) return;
        try { WatchController.deliver(event.getSourceNodeId(), new JSONObject(new String(event.getData(), StandardCharsets.UTF_8))); }
        catch (Exception ignored) { /* Reject malformed replies; do not log microphone data. */ }
    }
}
