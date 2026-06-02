package com.maestrotap.app.camera

import androidx.compose.ui.res.stringResource
import com.maestrotap.app.R

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import android.util.Rational
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import android.widget.VideoView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.*
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.NetworkInterface
import java.util.Collections
import java.net.InetSocketAddress
import java.net.DatagramSocket
import java.net.DatagramPacket

// Extension to get filename from Uri
fun Uri.getFileName(context: Context): String {
    var result: String? = null
    if (scheme == "content") {
        try {
            val cursor = context.contentResolver.query(this, null, null, null, null)
            try {
                if (cursor != null && cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (nameIndex != -1) {
                        result = cursor.getString(nameIndex)
                    }
                }
            } finally {
                cursor?.close()
            }
        } catch (e: Exception) {
            Log.e("ReceiverScreen", "Error getting filename for $this", e)
        }
    }
    if (result == null) {
        result = path
        val cut = result?.lastIndexOf('/') ?: -1
        if (cut != -1) {
            result = result?.substring(cut + 1)
        }
    }
    return result ?: "Unknown"
}

fun Context.findActivity(): android.app.Activity? {
    var context = this
    while (context is android.content.ContextWrapper) {
        if (context is android.app.Activity) return context
        context = context.baseContext
    }
    return null
}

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
    val scope = rememberCoroutineScope()
    
    var ipAddress by remember { mutableStateOf("0.0.0.0") }
    var currentStreamImage by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var isConnected by remember { mutableStateOf(false) }
    var stretchMedia by remember { mutableStateOf(false) }
    
    // Media Library State (Synchronized with CameraStateStore)
    val prefs = remember { context.getSharedPreferences("projector_prefs", Context.MODE_PRIVATE) }
    val imageSlots by CameraStateStore.imageSlotsFlow.collectAsState()
    val videoSlots by CameraStateStore.videoSlotsFlow.collectAsState()

    // Active Media State (Observed from CameraStateStore)
    val activeImageType by CameraStateStore.activeImageTypeFlow.collectAsState()
    val activeImageUrl by CameraStateStore.activeImageUrlFlow.collectAsState()
    val activeVideoUrl by CameraStateStore.activeVideoUrlFlow.collectAsState()

    // Detect if current media is a PowerPoint
    val isPpt = activeImageUrl?.let { uri ->
        val fileName = uri.getFileName(context).lowercase()
        val isExtensionPpt = fileName.endsWith(".ppt") || fileName.endsWith(".pptx") || fileName.endsWith(".ppsx")
        val mime = context.contentResolver.getType(uri)
        isExtensionPpt || mime?.contains("powerpoint") == true || mime?.contains("presentation") == true
    } ?: false

    // Stealth Mode: Invisible PiP window during PowerPoint
    val isStealthPiP = isPpt && isPipMode

    // --- PowerPoint Launch Side Effect ---
    // Consolidated top-level block for robustness
    val currentUrl = activeImageUrl
    if (activeImageType == "IMAGE" && currentUrl != null && isPpt) {
        val noPptAppMsg = stringResource(R.string.no_ppt_app_error)
        LaunchedEffect(currentUrl) {
            try {
                val mimeType = context.contentResolver.getType(currentUrl) ?: "application/vnd.ms-powerpoint"
                val intent = Intent(Intent.ACTION_VIEW)
                intent.setDataAndType(currentUrl, mimeType)
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                
                // Microsoft PowerPoint specific extras to force slideshow
                intent.putExtra("PPT_EDIT_MODE", false)
                intent.putExtra("slideshow", true)
                intent.putExtra("SCREEN_MODE", "FULLSCREEN")
                intent.putExtra("START_AS_SLIDESHOW", true)
                intent.putExtra("com.microsoft.office.powerpoint.EDIT_MODE", false)

                // Try to target PowerPoint directly if possible
                try {
                    val pIntent = Intent(intent)
                    pIntent.setPackage("com.microsoft.office.powerpoint")
                    context.startActivity(pIntent)
                } catch (_: Exception) {
                    context.startActivity(intent)
                }
            } catch (e: Exception) {
                // Final fallback
                try {
                    val fallbackIntent = Intent(Intent.ACTION_VIEW)
                    fallbackIntent.setData(currentUrl)
                    fallbackIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    fallbackIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(fallbackIntent)
                } catch (e2: Exception) {
                    android.widget.Toast.makeText(context, noPptAppMsg, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val view = LocalView.current
    val window = (view.context as Activity).window
    val insetsController = WindowCompat.getInsetsController(window, view)

    SideEffect {
        insetsController.apply {
            hide(WindowInsetsCompat.Type.statusBars())
            hide(WindowInsetsCompat.Type.navigationBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    LaunchedEffect(activeImageType, activeImageUrl, isConnected) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            val activity = context.findActivity()
            try {
                // Re-enable PiP for PowerPoint to keep app 'on top' but invisible
                if (activeImageType != null || isConnected) {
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
            } catch (e: Exception) {
                Log.e("ReceiverScreen", "Error setting PiP params", e)
            }
        }
    }

    // Command Listener: Restore network logic processing in state
    val command by CameraStateStore.commandFlow.collectAsState()
    
    LaunchedEffect(command) {
        if (command.isEmpty()) return@LaunchedEffect
        Log.d("ReceiverScreen", "Processing command: $command")
        
        val parts = command.split("_")
        if (parts.size < 2) return@LaunchedEffect
        
        val action = parts[0] // START, STOP, or STOP_ALL
        if (action == "STOP" && parts.size >= 2 && parts[1] == "ALL") {
            CameraStateStore.activeImageTypeFlow.value = null
            CameraStateStore.activeImageUrlFlow.value = null
            CameraStateStore.activeVideoUrlFlow.value = null
            currentStreamImage = null
            CameraStateStore.clearCommand()
            return@LaunchedEffect
        }

        val type = parts[1] // CAMERA, IMAGE, or VIDEO
        val subParts = if (parts.size > 2) parts[2].split("::") else listOf("0")
        val slotId = subParts[0].toIntOrNull() ?: 0
        
        if (action == "START") {
            when (type) {
                "CAMERA" -> {
                    // TCP stream listener handles activeImageType = "STREAM"
                }
                "IMAGE" -> {
                    val path = imageSlots.getOrNull(slotId)
                    if (path != null) {
                        CameraStateStore.activeImageTypeFlow.value = "IMAGE"
                        CameraStateStore.activeImageUrlFlow.value = Uri.parse(path)
                        CameraStateStore.activeVideoUrlFlow.value = null
                    }
                }
                "VIDEO" -> {
                    val path = videoSlots.getOrNull(slotId)
                    if (path != null) {
                        CameraStateStore.activeImageTypeFlow.value = "VIDEO"
                        CameraStateStore.activeVideoUrlFlow.value = Uri.parse(path)
                        CameraStateStore.activeImageUrlFlow.value = null
                    }
                }
            }
        } else { // STOP
            if (type == "CAMERA" && activeImageType == "STREAM") {
                CameraStateStore.activeImageTypeFlow.value = null
                currentStreamImage = null
            } else if (type == "IMAGE" && activeImageType == "IMAGE") {
                CameraStateStore.activeImageTypeFlow.value = null
            } else if (type == "VIDEO" && activeImageType == "VIDEO") {
                CameraStateStore.activeImageTypeFlow.value = null
            }
        }
        
        // Clear command after processing
        CameraStateStore.clearCommand()
    }

    // Network Services (Broadcaster & Listeners)
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            ipAddress = getLocalIpAddress().let { if (it == "0.0.0.0") "192.168.43.1" else it }

            // 1. UDP Discovery Broadcaster (9998)
            launch {
                try {
                    val udpSocket = DatagramSocket()
                    udpSocket.broadcast = true
                    while (isActive) {
                        val msg = "STAGECAST_RECEIVER_$ipAddress"
                        val data = msg.toByteArray()
                        val packet = DatagramPacket(data, data.size, java.net.InetAddress.getByName("255.255.255.255"), 9998)
                        udpSocket.send(packet)
                        delay(2000)
                    }
                } catch (e: Exception) { Log.e("ReceiverScreen", "UDP Broadcaster error", e) }
            }

            // 2. TCP Command Listener (9999) - RESTORED
            launch {
                try {
                    ServerSocket().use { serverSocket ->
                        serverSocket.reuseAddress = true
                        serverSocket.bind(InetSocketAddress("0.0.0.0", 9999))
                        while (isActive) {
                            val client = serverSocket.accept()
                            scope.launch(Dispatchers.IO) {
                                try {
                                    val input = client.getInputStream().bufferedReader()
                                    val line = input.readLine()
                                    if (line != null) {
                                        Log.d("ReceiverScreen", "Received TCP command: $line")
                                        CameraStateStore.sendCommand(line.trim())
                                    }
                                } catch (e: Exception) { Log.e("ReceiverScreen", "TCP Command Client error", e) }
                                finally { client.close() }
                            }
                        }
                    }
                } catch (e: Exception) { Log.e("ReceiverScreen", "TCP Command Server error", e) }
            }

            // 3. UDP Command Listener (9999) - RESTORED
            launch {
                try {
                    val udpSocket = DatagramSocket(9999)
                    val buffer = ByteArray(1024)
                    while (isActive) {
                        val packet = DatagramPacket(buffer, buffer.size)
                        udpSocket.receive(packet)
                        val msg = String(packet.data, 0, packet.length).trim()
                        Log.d("ReceiverScreen", "Received UDP command: $msg")
                        CameraStateStore.sendCommand(msg)
                    }
                } catch (e: Exception) { Log.e("ReceiverScreen", "UDP Command Listener error", e) }
            }

            // 4. TCP MJPEG Stream Listener (8888)
            launch {
                try {
                    ServerSocket().use { serverSocket ->
                        serverSocket.reuseAddress = true
                        serverSocket.bind(InetSocketAddress("0.0.0.0", 8888))
                        while (isActive) {
                            val socket = serverSocket.accept()
                            scope.launch(Dispatchers.IO) {
                                isConnected = true
                                // When a stream connects, ensure state is set to STREAM
                                CameraStateStore.activeImageTypeFlow.value = "STREAM"
                                Log.d("ReceiverScreen", "MJPEG Stream Connected from ${socket.inetAddress.hostAddress}")
                                
                                try {
                                    handleConnection(socket) { bmp ->
                                        currentStreamImage = bmp.asImageBitmap()
                                    }
                                } finally {
                                    Log.d("ReceiverScreen", "MJPEG Stream Disconnected")
                                    isConnected = false
                                    if (CameraStateStore.activeImageTypeFlow.value == "STREAM") {
                                        CameraStateStore.activeImageTypeFlow.value = null
                                    }
                                    currentStreamImage = null
                                }
                            }
                        }
                    }
                } catch (e: Exception) { Log.e("ReceiverScreen", "MJPEG Server Error", e) }
            }
        }
    }

    var isStandby by remember { mutableStateOf(false) }

    // Stealth PiP uses transparent background, otherwise solid black
    Box(modifier = Modifier.fillMaxSize().background(if (isStealthPiP) Color.Transparent else Color.Black)) {
        // --- MEDIA RENDERING ---
        if (isStealthPiP) {
            // Render nothing in stealth mode
        } else {
            when (activeImageType) {
                "STREAM" -> {
                    currentStreamImage?.let {
                        Image(
                            bitmap = it,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize().clickable { stretchMedia = !stretchMedia },
                            contentScale = if (stretchMedia) ContentScale.FillBounds else ContentScale.Fit
                        )
                    }
                }
                "IMAGE" -> {
                    activeImageUrl?.let { uri ->
                        val mimeType = context.contentResolver.getType(uri)
                        
                        if (mimeType?.contains("pdf") == true) {
                            var pageIndex by remember(uri) { mutableStateOf(0) }
                            val bitmap = remember(uri, pageIndex) {
                                try {
                                    val fd = context.contentResolver.openFileDescriptor(uri, "r")
                                    if (fd != null) {
                                        val renderer = android.graphics.pdf.PdfRenderer(fd)
                                        val totalPages = renderer.pageCount
                                        val actualIndex = pageIndex.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                                        if (totalPages > 0) {
                                            val page = renderer.openPage(actualIndex)
                                            val bmp = android.graphics.Bitmap.createBitmap(page.width * 2, page.height * 2, android.graphics.Bitmap.Config.ARGB_8888)
                                            page.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                            page.close()
                                            renderer.close()
                                            fd.close()
                                            bmp.asImageBitmap() to totalPages
                                        } else {
                                            renderer.close()
                                            fd.close()
                                            null to 0
                                        }
                                    } else null to 0
                                } catch (e: Exception) { Log.e("PdfRenderer", "Error", e); null to 0 }
                            }
                            
                            bitmap?.first?.let { b ->
                                Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                                    Image(
                                        bitmap = b,
                                        contentDescription = null,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Fit
                                    )
                                    Row(modifier = Modifier.fillMaxSize()) {
                                        Box(modifier = Modifier.weight(1f).fillMaxHeight().clickable { 
                                            if (pageIndex > 0) pageIndex-- 
                                        })
                                        Box(modifier = Modifier.weight(1f).fillMaxHeight().clickable { 
                                            if (pageIndex < (bitmap.second - 1)) pageIndex++ 
                                        })
                                    }
                                }
                            }
                        } else {
                            val bitmap = remember(uri) {
                                try {
                                    val inputStream = context.contentResolver.openInputStream(uri)
                                    BitmapFactory.decodeStream(inputStream)?.asImageBitmap()
                                } catch (e: Exception) { null }
                            }
                            bitmap?.let { b ->
                                Image(
                                    bitmap = b,
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxSize().clickable { stretchMedia = !stretchMedia },
                                    contentScale = if (stretchMedia) ContentScale.FillBounds else ContentScale.Fit
                                )
                            }
                        }
                    }
                }
                "VIDEO" -> {
                    activeVideoUrl?.let {
                        AndroidView(
                            factory = { ctx ->
                                VideoView(ctx).apply {
                                    setVideoURI(it)
                                    setOnPreparedListener { mp -> mp.isLooping = true; start() }
                                    setOnErrorListener { _, _, _ -> true }
                                }
                            },
                            update = { view ->
                                if (view.tag != it.toString()) {
                                    view.setVideoURI(it)
                                    view.tag = it.toString()
                                }
                            },
                            modifier = Modifier.fillMaxSize().clickable { stretchMedia = !stretchMedia }
                        )
                    }
                }
                null -> {
                    if (isStandby) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black)
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onDoubleTap = { isStandby = false }
                                    )
                                }
                        )
                    } else {
                        ProjectorSetupUI(
                            ipAddress = ipAddress,
                            isConnected = isConnected,
                            imageSlots = imageSlots,
                            videoSlots = videoSlots,
                            onBack = onBack,
                            onEnterStandby = { isStandby = true },
                            onUpdateSlot = { type, idx, uri ->
                                val currentImages = imageSlots.toMutableList()
                                val currentVideos = videoSlots.toMutableList()
                                if (type == "IMAGE") {
                                    currentImages[idx] = uri?.toString()
                                    CameraStateStore.imageSlotsFlow.value = currentImages
                                    prefs.edit().putString("image_slot_$idx", uri?.toString()).apply()
                                } else {
                                    currentVideos[idx] = uri?.toString()
                                    CameraStateStore.videoSlotsFlow.value = currentVideos
                                    prefs.edit().putString("video_slot_$idx", uri?.toString()).apply()
                                }
                            }
                        )
                    }
                }
            }
        }
        
        if (activeImageType != null || isStandby) {
            Box(modifier = Modifier.size(8.dp).align(Alignment.TopEnd).padding(4.dp).background(if (isConnected) Color.Green else Color.Red, RoundedCornerShape(4.dp)))
        }
    }
}

@Composable
fun ProjectorSetupUI(
    ipAddress: String,
    isConnected: Boolean,
    imageSlots: List<String?>,
    videoSlots: List<String?>,
    onBack: () -> Unit,
    onEnterStandby: () -> Unit,
    onUpdateSlot: (String, Int, Uri?) -> Unit
) {
    val maestroPurple = Color(0xFF9C27B0)
    
    Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back), tint = maestroPurple)
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text(stringResource(R.string.projector_mode), style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.in_app_media_receiver), style = MaterialTheme.typography.labelSmall, color = Color.Gray)
            }
        }
        
        Spacer(modifier = Modifier.height(24.dp))
        
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF1F1E24),
            border = androidx.compose.foundation.BorderStroke(1.dp, maestroPurple.copy(alpha = 0.3f))
        ) {
            Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                val qrBmp = remember(ipAddress) { generateQrCode("$ipAddress:8888", 300) }
                if (qrBmp != null) {
                    Image(
                        bitmap = qrBmp.asImageBitmap(),
                        contentDescription = stringResource(R.string.qr),
                        modifier = Modifier.size(80.dp).clip(RoundedCornerShape(8.dp)).background(Color.White)
                    )
                }
                Spacer(modifier = Modifier.width(16.dp))
                Column {
                    Text(stringResource(R.string.receiver_ip), style = MaterialTheme.typography.labelSmall, color = maestroPurple)
                    Text("$ipAddress:8888", style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.Bold)
                    Text(if (isConnected) stringResource(R.string.connected) else stringResource(R.string.waiting_for_sender), color = if (isConnected) Color.Green else Color.Yellow, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        
        Spacer(modifier = Modifier.height(24.dp))
        Button(
            onClick = onEnterStandby,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color.DarkGray, contentColor = Color.White),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(stringResource(R.string.enter_standby), fontWeight = FontWeight.Bold)
        }
        
        Spacer(modifier = Modifier.height(24.dp))
        Text(stringResource(R.string.media_library_slots), style = MaterialTheme.typography.labelLarge, color = Color.Gray, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(12.dp))
        
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text(stringResource(R.string.images_slots), color = maestroPurple, style = MaterialTheme.typography.labelSmall) }
            items(4) { i ->
                val slotIdx = i + 1
                MediaSlotItem(
                    label = stringResource(R.string.slot_label, slotIdx),
                    path = imageSlots.getOrNull(slotIdx),
                    onPick = { uri -> onUpdateSlot("IMAGE", slotIdx, uri) }
                )
            }
            
            item { Spacer(modifier = Modifier.height(12.dp)) }
            item { Text(stringResource(R.string.videos_slots), color = maestroPurple, style = MaterialTheme.typography.labelSmall) }
            items(4) { i ->
                val slotIdx = i + 1
                MediaSlotItem(
                    label = stringResource(R.string.slot_label, slotIdx),
                    path = videoSlots.getOrNull(slotIdx),
                    onPick = { uri -> onUpdateSlot("VIDEO", slotIdx, uri) },
                    isVideo = true
                )
            }
        }
    }
}

@Composable
fun MediaSlotItem(label: String, path: String?, onPick: (Uri?) -> Unit, isVideo: Boolean = false) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {}
            onPick(uri)
        }
    }

    Surface(
        onClick = { 
            if (isVideo) launcher.launch(arrayOf("video/*"))
            else launcher.launch(arrayOf("*/*"))
        },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF17161D),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.1f))
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (isVideo) Icons.Default.PlayArrow else Icons.Default.Place,
                contentDescription = null,
                tint = if (path != null) Color(0xFF4CAF50) else Color.Gray,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                Text(
                    text = if (path != null) Uri.parse(path).getFileName(context) else stringResource(R.string.empty_slot),
                    color = if (path != null) Color.White else Color.DarkGray,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1
                )
            }
            if (path != null) {
                IconButton(onClick = { onPick(null) }) {
                    Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.clear), tint = Color.Red.copy(alpha = 0.5f), modifier = Modifier.size(18.dp))
                }
            } else {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.add), tint = Color.Gray, modifier = Modifier.size(18.dp))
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
                if (size <= 0 || size > 10 * 1024 * 1024) break
                val frameData = ByteArray(size)
                input.readFully(frameData)
                val bmp = BitmapFactory.decodeByteArray(frameData, 0, size)
                if (bmp != null) {
                    withContext(Dispatchers.Main) { onFrame(bmp) }
                }
            }
        } catch (e: Exception) {
            Log.e("ReceiverScreen", "Connection Error", e)
        } finally {
            try { socket.close() } catch (e: Exception) {}
        }
    }
}
