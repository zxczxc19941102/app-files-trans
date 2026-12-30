package com.lan.filetransfer.core.discovery;
import org.junit.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.Assert.*;
public class DeviceRegistryTest {
 @Test public void ttlHeartbeatAndImmutableSnapshot(){AtomicLong now=new AtomicLong();DeviceRegistry r=new DeviceRegistry(now::get,15000,64);r.upsert(device("a","192.168.1.2",14,0,false));now.set(14900);assertEquals(1,r.snapshot().size());now.set(14950);r.upsert(device("a","192.168.1.2",14,0,false));now.set(29900);assertEquals(1,r.snapshot().size());now.set(30001);assertTrue(r.snapshot().isEmpty());}
 @Test public void mergeByUdidThenIpAndPreferRealOverMock(){AtomicLong now=new AtomicLong(100);DeviceRegistry r=new DeviceRegistry(now::get,15000,64);r.upsert(device("same","192.168.1.2",14,0,true));now.incrementAndGet();r.upsert(device("same","192.168.1.2",14,1234,false));assertEquals(1,r.snapshot().size());assertFalse(r.snapshot().get(0).isMock);now.incrementAndGet();r.upsert(device("other","192.168.1.2",14,5678,false));assertEquals(1,r.snapshot().size());assertEquals("other",r.snapshot().get(0).udid);}
 @Test public void capacityAndCategorySort(){AtomicLong now=new AtomicLong(1);DeviceRegistry r=new DeviceRegistry(now::get,15000,2);r.upsert(device("pc","192.168.1.8",12,0,false));now.incrementAndGet();r.upsert(device("tab","192.168.1.7",17,0,false));now.incrementAndGet();r.upsert(device("phone","192.168.1.6",14,0,false));List<DeviceRecord> snapshot=r.snapshot();assertEquals(2,snapshot.size());assertEquals("phone",snapshot.get(0).udid);try{snapshot.clear();fail();}catch(UnsupportedOperationException expected){} }
 private static DeviceRecord device(String id,String ip,int type,int port,boolean mock){ModelNameResolver.ModelInfo m=new ModelNameResolver().resolve(type,"unknown",id,"");return new DeviceRecord(id,ip,port,"unknown",type,1,192,false,"port:"+port, "","{}",1,1,mock,m);}
    @Test public void capacityIncludesMocksButEvictsMocksBeforeRealPeers(){AtomicLong now=new AtomicLong();DeviceRegistry r=new DeviceRegistry(now::get,1000,2);r.upsert(device("real","1.1.1.1",14,1,false));r.upsert(device("mock1","1.1.1.2",14,2,true));r.upsert(device("mock2","1.1.1.3",14,3,true));assertEquals(2,r.snapshot().size());assertTrue(r.snapshot().stream().anyMatch(x->x.udid.equals("real")));assertFalse(r.snapshot().stream().anyMatch(x->x.udid.equals("mock1")));}
}

