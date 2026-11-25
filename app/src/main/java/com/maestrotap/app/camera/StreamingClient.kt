package com.maestrotap.app.camera

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.net.Socket

import java.net.InetSocketAddress
import java.io.DataOutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

class StreamingClient(context: Context? = null) {
    private val TAG = "StreamingClient"
    private val appContext = context?.applicationContext
    private var socket: Socket? = null
    private var outputStream: OutputStream? = null
    private var dataOutputStream: DataOutputStream? = null
    private var sessionToken: String? = null
    @Volatile private var endpointHost: String? = null
    @Volatile private var endpointPort: Int = 0
    @Volatile private var intentionallyDisconnected = false
    private val reconnecting = AtomicBoolean(false)
    private val frameQueue = ArrayBlockingQueue<ByteArray>(1)
    private val senderRunning = AtomicBoolean(false)
    @Volatile private var senderThread: Thread? = null

    suspend fun connect(host: String, port: Int, sessionToken: String) {
        withContext(Dispatchers.IO) {
            try {
                endpointHost = host
                endpointPort = port
                this@StreamingClient.sessionToken = sessionToken
                intentionallyDisconnected = false
                openConnection(host, port, sessionToken)
                startSenderLoop()
                Log.d(TAG, "Connected to $host:$port")
            } catch (e: IOException) {
                Log.e(TAG, "Connection failed", e)
                throw e
            }
        }
    }

    var onError: (() -> Unit)? = null

    fun sendData(data: ByteArray) {
        if (intentionallyDisconnected) return

        // CameraX already uses KEEP_ONLY_LATEST. Mirror that policy here so a
        // slow network/encryption cycle cannot queue stale frames or block the
        // camera analyzer thread.
        synchronized(frameQueue) {
            frameQueue.clear()
            frameQueue.offer(data)
        }
    }

    fun disconnect() {
        intentionallyDisconnected = true
        senderThread?.interrupt()
        frameQueue.clear()
        closeSocket()
        endpointHost = null
        endpointPort = 0
        sessionToken = null
        reconnecting.set(false)
    }

    @Synchronized
    private fun openConnection(host: String, port: Int, token: String) {
        closeSocket()
        val newSocket = createWifiSocket().apply {
            connect(InetSocketAddress(host, port), 5000)
            tcpNoDelay = true
            sendBufferSize = 65535
        }
        val stream = newSocket.getOutputStream()
        val dataStream = DataOutputStream(stream).apply {
            writeUTF(StagecastSecurity.sign(token, StagecastSecurity.streamPayload()))
            flush()
        }
        socket = newSocket
        outputStream = stream
        dataOutputStream = dataStream
    }

    private fun startSenderLoop() {
        if (!senderRunning.compareAndSet(false, true)) return
        senderThread = Thread {
            try {
                while (!intentionallyDisconnected) {
                    val data = try {
                        frameQueue.take()
                    } catch (_: InterruptedException) {
                        break
                    }
                    try {
                        writeFramePacket(data)
                    } catch (e: IOException) {
                        Log.e(TAG, "Send data failed", e)
                        startReconnectLoop()
                    }
                }
            } finally {
                senderRunning.set(false)
                senderThread = null
            }
        }.apply {
            name = "StagecastFrameSender"
            isDaemon = true
            start()
        }
    }

    @Synchronized
    @Throws(IOException::class)
    private fun writeFramePacket(packet: ByteArray) {
        val stream = dataOutputStream ?: return
        stream.write(packet)
        stream.flush()
    }

    private fun createWifiSocket(): Socket {
        val connectivity = appContext?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val wifiNetwork = connectivity?.allNetworks?.firstOrNull { network ->
            connectivity.getNetworkCapabilities(network)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        if (wifiNetwork != null) {
            Log.d(TAG, "Binding receiver socket directly to Wi-Fi")
            return wifiNetwork.socketFactory.createSocket()
        }
        Log.w(TAG, "No Wi-Fi network handle available; using default route")
        return Socket()
    }

    private fun startReconnectLoop() {
        if (intentionallyDisconnected || !reconnecting.compareAndSet(false, true)) return
        closeSocket()
        Thread {
            while (!intentionallyDisconnected) {
                val host = endpointHost
                val port = endpointPort
                val token = sessionToken
                if (host == null || port == 0 || token == null) break
                try {
                    openConnection(host, port, token)
                    reconnecting.set(false)
                    Log.i(TAG, "Automatically reconnected to $host:$port")
                    return@Thread
                } catch (e: IOException) {
                    Log.w(TAG, "Receiver unavailable; retrying in 2 seconds")
                }
                try {
                    Thread.sleep(2_000)
                } catch (_: InterruptedException) {
                    break
                }
            }
            reconnecting.set(false)
            if (!intentionallyDisconnected) onError?.invoke()
        }.apply { name = "StagecastReconnect"; isDaemon = true }.start()
    }

    @Synchronized
    private fun closeSocket() {
        try {
            outputStream?.close()
            socket?.close()
        } catch (e: IOException) {
            Log.e(TAG, "Failed to disconnect cleanly", e)
        } finally {
            dataOutputStream = null
            outputStream = null
            socket = null
        }
    }
}
