package io.github.fate_grand_automata.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.annotation.RequiresApi
import dagger.hilt.android.AndroidEntryPoint
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.capture.DnsPackets
import io.github.fate_grand_automata.ui.main.MainActivity
import io.github.fate_grand_automata.ui.prefs.AppLanguageStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import timber.log.Timber
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors
import javax.inject.Inject

/**
 * Routes installed KR and enabled JP game apps into a local read-only proxy. The VPN needs default routes and a DNS
 * server: with a narrow route Android does not deliver [Builder.setHttpProxy] to the app. Packets
 * that reach the tun are dropped, except DNS to the fake resolver, which is forwarded.
 */
@RequiresApi(Build.VERSION_CODES.Q)
@AndroidEntryPoint
class CaptureVpnService : VpnService() {
    @Inject lateinit var prefs: PrefsCore
    private val jpScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tun: ParcelFileDescriptor? = null
    private var proxy: ProxyServer? = null
    private var drain: Thread? = null
    private val dnsPool = Executors.newCachedThreadPool()
    private var stopReason = CaptureStopReason.User

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguageStore.wrap(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        CaptureTracker.init(applicationContext)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForegroundService() must be answered with startForeground() even when we stop at once.
        startForegroundNotification()
        if (intent?.action == ACTION_STOP) {
            stopAll(CaptureStopReason.User)
            return START_NOT_STICKY
        }
        if (tun != null) return START_NOT_STICKY
        JpCaptureStart.start(
            jpScope,
            captureFeaturesAvailable(prefs.captureTrackerEnabled.get(), Build.VERSION.SDK_INT),
            prefs.captureJpRoot.get(),
            RootCaInjector(applicationContext),
        ) { message ->
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
            }
        }
        try {
            check(CertificateSaveGuard.beginVpn()) { "Certificate save in progress" }
            val jpEnabled = prefs.captureJpRoot.get()
            val contexts = captureServerContexts(
                if (CertStore.exists(this)) CertStore.serverContext(this) else null,
                if (jpEnabled && CertStore.existsJp(this)) CertStore.jpServerContext(this) else null,
                jpEnabled,
            )
            if (contexts.isEmpty()) Timber.w("Capture: no certificate, the game host is tunnelled and not read")
            val p = ProxyServer(contexts, supportListCriteria = SupportListFilterState::criteria)
            val port = p.start()
            proxy = p

            val builder = Builder()
                .addAddress("10.255.77.1", 32)
                .addRoute("0.0.0.0", 0)
                .addAddress("fd00:77::1", 128)
                .addRoute("::", 0)
                .addDnsServer(FAKE_DNS)
                .setSession(getString(R.string.capture_notification_title))
                .setBlocking(false)
                .setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", port))
            var allowed = 0
            for (name in allowedGamePackages(installedGamePackages(this), jpEnabled)) {
                try {
                    builder.addAllowedApplication(name)
                    allowed++
                } catch (_: PackageManager.NameNotFoundException) {
                    // The app may have been removed after the installed-package check.
                }
            }
            if (allowed == 0) {
                stopAll(CaptureStopReason.Error)
                return START_NOT_STICKY
            }
            val fd = builder.establish()
            if (fd == null) {
                Timber.w("Capture: VPN permission is missing")
                stopAll(CaptureStopReason.Error)
                return START_NOT_STICKY
            }
            tun = fd
            CaptureTracker.setRunning(true)
            drain = Thread({ drainTun(fd) }, "capture-tun").apply {
                isDaemon = true
                start()
            }
            Timber.i("Capture: VPN started")
        } catch (e: Exception) {
            Timber.w("Capture: VPN start failed (%s)", e.javaClass.simpleName)
            stopAll(CaptureStopReason.Error)
        }
        return START_NOT_STICKY
    }

    private fun drainTun(fd: ParcelFileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        runTunDrainLoop(
            readPacket = { buf -> input.read(buf) },
            submitDns = { query ->
                dnsPool.execute {
                    runCatching {
                        val answer = forwardDns(query.payload) ?: return@runCatching
                        val reply = DnsPackets.reply(query, answer)
                        synchronized(output) { output.write(reply) }
                    }
                }
            },
            onFatal = {
                // Stop on the main thread only if this drain's fd is still active; stopAll mutates service state.
                Handler(Looper.getMainLooper()).post {
                    if (tun === fd) {
                        stopAll(CaptureStopReason.Error)
                    }
                }
            },
        )
    }

    /** Sends one DNS payload through a protected socket to the underlying network's resolvers. */
    private fun forwardDns(payload: ByteArray): ByteArray? {
        for (server in dnsServers()) {
            try {
                DatagramSocket().use { socket ->
                    if (!protect(socket)) return@use
                    socket.soTimeout = 3000
                    socket.send(DatagramPacket(payload, payload.size, server, 53))
                    val buf = ByteArray(4096)
                    val packet = DatagramPacket(buf, buf.size)
                    socket.receive(packet)
                    if (packet.length >= 12) return buf.copyOf(packet.length)
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun dnsServers(): List<InetAddress> {
        val cm = getSystemService(ConnectivityManager::class.java)
        val system = runCatching {
            cm.allNetworks
                .filter {
                    cm.getNetworkCapabilities(it)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) ==
                        false
                }
                .flatMap { cm.getLinkProperties(it)?.dnsServers.orEmpty() }
                .filterIsInstance<java.net.Inet4Address>()
        }.getOrDefault(emptyList())
        val fallback = listOf("8.8.8.8", "1.1.1.1").map { InetAddress.getByName(it) }
        return (system + fallback).distinct()
    }

    private fun startForegroundNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                getString(R.string.capture_notification_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, CaptureVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle(getString(R.string.capture_notification_title))
            .setContentText(getString(R.string.capture_notification_text))
            .setSmallIcon(R.drawable.ic_key)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, getString(R.string.capture_notification_stop), stop).build())
            .setOngoing(true)
            .build()
        // The specialUse type is unknown before Android 14; passing it earlier can throw.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    fun stopAll(reason: CaptureStopReason) {
        stopReason = reason
        drain?.interrupt()
        drain = null
        runCatching { tun?.close() }
        tun = null
        proxy?.stop()
        proxy = null
        CertificateSaveGuard.endVpn()
        CaptureTracker.setRunning(false, reason)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        Timber.i("Capture: VPN stopped (%s)", reason)
    }

    override fun onRevoke() {
        // Another VPN took over, or the user removed the permission.
        stopAll(CaptureStopReason.Revoked)
    }

    override fun onDestroy() {
        jpScope.cancel()
        if (CaptureTracker.running.value) stopAll(stopReason)
        dnsPool.shutdownNow()
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "io.github.fate_grand_automata.capture.STOP"
        const val GAME_PACKAGE = "com.netmarble.fgok"
        const val JP_GAME_PACKAGE = "com.aniplex.fategrandorder"
        private const val FAKE_DNS = "10.255.77.2"
        private const val CHANNEL = "capture"
        private const val NOTIFICATION_ID = 77

        @Volatile
        var instance: CaptureVpnService? = null
            private set
    }
}

/**
 * Drains packets from the VPN tun until the fd is closed or an unhandled [Throwable] escapes.
 * Non-[Exception] throwables (such as [OutOfMemoryError] from the DNS pool) are reported via [onFatal]
 * so the caller can tear down the VPN cleanly instead of leaving DNS dead.
 */
internal fun runTunDrainLoop(
    readPacket: (ByteArray) -> Int,
    submitDns: (DnsPackets.Query) -> Unit,
    onFatal: (Throwable) -> Unit,
) {
    val buf = ByteArray(32 * 1024)
    try {
        while (!Thread.currentThread().isInterrupted) {
            val n = readPacket(buf)
            if (n <= 0) {
                Thread.sleep(20)
                continue
            }
            // Everything but DNS to the fake resolver is dropped.
            val query = DnsPackets.parse(buf, n) ?: continue
            submitDns(query)
        }
    } catch (_: Exception) {
    } catch (t: Throwable) {
        Timber.w("Capture: VPN drain error %s", t.javaClass.simpleName)
        onFatal(t)
    }
}
