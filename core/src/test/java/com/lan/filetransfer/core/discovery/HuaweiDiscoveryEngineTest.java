package com.lan.filetransfer.core.discovery;

import org.junit.Test;
import com.lan.filetransfer.core.Json;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class HuaweiDiscoveryEngineTest {
    @Test public void fakeTransportSendsQueriesReceivesPeerAndStops()throws Exception{
        FakeTransport fake=new FakeTransport();List<List<DeviceRecord>> snapshots=new CopyOnWriteArrayList<>();AtomicInteger accepted=new AtomicInteger();HuaweiDiscoveryEngine engine=new HuaweiDiscoveryEngine(DiscoveryConfig.defaults("local","Local"),System::currentTimeMillis,(ip,port)->fake,new HuaweiDiscoveryEngine.Listener(){public void onSnapshot(List<DeviceRecord> s){snapshots.add(s);}public void onOutcome(String ip,String reason,String raw,DeviceRecord record){if(record!=null)accepted.incrementAndGet();}public void onFailure(String reason,Throwable error){fail(reason);}});
        engine.start(Collections.singletonList(LanSubnet.create("192.168.1.10",24)));assertTrue(fake.sent.poll(2,TimeUnit.SECONDS)!=null);byte[] requestB=fake.sent.poll(2,TimeUnit.SECONDS);assertNotNull(requestB);CoapCodec.ParseResult parsedRequest=CoapCodec.parseEnvelope(requestB);assertEquals(CoapCodec.TYPE_CON,parsedRequest.envelope.type);byte[] requestPayload=parsedRequest.envelope.payload;int requestLength=requestPayload.length>0&&requestPayload[requestPayload.length-1]==0?requestPayload.length-1:requestPayload.length;String requestJson=new String(requestPayload,0,requestLength,StandardCharsets.UTF_8);assertTrue(requestJson.contains("\"mode\":1"));assertFalse(requestJson.contains("\"mode\":10"));
        Map<String,Object> packet=record("192.168.1.20","HUAWEI Mate 60 Pro");fake.incoming.offer(new HuaweiDiscoveryEngine.Packet(wire(packet,"192.168.1.20"),"192.168.1.20",5684));long until=System.currentTimeMillis()+2000;while(accepted.get()==0&&System.currentTimeMillis()<until)Thread.sleep(10);assertEquals(1,accepted.get());assertEquals(1,engine.snapshot().size());assertFalse(snapshots.isEmpty());
        engine.stop();assertFalse(engine.isRunning());assertTrue(fake.closed);assertTrue(engine.snapshot().isEmpty());
    }
    @Test public void conPeerReceivesEmptyAckAndEntersSnapshot()throws Exception{
        FakeTransport fake=new FakeTransport();CountDownLatch found=new CountDownLatch(1);HuaweiDiscoveryEngine engine=new HuaweiDiscoveryEngine(DiscoveryConfig.defaults("local-id","host"),System::currentTimeMillis,(port,bind)->fake,new HuaweiDiscoveryEngine.Listener(){public void onSnapshot(List<DeviceRecord> d){if(!d.isEmpty())found.countDown();}public void onOutcome(String ip,String reason,String raw,DeviceRecord accepted){}public void onFailure(String reason,Throwable error){}});
        Map<String,Object> body=new LinkedHashMap<>();body.put("deviceId",Json.stringify(Collections.singletonMap("UDID","peer-id")));body.put("devicename","HUAWEI Mate 60 Pro");body.put("type",14);body.put("typeEx",0);body.put("mode",1);body.put("bType",5);body.put("wlanIp","192.168.1.20");body.put("serviceData","port:38763,");body.put("capabilityBitmap",Collections.singletonList(192L));byte[] json=(Json.stringify(body)+"\u0000").getBytes(StandardCharsets.UTF_8);fake.incoming.offer(new HuaweiDiscoveryEngine.Packet(CoapCodec.buildConPacketB(0x2222,0x3344,"192.168.1.20",5684,json),"192.168.1.20",5684));
        try{engine.start(Collections.singletonList(LanSubnet.create("192.168.1.10",24)));assertTrue(found.await(2,TimeUnit.SECONDS));boolean ack=false;long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);while(!ack&&System.nanoTime()<until){byte[] sent=fake.sent.poll(100,TimeUnit.MILLISECONDS);ack=sent!=null&&Arrays.equals(sent,new byte[]{0x60,0,0x22,0x22});}assertTrue("empty CON ACK sent",ack);assertEquals("peer-id",engine.snapshot().get(0).udid);}finally{engine.stop();}
    }
    @Test public void changedNetworkRestartsSocketAndRefreshStillUsesSameTransport()throws Exception{
        AtomicInteger instances=new AtomicInteger();List<FakeTransport> all=new ArrayList<>();HuaweiDiscoveryEngine engine=new HuaweiDiscoveryEngine(DiscoveryConfig.defaults("local","Local"),System::currentTimeMillis,(ip,port)->{instances.incrementAndGet();FakeTransport f=new FakeTransport();all.add(f);return f;},null);
        engine.start(Collections.singletonList(LanSubnet.create("192.168.1.10",24)));engine.updateSubnets(Collections.singletonList(LanSubnet.create("192.168.1.10",25)));assertEquals(2,instances.get());assertTrue(all.get(0).closed);assertTrue(engine.isRunning());engine.refreshNow();assertNotNull(all.get(1).sent.poll(2,TimeUnit.SECONDS));engine.stop();
    }
    @Test public void realJdkUdpTransportLoopbackRoundTrip()throws Exception{
        HuaweiDiscoveryEngine.JdkUdpTransport a=new HuaweiDiscoveryEngine.JdkUdpTransport(System.getProperty("testHost","192.168.10.127"),0),b=new HuaweiDiscoveryEngine.JdkUdpTransport(System.getProperty("testHost","192.168.10.127"),0);
        try{byte[] expected=CoapCodec.buildConPacketB(0x3456,0x1234,System.getProperty("testHost","192.168.10.127"),5684,"hello".getBytes(StandardCharsets.UTF_8));a.send(expected,System.getProperty("testHost","192.168.10.127"),b.localPort());HuaweiDiscoveryEngine.Packet got=b.receive();assertArrayEquals(expected,got.bytes);assertEquals(System.getProperty("testHost","192.168.10.127"),got.sourceIp);byte[] ack=CoapCodec.buildEmptyAck(0x3456);b.send(ack,System.getProperty("testHost","192.168.10.127"),a.localPort());assertArrayEquals(ack,a.receive().bytes);}finally{a.close();b.close();}
    }
    private static Map<String,Object> record(String ip,String name){Map<String,Object> m=new LinkedHashMap<>();m.put("deviceId",com.lan.filetransfer.core.Json.stringify(Collections.singletonMap("UDID","peer-123")));m.put("devicename",name);m.put("type",14);m.put("mode",1);m.put("bType",5);m.put("wlanIp",ip);m.put("serviceData","port:38763,");m.put("capabilityBitmap",Collections.singletonList(192L));return m;}
    private static byte[] wire(Map<String,Object> m,String ip){return CoapCodec.buildNonPacketA(3,ip,(com.lan.filetransfer.core.Json.stringify(m)+"\u0000").getBytes(StandardCharsets.UTF_8));}
    private static final class FakeTransport implements HuaweiDiscoveryEngine.Transport{
        final BlockingQueue<HuaweiDiscoveryEngine.Packet> incoming=new LinkedBlockingQueue<>();final BlockingQueue<byte[]> sent=new LinkedBlockingQueue<>();volatile boolean closed;
        public void send(byte[] b,String ip,int p){sent.offer(b.clone());}public HuaweiDiscoveryEngine.Packet receive()throws IOException{try{HuaweiDiscoveryEngine.Packet p=incoming.poll(100,TimeUnit.MILLISECONDS);if(p==null){if(closed)throw new java.net.SocketException("closed");throw new SocketTimeoutException();}return p;}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}}public void close(){closed=true;}
    }
}
