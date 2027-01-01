// Loads EGL and OpenGL ES at run time, from the library chosen when pntgl starts: the phone's own drivers, or
// Mesa's Gallium freedreno driver (libEGL_freedreno.so with libGLESv2_freedreno.so beside it) for Adreno GPUs whose
// own OpenGL ES driver is too old. Every EGL and GL function that pntgl uses is a pointer that pgl::load() fills.
//
//   POCKETNT_GL_DRIVER=/path/libEGL_freedreno.so   the EGL library (its GLESv2 companion is beside it)
//   (nothing)                                      freedreno beside pntgl if it is there, else the system drivers
#pragma once

#include <string>

#include <EGL/egl.h>
#include <GLES3/gl3.h>

#define PGL_EGL_FUNCS(X)                                                                                     \
    X(eglGetDisplay) X(eglInitialize) X(eglBindAPI) X(eglChooseConfig) X(eglCreatePbufferSurface)             \
    X(eglCreateContext) X(eglMakeCurrent) X(eglDestroyContext) X(eglDestroySurface) X(eglTerminate)           \
    X(eglGetProcAddress)

#define PGL_GL_FUNCS(X)                                                                                      \
    X(glCreateShader) X(glShaderSource) X(glCompileShader) X(glGetShaderiv) X(glGetShaderInfoLog)              \
    X(glDeleteShader) X(glCreateProgram) X(glAttachShader) X(glLinkProgram) X(glGetProgramiv)                 \
    X(glGetProgramInfoLog) X(glDeleteProgram) X(glGenVertexArrays) X(glBindVertexArray) X(glViewport)         \
    X(glClearColor) X(glClear) X(glUseProgram) X(glDrawArrays) X(glFinish) X(glReadPixels)                    \
    X(glDeleteVertexArrays) X(glGetError) X(glGetString) X(glGetIntegerv) X(glGetUniformBlockIndex)           \
    X(glUniformBlockBinding) X(glGenBuffers) X(glBindBuffer) X(glBufferData) X(glBindBufferBase)              \
    X(glGenTextures) X(glBindTexture) X(glTexParameteri) X(glTexImage2D) X(glEnableVertexAttribArray)         \
    X(glVertexAttribPointer) X(glBindAttribLocation) X(glGetUniformLocation) X(glUniform1i) X(glDeleteBuffers)       \
    X(glDeleteTextures)

namespace pgl {

#define X(name) inline decltype(&::name) name = nullptr;
PGL_EGL_FUNCS(X)
PGL_GL_FUNCS(X)
#undef X

// driver: the EGL library to load; nullptr takes POCKETNT_GL_DRIVER, then freedreno beside the program, then system.
bool load(const char* driver = nullptr);
const char* egl_library();   // the file that was loaded for EGL
const char* gles_library();  // the file of OpenGL ES
const char* error();         // why the last load() failed

// A desktop OpenGL driver, as Winlator's DRI3 zips carry it: libGL.so.1 with libgallium-beside it. Loads both
// without a context and says whether it loaded, which libgallium went first, and how many GL 4.6 symbols are there.
struct GlInspect {
    std::string driver, gallium, error;
    bool loaded = false;
    int symbols = 0, total = 0;
};
GlInspect inspect_gl(const char* driver = nullptr);

}  // namespace pgl

// The names in the rest of pntgl reach the pointers above.
#define eglGetDisplay pgl::eglGetDisplay
#define eglInitialize pgl::eglInitialize
#define eglBindAPI pgl::eglBindAPI
#define eglChooseConfig pgl::eglChooseConfig
#define eglCreatePbufferSurface pgl::eglCreatePbufferSurface
#define eglCreateContext pgl::eglCreateContext
#define eglMakeCurrent pgl::eglMakeCurrent
#define eglDestroyContext pgl::eglDestroyContext
#define eglDestroySurface pgl::eglDestroySurface
#define eglTerminate pgl::eglTerminate
#define eglGetProcAddress pgl::eglGetProcAddress
#define glCreateShader pgl::glCreateShader
#define glShaderSource pgl::glShaderSource
#define glCompileShader pgl::glCompileShader
#define glGetShaderiv pgl::glGetShaderiv
#define glGetShaderInfoLog pgl::glGetShaderInfoLog
#define glDeleteShader pgl::glDeleteShader
#define glCreateProgram pgl::glCreateProgram
#define glAttachShader pgl::glAttachShader
#define glLinkProgram pgl::glLinkProgram
#define glGetProgramiv pgl::glGetProgramiv
#define glGetProgramInfoLog pgl::glGetProgramInfoLog
#define glDeleteProgram pgl::glDeleteProgram
#define glGenVertexArrays pgl::glGenVertexArrays
#define glBindVertexArray pgl::glBindVertexArray
#define glViewport pgl::glViewport
#define glClearColor pgl::glClearColor
#define glClear pgl::glClear
#define glUseProgram pgl::glUseProgram
#define glDrawArrays pgl::glDrawArrays
#define glFinish pgl::glFinish
#define glReadPixels pgl::glReadPixels
#define glDeleteVertexArrays pgl::glDeleteVertexArrays
#define glGetError pgl::glGetError
#define glGetString pgl::glGetString
#define glGetIntegerv pgl::glGetIntegerv
#define glGetUniformBlockIndex pgl::glGetUniformBlockIndex
#define glUniformBlockBinding pgl::glUniformBlockBinding
#define glGenBuffers pgl::glGenBuffers
#define glBindBuffer pgl::glBindBuffer
#define glBufferData pgl::glBufferData
#define glBindBufferBase pgl::glBindBufferBase
#define glGenTextures pgl::glGenTextures
#define glBindTexture pgl::glBindTexture
#define glTexParameteri pgl::glTexParameteri
#define glTexImage2D pgl::glTexImage2D
#define glEnableVertexAttribArray pgl::glEnableVertexAttribArray
#define glVertexAttribPointer pgl::glVertexAttribPointer
#define glBindAttribLocation pgl::glBindAttribLocation
#define glGetUniformLocation pgl::glGetUniformLocation
#define glUniform1i pgl::glUniform1i
#define glDeleteBuffers pgl::glDeleteBuffers
#define glDeleteTextures pgl::glDeleteTextures
