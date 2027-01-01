#include "gl_loader.hpp"

#include <dirent.h>
#include <dlfcn.h>
#include <unistd.h>

#include <cstdlib>
#include <string>
#include <vector>

namespace pgl {
namespace {

std::string g_egl, g_gles, g_error;
void* g_egl_lib = nullptr;
void* g_gles_lib = nullptr;

bool there(const std::string& path) {
    return !path.empty() && access(path.c_str(), R_OK) == 0;
}

std::string folder(const std::string& path) {
    const size_t at = path.rfind('/');
    return at == std::string::npos ? std::string() : path.substr(0, at + 1);
}

// The libEGL_freedreno.so that sits beside the program, if it is there.
std::string beside_self(const char* name) {
    char buf[4096];
    const ssize_t n = readlink("/proc/self/exe", buf, sizeof(buf) - 1);
    if (n <= 0) return {};
    buf[n] = 0;
    return folder(buf) + name;
}

// Mesa's libEGL asks for libGLESv2.so: its companion has the same name with freedreno in it, and the SONAME inside
// is the plain one. Loading the companion first with RTLD_GLOBAL gives libEGL the driver of this build, not the
// phone's own OpenGL ES.
std::string companion(const std::string& egl) {
    const size_t at = egl.rfind("libEGL");
    if (at == std::string::npos) return {};
    std::string path = egl.substr(0, at) + "libGLESv2" + egl.substr(at + 6);
    return there(path) ? path : std::string();
}

void* symbol(void* lib, const char* name) {
    return lib ? dlsym(lib, name) : nullptr;
}

}  // namespace

bool load(const char* driver) {
    g_error.clear();
    std::string egl_path;
    if (driver && *driver) egl_path = driver;
    else if (const char* env = getenv("POCKETNT_GL_DRIVER"); env && *env) egl_path = env;
    std::string gles_path;
    if (!egl_path.empty()) {
        gles_path = companion(egl_path);
        if (gles_path.empty()) {
            g_error = "no libGLESv2 beside " + egl_path;
            return false;
        }
    } else {
        // Freedreno beside the program: its OpenGL ES driver, for Adreno GPUs whose own is too old.
        const std::string f_egl = beside_self("libEGL_freedreno.so");
        if (there(f_egl)) {
            const std::string f_gles = beside_self("libGLESv2_freedreno.so");
            if (there(f_gles)) {
                egl_path = f_egl;
                gles_path = f_gles;
            }
        }
        if (egl_path.empty()) {
            egl_path = "libEGL.so";
            gles_path = "libGLESv2.so";
        }
    }

    const bool freedreno = egl_path.find("freedreno") != std::string::npos || gles_path.find("freedreno") != std::string::npos;
    // A freedreno build: the GLES library goes first, so that libEGL's NEEDED libGLESv2.so is that one.
    if (freedreno) {
        g_gles_lib = dlopen(gles_path.c_str(), RTLD_NOW | RTLD_GLOBAL);
        if (!g_gles_lib) {
            g_error = std::string("cannot load ") + gles_path + ": " + (dlerror() ? dlerror() : "unknown");
            return false;
        }
        g_egl_lib = dlopen(egl_path.c_str(), RTLD_NOW | RTLD_LOCAL);
    } else {
        g_egl_lib = dlopen(egl_path.c_str(), RTLD_NOW | RTLD_LOCAL);
        g_gles_lib = dlopen(gles_path.c_str(), RTLD_NOW | RTLD_LOCAL);
    }
    if (!g_egl_lib) {
        g_error = std::string("cannot load ") + egl_path + ": " + (dlerror() ? dlerror() : "unknown");
        return false;
    }
    if (!g_gles_lib) g_gles_lib = dlopen(gles_path.c_str(), RTLD_NOW | RTLD_GLOBAL);

#define X(name) name = reinterpret_cast<decltype(name)>(symbol(g_egl_lib, #name));
    PGL_EGL_FUNCS(X)
#undef X
#define X(name) name = reinterpret_cast<decltype(name)>(symbol(g_gles_lib, #name)); \
    if (!name && eglGetProcAddress) name = reinterpret_cast<decltype(name)>(eglGetProcAddress(#name));
    PGL_GL_FUNCS(X)
#undef X

    if (!eglGetDisplay || !eglInitialize || !glCreateShader || !glGetString) {
        g_error = std::string("missing EGL/GL symbols in ") + egl_path;
        return false;
    }
    g_egl = egl_path;
    g_gles = gles_path;
    return true;
}

const char* egl_library() { return g_egl.c_str(); }
const char* gles_library() { return g_gles.c_str(); }
const char* error() { return g_error.c_str(); }

GlInspect inspect_gl(const char* driver) {
    GlInspect out;
    std::string path;
    if (driver && *driver) path = driver;
    else if (const char* env = getenv("POCKETNT_GL_DRIVER"); env && *env) path = env;
    if (path.empty()) path = beside_self("libGL.so.1");
    out.driver = path;
    if (!there(path)) {
        out.error = "not there: " + path;
        return out;
    }
    // Mesa's libGL needs its libgallium: the copy beside it goes first, with RTLD_GLOBAL, by its SONAME.
    const std::string dir = folder(path);
    if (DIR* d = opendir(dir.c_str())) {
        std::vector<std::string> galliums;
        for (dirent* e; (e = readdir(d)) != nullptr; ) {
            const std::string name = e->d_name;
            if (name.rfind("libgallium", 0) == 0 && name.size() > 3 && name.substr(name.size() - 3) == ".so") galliums.push_back(name);
        }
        closedir(d);
        for (const std::string& name : galliums) {
            if (dlopen((dir + name).c_str(), RTLD_NOW | RTLD_GLOBAL)) out.gallium = name;
        }
    }
    void* lib = dlopen(path.c_str(), RTLD_NOW | RTLD_GLOBAL);
    if (!lib) {
        const char* why = dlerror();
        out.error = why ? why : "unknown";
        return out;
    }
    out.loaded = true;
    static const char* const want[] = {
        "glGetString", "glGetStringi", "glGenVertexArrays", "glCreateBuffers", "glDispatchCompute",
        "glCopyBufferSubData", "glBindTextureUnit", "glClipControl", "glNamedBufferStorage",
        "glTextureStorage2D", "glFenceSync", "glSpecializeShader", "glMemoryBarrier", "glDrawArraysIndirect",
    };
    for (const char* name : want) {
        ++out.total;
        if (dlsym(lib, name)) ++out.symbols;
    }
    return out;
}

}  // namespace pgl
