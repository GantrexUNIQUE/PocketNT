// The task manager of the shell: one window, the processes of this Windows, their memory and use of the processor,
// and a button to end the chosen one. It replaces Windows' own Task Manager, which needs much of the app platform.
#include "tasks.hpp"

#include <windows.h>
#include <windowsx.h>

#include "texts.hpp"
#include "ui.hpp"

#include <algorithm>
#include <cstring>
#include <string>
#include <unordered_map>
#include <vector>

namespace tasks {

struct Row {
    std::wstring name;
    unsigned long long pid = 0, mem = 0, cpu = 0;
    int pct = 0;
};

static HWND g_window;
static std::vector<Row> g_rows;
static int g_selected = -1, g_top = 0, g_hover = -1;
static bool g_btnHover = false;

using NtQuerySystemInformationFn = LONG(NTAPI *)(ULONG, PVOID, ULONG, PULONG);

template <typename T>
static T at(const unsigned char *p, size_t off) {
    T v{};
    std::memcpy(&v, p + off, sizeof v);
    return v;
}

// SystemProcessInformation (class 5): what Windows' own Task Manager reads.
static bool query(std::vector<Row> &out) {
    static NtQuerySystemInformationFn ntqsi = [] {
        HMODULE ntdll = GetModuleHandleW(L"ntdll.dll");
        return ntdll ? reinterpret_cast<NtQuerySystemInformationFn>(reinterpret_cast<void *>(GetProcAddress(ntdll, "NtQuerySystemInformation"))) : nullptr;
    }();
    if (!ntqsi) return false;
    std::vector<unsigned char> buf(256 * 1024);
    ULONG need = 0;
    LONG status = 0;
    for (int tries = 0; tries < 6; ++tries) {
        status = ntqsi(5, buf.data(), static_cast<ULONG>(buf.size()), &need);
        if (static_cast<unsigned>(status) != 0xC0000004u) break;  // STATUS_INFO_LENGTH_MISMATCH
        if (need <= buf.size()) return false;
        buf.resize(static_cast<size_t>(need) + 0x10000);
    }
    if (status != 0) return false;
    const auto base = reinterpret_cast<uintptr_t>(buf.data());
    for (size_t off = 0; off + 0x100 <= buf.size();) {
        const unsigned char *p = buf.data() + off;
        const unsigned next = at<unsigned>(p, 0x00);
        const unsigned long long user = at<unsigned long long>(p, 0x28);
        const unsigned long long kernel = at<unsigned long long>(p, 0x30);
        const unsigned short len = at<unsigned short>(p, 0x38);
        const unsigned long long sp = at<unsigned long long>(p, 0x40);
        const unsigned long long pid = at<unsigned long long>(p, 0x50);
        const unsigned long long mem = at<unsigned long long>(p, 0x88);
        Row r;
        r.pid = pid;
        r.mem = mem;
        r.cpu = user + kernel;
        if (len && sp >= base && sp + len <= base + buf.size())
            r.name.assign(reinterpret_cast<const wchar_t *>(static_cast<uintptr_t>(sp)), len / 2);
        if (!r.name.empty() || pid) out.push_back(std::move(r));
        if (!next || next > buf.size() - off) break;
        off += next;
    }
    return true;
}

static int cpus() {
    SYSTEM_INFO info{};
    GetSystemInfo(&info);
    return info.dwNumberOfProcessors > 0 ? static_cast<int>(info.dwNumberOfProcessors) : 1;
}

static bool protected_process(const Row &r) {
    if (r.pid == 0 || r.pid == 4 || r.pid == GetCurrentProcessId()) return true;
    static const wchar_t *const kCore[] = {L"System", L"smss.exe", L"csrss.exe", L"wininit.exe", L"winlogon.exe", L"services.exe", L"lsass.exe"};
    for (const wchar_t *n : kCore)
        if (!lstrcmpiW(r.name.c_str(), n)) return true;
    return false;
}

static void refresh() {
    static std::unordered_map<unsigned long long, unsigned long long> before;
    static DWORD lastTick = 0;
    static int cpuCount = 0;
    if (!cpuCount) cpuCount = cpus();
    std::vector<Row> fresh;
    if (!query(fresh)) return;
    const DWORD now = GetTickCount();
    const double elapsed = lastTick ? static_cast<double>(now - lastTick) * 10000.0 * cpuCount : 0.0;
    std::unordered_map<unsigned long long, unsigned long long> next;
    for (Row &r : fresh) {
        const auto it = before.find(r.pid);
        const unsigned long long was = it == before.end() ? r.cpu : it->second;
        r.pct = elapsed > 0 && r.cpu > was ? static_cast<int>((r.cpu - was) * 100.0 / elapsed + 0.5) : 0;
        next[r.pid] = r.cpu;
        if (r.name.empty()) r.name = text_of(Text::TaskIdle);
    }
    before.swap(next);
    lastTick = now;
    std::sort(fresh.begin(), fresh.end(), [](const Row &a, const Row &b) {
        if (a.mem != b.mem) return a.mem > b.mem;
        return lstrcmpiW(a.name.c_str(), b.name.c_str()) < 0;
    });
    unsigned long long keep = 0;
    if (g_selected >= 0 && g_selected < static_cast<int>(g_rows.size())) keep = g_rows[static_cast<size_t>(g_selected)].pid;
    g_rows.swap(fresh);
    g_selected = -1;
    if (keep)
        for (int i = 0; i < static_cast<int>(g_rows.size()); ++i)
            if (g_rows[static_cast<size_t>(i)].pid == keep) {
                g_selected = i;
                break;
            }
}

static RECT button_rect(int w, int h) {
    const int margin = ui::px(12), footer = ui::px(56);
    return {w - margin - ui::px(150), h - footer + ui::px(9), w - margin, h - ui::px(9)};
}

static int visible_rows(int h) {
    const int header = ui::px(34), footer = ui::px(56), rowH = ui::px(30), listTop = header + ui::px(2);
    return std::max(1, (h - footer - listTop) / rowH);
}

static void clamp_top(int h) {
    const int most = std::max(0, static_cast<int>(g_rows.size()) - visible_rows(h));
    g_top = std::max(0, std::min(g_top, most));
}

static void end_selected() {
    if (g_selected < 0 || g_selected >= static_cast<int>(g_rows.size())) return;
    const Row r = g_rows[static_cast<size_t>(g_selected)];
    if (protected_process(r)) {
        MessageBeep(MB_ICONWARNING);
        return;
    }
    HANDLE h = OpenProcess(PROCESS_TERMINATE, FALSE, static_cast<DWORD>(r.pid));
    if (!h) {
        MessageBeep(MB_ICONWARNING);
        return;
    }
    TerminateProcess(h, 1);
    CloseHandle(h);
    refresh();
}

static void paint(HWND hwnd) {
    PAINTSTRUCT ps;
    HDC to = BeginPaint(hwnd, &ps);
    RECT client;
    GetClientRect(hwnd, &client);
    const int w = client.right, h = client.bottom;
    if (w <= 0 || h <= 0) {
        EndPaint(hwnd, &ps);
        return;
    }
    Canvas c(w, h);
    c.fill({0, 0, w, h}, ui::kPanel);
    const int margin = ui::px(12), header = ui::px(34), footer = ui::px(56), rowH = ui::px(30), listTop = header + ui::px(2);
    const int nameR = w - margin - ui::px(88 + 100 + 70);
    const int pidR = w - margin - ui::px(100 + 70);
    const int memR = w - margin - ui::px(70);
    const UINT cell = DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS | DT_NOPREFIX;

    c.fill({0, 0, w, header}, ui::kBar);
    c.fill({0, header - 1, w, header + 1}, ui::kBorder);
    c.text(text_of(Text::TaskName), {margin, 0, nameR - ui::px(6), header}, ui::kText, ui::font(12, true), cell);
    c.text(text_of(Text::TaskPid), {pidR, 0, memR - ui::px(6), header}, ui::kText, ui::font(12, true), cell);
    c.text(text_of(Text::TaskMemory), {memR, 0, w - margin - ui::px(70) - ui::px(6), header}, ui::kText, ui::font(12, true), cell);
    c.text(text_of(Text::TaskCpu), {w - margin - ui::px(70), 0, w - margin, header}, ui::kText, ui::font(12, true), cell);

    clamp_top(h);
    const int visible = visible_rows(h);
    for (int k = 0; k < visible && g_top + k < static_cast<int>(g_rows.size()); ++k) {
        const int idx = g_top + k;
        const Row &r = g_rows[static_cast<size_t>(idx)];
        RECT rr{margin, listTop + k * rowH, w - margin, listTop + (k + 1) * rowH - ui::px(2)};
        if (idx == g_selected) c.round(rr, ui::px(4), ui::kActive);
        else if (idx == g_hover) c.round(rr, ui::px(4), ui::kHover);
        c.text(r.name.c_str(), {rr.left + ui::px(6), rr.top, nameR - ui::px(6), rr.bottom}, ui::kText, ui::font(12), cell);
        std::wstring pid = std::to_wstring(r.pid);
        c.text(pid.c_str(), {pidR, rr.top, memR - ui::px(6), rr.bottom}, ui::kFaint, ui::font(12), cell);
        std::wstring mem = std::to_wstring((r.mem + (1ull << 19)) >> 20) + L" MB";
        c.text(mem.c_str(), {memR, rr.top, w - margin - ui::px(70) - ui::px(6), rr.bottom}, ui::kFaint, ui::font(12), cell);
        std::wstring cpu = std::to_wstring(r.pct) + L"%";
        c.text(cpu.c_str(), {w - margin - ui::px(70), rr.top, w - margin, rr.bottom}, ui::kFaint, ui::font(12), cell);
    }

    c.fill({0, h - footer, w, h - footer + 1}, ui::kBorder);
    unsigned long long total = 0;
    for (const Row &r : g_rows) total += r.mem;
    std::wstring summary = std::to_wstring(g_rows.size()) + L"  -  " + text_of(Text::TaskMemory) + L": " + std::to_wstring(total >> 20) + L" MB";
    c.text(summary.c_str(), {margin, h - footer, w - margin - ui::px(170), h}, ui::kFaint, ui::font(12), cell);

    const RECT b = button_rect(w, h);
    const bool can = g_selected >= 0 && g_selected < static_cast<int>(g_rows.size());
    c.round(b, ui::px(6), g_btnHover && can ? ui::kActive : can ? ui::kAccent : ui::kHover);
    c.text(text_of(Text::TaskEnd), b, can ? RGB(255, 255, 255) : ui::kFaint, ui::font(12), DT_SINGLELINE | DT_CENTER | DT_VCENTER | DT_NOPREFIX);
    BitBlt(to, 0, 0, w, h, c.dc, 0, 0, SRCCOPY);
    EndPaint(hwnd, &ps);
}

static int row_at(int y, int h) {
    const int header = ui::px(34), listTop = header + ui::px(2), rowH = ui::px(30);
    if (y < listTop) return -1;
    const int k = (y - listTop) / rowH;
    if (k >= visible_rows(h)) return -1;
    const int idx = g_top + k;
    return idx < static_cast<int>(g_rows.size()) ? idx : -1;
}

static LRESULT CALLBACK proc(HWND w, UINT msg, WPARAM wp, LPARAM lp) {
    RECT client;
    GetClientRect(w, &client);
    const int cw = client.right, ch = client.bottom;
    switch (msg) {
        case WM_PAINT: paint(w); return 0;
        case WM_ERASEBKGND: return 1;
        case WM_SIZE: clamp_top(ch); InvalidateRect(w, nullptr, FALSE); return 0;
        case WM_TIMER:
            refresh();
            InvalidateRect(w, nullptr, FALSE);
            return 0;
        case WM_GETMINMAXINFO: {
            auto *m = reinterpret_cast<MINMAXINFO *>(lp);
            m->ptMinTrackSize = {ui::px(480), ui::px(320)};
            return 0;
        }
        case WM_MOUSEMOVE: {
            POINT p = Canvas::pointer(w, lp);
            const int row = row_at(p.y, ch);
            const RECT b = button_rect(cw, ch);
            const bool overBtn = p.x >= b.left && p.x < b.right && p.y >= b.top && p.y < b.bottom;
            if (row != g_hover || overBtn != g_btnHover) {
                g_hover = row;
                g_btnHover = overBtn;
                InvalidateRect(w, nullptr, FALSE);
                TRACKMOUSEEVENT t{sizeof t, TME_LEAVE, w, 0};
                TrackMouseEvent(&t);
            }
            return 0;
        }
        case WM_MOUSELEAVE:
            if (g_hover != -1 || g_btnHover) {
                g_hover = -1;
                g_btnHover = false;
                InvalidateRect(w, nullptr, FALSE);
            }
            return 0;
        case WM_LBUTTONDOWN: {
            POINT p = Canvas::pointer(w, lp);
            const RECT b = button_rect(cw, ch);
            if (p.x >= b.left && p.x < b.right && p.y >= b.top && p.y < b.bottom) {
                end_selected();
                InvalidateRect(w, nullptr, FALSE);
                return 0;
            }
            g_selected = row_at(p.y, ch);
            InvalidateRect(w, nullptr, FALSE);
            return 0;
        }
        case WM_MOUSEWHEEL: {
            const int steps = GET_WHEEL_DELTA_WPARAM(wp) / WHEEL_DELTA;
            g_top -= steps * 3;
            clamp_top(ch);
            InvalidateRect(w, nullptr, FALSE);
            return 0;
        }
        case WM_KEYDOWN:
            switch (wp) {
                case VK_ESCAPE: DestroyWindow(w); return 0;
                case VK_UP:
                case VK_DOWN: {
                    const int n = static_cast<int>(g_rows.size());
                    if (!n) return 0;
                    if (g_selected < 0) g_selected = 0;
                    else g_selected = std::max(0, std::min(n - 1, g_selected + (wp == VK_UP ? -1 : 1)));
                    if (g_selected < g_top) g_top = g_selected;
                    if (g_selected >= g_top + visible_rows(ch)) g_top = g_selected - visible_rows(ch) + 1;
                    InvalidateRect(w, nullptr, FALSE);
                    return 0;
                }
                case VK_DELETE:
                    end_selected();
                    InvalidateRect(w, nullptr, FALSE);
                    return 0;
                default: break;
            }
            return 0;
        case WM_DESTROY: PostQuitMessage(0); return 0;
        case WM_CLOSE: DestroyWindow(w); return 0;
    }
    return DefWindowProcW(w, msg, wp, lp);
}

int run() {
    if (HWND existing = FindWindowW(L"PntTasks", nullptr)) {
        ShowWindow(existing, SW_RESTORE);
        SetForegroundWindow(existing);
        return 0;
    }
    SetProcessDPIAware();
    ui::init();
    WNDCLASSEXW cls{};
    cls.cbSize = sizeof cls;
    cls.style = CS_DBLCLKS;
    cls.lpfnWndProc = proc;
    cls.hInstance = GetModuleHandleW(nullptr);
    cls.hCursor = LoadCursorW(nullptr, IDC_ARROW);
    cls.hIcon = LoadIconW(nullptr, IDI_APPLICATION);
    cls.lpszClassName = L"PntTasks";
    RegisterClassExW(&cls);
    const RECT area = ui::work_area();
    const int aw = area.right - area.left, ah = area.bottom - area.top;
    const int w = std::min(aw - ui::px(24), ui::px(720)), h = std::min(ah - ui::px(24), ui::px(560));
    g_window = CreateWindowExW(0, cls.lpszClassName, ui::word(ui::Word::TaskManager), WS_OVERLAPPEDWINDOW | WS_CLIPCHILDREN,
                               area.left + (aw - w) / 2, area.top + (ah - h) / 2, w, h, nullptr, nullptr, cls.hInstance, nullptr);
    if (!g_window) return 1;
    refresh();
    SetTimer(g_window, 1, 1000, nullptr);
    ShowWindow(g_window, SW_SHOWNORMAL);
    SetForegroundWindow(g_window);
    MSG m;
    while (GetMessageW(&m, nullptr, 0, 0) > 0) {
        TranslateMessage(&m);
        DispatchMessageW(&m);
    }
    return 0;
}

}  // namespace tasks
