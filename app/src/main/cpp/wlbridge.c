#include <jni.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <errno.h>
#include <fcntl.h>
#include <setjmp.h>
#include <signal.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

#if defined(__aarch64__)
#include <arm_neon.h>
#endif

#define TAG "wlbridge"
#define MAX_FDS 28
#define FN(name) Java_dev_spacestation14_launcher_wl_Native_##name

static inline int min_i(int a, int b) { return a < b ? a : b; }
static inline int max_i(int a, int b) { return a > b ? a : b; }

JNIEXPORT jint JNICALL FN(listen)(JNIEnv *env, jclass cls, jstring jpath) {
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    struct sockaddr_un addr = {.sun_family = AF_UNIX};
    size_t len = strlen(path);
    if (len >= sizeof(addr.sun_path)) {
        (*env)->ReleaseStringUTFChars(env, jpath, path);
        return -ENAMETOOLONG;
    }
    memcpy(addr.sun_path, path, len + 1);
    unlink(path);
    (*env)->ReleaseStringUTFChars(env, jpath, path);

    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) return -errno;
    if (bind(fd, (struct sockaddr *) &addr, sizeof(addr)) < 0 || listen(fd, 16) < 0) {
        int err = errno;
        close(fd);
        return -err;
    }
    return fd;
}

JNIEXPORT jint JNICALL FN(accept)(JNIEnv *env, jclass cls, jint fd) {
    int c;
    do c = accept4(fd, NULL, NULL, SOCK_CLOEXEC); while (c < 0 && errno == EINTR);
    return c < 0 ? -errno : c;
}

// Reads into the direct buffer at [off, capacity) and received fds into
// fds[1..], fds[0] = fd count. Returns bytes read, 0 on EOF, -errno on failure.
JNIEXPORT jint JNICALL FN(recv)(JNIEnv *env, jclass cls, jint fd, jobject jbuf, jint off, jintArray jfds) {
    uint8_t *buf = (*env)->GetDirectBufferAddress(env, jbuf);
    jlong cap = (*env)->GetDirectBufferCapacity(env, jbuf);
    if (!buf || off < 0 || off >= cap) return -ENOBUFS;
    char cbuf[CMSG_SPACE(sizeof(int) * MAX_FDS)];
    struct iovec iov = {.iov_base = buf + off, .iov_len = (size_t) (cap - off)};
    struct msghdr msg = {.msg_iov = &iov, .msg_iovlen = 1, .msg_control = cbuf, .msg_controllen = sizeof(cbuf)};
    ssize_t n;
    do n = recvmsg(fd, &msg, MSG_CMSG_CLOEXEC); while (n < 0 && errno == EINTR);
    if (n < 0) return -errno;

    jint fds[MAX_FDS + 1];
    int count = 0;
    for (struct cmsghdr *c = CMSG_FIRSTHDR(&msg); c; c = CMSG_NXTHDR(&msg, c)) {
        if (c->cmsg_level != SOL_SOCKET || c->cmsg_type != SCM_RIGHTS) continue;
        int nfd = (int) ((c->cmsg_len - CMSG_LEN(0)) / sizeof(int));
        int *p = (int *) CMSG_DATA(c);
        for (int i = 0; i < nfd; i++) {
            if (count < MAX_FDS) fds[1 + count++] = p[i];
            else close(p[i]);
        }
    }
    fds[0] = count;
    (*env)->SetIntArrayRegion(env, jfds, 0, count + 1, fds);
    return (jint) n;
}

// Sends len bytes of the direct buffer, attaching fds[0..nfds) to the first
// chunk. Returns bytes sent or -errno.
JNIEXPORT jint JNICALL FN(send)(JNIEnv *env, jclass cls, jint fd, jobject jbuf, jint len, jintArray jfds, jint nfds) {
    uint8_t *buf = (*env)->GetDirectBufferAddress(env, jbuf);
    if (!buf) return -EINVAL;
    int fds[MAX_FDS];
    if (nfds > MAX_FDS) return -EINVAL;
    if (nfds > 0) (*env)->GetIntArrayRegion(env, jfds, 0, nfds, fds);
    int sent = 0;
    while (sent < len) {
        struct iovec iov = {.iov_base = buf + sent, .iov_len = (size_t) (len - sent)};
        struct msghdr msg = {.msg_iov = &iov, .msg_iovlen = 1};
        char cbuf[CMSG_SPACE(sizeof(int) * MAX_FDS)];
        if (nfds > 0 && sent == 0) {
            msg.msg_control = cbuf;
            msg.msg_controllen = CMSG_SPACE(sizeof(int) * nfds);
            struct cmsghdr *c = CMSG_FIRSTHDR(&msg);
            c->cmsg_level = SOL_SOCKET;
            c->cmsg_type = SCM_RIGHTS;
            c->cmsg_len = CMSG_LEN(sizeof(int) * nfds);
            memcpy(CMSG_DATA(c), fds, sizeof(int) * nfds);
        }
        ssize_t n = sendmsg(fd, &msg, MSG_NOSIGNAL);
        if (n < 0) {
            if (errno == EINTR) continue;
            return -errno;
        }
        sent += (int) n;
    }
    return sent;
}

JNIEXPORT void JNICALL FN(close)(JNIEnv *env, jclass cls, jint fd) {
    close(fd);
}

JNIEXPORT void JNICALL FN(shutdown)(JNIEnv *env, jclass cls, jint fd) {
    shutdown(fd, SHUT_RDWR);
}

JNIEXPORT jint JNICALL FN(openReadOnly)(JNIEnv *env, jclass cls, jstring jpath) {
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    return fd < 0 ? -errno : fd;
}

JNIEXPORT jlong JNICALL FN(mmap)(JNIEnv *env, jclass cls, jint fd, jint size) {
    if (size <= 0) return 0;
    void *p = mmap(NULL, (size_t) size, PROT_READ, MAP_SHARED, fd, 0);
    return p == MAP_FAILED ? 0 : (jlong) (intptr_t) p;
}

JNIEXPORT void JNICALL FN(munmap)(JNIEnv *env, jclass cls, jlong ptr, jint size) {
    if (ptr) munmap((void *) (intptr_t) ptr, (size_t) size);
}

// The client owns the memory we read (shm pools, dma-bufs) and can shrink or drop it under us:
// such reads raise SIGBUS or SIGSEGV. Both are caught while copying and turned into a skipped
// frame, so a bad client buffer can never kill the whole app.
static __thread sigjmp_buf *fault_jmp;
static __thread volatile int fault_signo;
static __thread volatile void *fault_addr;
static struct sigaction old_fault[NSIG];
static int fault_guard_installed;

static void on_fault(int sig, siginfo_t *info, void *ctx) {
    if (fault_jmp) {
        // Signal handlers may only touch async-signal-safe code: record and leave. Logging from
        // here could deadlock the thread (the log mutex) and freeze rendering.
        fault_signo = sig;
        fault_addr = info ? info->si_addr : NULL;
        siglongjmp(*fault_jmp, 1);
    }
    // Not inside a guarded copy: restore the previous handler and let the crash report normally.
    sigaction(sig, &old_fault[sig], NULL);
    raise(sig);
}

static void install_fault_guard(void) {
    if (fault_guard_installed) return;
    fault_guard_installed = 1;
    const int sigs[] = {SIGSEGV, SIGBUS, SIGILL, SIGFPE};
    for (unsigned i = 0; i < sizeof(sigs) / sizeof(sigs[0]); i++) {
        struct sigaction sa = {0};
        sa.sa_sigaction = on_fault;
        sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
        sigemptyset(&sa.sa_mask);
        sigaction(sigs[i], &sa, &old_fault[sigs[i]]);
    }
}

JNIEXPORT void JNICALL FN(installSigbusGuard)(JNIEnv *env, jclass cls) {
    install_fault_guard();
}

// RGBA with premultiplied alpha. Callers serialize access per store.
typedef struct {
    int width, height;
    int translucent;
    uint32_t px[];
} Store;

JNIEXPORT jlong JNICALL FN(storeAlloc)(JNIEnv *env, jclass cls, jint width, jint height) {
    if (width <= 0 || height <= 0 || width > 16384 || height > 16384) return 0;
    Store *s = calloc(1, sizeof(Store) + (size_t) width * height * 4);
    if (!s) return 0;
    s->width = width;
    s->height = height;
    s->translucent = 1;
    return (jlong) (intptr_t) s;
}

JNIEXPORT void JNICALL FN(storeFree)(JNIEnv *env, jclass cls, jlong ptr) {
    free((void *) (intptr_t) ptr);
}

// wl_shm ARGB8888 / XRGB8888 is 0xAARRGGBB, bytes B,G,R,A in memory; the store wants bytes R,G,B,A (0xAABBGGRR).
static inline uint32_t swizzle_row(uint32_t *restrict d, const uint32_t *restrict s, int n, uint32_t alpha) {
    uint32_t all = 0xff000000u;
    int x = 0;
#if defined(__aarch64__)
    // B,G,R,A -> R,G,B,A, four pixels at a time. Deinterleave/reinterleave the planes
    // instead of a table lookup so channel order is unambiguous.
    const uint32x4_t va = vdupq_n_u32(alpha);
    uint32x4_t vacc = vdupq_n_u32(0xffffffffu);
    for (; x + 4 <= n; x += 4) {
        uint32_t tmp[4];
        uint32x4_t p = vorrq_u32(vld1q_u32(s + x), va);
        vacc = vandq_u32(vacc, p);
        vst1q_u32(tmp, p);
        uint8x16x4_t bgra = vld4q_u8((const uint8_t *) tmp);
        uint8x16x4_t rgba;
        rgba.val[0] = bgra.val[2];
        rgba.val[1] = bgra.val[1];
        rgba.val[2] = bgra.val[0];
        rgba.val[3] = bgra.val[3];
        vst4q_u8((uint8_t *) (d + x), rgba);
    }
    all &= vgetq_lane_u32(vacc, 0) & vgetq_lane_u32(vacc, 1) &
           vgetq_lane_u32(vacc, 2) & vgetq_lane_u32(vacc, 3);
#endif
    for (; x < n; x++) {
        uint32_t p = s[x] | alpha;
        all &= p;
        d[x] = (p & 0xff00ff00u) | ((p & 0xffu) << 16) | ((p >> 16) & 0xffu);
    }
    return all & 0xff000000u;
}

// Copies the given rects (x, y, w, h in buffer pixels) of a shm buffer into
// the store, which has the buffer's size. Returns 0, or -1 if the read faulted.
JNIEXPORT jint JNICALL FN(storeCopy)(JNIEnv *env, jclass cls, jlong shm, jint offset, jint stride, jint format,
                                     jint bufW, jint bufH, jlong store, jintArray jrects, jint count) {
    Store *st = (Store *) (intptr_t) store;
    jint *rects = (*env)->GetIntArrayElements(env, jrects, NULL);
    const uint8_t *src = (const uint8_t *) (intptr_t) shm + offset;
    uint32_t alpha = format == 1 ? 0xff000000u : 0;
    // Never read past the source buffer: a client can send a rect wider or taller than the
    // buffer it accompanies (a mismatch used to fault inside the copy loop).
    const int srcW = min_i(st->width, bufW);
    const int srcH = min_i(st->height, bufH);
    sigjmp_buf jmp;
    int result = 0;
    if (sigsetjmp(jmp, 1) == 0) {
        fault_jmp = &jmp;
        for (int i = 0; i < count; i++) {
            int x0 = max_i(rects[i * 4], 0), y0 = max_i(rects[i * 4 + 1], 0);
            int x1 = min_i(rects[i * 4] + rects[i * 4 + 2], srcW);
            int y1 = min_i(rects[i * 4 + 1] + rects[i * 4 + 3], srcH);
            if (x1 <= x0 || y1 <= y0) continue;
            uint32_t all = 0xff000000u;
            for (int y = y0; y < y1; y++) {
                const uint32_t *s = (const uint32_t *) (src + (size_t) y * stride) + x0;
                all &= swizzle_row(st->px + (size_t) y * st->width + x0, s, x1 - x0, alpha);
            }
            if (all != 0xff000000u) {
                st->translucent = 1;
            } else if (x0 == 0 && y0 == 0 && x1 == st->width && y1 == st->height) {
                st->translucent = 0;
            }
        }
    } else {
        // Logged here, in normal context: the handler itself must stay async-signal-safe.
        static int fault_count;
        int n = __atomic_add_fetch(&fault_count, 1, __ATOMIC_RELAXED);
        if (n <= 20 || (n % 500) == 0) {
            __android_log_print(ANDROID_LOG_WARN, TAG,
                "client buffer fault #%d sig=%d addr=%p offset=%d stride=%d buf=%dx%d store=%dx%d count=%d"
                " rect0=[%d,%d,%d,%d]",
                n, fault_signo, fault_addr, offset, stride, bufW, bufH, st->width, st->height, count,
                count > 0 ? rects[0] : 0, count > 0 ? rects[1] : 0,
                count > 0 ? rects[2] : 0, count > 0 ? rects[3] : 0);
        }
        result = -1;
    }
    fault_jmp = NULL;
    (*env)->ReleaseIntArrayElements(env, jrects, rects, JNI_ABORT);
    return result;
}

// Locking less than the whole window makes Android copy the rest of the frame over from the buffer on screen, a
// full-window memmove that cost more than all our drawing. The caller keeps, per buffer, what that buffer has missed
// since it was last drawn, and repaints just that.
typedef struct {
    ANativeWindow *window;
    ANativeWindow_Buffer buf;
    ARect dirty;
    int locked;
    int translucent;
} Window;

JNIEXPORT jlong JNICALL FN(windowCreate)(JNIEnv *env, jclass cls, jobject surface, jint width, jint height, jboolean translucent) {
    ANativeWindow *w = ANativeWindow_fromSurface(env, surface);
    if (!w) return 0;
    // Opaque unless translucent: we fill every pixel, so SurfaceFlinger needn't blend the window.
    if (ANativeWindow_setBuffersGeometry(w, width, height, translucent ? WINDOW_FORMAT_RGBA_8888 : WINDOW_FORMAT_RGBX_8888) != 0) {
        ANativeWindow_release(w);
        return 0;
    }
    Window *win = calloc(1, sizeof(Window));
    win->window = w;
    win->translucent = translucent;
    return (jlong) (intptr_t) win;
}

JNIEXPORT void JNICALL FN(windowRelease)(JNIEnv *env, jclass cls, jlong ptr) {
    Window *win = (Window *) (intptr_t) ptr;
    if (!win) return;
    if (win->locked) ANativeWindow_unlockAndPost(win->window);
    ANativeWindow_release(win->window);
    free(win);
}

// The address of the locked buffer's pixels, which is all Android tells about which of the window's few buffers this
// is, or 0 if the lock failed. Nothing may be drawn before windowClear.
JNIEXPORT jlong JNICALL FN(windowBegin)(JNIEnv *env, jclass cls, jlong ptr) {
    Window *win = (Window *) (intptr_t) ptr;
    if (ANativeWindow_lock(win->window, &win->buf, NULL) != 0) return 0;
    win->locked = 1;
    win->dirty = (ARect) {0, 0, 0, 0};
    return (jlong) (intptr_t) win->buf.bits;
}

// A fingerprint of the locked buffer, taken after drawing and again at its next lock, tells a buffer that still holds
// our last frame from another one that Android has since put at the same address. (A new buffer is zeroed and an
// opaque window has alpha 255 everywhere, so those never match; a translucent window whose samples are all fully
// transparent is the one case it can't tell.)
JNIEXPORT jlong JNICALL FN(windowCanary)(JNIEnv *env, jclass cls, jlong ptr) {
    Window *win = (Window *) (intptr_t) ptr;
    if (!win->locked) return 0;
    const ANativeWindow_Buffer *b = &win->buf;
    uint64_t h = 0xcbf29ce484222325ull;
    const uint32_t geometry[] = {(uint32_t) b->width, (uint32_t) b->height, (uint32_t) b->stride, (uint32_t) b->format};
    for (int i = 0; i < 4; i++) h = (h ^ geometry[i]) * 0x100000001b3ull;
    const uint32_t *px = b->bits;
    for (int j = 0; j < 4; j++) {
        const uint32_t *row = px + (size_t) (b->height * (2 * j + 1) / 8) * b->stride;
        for (int i = 0; i < 4; i++) h = (h ^ row[b->width * (2 * i + 1) / 8]) * 0x100000001b3ull;
    }
    return (jlong) h;
}

// Blits are clipped to rect (left, top, right, bottom). background is 0xAARRGGBB, whose alpha only a translucent
// window keeps.
JNIEXPORT void JNICALL FN(windowClear)(JNIEnv *env, jclass cls, jlong ptr, jintArray jrect, jint background) {
    Window *win = (Window *) (intptr_t) ptr;
    if (!win->locked) return;
    jint d[4];
    (*env)->GetIntArrayRegion(env, jrect, 0, 4, d);
    ARect r = {.left = max_i(d[0], 0), .top = max_i(d[1], 0), .right = min_i(d[2], win->buf.width), .bottom = min_i(d[3], win->buf.height)};
    win->dirty = r;

    uint32_t bg = (uint32_t) background;
    uint32_t fill = 0xff000000u | ((bg & 0xffu) << 16) | (bg & 0xff00u) | ((bg >> 16) & 0xffu);
    if (win->translucent) {
        uint32_t a = bg >> 24;
        uint32_t rb = ((fill & 0x00ff00ffu) * a + 0x00800080u) >> 8 & 0x00ff00ffu;
        uint32_t g = ((fill & 0x0000ff00u) * a + 0x00008000u) >> 8 & 0x0000ff00u;
        fill = (a << 24) | rb | g;
    }
    uint32_t *px = win->buf.bits;
    for (int y = r.top; y < r.bottom; y++) {
        uint32_t *row = px + (size_t) y * win->buf.stride;
        for (int x = r.left; x < r.right; x++) row[x] = fill;
    }
}

typedef struct {
    Window *win;
    Store *st;
    int x0, x1, y0, y1, dx, dy, dw;
    int opaque, scaled;
    uint32_t sx, sy;
} BlitJob;

static void blit_rows(BlitJob *j) {
    Window *win = j->win;
    Store *st = j->st;
    uint32_t *px = win->buf.bits;
    for (int y = j->y0; y < j->y1; y++) {
        int srcY = j->scaled ? (int) (((uint32_t) (y - j->dy) * j->sy) >> 16) : y - j->dy;
        const uint32_t *src = st->px + (size_t) srcY * st->width;
        uint32_t *dst = px + (size_t) y * win->buf.stride;
        if (!j->scaled && j->opaque) {
            memcpy(dst + j->x0, src + (j->x0 - j->dx), (size_t) (j->x1 - j->x0) * 4);
            continue;
        }
        int x = j->x0;
#if defined(__aarch64__)
        if (!j->scaled && !j->opaque) {
            const uint8x16_t alpha_idx = {3, 3, 3, 3, 7, 7, 7, 7, 11, 11, 11, 11, 15, 15, 15, 15};
            const uint8x16_t opaque_alpha = {0, 0, 0, 255, 0, 0, 0, 255, 0, 0, 0, 255, 0, 0, 0, 255};
            for (; x + 4 <= j->x1;) {
                const uint32_t *sp = src + (x - j->dx);
                uint8x16_t vs = vld1q_u8((const uint8_t *) sp);
                uint8x16_t va = vqtbl1q_u8(alpha_idx, vs);
                if (vminvq_u8(va) == 255) {
                    memcpy(dst + x, sp, 16);
                    x += 4;
                    continue;
                }
                uint8x16_t vd = vld1q_u8((uint8_t *) (dst + x));
                uint8x16_t vk = vsubq_u8(vdupq_n_u8(255), va);
                uint16x8_t lo = vaddq_u16(vmull_u8(vget_low_u8(vd), vget_low_u8(vk)), vdupq_n_u16(128));
                uint16x8_t hi = vaddq_u16(vmull_u8(vget_high_u8(vd), vget_high_u8(vk)), vdupq_n_u16(128));
                uint8x16_t kb = vcombine_u8(vshrn_n_u16(lo, 8), vshrn_n_u16(hi, 8));
                uint8x16_t res = vqaddq_u8(vs, kb);
                if (!win->translucent) res = vorrq_u8(res, opaque_alpha);
                vst1q_u8((uint8_t *) (dst + x), res);
                x += 4;
            }
        }
#endif
        for (; x < j->x1;) {
            if (!j->scaled) {
                int end = x;
                while (end < j->x1 && src[end - j->dx] >= 0xff000000u) end++;
                if (end > x) {
                    memcpy(dst + x, src + (x - j->dx), (size_t) (end - x) * 4);
                    x = end;
                    continue;
                }
            }
            uint32_t s = src[j->scaled ? (int) (((uint32_t) (x - j->dx) * j->sx) >> 16) : x - j->dx];
            uint32_t a = s >> 24;
            if (j->opaque || a == 255) {
                dst[x] = s;
            } else if (a != 0 && win->translucent) {
                uint32_t d = dst[x], k = 255 - a;
                uint32_t rb = ((d & 0x00ff00ffu) * k + 0x00800080u) >> 8 & 0x00ff00ffu;
                uint32_t ag = (((d >> 8) & 0x00ff00ffu) * k + 0x00800080u) >> 8 & 0x00ff00ffu;
                dst[x] = s + rb + (ag << 8);
            } else if (a != 0) {
                uint32_t d = dst[x], k = 255 - a;
                uint32_t rb = ((d & 0x00ff00ffu) * k + 0x00800080u) >> 8 & 0x00ff00ffu;
                uint32_t g = ((d & 0x0000ff00u) * k + 0x00008000u) >> 8 & 0x0000ff00u;
                dst[x] = 0xff000000u | ((s & 0x00ffffffu) + rb + g);
            }
            x++;
        }
    }
}

// Persistent workers for large blits: creating four pthreads per frame cost more
// than the blit itself. Three workers plus the calling render thread split the rows;
// the pool is initialized once and reused for the lifetime of the process.
enum { BLIT_POOL_WORKERS = 3 };

typedef struct {
    pthread_mutex_t call_mu;
    pthread_mutex_t mu;
    pthread_cond_t start_cond;
    pthread_cond_t done_cond;
    unsigned long generation;
    int pending;
    int worker_ok[BLIT_POOL_WORKERS];
    BlitJob jobs[BLIT_POOL_WORKERS];
} BlitPool;

static BlitPool blit_pool = {
    .call_mu = PTHREAD_MUTEX_INITIALIZER,
    .mu = PTHREAD_MUTEX_INITIALIZER,
    .start_cond = PTHREAD_COND_INITIALIZER,
    .done_cond = PTHREAD_COND_INITIALIZER,
};

static void *blit_pool_worker(void *arg) {
    int idx = (int) (intptr_t) arg;
    unsigned long seen = 0;
    pthread_mutex_lock(&blit_pool.mu);
    for (;;) {
        while (blit_pool.generation == seen) {
            pthread_cond_wait(&blit_pool.start_cond, &blit_pool.mu);
        }
        seen = blit_pool.generation;
        BlitJob job = blit_pool.jobs[idx];
        pthread_mutex_unlock(&blit_pool.mu);
        blit_rows(&job);
        pthread_mutex_lock(&blit_pool.mu);
        if (--blit_pool.pending == 0) pthread_cond_signal(&blit_pool.done_cond);
    }
    return NULL;
}

static void blit_pool_init(void) {
    pthread_attr_t attr;
    pthread_attr_init(&attr);
    pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
    for (int i = 0; i < BLIT_POOL_WORKERS; i++) {
        pthread_t t;
        blit_pool.worker_ok[i] = pthread_create(&t, &attr, blit_pool_worker, (void *) (intptr_t) i) == 0;
    }
    pthread_attr_destroy(&attr);
}

static pthread_once_t blit_pool_once = PTHREAD_ONCE_INIT;

JNIEXPORT void JNICALL FN(windowBlit)(JNIEnv *env, jclass cls, jlong ptr, jlong store, jint dx, jint dy, jint dw, jint dh,
                                      jboolean opaque) {
    Window *win = (Window *) (intptr_t) ptr;
    Store *st = (Store *) (intptr_t) store;
    if (!win->locked || !st || dw <= 0 || dh <= 0) return;
    int x0 = max_i(dx, win->dirty.left), y0 = max_i(dy, win->dirty.top);
    int x1 = min_i(dx + dw, win->dirty.right), y1 = min_i(dy + dh, win->dirty.bottom);
    if (x0 >= x1 || y0 >= y1) return;

    BlitJob job = {
        .win = win, .st = st,
        .x0 = x0, .x1 = x1, .y0 = y0, .y1 = y1,
        .dx = dx, .dy = dy, .dw = dw,
        .opaque = opaque || !st->translucent,
        .scaled = dw != st->width || dh != st->height,
        .sx = ((uint32_t) st->width << 16) / (uint32_t) dw,
        .sy = ((uint32_t) st->height << 16) / (uint32_t) dh,
    };

    int rows = y1 - y0;
    if (rows >= 16 && (x1 - x0) >= 256) {
        pthread_once(&blit_pool_once, blit_pool_init);
        pthread_mutex_lock(&blit_pool.call_mu);
        pthread_mutex_lock(&blit_pool.mu);
        int nw = 0;
        int ids[BLIT_POOL_WORKERS];
        for (int i = 0; i < BLIT_POOL_WORKERS; i++) {
            if (blit_pool.worker_ok[i]) ids[nw++] = i;
        }
        if (nw > 0) {
            int chunks = nw + 1;
            for (int k = 0; k < nw; k++) {
                BlitJob j = job;
                j.y0 = y0 + rows * k / chunks;
                j.y1 = y0 + rows * (k + 1) / chunks;
                blit_pool.jobs[ids[k]] = j;
            }
            blit_pool.pending = nw;
            blit_pool.generation++;
            pthread_cond_broadcast(&blit_pool.start_cond);
            pthread_mutex_unlock(&blit_pool.mu);

            BlitJob last = job;
            last.y0 = y0 + rows * nw / chunks;
            last.y1 = y1;
            blit_rows(&last);

            pthread_mutex_lock(&blit_pool.mu);
            while (blit_pool.pending > 0) pthread_cond_wait(&blit_pool.done_cond, &blit_pool.mu);
            pthread_mutex_unlock(&blit_pool.mu);
            pthread_mutex_unlock(&blit_pool.call_mu);
            return;
        }
        pthread_mutex_unlock(&blit_pool.mu);
        pthread_mutex_unlock(&blit_pool.call_mu);
    }
    blit_rows(&job);
}

JNIEXPORT void JNICALL FN(windowEnd)(JNIEnv *env, jclass cls, jlong ptr) {
    Window *win = (Window *) (intptr_t) ptr;
    if (!win->locked) return;
    win->locked = 0;
    ANativeWindow_unlockAndPost(win->window);
}
