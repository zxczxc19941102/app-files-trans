package com.lan.filetransfer;

import android.content.Context;
import android.net.*;
import com.lan.filetransfer.core.TransferServer;
import com.lan.filetransfer.core.LinkDisplayPolicy;
import java.net.*;
import java.util.*;

/** Interface discovery supports Wi-Fi and hotspot IPv4 without requesting location. */
public final class NetworkAddresses {
    private NetworkAddresses() { }
    public static final class Address {
        public final String ip, device; public final boolean recommended;
        Address(String ip,String device,boolean recommended){this.ip=ip;this.device=device;this.recommended=recommended;}
        public boolean usb(){return device.matches("(usb|rndis|ncm|eth_usb).*");}
        public boolean wireless(){return device.matches("(wlan|wifi|ap|swlan|softap|p2p).*");}
        public String url(){return "http://"+ip+":"+TransferServer.PORT;}
        @Override public String toString(){return (recommended?"推荐 · ":"")+ip+" ("+device+")";}
    }
    public static List<Address> find(Context context) {
        List<Address> result=new ArrayList<>();Set<String> preferred=new HashSet<>(), cellular=new HashSet<>();
        ConnectivityManager cm=(ConnectivityManager)context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if(cm!=null)for(Network n:cm.getAllNetworks()) {
            NetworkCapabilities cap=cm.getNetworkCapabilities(n);LinkProperties link=cm.getLinkProperties(n);
            if(cap!=null&&link!=null&&cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)){
                cellular.add(link.getInterfaceName());continue;
            }
            if(cap!=null&&link!=null&&(cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)||cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)))
                for(LinkAddress a:link.getLinkAddresses())preferred.add(a.getAddress().getHostAddress());
        }
        try {
            Enumeration<NetworkInterface> interfaces=NetworkInterface.getNetworkInterfaces();
            while(interfaces!=null&&interfaces.hasMoreElements()) {
                NetworkInterface device=interfaces.nextElement();String name=device.getName().toLowerCase(Locale.ROOT);
                if(!device.isUp()||device.isLoopback()||name.matches("(lo|dummy|tun|tap|ppp|rmnet|ccmni|vbox|docker|veth).*"))continue;
                Enumeration<InetAddress> ips=device.getInetAddresses();
                while(ips.hasMoreElements()) {
                    InetAddress ip=ips.nextElement();
                    if(!cellular.contains(name)&&LinkDisplayPolicy.eligible(name,ip))
                        result.add(new Address(ip.getHostAddress(),name,preferred.contains(ip.getHostAddress())));
                }
            }
        }catch(SocketException|SecurityException ignored){return result;}
        result.sort(Comparator.comparing((Address a)->!a.wireless()).thenComparing(a->!a.recommended).thenComparing(a->a.device));
        if(!result.isEmpty()&&result.stream().noneMatch(a->a.recommended)){Address a=result.get(0);result.set(0,new Address(a.ip,a.device,true));}
        return result;
    }
}
