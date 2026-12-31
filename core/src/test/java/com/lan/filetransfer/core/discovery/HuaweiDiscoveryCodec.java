package com.lan.filetransfer.core.discovery;

import com.lan.filetransfer.core.ApiException;
import com.lan.filetransfer.core.Json;
import java.nio.*;
import java.nio.charset.*;
import java.security.MessageDigest;
import java.util.*;

/** Independent implementation of the bounded CoAP discovery wire format. */
public final class HuaweiDiscoveryCodec {
    public static final class ParseOutcome {
        public final boolean ignoredSilent; public final String reasonCode,rawText;
        public final DeviceRecord record; public final byte[] ack;
        private ParseOutcome(boolean ignored,String reason,String raw,DeviceRecord record,byte[] ack){ignoredSilent=ignored;reasonCode=reason;rawText=raw;this.record=record;this.ack=ack==null?null:ack.clone();}
        public static ParseOutcome ignored(){return new ParseOutcome(true,"",null,null,null);}public static ParseOutcome ackOnly(byte[] ack){return new ParseOutcome(true,"",null,null,ack);}
        public static ParseOutcome dropped(String reason,String raw,byte[] ack){return new ParseOutcome(false,reason,raw,null,ack);}
        public static ParseOutcome accepted(DeviceRecord record,byte[] ack,String raw){return new ParseOutcome(false,"",raw,record,ack);}
        public boolean accepted(){return record!=null;}
    }
    private final ModelNameResolver resolver;
    public HuaweiDiscoveryCodec(){this(new ModelNameResolver());}
    public HuaweiDiscoveryCodec(ModelNameResolver resolver){this.resolver=resolver;}

    public byte[][] buildQueries(DiscoveryConfig config,String localIp,Random random){
        Map<String,Object> common=baseJson(config,localIp,random);
        String udidHash=sha1(config.localUdid);
        Map<String,Object> a=new LinkedHashMap<>(common);a.put("hicomversion","");a.put("deviceHash","");a.put("capabilityBitmap",Collections.singletonList(config.capabilityBitmap));a.put("extendServiceData","summary:"+udidHash+",nbVer:9,OH:1,icon:1,abl:31,rssi:-58");
        byte[] payloadA=terminated(Json.stringify(a));
        Map<String,Object> b=new LinkedHashMap<>(common);b.put("hicomversion","");b.put("deviceHash","");b.put("extendServiceData","osType:2,nbVer:9,rssi:-58,abl:8");b.put("capabilityBitmap",Collections.singletonList(config.capabilityBitmap));b.put("coapUri","coap://"+localIp+":"+config.coapPort+"/device_discover");
        byte[] payloadB=terminated(Json.stringify(b));int midA=random.nextInt(65536),midB=random.nextInt(65536),token=random.nextInt(65536);
        return new byte[][]{CoapCodec.buildNonPacketA(midA,localIp,payloadA),CoapCodec.buildConPacketB(midB,token,localIp,config.coapPort,payloadB)};
    }
    private static Map<String,Object> baseJson(DiscoveryConfig config,String ip,Random random){Map<String,Object> m=new LinkedHashMap<>();m.put("deviceId",Json.stringify(Collections.singletonMap("UDID",config.localUdid)));m.put("devicename",config.localName);m.put("type",12);m.put("mode",1);m.put("bType",5);m.put("seqNo",random.nextInt(65536));m.put("wlanIp",ip);m.put("serviceData","port:"+config.advertisedTcpPort+",");return m;}
    private static byte[] terminated(String value){byte[] bytes=value.getBytes(StandardCharsets.UTF_8);byte[] out=Arrays.copyOf(bytes,bytes.length+1);return out;}

    public ParseOutcome parse(byte[] datagram,String srcIp,List<LanSubnet> localSubnets,String localUdid){
        if(datagram==null||datagram.length>8192)return ParseOutcome.dropped("DATAGRAM_TOO_LARGE",null,null);
        // Header classes unrelated to a discovery POST are expected background traffic; ignore them silently.
        if(datagram.length<4)return ParseOutcome.ignored();int first=datagram[0]&255;if((first>>>6)!=1)return ParseOutcome.ignored();int messageType=(first>>>4)&3,tkl=first&15;if(messageType!=CoapCodec.TYPE_CON&&messageType!=CoapCodec.TYPE_NON)return ParseOutcome.ignored();if(tkl>8||4+tkl>datagram.length)return ParseOutcome.ignored();if((datagram[1]&255)!=CoapCodec.CODE_POST)return messageType==CoapCodec.TYPE_CON?ParseOutcome.ackOnly(CoapCodec.buildEmptyAck(((datagram[2]&255)<<8)|(datagram[3]&255))):ParseOutcome.ignored();
        CoapCodec.ParseResult parsed=CoapCodec.parseEnvelope(datagram);if(!parsed.valid())return ParseOutcome.dropped("COAP_PARSE_"+parsed.error,null,null);
        CoapCodec.Envelope env=parsed.envelope;if(env.type!=CoapCodec.TYPE_CON&&env.type!=CoapCodec.TYPE_NON)return ParseOutcome.ignored();if(env.code!=CoapCodec.CODE_POST)return ParseOutcome.ignored();
        byte[] ack=env.type==CoapCodec.TYPE_CON?CoapCodec.buildEmptyAck(env.mid):null;
        byte[] path=env.options.get(11);if(path==null||!"device_discover".equals(ascii(path)))return ParseOutcome.dropped("BAD_PATH",null,ack);
        for(Integer n:env.options.keySet())if(n!=3&&n!=11&&n!=12)return ParseOutcome.dropped("BAD_OPTION",payloadText(env.payload),ack);
        byte[] content=env.options.get(12);if(content!=null&&(content.length!=1||(content[0]&255)!=50))return ParseOutcome.dropped("BAD_CONTENT_FORMAT",payloadText(env.payload),ack);
        if(env.payload==null||env.payload.length==0)return ParseOutcome.dropped("MISSING_PAYLOAD",null,ack);
        String raw=payloadText(env.payload);if(raw==null)return ParseOutcome.dropped("INVALID_UTF8",null,ack);
        if(!validIpv4(srcIp))return ParseOutcome.dropped("INVALID_SOURCE_IP",raw,ack);
        byte[] host=env.options.get(3);if(host!=null){String hostText=ascii(host);boolean allowed=hostText.equals(srcIp)||"224.0.0.1".equals(hostText);for(LanSubnet subnet:localSubnets)if(hostText.equals(subnet.localIp)||hostText.equals(subnet.broadcastIp))allowed=true;if(!allowed)return ParseOutcome.dropped("BAD_URI_HOST",raw,ack);}
        Map<String,Object> json;try{Object value=Json.parse(raw);if(!(value instanceof Map))return ParseOutcome.dropped("PAYLOAD_NOT_OBJECT",raw,ack);json=castMap(value);}catch(ApiException|RuntimeException e){return ParseOutcome.dropped("INVALID_JSON",raw,ack);}
        Object wifi=json.get("wlanIp");if(!(wifi instanceof String)||!srcIp.equals(wifi))return ParseOutcome.dropped("WLAN_IP_MISMATCH",raw,ack);
        if(integer(json.get("bType"),-1)!=5)return ParseOutcome.dropped("BUSINESS_TYPE_MISMATCH",raw,ack);
        int type=(int)integer(json.get("type"),-1);if(type<0||type>255)return ParseOutcome.dropped("INVALID_TYPE",raw,ack);int effective=type;if(type==0&&json.containsKey("typeEx")){long ex=integer(json.get("typeEx"),-1);if(ex>=0&&ex<=255)effective=(int)ex;}
        long mode=integer(json.get("mode"),-1);if(mode!=0&&mode!=1&&mode!=2&&mode!=10)return ParseOutcome.dropped("INVALID_MODE",raw,ack);
        Object caps=json.get("capabilityBitmap");if(!(caps instanceof List)||((List<?>)caps).isEmpty()||((List<?>)caps).size()>4)return ParseOutcome.dropped("INVALID_CAPABILITY",raw,ack);
        long firstCap=-1;int index=0;for(Object item:(List<?>)caps){long cap=integer(item,-1);if(cap<0||cap>0xffffffffL)return ParseOutcome.dropped("INVALID_CAPABILITY",raw,ack);if(index++==0)firstCap=cap;}
        Object service=json.get("serviceData");if(!(service instanceof String)||((String)service).length()>256)return ParseOutcome.dropped("INVALID_SERVICE_PORT",raw,ack);int port=parsePort((String)service);if(port<1)return ParseOutcome.dropped("INVALID_SERVICE_PORT",raw,ack);
        String udid=parseUdid(json.get("deviceId"));if(udid==null)return ParseOutcome.dropped("INVALID_UDID",raw,ack);
        if(udid.equals(localUdid))return ParseOutcome.ignored();for(LanSubnet subnet:localSubnets)if(srcIp.equals(subnet.localIp))return ParseOutcome.ignored();
        boolean inSubnet=false;for(LanSubnet subnet:localSubnets)if(subnet.containsIp(srcIp)){inSubnet=true;break;}if(!inSubnet)return ParseOutcome.dropped("FOREIGN_SUBNET",raw,ack);
        String name=cleanName(json.get("devicename"));String serviceText=(String)service;String extend=json.get("extendServiceData") instanceof String?(String)json.get("extendServiceData"):"";
        ModelNameResolver.ModelInfo model=resolver.resolve(effective,name,udid,extend);
        DeviceRecord record=new DeviceRecord(udid,srcIp,port,name,effective,(int)mode,firstCap,(firstCap&256L)!=0,serviceText,extend,raw,System.currentTimeMillis(),System.currentTimeMillis(),false,model);
        return ParseOutcome.accepted(record,ack,raw);
    }
    private static int parsePort(String text){int found=-1;for(String raw:text.split(",",-1)){String part=raw.trim();if(part.startsWith("port:")){if(found!=-1)return -1;String value=part.substring(5);if(value.isEmpty())return -1;long n=0;for(int i=0;i<value.length();i++){char c=value.charAt(i);if(c<'0'||c>'9')return -1;n=n*10+c-'0';if(n>65535)return -1;}if(n<1)return -1;found=(int)n;}}return found;}
    private static String parseUdid(Object value){if(!(value instanceof String))return null;String raw=((String)value).trim();if(raw.isEmpty()||raw.length()>512)return null;try{Object inner=Json.parse(raw);if(inner instanceof Map){Object id=((Map<?,?>)inner).get("UDID");if(id instanceof String&&!((String)id).trim().isEmpty())return ((String)id).trim();}}catch(Exception ignored){}return raw;}
    private static String cleanName(Object value){String name=value instanceof String?(String)value:"Unknown";StringBuilder b=new StringBuilder();for(int i=0;i<name.length()&&b.length()<100;i++){char c=name.charAt(i);if(c>=32&&c!=127)b.append(c);}String result=b.toString().trim();return result.isEmpty()?"Unknown":result;}
    private static long integer(Object value,long fallback){return value instanceof Long?(Long)value:fallback;}
    @SuppressWarnings("unchecked") private static Map<String,Object> castMap(Object value){return (Map<String,Object>)value;}
    private static String payloadText(byte[] payload){if(payload==null)return null;int length=payload.length;if(length>0&&payload[length-1]==0)length--;try{return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(payload,0,length)).toString();}catch(CharacterCodingException e){return null;}}
    private static String ascii(byte[] bytes){for(byte b:bytes)if((b&128)!=0)return "";return new String(bytes,StandardCharsets.US_ASCII);}
    private static boolean validIpv4(String ip){try{LanSubnet.parseIpv4(ip);return true;}catch(IllegalArgumentException e){return false;}}
    private static String sha1(String value){try{byte[] hash=MessageDigest.getInstance("SHA-1").digest(value.getBytes(StandardCharsets.UTF_8));StringBuilder b=new StringBuilder();for(byte x:hash)b.append(String.format(Locale.ROOT,"%02X",x&255));return b.toString();}catch(Exception e){throw new IllegalStateException(e);}}
}
