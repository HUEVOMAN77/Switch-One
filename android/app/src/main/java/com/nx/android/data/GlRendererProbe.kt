package com.nx.android.data

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20

/**
 * Lo que el controlador GLES dice de la GPU (Fase 2): el vendedor, el nombre
 * del modelo (`GL_RENDERER`, p. ej. "Adreno (TM) 642L"), la versión y el
 * tamaño máximo de textura.
 *
 * Es GLES, no Vulkan: el nombre de la GPU es el mismo en los dos, y es lo
 * único que la app puede leer de la GPU sin código nativo (no hay API pública
 * de Java para preguntar por Vulkan). Las extensiones GLES que salen aquí NO
 * son extensiones de Vulkan y no se usan para ninguna decisión de Vulkan: la
 * familia de GPU se saca del nombre ([com.nx.android.domain.GpuFamily]).
 *
 * La sonda crea un contexto EGL en un pbuffer de 1x1, lee cuatro cadenas y lo
 * desmonta todo. Puede fallar (sin EGL, sin contexto): entonces devuelve null
 * y la GPU queda en "no se sabe", nunca inventada. Se llama una sola vez por
 * teléfono (la caché de [DeviceCapabilitiesStore] guarda el resultado), no en
 * cada pantalla: crear un contexto EGL en el hilo principal es barato una vez,
 * pero no hace falta repetirlo.
 */
object GlRendererProbe {

    data class GlInfo(
        val vendor: String,
        val renderer: String,
        val version: String,
        val maxTextureSize: Int,
    )

    fun probe(): GlInfo? = runCatching {
        var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        var context: EGLContext = EGL14.EGL_NO_CONTEXT
        try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display === EGL14.EGL_NO_DISPLAY) return null
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null
            val attribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 0,
                EGL14.EGL_STENCIL_SIZE, 0,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            if (!EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0) ||
                count[0] == 0 || configs[0] == null
            ) return null
            val surfaceAttribs = intArrayOf(
                EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE,
            )
            surface = EGL14.eglCreatePbufferSurface(display, configs[0], surfaceAttribs, 0)
            if (surface === EGL14.EGL_NO_SURFACE) return null
            val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
            if (context === EGL14.EGL_NO_CONTEXT) return null
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return null
            val vendor = GLES20.glGetString(GLES20.GL_VENDOR).orEmpty()
            val renderer = GLES20.glGetString(GLES20.GL_RENDERER).orEmpty()
            val versionString = GLES20.glGetString(GLES20.GL_VERSION).orEmpty()
            if (renderer.isBlank()) return null
            val maxTexture = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTexture, 0)
            GlInfo(vendor, renderer, versionString, maxTexture[0])
        } finally {
            runCatching {
                if (display !== EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(
                        display,
                        EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT,
                    )
                    if (surface !== EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                    if (context !== EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                    EGL14.eglTerminate(display)
                }
            }
        }
    }.getOrNull()
}
