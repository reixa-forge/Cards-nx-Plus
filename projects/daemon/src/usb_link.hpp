#pragma once
// The companion over a USB cable: a phone plugged into one of the dock's USB ports (or into the
// console through an OTG adapter) talks to the LAN server without any network.
//
// The console is the USB host (usb:hs). A phone shows up as an MTP or PTP device (interface class
// 6: "File transfer" or "PTP" in its USB settings); it is asked, with the Android Open Accessory
// requests (source.android.com/docs/core/interaction/accessories/aoa), to come back as the
// CardsNX accessory. Android then opens the app (its accessory filter matches the manufacturer and
// model below), and the phone re-enumerates as Google's accessory device (18D1:2D00, or 2D01 with
// USB debugging on) with one vendor interface and two bulk endpoints.
//
// Over those endpoints run usb_mux.hpp's channels: each one the app opens is relayed to a loopback
// connection to the LAN server (127.0.0.1:kPort), so everything (the WebSocket, icons, files)
// works exactly as over Wi-Fi, key check included.
//
// The app speaks first (Hello) once it has opened the accessory, and each of its Hellos (it says
// one again whenever it starts over) gets one back, with its payload (version and nonce) as is; the console writes nothing before the first: a phone whose app isn't open (or not installed) is never written to, so no write waits on
// it. A write the phone doesn't take within kWriteTimeoutNs (the app died) drops the link, and the
// next link again waits for the app's Hello.
//
// Threads: [relayFunc] owns the link and the sockets' reading side; [readerFunc] reads the cable
// and applies what the phone sends (Open, Data, Close) at once, under [g_mu], so the phone's
// controller input reaches the server without waiting for the relay's poll. Sockets are only
// closed by the relay thread (the reader shuts them down and marks them), so an fd it is polling
// is never reused under it.
#include <switch.h>

#include <arpa/inet.h>
#include <fcntl.h>
#include <malloc.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <sys/socket.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cerrno>
#include <cstdarg>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <vector>

#include "usb_mux.hpp"

namespace switchu::daemon::usblink {
namespace detail {
namespace mux = switchu::daemon::usbmux;

inline constexpr u16 kGoogleVid = 0x18D1;
inline constexpr u16 kAccessoryPid = 0x2D00;    // accessory
inline constexpr u16 kAccessoryAdbPid = 0x2D01; // accessory + adb
inline constexpr u8 kClassStillImage = 0x06;    // MTP and PTP
inline constexpr u8 kSubclassAdb = 0x42;          // (class 0xFF): USB debugging, Android only

// AOA requests.
inline constexpr u8 kGetProtocol = 51;
inline constexpr u8 kSendString = 52;
inline constexpr u8 kStart = 53;
inline constexpr u8 kVendorIn = 0xC0;  // device to host | vendor | device
inline constexpr u8 kVendorOut = 0x40; // host to device | vendor | device

// What the phone is told it is plugged into (the app's res/xml/accessory_filter.xml matches the
// first two; the link is where a phone without the app is sent).
inline constexpr const char* kStrings[] = {
    "reixa-forge", "CardsNX", "CardsNX companion", "1", "https://github.com/reixa-forge/homenx/releases/latest", "HomeNX",
};

inline constexpr int kMaxChannels = 3;          // the WebSocket and two HTTP requests (see ensureNet's sockets)
inline constexpr size_t kMaxPending = 256 * 1024; // phone-to-server bytes one socket may hold back
inline constexpr u64 kWriteTimeoutNs = 3'000'000'000ULL;
inline constexpr u64 kReadPollNs = 100'000'000ULL;
inline constexpr int kPollMs = 10;
inline constexpr size_t kBuf = mux::kMaxWrite; // one USB transfer (0x1000-aligned)

inline std::atomic<bool> g_run{false};
inline std::atomic<bool> g_serving{false}; // the LAN server is listening (set by the companion)
inline std::atomic<bool> g_linked{false};
inline std::atomic<bool> g_readerStop{false};
inline std::atomic<bool> g_broken{false}; // the reader found the link dead
inline std::atomic<bool> g_hello{false};    // the app said Hello on this link
inline std::atomic<bool> g_helloDue{false}; // and is owed one back (each of its Hellos gets one)
inline u8 g_helloEcho[16] = {};             // (under g_mu) its last Hello's payload, sent back as is:
inline size_t g_helloEchoLen = 0;           // the app knows which of its Hellos was answered
inline u16 g_port = 0;
inline void (*g_log)(const char*) = nullptr;

inline Thread g_thread;
inline bool g_made = false;
inline Thread g_reader;

struct Channel {
    u16 id = 0;
    int fd = -1;
    bool closing = false;  // to close (by the relay thread)
    bool told = false;     // the phone knows it is closed (no Close to send)
    std::vector<u8> pending; // for the server, not yet taken by its socket
};

inline std::mutex g_mu; // g_channels
inline std::vector<Channel> g_channels;

inline UsbHsClientIfSession g_if;
inline UsbHsClientEpSession g_in, g_out;
inline u8* g_inBuf = nullptr;
inline u8* g_outBuf = nullptr;
inline u8* g_ctrlBuf = nullptr;

inline void log(const char* fmt, ...) {
    if (!g_log) return;
    char line[160];
    va_list ap;
    va_start(ap, fmt);
    std::vsnprintf(line, sizeof line, fmt, ap);
    va_end(ap);
    g_log(line);
}

inline UsbHsInterfaceFilter classFilter(u8 cls) {
    UsbHsInterfaceFilter f{};
    f.Flags = UsbHsInterfaceFilterFlags_bInterfaceClass;
    f.bInterfaceClass = cls;
    return f;
}

inline UsbHsInterfaceFilter deviceFilter(u16 vid, u16 pid) {
    UsbHsInterfaceFilter f{};
    f.Flags = UsbHsInterfaceFilterFlags_idVendor | UsbHsInterfaceFilterFlags_idProduct;
    f.idVendor = vid;
    f.idProduct = pid;
    return f;
}

// Devices asked already (by usb:hs device id): one that isn't Android, or said no, is not asked
// again until it is plugged in again (it gets a new id).
inline s32 g_asked[8] = {};
inline size_t g_askedNext = 0;

// Interfaces already written to the log (each new one is, once: what the console sees on its USB).
inline s32 g_seen[16] = {};
inline size_t g_seenNext = 0;

inline void logNewInterfaces(UsbHsInterface* list, size_t max) {
    // Every device: [7.0.0+] a filter needs a flag, and bcdDevice >= 0 holds for all.
    UsbHsInterfaceFilter all{};
    all.Flags = UsbHsInterfaceFilterFlags_bcdDevice_Min;
    all.bcdDevice_Min = 0;
    s32 total = 0;
    const Result rc = usbHsQueryAllInterfaces(&all, list, max * sizeof(UsbHsInterface), &total);
    static Result lastRc = 0;
    if (R_FAILED(rc)) {
        if (rc != lastRc) log("usb: listing interfaces failed (0x%x)", rc);
        lastRc = rc;
        return;
    }
    lastRc = 0;
    for (s32 i = 0; i < total; i++) {
        const auto& it = list[i];
        bool seen = false;
        for (s32 id : g_seen) seen = seen || (id == it.inf.ID && id);
        if (seen) continue;
        g_seen[g_seenNext] = it.inf.ID;
        g_seenNext = (g_seenNext + 1) % (sizeof g_seen / sizeof g_seen[0]);
        log("usb: sees %04x:%04x interface %u class %02x/%02x/%02x", it.device_desc.idVendor, it.device_desc.idProduct,
            it.inf.interface_desc.bInterfaceNumber, it.inf.interface_desc.bInterfaceClass,
            it.inf.interface_desc.bInterfaceSubClass, it.inf.interface_desc.bInterfaceProtocol);
    }
}

inline bool wasAsked(s32 id) {
    for (s32 a : g_asked)
        if (a == id && id) return true;
    return false;
}

inline void noteAsked(s32 id) {
    g_asked[g_askedNext] = id;
    g_askedNext = (g_askedNext + 1) % (sizeof g_asked / sizeof g_asked[0]);
}

// Asks a phone (an MTP/PTP interface of it) to come back as the CardsNX accessory.
inline bool askForAccessory(UsbHsInterface& itf) {
    UsbHsClientIfSession s{};
    if (const Result rc = usbHsAcquireUsbIf(&s, &itf); R_FAILED(rc)) {
        log("usb: can't open %04x:%04x (0x%x)", itf.device_desc.idVendor, itf.device_desc.idProduct, rc);
        return false;
    }
    bool ok = false;
    u32 got = 0;
    std::memset(g_ctrlBuf, 0, 0x1000);
    const Result prc = usbHsIfCtrlXfer(&s, kVendorIn, kGetProtocol, 0, 0, 2, g_ctrlBuf, &got);
    if (R_FAILED(prc) || got != 2)
        log("usb: %04x:%04x doesn't speak AOA (0x%x, %u bytes)", itf.device_desc.idVendor, itf.device_desc.idProduct, prc, got);
    if (R_SUCCEEDED(prc) && got == 2) {
        const unsigned protocol = g_ctrlBuf[0] | (g_ctrlBuf[1] << 8);
        ok = protocol >= 1;
        for (u16 i = 0; ok && i < sizeof kStrings / sizeof kStrings[0]; i++) {
            const size_t n = std::strlen(kStrings[i]) + 1; // (with its NUL, as AOA wants)
            std::memcpy(g_ctrlBuf, kStrings[i], n);
            ok = R_SUCCEEDED(usbHsIfCtrlXfer(&s, kVendorOut, kSendString, 0, i, static_cast<u16>(n), g_ctrlBuf, &got));
        }
        if (ok) ok = R_SUCCEEDED(usbHsIfCtrlXfer(&s, kVendorOut, kStart, 0, 0, 0, nullptr, &got));
        log("usb: phone %04x:%04x speaks AOA %u: %s", itf.device_desc.idVendor, itf.device_desc.idProduct, protocol,
            ok ? "switching it to the CardsNX accessory" : "it refused");
    }
    usbHsIfClose(&s);
    return ok;
}

// Opens the accessory interface's bulk endpoints into g_if, g_in, g_out.
inline bool openAccessory(UsbHsInterface& itf) {
    if (itf.inf.interface_desc.bInterfaceClass != 0xFF || itf.inf.interface_desc.bInterfaceSubClass == kSubclassAdb)
        return false;
    if (R_FAILED(usbHsAcquireUsbIf(&g_if, &itf))) return false;
    struct usb_endpoint_descriptor* in = nullptr;
    struct usb_endpoint_descriptor* out = nullptr;
    for (int i = 0; i < 15; i++) {
        auto& d = g_if.inf.inf.input_endpoint_descs[i];
        if (!in && d.bLength && (d.bmAttributes & USB_TRANSFER_TYPE_MASK) == USB_TRANSFER_TYPE_BULK) in = &d;
        auto& o = g_if.inf.inf.output_endpoint_descs[i];
        if (!out && o.bLength && (o.bmAttributes & USB_TRANSFER_TYPE_MASK) == USB_TRANSFER_TYPE_BULK) out = &o;
    }
    if (!in || !out) {
        usbHsIfClose(&g_if);
        return false;
    }
    if (R_FAILED(usbHsIfOpenUsbEp(&g_if, &g_in, 1, in->wMaxPacketSize, in))) {
        usbHsIfClose(&g_if);
        return false;
    }
    if (R_FAILED(usbHsIfOpenUsbEp(&g_if, &g_out, 1, out->wMaxPacketSize, out))) {
        usbHsEpClose(&g_in);
        usbHsIfClose(&g_if);
        return false;
    }
    return true;
}

inline void closeAccessory() {
    usbHsEpClose(&g_out);
    usbHsEpClose(&g_in);
    usbHsIfClose(&g_if);
}

// One USB write, given up after kWriteTimeoutNs (the phone stopped reading: the link is dead).
inline bool usbWrite(u32 n) {
    u32 xferId = 0;
    if (R_FAILED(usbHsEpPostBufferAsync(&g_out, g_outBuf, n, 0, &xferId))) return false;
    if (R_FAILED(eventWait(&g_out.eventXfer, kWriteTimeoutNs))) return false;
    eventClear(&g_out.eventXfer);
    UsbHsXferReport r{};
    u32 count = 0;
    return R_SUCCEEDED(usbHsEpGetXferReport(&g_out, &r, 1, &count)) && count == 1 && R_SUCCEEDED(r.res) &&
           r.transferredSize == n;
}

inline Channel* find(u16 id) {
    for (auto& c : g_channels)
        if (c.id == id && !c.closing) return &c;
    return nullptr;
}

// Under g_mu: marks [c] for the relay thread to close; [tell]: the phone gets a Close for it.
inline void dropLocked(Channel& c, bool tell) {
    if (c.closing) return;
    c.closing = true;
    c.told = !tell;
    if (c.fd >= 0) ::shutdown(c.fd, SHUT_RDWR);
    c.pending.clear();
    c.pending.shrink_to_fit();
}

// Under g_mu: as much of c.pending as its socket takes now.
inline void flushLocked(Channel& c) {
    size_t sent = 0;
    while (sent < c.pending.size()) {
        const ssize_t k = ::send(c.fd, c.pending.data() + sent, c.pending.size() - sent, 0);
        if (k > 0) {
            sent += static_cast<size_t>(k);
            continue;
        }
        if (k < 0 && (errno == EAGAIN || errno == EWOULDBLOCK || errno == EINTR)) break;
        dropLocked(c, true);
        return;
    }
    c.pending.erase(c.pending.begin(), c.pending.begin() + static_cast<std::ptrdiff_t>(sent));
}

inline int connectServer() {
    const int fd = ::socket(AF_INET, SOCK_STREAM, 0);
    if (fd < 0) return -1;
    sockaddr_in a{};
    a.sin_family = AF_INET;
    a.sin_port = htons(g_port);
    a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    if (::connect(fd, reinterpret_cast<sockaddr*>(&a), sizeof a) != 0) {
        ::close(fd);
        return -1;
    }
    const int one = 1;
    ::setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &one, sizeof one);
    const int fl = ::fcntl(fd, F_GETFL, 0);
    if (fl < 0 || ::fcntl(fd, F_SETFL, fl | O_NONBLOCK) != 0) {
        ::close(fd);
        return -1;
    }
    return fd;
}

// What the phone sent: applied at once (the reader thread).
inline void apply(mux::Kind kind, u16 id, const u8* p, size_t n) {
    std::lock_guard<std::mutex> lk(g_mu);
    switch (kind) {
    case mux::Hello: // the app (re)started: its channels are gone
        for (auto& c : g_channels) dropLocked(c, false);
        g_helloEchoLen = std::min(n, sizeof g_helloEcho);
        if (g_helloEchoLen) std::memcpy(g_helloEcho, p, g_helloEchoLen);
        g_hello.store(true);
        g_helloDue.store(true);
        break;
    case mux::Open: {
        if (!g_hello.load()) break; // (not from this app session: ignored)
        size_t open = 0;
        for (auto& c : g_channels)
            if (!c.closing) open++;
        Channel c;
        c.id = id;
        if (find(id) || open >= static_cast<size_t>(kMaxChannels) || (c.fd = connectServer()) < 0) {
            c.closing = true; // (the relay thread says Close; nothing to close here)
            c.told = false;
        }
        g_channels.push_back(std::move(c));
        break;
    }
    case mux::Data:
        if (Channel* c = find(id)) {
            if (c->pending.size() + n > kMaxPending) {
                dropLocked(*c, true);
                break;
            }
            c->pending.insert(c->pending.end(), p, p + n);
            flushLocked(*c);
        }
        break;
    case mux::Close:
        if (Channel* c = find(id)) dropLocked(*c, false);
        break;
    default:
        break;
    }
}

inline void readerFunc(void*) {
    mux::Decoder decoder;
    while (!g_readerStop.load()) {
        u32 xferId = 0;
        if (R_FAILED(usbHsEpPostBufferAsync(&g_in, g_inBuf, kBuf, 0, &xferId))) {
            g_broken.store(true);
            return;
        }
        // Waits in short steps so [g_readerStop] is seen (a read with nothing to read never ends).
        while (R_FAILED(eventWait(&g_in.eventXfer, kReadPollNs)))
            if (g_readerStop.load()) return;
        eventClear(&g_in.eventXfer);
        UsbHsXferReport r{};
        u32 count = 0;
        if (R_FAILED(usbHsEpGetXferReport(&g_in, &r, 1, &count)) || count != 1 || R_FAILED(r.res)) {
            g_broken.store(true);
            return;
        }
        if (!decoder.feed(g_inBuf, r.transferredSize, apply)) {
            log("usb: the phone sent something that isn't a frame");
            g_broken.store(true);
            return;
        }
    }
}

// One linked phone, until the cable or the app goes (the relay thread).
// True if the app said Hello on it.
inline bool runLink() {
    {
        std::lock_guard<std::mutex> lk(g_mu);
        g_channels.clear();
    }
    g_readerStop.store(false);
    g_broken.store(false);
    g_hello.store(false);
    g_helloDue.store(false);
    static void* readerStack = memalign(0x1000, 0x8000);
    if (!readerStack || R_FAILED(threadCreate(&g_reader, readerFunc, nullptr, readerStack, 0x8000, 0x2B, -2))) return false;
    if (R_FAILED(threadStart(&g_reader))) {
        threadClose(&g_reader);
        return false;
    }
    g_linked.store(true);
    log("usb: phone linked (waiting for the app)");

    std::vector<u8> w;
    w.reserve(kBuf);
    bool greeted = false; // (the app spoke on this link)
    std::vector<pollfd> fds;
    std::vector<u16> ids;
    fds.reserve(kMaxChannels);
    ids.reserve(kMaxChannels);
    static u8 chunk[mux::kMaxPayload];
    const char* why = "stopping";
    while (g_run.load()) {
        if (g_broken.load()) {
            why = "the cable or the app went";
            break;
        }
        if (!g_serving.load()) {
            why = "the companion stopped";
            break;
        }
        if (!g_hello.load()) { // nothing is written before the app speaks
            svcSleepThread(kPollMs * 1'000'000ULL);
            continue;
        }
        if (g_helloDue.exchange(false)) { // (before anything of the channels it opens next)
            if (!greeted) log("usb: the app is there");
            u8 echo[sizeof g_helloEcho];
            size_t len;
            {
                std::lock_guard<std::mutex> lk(g_mu);
                len = g_helloEchoLen;
                std::memcpy(echo, g_helloEcho, len);
            }
            mux::put(w, mux::Hello, 0, echo, len);
            greeted = true;
        }
        // Closed channels go (telling the phone); the open ones are polled.
        fds.clear();
        ids.clear();
        {
            std::lock_guard<std::mutex> lk(g_mu);
            for (auto it = g_channels.begin(); it != g_channels.end();) {
                if (it->closing) {
                    if (!it->told && w.size() + mux::kHeader * 3 <= kBuf) {
                        mux::put(w, mux::Close, it->id);
                        it->told = true;
                    }
                    if (it->told) {
                        if (it->fd >= 0) ::close(it->fd);
                        it = g_channels.erase(it);
                        continue;
                    }
                } else {
                    fds.push_back({it->fd, static_cast<short>(POLLIN | (it->pending.empty() ? 0 : POLLOUT)), 0});
                    ids.push_back(it->id);
                }
                ++it;
            }
        }
        if (w.empty()) {
            if (fds.empty()) {
                svcSleepThread(kPollMs * 1'000'000ULL);
                continue;
            }
            if (::poll(fds.data(), fds.size(), kPollMs) <= 0) continue;
        } else if (!fds.empty()) {
            ::poll(fds.data(), fds.size(), 0); // (something to send already: just look)
        }
        for (size_t i = 0; i < fds.size(); i++) {
            const short ev = fds[i].revents;
            if (!ev) continue;
            if (ev & POLLOUT) {
                std::lock_guard<std::mutex> lk(g_mu);
                if (Channel* c = find(ids[i])) flushLocked(*c);
            }
            if (!(ev & (POLLIN | POLLHUP | POLLERR | POLLNVAL))) continue;
            // This write's room for one more Data frame, keeping space for a Pad after it.
            constexpr size_t kOverhead = mux::kHeader + mux::kHeader + 1;
            if (w.size() + kOverhead + 256 > kBuf) continue; // (nearly full: the next round)
            const size_t room = std::min(kBuf - w.size() - kOverhead, sizeof chunk);
            const ssize_t k = ::recv(fds[i].fd, chunk, room, 0);
            if (k > 0) {
                mux::put(w, mux::Data, ids[i], chunk, static_cast<size_t>(k));
            } else if (k == 0 || (errno != EAGAIN && errno != EWOULDBLOCK && errno != EINTR)) {
                std::lock_guard<std::mutex> lk(g_mu);
                if (Channel* c = find(ids[i])) dropLocked(*c, true);
            }
        }
        if (!w.empty()) {
            mux::finishWrite(w);
            std::memcpy(g_outBuf, w.data(), w.size());
            const u32 n = static_cast<u32>(w.size());
            w.clear();
            if (!usbWrite(n)) {
                why = "the phone stopped reading";
                break;
            }
        }
    }
    g_readerStop.store(true);
    threadWaitForExit(&g_reader);
    threadClose(&g_reader);
    {
        std::lock_guard<std::mutex> lk(g_mu);
        for (auto& c : g_channels)
            if (c.fd >= 0) ::close(c.fd);
        g_channels.clear();
    }
    g_linked.store(false);
    log("usb: link closed: %s", why);
    return greeted;
}

inline void relayFunc(void*) {
    static UsbHsInterface found[8];
    UsbHsInterfaceFilter adb{};
    adb.Flags = UsbHsInterfaceFilterFlags_bInterfaceClass | UsbHsInterfaceFilterFlags_bInterfaceSubClass;
    adb.bInterfaceClass = 0xFF;
    adb.bInterfaceSubClass = kSubclassAdb;
    // Older kernels' MTP (and some makers' still) is vendor class 0xFF/0xFF/0.
    UsbHsInterfaceFilter oldMtp{};
    oldMtp.Flags = UsbHsInterfaceFilterFlags_bInterfaceClass | UsbHsInterfaceFilterFlags_bInterfaceSubClass |
                   UsbHsInterfaceFilterFlags_bInterfaceProtocol;
    oldMtp.bInterfaceClass = 0xFF;
    oldMtp.bInterfaceSubClass = 0xFF;
    oldMtp.bInterfaceProtocol = 0x00;
    const UsbHsInterfaceFilter phones[] = {classFilter(kClassStillImage), adb, oldMtp};
    const UsbHsInterfaceFilter accessories[] = {deviceFilter(kGoogleVid, kAccessoryPid),
                                                deviceFilter(kGoogleVid, kAccessoryAdbPid)};
    bool up = false;
    while (g_run.load()) {
        if (!g_serving.load()) {
            svcSleepThread(1'000'000'000ULL);
            continue;
        }
        if (!up) {
            const Result rc = usbHsInitialize();
            up = R_SUCCEEDED(rc);
            if (up) log("usb: watching the USB ports");
            if (!up) {
                log("usb: usb:hs unavailable (0x%x)", rc);
                svcSleepThread(10'000'000'000ULL);
                continue;
            }
        }
        logNewInterfaces(found, sizeof found / sizeof found[0]);
        // A phone already in accessory mode (the app's, from the step below or from before).
        bool linked = false;
        for (const auto& f : accessories) {
            s32 total = 0;
            if (R_FAILED(usbHsQueryAvailableInterfaces(&f, found, sizeof found, &total))) continue;
            for (s32 i = 0; i < total && !linked; i++) {
                if (!openAccessory(found[i])) continue;
                runLink();
                closeAccessory();
                linked = true;
            }
            if (linked) break;
        }
        if (linked) {
            svcSleepThread(1'000'000'000ULL); // (the phone may still be going; look again in a second)
            continue;
        }
        // A phone in File transfer or PTP mode, or with USB debugging on: asked to become the
        // accessory (it comes back as one, found above next time).
        bool asked = false;
        for (const auto& f : phones) {
            s32 total = 0;
            if (asked || R_FAILED(usbHsQueryAvailableInterfaces(&f, found, sizeof found, &total))) continue;
            for (s32 i = 0; i < total && !asked; i++) {
                const auto& dev = found[i].device_desc;
                if (dev.idVendor == kGoogleVid && dev.idProduct >= kAccessoryPid && dev.idProduct <= 0x2D05) continue;
                if (wasAsked(found[i].inf.ID)) continue;
                noteAsked(found[i].inf.ID);
                asked = askForAccessory(found[i]);
            }
        }
        svcSleepThread(1'000'000'000ULL);
    }
    if (up) usbHsExit();
}

} // namespace detail

// The LAN server is listening (or not): the link only runs while it is.
inline void setServing(bool on) { detail::g_serving.store(on); }

inline bool linked() { return detail::g_linked.load(); }

// Starts the USB thread ([port]: the LAN server's; [log]: one line to the companion's log).
inline void start(u16 port, void (*log)(const char*)) {
    using namespace detail;
    if (g_made) return;
    g_port = port;
    g_log = log;
    if (!g_inBuf) g_inBuf = static_cast<u8*>(memalign(0x1000, kBuf));
    if (!g_outBuf) g_outBuf = static_cast<u8*>(memalign(0x1000, kBuf));
    if (!g_ctrlBuf) g_ctrlBuf = static_cast<u8*>(memalign(0x1000, 0x1000));
    if (!g_inBuf || !g_outBuf || !g_ctrlBuf) return;
    static void* stack = memalign(0x1000, 0x8000);
    g_run.store(true);
    if (stack && R_SUCCEEDED(threadCreate(&g_thread, relayFunc, nullptr, stack, 0x8000, 0x2C, -2)) &&
        R_SUCCEEDED(threadStart(&g_thread)))
        g_made = true;
    else
        g_run.store(false);
}

inline void stop() {
    using namespace detail;
    if (!g_made) return;
    g_run.store(false);
    threadWaitForExit(&g_thread);
    threadClose(&g_thread);
    g_made = false;
}

} // namespace switchu::daemon::usblink
