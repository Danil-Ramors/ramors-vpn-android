package ru.ramors.vpn.vpn

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

data class DiagItem(
    val title: String,
    val ok: Boolean,
    val detail: String,
)

object DnsDiagnostics {
    suspend fun run(dnsIp: String): List<DiagItem> = withContext(Dispatchers.IO) {
        val results = mutableListOf<DiagItem>()
        val domains = listOf("desk.ramors.ru", "auth.ramors.ru", "wiki.ramors.ru", "mtrack.metsukidev.ru")
        for (domain in domains) {
            val item = runCatching {
                val addrs = InetAddress.getAllByName(domain)
                val v4 = addrs.filterIsInstance<Inet4Address>().map { it.hostAddress }.distinct()
                if (v4.isNotEmpty()) {
                    DiagItem(domain, true, v4.joinToString(", "))
                } else {
                    DiagItem(domain, false, "IPv4-запись не найдена")
                }
            }.getOrElse {
                DiagItem(domain, false, it.message ?: "Ошибка DNS")
            }
            results.add(item)
        }

        val tcpItem = runCatching {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(dnsIp, 443), 3000)
            }
            DiagItem("HTTPS $dnsIp:443", true, "Порт 443 доступен")
        }.getOrElse {
            DiagItem("HTTPS $dnsIp:443", false, it.message ?: "Недоступен")
        }
        results.add(tcpItem)
        results
    }
}
