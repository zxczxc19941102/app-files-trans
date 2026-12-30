package com.lan.filetransfer.core.discovery;

import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.Assert.*;

public class CoapCodecTest {
    @Test public void packetBHasExactHeaderAndOptions() {
        byte[] body="{}\u0000".getBytes(StandardCharsets.UTF_8);
        byte[] packet=CoapCodec.buildConPacketB(0x1234,0xabcd,"192.168.1.2",5684,body);
        assertArrayEquals(new byte[]{0x42,0x02,0x12,0x34,(byte)0xab,(byte)0xcd},Arrays.copyOf(packet,6));
        byte[] path="device_discover".getBytes(StandardCharsets.US_ASCII);
        assertEquals((byte)0xbd,packet[6]);assertEquals(2,packet[7]);assertArrayEquals(path,Arrays.copyOfRange(packet,8,23));
        assertEquals(0x11,packet[23]);assertEquals(50,packet[24]&255);assertEquals(255,packet[25]&255);
        CoapCodec.ParseResult parsed=CoapCodec.parseEnvelope(packet);assertTrue(parsed.error,parsed.valid());assertEquals("device_discover",parsed.envelope.optionText(11));assertEquals(50,parsed.envelope.options.get(12)[0]&255);
    }
    @Test public void packetAUsesDeltaEightAndExtendedLengths(){
        byte[] shortPacket=CoapCodec.buildNonPacketA(1,"1.1.1.1",new byte[]{1});assertEquals((byte)0x37,shortPacket[4]);assertEquals((byte)0x8d,shortPacket[12]);assertEquals(2,shortPacket[13]);
        byte[] longPacket=CoapCodec.buildNonPacketA(1,"192.168.100.123",new byte[]{1});assertEquals((byte)0x3d,longPacket[4]);assertEquals(2,longPacket[5]&255);int second=6+15;assertEquals((byte)0x8d,longPacket[second]);assertEquals(2,longPacket[second+1]);
    }
    @Test public void optionLength13And268And269RoundTrip(){for(int size:new int[]{0,13,268,269}){byte[] value=new byte[size];CoapCodec.ParseResult p=CoapCodec.parseEnvelope(conPacket(Collections.singletonList(new CoapCodec.Option(3,value))));assertTrue("len="+size+" "+p.error,p.valid());assertEquals(size,p.envelope.options.get(3).length);}}
    @Test public void malformedOptionsAreRejected(){byte[][] bad={new byte[]{0x50,2,0,1,(byte)0xff},new byte[]{0x50,2,0,1,(byte)0xd0},new byte[]{0x50,2,0,1,(byte)0xe0,0},new byte[]{0x50,2,0,1,0x3d,2,1}};for(byte[] p:bad)assertFalse(CoapCodec.parseEnvelope(p).valid());}
    @Test public void duplicateAndTooManyOptionsRejected(){List<CoapCodec.Option> duplicate=Arrays.asList(new CoapCodec.Option(3,new byte[0]),new CoapCodec.Option(3,new byte[0]));try{CoapCodec.writeOptions(duplicate);fail();}catch(IllegalArgumentException expected){}byte[] packet=new byte[4+33];packet[0]=0x50;packet[1]=2;for(int i=0;i<33;i++)packet[4+i]=0x10;assertEquals("TOO_MANY_OPTIONS",CoapCodec.parseEnvelope(packet).error);}
    @Test public void emptyAckAndSilentHeaderTypes(){assertArrayEquals(new byte[]{0x60,0,(byte)0xd8,0x3c},CoapCodec.buildEmptyAck(new byte[]{(byte)0xd8,0x3c}));assertArrayEquals(new byte[]{0x60,0,0x12,0x34},CoapCodec.buildEmptyAck(0x1234));for(byte type:new byte[]{0x60,0x61,0x62,0x70}){int tkl=type&15;byte[] p=new byte[4+tkl];p[0]=type;p[1]=2;p[3]=1;CoapCodec.ParseResult r=CoapCodec.parseEnvelope(p);assertTrue(r.valid());}assertFalse(CoapCodec.parseEnvelope(new byte[]{0x02,2,0,1}).valid());}
    private static byte[] conPacket(List<CoapCodec.Option> opts){byte[] encoded=CoapCodec.writeOptions(opts);byte[] out=new byte[4+encoded.length+2];out[0]=0x50;out[1]=2;System.arraycopy(encoded,0,out,4,encoded.length);out[out.length-2]=(byte)255;out[out.length-1]=1;return out;}
}
