package com.maestrotap.app.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

class StreamingManager(
    private val context: Context,
    private val client: StreamingClient
) {
    var pipPosition: String = "Bottom Right"
    var pipFrame: Boolean = true
    var jpegQuality: Int = 70
    var manualRotation: Int = 0

    fun sendBlackFrame() {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try {
                // Low res black frame for blackout mode
                val blackBitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(blackBitmap)
                canvas.drawColor(android.graphics.Color.BLACK)
                
                // Add a tiny subtle green dot in the corner as a status indicator
                val paint = android.graphics.Paint()
                paint.color = android.graphics.Color.GREEN
                canvas.drawCircle(10f, 10f, 4f, paint)

                val out = java.io.ByteArrayOutputStream()
                blackBitmap.compress(Bitmap.CompressFormat.JPEG, 10, out)
                val bytes = out.toByteArray()
                val packet = java.nio.ByteBuffer.allocate(4 + bytes.size).putInt(bytes.size).put(bytes).array()
                client.sendData(packet)
            } catch (e: Exception) { Log.e(TAG, "Failed to send idle frame", e) }
        }
    }

    private val TAG = "StreamingManager"
    private var isRecording = false
    private var fadeAlpha = 0f
    private val reusableStream = ByteArrayOutputStream(16384)

    // Store the latest secondary bitmap
    @Volatile
    private var latestSecondaryBitmap: Bitmap? = null

    val secondaryAnalyzer = ImageAnalysis.Analyzer { imageProxy ->
        if (!isRecording) {
            imageProxy.close()
            return@Analyzer
        }
        try {
            val bitmap = imageProxy.toBitmap()
            val matrix = Matrix()
            matrix.postRotate((imageProxy.imageInfo.rotationDegrees + manualRotation).toFloat())
            val rotatedBitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            latestSecondaryBitmap = rotatedBitmap
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decode secondary frame", e)
        } finally {
            imageProxy.close()
        }
    }

    val imageAnalyzer = ImageAnalysis.Analyzer { imageProxy ->
        if (!isRecording) {
            imageProxy.close()
            return@Analyzer
        }
        
        try {
            // Smooth Fade In (0.02f = ~50 frames / 1.5 seconds)
            if (fadeAlpha < 1f) {
                fadeAlpha = (fadeAlpha + 0.02f).coerceAtMost(1f)
            }

            val bitmap = imageProxy.toBitmap()
            val matrix = Matrix()
            matrix.postRotate((imageProxy.imageInfo.rotationDegrees + manualRotation).toFloat())
            val rotatedBitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            
            // Create final canvas for compositing and fade
            val canvasBitmap = Bitmap.createBitmap(rotatedBitmap.width, rotatedBitmap.height, rotatedBitmap.config ?: android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = Canvas(canvasBitmap)
            
            // Draw background (Black) for the fade effect
            canvas.drawColor(android.graphics.Color.BLACK)
            
            val paint = android.graphics.Paint()
            paint.alpha = (fadeAlpha * 255).toInt()
            
            canvas.drawBitmap(rotatedBitmap, 0f, 0f, paint)
            
            // Draw secondary bitmap on top if available
            val secondary = latestSecondaryBitmap
            if (secondary != null) {
                // Draw secondary (30% width)
                val scale = 0.3f
                val scaledWidth = (canvasBitmap.width * scale).toInt()
                val scaledHeight = (secondary.height * (scaledWidth.toFloat() / secondary.width)).toInt()
                val scaledSecondary = Bitmap.createScaledBitmap(secondary, scaledWidth, scaledHeight, true)
                
                val padding = 30f
                val left = when (pipPosition) {
                    "Top Left", "Bottom Left" -> padding
                    "Top Right", "Bottom Right" -> canvasBitmap.width - scaledWidth - padding
                    else -> canvasBitmap.width - scaledWidth - padding
                }
                val top = when (pipPosition) {
                    "Top Left", "Top Right" -> padding
                    "Bottom Left", "Bottom Right" -> canvasBitmap.height - scaledHeight - padding
                    else -> canvasBitmap.height - scaledHeight - padding
                }
                
                if (pipFrame) {
                    val framePaint = android.graphics.Paint()
                    framePaint.color = android.graphics.Color.WHITE
                    framePaint.style = android.graphics.Paint.Style.STROKE
                    framePaint.strokeWidth = 10f
                    framePaint.alpha = paint.alpha
                    canvas.drawRect(
                        left - 5f, top - 5f, 
                        left + scaledWidth + 5f, top + scaledHeight + 5f, 
                        framePaint
                    )
                }
                
                canvas.drawBitmap(scaledSecondary, left, top, paint)
            }

            reusableStream.reset()
            // Boost JPEG quality to 90%
            canvasBitmap.compress(Bitmap.CompressFormat.JPEG, 90, reusableStream)
            val bytes = reusableStream.toByteArray()
            
            val packet = java.nio.ByteBuffer.allocate(4 + bytes.size)
                .putInt(bytes.size)
                .put(bytes)
                .array()
            
            client.sendData(packet)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to encode frame", e)
        } finally {
            imageProxy.close()
        }
    }

    fun startRecording() {
        if (isRecording) {
            Log.d(TAG, "Already recording, ignoring start command to prevent fade reset")
            return
        }
        Log.d(TAG, "Recording started (MJPEG)")
        fadeAlpha = 0f // Reset fade for new routine
        isRecording = true
    }

    fun stopRecording(onComplete: (() -> Unit)? = null) {
        isRecording = false
        latestSecondaryBitmap = null
        Log.d(TAG, "Recording stopped. Sending slow black frames.")

        // Fast Fade Out Logic to free TCP port for next camera
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            var shouldDisconnect = true
            try {
                val blackBitmap = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(blackBitmap)
                val out = java.io.ByteArrayOutputStream()

                // Send 5 frames of darkening image to simulate a fast fade out (250ms total)
                for (i in 5 downTo 0) {
                    if (isRecording) {
                        Log.d(TAG, "Recording restarted during fade out, aborting stop sequence")
                        shouldDisconnect = false
                        return@launch
                    }
                    canvas.drawColor(android.graphics.Color.argb((i * 50).coerceAtMost(255), 0, 0, 0))
                    out.reset()
                    blackBitmap.compress(Bitmap.CompressFormat.JPEG, 10, out)
                    val bytes = out.toByteArray()
                    val packet = java.nio.ByteBuffer.allocate(4 + bytes.size).putInt(bytes.size).put(bytes).array()
                    client.sendData(packet)
                    kotlinx.coroutines.delay(50)
                }
            } catch (e: Exception) { Log.e(TAG, "Failed to send black frame", e) }
            finally {
                if (shouldDisconnect) {
                    client.disconnect() // MUST disconnect so next camera can use receiver
                    onComplete?.invoke()
                }
            }
        }
    }}
