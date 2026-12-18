package com.localp2pvideocall.call

import android.util.Log
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val TAG = "P2PSignaling"

/** Port the Host tries first. If it is taken we fall back to any free port (NSD advertises the real one). */
const val DEFAULT_PORT = 8890

private const val PING_INTERVAL_MS = 2_000L
private const val READ_TIMEOUT_MS = 7_000 // ~3 missed pings => the peer is gone
private const val CONNECT_TIMEOUT_MS = 5_000

/**
 * One TCP connection carrying newline-delimited JSON messages ("JSON lines").
 *
 * Both ends send a ping every 2 s. If nothing arrives for 7 s the read times out and the
 * connection is reported closed. Without this, plain TCP can take minutes to notice that
 * Wi-Fi was switched off or the phone walked out of range.
 */
class SignalingConnection(
    private val socket: Socket,
    private val onMessage: (SignalingConnection, JSONObject) -> Unit,
    private val onClosed: (SignalingConnection) -> Unit,
) {
    private val writer = socket.getOutputStream().bufferedWriter(Charsets.UTF_8)
    private val pinger = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var closed = false

    fun start() {
        socket.tcpNoDelay = true
        socket.soTimeout = READ_TIMEOUT_MS
        pinger.scheduleWithFixedDelay(
            { send(JSONObject().put("type", "ping")) }, 0, PING_INTERVAL_MS, TimeUnit.MILLISECONDS,
        )
        thread(name = "p2p-signaling-reader", isDaemon = true) { readLoop() }
    }

    private fun readLoop() {
        try {
            val reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)
            while (!closed) {
                val line = reader.readLine() ?: break // EOF: the peer closed the socket
                val msg = try {
                    JSONObject(line)
                } catch (e: JSONException) {
                    Log.w(TAG, "Ignoring malformed message")
                    continue
                }
                if (msg.optString("type") != "ping") onMessage(this, msg) // pings only keep the read timeout alive
            }
        } catch (e: IOException) {
            if (!closed) Log.w(TAG, "Connection lost: ${e.message}")
        }
        val closedByPeerOrNetwork = !closed
        close()
        if (closedByPeerOrNetwork) onClosed(this) // we don't report closes we asked for ourselves
    }

    /** Safe to call from any thread. Failures close the socket; the reader thread then reports it. */
    fun send(msg: JSONObject) {
        if (closed) return
        try {
            synchronized(writer) {
                writer.write(msg.toString()) // JSONObject escapes the \r\n inside SDP, so one message = one line
                writer.write("\n")
                writer.flush()
            }
        } catch (e: IOException) {
            Log.w(TAG, "Send failed: ${e.message}")
            runCatching { socket.close() }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        pinger.shutdownNow()
        runCatching { socket.close() }
    }
}

/** The Host's listening socket. Every accepted socket is handed to [onSocket] (on the accept thread). */
class SignalingServer(private val onSocket: (Socket) -> Unit) {
    private val server: ServerSocket = try {
        ServerSocket(DEFAULT_PORT)
    } catch (e: IOException) {
        ServerSocket(0)
    }

    val port: Int get() = server.localPort

    init {
        thread(name = "p2p-signaling-accept", isDaemon = true) {
            while (!server.isClosed) {
                try {
                    onSocket(server.accept())
                } catch (e: IOException) {
                    break // server.close() was called
                }
            }
        }
    }

    fun close() {
        runCatching { server.close() }
    }
}

/** Blocking connect with a timeout. Call it off the main thread. */
fun connectSocket(ip: String, port: Int): Socket =
    Socket().apply { connect(InetSocketAddress(ip, port), CONNECT_TIMEOUT_MS) }

/**
 * This device's LAN IPv4 addresses, Wi-Fi / hotspot interfaces first (wlan0, ap0, swlan0...),
 * so the first entry is the one to show the user.
 */
fun localIpv4Addresses(): List<String> = try {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .sortedBy { if (it.name.contains("wlan") || it.name.startsWith("ap")) 0 else 1 }
        .flatMap { it.inetAddresses.toList() }
        .filter { it is Inet4Address && it.isSiteLocalAddress }
        .mapNotNull { it.hostAddress }
} catch (e: Exception) {
    emptyList()
}
