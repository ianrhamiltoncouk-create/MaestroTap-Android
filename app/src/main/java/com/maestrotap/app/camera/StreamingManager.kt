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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

class StreamingManager(
    private val context: Context,
    private val client: StreamingClient
) {
    var pipPosition: String = "Bottom Right"
    var pipFrame: Boolean = true
    var jpegQuality: Int = 70 // <-- Default quality changed from 90 to 70
    var manualRotation: Int = 0
    var zoomRatio: Float = 1f

    // --- Reusable Objects to Reduce GC Pressure ---
    private val matrix = Matrix()
    private val reusableStream = ByteArrayOutputStream(32768) // Increased buffer size
    private var rotatedBitmap: Bitmap? = null
    private var canvasBitmap: Bitmap? = null
    private var secondaryScaledBitmap: Bitmap? = null
    private val paint = android.graphics.Paint()
    private val framePaint = android.graphics.Paint().apply {
        color = android.graphics.Color.WHITE
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 10f
    }

    private val TAG = "StreamingManager"
    private var isRecording = false
    private var fadeAlpha = 0f

    @Volatile
    private var latestSecondaryBitmap: Bitmap? = null

    private fun cropBitmap(src: Bitmap, ratio: Float): Bitmap {
        if (ratio <= 1f) return src
        val width = src.width
        val height = src.height
        val newWidth = (width / ratio).toInt()
        val newHeight = (height / ratio).toInt()
        val x = (width - newWidth) / 2
        val y = (height - newHeight) / 2
        val cropped = Bitmap.createBitmap(src, x, y, newWidth, newHeight)
        // Note: we don't recycle src here as it might be used elsewhere or handled by caller
        return cropped
    }

    val secondaryAnalyzer = ImageAnalysis.Analyzer { imageProxy ->
        if (!isRecording) {
            imageProxy.close()
            return@Analyzer
        }
        try {
            var bitmap = imageProxy.toBitmap()
            
            // Apply zoom crop if needed for secondary
            if (zoomRatio > 1f) {
                val cropped = cropBitmap(bitmap, zoomRatio)
                bitmap.recycle()
                bitmap = cropped
            }

            matrix.reset()
            matrix.postRotate((imageProxy.imageInfo.rotationDegrees + manualRotation).toFloat())
            latestSecondaryBitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            bitmap.recycle() // Recycle original/cropped bitmap
        } catch (e: Exception) {
            Log.e(TAG, "Failed to process secondary frame", e)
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
            if (fadeAlpha < 1f) fadeAlpha = (fadeAlpha + 0.02f).coerceAtMost(1f)

            var bitmap = imageProxy.toBitmap()
            
            // APPLY ZOOM CROP
            if (zoomRatio > 1f) {
                val cropped = cropBitmap(bitmap, zoomRatio)
                bitmap.recycle()
                bitmap = cropped
            }

            val totalRotation = (imageProxy.imageInfo.rotationDegrees + manualRotation) % 360
            matrix.reset()
            matrix.postRotate(totalRotation.toFloat())

            val rotatedWidth = if (totalRotation % 180 == 0) bitmap.width else bitmap.height
            val rotatedHeight = if (totalRotation % 180 == 0) bitmap.height else bitmap.width

            matrix.reset()
            matrix.postTranslate(-bitmap.width / 2f, -bitmap.height / 2f)
            matrix.postRotate(totalRotation.toFloat())
            matrix.postTranslate(rotatedWidth / 2f, rotatedHeight / 2f)

            // Reuse rotatedBitmap
            if (rotatedBitmap == null || rotatedBitmap!!.width != rotatedWidth || rotatedBitmap!!.height != rotatedHeight) {
                 rotatedBitmap = Bitmap.createBitmap(rotatedWidth, rotatedHeight, bitmap.config ?: Bitmap.Config.ARGB_8888)
            }
            val rotationCanvas = Canvas(rotatedBitmap!!)
            rotationCanvas.drawBitmap(bitmap, matrix, null)
            bitmap.recycle() // Recycle original bitmap

            // Reuse canvasBitmap
            if (canvasBitmap == null || canvasBitmap!!.width != rotatedWidth || canvasBitmap!!.height != rotatedHeight) {
                canvasBitmap = Bitmap.createBitmap(rotatedWidth, rotatedHeight, rotatedBitmap!!.config ?: Bitmap.Config.ARGB_8888)
            }
            val canvas = Canvas(canvasBitmap!!)
            canvas.drawColor(android.graphics.Color.BLACK)
            
            paint.alpha = (fadeAlpha * 255).toInt()
            canvas.drawBitmap(rotatedBitmap!!, 0f, 0f, paint)
            
            val secondary = latestSecondaryBitmap
            if (secondary != null) {
                val scale = 0.3f
                val scaledWidth = (canvasBitmap!!.width * scale).toInt()
                val scaledHeight = (secondary.height * (scaledWidth.toFloat() / secondary.width)).toInt()
                
                // Reuse secondaryScaledBitmap
                if (secondaryScaledBitmap == null || secondaryScaledBitmap!!.width != scaledWidth || secondaryScaledBitmap!!.height != scaledHeight) {
                    secondaryScaledBitmap = Bitmap.createScaledBitmap(secondary, scaledWidth, scaledHeight, true)
                } else {
                    val scaleCanvas = Canvas(secondaryScaledBitmap!!)
                    scaleCanvas.drawBitmap(secondary, 0f, 0f, null)
                }
                
                val padding = 30f
                val left = when (pipPosition) {
                    "Top Left", "Bottom Left" -> padding
                    else -> canvasBitmap!!.width - scaledWidth - padding
                }
                val top = when (pipPosition) {
                    "Top Left", "Top Right" -> padding
                    else -> canvasBitmap!!.height - scaledHeight - padding
                }
                
                if (pipFrame) {
                    framePaint.alpha = paint.alpha
                    canvas.drawRect(left - 5f, top - 5f, left + scaledWidth + 5f, top + scaledHeight + 5f, framePaint)
                }
                canvas.drawBitmap(secondaryScaledBitmap!!, left, top, paint)
            }

            reusableStream.reset()
            canvasBitmap!!.compress(Bitmap.CompressFormat.JPEG, jpegQuality, reusableStream)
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
            Log.d(TAG, "Already recording")
            return
        }
        Log.d(TAG, "Recording started (MJPEG)")
        fadeAlpha = 0f
        isRecording = true
    }

    fun stopRecording(onComplete: (() -> Unit)? = null) {
        if (!isRecording) {
            client.disconnect()
            onComplete?.invoke()
            return
        }
        
        isRecording = false
        latestSecondaryBitmap = null
        Log.d(TAG, "Recording stopped. Fading out.")

        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Simplified blackout frame
                val blackBitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                blackBitmap.eraseColor(android.graphics.Color.BLACK)
                val out = ByteArrayOutputStream()
                blackBitmap.compress(Bitmap.CompressFormat.JPEG, 10, out)
                val bytes = out.toByteArray()
                val packet = java.nio.ByteBuffer.allocate(4 + bytes.size).putInt(bytes.size).put(bytes).array()
                
                // Send a few black frames to clear the receiver's screen
                repeat(5) {
                    client.sendData(packet)
                    delay(50)
                }
            } catch (e: Exception) { 
                Log.e(TAG, "Failed to send black frame", e) 
            } finally {
                client.disconnect()
                onComplete?.invoke()
            }
        }
    }
}
