package com.maestrotap.app.camera

import android.opengl.GLSurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

@Composable
fun OpenGLView(
    renderer: PipRenderer,
    modifier: Modifier = Modifier
) {
    AndroidView(
        factory = { context ->
            GLSurfaceView(context).apply {
                setEGLContextClientVersion(2)
                setRenderer(renderer)
                renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY // Save power
                renderer.setSurfaceView(this) // Pass view to renderer
            }
        },
        modifier = modifier
    )
}
