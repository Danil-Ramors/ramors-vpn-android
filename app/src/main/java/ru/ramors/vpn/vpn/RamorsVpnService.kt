package ru.ramors.vpn.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.infradead.libopenconnect.LibOpenConnect
import ru.ramors.vpn.MainActivity
import ru.ramors.vpn.R
import ru.ramors.vpn.data.VpnDefaults
import ru.ramors.vpn.data.VpnPrefs
import java.net.Inet4Address
import java.util.concurrent.atomic.AtomicBoolean

class RamorsVpnService : VpnService() {

    @Volatile
    private var openConnect: LibOpenConnect? = null

    @Volatile
    private var tunFd: ParcelFileDescriptor? = null

    private var workerThread: Thread? = null
    private val stopping = AtomicBoolean(false)

    private lateinit var prefs: VpnPrefs

    override fun onCreate() {
        super.onCreate()
        prefs = VpnPrefs(applicationContext)
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                VpnState.log("Отключение по запросу пользователя...")
                disconnect()
                return START_NOT_STICKY
            }
            ACTION_CONNECT -> {
                val server = intent.getStringExtra(EXTRA_SERVER)?.trim().orEmpty()
                    .ifBlank { VpnDefaults.SERVER }
                val group = intent.getStringExtra(EXTRA_GROUP)?.trim().orEmpty()
                    .ifBlank { VpnDefaults.GROUP_TEAM }
                val username = intent.getStringExtra(EXTRA_USERNAME)?.trim().orEmpty()
                val password = intent.getStringExtra(EXTRA_PASSWORD).orEmpty()
                val otp = intent.getStringExtra(EXTRA_OTP)?.trim().orEmpty()
                val dnsServer = intent.getStringExtra(EXTRA_DNS_SERVER)?.trim().orEmpty()
                    .ifBlank { VpnDefaults.DNS_SERVER }

                // Clear sensitive extras immediately so memory doesn't retain OTP/password
                intent.removeExtra(EXTRA_PASSWORD)
                intent.removeExtra(EXTRA_OTP)

                startForegroundCompat(buildNotification("Подключение к $server...", false))
                startConnection(server, group, username, password, otp, dnsServer)
                return START_NOT_STICKY
            }
            else -> return START_NOT_STICKY
        }
    }

    override fun onRevoke() {
        VpnState.log("Android отозвал разрешение VPN — отключаюсь.")
        disconnect()
        super.onRevoke()
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun startConnection(
        server: String,
        group: String,
        username: String,
        password: String,
        initialOtp: String,
        dnsServer: String,
    ) {
        stopWorkerOnly()
        stopping.set(false)

        VpnState.update {
            it.copy(
                state = ConnectionState.CONNECTING,
                server = server,
                group = group,
                username = username,
                dnsServer = dnsServer,
                vpnIp = "",
                tunnelMode = "OpenConnect",
                cipher = "",
                connectedAtMs = null,
                txBytes = 0L,
                rxBytes = 0L,
                lastError = "",
                certPrompt = null,
            )
        }
        VpnState.log("Подключение к $server (группа: $group, логин: $username)...")

        workerThread = Thread({
            runOpenConnectSession(server, group, username, password, initialOtp, dnsServer)
        }, "ramors-openconnect").apply { start() }
    }

    private fun runOpenConnectSession(
        server: String,
        group: String,
        username: String,
        password: String,
        initialOtp: String,
        fallbackDns: String,
    ) {
        var otpValue = initialOtp
        var passwordSent = false
        var otpSent = false
        var groupSelected = false
        var errorMsg = ""

        val loaded = runCatching { System.loadLibrary("openconnect") }
        if (loaded.isFailure) {
            val msg = "Не загружена библиотека libopenconnect.so (${loaded.exceptionOrNull()?.message}). " +
                "Установите официальный релиз APK из GitHub Actions."
            finishWithError(msg)
            return
        }

        val normalizedUrl = if (server.startsWith("http://") || server.startsWith("https://")) {
            server
        } else {
            "https://$server"
        }
        val serverHost = extractHost(normalizedUrl)

        val oc = object : LibOpenConnect("RAMORS VPN Android") {
            override fun onProcessAuthForm(authForm: AuthForm): Int {
                if (isCanceled || stopping.get()) return OC_FORM_RESULT_CANCELLED

                if (!authForm.error.isNullOrBlank()) {
                    VpnState.log("Сервер: ${authForm.error}")
                    if (otpSent) {
                        errorMsg = "Неверный или просроченный 2FA-код."
                        return OC_FORM_RESULT_CANCELLED
                    }
                    if (passwordSent) {
                        errorMsg = "Неверный логин или пароль."
                        return OC_FORM_RESULT_CANCELLED
                    }
                }

                // 1. Select requested authgroup (admins / team) if server offers a choice
                val groupOpt = authForm.authgroupOpt
                if (groupOpt != null && groupOpt.choices.isNotEmpty() && !groupSelected) {
                    val targetIdx = groupOpt.choices.indexOfFirst {
                        it.name.equals(group, ignoreCase = true) ||
                            it.label.equals(group, ignoreCase = true)
                    }
                    if (targetIdx >= 0) {
                        val targetName = groupOpt.choices[targetIdx].name
                        if (!targetName.equals(groupOpt.value, ignoreCase = true)) {
                            groupOpt.value = targetName
                            authForm.authgroupSelection = targetIdx
                            groupSelected = true
                            VpnState.log("Выбрана группа: $targetName")
                            return OC_FORM_RESULT_NEWGROUP
                        }
                        groupSelected = true
                    }
                }

                var filledSomething = false
                for (opt in authForm.opts) {
                    if (opt == groupOpt) continue
                    when (opt.type) {
                        OC_FORM_OPT_TEXT -> {
                            if (opt.name.equals("username", ignoreCase = true) ||
                                opt.label.contains("user", ignoreCase = true)
                            ) {
                                opt.value = username
                                filledSomething = true
                            }
                        }
                        OC_FORM_OPT_PASSWORD -> {
                            val label = (opt.label ?: "").lowercase()
                            val name = (opt.name ?: "").lowercase()
                            val looksLikeOtp = label.contains("otp") ||
                                label.contains("one-time") ||
                                label.contains("token") ||
                                label.contains("verification") ||
                                label.contains("код") ||
                                name.contains("otp") ||
                                name.contains("secondary") ||
                                passwordSent

                            if (looksLikeOtp) {
                                if (otpSent) {
                                    errorMsg = "Неверный или устаревший 2FA-код."
                                    return OC_FORM_RESULT_CANCELLED
                                }
                                if (otpValue.isBlank()) {
                                    errorMsg = if (group == VpnDefaults.GROUP_ADMINS) {
                                        "Для группы Admins требуется 6-значный 2FA-код."
                                    } else {
                                        "Сервер запросил одноразовый 2FA-код."
                                    }
                                    return OC_FORM_RESULT_CANCELLED
                                }
                                opt.value = otpValue
                                otpValue = "" // wipe from memory immediately
                                otpSent = true
                                filledSomething = true
                                VpnState.log("Отправляю 2FA-код...")
                            } else {
                                if (passwordSent) {
                                    errorMsg = "Неверный логин или пароль."
                                    return OC_FORM_RESULT_CANCELLED
                                }
                                opt.value = password
                                passwordSent = true
                                filledSomething = true
                                VpnState.log("Отправляю учётные данные...")
                            }
                        }
                        OC_FORM_OPT_SELECT -> {
                            if (opt.value.isNullOrBlank() && opt.choices.isNotEmpty()) {
                                opt.value = opt.choices[0].name
                            }
                        }
                    }
                }

                return if (filledSomething) OC_FORM_RESULT_OK else {
                    errorMsg = "Сервер запросил неизвестную форму входа."
                    OC_FORM_RESULT_CANCELLED
                }
            }

            override fun onValidatePeerCert(msg: String?): Int {
                if (isCanceled || stopping.get()) return -1
                val hash = peerCertHash.orEmpty()
                if (hash.isNotBlank() && prefs.isCertTrusted(serverHost, hash)) {
                    VpnState.log("Сертификат сервера подтверждён (закреплён).")
                    return 0
                }
                val details = peerCertDetails.orEmpty()
                val decision = CompletableDeferred<Boolean>()
                VpnState.update {
                    it.copy(
                        certPrompt = CertPrompt(
                            host = serverHost,
                            hash = hash,
                            details = details,
                            reason = msg ?: "Не удалось автоматически проверить сертификат сервера",
                            decision = decision,
                        )
                    )
                }
                VpnState.log("Требуется подтверждение сертификата сервера $serverHost")
                val accepted = runBlocking { decision.await() }
                if (accepted && hash.isNotBlank()) {
                    prefs.trustCert(serverHost, hash)
                    VpnState.log("Сертификат сохранён как доверенный.")
                    return 0
                }
                errorMsg = "Сертификат сервера отклонён."
                return -1
            }

            override fun onProtectSocket(fd: Int) {
                protect(fd)
            }

            override fun onSetupTun() {
                // Setup is handled right after makeCSTPConnection() with IPInfo
            }

            override fun onStatsUpdate(stats: VPNStats?) {
                if (stats == null) return
                VpnState.update { cur -> cur.copy(txBytes = stats.txBytes, rxBytes = stats.rxBytes) }
            }

            override fun onReconnected() {
                VpnState.log("Соединение переподключено.")
            }

            override fun onProgress(level: Int, msg: String?) {
                if (!msg.isNullOrBlank() && level <= PRG_INFO) {
                    VpnState.log(msg)
                }
            }
        }

        openConnect = oc
        try {
            oc.setLogLevel(LibOpenConnect.PRG_INFO)
            oc.setProtocol("anyconnect")
            oc.setReportedOS("android")
            oc.setSystemTrust(true)
            oc.setDPD(30)

            var ret = oc.parseURL(normalizedUrl)
            if (ret != 0) {
                finishWithError("Некорректный адрес сервера: $server")
                return
            }

            ret = oc.obtainCookie()
            if (ret != 0 || stopping.get() || oc.isCanceled) {
                if (stopping.get()) {
                    finishDisconnected()
                } else {
                    finishWithError(errorMsg.ifBlank { "Ошибка авторизации (код $ret). Проверьте логин, пароль и 2FA." })
                }
                return
            }

            ret = oc.makeCSTPConnection()
            if (ret != 0 || stopping.get() || oc.isCanceled) {
                if (stopping.get()) finishDisconnected()
                else finishWithError("Не удалось установить TLS-туннель (код $ret).")
                return
            }

            val ipInfo = oc.ipInfo
            val vpnAddr = ipInfo?.addr.orEmpty()
            val prefixLen = netmaskToPrefix(ipInfo?.netmask)
            val mtu = if (ipInfo != null && ipInfo.MTU in 1200..1500) ipInfo.MTU else 1406

            val builder = Builder()
                .setSession("RAMORS VPN ($group)")
                .setMtu(mtu)
                .setBlocking(false)

            if (vpnAddr.isNotBlank()) {
                builder.addAddress(vpnAddr, prefixLen)
            } else {
                finishWithError("Сервер не выдал IP-адрес туннелю.")
                return
            }

            // Routes pushed by ocserv (fallback matches CT 101 config-per-group)
            val routes = ipInfo?.splitIncludes?.takeIf { it.isNotEmpty() }
                ?: if (group == VpnDefaults.GROUP_ADMINS) {
                    listOf("192.168.31.0/255.255.255.0", "192.168.1.0/255.255.255.0")
                } else {
                    listOf("192.168.31.55/255.255.255.255", "192.168.31.50/255.255.255.255")
                }

            var routesAdded = 0
            for (r in routes) {
                parseRoute(r)?.let { (addr, pref) ->
                    runCatching {
                        builder.addRoute(addr, pref)
                        routesAdded += 1
                    }.onFailure {
                        VpnState.log("Пропущен маршрут $r: ${it.message}")
                    }
                }
            }
            if (routesAdded == 0) {
                builder.addRoute("192.168.31.55", 32)
                builder.addRoute("192.168.31.50", 32)
            }

            // DNS servers pushed by ocserv (fallback 192.168.31.55)
            val dnsList = ipInfo?.DNS?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }
                ?: listOf(fallbackDns)
            for (d in dnsList) {
                runCatching { builder.addDnsServer(d) }
            }
            VpnDefaults.DNS_DOMAINS.forEach { domain ->
                runCatching { builder.addSearchDomain(domain) }
            }

            val pfd = builder.establish()
            if (pfd == null) {
                finishWithError("Не удалось создать TUN-интерфейс Android (разрешение отозвано?).")
                return
            }
            tunFd = pfd

            ret = oc.setupTunFD(pfd.fd)
            if (ret != 0) {
                finishWithError("Ошибка привязки TUN-интерфейса (код $ret).")
                return
            }

            val dtlsOk = oc.setupDTLS(60) == 0
            val cstpCipher = oc.cstpCipher.orEmpty()
            val dtlsCipher = if (dtlsOk) oc.dtlsCipher.orEmpty() else ""
            val activeDns = dnsList.firstOrNull() ?: fallbackDns
            val modeLabel = if (dtlsCipher.isNotBlank()) "DTLS" else "TLS"

            VpnState.update {
                it.copy(
                    state = ConnectionState.CONNECTED,
                    vpnIp = vpnAddr,
                    dnsServer = activeDns,
                    tunnelMode = modeLabel,
                    cipher = dtlsCipher.ifBlank { cstpCipher },
                    connectedAtMs = System.currentTimeMillis(),
                    lastError = "",
                )
            }
            VpnState.log("Подключено: $vpnAddr · $modeLabel · DNS $activeDns")
            updateNotification("Подключено · $vpnAddr ($group)", true)

            // Run event loop until cancelled or fatal error
            oc.mainloop(300, LibOpenConnect.RECONNECT_INTERVAL_MIN)

            if (stopping.get() || oc.isCanceled) {
                finishDisconnected()
            } else {
                finishWithError("Соединение с VPN разорвано.")
            }
        } catch (t: Throwable) {
            if (stopping.get()) {
                finishDisconnected()
            } else {
                finishWithError("Ошибка VPN: ${t.message ?: t.javaClass.simpleName}")
            }
        } finally {
            otpValue = ""
            runCatching { tunFd?.close() }
            tunFd = null
            runCatching { oc.destroy() }
            if (openConnect === oc) openConnect = null
        }
    }

    private fun finishWithError(message: String) {
        VpnState.log("Ошибка: $message")
        VpnState.update {
            it.copy(
                state = ConnectionState.ERROR,
                vpnIp = "",
                connectedAtMs = null,
                lastError = message,
                certPrompt = null,
            )
        }
        stopForegroundSafe()
        stopSelf()
    }

    private fun finishDisconnected() {
        VpnState.log("Туннель закрыт.")
        VpnState.update {
            it.copy(
                state = ConnectionState.DISCONNECTED,
                vpnIp = "",
                connectedAtMs = null,
                lastError = "",
                certPrompt = null,
            )
        }
        stopForegroundSafe()
        stopSelf()
    }

    private fun stopWorkerOnly() {
        stopping.set(true)
        VpnState.resolveCertPrompt(false)
        openConnect?.let { runCatching { it.cancel() } }
        workerThread?.let { t ->
            if (t !== Thread.currentThread()) {
                runCatching { t.join(2500) }
            }
        }
        workerThread = null
        runCatching { tunFd?.close() }
        tunFd = null
    }

    private fun disconnect() {
        VpnState.update {
            if (it.state == ConnectionState.DISCONNECTED) it
            else it.copy(state = ConnectionState.DISCONNECTING)
        }
        stopWorkerOnly()
        VpnState.update {
            it.copy(
                state = ConnectionState.DISCONNECTED,
                vpnIp = "",
                connectedAtMs = null,
                certPrompt = null,
            )
        }
        stopForegroundSafe()
        stopSelf()
    }

    private fun extractHost(url: String): String {
        val noProto = url.substringAfter("://", url)
        val authority = noProto.substringBefore('/').substringBefore('?')
        return authority.substringBefore(':').lowercase()
    }

    private fun parseRoute(raw: String): Pair<String, Int>? {
        val clean = raw.trim()
        if (clean.isEmpty()) return null
        val parts = clean.split('/')
        if (parts.size != 2) return null
        val ip = parts[0].trim()
        val maskPart = parts[1].trim()
        val prefix = maskPart.toIntOrNull() ?: netmaskToPrefix(maskPart)
        if (prefix !in 0..32) return null
        return ip to prefix
    }

    private fun netmaskToPrefix(netmask: String?): Int {
        if (netmask.isNullOrBlank()) return 24
        return runCatching {
            val addr = Inet4Address.getByName(netmask.trim())
            val bytes = addr.address
            var bits = 0
            for (b in bytes) {
                bits += Integer.bitCount(b.toInt() and 0xFF)
            }
            bits.coerceIn(0, 32)
        }.getOrDefault(24)
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.vpn_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.vpn_channel_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String, showDisconnect: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_vpn_shield)
            .setContentTitle("RAMORS VPN")
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (showDisconnect) {
            val discIntent = PendingIntent.getService(
                this,
                1,
                Intent(this, RamorsVpnService::class.java).apply { action = ACTION_DISCONNECT },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, "Отключить", discIntent)
        }
        return builder.build()
    }

    private fun updateNotification(text: String, showDisconnect: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(text, showDisconnect))
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun stopForegroundSafe() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    companion object {
        const val ACTION_CONNECT = "ru.ramors.vpn.action.CONNECT"
        const val ACTION_DISCONNECT = "ru.ramors.vpn.action.DISCONNECT"
        const val EXTRA_SERVER = "server"
        const val EXTRA_GROUP = "group"
        const val EXTRA_USERNAME = "username"
        const val EXTRA_PASSWORD = "password"
        const val EXTRA_OTP = "otp"
        const val EXTRA_DNS_SERVER = "dns_server"

        private const val CHANNEL_ID = "ramors_vpn_status"
        private const val NOTIF_ID = 101
    }
}
