// What pntgl says goes to a file in the Windows profile, so that the app's report can show it:
// C:\Users\user\AppData\Local\PocketNT\pntgl.log. With POCKETNT_GL_LOG=1 it also writes details.
#include "gl.hpp"

#include "../common/protocol.hpp"
#include "../common/vk_protocol.hpp"

#include <stdarg.h>
#include <stdio.h>
#include <string.h>

namespace gl {

namespace {

SRWLOCK lock = SRWLOCK_INIT;
HANDLE file = INVALID_HANDLE_VALUE;
bool tried = false;
int verbose = -1;
int notes = 0;
thread_local const char* ring[32] = {};
thread_local unsigned ring_at = 0;
constexpr int kMaxNotes = 8000;

void make_dir(const WCHAR* dir) {
    WCHAR at[MAX_PATH];
    const size_t n = wcslen(dir);
    if (n >= MAX_PATH) return;
    wcscpy(at, dir);
    for (size_t i = 3; at[i]; ++i) {
        if (at[i] == L'\\' || at[i] == L'/') {
            const WCHAR c = at[i];
            at[i] = 0;
            CreateDirectoryW(at, nullptr);
            at[i] = c;
        }
    }
    CreateDirectoryW(at, nullptr);
}

void ensure_open() {
    if (tried) return;
    tried = true;
    WCHAR dir[MAX_PATH] = L"C:\\Users\\user\\AppData\\Local";
    const DWORD n = GetEnvironmentVariableW(L"LOCALAPPDATA", dir, MAX_PATH);
    (void)n;
    const size_t len = wcslen(dir);
    if (len == 0 || len + 32 >= MAX_PATH) wcscpy(dir, L"C:\\Users\\user\\AppData\\Local");
    if (dir[wcslen(dir) - 1] == L'\\') dir[wcslen(dir) - 1] = 0;
    wcscat(dir, L"\\PocketNT");
    make_dir(dir);
    wcscat(dir, L"\\pntgl.log");
    file = CreateFileW(dir, FILE_APPEND_DATA | SYNCHRONIZE, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
                       nullptr, OPEN_ALWAYS, FILE_ATTRIBUTE_NORMAL, nullptr);
}

void append(const char* s) {
    AcquireSRWLockExclusive(&lock);
    ensure_open();
    if (file != INVALID_HANDLE_VALUE) {
        DWORD wrote = 0;
        WriteFile(file, s, DWORD(strlen(s)), &wrote, nullptr);
    }
    ReleaseSRWLockExclusive(&lock);
}

// Also into the kernel's log, where the phone's report shows it beside everything else: a program that fails to
// start often cannot be asked for its own file. It is the same escape the Vulkan ICD uses.
void tell_kernel(const char* text) {
    struct KmtEscape {  // D3DKMT_ESCAPE
        UINT adapter, device, type, flags;
        void* data;
        UINT size, context;
    };
    using Fn = LONG(WINAPI*)(const KmtEscape*);
    static Fn fn = nullptr;
    static bool looked = false;
    if (!looked) {
        looked = true;
        HMODULE gdi = GetModuleHandleW(L"gdi32.dll");
        if (!gdi) gdi = LoadLibraryW(L"gdi32.dll");
        if (gdi) fn = reinterpret_cast<Fn>(reinterpret_cast<void*>(GetProcAddress(gdi, "D3DKMTEscape")));
    }
    if (!fn) return;
    char line[780];
    snprintf(line, sizeof line, "[pntgl] %s", text);
    pntvk::Escape e{};
    e.magic = pntvk::Escape::kMagic;
    e.op = pntvk::Escape::Trace;
    e.a = static_cast<pntvk::u32>(strlen(line));
    e.p = static_cast<pntvk::u64>(reinterpret_cast<uintptr_t>(line));
    KmtEscape k{gpu::kGpuAdapter, 0, 0, 0, &e, sizeof e, 0};
    (void)fn(&k);
}

bool loud() {
    if (verbose < 0) {
        WCHAR b[8] = {};
        const DWORD n = GetEnvironmentVariableW(L"POCKETNT_GL_LOG", b, 8);
        verbose = (n > 0 && n < 8 && b[0] != 0 && b[0] != L'0') ? 1 : 0;
    }
    return verbose != 0;
}

}  // namespace

void say(const char* f, ...) {
    char b[700];
    va_list a;
    va_start(a, f);
    vsnprintf(b, sizeof b, f, a);
    va_end(a);
    char line[740];
    snprintf(line, sizeof line, "%lu %s\r\n", (unsigned long)GetTickCount(), b);
    append(line);
    OutputDebugStringA(b);
    tell_kernel(b);
}

void calls(const char* name) { ring[ring_at++ & 31] = name; }

// The file and the offset inside it that an address belongs to: a refusal that says who asked is worth ten that do not.
const char* who(void* addr) {
    static thread_local char out[300];
    if (!addr) return "?";
    MEMORY_BASIC_INFORMATION mi = {};
    if (!VirtualQuery(addr, &mi, sizeof mi) || !mi.AllocationBase) return "?";
    WCHAR path[MAX_PATH] = {};
    if (!GetModuleFileNameW(static_cast<HMODULE>(mi.AllocationBase), path, MAX_PATH)) return "?";
    const WCHAR* name = path;
    for (const WCHAR* p = path; *p; ++p)
        if (*p == L'\\' || *p == L'/') name = p + 1;
    char narrow_name[MAX_PATH] = {};
    WideCharToMultiByte(CP_UTF8, 0, name, -1, narrow_name, sizeof narrow_name, nullptr, nullptr);
    snprintf(out, sizeof out, "%s+%llx", narrow_name,
             (unsigned long long)(static_cast<char*>(addr) - static_cast<char*>(mi.AllocationBase)));
    return out;
}

void dump_calls() {
    static int dumps = 0;
    if (dumps >= 8) return;  // a program that keeps going wrong says it once per kind of wrong
    ++dumps;
    char line[740];
    size_t at = 0;
    at += snprintf(line + at, sizeof line - at, "%lu [pntgl] the last calls:", (unsigned long)GetTickCount());
    for (unsigned i = 0; i < 16 && at < sizeof line - 40; ++i) {
        const char* f = ring[(ring_at + 16 + i) & 31];
        if (f) at += snprintf(line + at, sizeof line - at, " %s", f);
    }
    snprintf(line + at, sizeof line - at, "\r\n");
    append(line);
}

void note(const char* f, ...) {
    if (!loud()) return;
    AcquireSRWLockExclusive(&lock);
    const bool room = notes < kMaxNotes;
    if (room) ++notes;
    ReleaseSRWLockExclusive(&lock);
    if (!room) return;
    char b[700];
    va_list a;
    va_start(a, f);
    vsnprintf(b, sizeof b, f, a);
    va_end(a);
    char line[740];
    snprintf(line, sizeof line, "%lu [pntgl] %s\r\n", (unsigned long)GetTickCount(), b);
    append(line);
    tell_kernel(b);
}

}  // namespace gl
