package com.lan.filetransfer.core.discovery;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Objects;

/** IPv4 interface subnet with an explicitly calculated directed-broadcast address. */
public final class LanSubnet {
    public final String localIp, broadcastIp;
    public final int prefixLength;
    private final long network, mask;

    private LanSubnet(String ip,int prefix,long network,long mask,String broadcast) {
        this.localIp=ip; this.prefixLength=prefix; this.network=network; this.mask=mask; this.broadcastIp=broadcast;
    }
    public static LanSubnet create(String localIp,int prefixLength) {
        if(prefixLength<8||prefixLength>30) throw new IllegalArgumentException("prefix must be 8..30");
        long ip=parseIpv4(localIp); long mask=(0xffffffffL << (32-prefixLength)) & 0xffffffffL;
        long network=ip&mask; long broadcast=(network | (~mask & 0xffffffffL)) & 0xffffffffL;
        return new LanSubnet(toIpv4(ip),prefixLength,network,mask,toIpv4(broadcast));
    }
    public boolean containsIp(String ip) { try { return (parseIpv4(ip)&mask)==network; } catch(IllegalArgumentException e) { return false; } }
    public static long parseIpv4(String value) {
        if(value==null) throw new IllegalArgumentException("IPv4 required");
        String[] parts=value.split("\\.",-1); if(parts.length!=4) throw new IllegalArgumentException("invalid IPv4");
        long result=0; for(String part:parts) { if(part.isEmpty()||part.length()>3) throw new IllegalArgumentException("invalid IPv4"); int n=0; for(int i=0;i<part.length();i++){char c=part.charAt(i);if(c<'0'||c>'9')throw new IllegalArgumentException("invalid IPv4");n=n*10+c-'0';} if(n>255)throw new IllegalArgumentException("invalid IPv4"); result=(result<<8)|n; }
        return result;
    }
    public static String toIpv4(long value) { return ((value>>>24)&255)+"."+((value>>>16)&255)+"."+((value>>>8)&255)+"."+(value&255); }
    @Override public boolean equals(Object other) { if(!(other instanceof LanSubnet))return false;LanSubnet s=(LanSubnet)other;return prefixLength==s.prefixLength&&localIp.equals(s.localIp); }
    @Override public int hashCode() { return Objects.hash(localIp,prefixLength); }
    @Override public String toString(){return localIp+"/"+prefixLength+" broadcast="+broadcastIp;}
}
