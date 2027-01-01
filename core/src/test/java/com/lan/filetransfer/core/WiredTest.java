package com.lan.filetransfer.core;

import java.net.*;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class WiredTest {
    @Test public void hostBoundary() {
        for(String x:new String[]{"127.0.0.1:51234","localhost:12123","LOCALHOST:65535"})assertTrue(HostPolicy.isAllowed(x,true));
        for(String x:new String[]{"127.0.0.1:0","localhost:65536","localhost:+12","attacker.example:12123","256.0.0.1:12123"})assertFalse(HostPolicy.isAllowed(x,true));
        assertFalse(HostPolicy.isAllowed("localhost:12123",false));
        assertFalse(HostPolicy.isAllowed("192.168.1.1:51234",false));
        assertTrue(HostPolicy.isAllowed("192.168.1.1:12123",false));
    }
    @Test public void preferredChannel() {
        String wifi="192.168.1.1",usb="10.1.1.1";
        LinkDisplayPolicy adb=LinkDisplayPolicy.select(true,true,wifi,usb,1,2,5001);
        assertTrue(adb.status.contains("ADB"));
        assertEquals("http://192.168.1.1:12123",adb.qr);
        assertTrue(LinkDisplayPolicy.select(true,true,wifi,usb,1,2,5002).status.contains("RNDIS"));
        assertEquals(adb.qr,LinkDisplayPolicy.select(true,true,wifi,usb,1,2,5003).address);
        assertTrue(LinkDisplayPolicy.select(true,true,"",usb,0,0,9999).status.contains("RNDIS"));
    }
    @Test public void noLoopbackQr() {
        for(String ip:new String[]{"","127.0.0.1"})
            assertEquals("",LinkDisplayPolicy.select(true,true,ip,"",20,0,21).qr);
        assertTrue(LinkDisplayPolicy.select(true,true,"","",0,0,21).status.contains("等待电脑连接"));
        assertTrue(LinkDisplayPolicy.select(true,false,"","",0,0,21).status.contains("等待网络"));
    }
    @Test public void lifecycle() {
        assertEquals(ServicePolicy.State.RUNNING,LinkDisplayPolicy.state(true,false,true,true));
        assertEquals(ServicePolicy.State.RUNNING,LinkDisplayPolicy.state(true,true,true,true));
        assertEquals(ServicePolicy.State.WAITING_NETWORK,LinkDisplayPolicy.state(true,false,false,true));
        assertEquals(ServicePolicy.State.STOPPED,LinkDisplayPolicy.state(false,true,true,true));
    }
    @Test public void localAddresses()throws Exception {
        InetAddress ip=InetAddress.getByName("10.0.0.2");
        for(String name:new String[]{"rmnet0","ccmni1","wwan0","pdp0","clat4"})assertFalse(LinkDisplayPolicy.eligible(name,ip));
        DestinationPolicy usb=new DestinationPolicy(true,List.of(),List.of("192.168.0.9"));
        assertTrue(usb.allows(InetAddress.getLoopbackAddress()));
        assertFalse(usb.allows(ip));
        assertTrue(usb.isRndis(InetAddress.getByName("192.168.0.9")));
    }
}
