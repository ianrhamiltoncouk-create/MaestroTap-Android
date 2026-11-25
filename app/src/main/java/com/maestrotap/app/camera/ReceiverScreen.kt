package com.maestrotap.app.camera

import androidx.compose.ui.res.stringResource
import com.maestrotap.app.R

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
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
    
    // Media Library State
    val prefs = remember { context.getSharedPreferences("projector_prefs", Context.MODE_PRIVATE) }
    val sessionToken = remember { StagecastSecurity.getOrCreateReceiverToken(context) }
    val streamClientActive = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val imageSlots = remember { mutableStateListOf<String?>().apply { 
        repeat(5) { add(prefs.getString("image_slot_$it", null)) } 
    } }
    val videoSlots = remember { mutableStateListOf<String?>().apply { 
        repeat(5) { add(prefs.getString("video_slot_$it", null)) } 
    } }

    // Active Media State
    var activeImageType by remember { mutableStateOf<String?>(null) } // "STREAM", "IMAGE", "VIDEO"
    var activeImageUrl by remember { mutableStateOf<Uri?>(null) }
    var activeVideoUrl by remember { mutableStateOf<Uri?>(null) }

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

    LaunchedEffect(activeImageType, isConnected) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            val activity = context.findActivity()
            try {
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

    // Command Listener
    val command by CameraStateStore.commandFlow.collectAsState()
    
    LaunchedEffect(command) {
        if (command.isEmpty()) return@LaunchedEffect
        Log.d("ReceiverScreen", "Processing command: $command")
        
        val parts = command.split("_")
        if (parts.size < 2) return@LaunchedEffect
        
        val action = parts[0] // START or STOP
        val type = parts[1] // CAMERA, IMAGE, or VIDEO
        val slotId = if (parts.size > 2) {
            // Support formats like START_IMAGE_1::[sender_id]
            parts[2].split("::")[0].toIntOrNull() ?: 0
        } else 0
        
        if (action == "START") {
            when (type) {
                "CAMERA" -> {
                    // Handled by TCP stream listener setting activeImageType = "STREAM"
                }
                "IMAGE" -> {
                    val path = imageSlots.getOrNull(slotId)
                    if (path != null) {
                        activeImageType = "IMAGE"
                        activeImageUrl = Uri.parse(path)
                        activeVideoUrl = null
                    }
                }
                "VIDEO" -> {
                    val path = videoSlots.getOrNull(slotId)
                    if (path != null) {
                        activeImageType = "VIDEO"
                        activeVideoUrl = Uri.parse(path)
                        activeImageUrl = null
                    }
                }
            }
        } else { // STOP
            activeImageType = null
            activeImageUrl = null
            activeVideoUrl = null
            if (type == "CAMERA") currentStreamImage = null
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
                        val msg = StagecastSecurity.sign(sessionToken, StagecastSecurity.discoveryPayload(ipAddress))
                        val data = msg.toByteArray()
                        val packet = DatagramPacket(data, data.size, java.net.InetAddress.getByName("255.255.255.255"), 9998)
                        udpSocket.send(packet)
                        delay(2000)
                    }
                } catch (e: Exception) { Log.e("ReceiverScreen", "UDP Broadcaster error", e) }
            }

            // 2. TCP Command Listener (9999)
            launch {
                try {
                    ServerSocket().use { serverSocket ->
                        serverSocket.reuseAddress = true
                        serverSocket.bind(InetSocketAddress("0.0.0.0", 9999))
                        while (isActive) {
                            val client = serverSocket.accept()
                            scope.launch(Dispatchers.IO) {
                                try {
                                    client.soTimeout = 3_000
                                    val input = client.getInputStream().bufferedReader()
                                    val line = input.readLine()
                                    val command = line?.let { StagecastSecurity.verify(sessionToken, it.trim()) }
                                    if (command != null) {
                                        CameraStateStore.sendCommand(command.substringBefore("::"))
                                    }
                                } catch (e: Exception) { Log.e("ReceiverScreen", "TCP Command Client error", e) }
                                finally { client.close() }
                            }
                        }
                    }
                } catch (e: Exception) { Log.e("ReceiverScreen", "TCP Command Server error", e) }
            }

            // 3. UDP Command Listener (9999)
            launch {
                try {
                    val udpSocket = DatagramSocket(9999)
                    val buffer = ByteArray(1024)
                    while (isActive) {
                        val packet = DatagramPacket(buffer, buffer.size)
                        udpSocket.receive(packet)
                        val envelope = String(packet.data, 0, packet.length).trim()
                        StagecastSecurity.verify(sessionToken, envelope)?.let { command ->
                            CameraStateStore.sendCommand(command.substringBefore("::"))
                        }
                    }
                } catch (e: Exception) { Log.e("ReceiverScreen", "UDP Command Listener error", e) }
            }

            // 4. TCP MJPEG Stream Listener (8888)
            launch {
                try {
                    ServerSocket().use { serverSocket ->
                        serverSocket.reuseAddress = true
                        serverSocket.bind(InetSocketAddress("0.0.0.0", 8888))
                        Log.d("ReceiverScreen", "MJPEG Server listening on 8888")
                        
                        while (isActive) {
                            val socket = serverSocket.accept()
                            if (!streamClientActive.compareAndSet(false, true)) {
                                socket.close()
                                continue
                            }
                            scope.launch(Dispatchers.IO) {
                                try {
                                    socket.soTimeout = 5_000
                                    handleConnection(socket, sessionToken, onAuthenticated = {
                                        isConnected = true
                                        activeImageType = "STREAM"
                                    }) { bmp -> currentStreamImage = bmp.asImageBitmap() }
                                } finally {
                                    // Only clear if this was the last active connection or handle appropriately
                                    // For simplicity in a 1-to-1 projector model:
                                    isConnected = false
                                    if (activeImageType == "STREAM") activeImageType = null
                                    currentStreamImage = null
                                    streamClientActive.set(false)
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.e("ReceiverScreen", "MJPEG Server Error", e)
                }
            }
        }
    }

    var isStandby by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // --- MEDIA RENDERING ---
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
                                        // Render at 2x resolution for better quality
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
                                // Tap zones for previous/next page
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
                    } else if (mimeType?.contains("powerpoint") == true || mimeType?.contains("presentation") == true) {
                        // For actual PPT files, launch an external viewer app
                        val externalOpenedMsg = stringResource(R.string.external_presentation_opened)
                        val noPptAppMsg = stringResource(R.string.no_ppt_app_error)
                        LaunchedEffect(uri) {
                            try {
                                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW)
                                intent.setDataAndType(uri, mimeType)
                                intent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                context.startActivity(intent)
                            } catch (e: Exception) {
                                android.widget.Toast.makeText(context, noPptAppMsg, android.widget.Toast.LENGTH_LONG).show()
                            }
                        }
                        Box(modifier = Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                            Text(externalOpenedMsg, color = Color.White)
                        }
                    } else {
                        // Standard Image Rendering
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
                    // Dashboard / Setup UI
                    ProjectorSetupUI(
                        ipAddress = ipAddress,
                        sessionToken = sessionToken,
                        isConnected = isConnected,
                        imageSlots = imageSlots,
                        videoSlots = videoSlots,
                        onBack = onBack,
                        onEnterStandby = { isStandby = true },
                        onUpdateSlot = { type, idx, uri ->
                            if (type == "IMAGE") {
                                imageSlots[idx] = uri?.toString()
                                prefs.edit().putString("image_slot_$idx", uri?.toString()).apply()
                            } else {
                                videoSlots[idx] = uri?.toString()
                                prefs.edit().putString("video_slot_$idx", uri?.toString()).apply()
                            }
                        }
                    )
                }
            }
        }
        
        // Status Dot (Top Right)
        if (activeImageType != null || isStandby) {
            Box(modifier = Modifier.size(8.dp).align(Alignment.TopEnd).padding(4.dp).background(if (isConnected) Color.Green else Color.Red, RoundedCornerShape(4.dp)))
        }
    }
}

@Composable
fun ProjectorSetupUI(
    ipAddress: String,
    sessionToken: String,
    isConnected: Boolean,
    imageSlots: List<String?>,
    videoSlots: List<String?>,
    onBack: () -> Unit,
    onEnterStandby: () -> Unit,
    onUpdateSlot: (String, Int, Uri?) -> Unit
) {
    val maestroPurple = Color(0xFF9C27B0)
    
    Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
        // Header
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
        
        // Connection Info Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF1F1E24),
            border = androidx.compose.foundation.BorderStroke(1.dp, maestroPurple.copy(alpha = 0.3f))
        ) {
            Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                val qrBmp = remember(ipAddress, sessionToken) {
                    generateQrCode(StagecastSecurity.pairingUri(ipAddress, 8888, sessionToken), 300)
                }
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
                    path = imageSlots[slotIdx],
                    onPick = { uri -> onUpdateSlot("IMAGE", slotIdx, uri) }
                )
            }
            
            item { Spacer(modifier = Modifier.height(12.dp)) }
            item { Text(stringResource(R.string.videos_slots), color = maestroPurple, style = MaterialTheme.typography.labelSmall) }
            items(4) { i ->
                val slotIdx = i + 1
                MediaSlotItem(
                    label = stringResource(R.string.slot_label, slotIdx),
                    path = videoSlots[slotIdx],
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
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {}
            onPick(uri)
        }
    }

    Surface(
        onClick = { 
            if (isVideo) {
                launcher.launch(arrayOf("video/*"))
            } else {
                // Use */* to bypass buggy file pickers that ignore multiple mime types
                launcher.launch(arrayOf("*/*"))
            }
        },        modifier = Modifier.fillMaxWidth(),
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


private suspend fun handleConnection(
    socket: Socket,
    sessionToken: String,
    onAuthenticated: suspend () -> Unit,
    onFrame: suspend (android.graphics.Bitmap) -> Unit
) {
    withContext(Dispatchers.IO) {
        try {
            val input = java.io.DataInputStream(socket.getInputStream())
            val authEnvelope = input.readUTF()
            if (StagecastSecurity.verify(sessionToken, authEnvelope) != StagecastSecurity.streamPayload()) return@withContext
            socket.soTimeout = 10_000
            withContext(Dispatchers.Main) { onAuthenticated() }
            while (isActive) {
                val size = input.readInt()
                if (size <= 0 || size > 4 * 1024 * 1024) break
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
