package com.lan.filetransfer.core.discovery;

/** Immutable accepted discovery peer and its raw, bounded payload. */
public final class DeviceRecord {
    public final String udid,ip,deviceName,rawJsonCompact,serviceData,extendServiceData;
    public final int tcpPort,effectiveType,mode;
    public final long firstCap,firstSeenMs,lastSeenMs;
    public final boolean acceptsDeclared,isMock;
    public final ModelNameResolver.ModelInfo modelInfo;
    DeviceRecord(String udid,String ip,int tcpPort,String deviceName,int effectiveType,int mode,long firstCap,
            boolean acceptsDeclared,String serviceData,String extendServiceData,String raw,long firstSeen,long lastSeen,
            boolean isMock,ModelNameResolver.ModelInfo modelInfo) {
        this.udid=udid;this.ip=ip;this.tcpPort=tcpPort;this.deviceName=deviceName;this.effectiveType=effectiveType;
        this.mode=mode;this.firstCap=firstCap;this.acceptsDeclared=acceptsDeclared;this.serviceData=serviceData;
        this.extendServiceData=extendServiceData;this.rawJsonCompact=raw;this.firstSeenMs=firstSeen;this.lastSeenMs=lastSeen;this.isMock=isMock;this.modelInfo=modelInfo;
    }
    public DeviceRecord withMock(boolean mock){return new DeviceRecord(udid,ip,tcpPort,deviceName,effectiveType,mode,firstCap,acceptsDeclared,serviceData,extendServiceData,rawJsonCompact,firstSeenMs,lastSeenMs,mock,modelInfo);}
    public String key(){return "u:"+udid;}
}
