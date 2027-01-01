// The app's side of direct present (kernel/src/win32k/host.cpp describes the protocol; the Vulkan backend draws
// straight into the Android buffers). A window's view gives its Surface; the helper shows each buffer the kernel
// sends on its surface as a GL texture: the pixels stay on the GPU and never pass through the app's Bitmap or the
// Windows window's memory.
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES2/gl2.h>
#include <GLES2/gl2ext.h>
#include <android/hardware_buffer.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define MAX_SLOTS 8

static const char kVertex[] =
    "attribute vec2 pos;\n"
    "attribute vec2 uv;\n"
    "varying vec2 vUV;\n"
    "void main() { vUV = uv; gl_Position = vec4(pos, 0.0, 1.0); }\n";
static const char kFragment[] =
    "#extension GL_OES_EGL_image_external : require\n"
    "precision mediump float;\n"
    "varying vec2 vUV;\n"
    "uniform samplerExternalOES tex;\n"
    "void main() { gl_FragColor = texture2D(tex, vUV); }\n";

typedef struct {
    ANativeWindow* window;
    EGLDisplay display;
    EGLSurface surface;
    EGLContext context;
    GLuint program, tex;
    GLint pos, uv, sampler;
    int sock;  // our own descriptor of the direct connection
    int ready;
    int count;
} Direct;

static GLuint compile(GLenum type, const char* src) {
    GLuint s = glCreateShader(type);
    if (!s) return 0;
    glShaderSource(s, 1, &src, NULL);
    glCompileShader(s);
    GLint ok = 0;
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        glDeleteShader(s);
        return 0;
    }
    return s;
}

static int ensure_egl(Direct* d) {
    if (d->ready) return 1;
    if (!d->window) return 0;
    d->display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (d->display == EGL_NO_DISPLAY || !eglInitialize(d->display, NULL, NULL)) return 0;
    const EGLint cfg_attr[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
                               EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
                               EGL_NONE};
    EGLConfig cfg;
    EGLint n = 0;
    if (!eglChooseConfig(d->display, cfg_attr, &cfg, 1, &n) || n < 1) return 0;
    d->surface = eglCreateWindowSurface(d->display, cfg, d->window, NULL);
    if (d->surface == EGL_NO_SURFACE) return 0;
    const EGLint ctx_attr[] = {EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE};
    d->context = eglCreateContext(d->display, cfg, EGL_NO_CONTEXT, ctx_attr);
    if (d->context == EGL_NO_CONTEXT) return 0;
    if (!eglMakeCurrent(d->display, d->surface, d->surface, d->context)) return 0;
    GLuint vs = compile(GL_VERTEX_SHADER, kVertex), fs = compile(GL_FRAGMENT_SHADER, kFragment);
    if (!vs || !fs) return 0;
    d->program = glCreateProgram();
    if (!d->program) return 0;
    glAttachShader(d->program, vs);
    glAttachShader(d->program, fs);
    glBindAttribLocation(d->program, 0, "pos");
    glBindAttribLocation(d->program, 1, "uv");
    glLinkProgram(d->program);
    glDeleteShader(vs);
    glDeleteShader(fs);
    GLint ok = 0;
    glGetProgramiv(d->program, GL_LINK_STATUS, &ok);
    if (!ok) return 0;
    d->pos = glGetAttribLocation(d->program, "pos");
    d->uv = glGetAttribLocation(d->program, "uv");
    d->sampler = glGetUniformLocation(d->program, "tex");
    glGenTextures(1, &d->tex);
    glBindTexture(GL_TEXTURE_EXTERNAL_OES, d->tex);
    glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    d->ready = 1;
    return 1;
}

JNIEXPORT jlong JNICALL Java_com_pocketnt_app_DirectScreen_nativeOpen(JNIEnv* env, jclass cls, jobject surface) {
    (void)cls;
    ANativeWindow* w = ANativeWindow_fromSurface(env, surface);
    if (!w) return 0;
    Direct* d = calloc(1, sizeof *d);
    if (!d) {
        ANativeWindow_release(w);
        return 0;
    }
    d->window = w;
    d->sock = -1;
    d->display = EGL_NO_DISPLAY;
    d->surface = EGL_NO_SURFACE;
    d->context = EGL_NO_CONTEXT;
    return (jlong)(intptr_t)d;
}

JNIEXPORT void JNICALL Java_com_pocketnt_app_DirectScreen_nativeClose(JNIEnv* env, jclass cls, jlong p) {
    (void)env;
    (void)cls;
    Direct* d = (Direct*)(intptr_t)p;
    if (!d) return;
    if (d->ready) {
        eglMakeCurrent(d->display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (d->tex) glDeleteTextures(1, &d->tex);
        if (d->program) glDeleteProgram(d->program);
        eglDestroySurface(d->display, d->surface);
        eglDestroyContext(d->display, d->context);
        eglTerminate(d->display);
    }
    if (d->sock >= 0) close(d->sock);
    if (d->window) ANativeWindow_release(d->window);
    free(d);
}

JNIEXPORT jint JNICALL Java_com_pocketnt_app_DirectScreen_nativeConfigure(JNIEnv* env, jclass cls, jlong p, jint w, jint h,
                                                                         jint count, jint fd) {
    (void)env;
    (void)cls;
    Direct* d = (Direct*)(intptr_t)p;
    if (!d || w <= 0 || h <= 0 || count <= 0 || count > MAX_SLOTS || fd < 0) return 0;
    d->count = count;
    if (d->sock >= 0) {
        close(d->sock);
        d->sock = -1;
    }
    d->sock = dup(fd);
    if (d->sock < 0) return 0;
    return ensure_egl(d) ? 1 : 0;
}

JNIEXPORT jint JNICALL Java_com_pocketnt_app_DirectScreen_nativeShow(JNIEnv* env, jclass cls, jlong p) {
    (void)env;
    (void)cls;
    Direct* d = (Direct*)(intptr_t)p;
    if (!d || !d->ready || d->sock < 0) return 0;
    AHardwareBuffer* b = NULL;
    if (AHardwareBuffer_recvHandleFromUnixSocket(d->sock, &b) != 0 || !b) return 0;
    PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC get_client =
        (PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC)eglGetProcAddress("eglGetNativeClientBufferANDROID");
    PFNEGLCREATEIMAGEKHRPROC create_image =
        (PFNEGLCREATEIMAGEKHRPROC)eglGetProcAddress("eglCreateImageKHR");
    PFNEGLDESTROYIMAGEKHRPROC destroy_image =
        (PFNEGLDESTROYIMAGEKHRPROC)eglGetProcAddress("eglDestroyImageKHR");
    PFNGLEGLIMAGETARGETTEXTURE2DOESPROC target =
        (PFNGLEGLIMAGETARGETTEXTURE2DOESPROC)eglGetProcAddress("glEGLImageTargetTexture2DOES");
    if (!get_client || !create_image || !destroy_image || !target) {
        AHardwareBuffer_release(b);
        return 0;
    }
    EGLClientBuffer client = get_client(b);
    if (!client) {
        AHardwareBuffer_release(b);
        return 0;
    }
    EGLImageKHR image = create_image(d->display, EGL_NO_CONTEXT, EGL_NATIVE_BUFFER_ANDROID, client, NULL);
    if (image == EGL_NO_IMAGE_KHR) {
        AHardwareBuffer_release(b);
        return 0;
    }
    static const GLfloat verts[] = {-1.0f, -1.0f, 0.0f, 1.0f, 1.0f, -1.0f, 1.0f, 1.0f,
                                    -1.0f, 1.0f,  0.0f, 0.0f, 1.0f, 1.0f,  1.0f, 0.0f};
    eglMakeCurrent(d->display, d->surface, d->surface, d->context);
    glViewport(0, 0, ANativeWindow_getWidth(d->window), ANativeWindow_getHeight(d->window));
    glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT);
    glUseProgram(d->program);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_EXTERNAL_OES, d->tex);
    target(GL_TEXTURE_EXTERNAL_OES, image);
    glUniform1i(d->sampler, 0);
    glEnableVertexAttribArray(d->pos);
    glVertexAttribPointer(d->pos, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(GLfloat), verts);
    glEnableVertexAttribArray(d->uv);
    glVertexAttribPointer(d->uv, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(GLfloat), verts + 2);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glFinish();  // the buffer is not read again after this: the kernel may draw into it as soon as we say so
    glDisableVertexAttribArray(d->pos);
    glDisableVertexAttribArray(d->uv);
    glBindTexture(GL_TEXTURE_EXTERNAL_OES, 0);
    destroy_image(d->display, image);
    AHardwareBuffer_release(b);
    return eglSwapBuffers(d->display, d->surface) ? 1 : 0;
}
