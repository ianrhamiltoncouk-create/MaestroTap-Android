package com.maestrotap.app.camera

import android.app.PictureInPictureParams
import android.content.Context
import android.graphics.BitmapFactory
import android.net.wifi.WifiManager
import android.util.Log
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.Formatter
import java.net.NetworkInterface
import java.util.Collections
import java.net.InetSocketAddress

fun getLocalIpAddress(): String {
    try {
        val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
        for (intf in interfaces) {
            val addrs = Collections.list(intf.inetAddresses)
            for (addr in addrs) {
                if (!addr.isLoopbackAddress && addr.hostAddress?.indexOf(':') ?: 0 < 0) {
                    return addr.hostAddress ?: "0.0.0.0"
                }
            }
        }
    } catch (ex: Exception) {
        ex.printStackTrace()
    }
    return "0.0.0.0"
}

@Composable
fun ReceiverScreen(isPipMode: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    var ipAddress by remember { mutableStateOf("0.0.0.0") }
    var currentImage by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var isConnected by remember { mutableStateOf(false) }
    var stretchVideo by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            try {
                var ip = getLocalIpAddress()
                if (ip == "0.0.0.0") {
                    ip = "192.168.43.1" // Fallback Hotspot IP
                }
                ipAddress = ip

                val serverSocket = ServerSocket()
                serverSocket.reuseAddress = true
                serverSocket.bind(InetSocketAddress("0.0.0.0", 8888))
                while (isActive) {
                    val socket = serverSocket.accept()
                    isConnected = true
                    handleConnection(socket) { bmp ->
                        currentImage = bmp.asImageBitmap()
                    }
                    isConnected = false
                    currentImage = null
                }
            } catch (e: Exception) {
                Log.e("ReceiverScreen", "Server Error", e)
            }
        }
    }

    LaunchedEffect(isConnected) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            val activity = context as? android.app.Activity
            if (isConnected) {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .setAutoEnterEnabled(true)
                    .build()
                activity?.setPictureInPictureParams(params)
            } else {
                val params = PictureInPictureParams.Builder()
                    .setAutoEnterEnabled(false)
                    .build()
                activity?.setPictureInPictureParams(params)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (currentImage != null) {
            Image(
                bitmap = currentImage!!,
                contentDescription = "Stream",
                modifier = Modifier.fillMaxSize().clickable { stretchVideo = !stretchVideo },
                contentScale = if (stretchVideo) ContentScale.FillBounds else ContentScale.Fit
            )
        } else {
            Column(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Receiver Mode", color = Color.White, style = MaterialTheme.typography.headlineMedium)
                Spacer(modifier = Modifier.height(16.dp))
                
                if (ipAddress != "0.0.0.0") {
                    Text("Connect to: $ipAddress:8888", color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(16.dp))
                    
                    val qrBmp = generateQrCode("$ipAddress:8888")
                    if (qrBmp != null) {
                        Image(
                            bitmap = qrBmp.asImageBitmap(),
                            contentDescription = "QR Code",
                            modifier = Modifier.size(250.dp).background(Color.White)
                        )
                    }
                    
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(if (isConnected) "Connected!" else "Waiting for sender...", color = if (isConnected) Color.Green else Color.Yellow)
                } else {
                    Text("Getting IP Address...", color = Color.White)
                }
            }
        }
        
        if (!isPipMode && currentImage == null) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.align(Alignment.TopStart).padding(16.dp)
            ) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
        }
    }
}

private suspend fun handleConnection(socket: Socket, onFrame: suspend (android.graphics.Bitmap) -> Unit) {
    withContext(Dispatchers.IO) {
        try {
            val input = java.io.DataInputStream(socket.getInputStream())
            while (isActive) {
                val size = input.readInt()
                if (size <= 0 || size > 10 * 1024 * 1024) break // 10MB sanity check
                val frameData = ByteArray(size)
                input.readFully(frameData)
                
                val bmp = BitmapFactory.decodeByteArray(frameData, 0, size)
                if (bmp != null) {
                    withContext(Dispatchers.Main) {
                        onFrame(bmp)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("ReceiverScreen", "Connection Error", e)
        } finally {
            socket.close()
        }
    }
}
