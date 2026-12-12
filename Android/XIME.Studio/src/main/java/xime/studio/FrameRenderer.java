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

import hlib.imaging.Editing;
import hlib.imaging.Transition;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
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
    /** The video's own vertex shader: uCrop is the share cut from the left, top, right and bottom. */
    private static final String VIDEO_VERTEX = "attribute vec2 aPos;\n"
            + "attribute vec2 aUv;\n"
            + "uniform mat4 uTex;\n"
            + "uniform vec4 uCrop;\n"
            + "varying vec2 vUv;\n"
            + "varying vec2 vRaw;\n"
            + "void main() {\n"
            + "  gl_Position = vec4(aPos, 0.0, 1.0);\n"
            + "  vRaw = aUv;\n"
            + "  vec2 c = vec2(mix(uCrop.x, 1.0 - uCrop.z, aUv.x), mix(uCrop.w, 1.0 - uCrop.y, aUv.y));\n"
            + "  vUv = (uTex * vec4(c, 0.0, 1.0)).xy;\n"
            + "}\n";
    /**
     * Enlarged video is resampled with HLIB's sharp filter (uTexel is zero otherwise); HLIB's look shader then adds
     * mask, sharpen, denoise, motion blur and the colour matrix, the same code the preview runs.
     */
    private static String videoFragment() {
        return "#extension GL_OES_EGL_image_external : require\n"
                + "precision highp float;\n"
                + "varying vec2 vUv;\n"
                + "varying vec2 vRaw;\n"
                + "uniform samplerExternalOES uFrame;\n"
                + "uniform mat4 uTex;\n"
                + "uniform vec4 uCrop;\n"
                + "uniform float uAlpha;\n"
                + "uniform vec2 uTexel;\n"
                + "uniform vec2 uTap;\n"
                + "uniform vec4 uLook0;\n"
                + "uniform vec4 uLook1;\n"
                + "uniform vec4 uLook2;\n"
                + "uniform vec4 uG0;\n"
                + "uniform vec4 uG1;\n"
                + "uniform vec4 uG2;\n"
                + "uniform float uGraded;\n"
                + "uniform float uLooked;\n"
                + "vec4 sourceAt(vec2 uv) { return texture2D(uFrame, uv); }\n"
                + Editing.scaleGlsl()
                + "vec2 toSource(vec2 d) {\n"
                + "  vec2 c = vec2(mix(uCrop.x, 1.0 - uCrop.z, d.x), mix(uCrop.w, 1.0 - uCrop.y, d.y));\n"
                + "  return (uTex * vec4(c, 0.0, 1.0)).xy;\n"
                + "}\n"
                + "vec4 frameAt(vec2 d) { return uTexel.x > 0.0 ? sharpAt(toSource(d), uTexel) : sourceAt(toSource(d)); }\n"
                + Editing.lookGlsl()
                + "void main() {\n"
                + "  vec4 c;\n"
                + "  if (uLooked > 0.5) c = lookApply(vRaw);\n"
                + "  else {\n"
                + "    c = uTexel.x > 0.0 ? sharpAt(vUv, uTexel) : sourceAt(vUv);\n"
                + "    c = vec4(c.rgb, 1.0);\n"
                + "  }\n"
                + "  gl_FragColor = vec4(c.rgb, 1.0) * (uAlpha * c.a);\n"
                + "}\n";
    }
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

    /** A decoded frame kept upright in a texture, with a small copy for the motion search. */
    static final class Still {
        private int texture;
        private int frameBuffer;
        private int smallTexture;
        private int smallFrameBuffer;
        private int width;
        private int height;
        int matchWidth;
        int matchHeight;
        /** RGB_565, top row first. */
        ByteBuffer pixels;
        private ByteBuffer rgba;
    }

    private final List<Still> stills = new ArrayList<>();

    /** A canvas-sized picture drawn off screen, for transitions. */
    static final class Target {
        private int texture;
        private int frameBuffer;
    }

    private final List<Target> targets = new ArrayList<>();
    private int transitionProgram;
    private Target empty;

    Target newCanvas() {
        Target t = new Target();
        t.texture = newTarget(width, height);
        t.frameBuffer = newFrameBuffer(t.texture);
        targets.add(t);
        into(t);
        screen();
        return t;
    }

    /** Draws go into {@code target}, cleared to transparent, until {@link #screen}. */
    void into(Target target) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target.frameBuffer);
        GLES20.glViewport(0, 0, width, height);
        GLES20.glClearColor(0f, 0f, 0f, 0f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
    }

    void screen() {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        GLES20.glViewport(0, 0, width, height);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
    }

    /** Draws a transition over the frame. A null side is empty. Call {@link #prepareTransitions} first. */
    void drawTransition(Target from, Target to, Effects.Phase phase) {
        float[] values = new float[Transition.UNIFORMS];
        Transition.uniforms(phase.effect, phase.progress, width, height, values);
        int p = transitionProgram;
        positions.position(0);
        positions.put(new float[]{-1, -1, 1, -1, -1, 1, 1, 1}).position(0);
        uvs.position(0);
        uvs.put(new float[]{0, 0, 1, 0, 0, 1, 1, 1}).position(0);
        use(p, GLES20.GL_TEXTURE_2D, (from == null ? empty : from).texture, identity, positions, uvs, 1f);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, (to == null ? empty : to).texture);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uFrom"), 0);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uTo"), 1);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(p, "uSize"), width, height);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(p, "uEffect"), values[0]);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(p, "uProgress"), values[1]);
        GLES20.glUniform4f(GLES20.glGetUniformLocation(p, "uHole"), values[2], values[3], values[4], values[5]);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(p, "uTime"), values[6]);
        GLES20.glUniform3f(GLES20.glGetUniformLocation(p, "uTint"), values[7], values[8], values[9]);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }

    void prepareTransitions() {
        if (transitionProgram != 0) return;
        // HLIB's shader takes its coordinates as vUv, which VERTEX provides.
        transitionProgram = link(VERTEX, Transition.glsl());
        empty = newCanvas();
    }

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

        videoProgram = link(VIDEO_VERTEX, videoFragment());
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
        float[] cut = transform.crop == null ? new float[]{0, 0, 0, 0} : transform.crop;
        float keptW = Math.max(0.05f, 1f - cut[0] - cut[2]);
        float keptH = Math.max(0.05f, 1f - cut[1] - cut[3]);
        float[] size = Placement.size(Placement.Sizing.FIT, (sideways ? videoHeight : videoWidth) * keptW,
                (sideways ? videoWidth : videoHeight) * keptH, width, height, transform.scale);
        // Sharpen only when the picture is drawn larger than the video is.
        boolean enlarged = Math.max(size[0], size[1]) > Math.max(videoWidth, videoHeight) * 1.02f;
        int texel = GLES20.glGetUniformLocation(videoProgram, "uTexel");
        GLES20.glUseProgram(videoProgram);
        if (enlarged) GLES20.glUniform2f(texel, 1f / videoWidth, 1f / videoHeight);
        GLES20.glUniform4f(GLES20.glGetUniformLocation(videoProgram, "uCrop"), cut[0], cut[1], cut[2], cut[3]);
        float[] g = transform.grade;
        float[] look = transform.look;
        GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "uGraded"), g == null ? 0f : 1f);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "uLooked"), g != null || look != null ? 1f : 0f);
        if (g != null) {
            GLES20.glUniform4f(GLES20.glGetUniformLocation(videoProgram, "uG0"), g[0], g[1], g[2], g[4]);
            GLES20.glUniform4f(GLES20.glGetUniformLocation(videoProgram, "uG1"), g[5], g[6], g[7], g[9]);
            GLES20.glUniform4f(GLES20.glGetUniformLocation(videoProgram, "uG2"), g[10], g[11], g[12], g[14]);
        }
        float[] l = look == null ? new float[Editing.LOOK] : look;
        GLES20.glUniform4f(GLES20.glGetUniformLocation(videoProgram, "uLook0"), l[0], l[1], l[2], l[3]);
        GLES20.glUniform4f(GLES20.glGetUniformLocation(videoProgram, "uLook1"), l[4], l[5], l[6], l[7]);
        GLES20.glUniform4f(GLES20.glGetUniformLocation(videoProgram, "uLook2"), l[8], l[9], size[0] / size[1], 0f);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(videoProgram, "uTap"), 1f / size[0], 1f / size[1]);
        quad(videoProgram, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, video.texture, video.matrix, size, upright(rotation),
                transform);
        GLES20.glUseProgram(videoProgram);
        GLES20.glUniform2f(texel, 0f, 0f);
        GLES20.glUniform4f(GLES20.glGetUniformLocation(videoProgram, "uCrop"), 0f, 0f, 0f, 0f);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "uGraded"), 0f);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "uLooked"), 0f);
    }

    /** Texture coordinates for the corners (bottom-left, bottom-right, top-left, top-right) of an upright frame. */
    private static float[] upright(int rotation) {
        switch (rotation) {
            case 90:
                return new float[]{1, 0, 1, 1, 0, 0, 0, 1};
            case 180:
                return new float[]{1, 1, 0, 1, 1, 0, 0, 0};
            case 270:
                return new float[]{0, 1, 0, 0, 1, 1, 1, 0};
            default:
                return new float[]{0, 0, 1, 0, 0, 1, 1, 1};
        }
    }

    /**
     * Keeps the latched frame for interpolation, reusing {@code into} when given. Call outside
     * {@link #begin}/{@link #end}.
     */
    Still capture(VideoTexture video, int videoWidth, int videoHeight, int rotation, Still into) {
        boolean sideways = rotation == 90 || rotation == 270;
        int w = sideways ? videoHeight : videoWidth;
        int h = sideways ? videoWidth : videoHeight;
        float full = Math.min(1f, Math.max(1920f, Math.max(width, height)) / Math.max(w, h));
        float small = Math.min(1f, MotionField.MAX_SIDE / (float) Math.max(w, h));
        Still still = into;
        if (still == null) {
            still = new Still();
            still.width = Math.max(2, Math.round(w * full));
            still.height = Math.max(2, Math.round(h * full));
            still.matchWidth = Math.max(32, Math.round(w * small));
            still.matchHeight = Math.max(32, Math.round(h * small));
            still.texture = newTarget(still.width, still.height);
            still.frameBuffer = newFrameBuffer(still.texture);
            still.smallTexture = newTarget(still.matchWidth, still.matchHeight);
            still.smallFrameBuffer = newFrameBuffer(still.smallTexture);
            still.pixels = ByteBuffer.allocateDirect(still.matchWidth * still.matchHeight * 2)
                    .order(ByteOrder.nativeOrder());
            still.rgba = ByteBuffer.allocateDirect(still.matchWidth * still.matchHeight * 4)
                    .order(ByteOrder.nativeOrder());
            stills.add(still);
        }
        GLES20.glDisable(GLES20.GL_BLEND);
        float[] whole = {-1, -1, 1, -1, -1, 1, 1, 1};
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, still.frameBuffer);
        GLES20.glViewport(0, 0, still.width, still.height);
        strip(videoProgram, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, video.texture, video.matrix, whole, upright(rotation), 1f);

        // Drawn upside down, so that reading it back gives the top row first.
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, still.smallFrameBuffer);
        GLES20.glViewport(0, 0, still.matchWidth, still.matchHeight);
        strip(pictureProgram, GLES20.GL_TEXTURE_2D, still.texture, identity, whole,
                new float[]{0, 1, 1, 1, 0, 0, 1, 0}, 1f);
        still.rgba.position(0);
        GLES20.glReadPixels(0, 0, still.matchWidth, still.matchHeight, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE,
                still.rgba);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);

        int count = still.matchWidth * still.matchHeight;
        byte[] source = new byte[count * 4];
        still.rgba.position(0);
        still.rgba.get(source);
        short[] packed = new short[count];
        for (int i = 0; i < count; i++) {
            int r = source[i * 4] & 0xff;
            int g = source[i * 4 + 1] & 0xff;
            int b = source[i * 4 + 2] & 0xff;
            packed[i] = (short) ((r >> 3) << 11 | (g >> 2) << 5 | b >> 3);
        }
        still.pixels.position(0);
        still.pixels.asShortBuffer().put(packed);
        return still;
    }

    void drawStill(Still still, Transform transform) {
        float[] size = Placement.size(Placement.Sizing.FIT, still.width, still.height, width, height, transform.scale);
        quad(pictureProgram, GLES20.GL_TEXTURE_2D, still.texture, identity, size, new float[]{0, 0, 1, 0, 0, 1, 1, 1},
                transform);
    }

    /** The in-between picture: the earlier frame warped forward, with the later one warped back fading in over it. */
    void drawBetween(Still earlier, Still later, float[] earlierMesh, float[] laterMesh, float step,
                     Transform transform) {
        mesh(earlier, earlierMesh, transform, transform.opacity);
        mesh(later, laterMesh, transform, transform.opacity * step);
    }

    private void mesh(Still still, float[] points, Transform transform, float alpha) {
        int cells = MotionField.MESH;
        int count = (cells + 1) * (cells + 1);
        float[] size = Placement.size(Placement.Sizing.FIT, still.width, still.height, width, height, transform.scale);
        float centerX = width * (0.5f + transform.x);
        float centerY = height * (0.5f + transform.y);
        double angle = Math.toRadians(transform.rotation);
        float cos = (float) Math.cos(angle);
        float sin = (float) Math.sin(angle);
        FloatBuffer at = floats(count * 2);
        FloatBuffer from = floats(count * 2);
        for (int row = 0, i = 0; row <= cells; row++) {
            for (int column = 0; column <= cells; column++, i += 2) {
                float x = (points[i] / still.matchWidth - 0.5f) * size[0];
                float y = (points[i + 1] / still.matchHeight - 0.5f) * size[1];
                at.put((centerX + x * cos - y * sin) / width * 2f - 1f);
                at.put(1f - (centerY + x * sin + y * cos) / height * 2f);
                from.put(column / (float) cells);
                from.put(1f - row / (float) cells);
            }
        }
        ShortBuffer triangles = ByteBuffer.allocateDirect(cells * cells * 12).order(ByteOrder.nativeOrder())
                .asShortBuffer();
        for (int row = 0; row < cells; row++) {
            for (int column = 0; column < cells; column++) {
                short a = (short) (row * (cells + 1) + column);
                short b = (short) (a + 1);
                short c = (short) (a + cells + 1);
                short d = (short) (c + 1);
                triangles.put(a).put(b).put(c).put(b).put(d).put(c);
            }
        }
        at.position(0);
        from.position(0);
        triangles.position(0);
        use(pictureProgram, GLES20.GL_TEXTURE_2D, still.texture, identity, at, from, alpha);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, cells * cells * 6, GLES20.GL_UNSIGNED_SHORT, triangles);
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
        strip(program, target, texture, matrix, vertices, uv, transform.opacity);
    }

    /** Draws four corners given in clip space. */
    private void strip(int program, int target, int texture, float[] matrix, float[] vertices, float[] uv, float alpha) {
        positions.position(0);
        positions.put(vertices).position(0);
        uvs.position(0);
        uvs.put(uv).position(0);
        use(program, target, texture, matrix, positions, uvs, alpha);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }

    private void use(int program, int target, int texture, float[] matrix, FloatBuffer at, FloatBuffer from,
                     float alpha) {
        GLES20.glUseProgram(program);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(target, texture);
        int aPos = GLES20.glGetAttribLocation(program, "aPos");
        int aUv = GLES20.glGetAttribLocation(program, "aUv");
        GLES20.glEnableVertexAttribArray(aPos);
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, at);
        GLES20.glEnableVertexAttribArray(aUv);
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 0, from);
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uTex"), 1, false, matrix, 0);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uAlpha"), alpha);
    }

    private static int newTarget(int width, int height) {
        int texture = newTexture(GLES20.GL_TEXTURE_2D);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, height, 0, GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE, null);
        return texture;
    }

    private static int newFrameBuffer(int texture) {
        int[] ids = new int[1];
        GLES20.glGenFramebuffers(1, ids, 0);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ids[0]);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D,
                texture, 0);
        check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE,
                "glFramebufferTexture2D");
        return ids[0];
    }

    /** Frees the textures of a frame kept by {@link #capture}. */
    void release(Still still) {
        if (still == null || !stills.remove(still)) return;
        GLES20.glDeleteFramebuffers(2, new int[]{still.frameBuffer, still.smallFrameBuffer}, 0);
        GLES20.glDeleteTextures(2, new int[]{still.texture, still.smallTexture}, 0);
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
