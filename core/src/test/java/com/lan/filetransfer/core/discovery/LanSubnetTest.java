package com.lan.filetransfer.core.discovery;

import org.junit.Test;
import static org.junit.Assert.*;

public class LanSubnetTest {
    @Test public void computesUnsignedDirectedBroadcastAndMembership(){LanSubnet a=LanSubnet.create("192.168.10.127",24);assertEquals("192.168.10.255",a.broadcastIp);assertTrue(a.containsIp("192.168.10.255"));assertFalse(a.containsIp("192.168.11.1"));assertEquals(a,LanSubnet.create("192.168.10.127",24));assertNotEquals(a,LanSubnet.create("192.168.10.127",25));}
    @Test public void rejectsInvalidPrefixesAndIpv4(){for(int p:new int[]{7,31,32})try{LanSubnet.create("192.168.1.1",p);fail();}catch(IllegalArgumentException expected){}for(String ip:new String[]{"1.2.3","1.2.3.256","1..3.4","127.0.0.1x"})try{LanSubnet.parseIpv4(ip);fail(ip);}catch(IllegalArgumentException expected){}}
}
