package org.nettyrpc.netty.tools;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Enumeration;

public class IpTools {
    public static String getLocalIp() throws SocketException {
        Enumeration<NetworkInterface> interfaces =
                NetworkInterface.getNetworkInterfaces();

        while (interfaces.hasMoreElements()) {
            NetworkInterface networkInterface = interfaces.nextElement();

            if (!networkInterface.isUp()
                    || networkInterface.isLoopback()
                    || networkInterface.isVirtual()) {
                continue;
            }

            Enumeration<InetAddress> addresses =
                    networkInterface.getInetAddresses();

            while (addresses.hasMoreElements()) {
                InetAddress address = addresses.nextElement();

                if (address instanceof Inet4Address
                        && !address.isLoopbackAddress()) {
                    return address.getHostAddress();
                }
            }
        }

        throw new IllegalStateException("无法获取本机 IPv4 地址");
    }
    public static String getWlanIp() throws SocketException {
        Enumeration<NetworkInterface> interfaces =
                NetworkInterface.getNetworkInterfaces();

        while (interfaces.hasMoreElements()) {
            NetworkInterface networkInterface = interfaces.nextElement();

            String name = networkInterface.getName();
            String displayName = networkInterface.getDisplayName();

            if (!networkInterface.isUp()) {
                continue;
            }

            // Windows 上可能叫 WLAN、Wi-Fi 等
            if (!(name.toLowerCase().contains("wlan")
                    || name.toLowerCase().contains("wi-fi")
                    || displayName.toLowerCase().contains("wlan")
                    || displayName.toLowerCase().contains("wi-fi"))) {
                continue;
            }

            Enumeration<InetAddress> addresses =
                    networkInterface.getInetAddresses();

            while (addresses.hasMoreElements()) {
                InetAddress address = addresses.nextElement();

                if (address instanceof Inet4Address
                        && !address.isLoopbackAddress()) {
                    return address.getHostAddress();
                }
            }
        }

        throw new IllegalStateException("没有找到 WLAN IPv4 地址");
    }
}
