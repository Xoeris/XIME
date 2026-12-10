package xime.studio;

import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.opengl.Matrix;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Composites decoded video frames and pictures into an encoder's input surface with OpenGL ES. Each decoder draws into
 * its own {@link VideoTexture}; an output frame is {@link #begin}, any number of draws from back to front, then
 * {@link #end}. Used from one thread.
 */
final class FrameRenderer implements AutoCloseable {
    private static final String VERTEX = "attribute vec2 aPos;\n"
            + "attribute vec2 aUv;\n"
            + "uniform mat4 uTex;\n"
            + "varying vec2 vUv;\n"
            + "void main() { gl_Position = vec4(aPos, 0.0, 1.0); vUv = (uTex * vec4(aUv, 0.0, 1.0)).xy; }\n";
    private static final String VIDEO_FRAGMENT = "#extension GL_OES_EGL_image_external : require\n"
            + "precision mediump float;\n"
            + "varying vec2 vUv;\n"
            + "uniform samplerExternalOES uFrame;\n"
            + "uniform float uAlpha;\n"
            + "void main() { gl_FragColor = vec4(texture2D(uFrame, vUv).rgb, 1.0) * uAlpha; }\n";
    // Android bitmaps are premultiplied, so opacity scales all four channels.
    private static final String PICTURE_FRAGMENT = "precision mediump float;\n"
            + "varying vec2 vUv;\n"
            + "uniform sampler2D uFrame;\n"
            + "uniform float uAlpha;\n"
            + "void main() { gl_FragColor = texture2D(uFrame, vUv) * uAlpha; }\n";

    private final int width;
    private final int height;
    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;
    private final int videoProgram;
    private final int pictureProgram;
    private final FloatBuffer positions = floats(8);
    private final FloatBuffer uvs = floats(8);
    private final float[] identity = new float[16];
    private final Map<Bitmap, Integer> pictures = new IdentityHashMap<>();
    private final List<VideoTexture> videos = new ArrayList<>();
    private final HandlerThread callbacks = new HandlerThread("xime-frames");

    /** Where one decoder draws. */
    final class VideoTexture implements AutoCloseable {
        private final int texture;
        private final float[] matrix = new float[16];
        private final Semaphore frameArrived = new Semaphore(0);
        private final SurfaceTexture surfaceTexture;
        final Surface surface;
        private boolean closed;

        private VideoTexture() {
            texture = newTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES);
            surfaceTexture = new SurfaceTexture(texture);
            surfaceTexture.setOnFrameAvailableListener(st -> frameArrived.release(), new Handler(callbacks.getLooper()));
            surface = new Surface(surfaceTexture);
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
            surfaceTexture.getTransformMatrix(matrix);
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            videos.remove(this);
            surface.release();
            surfaceTexture.release();
            GLES20.glDeleteTextures(1, new int[]{texture}, 0);
        }
    }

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

        videoProgram = link(VERTEX, VIDEO_FRAGMENT);
        pictureProgram = link(VERTEX, PICTURE_FRAGMENT);
        Matrix.setIdentityM(identity, 0);
        callbacks.start();
    }

    VideoTexture newVideoTexture() {
        VideoTexture video = new VideoTexture();
        videos.add(video);
        return video;
    }

    /** Starts a black output frame. */
    void begin() {
        GLES20.glViewport(0, 0, width, height);
        GLES20.glClearColor(0f, 0f, 0f, 1f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
    }

    /**
     * Draws the latched frame of a video. {@code videoWidth} and {@code videoHeight} are the stored frame size and
     * {@code rotation} the clockwise turn that makes it upright.
     */
    void drawVideo(VideoTexture video, int videoWidth, int videoHeight, int rotation, Transform transform) {
        boolean sideways = rotation == 90 || rotation == 270;
        float[] size = Placement.size(Placement.Sizing.FIT, sideways ? videoHeight : videoWidth,
                sideways ? videoWidth : videoHeight, width, height, transform.scale);
        // Texture coordinates for the corners: bottom-left, bottom-right, top-left, top-right.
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
        quad(videoProgram, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, video.texture, video.matrix, size, uv, transform);
    }

    void drawPicture(Bitmap bitmap, Placement.Sizing sizing, Transform transform) {
        Integer texture = pictures.get(bitmap);
        if (texture == null) {
            texture = newTexture(GLES20.GL_TEXTURE_2D);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0);
            pictures.put(bitmap, texture);
        }
        float[] size = Placement.size(sizing, bitmap.getWidth(), bitmap.getHeight(), width, height, transform.scale);
        // A bitmap's first row is its top, so v runs the other way from video.
        quad(pictureProgram, GLES20.GL_TEXTURE_2D, texture, identity, size, new float[]{0, 1, 1, 1, 0, 0, 1, 0},
                transform);
    }

    private void quad(int program, int target, int texture, float[] matrix, float[] size, float[] uv,
                      Transform transform) {
        float centerX = width * (0.5f + transform.x);
        float centerY = height * (0.5f + transform.y);
        double angle = Math.toRadians(transform.rotation);
        float cos = (float) Math.cos(angle);
        float sin = (float) Math.sin(angle);
        float w = size[0] / 2f;
        float h = size[1] / 2f;
        // Corners in screen pixels (y down), in the same order as the texture coordinates.
        float[] corners = {-w, h, w, h, -w, -h, w, -h};
        float[] vertices = new float[8];
        for (int i = 0; i < 8; i += 2) {
            float x = centerX + corners[i] * cos - corners[i + 1] * sin;
            float y = centerY + corners[i] * sin + corners[i + 1] * cos;
            vertices[i] = x / width * 2f - 1f;
            vertices[i + 1] = 1f - y / height * 2f;
        }
        positions.position(0);
        positions.put(vertices).position(0);
        uvs.position(0);
        uvs.put(uv).position(0);

        GLES20.glUseProgram(program);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(target, texture);
        int aPos = GLES20.glGetAttribLocation(program, "aPos");
        int aUv = GLES20.glGetAttribLocation(program, "aUv");
        GLES20.glEnableVertexAttribArray(aPos);
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, positions);
        GLES20.glEnableVertexAttribArray(aUv);
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 0, uvs);
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uTex"), 1, false, matrix, 0);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uAlpha"), transform.opacity);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }

    /** Sends the frame to the encoder. */
    void end(long presentationUs) {
        EGLExt.eglPresentationTimeANDROID(display, eglSurface, presentationUs * 1000);
        check(EGL14.eglSwapBuffers(display, eglSurface), "eglSwapBuffers");
    }

    @Override
    public void close() {
        while (!videos.isEmpty()) videos.get(0).close();
        callbacks.quitSafely();
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, eglSurface);
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
            EGL14.eglReleaseThread();
            display = EGL14.EGL_NO_DISPLAY;
        }
    }

    private static int newTexture(int target) {
        int[] ids = new int[1];
        GLES20.glGenTextures(1, ids, 0);
        GLES20.glBindTexture(target, ids[0]);
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        return ids[0];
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
