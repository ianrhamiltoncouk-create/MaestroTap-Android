package com.maestrotap.app.camera

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.net.Socket

import java.net.InetSocketAddress

class StreamingClient {
    private val TAG = "StreamingClient"
    private var socket: Socket? = null
    private var outputStream: OutputStream? = null

    suspend fun connect(host: String, port: Int) {
        withContext(Dispatchers.IO) {
            try {
                socket = Socket().apply {
                    connect(InetSocketAddress(host, port), 5000)
                    tcpNoDelay = true
                    sendBufferSize = 65535
                }
                outputStream = socket?.getOutputStream()
                Log.d(TAG, "Connected to $host:$port")
            } catch (e: IOException) {
                Log.e(TAG, "Connection failed", e)
                throw e
            }
        }
    }

    var onError: (() -> Unit)? = null

    @Synchronized
    fun sendData(data: ByteArray) {
        if (outputStream == null) return
        try {
            outputStream?.write(data)
            outputStream?.flush()
        } catch (e: IOException) {
            Log.e(TAG, "Send data failed", e)
            onError?.invoke()
            disconnect()
        }
    }

    fun disconnect() {
        try {
            outputStream?.close()
            socket?.close()
            Log.d(TAG, "Disconnected")
        } catch (e: IOException) {
            Log.e(TAG, "Failed to disconnect cleanly", e)
        } finally {
            outputStream = null
            socket = null
        }
    }
}
