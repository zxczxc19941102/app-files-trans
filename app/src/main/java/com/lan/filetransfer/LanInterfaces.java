package com.lan.filetransfer;

import android.content.Context;
import android.net.*;
import com.lan.filetransfer.core.discovery.LanSubnet;
import java.net.*;
import java.util.*;

/** Enumerates IPv4 LAN interfaces using Android network capabilities and link properties. */
public final class LanInterfaces {
    public static final class Result {
        public final List<LanSubnet> subnets; public final boolean wifiAvailable;
        Result(List<LanSubnet> subnets,boolean wifi){this.subnets=Collections.unmodifiableList(new ArrayList<>(subnets));wifiAvailable=wifi;}
    }
    private static final String[] EXCLUDED={"lo","dummy","tun","tap","ppp","rmnet","ccmni","vbox","docker","veth"};
    private LanInterfaces() { }
    public static Result find(Context context){
        ConnectivityManager cm=(ConnectivityManager)context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if(cm==null)return new Result(Collections.emptyList(),false);
        Map<String,Boolean> eligible=new HashMap<>();boolean wifi=false;
        try{for(Network network:cm.getAllNetworks()){
            NetworkCapabilities caps=cm.getNetworkCapabilities(network);LinkProperties links=cm.getLinkProperties(network);if(caps==null||links==null)continue;
            boolean isWifi=caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);boolean isEthernet=caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);if(!isWifi&&!isEthernet)continue;boolean hasIpv4=false;for(LinkAddress la:links.getLinkAddresses())if(la.getAddress() instanceof Inet4Address&&valid(la.getAddress().getHostAddress())&&la.getPrefixLength()>=8&&la.getPrefixLength()<=30)hasIpv4=true;if(isWifi&&hasIpv4)wifi=true;
            String iface=links.getInterfaceName();if(iface==null||excluded(iface))continue;eligible.merge(iface,isWifi,(oldValue,newValue)->oldValue||newValue);
        }}catch(RuntimeException ignored){return new Result(Collections.emptyList(),false);}
        List<LanSubnet> result=new ArrayList<>();Set<String> seen=new HashSet<>();
        try{Enumeration<NetworkInterface> all=NetworkInterface.getNetworkInterfaces();while(all!=null&&all.hasMoreElements()){
            NetworkInterface nic=all.nextElement();if(!eligible.containsKey(nic.getName())||excluded(nic.getName()))continue;
            try{if(!nic.isUp()||nic.isLoopback()||nic.isVirtual())continue;}catch(SocketException e){continue;}
            for(InterfaceAddress address:nic.getInterfaceAddresses())if(address.getAddress() instanceof Inet4Address){String ip=address.getAddress().getHostAddress();int prefix=address.getNetworkPrefixLength();if(!valid(ip)||prefix<8||prefix>30)continue;try{LanSubnet subnet=LanSubnet.create(ip,prefix);String key=subnet.localIp+"/"+prefix;if(seen.add(key))result.add(subnet);}catch(IllegalArgumentException ignored){}}
        }}catch(SocketException ignored){return new Result(Collections.emptyList(),wifi);}
        Collections.sort(result,(a,b)->{boolean aw=eligible.getOrDefault(interfaceForIp(a.localIp,eligible),false),bw=eligible.getOrDefault(interfaceForIp(b.localIp,eligible),false);return Boolean.compare(bw,aw);});
        boolean wifiSubnet=false;for(LanSubnet subnet:result)if(eligible.getOrDefault(interfaceForIp(subnet.localIp,eligible),false)){wifiSubnet=true;break;}
        return new Result(result,wifi&&wifiSubnet);
    }
    public static boolean hasUsableLanWifi(Context context){return find(context).wifiAvailable;}
    private static String interfaceForIp(String ip,Map<String,Boolean> eligible){try{for(String name:eligible.keySet()){NetworkInterface ni=NetworkInterface.getByName(name);if(ni!=null)for(InterfaceAddress address:ni.getInterfaceAddresses())if(ip.equals(address.getAddress().getHostAddress()))return name;}}catch(SocketException ignored){}return "";}
    private static boolean excluded(String name){String lower=name.toLowerCase(Locale.ROOT);for(String prefix:EXCLUDED)if(lower.startsWith(prefix))return true;return false;}
    private static boolean valid(String ip){try{long value=LanSubnet.parseIpv4(ip);return value!=0&&value!=0xffffffffL&&(value>>>24)!=127&&!ip.startsWith("169.254.");}catch(IllegalArgumentException e){return false;}}
}
