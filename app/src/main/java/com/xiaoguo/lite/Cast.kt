// SPDX-License-Identifier: GPL-3.0-only
package com.xiaoguo.lite

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * "Send to TV" over the home network. Only a show id, title, cover and position travel; the TV
 * fetches the video itself. No pairing: anyone on the same Wi-Fi can send while the TV app is open.
 */
private const val SERVICE = "_xiaoguo._tcp."
private const val MAX_BYTES = 8192

class TvReceiver(context: Context, private val onWatch: (Watch) -> Unit) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var server: ServerSocket? = null
    private val registration = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) = Unit
        override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) = Unit
        override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
        override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) = Unit
    }

    fun start() {
        if (server != null) return
        val socket = runCatching { ServerSocket(0) }.getOrNull() ?: return
        server = socket
        nsd.registerService(NsdServiceInfo().apply {
            serviceName = "XiaoGuo ${Build.MODEL}"
            serviceType = SERVICE
            port = socket.localPort
        }, NsdManager.PROTOCOL_DNS_SD, registration)
        thread {
            while (!socket.isClosed) runCatching { socket.accept().use(::receive) }
        }
    }

    private fun receive(client: Socket) {
        client.soTimeout = 3000
        val buffer = ByteArray(MAX_BYTES)
        var size = 0
        val deadline = System.currentTimeMillis() + 5000
        val input = client.getInputStream()
        while (size < MAX_BYTES && System.currentTimeMillis() < deadline) {
            val read = input.read(buffer, size, MAX_BYTES - size)
            if (read < 0) break
            size += read
            if (buffer[size - 1] == '\n'.code.toByte()) break
        }
        val json = JSONObject(String(buffer, 0, size, Charsets.UTF_8))
        val show = Store.show(json) ?: return
        val watch =
            Watch(show, json.optInt("ep").coerceAtLeast(0), json.optLong("pos").coerceAtLeast(0))
        client.getOutputStream().write("OK\n".toByteArray())
        Handler(Looper.getMainLooper()).post { if (server != null) onWatch(watch) }
    }

    fun stop() {
        val socket = server ?: return
        server = null
        runCatching { nsd.unregisterService(registration) }
        runCatching { socket.close() }
    }
}

class TvFinder(context: Context, private val onChange: (List<NsdServiceInfo>) -> Unit) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val main = Handler(Looper.getMainLooper())
    private val found = linkedMapOf<String, NsdServiceInfo>()
    private val listener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(type: String) = Unit
        override fun onDiscoveryStopped(type: String) = Unit
        override fun onStartDiscoveryFailed(type: String, code: Int) = Unit
        override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
        override fun onServiceFound(info: NsdServiceInfo) =
            update { found[info.serviceName] = info }

        override fun onServiceLost(info: NsdServiceInfo) = update { found.remove(info.serviceName) }
    }

    private fun update(change: () -> Unit) {
        main.post { change(); onChange(found.values.toList()) }
    }

    fun start() {
        runCatching { nsd.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun stop() {
        runCatching { nsd.stopServiceDiscovery(listener) }
    }

    @Suppress("DEPRECATION")
    fun send(tv: NsdServiceInfo, watch: Watch, done: (Boolean) -> Unit) {
        nsd.resolveService(tv, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, code: Int) {
                main.post { done(false) }
            }

            override fun onServiceResolved(info: NsdServiceInfo) {
                thread {
                    val ok = runCatching {
                        Socket().use { socket ->
                            socket.connect(InetSocketAddress(info.host, info.port), 4000)
                            socket.soTimeout = 4000
                            val message = Store.json(watch.show).put("ep", watch.episode)
                                .put("pos", watch.positionMs)
                            socket.getOutputStream().write("$message\n".toByteArray())
                            socket.getInputStream().bufferedReader().readLine() == "OK"
                        }
                    }.getOrDefault(false)
                    main.post { done(ok) }
                }
            }
        })
    }
}
