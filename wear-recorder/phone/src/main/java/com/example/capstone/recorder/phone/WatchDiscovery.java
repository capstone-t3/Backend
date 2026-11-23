package com.example.capstone.recorder.phone;

import android.content.Context;
import com.example.capstone.recorder.core.Protocol;
import com.google.android.gms.wearable.CapabilityClient;
import com.google.android.gms.wearable.Wearable;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Finds reachable companion apps. No result here proves that OS pairing never happened. */
public final class WatchDiscovery {
    private WatchDiscovery() { }
    public static final class Device {
        public final String id, name;
        public final boolean nearby;
        public Device(String id, String name, boolean nearby) { this.id = id; this.name = name; this.nearby = nearby; }
    }
    public static final class Snapshot {
        public final int connectedDevices;
        public final List<Device> watches;
        public Snapshot(int connectedDevices, List<Device> watches) {
            this.connectedDevices = connectedDevices;
            this.watches = Collections.unmodifiableList(new ArrayList<>(watches));
        }
        public String guidance() {
            if (!watches.isEmpty()) return "워치를 선택하면 앱의 실제 응답을 확인합니다.";
            if (connectedDevices > 0) return "기기는 연결돼 있지만 관찰 워치 앱을 찾지 못했습니다. 앱 설치·패키지명·서명을 확인해주세요.";
            return "접속 가능한 기기를 찾지 못했습니다. 페어링과 기기 실행·연결 상태를 확인해주세요.";
        }
    }
    public static CompletableFuture<Snapshot> inspect(Context context) {
        Context app = context.getApplicationContext();
        CompletableFuture<Integer> connected = new CompletableFuture<>();
        CompletableFuture<List<Device>> compatible = new CompletableFuture<>();
        Wearable.getNodeClient(app).getConnectedNodes()
                .addOnSuccessListener(nodes -> connected.complete(nodes.size()))
                .addOnFailureListener(connected::completeExceptionally);
        Wearable.getCapabilityClient(app).getCapability(Protocol.CAPABILITY, CapabilityClient.FILTER_REACHABLE)
                .addOnSuccessListener(info -> {
                    List<Device> nodes = new ArrayList<>();
                    for (var node : info.getNodes()) nodes.add(new Device(node.getId(), node.getDisplayName(), node.isNearby()));
                    nodes.sort(Comparator.comparing((Device node) -> !node.nearby).thenComparing(node -> node.name).thenComparing(node -> node.id));
                    compatible.complete(nodes);
                }).addOnFailureListener(compatible::completeExceptionally);
        return connected.thenCombine(compatible, Snapshot::new);
    }
    public static Device select(List<Device> watches, String preferredId) {
        if (preferredId != null && !preferredId.isEmpty()) {
            for (Device device : watches) if (preferredId.equals(device.id)) return device;
            throw new IllegalStateException("선택한 워치에 연결할 수 없습니다. 워치 연결 화면에서 다시 확인해주세요.");
        }
        if (watches.isEmpty()) throw new IllegalStateException("연결된 관찰 워치 앱이 없습니다. 워치 연결·페어링을 확인해주세요.");
        if (watches.size() > 1) throw new IllegalStateException("워치 연결 화면에서 사용할 워치를 선택해주세요.");
        return watches.get(0);
    }
}
