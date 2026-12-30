package com.lan.filetransfer.core.discovery;

import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Front-end agnostic, foreground-scoped CoAP discovery engine. */
public final class HuaweiDiscoveryEngine {
    public static final class Packet {public final byte[] bytes;public final String sourceIp;public final int sourcePort;public Packet(byte[] b,String ip,int p){bytes=b;sourceIp=ip;sourcePort=p;}}
    public interface Transport extends AutoCloseable {void send(byte[] data,String ip,int port)throws IOException;Packet receive()throws IOException;default void joinMulticast(String localIp)throws IOException{} @Override void close();}
    public interface TransportFactory {Transport create(String bindAddress,int port)throws IOException;}
    public interface Listener {void onSnapshot(List<DeviceRecord> snapshot);void onOutcome(String sourceIp,String reason,String raw,DeviceRecord accepted);void onFailure(String reason,Throwable error);}
    public static final class Stats {
        public final long txCount,rxDatagramCount,acceptedCount,duplicateCount,portBindFailures;
        public final Map<String,Integer> rejectedByReason;
        Stats(long tx,long rx,long accepted,long duplicate,long bind,Map<String,Integer> rejected){txCount=tx;rxDatagramCount=rx;acceptedCount=accepted;duplicateCount=duplicate;portBindFailures=bind;rejectedByReason=Collections.unmodifiableMap(new LinkedHashMap<>(rejected));}
    }
    private final DiscoveryConfig config;private final HuaweiDiscoveryCodec codec;private final DeviceRegistry registry;private final TransportFactory factory;private final Listener listener;
    private final Random random=new Random();private final Map<String,Integer> rejected=new LinkedHashMap<>();
    private final AtomicLong tx=new AtomicLong(),rx=new AtomicLong(),accepted=new AtomicLong(),duplicate=new AtomicLong(),bindFailures=new AtomicLong();
    private volatile boolean running;private volatile Transport transport;private volatile Thread receiveThread;private ScheduledExecutorService scheduler;
    private volatile List<LanSubnet> subnets=Collections.emptyList();private long startedAt,lastSendAt,lastUiAt;private boolean dirty;
    public HuaweiDiscoveryEngine(DiscoveryConfig config,java.util.function.LongSupplier clock,TransportFactory factory,Listener listener){this.config=config;this.codec=new HuaweiDiscoveryCodec();this.registry=new DeviceRegistry(clock,config.ttlMs,config.maxPeers);this.factory=factory==null?JdkUdpTransport::new:factory;this.listener=listener;}
    public synchronized void start(List<LanSubnet> networks)throws IOException{
        if(running){updateSubnets(networks);refreshNow();return;}if(networks==null||networks.isEmpty())throw new IOException("NO_WIFI");subnets=immutableNetworks(networks);
        Transport candidate=null;try{candidate=factory.create(config.bindAddress,config.discoveryPort);}catch(IOException e){if(e instanceof BindException||String.valueOf(e.getMessage()).contains("Address already in use"))bindFailures.incrementAndGet();throw e;}
        transport=candidate;running=true;startedAt=System.currentTimeMillis();lastSendAt=0;lastUiAt=0;for(LanSubnet subnet:subnets)try{candidate.joinMulticast(subnet.localIp);}catch(IOException|RuntimeException ignored){reject("MULTICAST_JOIN_FAILED");}
        Thread rxThread=new Thread(this::receiveLoop,"huawei-disc-rx");rxThread.setDaemon(true);receiveThread=rxThread;rxThread.start();
        scheduler=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"huawei-disc-engine");t.setDaemon(true);return t;});
        scheduler.execute(this::sendRound);scheduler.scheduleWithFixedDelay(this::scheduledRound,1,1,TimeUnit.SECONDS);
    }
    public synchronized void updateSubnets(List<LanSubnet> networks){if(!running)return;List<LanSubnet> next=immutableNetworks(networks);if(!next.equals(subnets)){stop();try{start(next);}catch(IOException e){notifyFailure(e);}}}
    private static List<LanSubnet> immutableNetworks(List<LanSubnet> networks){List<LanSubnet> out=new ArrayList<>(networks);return Collections.unmodifiableList(out);}
    public void refreshNow(){ScheduledExecutorService s=scheduler;if(!running||s==null)return;s.execute(()->{startedAt=System.currentTimeMillis();lastSendAt=0;sendRound();});}
    private void scheduledRound(){if(!running)return;long now=System.currentTimeMillis();if(lastSendAt==0||now-startedAt<8000||now-lastSendAt>=4000)sendRound();if(registry.evictExpired()>0)dirty=true;publishIfDue(false);}
    private void sendRound(){if(!running)return;Transport current=transport;if(current==null)return;for(LanSubnet subnet:subnets){try{byte[][] packets=codec.buildQueries(config,subnet.localIp,random);current.send(packets[0],subnet.broadcastIp,config.targetPort);tx.incrementAndGet();Thread.sleep(200);if(config.advertiseSelf){/* Reserved: no mode=10 self-advertisement is emitted by default. */}current.send(packets[1],subnet.broadcastIp,config.targetPort);tx.incrementAndGet();}catch(InterruptedException e){Thread.currentThread().interrupt();return;}catch(IOException|RuntimeException e){notifyFailure(e);}}lastSendAt=System.currentTimeMillis();}
    private void receiveLoop(){while(running){try{Packet packet=transport.receive();if(packet==null)continue;rx.incrementAndGet();processDatagram(packet.bytes,packet.sourceIp,false);}catch(SocketTimeoutException e){/* periodic poll observes stop */}catch(SocketException e){if(running)notifyFailure(e);return;}catch(IOException|RuntimeException e){reject("RECEIVE_ERROR");}}}
    private void processDatagram(byte[] bytes,String src,boolean mock){if(bytes==null||bytes.length>8192){reject("DATAGRAM_TOO_LARGE");return;}HuaweiDiscoveryCodec.ParseOutcome outcome=codec.parse(bytes,src,subnets,config.localUdid);if(outcome.ack!=null){try{Transport activeTransport=transport;if(activeTransport!=null)activeTransport.send(outcome.ack,src,config.coapPort);}catch(IOException|RuntimeException e){reject("ACK_SEND_ERROR");}}if(outcome.ignoredSilent)return;if(outcome.accepted()){DeviceRecord record=mock?outcome.record.withMock(true):outcome.record;boolean existed=false;for(DeviceRecord old:registry.snapshot())if(old.udid.equals(record.udid)||old.ip.equals(record.ip)){existed=true;break;}registry.upsert(record);accepted.incrementAndGet();if(existed)duplicate.incrementAndGet();dirty=true;if(listener!=null)listener.onOutcome(src,"",outcome.rawText,record);publishIfDue(false);}else{reject(outcome.reasonCode);if(listener!=null)listener.onOutcome(src,outcome.reasonCode,outcome.rawText,null);}}
    private void reject(String reason){synchronized(rejected){Integer n=rejected.get(reason);rejected.put(reason,n==null?1:n+1);}}
    private void publishIfDue(boolean immediate){long now=System.currentTimeMillis();if(listener!=null&&dirty&&(immediate||now-lastUiAt>=500)){dirty=false;lastUiAt=now;listener.onSnapshot(registry.snapshot());}}
    public void injectSyntheticForDebug(Map<String,Object> jsonRecord,String sourceIp){if(!running||jsonRecord==null)return;try{Map<String,Object> copy=new LinkedHashMap<>(jsonRecord);copy.put("wlanIp",sourceIp);String payload=com.lan.filetransfer.core.Json.stringify(copy);byte[] body=(payload+"\u0000").getBytes(StandardCharsets.UTF_8);byte[] packet=CoapCodec.buildNonPacketA(random.nextInt(65536),sourceIp,body);processDatagram(packet,sourceIp,true);}catch(RuntimeException e){notifyFailure(e);}}
    public synchronized void stop(){if(!running&&transport==null)return;running=false;Transport old=transport;transport=null;if(old!=null)old.close();if(scheduler!=null){scheduler.shutdownNow();scheduler=null;}Thread rx=receiveThread;receiveThread=null;if(rx!=null&&rx!=Thread.currentThread()){try{rx.join(800);}catch(InterruptedException e){Thread.currentThread().interrupt();}}registry.clear();}
    public boolean isRunning(){return running;}
    public void recordPortBindFailure(){bindFailures.incrementAndGet();}
    public List<DeviceRecord> snapshot(){return registry.snapshot();}
    public Stats stats(){Map<String,Integer> copy;synchronized(rejected){copy=new LinkedHashMap<>(rejected);}return new Stats(tx.get(),rx.get(),accepted.get(),duplicate.get(),bindFailures.get(),copy);}
    private void notifyFailure(Throwable error){if(running&&listener!=null)listener.onFailure(error.getMessage()==null?error.getClass().getSimpleName():error.getMessage(),error);}

    /** JDK-only UDP transport; socket is closed to release receive immediately on stop. */
    public static final class JdkUdpTransport implements Transport {
        private final MulticastSocket socket;
        public JdkUdpTransport(String bindAddress,int port)throws IOException{
            MulticastSocket created=new MulticastSocket(null);try{created.setReuseAddress(true);created.setBroadcast(true);created.bind(new InetSocketAddress(InetAddress.getByName(bindAddress),port));created.setSoTimeout(500);socket=created;}catch(IOException|RuntimeException e){created.close();throw e;}
        }
        public int localPort(){return socket.getLocalPort();}
        @Override public void joinMulticast(String localIp)throws IOException{try{Enumeration<NetworkInterface> all=NetworkInterface.getNetworkInterfaces();while(all.hasMoreElements()){NetworkInterface nic=all.nextElement();Enumeration<InetAddress> addresses=nic.getInetAddresses();while(addresses.hasMoreElements())if(localIp.equals(addresses.nextElement().getHostAddress())){socket.joinGroup(new InetSocketAddress(InetAddress.getByName("224.0.0.1"),configPort()),nic);return;}}}catch(SocketException e){throw e;}}
        private int configPort(){return socket.getLocalPort();}
        @Override public void send(byte[] data,String ip,int port)throws IOException{socket.send(new DatagramPacket(data,data.length,InetAddress.getByName(ip),port));}
        @Override public Packet receive()throws IOException{byte[] buffer=new byte[8193];DatagramPacket p=new DatagramPacket(buffer,buffer.length);socket.receive(p);if(p.getLength()>8192)return new Packet(new byte[8193],p.getAddress().getHostAddress(),p.getPort());return new Packet(Arrays.copyOfRange(p.getData(),p.getOffset(),p.getOffset()+p.getLength()),p.getAddress().getHostAddress(),p.getPort());}
        @Override public void close(){socket.close();}
    }
}
