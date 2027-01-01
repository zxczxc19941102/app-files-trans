package com.lan.filetransfer.core;

import java.net.*;
import java.util.*;

/** Publish both address sets as one immutable snapshot. */
public final class DestinationPolicy {
    private final boolean usb;
    private final Set<String> lan, rndis;
    public DestinationPolicy(boolean usb, Collection<String> lan, Collection<String> rndis) {
        this.usb = usb;
        this.lan = new HashSet<>(lan);
        this.rndis = new HashSet<>(rndis);
    }
    public boolean isRndis(InetAddress ip) { return usb && rndis.contains(ip.getHostAddress()); }
    public boolean allows(InetAddress ip) {
        if (ip.isLoopbackAddress()) return usb;
        return ip instanceof Inet4Address && ip.isSiteLocalAddress() &&
            (lan.contains(ip.getHostAddress()) || isRndis(ip));
    }
    static DestinationPolicy local() {
        List<String> lan = new ArrayList<>();
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces()))
                if (nic.isUp()) for (InetAddress ip : Collections.list(nic.getInetAddresses()))
                    if (LinkDisplayPolicy.eligible(nic.getName(),ip)) lan.add(ip.getHostAddress());
        } catch (SocketException | SecurityException ignored) { }
        return new DestinationPolicy(true,lan,Collections.emptyList());
    }
}
