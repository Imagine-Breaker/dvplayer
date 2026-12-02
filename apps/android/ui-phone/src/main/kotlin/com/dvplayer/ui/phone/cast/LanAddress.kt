package com.dvplayer.ui.phone.cast

import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * 局域网地址：投屏时电视要能访问手机上的媒体桥，SSDP 也要从 Wi-Fi 网卡出去。
 *
 * 手机常同时有 VPN（tun0）和 Wi-Fi；VPN 的地址电视根本访问不到，所以直接排除
 * `tun*` / `ppp*`，其余按 `wlan*` / `ap*` / `eth*` 优先，再退回其它局域网 IPv4。
 */
internal object LanAddress {

    /** 当前局域网 IPv4；没有 Wi-Fi / 以太网时返回 null。 */
    fun pick(): String? = candidates().firstOrNull()?.second?.hostAddress

    /** 找到承载 [ip] 的网卡；SSDP 发送前用它把组播绑到 Wi-Fi。 */
    fun interfaceFor(ip: String?): NetworkInterface? {
        if (ip == null) return null
        return candidates().firstOrNull { it.second.hostAddress == ip }?.first
    }

    private fun candidates(): List<Pair<NetworkInterface, Inet4Address>> {
        val all = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        }.getOrDefault(emptyList())

        val found = all.filter { nic ->
            runCatching { nic.isUp && !nic.isLoopback }.getOrDefault(false)
        }.filterNot { nic ->
            // VPN / 点对点网卡的地址电视访问不到，宁可不投屏也不能给错地址。
            nic.name.startsWith("tun") || nic.name.startsWith("ppp")
        }.flatMap { nic ->
            runCatching {
                nic.inetAddresses.toList()
                    .filterIsInstance<Inet4Address>()
                    .filter { !it.isLoopbackAddress && it.isSiteLocalAddress }
                    .map { nic to it }
            }.getOrDefault(emptyList())
        }

        fun preferred(name: String) =
            name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("eth")

        return found.sortedBy { (nic, _) -> if (preferred(nic.name)) 0 else 1 }
    }
}
