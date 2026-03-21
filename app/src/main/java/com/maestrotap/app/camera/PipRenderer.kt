package com.maestrotap.app.camera

import android.graphics.SurfaceTexture
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.view.Surface
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class PipRenderer : GLSurfaceView.Renderer, SurfaceTexture.OnFrameAvailableListener {

    lateinit var backCameraSurface: Surface
        private set
    lateinit var frontCameraSurface: Surface
        private set

    private lateinit var backCameraSurfaceTexture: SurfaceTexture
    private lateinit var frontCameraSurfaceTexture: SurfaceTexture

    private var backTextureId: Int = 0
    private var frontTextureId: Int = 0
    private var program: Int = 0
    private var mvpMatrixHandle: Int = 0

    @Volatile
    private var updateSurfaceTexture = false
    private var glSurfaceView: GLSurfaceView? = null

    fun setSurfaceView(view: GLSurfaceView) {
        glSurfaceView = view
    }

    override fun onFrameAvailable(surfaceTexture: SurfaceTexture?) {
        updateSurfaceTexture = true
        glSurfaceView?.requestRender()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        program = PipRendererUtil.createProgram()
        mvpMatrixHandle = GLES20.glGetUniformLocation(program, "uMVPMatrix")

        backTextureId = PipRendererUtil.createExternalOESTexture()
        frontTextureId = PipRendererUtil.createExternalOESTexture()

        backCameraSurfaceTexture = SurfaceTexture(backTextureId).apply { setOnFrameAvailableListener(this@PipRenderer) }
        backCameraSurface = Surface(backCameraSurfaceTexture)

        frontCameraSurfaceTexture = SurfaceTexture(frontTextureId).apply { setOnFrameAvailableListener(this@PipRenderer) }
        frontCameraSurface = Surface(frontCameraSurfaceTexture)

        GLES20.glClearColor(0.0f, 0.0f, 0.2f, 1.0f)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (updateSurfaceTexture) {
            backCameraSurfaceTexture.updateTexImage()
            frontCameraSurfaceTexture.updateTexImage()
            updateSurfaceTexture = false
        }

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(program)

        PipRendererUtil.draw(program, backTextureId, mvpMatrixHandle, isPip = false)
        PipRendererUtil.draw(program, frontTextureId, mvpMatrixHandle, isPip = true)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
    }
}
