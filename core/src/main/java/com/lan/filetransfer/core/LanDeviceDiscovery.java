package com.lan.filetransfer.core;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/** Best-effort, bounded UDP broadcast discovery for other running app instances on the LAN. */
public final class LanDeviceDiscovery implements AutoCloseable {
    public static final int PORT = 12124;
    public static final long PEER_TTL_MS = 5500;
    private static final int MAX_PACKET_BYTES = 512;
    private static final long ANNOUNCE_INTERVAL_MS = 1000;

    public static final class Peer {
        public final String id;
        public final String deviceName;
        public final String address;
        public final int port;
        public final long lastSeen;
        private Peer(String id, String name, String address, int port, long lastSeen) {
            this.id = id; this.deviceName = name; this.address = address; this.port = port; this.lastSeen = lastSeen;
        }
        public Map<String,Object> json() {
            return TransferServer.map("id", id, "deviceName", deviceName, "address", address,
                "port", port, "lastSeen", lastSeen);
        }
    }

    /** Protocol parser and expiring peer set are separated for deterministic JVM tests. */
    public static final class Registry {
        private final String ownId;
        private final LongSupplier clock;
        private final Map<String,Peer> peers = new LinkedHashMap<>();
        public Registry(String ownId, LongSupplier clock) { this.ownId = ownId; this.clock = clock; }
        public synchronized boolean accept(byte[] bytes, int length, String address) {
            if (bytes == null || length <= 0 || length > bytes.length || length > MAX_PACKET_BYTES || address == null || !validIpv4(address)) return false;
            String text = new String(bytes, 0, length, StandardCharsets.UTF_8);
            String[] fields = text.split("\\t", -1);
            if (fields.length != 4 || !fields[0].equals("LFT1") || !fields[1].matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")) return false;
            if (fields[1].equalsIgnoreCase(ownId) || !fields[2].equals("12123")) return false;
            final String name;
            try { name = new String(Base64.getUrlDecoder().decode(fields[3]), StandardCharsets.UTF_8); }
            catch (IllegalArgumentException error) { return false; }
            String clean = cleanName(name);
            if (clean.isEmpty()) return false;
            long now = clock.getAsLong();
            peers.put(fields[1].toLowerCase(java.util.Locale.ROOT), new Peer(fields[1], clean, address, 12123, now));
            while (peers.size() > 128) peers.remove(peers.keySet().iterator().next());
            return true;
        }
        public synchronized List<Peer> snapshot() {
            long now = clock.getAsLong();
            peers.values().removeIf(peer -> now - peer.lastSeen > PEER_TTL_MS);
            return Collections.unmodifiableList(new ArrayList<>(peers.values()));
        }
        private static String cleanName(String value) {
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < value.length() && out.length() < 80; i++) {
                char c = value.charAt(i);
                if (!Character.isISOControl(c)) out.append(c);
            }
            return out.toString().trim();
        }
        private static boolean validIpv4(String value) {
            String[] parts = value.split("\\.", -1);
            if (parts.length != 4) return false;
            int[] octets = new int[4];
            try { for (int i=0;i<4;i++) { if(parts[i].isEmpty() || parts[i].length()>3)return false; octets[i]=Integer.parseInt(parts[i]); if(octets[i]<0||octets[i]>255)return false; } }
            catch (NumberFormatException error) { return false; }
            return octets[0] != 0 && octets[0] != 127 && octets[0] < 224
                && !(octets[0] == 169 && octets[1] == 254);
        }
    }

    private final String id = UUID.randomUUID().toString();
    private final String deviceName;
    private final Registry registry = new Registry(id, System::currentTimeMillis);
    private final AtomicBoolean active = new AtomicBoolean();
    private volatile DatagramSocket socket;
    private Thread receiver;
    private Thread announcer;
    public LanDeviceDiscovery(String deviceName) { this.deviceName = deviceName == null ? "Android device" : deviceName.trim(); }

    public synchronized void start() throws SocketException {
        if (active.get()) return;
        DatagramSocket candidate = new DatagramSocket(null);
        try {
            candidate.setReuseAddress(true);
            candidate.setBroadcast(true);
            candidate.setSoTimeout(750);
            candidate.bind(new java.net.InetSocketAddress(PORT));
        } catch (SocketException error) { candidate.close(); throw error; }
        socket = candidate;
        active.set(true);
        receiver = new Thread(this::receiveLoop, "lan-device-discovery-rx");
        announcer = new Thread(this::announceLoop, "lan-device-discovery-tx");
        receiver.setDaemon(true); announcer.setDaemon(true);
        receiver.start(); announcer.start();
    }
    public boolean isRunning() { return active.get() && socket != null && !socket.isClosed(); }
    public List<Map<String,Object>> devices() {
        List<Map<String,Object>> result = new ArrayList<>();
        for (Peer peer : registry.snapshot()) result.add(peer.json());
        return result;
    }
    private void receiveLoop() {
        byte[] bytes = new byte[MAX_PACKET_BYTES];
        while (active.get()) {
            DatagramSocket current = socket;
            if (current == null || current.isClosed()) return;
            DatagramPacket packet = new DatagramPacket(bytes, bytes.length);
            try { current.receive(packet); registry.accept(packet.getData(), packet.getLength(), packet.getAddress().getHostAddress()); }
            catch (java.net.SocketTimeoutException ignored) { /* Periodically re-check service shutdown. */ }
            catch (SocketException error) { if (active.get()) continue; return; }
            catch (Exception ignored) { /* An invalid LAN datagram cannot stop local transfer service. */ }
        }
    }
    private void announceLoop() {
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(deviceName.getBytes(StandardCharsets.UTF_8));
        byte[] data = ("LFT1\t" + id + "\t12123\t" + encoded).getBytes(StandardCharsets.UTF_8);
        while (active.get()) {
            DatagramSocket current = socket;
            if (current == null || current.isClosed()) return;
            try {
                Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
                if (interfaces != null) while (interfaces.hasMoreElements()) {
                    NetworkInterface network = interfaces.nextElement();
                    if (!network.isUp() || network.isLoopback() || network.isVirtual()) continue;
                    for (InterfaceAddress bound : network.getInterfaceAddresses()) {
                        InetAddress broadcast = bound.getBroadcast();
                        if (!(broadcast instanceof Inet4Address) || bound.getAddress().isLoopbackAddress()) continue;
                        current.send(new DatagramPacket(data, data.length, broadcast, PORT));
                    }
                }
            } catch (Exception ignored) { /* No broadcast-capable interface is a normal no-peer state. */ }
            try { Thread.sleep(ANNOUNCE_INTERVAL_MS); }
            catch (InterruptedException error) { Thread.currentThread().interrupt(); return; }
        }
    }
    @Override public synchronized void close() {
        if (!active.getAndSet(false)) return;
        DatagramSocket current = socket; socket = null;
        if (current != null) current.close();
        if (receiver != null) receiver.interrupt();
        if (announcer != null) announcer.interrupt();
        receiver = null; announcer = null;
    }
}
