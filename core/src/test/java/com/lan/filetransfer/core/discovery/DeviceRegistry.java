package com.lan.filetransfer.core.discovery;

import java.util.*;
import java.util.function.LongSupplier;

/** Thread-safe peer registry with deterministic TTL, merge, eviction and snapshot ordering. */
public final class DeviceRegistry {
    private final LongSupplier clock; private final long ttlMs; private final int maxPeers;
    private final Map<String,DeviceRecord> devices=new LinkedHashMap<>();
    public DeviceRegistry(LongSupplier clock,long ttlMs,int maxPeers){if(clock==null||ttlMs<1||maxPeers<1)throw new IllegalArgumentException("invalid registry config");this.clock=clock;this.ttlMs=ttlMs;this.maxPeers=maxPeers;}
    public synchronized DeviceRecord upsert(DeviceRecord incoming){
        if(incoming==null)throw new IllegalArgumentException("device required");long now=clock.getAsLong();evictExpired(now);
        DeviceRecord match=devices.get(incoming.key());String existingKey=incoming.key();
        if(match==null){for(Map.Entry<String,DeviceRecord> entry:devices.entrySet())if(entry.getValue().ip.equals(incoming.ip)){match=entry.getValue();existingKey=entry.getKey();break;}}
        long first=match==null?now:match.firstSeenMs;boolean mock=incoming.isMock&&(match==null||match.isMock);
        DeviceRecord merged=copy(incoming,first,now,mock);if(match!=null)devices.remove(existingKey);devices.put(merged.key(),merged);enforceCapacity();return merged;
    }
    private static DeviceRecord copy(DeviceRecord r,long first,long last,boolean mock){return new DeviceRecord(r.udid,r.ip,r.tcpPort,r.deviceName,r.effectiveType,r.mode,r.firstCap,r.acceptsDeclared,r.serviceData,r.extendServiceData,r.rawJsonCompact,first,last,mock,r.modelInfo);}
    public synchronized int evictExpired(){return evictExpired(clock.getAsLong());}
    private int evictExpired(long now){int before=devices.size();Iterator<DeviceRecord> it=devices.values().iterator();while(it.hasNext()){DeviceRecord r=it.next();if(now-r.lastSeenMs>ttlMs)it.remove();}return before-devices.size();}
    private void enforceCapacity(){while(devices.size()>maxPeers){DeviceRecord oldestMock=null,oldestReal=null;for(DeviceRecord r:devices.values()){if(r.isMock&&(oldestMock==null||r.lastSeenMs<oldestMock.lastSeenMs))oldestMock=r;else if(!r.isMock&&(oldestReal==null||r.lastSeenMs<oldestReal.lastSeenMs))oldestReal=r;}DeviceRecord evict=oldestMock!=null?oldestMock:oldestReal;if(evict==null)return;devices.remove(evict.key());}}
    public synchronized List<DeviceRecord> snapshot(){evictExpired();List<DeviceRecord> copy=new ArrayList<>(devices.values());Collections.sort(copy,new Comparator<DeviceRecord>(){public int compare(DeviceRecord a,DeviceRecord b){int ca=categoryOrder(a),cb=categoryOrder(b);if(ca!=cb)return Integer.compare(ca,cb);int seen=Long.compare(b.lastSeenMs,a.lastSeenMs);return seen!=0?seen:a.key().compareTo(b.key());}});return Collections.unmodifiableList(copy);}
    private static int categoryOrder(DeviceRecord r){switch(r.modelInfo.category){case PHONE:return 0;case TABLET:return 1;case COMPUTER:return 2;default:return 3;}}
    public synchronized void clear(){devices.clear();}
    public synchronized int size(){evictExpired();return devices.size();}
}
