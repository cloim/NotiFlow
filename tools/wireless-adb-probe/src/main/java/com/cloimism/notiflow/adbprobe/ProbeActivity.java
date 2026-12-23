package com.cloimism.notiflow.adbprobe;

import android.app.Activity;
import android.app.KeyguardManager;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import android.widget.TextView;

import java.net.InetAddress;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ProbeActivity extends Activity {
    private static final String TAG = "NotiFlowAdbProbe";
    private static final String SERVICE_TYPE = "_adb-tls-connect._tcp";
    private final Map<Network, Set<InetAddress>> wifiLinks = new LinkedHashMap<>();
    private ConnectivityManager connectivity;
    private NsdManager nsd;
    private KeyguardManager keyguard;
    private PowerManager power;
    private TextView status;
    private Discovery discovery;
    private Integer currentPort;
    private Integer lastPort;
    private boolean monitoring;

    private final ConnectivityManager.NetworkCallback wifi = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onLinkPropertiesChanged(Network network, LinkProperties properties) {
            if (!monitoring) return;
            Set<InetAddress> addresses = new HashSet<>();
            for (LinkAddress link : properties.getLinkAddresses()) {
                addresses.add(link.getAddress());
            }
            if (addresses.isEmpty()) wifiLinks.remove(network);
            else wifiLinks.put(network, addresses);
            updateDiscovery();
        }

        @Override
        public void onLost(Network network) {
            if (!monitoring) return;
            wifiLinks.remove(network);
            updateDiscovery();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        connectivity = getSystemService(ConnectivityManager.class);
        nsd = getSystemService(NsdManager.class);
        keyguard = getSystemService(KeyguardManager.class);
        power = getSystemService(PowerManager.class);
        status = new TextView(this);
        int padding = (int) (24 * getResources().getDisplayMetrics().density);
        status.setPadding(padding, padding * 2, padding, padding);
        status.setTextSize(20);
        setContentView(status);
        show("Wi-Fi 연결 대기");
        monitoring = true;
        if (android.os.Build.VERSION.SDK_INT < 34) {
            legacy = new LegacyScanner(nsd);
            legacyHandler.post(legacyTick);
        }
        connectivity.registerNetworkCallback(new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(),
                wifi, new Handler(Looper.getMainLooper()));
    }

    @Override
    protected void onDestroy() {
        monitoring = false;
        legacyHandler.removeCallbacksAndMessages(null);
        connectivity.unregisterNetworkCallback(wifi);
        stopDiscovery();
        super.onDestroy();
    }

    private final Runnable legacyTick = new Runnable() {
        @Override public void run() {
            if (!monitoring) return;
            Map.Entry<Network, Set<InetAddress>> link = wifiLinks.entrySet().stream().findFirst().orElse(null);
            if (link == null) {
                updatePort(null);
                show("Wi-Fi 연결 대기");
                legacyHandler.postDelayed(this, 3000);
                return;
            }
            final long started = android.os.SystemClock.elapsedRealtime();
            legacy.scan(link.getValue(), (port, reason) -> {
                Log.i(TAG, "legacy_scan reason=" + reason + " elapsedMs="
                        + (android.os.SystemClock.elapsedRealtime() - started)
                        + " interactive=" + power.isInteractive() + " locked=" + keyguard.isDeviceLocked());
                updatePort(port);
                legacyHandler.postDelayed(this, 1500);
            });
        }
    };
    private final Handler legacyHandler = new Handler(Looper.getMainLooper());
    private LegacyScanner legacy;

    private void updateDiscovery() {
        if (android.os.Build.VERSION.SDK_INT < 34) return;
        Map.Entry<Network, Set<InetAddress>> link = wifiLinks.entrySet().stream().findFirst().orElse(null);
        if (link == null) {
            stopDiscovery();
            show("Wi-Fi 연결 대기");
            return;
        }
        if (discovery != null && discovery.network.equals(link.getKey())
                && discovery.addresses.equals(link.getValue())) return;
        stopDiscovery();
        discovery = new Discovery(link.getKey(), link.getValue());
        show("자기 기기의 무선 디버깅 서비스 검색 중");
        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD,
                discovery.network, getMainExecutor(), discovery);
    }

    private void stopDiscovery() {
        Discovery stopped = discovery;
        discovery = null;
        if (stopped != null) {
            stopped.clearCandidates();
            try {
                nsd.stopServiceDiscovery(stopped);
            } catch (IllegalArgumentException alreadyStopped) {
                // NSD may unregister before the failure callback reaches this activity.
            }
        }
        updatePort(null);
    }

    private void updatePort(Integer port) {
        if (Objects.equals(port, currentPort)) return;
        if (currentPort != null) record("port_invalidated");
        currentPort = port;
        if (port != null) {
            record(lastPort == null ? "port_first" : port.equals(lastPort) ? "port_seen_again" : "port_changed");
            lastPort = port;
        }
        show(port == null ? "현재 포트 없음" : "현재 연결 포트: " + port);
    }

    private void show(String message) {
        status.setText("NotiFlow ADB Probe\n\n" + message);
    }

    private void record(String event) {
        Log.i(TAG, event + " interactive=" + power.isInteractive()
                + " locked=" + keyguard.isDeviceLocked());
    }

    private final class Discovery implements NsdManager.DiscoveryListener {
        private final Network network;
        private final Set<InetAddress> addresses;
        private final Map<String, Candidate> candidates = new LinkedHashMap<>();

        Discovery(Network network, Set<InetAddress> addresses) {
            this.network = network;
            this.addresses = addresses;
        }

        @Override
        public void onDiscoveryStarted(String type) {
            if (discovery == this) record("discovery_started");
        }

        @Override
        public void onStartDiscoveryFailed(String type, int errorCode) {
            if (discovery != this) return;
            discovery = null;
            updatePort(null);
            record("discovery_failed code=" + errorCode);
            show("서비스 검색 실패: " + errorCode);
        }

        @Override
        public void onStopDiscoveryFailed(String type, int errorCode) {
            record("discovery_stop_failed code=" + errorCode);
        }

        @Override
        public void onDiscoveryStopped(String type) {}

        @Override
        public void onServiceFound(NsdServiceInfo service) {
            if (discovery != this || !network.equals(service.getNetwork())) return;
            String name = service.getServiceName();
            if (candidates.containsKey(name)) return;
            Candidate candidate = new Candidate(name);
            candidates.put(name, candidate);
            nsd.registerServiceInfoCallback(service, getMainExecutor(), candidate);
        }

        @Override
        public void onServiceLost(NsdServiceInfo service) {
            if (discovery != this) return;
            Candidate candidate = candidates.remove(service.getServiceName());
            if (candidate != null) {
                candidate.stop();
                publish();
            }
        }

        private void clearCandidates() {
            for (Candidate candidate : candidates.values()) candidate.stop();
            candidates.clear();
        }

        private void publish() {
            Set<Integer> ports = new HashSet<>();
            for (Candidate candidate : candidates.values()) {
                if (candidate.port != null) ports.add(candidate.port);
            }
            updatePort(ports.size() == 1 ? ports.iterator().next() : null);
        }

        private final class Candidate implements NsdManager.ServiceInfoCallback {
            private final String name;
            private Integer port;

            Candidate(String name) {
                this.name = name;
            }

            private boolean isCurrent() {
                return discovery == Discovery.this && candidates.get(name) == this;
            }

            private void stop() {
                try {
                    nsd.unregisterServiceInfoCallback(this);
                } catch (IllegalArgumentException alreadyUnregistered) {
                    // A queued registration failure may have already removed the listener.
                }
            }

            @Override
            public void onServiceInfoCallbackRegistrationFailed(int errorCode) {
                if (!isCurrent()) return;
                candidates.remove(name);
                publish();
                record("resolution_failed code=" + errorCode);
            }

            @Override
            public void onServiceUpdated(NsdServiceInfo service) {
                if (!isCurrent()) return;
                boolean isOwnAddress = network.equals(service.getNetwork())
                        && service.getHostAddresses().stream().anyMatch(addresses::contains);
                int resolvedPort = service.getPort();
                port = isOwnAddress && resolvedPort > 0 && resolvedPort <= 65535 ? resolvedPort : null;
                publish();
            }

            @Override
            public void onServiceLost() {
                if (!isCurrent()) return;
                port = null;
                publish();
            }

            @Override
            public void onServiceInfoCallbackUnregistered() {}
        }
    }
}
