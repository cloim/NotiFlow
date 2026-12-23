package com.cloimism.notiflow.adbprobe;

import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * API 31~33용 일회성 탐색. 요청마다 새로 discoverServices를 시작하고 결과를 저장하지 않는다.
 * 해석된 주소가 자기 Wi-Fi 주소일 때만 후보로 인정하고, 같은 요청 안에서 다시 해석해 값이 같고
 * 그 포트로 TCP 연결이 되는 경우에만 돌려준다.
 */
final class LegacyScanner {
    interface Callback { void done(Integer port, String reason); }

    private static final String SERVICE_TYPE = "_adb-tls-connect._tcp";
    private static final long DISCOVER_MS = 3500;
    private final NsdManager nsd;
    private final Handler main = new Handler(Looper.getMainLooper());

    LegacyScanner(NsdManager nsd) { this.nsd = nsd; }

    void scan(final Set<InetAddress> own, final Callback callback) {
        final Run run = new Run(own, callback);
        run.start();
    }

    private final class Run implements NsdManager.DiscoveryListener {
        private final Set<InetAddress> own;
        private final Callback callback;
        private final Set<String> names = new LinkedHashSet<>();
        private final ArrayDeque<NsdServiceInfo> queue = new ArrayDeque<>();
        private final Set<Integer> ports = new HashSet<>();
        private boolean resolving;
        private boolean finished;
        private boolean discoveryActive;

        Run(Set<InetAddress> own, Callback callback) {
            this.own = own;
            this.callback = callback;
        }

        void start() {
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, this);
            main.postDelayed(this::finishDiscovery, DISCOVER_MS);
        }

        private void finishDiscovery() {
            if (finished) return;
            finished = true;
            if (discoveryActive) {
                try { nsd.stopServiceDiscovery(this); } catch (IllegalArgumentException ignored) { }
            }
            // 큐에 남은 해석이 끝날 때까지 잠시 기다린 뒤 판정한다.
            main.postDelayed(this::verify, resolving || !queue.isEmpty() ? 1500 : 0);
        }

        private void verify() {
            Set<Integer> candidates = new HashSet<>(ports);
            if (candidates.size() != 1) {
                callback.done(null, candidates.isEmpty() ? "none" : "ambiguous");
                return;
            }
            final int port = candidates.iterator().next();
            new Thread(() -> {
                boolean ok = false;
                for (InetAddress address : own) {
                    if (address.isLinkLocalAddress() || address.isLoopbackAddress()) continue;
                    try (Socket socket = new Socket()) {
                        socket.connect(new InetSocketAddress(address, port), 800);
                        ok = true;
                        break;
                    } catch (Exception ignored) { }
                }
                final boolean verified = ok;
                main.post(() -> callback.done(verified ? port : null, verified ? "tcp_ok" : "tcp_failed"));
            }).start();
        }

        private void pump() {
            if (resolving || queue.isEmpty()) return;
            resolving = true;
            NsdServiceInfo service = queue.poll();
            nsd.resolveService(service, new NsdManager.ResolveListener() {
                @Override public void onResolveFailed(NsdServiceInfo info, int errorCode) {
                    resolving = false;
                    pump();
                }

                @Override public void onServiceResolved(NsdServiceInfo info) {
                    resolving = false;
                    InetAddress host = info.getHost();
                    int port = info.getPort();
                    if (host != null && own.contains(host) && port > 0 && port <= 65535) ports.add(port);
                    pump();
                }
            });
        }

        @Override public void onDiscoveryStarted(String type) { discoveryActive = true; }
        @Override public void onStartDiscoveryFailed(String type, int errorCode) {
            if (finished) return;
            finished = true;
            callback.done(null, "discovery_failed_" + errorCode);
        }
        @Override public void onStopDiscoveryFailed(String type, int errorCode) { }
        @Override public void onDiscoveryStopped(String type) { discoveryActive = false; }

        @Override public void onServiceFound(NsdServiceInfo service) {
            if (finished || !names.add(service.getServiceName())) return;
            queue.add(service);
            pump();
        }

        @Override public void onServiceLost(NsdServiceInfo service) {
            // 일회성 탐색에서는 사라진 서비스의 이전 해석값을 쓰지 않는다.
            names.remove(service.getServiceName());
        }
    }
}
