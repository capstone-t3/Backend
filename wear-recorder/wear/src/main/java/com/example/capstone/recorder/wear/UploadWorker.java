package com.example.capstone.recorder.wear;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.work.*;
import com.example.capstone.recorder.core.MultipartUpload;
import com.example.capstone.recorder.core.UploadDecision;
import org.json.JSONObject;
import java.util.concurrent.TimeUnit;

public final class UploadWorker extends Worker {
    public UploadWorker(@NonNull Context context, @NonNull WorkerParameters parameters) { super(context, parameters); }
    static void enqueue(Context context, long session, long event) {
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(UploadWorker.class)
                .setInputData(new Data.Builder().putLong("sessionId", session).putLong("eventId", event).build())
                .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build();
        WorkManager.getInstance(context).enqueueUniqueWork("incident-" + session + "-" + event, ExistingWorkPolicy.KEEP, request);
    }
    @NonNull @Override public Result doWork() {
        long session = getInputData().getLong("sessionId", 0), event = getInputData().getLong("eventId", 0);
        Outbox outbox = new Outbox(getApplicationContext());
        JSONObject entry = null;
        try {
            entry = outbox.existing(session, event);
            if (entry == null) return Result.failure();
            if ("UPLOADED".equals(entry.optString("state"))) { outbox.audio(session, event).delete(); return Result.success(); }
            JSONObject metadata = new JSONObject().put("sessionId", session).put("recordingStartedAt", entry.getString("recordingStartedAt"))
                    .put("recordingEndedAt", entry.getString("recordingEndedAt"));
            String base = MultipartUpload.validateBaseUrl(entry.getString("backendUrl"), BuildConfig.DEBUG);
            int status = MultipartUpload.send(base, event, outbox.audio(session, event), metadata.toString());
            UploadDecision decision = UploadDecision.forResponse(status, getRunAttemptCount());
            if (decision == UploadDecision.SUCCESS) {
                entry.put("state", "UPLOADED").put("httpStatus", status); outbox.write(session, event, entry);
                outbox.audio(session, event).delete();
                return Result.success();
            }
            entry.put("httpStatus", status);
            if (decision == UploadDecision.FAILED) {
                entry.put("state", "FAILED"); outbox.write(session, event, entry); return Result.failure();
            }
        } catch (Exception ignored) { /* Keep the recording and retry boundedly. No raw audio/credentials in logs. */ }
        try {
            if (entry != null) { entry.put("state", getRunAttemptCount() >= 4 ? "FAILED" : "PENDING"); outbox.write(session, event, entry); }
        } catch (Exception ignored) { }
        return getRunAttemptCount() >= 4 ? Result.failure() : Result.retry();
    }
}
