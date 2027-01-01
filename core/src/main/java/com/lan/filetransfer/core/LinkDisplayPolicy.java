package com.lan.filetransfer.core;

import java.net.*;
import java.util.*;

public final class LinkDisplayPolicy {
    public final String status, address, detail, qr;
    private LinkDisplayPolicy(String status, String address, String detail, String qr) {
        this.status = status;
        this.address = address;
        this.detail = detail;
        this.qr = qr;
    }
    public static boolean eligible(String name, InetAddress ip) {
        return ip instanceof Inet4Address && ip.isSiteLocalAddress() &&
            !name.matches("(?i)(lo|dummy|tun|tap|ppp|rmnet|ccmni|wwan|pdp|clat|v4-|vbox|docker|veth|r_rmnet|cell|ccinet|vsim).*");
    }
    public static ServicePolicy.State state(boolean enabled, boolean lan, boolean usb, boolean bound) {
        return ServicePolicy.evaluate(enabled, lan || usb, bound, true);
    }
    private static boolean recent(long now, long at) { return at > 0 && now >= at && now-at <= 5000; }
    public static LinkDisplayPolicy select(boolean running, boolean usb, String wifi, String rndis,
                                           long adbAt, long rndisAt, long now) {
        if (!running) return new LinkDisplayPolicy("服务未运行", "启动后显示访问地址", "", "");
        if (!HostPolicy.isAllowed(wifi+":12123",false) || wifi.startsWith("127.")) wifi="";
        String qr = wifi.isEmpty() ? "" : "http://"+wifi+":12123";
        String backup = qr.isEmpty() ? "" : "Wi-Fi 备用："+qr;
        if (usb && recent(now,adbAt))
            return new LinkDisplayPolicy("USB 有线连接（ADB 隧道）","USB 隧道 · 本机 127.0.0.1:12123",
                "电脑访问端口以电脑程序为准"+(backup.isEmpty()?"":"\n"+backup),qr);
        if (usb && !rndis.isEmpty() && (recent(now,rndisAt) || wifi.isEmpty()))
            return new LinkDisplayPolicy("USB 有线网络（RNDIS）","http://"+rndis+":12123",backup,qr);
        if (!qr.isEmpty()) return new LinkDisplayPolicy("服务运行中",qr,"电脑浏览器输入以上地址即可互传",qr);
        if (usb) return new LinkDisplayPolicy("USB 有线服务已就绪 · 等待电脑连接",
            "手机服务 127.0.0.1:12123（由电脑经 USB 隧道访问）","","");
        return new LinkDisplayPolicy("等待网络：连接Wi-Fi或开启热点","","","");
    }
}
