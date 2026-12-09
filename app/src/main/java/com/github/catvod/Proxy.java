package com.github.catvod;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;

/**
 * 标准 TVBox 本地 Proxy 端口与地址桥接类（字段可见性与方法签名严格对齐 FongMi / OK影视 运行时）。
 */
public class Proxy {
    public static volatile int port = 9978;

    public static int getPort() {
        return port;
    }

    public static void set(int p) {
        if (p > 0) {
            port = p;
        }
    }

    public static String getUrl() {
        return getUrl(true);
    }

    public static String getUrl(boolean local) {
        String host = local ? "127.0.0.1" : getLocalIp();
        return "http://" + host + ":" + getPort() + "/proxy";
    }

    public static String getHostPort() {
        return "http://127.0.0.1:" + getPort();
    }

    /**
     * 获取本机局域网 IPv4 地址（优先 wlan/eth 接口），用于网盘扫码推送页（`http://<lanIp>:9978/proxy?do=pushinfo`）。
     */
    public static String getLocalIp() {
        String fallback = null;
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface iface = ifaces.nextElement();
                if (!iface.isUp() || iface.isLoopback() || iface.isVirtual()) {
                    continue;
                }
                String name = iface.getName() != null ? iface.getName().toLowerCase() : "";
                boolean preferred = name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("ap");
                Enumeration<InetAddress> addrs = iface.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress() && !addr.isLinkLocalAddress()) {
                        String ip = addr.getHostAddress();
                        if (ip != null && !ip.isEmpty()) {
                            if (preferred && addr.isSiteLocalAddress()) {
                                return ip;
                            }
                            if (fallback == null && addr.isSiteLocalAddress()) {
                                fallback = ip;
                            } else if (fallback == null) {
                                fallback = ip;
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return fallback != null ? fallback : "127.0.0.1";
    }
}
