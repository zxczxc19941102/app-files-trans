package com.lan.filetransfer.core;

import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.Assert.*;

public class LanDeviceDiscoveryTest {
    @Test public void discoversSanitizedPeersAndExpiresThem() {
        AtomicLong now=new AtomicLong(1000);String own="00000000-0000-0000-0000-000000000001";
        LanDeviceDiscovery.Registry registry=new LanDeviceDiscovery.Registry(own,now::get);
        String peer="00000000-0000-0000-0000-000000000002";String name=Base64.getUrlEncoder().withoutPadding().encodeToString("realme RMX8899\nignored".getBytes(StandardCharsets.UTF_8));
        byte[] packet=("LFT1\t"+peer+"\t12123\t"+name).getBytes(StandardCharsets.UTF_8);
        assertTrue(registry.accept(packet,packet.length,"192.168.10.22"));assertEquals("realme RMX8899ignored",registry.snapshot().get(0).deviceName);
        assertFalse(registry.accept(packet,packet.length,"127.0.0.1"));assertFalse(registry.accept(packet,packet.length,"192.168.10.22"+"\tbad"));
        byte[] self=("LFT1\t"+own+"\t12123\t"+name).getBytes(StandardCharsets.UTF_8);assertFalse(registry.accept(self,self.length,"192.168.10.22"));
        now.addAndGet(LanDeviceDiscovery.PEER_TTL_MS+1);assertTrue(registry.snapshot().isEmpty());
    }

    @Test public void rejectsWrongPortMalformedNameAndOversizedPackets() {
        LanDeviceDiscovery.Registry registry=new LanDeviceDiscovery.Registry("00000000-0000-0000-0000-000000000001",System::currentTimeMillis);
        String id="00000000-0000-0000-0000-000000000002";
        for(String value:new String[]{"LFT1\t"+id+"\t9999\tabc","LFT1\t"+id+"\t12123\t%%%","not-a-discovery-packet"}) {
            byte[] packet=value.getBytes(StandardCharsets.UTF_8);assertFalse(registry.accept(packet,packet.length,"192.168.10.22"));
        }
        byte[] oversized=new byte[513];assertFalse(registry.accept(oversized,oversized.length,"192.168.10.22"));
        assertTrue(registry.snapshot().isEmpty());
    }
}
