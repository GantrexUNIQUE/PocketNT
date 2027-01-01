// A graphical speed test: a window with an animation and a tight integer loop, built for ARM64, x64 and x86.
// Built by scripts/build_speedgui.sh and run from Start in the app (Speed test).
#include <windows.h>

#include <cstdint>
#include <cstdio>

#ifndef BENCH_ARCH
#define BENCH_ARCH "?"
#endif

static volatile LONG g_run = 1;
static volatile LONG g_rateK = 0;  // thousand operations a second, by the worker
static HANDLE g_worker = nullptr;

static DWORD WINAPI work(void* param) {
    uint64_t x = reinterpret_cast<uintptr_t>(param) + 0x9E3779B97F4A7C15ull;
    LARGE_INTEGER freq, began, now;
    QueryPerformanceFrequency(&freq);
    QueryPerformanceCounter(&began);
    uint64_t ops = 0;
    while (InterlockedCompareExchange(&g_run, 1, 1)) {
        for (int i = 0; i < 1000; ++i) {
            x ^= x << 13;
            x ^= x >> 7;
            x ^= x << 17;
            x *= 0x2545F4914F6CDD1Dull;
        }
        ops += 1000;
        QueryPerformanceCounter(&now);
        const double sec = double(now.QuadPart - began.QuadPart) / double(freq.QuadPart);
        if (sec >= 0.2) {
            const double kilo = double(ops) / 1000.0 / sec;
            InterlockedExchange(&g_rateK, kilo > 2000000000.0 ? 2000000000L : LONG(kilo));
            ops = 0;
            began = now;
        }
    }
    return 0;
}

static void put(HDC dc, int x, int y, COLORREF color, HFONT font, const char* text) {
    SelectObject(dc, font);
    SetTextColor(dc, color);
    SetBkMode(dc, TRANSPARENT);
    TextOutA(dc, x, y, text, lstrlenA(text));
}

static LRESULT CALLBACK proc(HWND w, UINT msg, WPARAM wp, LPARAM lp) {
    switch (msg) {
        case WM_CREATE:
            g_worker = CreateThread(nullptr, 0, work, reinterpret_cast<void*>(1), 0, nullptr);
            SetTimer(w, 1, 16, nullptr);
            return 0;
        case WM_TIMER:
            InvalidateRect(w, nullptr, FALSE);
            return 0;
        case WM_PAINT: {
            static LONG frames = 0, lastFrames = 0;
            static ULONGLONG lastAt = 0;
            static double fps = 0;
            PAINTSTRUCT ps;
            HDC dc = BeginPaint(w, &ps);
            RECT all;
            GetClientRect(w, &all);
            const int width = all.right - all.left, height = all.bottom - all.top;
            HBRUSH bg = CreateSolidBrush(RGB(18, 22, 30));
            FillRect(dc, &all, bg);
            DeleteObject(bg);

            const ULONGLONG now = GetTickCount64();
            if (lastAt == 0) lastAt = now;
            ++frames;
            if (now - lastAt >= 1000) {
                fps = double(frames - lastFrames) * 1000.0 / double(now - lastAt);
                lastFrames = frames;
                lastAt = now;
            }

            const int dpi = GetDeviceCaps(dc, LOGPIXELSY);
            HFONT big = CreateFontA(-MulDiv(22, dpi, 72), 0, 0, 0, FW_BOLD, FALSE, FALSE, FALSE, DEFAULT_CHARSET,
                                    OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS, CLEARTYPE_QUALITY, DEFAULT_PITCH, "Segoe UI");
            HFONT small = CreateFontA(-MulDiv(11, dpi, 72), 0, 0, 0, FW_NORMAL, FALSE, FALSE, FALSE, DEFAULT_CHARSET,
                                      OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS, CLEARTYPE_QUALITY, DEFAULT_PITCH, "Segoe UI");
            const char* lines[] = {
                "PocketNT speed test",
                "Architecture: " BENCH_ARCH,
            };
            put(dc, 18, 14, RGB(235, 240, 248), big, lines[0]);
            put(dc, 18, 52, RGB(150, 170, 200), small, lines[1]);
            char buf[160];
            std::snprintf(buf, sizeof buf, "Integer loop: %.1f million ops/s", g_rateK / 1000.0);
            put(dc, 18, 74, RGB(120, 220, 160), small, buf);
            std::snprintf(buf, sizeof buf, "Animation: %.0f FPS", fps);
            put(dc, 18, 94, RGB(120, 190, 235), small, buf);

            // Bars that move: they show when the window stops following the timer.
            const double t = double(now % 100000) / 1000.0;
            for (int i = 0; i < 12; ++i) {
                const int barW = (width - 36) / 12;
                const int x = 18 + i * barW;
                const double phase = t * (1.2 + i * 0.11) + i * 0.5;
                const int h = int((0.5 + 0.5 * __builtin_sin(phase)) * (height - 150)) + 8;
                HBRUSH brush = CreateSolidBrush(RGB(50 + i * 12, 90 + i * 8, 160 + i * 4));
                RECT r{x + 3, height - 18 - h, x + barW - 3, height - 18};
                FillRect(dc, &r, brush);
                DeleteObject(brush);
            }
            const int spin = int((now / 8) % 300);
            const int cx = (width - 44) + spin - 150;
            HBRUSH dot = CreateSolidBrush(RGB(235, 180, 70));
            RECT d{cx, 20, cx + 16, 36};
            FillRect(dc, &d, dot);
            DeleteObject(dot);

            DeleteObject(big);
            DeleteObject(small);
            EndPaint(w, &ps);
            return 0;
        }
        case WM_CLOSE:
            InterlockedExchange(&g_run, 0);
            if (g_worker) WaitForSingleObject(g_worker, 1000);
            DestroyWindow(w);
            return 0;
        case WM_DESTROY:
            KillTimer(w, 1);
            if (g_worker) {
                CloseHandle(g_worker);
                g_worker = nullptr;
            }
            PostQuitMessage(0);
            return 0;
        default:
            return DefWindowProcA(w, msg, wp, lp);
    }
}

int WINAPI WinMain(HINSTANCE instance, HINSTANCE, LPSTR, int show) {
    WNDCLASSEXA cls{};
    cls.cbSize = sizeof cls;
    cls.style = CS_HREDRAW | CS_VREDRAW;
    cls.lpfnWndProc = proc;
    cls.hInstance = instance;
    cls.hCursor = LoadCursorA(nullptr, IDC_ARROW);
    cls.lpszClassName = "PocketNTSpeedTest";
    RegisterClassExA(&cls);
    HWND w = CreateWindowExA(0, cls.lpszClassName, "PocketNT speed test - " BENCH_ARCH, WS_OVERLAPPEDWINDOW | WS_VISIBLE,
                             CW_USEDEFAULT, CW_USEDEFAULT, 660, 440, nullptr, nullptr, instance, nullptr);
    if (!w) {
        InterlockedExchange(&g_run, 0);
        return 1;
    }
    ShowWindow(w, show);
    UpdateWindow(w);
    MSG msg;
    while (GetMessageA(&msg, nullptr, 0, 0) > 0) {
        TranslateMessage(&msg);
        DispatchMessageA(&msg);
    }
    return 0;
}
