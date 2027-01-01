package com.lan.filetransfer.core;

public final class HostPolicy {
    private HostPolicy() {}
    public static boolean isAllowed(String host, boolean loopback) {
        if (host == null) return false;
        int split = host.indexOf(':');
        if (split < 1) return false;
        String ip = host.substring(0, split), port = host.substring(split + 1);
        if (loopback && ("localhost".equalsIgnoreCase(ip) || "127.0.0.1".equals(ip))) {
            return port.matches("[0-9]{1,5}") && Integer.parseInt(port) > 0 && Integer.parseInt(port) <= 65535;
        }
        if (!port.equals("12123") || !ip.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) return false;
        for (String part : ip.split("\\.")) if (Integer.parseInt(part) > 255) return false;
        return true;
    }
}
