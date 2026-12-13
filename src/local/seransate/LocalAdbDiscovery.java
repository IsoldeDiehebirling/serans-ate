// SPDX-License-Identifier: Apache-2.0
// Local DNS-SD discovery adapted from Shizuku's AdbMdns.kt.
package local.seransate;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

final class LocalAdbDiscovery implements NsdManager.DiscoveryListener, NsdManager.ResolveListener {
    static final String CONNECT = "_adb-tls-connect._tcp";
    static final String PAIRING = "_adb-tls-pairing._tcp";
    private final NsdManager manager;
    private final CountDownLatch result = new CountDownLatch(1);
    private final ArrayDeque<NsdServiceInfo> candidates = new ArrayDeque<>();
    private final Set<InetAddress> localAddresses;
    private final List<NsdManager.ServiceInfoCallback> observations = new ArrayList<>();
    private volatile int port;
    private boolean resolving;
    private boolean closed;

    private LocalAdbDiscovery(NsdManager manager, Set<InetAddress> localAddresses) {
        this.manager = manager;
        this.localAddresses = localAddresses;
    }

    static int find(Context context, String type, int timeoutMillis) throws InterruptedException {
        NsdManager manager = context.getSystemService(NsdManager.class);
        if (manager == null) {
            return 0;
        }
        LocalAdbDiscovery discovery = new LocalAdbDiscovery(manager, localAddresses(context));
        manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, discovery);
        try {
            discovery.result.await(timeoutMillis, TimeUnit.MILLISECONDS);
            return discovery.port;
        } finally {
            discovery.stop();
        }
    }

    private void stop() {
        synchronized (this) {
            closed = true;
            candidates.clear();
            if (Build.VERSION.SDK_INT >= 34) {
                for (NsdManager.ServiceInfoCallback observation : observations) {
                    try {
                        manager.unregisterServiceInfoCallback(observation);
                    } catch (IllegalArgumentException ignored) {
                        // A registration failure can already have removed the callback.
                    }
                }
                observations.clear();
            }
        }
        try {
            manager.stopServiceDiscovery(this);
        } catch (IllegalArgumentException ignored) {
            // Android may already have unregistered discovery on failure.
        }
    }

    @Override public void onDiscoveryStarted(String type) { }
    @Override public void onStopDiscoveryFailed(String type, int reason) { }
    @Override public void onServiceLost(NsdServiceInfo service) { }

    @Override
    public void onStartDiscoveryFailed(String type, int reason) {
        result.countDown();
    }

    @Override
    public void onDiscoveryStopped(String type) {
        result.countDown();
    }

    @Override
    public synchronized void onServiceFound(NsdServiceInfo service) {
        if (closed || port != 0 || accept(service)) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 34 && observations.size() < 16) {
            observe(service);
        } else if (Build.VERSION.SDK_INT < 34 && candidates.size() < 64) {
            candidates.addLast(service);
            resolveNext();
        }
    }

    @android.annotation.TargetApi(34)
    private void observe(NsdServiceInfo service) {
        NsdManager.ServiceInfoCallback callback = new NsdManager.ServiceInfoCallback() {
            @Override public void onServiceInfoCallbackRegistrationFailed(int errorCode) { }
            @Override public void onServiceLost() { }
            @Override public void onServiceInfoCallbackUnregistered() { }

            @Override public void onServiceUpdated(NsdServiceInfo info) {
                synchronized (LocalAdbDiscovery.this) {
                    if (!closed && port == 0) {
                        accept(info);
                    }
                }
            }
        };
        try {
            manager.registerServiceInfoCallback(service, Runnable::run, callback);
            observations.add(callback);
        } catch (IllegalArgumentException unavailable) {
            candidates.addLast(service);
            resolveNext();
        }
    }

    @Override
    public synchronized void onResolveFailed(NsdServiceInfo service, int reason) {
        resolving = false;
        resolveNext();
    }

    @Override
    public synchronized void onServiceResolved(NsdServiceInfo service) {
        resolving = false;
        if (closed || port != 0) {
            return;
        }
        if (!accept(service)) {
            resolveNext();
        }
    }

    private boolean accept(NsdServiceInfo service) {
        int resolvedPort = service.getPort();
        if (resolvedPort < 1 || resolvedPort > 65535 || !isLocal(service)) {
            return false;
        }
        port = resolvedPort;
        result.countDown();
        return true;
    }

    private void resolveNext() {
        if (!closed && !resolving && !candidates.isEmpty()) {
            resolving = true;
            try {
                manager.resolveService(candidates.remove(), this);
            } catch (IllegalArgumentException invalid) {
                resolving = false;
            }
        }
    }

    private boolean isLocal(NsdServiceInfo service) {
        List<InetAddress> addresses = Build.VERSION.SDK_INT >= 34
                ? service.getHostAddresses() : Collections.singletonList(service.getHost());
        for (InetAddress address : addresses) {
            if (localAddresses.contains(address)) {
                return true;
            }
        }
        return localAddresses.contains(service.getHost());
    }

    private static Set<InetAddress> localAddresses(Context context) {
        Set<InetAddress> addresses = new HashSet<>();
        ConnectivityManager connectivity = context.getSystemService(ConnectivityManager.class);
        if (connectivity != null) {
            for (Network network : connectivity.getAllNetworks()) {
                LinkProperties properties = connectivity.getLinkProperties(network);
                if (properties != null) {
                    for (LinkAddress link : properties.getLinkAddresses()) {
                        addresses.add(link.getAddress());
                    }
                }
            }
        }
        try {
            for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                addresses.addAll(Collections.list(network.getInetAddresses()));
            }
        } catch (SocketException ignored) {
            // LinkProperties still represent the visible Android interfaces.
        }
        addresses.removeIf(address -> address.isAnyLocalAddress() || address.isMulticastAddress());
        return addresses;
    }
}
