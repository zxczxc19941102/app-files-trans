package com.lan.filetransfer.core.discovery;

/** Immutable UDP discovery configuration. */
public final class DiscoveryConfig {
    public final int discoveryPort, coapPort, targetPort, advertisedTcpPort, maxPeers;
    public final String bindAddress, localUdid, localName;
    public final long ttlMs;
    public final long capabilityBitmap;
    public final boolean advertiseSelf;

    public DiscoveryConfig(int discoveryPort, int coapPort, int targetPort, String bindAddress,
            String localUdid, String localName, int advertisedTcpPort, long ttlMs,
            int maxPeers, long capabilityBitmap, boolean advertiseSelf) {
        checkPort(discoveryPort); checkPort(coapPort); checkPort(targetPort); checkPort(advertisedTcpPort);
        if (bindAddress == null || bindAddress.trim().isEmpty()) throw new IllegalArgumentException("bindAddress required");
        if (localUdid == null || localUdid.trim().isEmpty()) throw new IllegalArgumentException("localUdid required");
        if (ttlMs < 1000 || maxPeers < 1 || maxPeers > 4096 || capabilityBitmap < 0 || capabilityBitmap > 0xffffffffL)
            throw new IllegalArgumentException("invalid discovery limits");
        this.discoveryPort=discoveryPort; this.coapPort=coapPort; this.targetPort=targetPort;
        this.bindAddress=bindAddress; this.localUdid=localUdid.trim(); this.localName=cleanName(localName);
        this.advertisedTcpPort=advertisedTcpPort; this.ttlMs=ttlMs; this.maxPeers=maxPeers;
        this.capabilityBitmap=capabilityBitmap; this.advertiseSelf=advertiseSelf;
    }
    public static DiscoveryConfig defaults(String udid, String name) {
        return new DiscoveryConfig(5684,5684,5684,"0.0.0.0",udid,name,12123,15000,64,455,false);
    }
    private static void checkPort(int p) { if (p < 1 || p > 65535) throw new IllegalArgumentException("port out of range"); }
    private static String cleanName(String n) {
        String value=n==null?"Android FileTransfer":n.replaceAll("[\\p{Cntrl}]", "").trim();
        if(value.isEmpty()) value="Android FileTransfer";
        return value.length()>60?value.substring(0,60):value;
    }
}
