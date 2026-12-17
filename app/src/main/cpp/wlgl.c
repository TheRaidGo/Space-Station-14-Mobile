// GPU compositor path: instead of a CPU blit into an ANativeWindow buffer, draw
// the guest's buffers with GLES on an EGL window surface. Guest dma-buf buffers
// are imported zero-copy as external textures (EGL_EXT_image_dma_buf_import), so
// their pixels never touch the CPU; wl_shm buffers are uploaded as textures.
//
// Everything here is best-effort: if EGL or dma-buf import is unavailable the
// caller keeps using the CPU path in wlbridge.c. glCreate returns 0 in that case.
#include <jni.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES2/gl2.h>
#include <GLES2/gl2ext.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#define GLTAG "wlgl"
#define GLFN(name) Java_dev_spacestation14_launcher_wl_Native_##name

#ifndef EGL_LINUX_DMA_BUF_EXT
#define EGL_LINUX_DMA_BUF_EXT 0x3270
#endif

// Same layout as Store in wlbridge.c; the pointer is opaque to Java.
typedef struct {
    int width, height;
    int translucent;
    uint32_t px[];
} Store;

#define DMABUF_CACHE_SIZE 6
#define SHM_TEXTURE_CACHE_SIZE 32
#define STORE_TEXTURE_CACHE_SIZE 32

typedef struct {
    jlong id;
    GLuint tex;
    EGLImageKHR image;
} DmabufCacheEntry;

// A cached wl_shm texture per guest surface. serial says which committed frame it holds;
// re-drawing the same frame (another window updated) skips the upload completely.
typedef struct {
    jlong id;
    jlong serial;
    GLuint tex;
    int width, height;
    uint64_t lastUse;
} ShmTexEntry;

// A cached PixelStore texture per guest surface, so a static layer (a dialog, the game's
// CPU fallback surface) is uploaded once instead of on every composited frame.
typedef struct {
    jlong id;
    jlong serial;
    GLuint tex;
    int width, height;
    uint64_t lastUse;
} StoreTexEntry;

typedef struct {
    ANativeWindow *window;
    EGLDisplay display;
    EGLSurface surface;
    EGLContext context;
    int width, height;
    int translucent;

    GLuint progExt, progTex, progShm, vbo;

    DmabufCacheEntry dmabufCache[DMABUF_CACHE_SIZE];
    int dmabufNext;

    ShmTexEntry shmTex[SHM_TEXTURE_CACHE_SIZE];
    uint64_t shmTexClock;

    StoreTexEntry storeTex[STORE_TEXTURE_CACHE_SIZE];
    uint64_t storeTexClock;

    GLint extTex, extRect, extView, extOpaque;
    GLint texTex, texRect, texView, texOpaque;
    GLint shmTexLoc, shmRect, shmView, shmOpaque;

    PFNEGLCREATEIMAGEKHRPROC createImage;
    PFNEGLDESTROYIMAGEKHRPROC destroyImage;
    PFNGLEGLIMAGETARGETTEXTURE2DOESPROC imageTarget;
    PFNEGLQUERYDMABUFFORMATSEXTPROC queryFormats;
    PFNEGLSWAPBUFFERSWITHDAMAGEKHRPROC swapBuffersWithDamage;
    int hasDmaBuf;
    int hasModifiers;
    int hasSwapDamage;
} GLWindow;

static const char *VERTEX_SRC =
    "attribute vec2 aPos;\n"
    "attribute vec2 aTex;\n"
    "uniform vec4 uRect;\n"
    "uniform vec2 uView;\n"
    "varying vec2 vTex;\n"
    "void main() {\n"
    "    vec2 p = uRect.xy + aPos * uRect.zw;\n"
    "    gl_Position = vec4(p.x / uView.x * 2.0 - 1.0, 1.0 - p.y / uView.y * 2.0, 0.0, 1.0);\n"
    "    vTex = aTex;\n"
    "}\n";

static const char *FRAG_EXT_SRC =
    "#extension GL_OES_EGL_image_external : require\n"
    "precision mediump float;\n"
    "uniform samplerExternalOES uTex;\n"
    "uniform float uOpaque;\n"
    "varying vec2 vTex;\n"
    "void main() {\n"
    "    vec4 c = texture2D(uTex, vTex);\n"
    "    gl_FragColor = uOpaque > 0.5 ? vec4(c.rgb, 1.0) : c;\n"
    "}\n";

static const char *FRAG_TEX_SRC =
    "precision mediump float;\n"
    "uniform sampler2D uTex;\n"
    "uniform float uOpaque;\n"
    "varying vec2 vTex;\n"
    "void main() {\n"
    "    vec4 c = texture2D(uTex, vTex);\n"
    "    gl_FragColor = uOpaque > 0.5 ? vec4(c.rgb, 1.0) : c;\n"
    "}\n";

// wl_shm ARGB8888/XRGB8888 is 0xAARRGGBB (bytes B,G,R,A), which a GL_RGBA upload
// arrives as r=B, g=G, b=R, a=A. Swap red/blue in the shader instead of doing a
// per-pixel CPU swizzle into a separate store buffer.
static const char *FRAG_SHM_SRC =
    "precision mediump float;\n"
    "uniform sampler2D uTex;\n"
    "uniform float uOpaque;\n"
    "varying vec2 vTex;\n"
    "void main() {\n"
    "    vec4 c = texture2D(uTex, vTex);\n"
    "    c = c.bgra;\n"
    "    gl_FragColor = uOpaque > 0.5 ? vec4(c.rgb, 1.0) : c;\n"
    "}\n";

static GLuint compile_shader(GLenum type, const char *src) {
    GLuint s = glCreateShader(type);
    glShaderSource(s, 1, &src, NULL);
    glCompileShader(s);
    GLint ok = 0;
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char log[512];
        glGetShaderInfoLog(s, sizeof(log), NULL, log);
        __android_log_print(ANDROID_LOG_ERROR, GLTAG, "shader compile: %s", log);
        glDeleteShader(s);
        return 0;
    }
    return s;
}

static GLuint link_program(const char *frag, GLint *uTex, GLint *uRect, GLint *uView, GLint *uOpaque) {
    GLuint vs = compile_shader(GL_VERTEX_SHADER, VERTEX_SRC);
    GLuint fs = compile_shader(GL_FRAGMENT_SHADER, frag);
    if (!vs || !fs) return 0;
    GLuint p = glCreateProgram();
    glAttachShader(p, vs);
    glAttachShader(p, fs);
    glBindAttribLocation(p, 0, "aPos");
    glBindAttribLocation(p, 1, "aTex");
    glLinkProgram(p);
    GLint ok = 0;
    glGetProgramiv(p, GL_LINK_STATUS, &ok);
    glDeleteShader(vs);
    glDeleteShader(fs);
    if (!ok) {
        char log[512];
        glGetProgramInfoLog(p, sizeof(log), NULL, log);
        __android_log_print(ANDROID_LOG_ERROR, GLTAG, "program link: %s", log);
        glDeleteProgram(p);
        return 0;
    }
    *uTex = glGetUniformLocation(p, "uTex");
    *uRect = glGetUniformLocation(p, "uRect");
    *uView = glGetUniformLocation(p, "uView");
    *uOpaque = glGetUniformLocation(p, "uOpaque");
    return p;
}

// Case-sensitive token match in a space-separated extension string.
static int has_ext(const char *list, const char *ext) {
    if (!list) return 0;
    size_t n = strlen(ext);
    const char *p = list;
    for (;;) {
        while (*p == ' ') p++;
        if (!*p) return 0;
        const char *e = strchr(p, ' ');
        size_t len = e ? (size_t) (e - p) : strlen(p);
        if (len == n && strncmp(p, ext, n) == 0) return 1;
        if (!e) return 0;
        p = e + 1;
    }
}

// A one-off surfaceless-ish (1x1 pbuffer) context used only to ask the driver
// whether a given dma-buf plane can be imported. Kept separate from the render
// context, which lives on the render thread.
static EGLDisplay probeDisplay = EGL_NO_DISPLAY;
static EGLContext probeContext = EGL_NO_CONTEXT;
static EGLSurface probeSurface = EGL_NO_SURFACE;
static PFNEGLCREATEIMAGEKHRPROC probeCreateImage = NULL;
static PFNEGLDESTROYIMAGEKHRPROC probeDestroyImage = NULL;
static int probeModifiers = 0;
static int probeState = 0; // 0 untried, 1 ready, -1 unavailable

static void probe_teardown(void) {
    if (probeDisplay != EGL_NO_DISPLAY) {
        eglMakeCurrent(probeDisplay, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (probeSurface != EGL_NO_SURFACE) eglDestroySurface(probeDisplay, probeSurface);
        if (probeContext != EGL_NO_CONTEXT) eglDestroyContext(probeDisplay, probeContext);
        eglTerminate(probeDisplay);
    }
    probeDisplay = EGL_NO_DISPLAY;
    probeSurface = EGL_NO_SURFACE;
    probeContext = EGL_NO_CONTEXT;
}

static int probe_init(void) {
    if (probeState != 0) return probeState > 0;
    probeState = -1;

    EGLDisplay d = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (d == EGL_NO_DISPLAY || !eglInitialize(d, NULL, NULL)) return 0;
    const char *exts = eglQueryString(d, EGL_EXTENSIONS);
    if (!has_ext(exts, "EGL_EXT_image_dma_buf_import")) {
        eglTerminate(d);
        return 0;
    }

    const EGLint configAttrs[] = {
        EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
        EGL_NONE
    };
    EGLConfig config = NULL;
    EGLint num = 0;
    if (!eglChooseConfig(d, configAttrs, &config, 1, &num) || num < 1) {
        eglTerminate(d);
        return 0;
    }
    const EGLint pbufferAttrs[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
    EGLSurface s = eglCreatePbufferSurface(d, config, pbufferAttrs);
    const EGLint ctxAttrs[] = {EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE};
    EGLContext c = s == EGL_NO_SURFACE ? EGL_NO_CONTEXT : eglCreateContext(d, config, EGL_NO_CONTEXT, ctxAttrs);
    if (s == EGL_NO_SURFACE || c == EGL_NO_CONTEXT || !eglMakeCurrent(d, s, s, c)) {
        if (s != EGL_NO_SURFACE) eglDestroySurface(d, s);
        if (c != EGL_NO_CONTEXT) eglDestroyContext(d, c);
        eglTerminate(d);
        return 0;
    }
    probeCreateImage = (PFNEGLCREATEIMAGEKHRPROC) eglGetProcAddress("eglCreateImageKHR");
    probeDestroyImage = (PFNEGLDESTROYIMAGEKHRPROC) eglGetProcAddress("eglDestroyImageKHR");
    if (!probeCreateImage || !probeDestroyImage) {
        eglMakeCurrent(d, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        eglDestroySurface(d, s);
        eglDestroyContext(d, c);
        eglTerminate(d);
        return 0;
    }
    probeDisplay = d;
    probeSurface = s;
    probeContext = c;
    probeModifiers = has_ext(exts, "EGL_EXT_image_dma_buf_import_modifiers");
    probeState = 1;
    __android_log_print(ANDROID_LOG_INFO, GLTAG, "dmabuf probe ready (modifiers=%d)", probeModifiers);
    return 1;
}

JNIEXPORT jboolean JNICALL GLFN(dmabufProbe)(JNIEnv *env, jclass cls, jint fd, jint w, jint h, jint stride,
                                             jint offset, jint fourcc, jint modifierHi, jint modifierLo) {
    (void) env; (void) cls;
    if (fd < 0 || w <= 0 || h <= 0 || stride <= 0) return JNI_FALSE;
    if (!probe_init()) return JNI_FALSE;

    EGLint attrs[24];
    int i = 0;
    attrs[i++] = EGL_WIDTH;
    attrs[i++] = w;
    attrs[i++] = EGL_HEIGHT;
    attrs[i++] = h;
    attrs[i++] = EGL_LINUX_DRM_FOURCC_EXT;
    attrs[i++] = fourcc;
    attrs[i++] = EGL_DMA_BUF_PLANE0_FD_EXT;
    attrs[i++] = fd;
    attrs[i++] = EGL_DMA_BUF_PLANE0_OFFSET_EXT;
    attrs[i++] = offset;
    attrs[i++] = EGL_DMA_BUF_PLANE0_PITCH_EXT;
    attrs[i++] = stride;
    if (probeModifiers) {
        attrs[i++] = EGL_DMA_BUF_PLANE0_MODIFIER_LO_EXT;
        attrs[i++] = modifierLo;
        attrs[i++] = EGL_DMA_BUF_PLANE0_MODIFIER_HI_EXT;
        attrs[i++] = modifierHi;
    }
    attrs[i++] = EGL_NONE;

    EGLImageKHR image = probeCreateImage(probeDisplay, EGL_NO_CONTEXT, EGL_LINUX_DMA_BUF_EXT, (EGLClientBuffer) NULL, attrs);
    if (image == EGL_NO_IMAGE_KHR) return JNI_FALSE;
    probeDestroyImage(probeDisplay, image);
    return JNI_TRUE;
}

JNIEXPORT jlong JNICALL GLFN(glCreate)(JNIEnv *env, jclass cls, jobject jsurface, jint w, jint h, jboolean translucent) {
    (void) cls;
    if (w <= 0 || h <= 0) return 0;
    ANativeWindow *window = ANativeWindow_fromSurface(env, jsurface);
    if (!window) return 0;

    EGLDisplay display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (display == EGL_NO_DISPLAY || !eglInitialize(display, NULL, NULL)) {
        __android_log_print(ANDROID_LOG_WARN, GLTAG, "eglInitialize failed");
        ANativeWindow_release(window);
        return 0;
    }

    const EGLint configAttrs[] = {
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
        EGL_NONE
    };
    EGLConfig config = NULL;
    EGLint num = 0;
    if (!eglChooseConfig(display, configAttrs, &config, 1, &num) || num < 1) {
        __android_log_print(ANDROID_LOG_WARN, GLTAG, "no EGL config");
        eglTerminate(display);
        ANativeWindow_release(window);
        return 0;
    }

    const EGLint ctxAttrs[] = {EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE};
    EGLContext context = eglCreateContext(display, config, EGL_NO_CONTEXT, ctxAttrs);
    if (context == EGL_NO_CONTEXT) {
        __android_log_print(ANDROID_LOG_WARN, GLTAG, "eglCreateContext failed");
        eglTerminate(display);
        ANativeWindow_release(window);
        return 0;
    }

    EGLSurface surface = eglCreateWindowSurface(display, config, window, NULL);
    if (surface == EGL_NO_SURFACE) {
        __android_log_print(ANDROID_LOG_WARN, GLTAG, "eglCreateWindowSurface failed");
        eglDestroyContext(display, context);
        eglTerminate(display);
        ANativeWindow_release(window);
        return 0;
    }
    if (!eglMakeCurrent(display, surface, surface, context)) {
        __android_log_print(ANDROID_LOG_WARN, GLTAG, "eglMakeCurrent failed");
        eglDestroySurface(display, surface);
        eglDestroyContext(display, context);
        eglTerminate(display);
        ANativeWindow_release(window);
        return 0;
    }

    GLWindow *g = calloc(1, sizeof(GLWindow));
    g->window = window;
    g->display = display;
    g->surface = surface;
    g->context = context;
    g->width = w;
    g->height = h;
    g->translucent = translucent;

    g->createImage = (PFNEGLCREATEIMAGEKHRPROC) eglGetProcAddress("eglCreateImageKHR");
    g->destroyImage = (PFNEGLDESTROYIMAGEKHRPROC) eglGetProcAddress("eglDestroyImageKHR");
    g->imageTarget = (PFNGLEGLIMAGETARGETTEXTURE2DOESPROC) eglGetProcAddress("glEGLImageTargetTexture2DOES");
    g->queryFormats = (PFNEGLQUERYDMABUFFORMATSEXTPROC) eglGetProcAddress("eglQueryDmaBufFormatsEXT");
    const char *exts = eglQueryString(display, EGL_EXTENSIONS);
    g->hasDmaBuf = has_ext(exts, "EGL_EXT_image_dma_buf_import");
    g->hasModifiers = has_ext(exts, "EGL_EXT_image_dma_buf_import_modifiers");
    if ((has_ext(exts, "EGL_KHR_image_base") || has_ext(exts, "EGL_KHR_image")) &&
        g->createImage && g->destroyImage && g->imageTarget) {
        // ok, image-based import available
    } else {
        g->hasDmaBuf = 0;
    }

    g->swapBuffersWithDamage = (PFNEGLSWAPBUFFERSWITHDAMAGEKHRPROC) eglGetProcAddress("eglSwapBuffersWithDamageKHR");
    if (!g->swapBuffersWithDamage)
        g->swapBuffersWithDamage = (PFNEGLSWAPBUFFERSWITHDAMAGEKHRPROC) eglGetProcAddress("eglSwapBuffersWithDamageEXT");
    g->hasSwapDamage = (has_ext(exts, "EGL_KHR_swap_buffers_with_damage") ||
                        has_ext(exts, "EGL_EXT_swap_buffers_with_damage")) &&
                       g->swapBuffersWithDamage != NULL;

    g->progExt = link_program(FRAG_EXT_SRC, &g->extTex, &g->extRect, &g->extView, &g->extOpaque);
    g->progTex = link_program(FRAG_TEX_SRC, &g->texTex, &g->texRect, &g->texView, &g->texOpaque);
    g->progShm = link_program(FRAG_SHM_SRC, &g->shmTexLoc, &g->shmRect, &g->shmView, &g->shmOpaque);
    if (!g->progTex || !g->progShm) {
        __android_log_print(ANDROID_LOG_ERROR, GLTAG, "programs failed");
        eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        eglDestroySurface(display, surface);
        eglDestroyContext(display, context);
        eglTerminate(display);
        ANativeWindow_release(window);
        free(g);
        return 0;
    }

    // Wayland buffers and GL textures both store row 0 first, and uRect.y already grows downward
    // (the shader flips to NDC), so the texture coordinates are not flipped.
    static const GLfloat verts[] = {
        // x   y    u   v
        0.f, 0.f, 0.f, 0.f,
        1.f, 0.f, 1.f, 0.f,
        0.f, 1.f, 0.f, 1.f,
        1.f, 1.f, 1.f, 1.f,
    };
    glGenBuffers(1, &g->vbo);
    glBindBuffer(GL_ARRAY_BUFFER, g->vbo);
    glBufferData(GL_ARRAY_BUFFER, sizeof(verts), verts, GL_STATIC_DRAW);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_CULL_FACE);

    const char *glRenderer = (const char *) glGetString(GL_RENDERER);
    const char *glVersion = (const char *) glGetString(GL_VERSION);
    // glCreate runs on the view/UI thread, but frames are drawn on the render thread. A context
    // can be current on only one thread, so release it here; the render thread makes it current
    // on its first frame and keeps it current until glRelease runs on that same thread.
    eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);

    __android_log_print(ANDROID_LOG_INFO, GLTAG,
                        "gl ready %dx%d dmabuf=%d modifiers=%d ahb=%d image_base=%d swap_damage=%d gl=%s (%s)", w, h,
                        g->hasDmaBuf, g->hasModifiers, has_ext(exts, "EGL_ANDROID_image_native_buffer"),
                        has_ext(exts, "EGL_KHR_image_base"), g->hasSwapDamage, glRenderer ? glRenderer : "?",
                        glVersion ? glVersion : "?");
    return (jlong) (intptr_t) g;
}

JNIEXPORT void JNICALL GLFN(glRelease)(JNIEnv *env, jclass cls, jlong ptr) {
    (void) env; (void) cls;
    GLWindow *g = (GLWindow *) (intptr_t) ptr;
    if (!g) return;
    // glRelease is dispatched to the render thread, where the context stays current between
    // frames. Make it current only if no frame has drawn yet (or it was lost).
    if (eglGetCurrentContext() == g->context ||
        eglMakeCurrent(g->display, g->surface, g->surface, g->context)) {
        for (int i = 0; i < DMABUF_CACHE_SIZE; i++) {
            if (g->dmabufCache[i].tex) glDeleteTextures(1, &g->dmabufCache[i].tex);
            if (g->dmabufCache[i].image != EGL_NO_IMAGE_KHR)
                g->destroyImage(g->display, g->dmabufCache[i].image);
            g->dmabufCache[i].tex = 0;
            g->dmabufCache[i].image = EGL_NO_IMAGE_KHR;
        }
        for (int i = 0; i < SHM_TEXTURE_CACHE_SIZE; i++) {
            if (g->shmTex[i].tex) glDeleteTextures(1, &g->shmTex[i].tex);
            g->shmTex[i].tex = 0;
        }
        for (int i = 0; i < STORE_TEXTURE_CACHE_SIZE; i++) {
            if (g->storeTex[i].tex) glDeleteTextures(1, &g->storeTex[i].tex);
            g->storeTex[i].tex = 0;
        }
        if (g->progExt) glDeleteProgram(g->progExt);
        if (g->progTex) glDeleteProgram(g->progTex);
        if (g->progShm) glDeleteProgram(g->progShm);
        if (g->vbo) glDeleteBuffers(1, &g->vbo);
        eglMakeCurrent(g->display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    }
    eglDestroySurface(g->display, g->surface);
    eglDestroyContext(g->display, g->context);
    eglTerminate(g->display);
    ANativeWindow_release(g->window);
    free(g);
}

// Sets the viewport and clears the whole surface to background (0xAARRGGBB) unless an opaque
// fullscreen layer will overwrite every pixel. The context stays current on the render thread
// after the first frame; glRelease must run on that same thread. Returns false if unusable.
JNIEXPORT jboolean JNICALL GLFN(glBegin)(JNIEnv *env, jclass cls, jlong ptr, jint background,
                                        jboolean skipClear) {
    (void) env; (void) cls;
    GLWindow *g = (GLWindow *) (intptr_t) ptr;
    if (!g) return JNI_FALSE;
    if (eglGetCurrentContext() != g->context ||
        eglGetCurrentDisplay() != g->display ||
        eglGetCurrentSurface(EGL_DRAW) != g->surface ||
        eglGetCurrentSurface(EGL_READ) != g->surface) {
        if (!eglMakeCurrent(g->display, g->surface, g->surface, g->context)) return JNI_FALSE;
    }

    glViewport(0, 0, g->width, g->height);
    glDisable(GL_DEPTH_TEST);
    glEnable(GL_SCISSOR_TEST);
    glScissor(0, 0, g->width, g->height);

    if (!skipClear) {
        uint32_t bg = (uint32_t) background;
        float a = g->translucent ? (float) (bg >> 24) / 255.f : 1.f;
        glClearColor((float) ((bg >> 16) & 0xff) / 255.f,
                     (float) ((bg >> 8) & 0xff) / 255.f,
                     (float) (bg & 0xff) / 255.f,
                     a);
        glClear(GL_COLOR_BUFFER_BIT);
    }
    return JNI_TRUE;
}

// Draws one imported external texture over (x, y, w, h).
static void draw_external(GLWindow *g, GLuint tex, int x, int y, int w, int h, int opaque) {
    glUseProgram(g->progExt);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_EXTERNAL_OES, tex);
    glUniform1i(g->extTex, 0);
    glUniform4f(g->extRect, (float) x, (float) y, (float) w, (float) h);
    glUniform2f(g->extView, (float) g->width, (float) g->height);
    glUniform1f(g->extOpaque, opaque ? 1.f : 0.f);
    if (opaque) {
        glDisable(GL_BLEND);
    } else {
        glEnable(GL_BLEND);
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    }
    glBindBuffer(GL_ARRAY_BUFFER, g->vbo);
    glEnableVertexAttribArray(0);
    glEnableVertexAttribArray(1);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 16, (const void *) 0);
    glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 16, (const void *) 8);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glDisableVertexAttribArray(0);
    glDisableVertexAttribArray(1);
}

static void draw_store(GLWindow *g, GLuint tex, int x, int y, int w, int h, int opaque) {
    glUseProgram(g->progTex);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, tex);
    glUniform1i(g->texTex, 0);
    glUniform4f(g->texRect, (float) x, (float) y, (float) w, (float) h);
    glUniform2f(g->texView, (float) g->width, (float) g->height);
    glUniform1f(g->texOpaque, opaque ? 1.f : 0.f);
    if (opaque) {
        glDisable(GL_BLEND);
    } else {
        glEnable(GL_BLEND);
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    }
    glBindBuffer(GL_ARRAY_BUFFER, g->vbo);
    glEnableVertexAttribArray(0);
    glEnableVertexAttribArray(1);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 16, (const void *) 0);
    glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 16, (const void *) 8);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glDisableVertexAttribArray(0);
    glDisableVertexAttribArray(1);
}

// Imports a linear dma-buf plane as an external texture and draws it. Returns
// false when the buffer cannot be imported, so the caller can fall back.
JNIEXPORT jboolean JNICALL GLFN(glDrawDmabuf)(JNIEnv *env, jclass cls, jlong ptr, jint fd, jlong cacheId,
                                              jint importW, jint importH, jint stride, jint offset, jint fourcc,
                                              jint modifierHi, jint modifierLo, jint x, jint y, jint w, jint h,
                                              jboolean opaque) {
    (void) env; (void) cls;
    GLWindow *g = (GLWindow *) (intptr_t) ptr;
    if (!g || !g->hasDmaBuf || fd < 0 || importW <= 0 || importH <= 0) return JNI_FALSE;

    // A client rotates through a few swapchain buffers; importing each plane creates an
    // EGLImage and texture. Keep them per buffer instead of rebuilding them every frame.
    GLuint tex = 0;
    for (int i = 0; i < DMABUF_CACHE_SIZE; i++) {
        if (g->dmabufCache[i].id == cacheId && g->dmabufCache[i].image != EGL_NO_IMAGE_KHR && g->dmabufCache[i].tex) {
            tex = g->dmabufCache[i].tex;
            break;
        }
    }
    if (!tex) {
        EGLint attrs[24];
        int i = 0;
        attrs[i++] = EGL_WIDTH;
        attrs[i++] = importW;
        attrs[i++] = EGL_HEIGHT;
        attrs[i++] = importH;
        attrs[i++] = EGL_LINUX_DRM_FOURCC_EXT;
        attrs[i++] = fourcc;
        attrs[i++] = EGL_DMA_BUF_PLANE0_FD_EXT;
        attrs[i++] = fd;
        attrs[i++] = EGL_DMA_BUF_PLANE0_OFFSET_EXT;
        attrs[i++] = offset;
        attrs[i++] = EGL_DMA_BUF_PLANE0_PITCH_EXT;
        attrs[i++] = stride;
        if (g->hasModifiers) {
            attrs[i++] = EGL_DMA_BUF_PLANE0_MODIFIER_LO_EXT;
            attrs[i++] = modifierLo;
            attrs[i++] = EGL_DMA_BUF_PLANE0_MODIFIER_HI_EXT;
            attrs[i++] = modifierHi;
        }
        attrs[i++] = EGL_NONE;

        EGLImageKHR image =
            g->createImage(g->display, EGL_NO_CONTEXT, EGL_LINUX_DMA_BUF_EXT, (EGLClientBuffer) NULL, attrs);
        if (image == EGL_NO_IMAGE_KHR) return JNI_FALSE;

        glGenTextures(1, &tex);
        glBindTexture(GL_TEXTURE_EXTERNAL_OES, tex);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        g->imageTarget(GL_TEXTURE_EXTERNAL_OES, (GLeglImageOES) image);

        int slot = g->dmabufNext;
        g->dmabufNext = (g->dmabufNext + 1) % DMABUF_CACHE_SIZE;
        if (g->dmabufCache[slot].tex) glDeleteTextures(1, &g->dmabufCache[slot].tex);
        if (g->dmabufCache[slot].image != EGL_NO_IMAGE_KHR)
            g->destroyImage(g->display, g->dmabufCache[slot].image);
        g->dmabufCache[slot].id = cacheId;
        g->dmabufCache[slot].tex = tex;
        g->dmabufCache[slot].image = image;
    }

    draw_external(g, tex, x, y, w, h, opaque ? 1 : 0);
    return JNI_TRUE;
}

static void draw_shm(GLWindow *g, GLuint tex, int x, int y, int w, int h, int opaque) {
    glUseProgram(g->progShm);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, tex);
    glUniform1i(g->shmTexLoc, 0);
    glUniform4f(g->shmRect, (float) x, (float) y, (float) w, (float) h);
    glUniform2f(g->shmView, (float) g->width, (float) g->height);
    glUniform1f(g->shmOpaque, opaque ? 1.f : 0.f);
    if (opaque) {
        glDisable(GL_BLEND);
    } else {
        glEnable(GL_BLEND);
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    }
    glBindBuffer(GL_ARRAY_BUFFER, g->vbo);
    glEnableVertexAttribArray(0);
    glEnableVertexAttribArray(1);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 16, (const void *) 0);
    glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 16, (const void *) 8);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glDisableVertexAttribArray(0);
    glDisableVertexAttribArray(1);
}

JNIEXPORT jboolean JNICALL GLFN(glDrawShm)(JNIEnv *env, jclass cls, jlong ptr, jlong cacheId, jlong serial,
                                           jlong pixels, jint offset, jint stride, jint format,
                                           jint width, jint height, jint x, jint y, jint w, jint h,
                                           jboolean opaque) {
    (void) env; (void) cls;
    GLWindow *g = (GLWindow *) (intptr_t) ptr;
    if (!g || !g->progShm || width <= 0 || height <= 0 || stride != width * 4 || offset < 0 ||
        format < 0 || format > 1) {
        return JNI_FALSE;
    }

    ShmTexEntry *entry = NULL;
    for (int i = 0; i < SHM_TEXTURE_CACHE_SIZE; i++) {
        if (g->shmTex[i].id == cacheId && g->shmTex[i].tex) {
            entry = &g->shmTex[i];
            break;
        }
    }

    int changed = !entry || entry->serial != serial || entry->width != width || entry->height != height;
    if (changed) {
        if (pixels == 0) {
            // The buffer was already superseded (or its pool is unavailable) and this is an
            // in-flight redraw holding the old scene layer: keep showing the last texture cached
            // for this surface instead of dropping the layer for a frame. If the cache was lost
            // (new EGL context) there is nothing to reuse and the layer falls back to its store.
            if (!entry || entry->width != width || entry->height != height) return JNI_FALSE;
        } else {
            const uint8_t *src = (const uint8_t *) (intptr_t) pixels + offset;
            glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
            if (!entry) {
                int slot = -1;
                for (int i = 0; i < SHM_TEXTURE_CACHE_SIZE; i++) {
                    if (!g->shmTex[i].tex) {
                        slot = i;
                        break;
                    }
                }
                if (slot < 0) {
                    slot = 0;
                    for (int i = 1; i < SHM_TEXTURE_CACHE_SIZE; i++) {
                        if (g->shmTex[i].lastUse < g->shmTex[slot].lastUse) slot = i;
                    }
                    if (g->shmTex[slot].tex) glDeleteTextures(1, &g->shmTex[slot].tex);
                    memset(&g->shmTex[slot], 0, sizeof(ShmTexEntry));
                }
                entry = &g->shmTex[slot];
                entry->id = cacheId;
                glGenTextures(1, &entry->tex);
                glBindTexture(GL_TEXTURE_2D, entry->tex);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, src);
                entry->width = width;
                entry->height = height;
                entry->serial = serial;
            } else {
                glBindTexture(GL_TEXTURE_2D, entry->tex);
                if (entry->width != width || entry->height != height) {
                    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, src);
                    entry->width = width;
                    entry->height = height;
                } else {
                    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, src);
                }
                entry->serial = serial;
            }
        }
    }
    entry->lastUse = ++g->shmTexClock;
    draw_shm(g, entry->tex, x, y, w, h, (opaque || format == 1) ? 1 : 0);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL GLFN(glDrawStore)(JNIEnv *env, jclass cls, jlong ptr, jlong store, jlong cacheId,
                                         jlong serial, jint x, jint y, jint w, jint h, jboolean opaque) {
    (void) env; (void) cls;
    GLWindow *g = (GLWindow *) (intptr_t) ptr;
    Store *st = (Store *) (intptr_t) store;
    if (!g || !st || st->width <= 0 || st->height <= 0) return;

    StoreTexEntry *entry = NULL;
    for (int i = 0; i < STORE_TEXTURE_CACHE_SIZE; i++) {
        if (g->storeTex[i].id == cacheId && g->storeTex[i].tex) {
            entry = &g->storeTex[i];
            break;
        }
    }

    int changed = !entry || entry->serial != serial || entry->width != st->width || entry->height != st->height;
    if (changed) {
        if (!entry) {
            int slot = -1;
            for (int i = 0; i < STORE_TEXTURE_CACHE_SIZE; i++) {
                if (!g->storeTex[i].tex) {
                    slot = i;
                    break;
                }
            }
            if (slot < 0) {
                slot = 0;
                for (int i = 1; i < STORE_TEXTURE_CACHE_SIZE; i++) {
                    if (g->storeTex[i].lastUse < g->storeTex[slot].lastUse) slot = i;
                }
                if (g->storeTex[slot].tex) glDeleteTextures(1, &g->storeTex[slot].tex);
                memset(&g->storeTex[slot], 0, sizeof(StoreTexEntry));
            }
            entry = &g->storeTex[slot];
            entry->id = cacheId;
            glGenTextures(1, &entry->tex);
            glBindTexture(GL_TEXTURE_2D, entry->tex);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, st->width, st->height, 0, GL_RGBA, GL_UNSIGNED_BYTE, st->px);
            entry->width = st->width;
            entry->height = st->height;
            entry->serial = serial;
        } else {
            glBindTexture(GL_TEXTURE_2D, entry->tex);
            glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
            if (entry->width != st->width || entry->height != st->height) {
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, st->width, st->height, 0, GL_RGBA, GL_UNSIGNED_BYTE, st->px);
                entry->width = st->width;
                entry->height = st->height;
            } else {
                glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, st->width, st->height, GL_RGBA, GL_UNSIGNED_BYTE, st->px);
            }
            entry->serial = serial;
        }
    }
    entry->lastUse = ++g->storeTexClock;
    draw_store(g, entry->tex, x, y, w, h, opaque ? 1 : (st->translucent ? 0 : 1));
}

JNIEXPORT void JNICALL GLFN(glEnd)(JNIEnv *env, jclass cls, jlong ptr, jint x, jint y, jint w, jint h) {
    (void) env; (void) cls;
    GLWindow *g = (GLWindow *) (intptr_t) ptr;
    if (!g) return;
    glDisable(GL_SCISSOR_TEST);
    int l = x < 0 ? 0 : x;
    int tp = y < 0 ? 0 : y;
    int r = x + w > g->width ? g->width : x + w;
    int b = y + h > g->height ? g->height : y + h;
    if (g->hasSwapDamage && r > l && b > tp) {
        // EGL window coordinates have their origin at the lower-left; x/y/h come from the
        // top-left based renderer.
        EGLint rect[4] = {l, g->height - b, r - l, b - tp};
        g->swapBuffersWithDamage(g->display, g->surface, rect, 1);
    } else {
        eglSwapBuffers(g->display, g->surface);
    }
    // Keep the context current: the render thread owns it until glRelease.
}
