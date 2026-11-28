#include "core/DisplayRemount.hpp"

#ifdef HOMENX_OWN_DISPLAY
#include "core/DebugLog.hpp"
#include <nxui/Application.hpp>
#include <nxui/core/GpuDevice.hpp>
#include <switchu/remount_edge.hpp>
#include <switch.h>
#include <sys/stat.h>
#include <atomic>

// libnx's vi.c: `__attribute__((weak)) u64 __nx_vi_layer_id = 0;` - the layer
// viCreateLayer opens instead of asking am for a new managed one.
extern "C" u64 __nx_vi_layer_id;

namespace homenx::display {
namespace {

constexpr const char* kRequestPath = "sdmc:/config/switch-frame-tap/need_capture_remount";
constexpr u64 kPollNs = 500'000'000ULL;       // the protocol's ~500 ms
constexpr u64 kRetryNs = 1'000'000'000ULL;    // a remount that failed: try again each second

ViDisplay g_display{};
ViLayer g_layer{};
NWindow g_window{};
bool g_open = false;          // vi + display + layer + window all open
u64 g_layerId = 0;            // am's managed layer from boot: reopened on a remount

std::atomic<bool> g_requested{false}; // watcher -> main thread: one appearance seen
std::atomic<bool> g_stop{false};
Thread g_thread{};
bool g_threadStarted = false;
alignas(0x1000) u8 g_threadStack[0x8000];

bool g_retrying = false;      // a remount left no swapchain: retried from the turn hook
u64 g_retryAtTick = 0;
u32 g_failures = 0;
u64 g_remountStartTick = 0;

// The steps of libnx's __nx_win_init (nx/source/display/default_window.c), in
// its order, undoing what was opened when one fails, but returning the rc
// instead of aborting so a remount can keep HOME running. `reuseLayerId` != 0
// opens that managed layer again (viCreateLayer -> OpenLayer) instead of
// asking am for another one (appletCreateManagedDisplayLayer): a second
// managed layer for the same applet is not something HOME has ever done, the
// old one would stay behind it. If reopening it fails, a new one is asked for.
Result openWindow(u64 reuseLayerId, const char** step) {
    Result rc = viInitialize(ViServiceType_Default);
    if (R_FAILED(rc)) { *step = "viInitialize"; return rc; }
    rc = viOpenDefaultDisplay(&g_display);
    if (R_FAILED(rc)) { *step = "viOpenDefaultDisplay"; viExit(); return rc; }

    __nx_vi_layer_id = reuseLayerId;
    rc = viCreateLayer(&g_display, &g_layer);
    __nx_vi_layer_id = 0;
    if (R_FAILED(rc) && reuseLayerId != 0) {
        DebugLog::log("[sftap] reopening layer %llu failed rc=0x%X: asking am for a new one",
                      static_cast<unsigned long long>(reuseLayerId), rc);
        rc = viCreateLayer(&g_display, &g_layer);
    }
    if (R_FAILED(rc)) { *step = "viCreateLayer"; viCloseDisplay(&g_display); viExit(); return rc; }

    rc = viSetLayerScalingMode(&g_layer, ViScalingMode_FitToLayer);
    if (R_FAILED(rc)) *step = "viSetLayerScalingMode";
    if (R_SUCCEEDED(rc)) {
        rc = nwindowCreateFromLayer(&g_window, &g_layer);
        if (R_FAILED(rc)) *step = "nwindowCreateFromLayer";
    }
    if (R_FAILED(rc)) {
        viCloseLayer(&g_layer);
        viCloseDisplay(&g_display);
        viExit();
        return rc;
    }
    // libnx's default size; GpuDevice sets 1920x1080 itself on a TV at boot,
    // and deko3d's swapchain sets the framebuffers' size on every window.
    nwindowSetDimensions(&g_window, 1280, 720);
    g_layerId = g_layer.layer_id;
    g_open = true;
    return 0;
}

// __nx_win_exit's steps. viExit must take vi's refcount to 0 (nothing else in
// the menu opens vi): only then does the next viInitialize ask sm for a new
// vi:m session, which is the one Switch Frame Tap's mitm wraps.
void closeWindow() {
    if (!g_open) return;
    nwindowClose(&g_window);
    const Result rcLayer = viCloseLayer(&g_layer);
    const Result rcDisplay = viCloseDisplay(&g_display);
    viExit();
    g_open = false;
    if (R_FAILED(rcLayer) || R_FAILED(rcDisplay))
        DebugLog::log("[sftap] closing the old display: layer rc=0x%X display rc=0x%X", rcLayer, rcDisplay);
}

void watchThread(void*) {
    switchu::RemountEdge edge;
    while (!g_stop.load(std::memory_order_acquire)) {
        struct stat st;
        if (edge.observe(stat(kRequestPath, &st) == 0))
            g_requested.store(true, std::memory_order_release);
        for (u64 slept = 0; slept < kPollNs && !g_stop.load(std::memory_order_acquire); slept += 50'000'000ULL)
            svcSleepThread(50'000'000ULL);
    }
}

u64 msSince(u64 tick) { return armTicksToNs(armGetSystemTick() - tick) / 1'000'000ULL; }

void failed(const char* step, Result rc) {
    ++g_failures;
    g_retrying = true;
    g_retryAtTick = armGetSystemTick() + armNsToTicks(kRetryNs);
    // the first few, then one in 30 (a retry each second could fill menu.log)
    if (g_failures <= 5 || g_failures % 30 == 0)
        DebugLog::log("[sftap] remount requested -> failed at %s rc=0x%X (try %u; HOME keeps running, not drawing, retry in 1 s)",
                      step, rc, g_failures);
}

// Main thread, outside a frame. Opens what is missing and makes the swapchain.
void reopen(nxui::Application& app) {
    nxui::GpuDevice& gpu = app.gpu();
    if (!g_open) {
        const char* step = "?";
        const Result rc = openWindow(g_layerId, &step);
        if (R_FAILED(rc)) { failed(step, rc); return; }
    }
    if (!gpu.makeSwapchain()) { failed("makeSwapchain", MAKERESULT(Module_Libnx, LibnxError_BadGfxInit)); return; }
    // Asked again while this one was under way: the session just made is
    // already new, no second remount for it.
    g_requested.store(false, std::memory_order_release);
    DebugLog::log("[sftap] remount requested -> done in %llu ms (layer %llu%s)",
                  static_cast<unsigned long long>(msSince(g_remountStartTick)),
                  static_cast<unsigned long long>(g_layerId),
                  g_failures ? ", after retries" : "");
    g_retrying = false;
    g_failures = 0;
    app.requestRedraw(); // the new layer shows nothing until the next present
}

void onTurn(nxui::Application& app) {
    if (g_retrying) {
        if (armGetSystemTick() >= g_retryAtTick) reopen(app);
        return;
    }
    // The only cost on an ordinary turn: one atomic load.
    if (!g_requested.load(std::memory_order_relaxed)) return;
    g_requested.store(false, std::memory_order_relaxed);
    g_remountStartTick = armGetSystemTick();
    DebugLog::log("[sftap] remount request seen: reopening the display (layer %llu)",
                  static_cast<unsigned long long>(g_layerId));
    // 1. GPU idle, swapchain gone (its buffers released from the window).
    app.gpu().dropSwapchain();
    // 2. Window, layer, display, vi session closed: the old binder session
    //    (made before the mitm) is gone with them.
    closeWindow();
    // 3. A new vi session (through the mitm now), the same managed layer, a
    //    new window, and a swapchain on the same framebuffers: deko3d
    //    registers them on the window (setPreallocatedBuffer), which is the
    //    geometry Switch Frame Tap waits for.
    reopen(app);
}

} // namespace

void initWindow() {
    const char* step = "?";
    const Result rc = openWindow(0, &step);
    if (R_FAILED(rc)) {
        DebugLog::log("[menu] display init failed at %s rc=0x%X", step, rc);
        diagAbortWithResult(MAKERESULT(Module_Libnx, LibnxError_BadGfxInit)); // as __nx_win_init
    }
}

void exitWindow() {
    if (g_threadStarted) {
        g_stop.store(true, std::memory_order_release);
        threadWaitForExit(&g_thread);
        threadClose(&g_thread);
        g_threadStarted = false;
    }
    closeWindow();
}

void startRemountWatch() {
    nxui::GpuDevice::setWindow(&g_window);
    nxui::Application::setTurnHook(onTurn);
    // A plain file check off the render thread: an SD card stall in stat()
    // never holds up a frame. Below the main thread's priority (0x2C).
    const Result rc = threadCreate(&g_thread, watchThread, nullptr, g_threadStack, sizeof(g_threadStack), 0x3B, -2);
    if (R_SUCCEEDED(rc) && R_SUCCEEDED(threadStart(&g_thread))) {
        g_threadStarted = true;
    } else {
        if (R_SUCCEEDED(rc)) threadClose(&g_thread);
        DebugLog::log("[sftap] remount watcher not started rc=0x%X: Switch Frame Tap's requests are ignored", rc);
    }
}

} // namespace homenx::display
#endif
