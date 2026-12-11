package org.libsdl.app;

import static android.opengl.EGL14.*;
import static android.opengl.GLES20.*;

import android.app.Presentation;
import android.content.Context;
import android.graphics.SurfaceTexture;
import android.hardware.display.DisplayManager;
import android.opengl.*;
import android.os.*;
import android.view.*;

import java.nio.*;

public final class Duo extends SDLSurface {
    static final int W = 1280, H = 2720; // 5x 256x544 logical canvas

    // Nonnegative values are the table's first row. Negative values select a menu layout.
    // See PortAndroidFrame in android.c. Only the GL thread consumes the latest layout.
    static native int canvasTop();

    volatile int table = -544;

    // The top panel has 1.126x as many pixels per physical inch.
    static int span(int i, int x) {
        int px = 1280;
        return i == 0 ? Math.round(px * 1.126f * x / 1920f) : Math.round(px * x / 1280f);
    }

    static int start(int i, int top) {
        return top < 0 ? (544 + top) / 2 : (top + i * 224);
    }

    static int rows(int top) {
        return top < 0 ? -top : 224;
    }

    final HandlerThread thread = new HandlerThread("Duo compositor");
    final Handler gl;
    final DisplayManager dm;
    Presentation panel;
    Surface input;
    SurfaceTexture texture;
    EGLDisplay display;
    EGLConfig cfg;
    EGLContext ctx;
    EGLSurface dummy;
    final EGLSurface[] outputs = new EGLSurface[2];
    int[] w = new int[2], h = new int[2];
    int program;
    float[] matrix = new float[16];
    FloatBuffer vertices =
            ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();

    public Duo(Context c) {
        super(c);
        dm = c.getSystemService(DisplayManager.class);
        thread.start();
        gl = new Handler(thread.getLooper());
        vertices.put(new float[] {-1, -1, 1, -1, -1, 1, 1, 1}).rewind();
        gl.post(this::init);
    }

    void panel() {
        if (panel != null) return;
        for (Display d : dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
            if (d.getDisplayId() != DeviceMode.second) continue;
            panel =
                    new Presentation(
                            getContext(), d, android.R.style.Theme_Material_NoActionBar_Fullscreen);
            Window win = panel.getWindow();
            win.addFlags(
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            SurfaceView v = new SurfaceView(panel.getContext());
            v.getHolder()
                    .addCallback(
                            new SurfaceHolder.Callback() {
                                public void surfaceCreated(SurfaceHolder sh) {}

                                public void surfaceChanged(SurfaceHolder sh, int f, int x, int y) {
                                    bind(1, sh.getSurface(), x, y);
                                }

                                public void surfaceDestroyed(SurfaceHolder sh) {
                                    bind(1, null, 0, 0);
                                }
                            });
            v.setOnTouchListener((view, e) -> touch(view, e, 1));
            panel.setContentView(v);
            panel.show();
            win.getInsetsController().hide(WindowInsets.Type.systemBars());
            win.getInsetsController().setSystemBarsBehavior(2);
            return;
        }
    }

    public void surfaceCreated(SurfaceHolder sh) {
        panel();
        sync(() -> {});
        super.surfaceCreated(sh);
    }

    public void surfaceChanged(SurfaceHolder sh, int f, int x, int y) {
        bind(0, sh.getSurface(), x, y);
        // SDL should see a single portrait surface, even on a landscape panel.
        mWidth = W;
        mHeight = H;
        synchronized (SDLActivity.getContext()) {
            SDLActivity.getContext().notifyAll();
        }
        SDLActivity.nativeSetScreenResolution(
                W, H, W, H, getResources().getDisplayMetrics().density, mDisplay.getRefreshRate());
        SDLActivity.onNativeResize();
        SDLActivity.onNativeSurfaceChanged();
        mIsSurfaceReady = true;
        SDLActivity.mNextNativeState = SDLActivity.NativeState.RESUMED;
        SDLActivity.handleNativeState();
    }

    public void surfaceDestroyed(SurfaceHolder sh) {
        super.surfaceDestroyed(sh);
        bind(0, null, 0, 0);
        if (panel != null) {
            panel.dismiss();
            panel = null;
        }
    }

    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        gl.post(
                () -> {
                    texture.setOnFrameAvailableListener(null);
                    input.release();
                    texture.release();
                    eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
                    eglDestroySurface(display, dummy);
                    eglDestroyContext(display, ctx);
                    eglTerminate(display);
                    thread.quit();
                });
    }

    protected Surface getNativeSurface() {
        return input;
    }

    public boolean onTouch(View v, MotionEvent e) {
        return touch(v, e, 0);
    }

    boolean touch(View v, MotionEvent e, int i) {
        int x = v.getWidth(), y = v.getHeight();
        boolean single = panel == null;
        int top = table;
        if (top < 0 && i == 1) return true;
        if (top == -2000) return fieldTouch(e, x, y);
        if (top < -1000) {
            int cut = -top - 1000;
            float unit = y / (float) cut;
            int side = e.getX() < x / 2f ? 0 : 1;
            float ux = x / 512f;
            float left = side * x / 2f;
            int origin = side == 0 ? 0 : (cut == 272 ? 236 : 248);
            MotionEvent event = MotionEvent.obtain(e);
            android.graphics.Matrix transform = new android.graphics.Matrix();
            transform.setScale(5 / ux, 5 / unit);
            transform.postTranslate(-left * 5 / ux, origin * 5);
            event.transform(transform);
            boolean handled = super.onTouch(this, event);
            event.recycle();
            return handled;
        }
        float fit = Math.min(x / (float) W, y / (float) H);
        float sx =
                top < 0
                        ? Math.min(x / (float) W, y / (rows(top) * 5f))
                        : single ? fit : span(i, x) / (float) W;
        float sy = top < 0 ? sx : single ? fit : y / (rows(top) * 5f);
        MotionEvent copy = MotionEvent.obtain(e);
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.setScale(1 / sx, 1 / sy);
        m.postTranslate(
                (W - x / sx) / 2, (single || top < 0) ? (H - y / sy) / 2 : 5 * start(i, top));
        copy.transform(m);
        boolean result = super.onTouch(this, copy);
        copy.recycle();
        return result;
    }

    void sync(Runnable action) {
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        gl.post(
                () -> {
                    try {
                        action.run();
                    } finally {
                        latch.countDown();
                    }
                });
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    void bind(int i, Surface surface, int x, int y) {
        sync(
                () -> {
                    eglMakeCurrent(display, dummy, dummy, ctx);
                    if (outputs[i] != null) eglDestroySurface(display, outputs[i]);
                    outputs[i] =
                            surface == null
                                    ? null
                                    : eglCreateWindowSurface(
                                            display, cfg, surface, new int[] {EGL_NONE}, 0);
                    w[i] = x;
                    h[i] = y;
                });
    }

    int shader(int type, String src) {
        int s = glCreateShader(type);
        glShaderSource(s, src);
        glCompileShader(s);
        int[] ok = {0};
        glGetShaderiv(s, GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new RuntimeException(glGetShaderInfoLog(s));
        return s;
    }

    void init() {
        display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        eglInitialize(display, new int[2], 0, new int[2], 0);
        EGLConfig[] choices = new EGLConfig[1];
        eglChooseConfig(
                display,
                new int[] {
                    EGL_SURFACE_TYPE,
                    EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
                    EGL_RENDERABLE_TYPE,
                    EGL_OPENGL_ES2_BIT,
                    EGL_RED_SIZE,
                    8,
                    EGL_GREEN_SIZE,
                    8,
                    EGL_BLUE_SIZE,
                    8,
                    EGL_NONE
                },
                0,
                choices,
                0,
                1,
                new int[1],
                0);
        cfg = choices[0];
        ctx =
                eglCreateContext(
                        display,
                        cfg,
                        EGL_NO_CONTEXT,
                        new int[] {EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE},
                        0);
        dummy =
                eglCreatePbufferSurface(
                        display, cfg, new int[] {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE}, 0);
        eglMakeCurrent(display, dummy, dummy, ctx);
        program = glCreateProgram();
        glAttachShader(
                program,
                shader(
                        GL_VERTEX_SHADER,
                        "attribute vec2 p; uniform mat4 st; varying vec2 uv;void"
                            + " main(){gl_Position=vec4(p,0.,1.);uv=(st*vec4((p.x+1.)*.5,(1.+p.y)*.5,0.,1.)).xy;}"));
        glAttachShader(
                program,
                shader(
                        GL_FRAGMENT_SHADER,
                        "#extension GL_OES_EGL_image_external : require\n"
                            + "precision highp float; varying vec2 uv;uniform samplerExternalOES"
                            + " tex;void main(){gl_FragColor=texture2D(tex,uv);}"));
        glBindAttribLocation(program, 0, "p");
        glLinkProgram(program);
        glUseProgram(program);
        int[] id = {0};
        glGenTextures(1, id, 0);
        int target = GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
        glBindTexture(target, id[0]);
        glTexParameteri(target, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(target, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        texture = new SurfaceTexture(id[0]);
        texture.setDefaultBufferSize(W, H);
        input = new Surface(texture);
        texture.setOnFrameAvailableListener(t -> draw(), gl);
    }

    // Source rectangles in port pixels, then destination in 1920x1080 pixels.
    // The cards use exactly the fivefold scale of the SDL buffer.
    static final int[][] FIELD = {
        {10, 408, 236, 120, 0, 0, 1920, 360},
        {10, 408, 236, 120, 0, 360, 1920, 360},
        {10, 408, 236, 120, 0, 720, 1920, 360},
        {6, 94, 120, 207, 32, 22, 600, 1035},
        {130, 94, 120, 207, 1288, 22, 600, 1035},
        {56, 39, 144, 16, 672, 222, 576, 64},
        {34, 335, 188, 60, 678, 450, 564, 180},
        {10, 14, 50, 24, 835, 794, 250, 120}
    };

    void fieldSelect(int width, int height) {
        float sx = width / 1920f, sy = height / 1080f;
        glEnable(GL_SCISSOR_TEST);
        for (int[] r : FIELD) {
            int x = Math.round(r[4] * sx), y = Math.round(r[5] * sy);
            int dw = Math.round(r[6] * sx), dh = Math.round(r[7] * sy);
            float kx = dw / (float) r[2], ky = dh / (float) r[3];
            glScissor(x, height - y - dh, dw, dh);
            glViewport(
                    x - Math.round(kx * r[0]),
                    height - y - Math.round(ky * (544 - r[1])),
                    Math.round(kx * 256),
                    Math.round(ky * 544));
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        }
        glDisable(GL_SCISSOR_TEST);
    }

    int[] fieldHit;

    boolean fieldTouch(MotionEvent e, int width, int height) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            float x = e.getX() * 1920 / width, y = e.getY() * 1080 / height;
            fieldHit = null;
            for (int[] r : FIELD)
                if (r[6] < 1920 && x >= r[4] && x < r[4] + r[6] && y >= r[5] && y < r[5] + r[7])
                    fieldHit = r;
        }
        int[] r = fieldHit;
        if (r == null) return true;
        MotionEvent copy = MotionEvent.obtain(e);
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.setScale(1920f / width * 5 * r[2] / r[6], 1080f / height * 5 * r[3] / r[7]);
        m.postTranslate(
                5 * (r[0] - r[4] * (float) r[2] / r[6]), 5 * (r[1] - r[5] * (float) r[3] / r[7]));
        copy.transform(m);
        super.onTouch(this, copy);
        copy.recycle();
        return true;
    }

    void draw() {
        texture.updateTexImage();
        texture.getTransformMatrix(matrix);
        glUniformMatrix4fv(glGetUniformLocation(program, "st"), 1, false, matrix, 0);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, vertices);
        int top = canvasTop();
        table = top;
        for (int i = 0; i < 2; i++) {
            if (outputs[i] == null || !eglMakeCurrent(display, outputs[i], outputs[i], ctx))
                continue;
            glClear(GL_COLOR_BUFFER_BIT);
            boolean single = outputs[1] == null;
            if (top < 0) {
                if (i == 1) {
                    eglSwapBuffers(display, outputs[i]);
                    continue;
                }
                if (top == -2000) {
                    fieldSelect(w[i], h[i]);
                    eglSwapBuffers(display, outputs[i]);
                    continue;
                }
                if (top < -1000) {
                    int cut = -top - 1000;
                    float unit = h[i] / (float) cut;
                    int width = w[i] / 2, height = Math.round(unit * 544);
                    if (cut == 288) {
                        glClearColor(.29f, .29f, .29f, 1);
                        glClear(GL_COLOR_BUFFER_BIT);
                        glClearColor(0, 0, 0, 1);
                    }
                    glEnable(GL_SCISSOR_TEST);
                    for (int side = 0; side < 2; side++) {
                        int left = w[i] / 2 + (side - 1) * width;
                        int offset = side == 0 ? 0 : (cut == 272 ? 236 : 248);
                        glScissor(
                                left,
                                0,
                                width,
                                side == 1 && cut == 288 ? Math.round(248 * unit) : h[i]);
                        glViewport(left, h[i] - height + Math.round(offset * unit), width, height);
                        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
                    }
                    glDisable(GL_SCISSOR_TEST);
                    eglSwapBuffers(display, outputs[i]);
                    continue;
                }
                float scale = Math.min(w[i] / (float) W, h[i] / (rows(top) * 5f));
                int width = Math.round(W * scale), height = Math.round(H * scale);
                glViewport((w[i] - width) / 2, (h[i] - height) / 2, width, height);
            } else if (single) {
                float scale = Math.min(w[i] / (float) W, h[i] / (float) H);
                int width = Math.round(W * scale), height = Math.round(H * scale);
                glViewport((w[i] - width) / 2, (h[i] - height) / 2, width, height);
            } else {
                int width = span(i, w[i]);
                int height = Math.round(544f * h[i] / rows(top));
                int offset =
                        Math.round((544 - start(i, top) - rows(top)) * (float) h[i] / rows(top));
                glViewport((w[i] - width) / 2, -offset, width, height);
            }
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
            eglSwapBuffers(display, outputs[i]);
        }
    }
}
