package xime.studio;

import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Moves decoded video frames into an encoder's input surface with OpenGL ES: the decoder draws into a SurfaceTexture,
 * and each output frame draws that texture rotated upright and letterboxed. Used from one thread.
 */
final class FrameRenderer implements AutoCloseable {
    private static final String VERTEX = "attribute vec2 aPos;\n"
            + "attribute vec2 aUv;\n"
            + "uniform mat4 uTex;\n"
            + "varying vec2 vUv;\n"
            + "void main() { gl_Position = vec4(aPos, 0.0, 1.0); vUv = (uTex * vec4(aUv, 0.0, 1.0)).xy; }\n";
    private static final String FRAGMENT = "#extension GL_OES_EGL_image_external : require\n"
            + "precision mediump float;\n"
            + "varying vec2 vUv;\n"
            + "uniform samplerExternalOES uFrame;\n"
            + "void main() { gl_FragColor = texture2D(uFrame, vUv); }\n";

    private final int width;
    private final int height;
    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;
    private final int program;
    private final int texture;
    private final float[] texMatrix = new float[16];
    private final FloatBuffer positions = floats(8);
    private final FloatBuffer uvs = floats(8);

    private final HandlerThread callbacks = new HandlerThread("xime-frames");
    private final Semaphore frameArrived = new Semaphore(0);
    private SurfaceTexture surfaceTexture;
    private Surface decoderSurface;

    FrameRenderer(Surface encoderInput, int width, int height) {
        this.width = width;
        this.height = height;
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] version = new int[2];
        check(EGL14.eglInitialize(display, version, 0, version, 1), "eglInitialize");
        int[] attributes = {
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                0x3142 /* EGL_RECORDABLE_ANDROID */, 1,
                EGL14.EGL_NONE};
        EGLConfig[] configs = new EGLConfig[1];
        int[] count = new int[1];
        check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0, "eglChooseConfig");
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        eglSurface = EGL14.eglCreateWindowSurface(display, configs[0], encoderInput, new int[]{EGL14.EGL_NONE}, 0);
        check(EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context), "eglMakeCurrent");

        program = link(VERTEX, FRAGMENT);
        int[] ids = new int[1];
        GLES20.glGenTextures(1, ids, 0);
        texture = ids[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        callbacks.start();
    }

    /** A fresh surface for the next decoder to draw into. The previous one is released. */
    Surface newDecoderSurface() {
        releaseDecoderSurface();
        frameArrived.drainPermits();
        surfaceTexture = new SurfaceTexture(texture);
        surfaceTexture.setOnFrameAvailableListener(st -> frameArrived.release(), new Handler(callbacks.getLooper()));
        decoderSurface = new Surface(surfaceTexture);
        return decoderSurface;
    }

    /** Waits for the frame the decoder just released to the surface and latches it. */
    void latchFrame() {
        try {
            if (!frameArrived.tryAcquire(2500, TimeUnit.MILLISECONDS)) {
                throw new IllegalStateException("The video decoder stopped delivering frames");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
        surfaceTexture.updateTexImage();
        surfaceTexture.getTransformMatrix(texMatrix);
    }

    /**
     * Sends one output frame to the encoder. {@code videoWidth} and {@code videoHeight} are the stored frame size and
     * {@code rotation} the clockwise turn that makes it upright. With {@code hasFrame} false the frame is black.
     */
    void draw(boolean hasFrame, int videoWidth, int videoHeight, int rotation, long presentationUs) {
        GLES20.glViewport(0, 0, width, height);
        GLES20.glClearColor(0f, 0f, 0f, 1f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        if (hasFrame && videoWidth > 0 && videoHeight > 0) {
            boolean sideways = rotation == 90 || rotation == 270;
            float shownW = sideways ? videoHeight : videoWidth;
            float shownH = sideways ? videoWidth : videoHeight;
            float scale = Math.min(width / shownW, height / shownH);
            float x = shownW * scale / width;
            float y = shownH * scale / height;
            // Corners in triangle-strip order: bottom-left, bottom-right, top-left, top-right.
            positions.position(0);
            positions.put(new float[]{-x, -y, x, -y, -x, y, x, y}).position(0);
            float[] uv;
            switch (rotation) {
                case 90:
                    uv = new float[]{1, 0, 1, 1, 0, 0, 0, 1};
                    break;
                case 180:
                    uv = new float[]{1, 1, 0, 1, 1, 0, 0, 0};
                    break;
                case 270:
                    uv = new float[]{0, 1, 0, 0, 1, 1, 1, 0};
                    break;
                default:
                    uv = new float[]{0, 0, 1, 0, 0, 1, 1, 1};
            }
            uvs.position(0);
            uvs.put(uv).position(0);

            GLES20.glUseProgram(program);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture);
            int aPos = GLES20.glGetAttribLocation(program, "aPos");
            int aUv = GLES20.glGetAttribLocation(program, "aUv");
            GLES20.glEnableVertexAttribArray(aPos);
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, positions);
            GLES20.glEnableVertexAttribArray(aUv);
            GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 0, uvs);
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uTex"), 1, false, texMatrix, 0);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        }
        EGLExt.eglPresentationTimeANDROID(display, eglSurface, presentationUs * 1000);
        check(EGL14.eglSwapBuffers(display, eglSurface), "eglSwapBuffers");
    }

    private void releaseDecoderSurface() {
        if (decoderSurface != null) {
            decoderSurface.release();
            decoderSurface = null;
        }
        if (surfaceTexture != null) {
            surfaceTexture.release();
            surfaceTexture = null;
        }
    }

    @Override
    public void close() {
        releaseDecoderSurface();
        callbacks.quitSafely();
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, eglSurface);
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
            EGL14.eglReleaseThread();
            display = EGL14.EGL_NO_DISPLAY;
        }
    }

    private static FloatBuffer floats(int count) {
        return ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new IllegalStateException(what + " failed: 0x" + Integer.toHexString(EGL14.eglGetError()));
    }

    private static int link(String vertex, String fragment) {
        int program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, compile(GLES20.GL_VERTEX_SHADER, vertex));
        GLES20.glAttachShader(program, compile(GLES20.GL_FRAGMENT_SHADER, fragment));
        GLES20.glLinkProgram(program);
        int[] status = new int[1];
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0);
        if (status[0] == 0) throw new IllegalStateException("Shader link: " + GLES20.glGetProgramInfoLog(program));
        return program;
    }

    private static int compile(int type, String source) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        int[] status = new int[1];
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0);
        if (status[0] == 0) throw new IllegalStateException("Shader compile: " + GLES20.glGetShaderInfoLog(shader));
        return shader;
    }
}
