package com.dxnz.wontbescamsunged

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

// GL engine behind the record interposition (design §3). While a session is
// interposed the camera writes into our SurfaceTexture; the "bmc-gl" thread
// converts those pixels and blits them into the original encoder input
// surface with the original timestamp. Rec.709 never reaches here — the hook
// keeps the direct path, and every failure below degrades to it.
object RecordInterpose {

    private const val TAG = "WontBeScamsunged"

    // Task 6 flips this for the identity on-device test build: every pick
    // runs uMode=0 passthrough so transport (ST → shader → encoder) can be
    // measured against a Rec.709 control clip before conversion is enabled.
    const val FORCE_IDENTITY = true

    // uMode for the shader: 0 = identity passthrough, 1 = sRGB encode,
    // 2 = P3 encode. Set per interposed session by the hook (the menu pick);
    // 0 until then, so a forgotten write degrades to passthrough, never to a
    // wrong conversion.
    @Volatile
    var mode: Int = 0

    // Sticky per-process kill switch: once true every hook decision takes the
    // direct path and the engine never comes back up.
    @Volatile
    var disabled: Boolean = false

    // source = the module SurfaceTexture's surface (camera writes here while
    // interposed), output = the original encoder input surface (our EGL
    // window surface renders here).
    data class Session(val source: Surface, val output: Surface)

    // Registers the output the frame loop binds its window surface to. The
    // window surface itself is created on the first frame (design §3a): only
    // by then has the previous session's camera released the encoder queue.
    fun createSession(source: Surface, output: Surface): Session {
        pendingOutput = output
        windowAttempts = 0
        return Session(source, output)
    }

    // Destroy our producer connection to the encoder queue BEFORE the caller
    // delegates any non-interposed session (design §3a): eglMakeCurrent off +
    // eglDestroySurface, synchronously on the GL thread. The context, program
    // and SurfaceTexture survive for the next interposed session (the design
    // requires the same ST across sRGB↔P3); failure paths run fail(), which
    // drops the context too. No-op if GL never came up.
    fun release(session: Session) {
        if (pendingOutput === session.output) pendingOutput = null
        runOnGl { destroyWindowSurfaceOrDisable() }
    }

    // Direct (non-interposed) session: drop the pending output and detach our
    // producer from the previous interposed session's encoder queue (design §3a).
    fun releaseDirect() {
        pendingOutput = null
        runOnGl { destroyWindowSurfaceOrDisable() }
    }

    // The module SurfaceTexture's surface, created once on the GL thread
    // (design §3b): the texture name and the frame callback both belong to
    // that thread. The hook calls setDefaultBufferSize on the result per
    // session before swapping it into the capture session.
    fun createSource(): Surface {
        if (disabled) throw IllegalStateException("gl disabled")
        ensureThread()
        val surface = runOnGl {
            try {
                ensureGl()
                sourceSurface ?: newSurface()
            } catch (t: Throwable) {
                fail("gl frame error: $t")
                null
            }
        }
        return surface ?: throw IllegalStateException("gl not ready")
    }

    // Size our source buffers to the displaced output's configured WxH.
    // SurfaceTexture.setDefaultBufferSize is the real API (Surface has none).
    fun setSourceSize(width: Int, height: Int) {
        // Authoritative WxH: fallback for window-surface sizing when the EGL
        // query on a fresh encoder input surface fails or reports 0x0.
        configuredW = width
        configuredH = height
        val ok = runOnGl {
            val st = surfaceTexture ?: throw IllegalStateException("gl not ready")
            st.setDefaultBufferSize(width, height)
            true
        }
        if (ok != true) throw IllegalStateException("gl not ready")
    }

    // One line per output per session, forever (design probe): if the
    // layered identification keys die on a device, this is the escalation
    // evidence. getType() is hidden API and may not exist on all ROMs.
    fun probeLog(output: Surface, width: Int, height: Int) {
        val type = try {
            Surface::class.java.getMethod("getType").invoke(output)?.toString() ?: "unknown"
        } catch (t: Throwable) {
            "unknown"
        }
        Log.i(TAG, "session output: type=$type size=${width}x${height}")
    }

    @Volatile
    private var handler: Handler? = null
    private var thread: HandlerThread? = null

    @Synchronized
    private fun ensureThread() {   // caller thread
        if (thread != null) return
        val t = object : HandlerThread("bmc-gl") {
            override fun run() {
                try {
                    super.run()
                } catch (e: Throwable) {
                    Log.e(TAG, "gl thread died: $e")
                    disabled = true
                } finally {
                    // A dead GL thread must never leak EGL state (Step 3).
                    teardownEgl()
                }
            }
        }
        t.start()
        handler = Handler(t.looper)
        thread = t
    }

    // Synchronous hop onto the GL thread — the hook's teardown must finish
    // before it delegates. null = no thread running (or not responding).
    private fun <T> runOnGl(block: () -> T): T? {
        val h = handler ?: return null
        var result: T? = null
        val latch = CountDownLatch(1)
        val posted = h.post {
            try {
                result = block()
            } finally {
                latch.countDown()
            }
        }
        // Dead or hung GL thread: stop attempting interposition for good —
        // callers get null (createSource throws, release no-ops) and the
        // hook's next decision takes the direct path.
        if (!posted) {
            disabled = true
            return null
        }
        if (!latch.await(2, TimeUnit.SECONDS)) {
            Log.e(TAG, "gl thread not responding")
            disabled = true
            return null
        }
        return result
    }

    // Display + ES3 context + program + texture. Lazy on the first swap
    // attempt (createSource), not on the first frame: the SurfaceTexture
    // needs a texture name out of this context. The window surface stays
    // deferred (see ensureWindowSurface). Throws on any EGL/GL failure.
    private fun ensureGl() {   // GL thread only
        if (display != EGL14.EGL_NO_DISPLAY && context != EGL14.EGL_NO_CONTEXT) return
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) throw eglFail("eglGetDisplay")
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) throw eglFail("eglInitialize")
        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE,
            EGL14.EGL_OPENGL_ES2_BIT or EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGLExt.EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, numConfigs, 0) ||
            numConfigs[0] < 1
        ) {
            throw eglFail("eglChooseConfig")
        }
        config = configs[0]
        context = EGL14.eglCreateContext(
            display, config, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        if (context == EGL14.EGL_NO_CONTEXT) throw eglFail("eglCreateContext")
        // Context must be current before any GL call; no surface yet (the
        // window surface is deferred to the first frame).
        if (!EGL14.eglMakeCurrent(
                display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, context)
        ) {
            throw eglFail("eglMakeCurrent")
        }
        initProgram()
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        textureName = textures[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureName)
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        Log.i(TAG, "gl ready")
    }

    private fun initProgram() {   // GL thread, context current
        val vertex = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fragment = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        val p = GLES20.glCreateProgram()
        if (p == 0) throw IllegalStateException("glCreateProgram failed")
        GLES20.glAttachShader(p, vertex)
        GLES20.glAttachShader(p, fragment)
        GLES20.glLinkProgram(p)
        val linked = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, linked, 0)
        if (linked[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(p)
            GLES20.glDeleteProgram(p)
            throw IllegalStateException("program link failed: $log")
        }
        GLES20.glDeleteShader(vertex)
        GLES20.glDeleteShader(fragment)
        program = p
        aPosLoc = GLES20.glGetAttribLocation(p, "aPos")
        uTexLoc = GLES20.glGetUniformLocation(p, "uTex")
        uModeLoc = GLES20.glGetUniformLocation(p, "uMode")
        if (aPosLoc < 0 || uTexLoc < 0 || uModeLoc < 0) {
            throw IllegalStateException("shader location missing")
        }
        // One static full-screen quad VBO: ES 3 has no dependable client-side
        // arrays, and it keeps the frame loop allocation-free.
        val quad = ByteBuffer.allocateDirect(4 * 4 * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        quad.put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)).position(0)
        val buffers = IntArray(1)
        GLES20.glGenBuffers(1, buffers, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, 4 * 4 * 4, quad, GLES20.GL_STATIC_DRAW)
        GLES20.glVertexAttribPointer(aPosLoc, 2, GLES20.GL_FLOAT, false, 8, 0)
        GLES20.glEnableVertexAttribArray(aPosLoc)
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        if (shader == 0) throw IllegalStateException("glCreateShader failed")
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw IllegalStateException("shader compile failed: $log")
        }
        return shader
    }

    private fun newSurface(): Surface {   // GL thread
        val st = SurfaceTexture(textureName)
        // ST was created on the GL thread, so this callback runs on its
        // looper — no extra Handler, no cross-thread dispatch.
        st.setOnFrameAvailableListener { drawFrame(it) }
        val surface = Surface(st)
        surfaceTexture = st   // keep the ST alive; the Surface alone may not
        sourceSurface = surface
        return surface
    }

    // onFrameAvailable → eglMakeCurrent → updateTexImage → draw → timestamp
    // → eglSwapBuffers (brief Step 2). Allocation-free once the window
    // surface exists; any throw → fail() (disable + clean release).
    private fun drawFrame(st: SurfaceTexture) {   // GL thread
        if (disabled || context == EGL14.EGL_NO_CONTEXT) return
        try {
            val output = pendingOutput
            if (output != null) ensureWindowSurface(output)
            val target = if (output != null) windowSurface else EGL14.EGL_NO_SURFACE
            if (!EGL14.eglMakeCurrent(display, target, target, context)) {
                throw eglFail("eglMakeCurrent")
            }
            st.updateTexImage()
            val timestamp = st.getTimestamp()
            // Window surface still pending (or given up for this session):
            // consume and drop — the codec drains its own queue through
            // drop-input-frames (design §3a).
            if (target == EGL14.EGL_NO_SURFACE) return
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, viewportW, viewportH)
            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureName)
            GLES20.glUniform1i(uTexLoc, 0)
            GLES20.glUniform1i(uModeLoc, if (FORCE_IDENTITY) 0 else mode)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            // The encoder consumes the SurfaceTexture's timestamp — A/V sync
            // rides on this call (verify on device in Task 6).
            if (!EGLExt.eglPresentationTimeANDROID(display, target, timestamp)) {
                throw IllegalStateException("eglPresentationTimeANDROID failed")
            }
            if (!EGL14.eglSwapBuffers(display, target)) throw eglFail("eglSwapBuffers")
            if (!loggedFirstDraw) {
                loggedFirstDraw = true
                Log.i(TAG, "gl frame: first delivered")
            }
        } catch (t: Throwable) {
            fail("gl frame error: $t")
        }
    }

    // Deferred to the first frame: the previous session's camera may still
    // hold the encoder queue until then, and an EBUSY here is transient —
    // retry on the next frame, bounded per session so a permanent failure
    // cannot spam (design §3a).
    private fun ensureWindowSurface(output: Surface) {   // GL thread
        if (windowSurface != EGL14.EGL_NO_SURFACE) {
            if (boundOutput === output) return
            // Encoder input surface was replaced; rebind.
            EGL14.eglDestroySurface(display, windowSurface)
            windowSurface = EGL14.EGL_NO_SURFACE
            boundOutput = null
            windowAttempts = 0
            loggedFirstDraw = false
        }
        if (windowAttempts >= MAX_WINDOW_ATTEMPTS) {
            // Terminal: an EGL failure must degrade to the direct path, so
            // throw into drawFrame's catch → fail() instead of dropping
            // frames forever with disabled still false.
            throw IllegalStateException(
                "eglCreateWindowSurface gave up after $MAX_WINDOW_ATTEMPTS attempts")
        }
        windowAttempts++
        val cfg = config ?: throw IllegalStateException("egl config missing")
        val surface = EGL14.eglCreateWindowSurface(display, cfg, output, EGL_NONE_LIST, 0)
        if (surface == EGL14.EGL_NO_SURFACE) {
            // Log only first and last attempt: rate-limited by design.
            if (windowAttempts == 1 || windowAttempts == MAX_WINDOW_ATTEMPTS) {
                Log.e(TAG, "gl frame error: eglCreateWindowSurface " +
                    "0x${Integer.toHexString(EGL14.eglGetError())}")
            }
            return
        }
        // Sizing is advisory: a fresh encoder input surface can report 0x0 or
        // fail the query while its BufferQueue has no buffer yet. Capture the
        // EGL error immediately, before any other EGL call; never destroy the
        // created surface on a sizing problem.
        val wBuf = IntArray(1)
        val hBuf = IntArray(1)
        val okW = EGL14.eglQuerySurface(display, surface, EGL14.EGL_WIDTH, wBuf, 0)
        val okH = EGL14.eglQuerySurface(display, surface, EGL14.EGL_HEIGHT, hBuf, 0)
        val err = EGL14.eglGetError()
        val w = wBuf[0]
        val h = hBuf[0]
        if (okW && okH && w > 0 && h > 0) {
            viewportW = w
            viewportH = h
            Log.i(TAG, "gl window: created ${w}x${h}")
        } else {
            Log.w(TAG, "gl window: query failed okW=$okW w=$w okH=$okH h=$h " +
                "err=0x${Integer.toHexString(err)} " +
                "(using configured ${configuredW}x${configuredH})")
            if (configuredW <= 0 || configuredH <= 0) {
                // Nothing to size from → contract (unchanged eglQuerySurface
                // failure); surface not yet bound, error already captured.
                throw IllegalStateException(
                    "eglQuerySurface failed: 0x${Integer.toHexString(err)}")
            }
            viewportW = configuredW
            viewportH = configuredH
        }
        windowSurface = surface
        boundOutput = output
        loggedFirstDraw = false
    }

    // release() path: detach + destroy the window surface — our producer on
    // the encoder queue. A surface we cannot detach is exactly the stuck
    // producer §3a exists to prevent, so disable instead of risking the
    // camera's connect. No-op when nothing was ever created.
    private fun destroyWindowSurfaceOrDisable() {   // GL thread
        if (windowSurface == EGL14.EGL_NO_SURFACE) return
        val detached = EGL14.eglMakeCurrent(
            display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        val destroyed = EGL14.eglDestroySurface(display, windowSurface)
        windowSurface = EGL14.EGL_NO_SURFACE
        boundOutput = null
        windowAttempts = 0
        if (!detached || !destroyed) fail("gl frame error: destroy window surface")
    }

    // Any EGL/GL failure: sticky kill switch + clean release (brief Step 2).
    // GL thread only — teardown needs this thread's context.
    private fun fail(message: String) {
        Log.e(TAG, message)
        disabled = true
        teardownEgl()
    }

    // Idempotent, never throws: window surface → context → display. GL
    // objects die with the context, so no glDelete* needed here.
    private fun teardownEgl() {   // GL thread
        try {
            if (windowSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglMakeCurrent(
                    display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(display, windowSurface)
                windowSurface = EGL14.EGL_NO_SURFACE
            }
            boundOutput = null
            windowAttempts = 0
            if (context != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(display, context)
                context = EGL14.EGL_NO_CONTEXT
            }
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglTerminate(display)
                display = EGL14.EGL_NO_DISPLAY
            }
        } catch (t: Throwable) {
            Log.e(TAG, "gl teardown: $t")
        }
        config = null
        textureName = 0
        program = 0
    }

    private fun eglFail(step: String): IllegalStateException =
        IllegalStateException("$step failed: 0x${Integer.toHexString(EGL14.eglGetError())}")

    // Placeholders calibrated in Task 6 (BT.709 matrix, P3 primaries); the
    // decode stays generic so Rec.2020/HLG only changes constants + uMode.
    // val, not const: trimIndent() is not a compile-time constant.
    private val FRAGMENT_SHADER = """
        #version 300 es
        #extension GL_OES_EGL_image_external_essl3 : require
        precision mediump float;
        uniform samplerExternalOES uTex;
        uniform int uMode;            // 0 = passthrough (identity), 1 = sRGB encode, 2 = P3 encode
        in vec2 vTexCoord;
        out vec4 fragColor;
        const mat3 k709ToRgb = mat3(1.0, 0.0, 0.0,   0.0, 1.0, 0.0,   0.0, 0.0, 1.0); // placeholder: BT.709 luma coeffs as rows, calibrated in Task 6
        vec3 encodeSrgb(vec3 c) { return mix(12.92 * c, 1.055 * pow(c, vec3(1.0/2.4)) - 0.055, step(0.0031308, c)); }
        vec3 encodeP3(vec3 c) { return encodeSrgb(c); } // placeholder: P3 primaries matrix calibrated in Task 6
        void main() {
            vec3 yuv = texture(uTex, vTexCoord).rgb;
            vec3 rgb = clamp(k709ToRgb * yuv, 0.0, 1.0);
            fragColor = vec4(uMode == 0 ? rgb : (uMode == 1 ? encodeSrgb(rgb) : encodeP3(rgb)), 1.0);
        }
    """.trimIndent()

    private val VERTEX_SHADER = """
        #version 300 es
        in vec2 aPos;
        out vec2 vTexCoord;
        void main() {
            // V flipped: camera buffers are top-down, the window surface is
            // bottom-up; identity clip in Task 6 verifies the orientation.
            vTexCoord = vec2(aPos.x * 0.5 + 0.5, 0.5 - aPos.y * 0.5);
            gl_Position = vec4(aPos, 0.0, 1.0);
        }
    """.trimIndent()

    private val EGL_NONE_LIST = intArrayOf(EGL14.EGL_NONE)

    // ~1s of frames: long enough for a transient EBUSY (old producer
    // draining), short enough to stop retrying a permanently busy queue.
    private const val MAX_WINDOW_ATTEMPTS = 60

    @Volatile
    private var pendingOutput: Surface? = null
    @Volatile
    private var windowAttempts = 0
    // Authoritative configured WxH from setSourceSize; 0 until first set.
    @Volatile
    private var configuredW = 0
    @Volatile
    private var configuredH = 0
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var config: EGLConfig? = null
    private var windowSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var boundOutput: Surface? = null
    private var viewportW = 0
    private var viewportH = 0
    // One-shot `gl frame: first delivered` per window surface; reset on rebind.
    private var loggedFirstDraw = false
    private var program = 0
    private var aPosLoc = 0
    private var uTexLoc = 0
    private var uModeLoc = 0
    private var textureName = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var sourceSurface: Surface? = null
}
