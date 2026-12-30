package com.lan.filetransfer.core.discovery;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Bounded RFC 7252 CoAP subset used by the LAN discovery protocol. */
public final class CoapCodec {
    public static final int TYPE_CON=0, TYPE_NON=1, TYPE_ACK=2, TYPE_RST=3, CODE_POST=2;
    public static final class Option {
        public final int number; public final byte[] value;
        public Option(int number,byte[] value){if(number<0||number>65535||value==null)throw new IllegalArgumentException("invalid option");this.number=number;this.value=value.clone();}
        public static Option text(int number,String value){return new Option(number,value.getBytes(StandardCharsets.UTF_8));}
    }
    public static final class Envelope {
        public final int version,type,code,mid,tokenLength,payloadOffset;
        public final Map<Integer,byte[]> options; public final byte[] payload;
        Envelope(int version,int type,int code,int mid,int tokenLength,int payloadOffset,Map<Integer,byte[]> options,byte[] payload){this.version=version;this.type=type;this.code=code;this.mid=mid;this.tokenLength=tokenLength;this.payloadOffset=payloadOffset;this.options=Collections.unmodifiableMap(options);this.payload=payload==null?null:payload.clone();}
        public String optionText(int number){byte[] v=options.get(number);return v==null?null:new String(v,StandardCharsets.UTF_8);}
    }
    public static final class ParseResult {
        public final Envelope envelope; public final String error;
        private ParseResult(Envelope envelope,String error){this.envelope=envelope;this.error=error;}
        public boolean valid(){return envelope!=null;}
        static ParseResult bad(String reason){return new ParseResult(null,reason);}
    }
    private CoapCodec() { }
    public static byte[] buildNonPacketA(int mid,String host,byte[] payload){return build(0x50,mid,0,null,Arrays.asList(Option.text(3,host),Option.text(11,"device_discover")),payload);}
    public static byte[] buildConPacketB(int mid,int token,String payloadHost,int coapPort,byte[] payload){
        byte[] tokenBytes={(byte)(token>>>8),(byte)token};
        List<Option> options=Arrays.asList(Option.text(11,"device_discover"),new Option(12,new byte[]{50}));
        return build(0x42,mid,2,tokenBytes,options,payload);
    }
    public static byte[] buildEmptyAck(byte[] mid2Bytes){if(mid2Bytes==null||mid2Bytes.length!=2)throw new IllegalArgumentException("MID must be two bytes");return new byte[]{0x60,0,mid2Bytes[0],mid2Bytes[1]};}
    public static byte[] buildEmptyAck(int mid){return new byte[]{0x60,0,(byte)(mid>>>8),(byte)mid};}
    private static byte[] build(int first,int mid,int tkl,byte[] token,List<Option> options,byte[] payload){
        ByteArrayOutputStream out=new ByteArrayOutputStream();out.write(first);out.write(CODE_POST);out.write((mid>>>8)&255);out.write(mid&255);if(token!=null)out.write(token,0,token.length);
        writeOptions(out,options);if(payload!=null&&payload.length>0){out.write(255);out.write(payload,0,payload.length);}return out.toByteArray();
    }
    public static byte[] writeOptions(List<Option> values){ByteArrayOutputStream out=new ByteArrayOutputStream();writeOptions(out,values);return out.toByteArray();}
    private static void writeOptions(ByteArrayOutputStream out,List<Option> values){
        List<Option> sorted=new ArrayList<>(values);Collections.sort(sorted,Comparator.comparingInt(o->o.number));int previous=0;
        for(Option option:sorted){if(option.number<=previous)throw new IllegalArgumentException("duplicate or unsorted option");int delta=option.number-previous;Field d=field(delta),l=field(option.value.length);out.write((d.nibble<<4)|l.nibble);out.write(d.extra,0,d.extra.length);out.write(l.extra,0,l.extra.length);out.write(option.value,0,option.value.length);previous=option.number;}
    }
    private static final class Field {final int nibble;final byte[] extra;Field(int n,byte[] e){nibble=n;extra=e;}}
    private static Field field(int value){if(value<0||value>65804)throw new IllegalArgumentException("CoAP option field too large");if(value<13)return new Field(value,new byte[0]);if(value<=268)return new Field(13,new byte[]{(byte)(value-13)});int n=value-269;return new Field(14,new byte[]{(byte)(n>>>8),(byte)n});}
    public static ParseResult parseEnvelope(byte[] data){
        if(data==null||data.length<4)return ParseResult.bad("TRUNCATED_HEADER");int first=data[0]&255;int version=first>>>6,type=(first>>>4)&3,tkl=first&15;
        if(version!=1)return ParseResult.bad("BAD_VERSION");if(tkl>8||4+tkl>data.length)return ParseResult.bad("BAD_TOKEN_LENGTH");
        int code=data[1]&255,mid=((data[2]&255)<<8)|(data[3]&255),offset=4+tkl;Map<Integer,byte[]> options=new LinkedHashMap<>();boolean marker=false;byte[] payload=null;int payloadOffset=-1;
        while(offset<data.length){int optionByte=data[offset]&255;if(optionByte==255){marker=true;payloadOffset=offset;if(offset+1>=data.length)return ParseResult.bad("EMPTY_PAYLOAD_MARKER");payload=Arrays.copyOfRange(data,offset+1,data.length);break;}offset++;
            int dn=(optionByte>>>4)&15,ln=optionByte&15;if(dn==15||ln==15)return ParseResult.bad("BAD_OPTION_NIBBLE");ReadField delta=readField(data,offset,dn);if(delta==null)return ParseResult.bad("TRUNCATED_OPTION_DELTA");offset=delta.next;ReadField length=readField(data,offset,ln);if(length==null)return ParseResult.bad("TRUNCATED_OPTION_LENGTH");offset=length.next;
            int number=(options.isEmpty()?0:lastKey(options))+delta.value;if(options.containsKey(number))return ParseResult.bad("DUPLICATE_OPTION");if(options.size()>=32)return ParseResult.bad("TOO_MANY_OPTIONS");if(length.value<0||offset+length.value>data.length)return ParseResult.bad("OPTION_OVERRUN");options.put(number,Arrays.copyOfRange(data,offset,offset+length.value));offset+=length.value;
        }
        return new ParseResult(new Envelope(version,type,code,mid,tkl,payloadOffset,options,marker?payload:null),null);
    }
    private static int lastKey(Map<Integer,byte[]> options){int last=0;for(Integer n:options.keySet())last=n;return last;}
    private static final class ReadField {final int value,next;ReadField(int v,int n){value=v;next=n;}}
    private static ReadField readField(byte[] data,int offset,int nibble){if(nibble<13)return new ReadField(nibble,offset);if(nibble==13){if(offset>=data.length)return null;return new ReadField(13+(data[offset]&255),offset+1);}if(nibble==14){if(offset+1>=data.length)return null;return new ReadField(269+((data[offset]&255)<<8)+(data[offset+1]&255),offset+2);}return null;}
}
