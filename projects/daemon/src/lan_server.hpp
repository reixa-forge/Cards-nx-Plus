// Non-blocking LAN server for the companion: static files, title icons and phone WebSockets.
// Header-only, POSIX sockets only (no libnx, no threads) so it builds for the Switch and is
// tested on the host. Everything happens in pump(), which never blocks; time comes from
// ServerConfig::nowMs so tests can drive it with a fake clock.
//
// Budgets (the daemon's socket pool and global heap are small and shared):
// - Sockets: never more than 1 listener + maxPhones + 1 plain-HTTP connection + 1 download. A
//   closing phone keeps its phone place until its socket is closed; HTTP is served one connection
//   at a time and the slot stays taken until that socket is closed (including its drain). A file
//   download (/fs/file, read-only SD browsing: lan_fs.hpp) moves to its own slot once its request
//   is read, so the page and icons keep loading while it streams.
// - Memory: every buffer the server owns goes through the byte heap (setByteHeap); the
//   daemon points it at newlib's heap so nothing large lands in HOME's 2 MB global heap.
//   Only the text messages handed to the caller (`in`) and short-lived small values are
//   std::string.
#pragma once

#include "lan_fs.hpp"
#include "lan_http.hpp"

#include <arpa/inet.h>
#include <cerrno>
#include <chrono>
#include <cstdarg>
#include <cstdio>
#include <cstddef>
#include <cstdint>
#include <cstdlib>
#include <deque>
#include <dirent.h>
#include <fcntl.h>
#include <fstream>
#include <functional>
#include <iterator>
#include <map>
#include <new>
#include <netinet/in.h>
#include <poll.h>
#include <string>
#include <string_view>
#include <sys/socket.h>
#include <sys/stat.h>
#include <thread>
#include <unistd.h>
#include <utility>
#include <vector>

namespace switchu::daemon::lan
{

// ---- Pluggable byte heap ---------------------------------------------------------------------

namespace detail
{
inline void* (*g_byteAlloc)(size_t) = &std::malloc;
inline void (*g_byteFree)(void*) = &std::free;
} // namespace detail

// Change only while no LanServer holds buffers (before start / after stop): a buffer must be
// freed by the heap that allocated it.
inline void setByteHeap(void* (*alloc)(size_t), void (*free)(void*))
{
    detail::g_byteAlloc = alloc ? alloc : &std::malloc;
    detail::g_byteFree = free ? free : &std::free;
}

template <class T> struct HeapAllocator
{
    using value_type = T;
    HeapAllocator() noexcept = default;
    template <class U> HeapAllocator(const HeapAllocator<U>&) noexcept {}
    T* allocate(size_t n)
    {
        if (n > (size_t)-1 / sizeof(T)) throw std::bad_alloc();
        void* p = detail::g_byteAlloc(n * sizeof(T));
        if (!p) throw std::bad_alloc();
        return static_cast<T*>(p);
    }
    void deallocate(T* p, size_t) noexcept { detail::g_byteFree(p); }
    template <class U> bool operator==(const HeapAllocator<U>&) const noexcept { return true; }
    template <class U> bool operator!=(const HeapAllocator<U>&) const noexcept { return false; }
};

using Bytes = std::basic_string<char, std::char_traits<char>, HeapAllocator<char>>;

// ---- Server ----------------------------------------------------------------------------------

struct ServerConfig
{
    uint16_t port = 8765;
    std::string root;
    std::string key;
    size_t maxPhones = 2;
    std::function<std::vector<uint8_t>(uint64_t)> icon;
    std::function<uint64_t()> nowMs;
    // Optional: one line per phone that leaves (and why), and per server start/stop. For the
    // daemon's companion.log; empty in tests.
    std::function<void(const char*)> log;
    // Optional: the folder the phone may browse and download from, read-only (/fs/list,
    // /fs/file; "sdmc:" on the Switch, no trailing slash). Empty: those answer 404.
    std::string fsRoot;
};

inline constexpr int kListenBacklog = 2;
inline constexpr size_t kMaxPhoneFrame = 65536;
inline constexpr size_t kMaxQueuedText = 256 * 1024;
inline constexpr size_t kMaxFileBytes = 512 * 1024; // CI fails any page file larger (check_companion_page.py)
inline constexpr uint64_t kStallMs = 30000;
inline constexpr uint64_t kFailCooldownMs = 2000;
inline constexpr uint64_t kHttpRequestMs = 5000;
inline constexpr uint64_t kDrainMs = 1000;      // HTTP: after our FIN, wait this long for the peer's
inline constexpr uint64_t kPhoneCloseMs = 2000; // a closing phone's socket lives at most this long
inline constexpr uint64_t kPhonePingMs = 25000; // ping a phone quiet for this long
inline constexpr uint64_t kPhoneDeadMs = 60000; // drop a phone quiet for this long
inline constexpr size_t kMaxCooldownIps = 64;
inline constexpr size_t kReadChunk = 16384;
// Virtual connections (the USB cable's: usb_link.hpp): no socket, bytes through two buffers.
inline constexpr size_t kMaxVirtual = 8;               // open or waiting at once
inline constexpr size_t kMaxVirtualIn = 128 * 1024;    // from the peer, not yet read by the server
inline constexpr size_t kMaxVirtualOut = 64 * 1024;    // to the peer, not yet taken (then "would block")
inline constexpr uint32_t kVirtualIp = 0x0100007F;     // 127.0.0.1, network order: what logs and limits see
inline constexpr size_t kListPage = 256;           // /fs/list: entries per answer (each one a stat on the SD)
inline constexpr size_t kStreamChunk = 64 * 1024;  // /fs/file: read from the SD this much at a time
inline constexpr int kStreamChunksPerFlush = 8;    // at most this much of a download per pump

class LanServer
{
public:
    LanServer() = default;
    ~LanServer() { stop(); }
    LanServer(const LanServer&) = delete;
    LanServer& operator=(const LanServer&) = delete;

    bool start(const ServerConfig& cfg)
    {
        stop();
        cfg_ = cfg;
        int fd = ::socket(AF_INET, SOCK_STREAM, 0);
        if (fd < 0) return false;
        int one = 1;
        ::setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &one, sizeof one);
        sockaddr_in a{};
        a.sin_family = AF_INET;
        a.sin_port = htons(cfg.port);
        a.sin_addr.s_addr = htonl(INADDR_ANY);
        sockaddr_in b{};
        socklen_t bl = sizeof b;
        if (::bind(fd, reinterpret_cast<sockaddr*>(&a), sizeof a) != 0 || ::listen(fd, kListenBacklog) != 0 ||
            !setNonBlocking(fd) || ::getsockname(fd, reinterpret_cast<sockaddr*>(&b), &bl) != 0)
        {
            ::close(fd);
            return false;
        }
        listenFd_ = fd;
        port_ = ntohs(b.sin_port);
        rbuf_.resize(kReadChunk);
        return true;
    }

    // Closes the listener and every socket and releases every buffer. Idempotent.
    void stop()
    {
        for (Conn& c : conns_)
        {
            if (c.fd >= 0) ::close(c.fd);
            closeSrc(c);
        }
        decltype(conns_)().swap(conns_);
        decltype(vwait_)().swap(vwait_);
        decltype(pfds_)().swap(pfds_);
        Bytes().swap(rbuf_);
        cooldown_.clear();
        if (listenFd_ >= 0) ::close(listenFd_);
        listenFd_ = -1;
        port_ = 0;
    }

    bool listening() const { return listenFd_ >= 0; }
    uint16_t port() const { return port_; }

    // Nothing open but the listener (no phone, no HTTP request, no cable channel): no work for
    // the owner's pump until someone connects. Waits for that, at most [ms], on the listener
    // itself, so an idle server costs one wake per [ms] instead of one per short pump step.
    // Returns true when it waited (false at once: something is open, or not listening).
    bool waitIdle(int ms)
    {
        if (listenFd_ < 0 || !conns_.empty() || !vwait_.empty()) return false;
        // The last wait ended early without a connection to show for it (refused in the
        // cooldown, or nothing to accept after all): a short step first, so a listener that
        // keeps reporting itself ready can never turn this into a busy loop.
        if (idleWokeEmpty_) std::this_thread::sleep_for(std::chrono::milliseconds(kIdleFloorMs));
        pollfd p{listenFd_, POLLIN, 0};
        const int r = ::poll(&p, 1, ms);
        idleWokeEmpty_ = r != 0; // (a connection that follows clears it: see pump)
        if (r < 0) std::this_thread::sleep_for(std::chrono::milliseconds(kIdleFloorMs));
        return true;
    }
    void setKey(std::string key) { cfg_.key = std::move(key); }

    // ---- Virtual connections: a peer that isn't a socket (the USB cable link). They are served
    // exactly like accepted sockets (HTTP one at a time, WebSocket phones, the key check), only
    // their bytes come through virtualWrite and go out through virtualRead. Same thread as pump.

    // A new connection, as if just accepted (it waits for the HTTP slot like a socket in the
    // backlog). 0 if not listening or kMaxVirtual are open.
    int openVirtual()
    {
        if (listenFd_ < 0) return 0;
        size_t open = vwait_.size();
        for (const Conn& c : conns_)
            if (c.vid && !c.dead) open++;
        if (open >= kMaxVirtual) return 0;
        Conn c;
        c.vid = nextVid_;
        nextVid_ = nextVid_ >= 0x7FFFFFFF ? 1 : nextVid_ + 1;
        c.ip = kVirtualIp;
        vwait_.push_back(std::move(c));
        return vwait_.back().vid;
    }

    // Bytes from the peer: as many as fit (kMaxVirtualIn unread at most). 0 if the connection
    // is gone or full.
    size_t virtualWrite(int vid, const void* data, size_t n)
    {
        Conn* c = findVirtual(vid);
        if (!c || c->dead || c->vPeerEof || c->vin.size() >= kMaxVirtualIn) return 0;
        const size_t k = std::min(n, kMaxVirtualIn - c->vin.size());
        c->vin.append(static_cast<const char*>(data), k);
        return k;
    }

    // Up to max bytes for the peer.
    size_t virtualRead(int vid, void* out, size_t max)
    {
        Conn* c = findVirtual(vid);
        if (!c) return 0;
        const size_t n = std::min(max, c->vout.size());
        if (n)
        {
            std::memcpy(out, c->vout.data(), n);
            c->vout.erase(0, n);
        }
        return n;
    }

    // Still open: false once the server has closed it, or shut it down and it was all read.
    bool virtualOpen(int vid)
    {
        Conn* c = findVirtual(vid);
        return c && !c->dead && !(c->shut && c->vout.empty());
    }

    // The peer closed: the server sees end of stream (and drops the connection).
    void virtualClose(int vid)
    {
        if (Conn* c = findVirtual(vid)) c->vPeerEof = true;
    }

    // Open phone sessions (closing phones are not counted here, but still hold a phone place).
    size_t phones() const
    {
        size_t n = 0;
        for (const Conn& c : conns_)
            if (!c.dead && c.state == State::Phone) n++;
        return n;
    }

    // Sockets this server owns right now, listener included.
    size_t openSockets() const
    {
        size_t n = listenFd_ >= 0 ? 1 : 0;
        for (const Conn& c : conns_)
            if (c.fd >= 0) n++;
        return n;
    }

    void pump(std::vector<std::string>& in, std::vector<int>& joined)
    {
        if (listenFd_ < 0) return;
        const uint64_t now = nowMs();
        acceptNew(now);
        if (listenFd_ < 0) return; // the listener died: stopped (the owner starts it again)

        pfds_.clear();
        bool sockets = false;
        for (const Conn& c : conns_)
        {
            pfds_.push_back(pollfd{c.dead || c.vid ? -1 : c.fd, POLLIN, 0});
            sockets = sockets || (!c.dead && !c.vid);
        }
        const bool ready = sockets && ::poll(pfds_.data(), (nfds_t)pfds_.size(), 0) > 0;
        for (size_t i = 0; i < pfds_.size(); i++)
        {
            Conn& c = conns_[i];
            if (c.dead) continue;
            const bool readable = c.vid ? (!c.vin.empty() || c.vPeerEof)
                                        : (ready && (pfds_[i].revents & (POLLIN | POLLHUP | POLLERR)));
            if (readable) readConn(c, in, joined, now);
        }

        for (Conn& c : conns_)
        {
            if (c.dead || c.state != State::Phone) continue;
            if (now - c.lastInbound >= kPhoneDeadMs) hardClose(c, "silent 60 s");
            else if (now - c.lastInbound >= kPhonePingMs && !c.pingSent)
            {
                c.pingSent = true;
                enqueue(c, frame(0x9, nullptr, 0), now);
            }
        }

        for (Conn& c : conns_)
            if (!c.dead && (c.pending() > 0 || (c.state == State::Closing && !c.shut))) flush(c, now);

        for (Conn& c : conns_)
        {
            if (c.dead) continue;
            if (c.state == State::Http && now - c.since >= kHttpRequestMs) hardClose(c, "no request");
            else if (c.pending() > 0 && now - c.lastProgress >= kStallMs) hardClose(c, "send stalled 30 s");
            else if (c.state == State::Upload && now - c.lastInbound >= kStallMs) hardClose(c, "upload stalled 30 s");
            else if (c.state == State::Closing && c.deadline && now >= c.deadline) hardClose(c, "close timed out");
        }
        std::erase_if(conns_, [](const Conn& c) { return c.dead; });
        if (!conns_.empty()) idleWokeEmpty_ = false; // (an early wake that brought someone)

        // A connection closed above frees the HTTP slot: take the next queued one now and
        // read it at once, so back-to-back requests (page, script, icons) are served one per
        // pump instead of one per two.
        const size_t before = conns_.size();
        acceptNew(now);
        if (listenFd_ < 0) return;
        for (size_t i = before; i < conns_.size(); i++)
            if (!conns_[i].dead) readConn(conns_[i], in, joined, now);
        std::erase_if(conns_, [](const Conn& c) { return c.dead; });
    }

    void sendText(const std::string& json) { sendText(json.data(), json.size()); }

    // Text must be UTF-8 or the browser drops the connection (close 1002); broken bytes (a name
    // cut mid-character) go out as U+FFFD. Valid text (all of it, normally) is not copied.
    void sendText(const char* data, size_t n)
    {
        const Bytes f = textFrame(data, n);
        const uint64_t now = nowMs();
        for (Conn& c : conns_)
            if (!c.dead && c.state == State::Phone) queueText(c, f, now);
    }

    void sendTextTo(int phoneId, const std::string& json)
    {
        if (Conn* c = phone(phoneId)) queueText(*c, textFrame(json.data(), json.size()), nowMs());
    }

    // Per phone: dropped while that phone still has unsent bytes.
    void sendBinary(const void* data, size_t n)
    {
        Bytes f;
        const uint64_t now = nowMs();
        for (Conn& c : conns_)
        {
            if (c.dead || c.state != State::Phone || c.pending() > 0) continue;
            if (f.empty()) f = frame(0x2, data, n);
            enqueue(c, f, now);
            flush(c, now);
        }
    }

    // A file download is being sent (the owner may pump more often meanwhile). Its socket can
    // still hold the download slot for a moment after (the drain).
    bool streaming() const
    {
        for (const Conn& c : conns_)
            if (!c.dead && c.isStream && (c.srcLeft > 0 || c.pending() > 0 || c.state == State::Upload)) return true;
        return false;
    }

    size_t pendingBytes(int phoneId) const
    {
        for (const Conn& c : conns_)
            if (!c.dead && c.state == State::Phone && c.id == phoneId) return c.pending();
        return 0;
    }

private:
    enum class State { Http, Phone, Closing, Upload };

    struct Conn
    {
        int fd = -1;
        int vid = 0;          // a virtual connection (no socket: vin and vout instead)
        Bytes vin, vout;      // virtual: from the peer, to the peer
        bool vPeerEof = false; // virtual: the peer closed
        State state = State::Http;
        bool isPhone = false; // upgraded (also while closing): holds a phone place, not the HTTP slot
        bool isStream = false; // a file download: holds the download slot, not the HTTP slot
        int src = -1;          // download: the file, until its last byte is read
        uint64_t srcLeft = 0;  // download: bytes still to read from src
        int dst = -1;          // upload: the part file being written
        uint64_t dstLeft = 0;  // upload: body bytes still to come
        Bytes part, target;    // upload: the part file's path and the file's own
        int id = 0;
        uint32_t ip = 0;
        bool dead = false;
        bool shut = false;    // our side shut down for writing; draining
        bool pingSent = false;
        uint64_t since = 0;   // accept time
        uint64_t lastProgress = 0;
        uint64_t lastInbound = 0;
        uint64_t deadline = 0; // Closing: hard close at this time (0 = none)
        Bytes in;
        Bytes cur; // the one frame/response being sent
        size_t curOff = 0;
        std::deque<Bytes, HeapAllocator<Bytes>> queue; // whole frames not started yet
        size_t queued = 0;
        size_t pending() const { return cur.size() - curOff + queued; }
    };

    using CooldownMap =
        std::map<uint32_t, uint64_t, std::less<uint32_t>, HeapAllocator<std::pair<const uint32_t, uint64_t>>>;

    ServerConfig cfg_;
    int listenFd_ = -1;
    uint16_t port_ = 0;
    int nextId_ = 1;
    std::vector<Conn, HeapAllocator<Conn>> conns_;
    // Virtual connections waiting for the HTTP slot (a vector: an empty one holds no memory,
    // which stop() relies on; it is short).
    std::vector<Conn, HeapAllocator<Conn>> vwait_;
    int nextVid_ = 1;
    std::vector<pollfd, HeapAllocator<pollfd>> pfds_;
    Bytes rbuf_;
    CooldownMap cooldown_; // ip (network order) -> failure time
    bool idleWokeEmpty_ = false; // waitIdle's last wait ended early (see there)
    static constexpr int kIdleFloorMs = 50;

#ifdef MSG_NOSIGNAL
    static constexpr int kSendFlags = MSG_NOSIGNAL;
#else
    static constexpr int kSendFlags = 0;
#endif

    uint64_t nowMs() const
    {
        if (cfg_.nowMs) return cfg_.nowMs();
        return (uint64_t)std::chrono::duration_cast<std::chrono::milliseconds>(
                   std::chrono::steady_clock::now().time_since_epoch())
            .count();
    }

    static bool setNonBlocking(int fd)
    {
        int fl = ::fcntl(fd, F_GETFL, 0);
        return fl >= 0 && ::fcntl(fd, F_SETFL, fl | O_NONBLOCK) == 0;
    }

    static bool wouldBlock(int e) { return e == EAGAIN || e == EWOULDBLOCK || e == EINTR; }

    // Same layout as lan_http's encodeFrame, into the byte heap.
    static Bytes textFrame(const char* data, size_t n)
    {
        const std::string_view text(data, n);
        if (validUtf8(text)) return frame(0x1, data, n);
        const std::string fixed = toValidUtf8(text);
        return frame(0x1, fixed.data(), fixed.size());
    }

    static Bytes frame(uint8_t opcode, const void* data, size_t n)
    {
        Bytes f;
        f.reserve(n + 10);
        f += (char)(0x80 | (opcode & 0x0F));
        if (n < 126) f += (char)n;
        else if (n < 65536) { f += (char)126; f += (char)(n >> 8); f += (char)(n & 0xFF); }
        else
        {
            f += (char)127;
            for (int i = 7; i >= 0; i--) f += (char)((uint64_t)n >> (8 * i));
        }
        if (n) f.append(static_cast<const char*>(data), n);
        return f;
    }

    // Same layout as lan_http's httpResponse; the body is appended by the caller.
    static Bytes responseHead(int status, std::string_view reason, std::string_view type, size_t bodyLen,
                              std::string_view extra = {}, std::string_view cache = "no-cache")
    {
        Bytes r;
        r.reserve(160 + extra.size() + (bodyLen <= kMaxFileBytes ? bodyLen : 0)); // (a download's body is streamed)
        r += "HTTP/1.1 ";
        r += std::to_string(status).c_str();
        r += ' ';
        r.append(reason.data(), reason.size());
        r += "\r\nContent-Type: ";
        r.append(type.data(), type.size());
        r += "\r\nContent-Length: ";
        r += std::to_string(bodyLen).c_str();
        r += "\r\nConnection: close\r\nCache-Control: ";
        r.append(cache.data(), cache.size());
        r += "\r\n";
        r.append(extra.data(), extra.size());
        r += "\r\n";
        return r;
    }

    Conn* phone(int id)
    {
        for (Conn& c : conns_)
            if (!c.dead && c.state == State::Phone && c.id == id) return &c;
        return nullptr;
    }

    Conn* findVirtual(int vid)
    {
        if (!vid) return nullptr;
        for (Conn& c : conns_)
            if (c.vid == vid) return &c;
        for (Conn& c : vwait_)
            if (c.vid == vid) return &c;
        return nullptr;
    }

    bool slotBusy() const
    {
        for (const Conn& c : conns_)
            if (!c.dead && !c.isPhone && !c.isStream) return true;
        return false;
    }

    size_t phoneSockets() const
    {
        size_t n = 0;
        for (const Conn& c : conns_)
            if (!c.dead && c.isPhone) n++;
        return n;
    }

    bool inCooldown(uint32_t ip, uint64_t now)
    {
        auto it = cooldown_.find(ip);
        if (it == cooldown_.end()) return false;
        if (now - it->second < kFailCooldownMs) return true;
        cooldown_.erase(it);
        return false;
    }

    void keyFailed(uint32_t ip, uint64_t now)
    {
        if (cooldown_.size() >= kMaxCooldownIps)
        {
            for (auto it = cooldown_.begin(); it != cooldown_.end();)
                it = now - it->second >= kFailCooldownMs ? cooldown_.erase(it) : std::next(it);
            if (cooldown_.size() >= kMaxCooldownIps) cooldown_.erase(cooldown_.begin());
        }
        cooldown_[ip] = now;
    }

    bool keyOk(const Request& r) const
    {
        return !cfg_.key.empty() && keysEqual(queryParam(r.query, "key"), cfg_.key);
    }

    void acceptNew(uint64_t now)
    {
        // Plain HTTP is handled one connection at a time; the rest wait in the backlog (and
        // virtual ones in vwait_, taken first: the cable's peer is the one in hand).
        while (!slotBusy() && !vwait_.empty())
        {
            Conn c = std::move(vwait_.front());
            vwait_.erase(vwait_.begin());
            c.since = now;
            c.lastProgress = now;
            conns_.push_back(std::move(c));
        }
        for (int i = 0; i < 16 && !slotBusy(); i++)
        {
            sockaddr_in a{};
            socklen_t al = sizeof a;
            int fd = ::accept(listenFd_, reinterpret_cast<sockaddr*>(&a), &al);
            if (fd < 0)
            {
                const int e = errno;
                if (e == EINTR || e == ECONNABORTED) continue; // that one is gone; try the next
                if (e == EAGAIN || e == EWOULDBLOCK) return;   // nothing waiting
                // Anything else (e.g. the network went down under the listener) will not heal:
                // stop, so listening() is false and the owner starts a fresh listener.
                note("accept failed (errno %d): stopping", e);
                stop();
                return;
            }
            const uint32_t ip = a.sin_addr.s_addr;
            if (inCooldown(ip, now))
                note("ignored %u.%u.%u.%u (2 s pause after a wrong key)", ip & 0xFF, (ip >> 8) & 0xFF, (ip >> 16) & 0xFF,
                     ip >> 24);
            if (inCooldown(ip, now) || !setNonBlocking(fd))
            {
                ::close(fd); // no bytes sent
                continue;
            }
            Conn c;
            c.fd = fd;
            c.ip = ip;
            c.since = now;
            c.lastProgress = now;
            conns_.push_back(std::move(c));
        }
    }

    void note(const char* fmt, ...)
    {
        if (!cfg_.log) return;
        char line[160];
        va_list ap;
        va_start(ap, fmt);
        std::vsnprintf(line, sizeof line, fmt, ap);
        va_end(ap);
        cfg_.log(line);
    }

    void hardClose(Conn& c, const char* why)
    {
        if (c.isPhone && !c.dead) note("phone %d dropped: %s (errno %d, pending %zu)", c.id, why, errno, c.pending());
        if (c.isStream && !c.dead && c.srcLeft > 0) note("download cut: %s (%llu bytes not sent)", why, (unsigned long long)c.srcLeft);
        if (c.isStream && !c.dead && c.state == State::Upload)
            note("upload cut: %s (%llu bytes not received)", why, (unsigned long long)c.dstLeft);
        closeSrc(c);
        if (c.fd >= 0) ::close(c.fd);
        c.fd = -1;
        c.dead = true;
    }

    static void enqueue(Conn& c, Bytes f, uint64_t now)
    {
        if (c.pending() == 0) c.lastProgress = now;
        c.queued += f.size();
        c.queue.push_back(std::move(f));
    }

    void queueText(Conn& c, Bytes f, uint64_t now)
    {
        enqueue(c, std::move(f), now);
        if (c.queued > kMaxQueuedText) hardClose(c, "text queue over 256 KB");
        else flush(c, now);
    }

    static void closeSrc(Conn& c)
    {
        if (c.src >= 0) ::close(c.src);
        c.src = -1;
        if (c.dst >= 0) // an upload that didn't finish: its part file goes
        {
            ::close(c.dst);
            c.dst = -1;
            if (!c.part.empty()) ::unlink(c.part.c_str());
        }
    }

    // The next piece of a download into c.cur (whose buffer is reused). False if the file
    // ended early or failed: the response's length can't be kept, so the caller drops it.
    bool refill(Conn& c)
    {
        const size_t want = c.srcLeft < kStreamChunk ? (size_t)c.srcLeft : kStreamChunk;
        c.cur.resize(want);
        size_t got = 0;
        while (got < want)
        {
            const ssize_t n = ::read(c.src, c.cur.data() + got, want - got);
            if (n < 0 && errno == EINTR) continue;
            if (n <= 0) return false;
            got += (size_t)n;
        }
        c.srcLeft -= want;
        if (c.srcLeft == 0)
        {
            closeSrc(c);
            note("download sent");
        }
        return true;
    }

    void flush(Conn& c, uint64_t now)
    {
        int chunks = 0;
        while (true)
        {
            if (c.curOff == c.cur.size())
            {
                c.curOff = 0;
                if (!c.queue.empty())
                {
                    c.cur = std::move(c.queue.front());
                    c.queue.pop_front();
                    c.queued -= c.cur.size();
                }
                else if (c.srcLeft > 0 && chunks < kStreamChunksPerFlush)
                {
                    chunks++;
                    if (!refill(c))
                    {
                        hardClose(c, "file read failed");
                        return;
                    }
                }
                else
                {
                    // Nothing to send now. A download keeps its buffer for the next piece.
                    if (c.srcLeft > 0) c.cur.clear();
                    else Bytes().swap(c.cur);
                    break;
                }
            }
            ssize_t n;
            if (c.vid)
            {
                if (c.vout.size() >= kMaxVirtualOut)
                {
                    n = -1;
                    errno = EAGAIN;
                }
                else
                {
                    const size_t k = std::min(c.cur.size() - c.curOff, kMaxVirtualOut - c.vout.size());
                    c.vout.append(c.cur.data() + c.curOff, k);
                    n = (ssize_t)k;
                }
            }
            else
                n = ::send(c.fd, c.cur.data() + c.curOff, c.cur.size() - c.curOff, kSendFlags);
            if (n > 0)
            {
                c.curOff += (size_t)n;
                c.lastProgress = now;
                continue;
            }
            if (n < 0 && wouldBlock(errno)) break;
            hardClose(c, "send failed");
            return;
        }
        if (c.state == State::Closing && c.pending() == 0 && c.srcLeft == 0 && !c.shut)
        {
            // Everything sent: half-close and drain the peer, so close() does not reset the
            // connection (which can discard our response) while request bytes are unread.
            // The socket keeps its place (HTTP slot or phone place) until it is closed.
            if (!c.vid) ::shutdown(c.fd, SHUT_WR); // (virtual: virtualOpen turns false once vout is read)
            c.shut = true;
            if (!c.isPhone) c.deadline = now + kDrainMs;
        }
    }

    void reply(Conn& c, Bytes response, uint64_t now)
    {
        c.state = State::Closing;
        c.deadline = 0; // the stall rule covers a slow reader
        Bytes().swap(c.in);
        enqueue(c, std::move(response), now);
        flush(c, now);
    }

    void reply(Conn& c, int code, std::string_view reason, std::string_view type, const void* body, size_t n,
               uint64_t now, std::string_view extra = {}, std::string_view cache = "no-cache")
    {
        Bytes r = responseHead(code, reason, type, n, extra, cache);
        if (n) r.append(static_cast<const char*>(body), n);
        reply(c, std::move(r), now);
    }

    void replyStatus(Conn& c, int code, std::string_view reason, uint64_t now, std::string_view extra = {})
    {
        note("  -> %d %.40s", code, std::string(reason).c_str());
        reply(c, code, reason, "text/plain; charset=utf-8", reason.data(), reason.size(), now, extra);
    }

    void closePhone(Conn& c, const char* payload, size_t n, uint64_t now)
    {
        if (c.state == State::Phone)
            note("phone %d closing: code %u", c.id, n >= 2 ? ((unsigned)(uint8_t)payload[0] << 8) | (uint8_t)payload[1] : 0u);
        c.state = State::Closing;
        Bytes().swap(c.in);
        c.deadline = now + kPhoneCloseMs;
        enqueue(c, frame(0x8, payload, n), now);
        flush(c, now);
    }

    void closePhone(Conn& c, uint16_t code, uint64_t now)
    {
        const char p[2] = {(char)(code >> 8), (char)(code & 0xFF)};
        closePhone(c, p, 2, now);
    }

    void readConn(Conn& c, std::vector<std::string>& in, std::vector<int>& joined, uint64_t now)
    {
        for (int i = 0; i < 8 && !c.dead; i++)
        {
            ssize_t n;
            if (c.vid)
            {
                if (!c.vin.empty())
                {
                    n = (ssize_t)std::min(rbuf_.size(), c.vin.size());
                    std::memcpy(rbuf_.data(), c.vin.data(), (size_t)n);
                    c.vin.erase(0, (size_t)n);
                }
                else if (c.vPeerEof)
                    n = 0;
                else
                {
                    n = -1;
                    errno = EAGAIN;
                }
            }
            else
                n = ::recv(c.fd, rbuf_.data(), rbuf_.size(), 0);
            if (n == 0)
            {
                hardClose(c, "phone closed (EOF)");
                return;
            }
            if (n < 0)
            {
                if (!wouldBlock(errno)) hardClose(c, "recv failed");
                return;
            }
            if (c.state == State::Closing) continue; // drained and discarded
            if (c.state == State::Upload)
            {
                c.lastInbound = now;
                uploadBytes(c, rbuf_.data(), (size_t)n, now);
                if ((size_t)n < rbuf_.size()) return;
                continue;
            }
            c.in.append(rbuf_.data(), (size_t)n);
            if (c.state == State::Http) handleHttp(c, in, joined, now);
            else
            {
                c.lastInbound = now;
                c.pingSent = false;
                handleFrames(c, in, now);
            }
            if ((size_t)n < rbuf_.size()) return;
        }
    }

    void handleHttp(Conn& c, std::vector<std::string>& in, std::vector<int>& joined, uint64_t now)
    {
        Request r;
        size_t used = 0;
        switch (parseRequest(std::string_view(c.in.data(), c.in.size()), r, used))
        {
        case Parse::Incomplete: return;
        case Parse::TooLarge: replyStatus(c, 431, "Request Header Fields Too Large", now); return;
        case Parse::Bad: replyStatus(c, 400, "Bad Request", now); return;
        case Parse::Ok: break;
        }
        c.in.erase(0, used);
        // (the path only: the query carries the pairing key)
        note("http %.8s %.80s from %u.%u.%u.%u", r.method.c_str(), r.path.c_str(), c.ip & 0xFF, (c.ip >> 8) & 0xFF,
             (c.ip >> 16) & 0xFF, c.ip >> 24);
        if (r.method == "PUT" && r.path == "/fs/file")
            handleFsUpload(c, r, now);
        else if (r.method == "POST" && (r.path == "/fs/mkdir" || r.path == "/fs/rename" || r.path == "/fs/delete"))
            handleFsChange(c, r, now);
        else if (r.method != "GET")
            replyStatus(c, 405, "Method Not Allowed", now, "Allow: GET\r\n");
        else if (r.path == "/ws")
            handleUpgrade(c, r, in, joined, now);
        else if (r.path.rfind("/icon/", 0) == 0)
            handleIcon(c, r, now);
        else if (r.path == "/fs/list")
            handleFsList(c, r, now);
        else if (r.path == "/fs/file")
            handleFsFile(c, r, now);
        else
            handleFile(c, r, now);
    }

    static bool equalsLower(std::string_view s, std::string_view lowerWord)
    {
        if (s.size() != lowerWord.size()) return false;
        for (size_t i = 0; i < s.size(); i++)
        {
            char ch = s[i];
            if (ch >= 'A' && ch <= 'Z') ch = (char)(ch - 'A' + 'a');
            if (ch != lowerWord[i]) return false;
        }
        return true;
    }

    static std::string_view header(const Request& r, const char* name)
    {
        auto it = r.headers.find(name);
        return it == r.headers.end() ? std::string_view() : std::string_view(it->second);
    }

    void handleUpgrade(Conn& c, const Request& r, std::vector<std::string>& in, std::vector<int>& joined,
                       uint64_t now)
    {
        if (!keyOk(r))
        {
            keyFailed(c.ip, now);
            replyStatus(c, 403, "Forbidden", now);
            return;
        }
        const std::string_view wsKey = header(r, "sec-websocket-key");
        if (!equalsLower(header(r, "upgrade"), "websocket") || wsKey.empty())
        {
            replyStatus(c, 400, "Bad Request", now);
            return;
        }
        if (phoneSockets() >= cfg_.maxPhones) // closing phones still hold their place
        {
            replyStatus(c, 503, "Service Unavailable", now);
            return;
        }
        c.state = State::Phone;
        c.isPhone = true;
        c.id = nextId_++;
        c.lastInbound = now;
        joined.push_back(c.id);
        const std::string accept = wsAccept(wsKey);
        Bytes head = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                     "Sec-WebSocket-Accept: ";
        head.append(accept.data(), accept.size());
        head += "\r\n\r\n";
        enqueue(c, std::move(head), now);
        flush(c, now);
        if (!c.dead && !c.in.empty()) handleFrames(c, in, now);
    }

    void handleIcon(Conn& c, const Request& r, uint64_t now)
    {
        if (!keyOk(r))
        {
            keyFailed(c.ip, now);
            replyStatus(c, 403, "Forbidden", now);
            return;
        }
        uint64_t tid = 0;
        std::vector<uint8_t> data;
        if (parseTid(std::string_view(r.path).substr(6), tid) && cfg_.icon) data = cfg_.icon(tid);
        if (data.empty())
        {
            replyStatus(c, 404, "Not Found", now);
            return;
        }
        const char* type = "application/octet-stream";
        if (data.size() >= 2 && data[0] == 0xFF && data[1] == 0xD8) type = "image/jpeg";
        else if (data.size() >= 4 && data[0] == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G')
            type = "image/png";
        // A title's icon does not change: the phone may keep it a day (pages stay no-cache).
        reply(c, 200, "OK", type, data.data(), data.size(), now, {}, "private, max-age=86400");
    }

    enum class FileRead { Ok, Missing, TooLarge };

    // Builds the whole 200 response (head + body) in `out`, reading the file straight into it.
    FileRead fileResponse(const std::string& rel, const char* type, Bytes& out) const
    {
        std::ifstream f;
        f.rdbuf()->pubsetbuf(nullptr, 0); // unbuffered: no stream buffer on the global heap
        f.open(cfg_.root + "/" + rel, std::ios::binary);
        if (!f) return FileRead::Missing;
        f.seekg(0, std::ios::end);
        const std::streamoff size = f.tellg();
        if (size < 0) return FileRead::Missing;
        if ((uint64_t)size > kMaxFileBytes) return FileRead::TooLarge; // never read
        f.seekg(0, std::ios::beg);
        out = responseHead(200, "OK", type, (size_t)size);
        const size_t head = out.size();
        out.resize(head + (size_t)size);
        if (size > 0 && !f.read(out.data() + head, size)) return FileRead::Missing;
        return FileRead::Ok;
    }

    void handleFile(Conn& c, const Request& r, uint64_t now)
    {
        auto rel = safeRelativePath(r.path);
        const char* type = rel ? mimeFor(*rel) : nullptr;
        if (!type)
        {
            replyStatus(c, 404, "Not Found", now);
            return;
        }
        Bytes resp;
        switch (fileResponse(*rel, type, resp))
        {
        case FileRead::Ok: reply(c, std::move(resp), now); return;
        case FileRead::TooLarge: replyStatus(c, 500, "File Too Large", now); return;
        case FileRead::Missing:
            if (*rel == "index.html") reply(c, 200, "OK", type, kMissingPage.data(), kMissingPage.size(), now);
            else replyStatus(c, 404, "Not Found", now);
            return;
        }
    }

    // ---- /fs: read-only browsing of cfg_.fsRoot (lan_fs.hpp checks the paths) ----

    // The checked path of an /fs request, or nullopt after answering it (403/404/400).
    std::optional<std::string> fsRequest(Conn& c, const Request& r, uint64_t now)
    {
        if (cfg_.fsRoot.empty())
        {
            replyStatus(c, 404, "Not Found", now);
            return std::nullopt;
        }
        if (!keyOk(r))
        {
            keyFailed(c.ip, now);
            replyStatus(c, 403, "Forbidden", now);
            return std::nullopt;
        }
        auto path = fsPath(queryParam(r.query, "path"));
        if (!path) replyStatus(c, 400, "Bad Path", now);
        return path;
    }

    std::string fsFull(const std::string& path) const { return path == "/" ? cfg_.fsRoot + "/" : cfg_.fsRoot + path; }

    // {"path":"/a","entries":[{"name":"x","dir":false,"size":1,"mtime":2},...],"next":256}: up to
    // kListPage entries from the `from`-th on (readdir order; the phone sorts), "next" null at the end.
    void handleFsList(Conn& c, const Request& r, uint64_t now)
    {
        auto path = fsRequest(c, r, now);
        if (!path) return;
        size_t from = 0;
        {
            const std::string f = queryParam(r.query, "from");
            if (f.size() > 9 || f.find_first_not_of("0123456789") != std::string::npos)
            {
                replyStatus(c, 400, "Bad Request", now);
                return;
            }
            if (!f.empty()) from = (size_t)std::strtoul(f.c_str(), nullptr, 10);
        }
        const std::string full = fsFull(*path);
        DIR* d = ::opendir(full.c_str());
        if (!d)
        {
            struct stat st{};
            const bool file = ::stat(full.c_str(), &st) == 0 && !S_ISDIR(st.st_mode);
            replyStatus(c, file ? 400 : 404, file ? "Not A Folder" : "Not Found", now);
            return;
        }
        Bytes body;
        body.reserve(4096);
        body += "{\"path\":";
        appendJsonString(body, toValidUtf8(*path));
        body += ",\"entries\":[";
        size_t index = 0, listed = 0;
        bool more = false;
        std::string child;
        while (const dirent* e = ::readdir(d))
        {
            const std::string_view name = e->d_name;
            if (name == "." || name == "..") continue;
            if (index++ < from) continue;
            if (listed == kListPage)
            {
                more = true;
                break;
            }
            child = full;
            if (child.back() != '/') child += '/';
            child += name;
            struct stat st{};
            const bool known = ::stat(child.c_str(), &st) == 0;
            bool dir = known ? S_ISDIR(st.st_mode) : false;
#ifdef DT_DIR
            if (!known) dir = e->d_type == DT_DIR;
#endif
            if (listed++) body += ',';
            body += "{\"name\":";
            appendJsonString(body, toValidUtf8(name));
            body += dir ? ",\"dir\":true" : ",\"dir\":false";
            body += ",\"size\":";
            body += std::to_string(known && !dir ? (unsigned long long)st.st_size : 0ULL).c_str();
            body += ",\"mtime\":";
            body += std::to_string(known && st.st_mtime > 0 ? (long long)st.st_mtime : 0LL).c_str();
            body += '}';
        }
        ::closedir(d);
        body += "],\"next\":";
        body += more ? std::to_string(from + kListPage).c_str() : "null";
        body += '}';
        reply(c, 200, "OK", "application/json", body.data(), body.size(), now);
    }

    // The file at `path`, streamed from its own slot (one download at a time). Supports one
    // Range (resuming), answers 206/416 for it.
    void handleFsFile(Conn& c, const Request& r, uint64_t now)
    {
        auto path = fsRequest(c, r, now);
        if (!path) return;
        for (const Conn& o : conns_)
            if (!o.dead && o.isStream)
            {
                replyStatus(c, 503, "One Download At A Time", now, "Retry-After: 2\r\n");
                return;
            }
        const std::string full = fsFull(*path);
        const int fd = ::open(full.c_str(), O_RDONLY);
        struct stat st{};
        if (fd < 0 || ::fstat(fd, &st) != 0 || !S_ISREG(st.st_mode))
        {
            if (fd >= 0) ::close(fd);
            replyStatus(c, 404, "Not Found", now);
            return;
        }
        const uint64_t size = (uint64_t)st.st_size;
        const ByteRange range = parseRange(header(r, "range"), size);
        if (range.kind == ByteRange::Unsatisfiable)
        {
            ::close(fd);
            replyStatus(c, 416, "Range Not Satisfiable", now, "Content-Range: bytes */" + std::to_string(size) + "\r\n");
            return;
        }
        uint64_t first = 0, length = size;
        if (range.kind == ByteRange::Part)
        {
            first = range.first;
            length = range.last - range.first + 1;
            if (::lseek(fd, (off_t)first, SEEK_SET) != (off_t)first)
            {
                ::close(fd);
                replyStatus(c, 500, "Seek Failed", now);
                return;
            }
        }
        std::string extra = "Accept-Ranges: bytes\r\nX-Content-Type-Options: nosniff\r\nContent-Disposition: ";
        extra += contentDisposition(toValidUtf8(baseName(*path)));
        extra += "\r\n";
        if (range.kind == ByteRange::Part)
            extra += "Content-Range: bytes " + std::to_string(first) + "-" + std::to_string(range.last) + "/" +
                     std::to_string(size) + "\r\n";
        const bool part = range.kind == ByteRange::Part;
        Bytes head = responseHead(part ? 206 : 200, part ? "Partial Content" : "OK", "application/octet-stream",
                                  (size_t)length, extra, "no-store");
        note("download %llu bytes from %llu", (unsigned long long)length, (unsigned long long)first);
        c.isStream = true; // the HTTP slot is free again: the next request is taken at once
        c.src = fd;
        c.srcLeft = length;
        if (length == 0) closeSrc(c);
        reply(c, std::move(head), now);
    }

    // ---- /fs changes: upload, new folder, rename, delete (never under fsProtected paths) ----

    bool transferBusy() const
    {
        for (const Conn& o : conns_)
            if (!o.dead && o.isStream) return true;
        return false;
    }

    static bool exists(const std::string& p)
    {
        struct stat st{};
        return ::stat(p.c_str(), &st) == 0;
    }

    static bool isDir(const std::string& p)
    {
        struct stat st{};
        return ::stat(p.c_str(), &st) == 0 && S_ISDIR(st.st_mode);
    }

    // PUT /fs/file?path=: the body (Content-Length, at most kMaxUpload) becomes a new file. It is
    // written to ".<name>.cardsnx-part" beside it and renamed when complete, so a cut upload leaves
    // nothing; an existing file is never replaced (409). Shares the download slot (one transfer).
    void handleFsUpload(Conn& c, const Request& r, uint64_t now)
    {
        auto path = fsRequest(c, r, now);
        if (!path) return;
        if (fsProtected(*path))
        {
            replyStatus(c, 403, "Protected Folder", now);
            return;
        }
        const std::string_view len = header(r, "content-length");
        uint64_t size = 0;
        bool ok = !len.empty() && len.size() <= 12 && header(r, "transfer-encoding").empty();
        for (char ch : len)
        {
            if (ch < '0' || ch > '9') ok = false;
            else size = size * 10 + (uint64_t)(ch - '0');
        }
        if (!ok)
        {
            replyStatus(c, 411, "Length Required", now);
            return;
        }
        if (size > kMaxUpload)
        {
            replyStatus(c, 413, "File Too Large", now);
            return;
        }
        if (transferBusy())
        {
            replyStatus(c, 503, "One Transfer At A Time", now, "Retry-After: 2\r\n");
            return;
        }
        const std::string full = fsFull(*path);
        const std::string parent = full.substr(0, full.rfind('/') + 1);
        if (!isDir(parent))
        {
            replyStatus(c, 404, "Not Found", now);
            return;
        }
        if (exists(full))
        {
            replyStatus(c, 409, "Already There", now);
            return;
        }
        const std::string part = parent + "." + std::string(baseName(*path)) + ".cardsnx-part";
        const int fd = ::open(part.c_str(), O_WRONLY | O_CREAT | O_TRUNC, 0666);
        if (fd < 0)
        {
            replyStatus(c, 500, "Can't Write", now);
            return;
        }
        note("upload %llu bytes", (unsigned long long)size);
        c.isStream = true; // the HTTP slot is free again
        c.state = State::Upload;
        c.dst = fd;
        c.dstLeft = size;
        c.part.assign(part.data(), part.size());
        c.target.assign(full.data(), full.size());
        c.lastInbound = now;
        Bytes early;
        early.swap(c.in); // body bytes that came with the head
        uploadBytes(c, early.data(), early.size(), now);
    }

    void uploadBytes(Conn& c, const char* data, size_t n, uint64_t now)
    {
        const size_t take = (uint64_t)n < c.dstLeft ? n : (size_t)c.dstLeft; // (anything after the body is ignored)
        size_t off = 0;
        while (off < take)
        {
            const ssize_t w = ::write(c.dst, data + off, take - off);
            if (w < 0 && errno == EINTR) continue;
            if (w <= 0)
            {
                closeSrc(c); // (removes the part file)
                note("upload write failed (errno %d)", errno);
                replyStatus(c, 507, "Can't Write (Card Full?)", now);
                return;
            }
            off += (size_t)w;
        }
        c.dstLeft -= take;
        if (c.dstLeft > 0) return;
        const bool closed = ::close(c.dst) == 0;
        c.dst = -1;
        const std::string part(c.part.data(), c.part.size()), target(c.target.data(), c.target.size());
        if (!closed || exists(target) || ::rename(part.c_str(), target.c_str()) != 0)
        {
            ::unlink(part.c_str());
            const bool there = closed && exists(target);
            note("upload not saved (errno %d)", errno);
            replyStatus(c, there ? 409 : 500, there ? "Already There" : "Can't Write", now);
            return;
        }
        note("upload saved");
        reply(c, 201, "Created", "text/plain; charset=utf-8", "Created", 7, now);
    }

    // Removes `full` (a file, or a folder with everything in it), at most kMaxDeleteDepth deep.
    // False on the first failure (what was removed before it stays removed).
    static bool removeTree(const std::string& full, int depth, size_t& count)
    {
        struct stat st{};
        if (::stat(full.c_str(), &st) != 0) return false;
        if (!S_ISDIR(st.st_mode))
        {
            if (::unlink(full.c_str()) != 0) return false;
            count++;
            return true;
        }
        if (depth >= 24) return false;
        // A few names at a time (memory stays small however big the folder), each removed with
        // the folder closed (removing while iterating is not safe everywhere); then look again.
        std::vector<std::string> names;
        while (true)
        {
            names.clear();
            DIR* d = ::opendir(full.c_str());
            if (!d) return false;
            while (const dirent* e = ::readdir(d))
            {
                const std::string_view n = e->d_name;
                if (n != "." && n != "..") names.emplace_back(n);
                if (names.size() == 64) break;
            }
            ::closedir(d);
            if (names.empty()) break;
            for (const std::string& n : names)
                if (!removeTree(full + (full.back() == '/' ? "" : "/") + n, depth + 1, count)) return false;
        }
        if (::rmdir(full.c_str()) != 0) return false;
        count++;
        return true;
    }

    // POST /fs/mkdir?path= (201), /fs/rename?path=&to=<new name> (same folder, 200),
    // /fs/delete?path= (a file or a whole folder, 200). 409 when the name is taken.
    void handleFsChange(Conn& c, const Request& r, uint64_t now)
    {
        auto path = fsRequest(c, r, now);
        if (!path) return;
        if (fsProtected(*path))
        {
            replyStatus(c, 403, "Protected Folder", now);
            return;
        }
        if (transferBusy() && r.path == "/fs/delete")
        {
            // (it could be the file being sent or written)
            replyStatus(c, 503, "Wait For The Transfer", now, "Retry-After: 2\r\n");
            return;
        }
        const std::string full = fsFull(*path);
        const std::string parent = full.substr(0, full.rfind('/') + 1);
        if (r.path == "/fs/mkdir")
        {
            if (!isDir(parent)) replyStatus(c, 404, "Not Found", now);
            else if (exists(full)) replyStatus(c, 409, "Already There", now);
            else if (::mkdir(full.c_str(), 0777) != 0) replyStatus(c, 500, "Can't Write", now);
            else
            {
                note("folder made");
                reply(c, 201, "Created", "text/plain; charset=utf-8", "Created", 7, now);
            }
            return;
        }
        if (!exists(full))
        {
            replyStatus(c, 404, "Not Found", now);
            return;
        }
        if (r.path == "/fs/rename")
        {
            auto to = fsName(queryParam(r.query, "to"));
            if (!to)
            {
                replyStatus(c, 400, "Bad Name", now);
                return;
            }
            const std::string dest = parent + *to;
            const std::string destPath = path->substr(0, path->rfind('/') + 1) + *to;
            if (fsProtected(destPath)) replyStatus(c, 403, "Protected Folder", now);
            else if (dest == full) reply(c, 200, "OK", "text/plain; charset=utf-8", "OK", 2, now);
            else if (exists(dest)) replyStatus(c, 409, "Already There", now);
            else if (::rename(full.c_str(), dest.c_str()) != 0) replyStatus(c, 500, "Can't Rename", now);
            else
            {
                note("renamed");
                reply(c, 200, "OK", "text/plain; charset=utf-8", "OK", 2, now);
            }
            return;
        }
        size_t count = 0;
        const bool ok = removeTree(full, 0, count);
        note("deleted %zu items%s", count, ok ? "" : " (then failed)");
        const std::string body = "{\"deleted\":" + std::to_string(count) + "}";
        if (ok) reply(c, 200, "OK", "application/json", body.data(), body.size(), now);
        else replyStatus(c, 500, "Delete Failed Part Way", now);
    }

    // Header of a client frame; same rules as lan_http's decodeFrame, without copying the payload.
    struct FrameHead
    {
        uint8_t opcode = 0;
        size_t payloadAt = 0;
        size_t len = 0;
        uint8_t mask[4] = {};
    };

    static FrameParse peekFrame(const char* p, size_t n, FrameHead& h)
    {
        if (n < 2) return FrameParse::Incomplete;
        const uint8_t b0 = (uint8_t)p[0], b1 = (uint8_t)p[1];
        if (!(b0 & 0x80) || (b0 & 0x70)) return FrameParse::Bad;
        const uint8_t opcode = b0 & 0x0F;
        if (opcode == 0) return FrameParse::Bad;
        if (!(b1 & 0x80)) return FrameParse::Bad;
        uint64_t len = b1 & 0x7F;
        size_t pos = 2;
        if (len == 126)
        {
            if (n < 4) return FrameParse::Incomplete;
            len = (uint64_t)(uint8_t)p[2] << 8 | (uint8_t)p[3];
            pos = 4;
        }
        else if (len == 127)
        {
            if (n < 10) return FrameParse::Incomplete;
            len = 0;
            for (int i = 0; i < 8; i++) len = (len << 8) | (uint8_t)p[2 + i];
            pos = 10;
        }
        if (len > kMaxPhoneFrame) return FrameParse::TooLarge;
        if (n < pos + 4 + len) return FrameParse::Incomplete;
        for (int i = 0; i < 4; i++) h.mask[i] = (uint8_t)p[pos + i];
        h.opcode = opcode;
        h.payloadAt = pos + 4;
        h.len = (size_t)len;
        return FrameParse::Ok;
    }

    static void unmask(const char* src, const FrameHead& h, char* dst)
    {
        for (size_t i = 0; i < h.len; i++) dst[i] = (char)((uint8_t)src[h.payloadAt + i] ^ h.mask[i & 3]);
    }

    void handleFrames(Conn& c, std::vector<std::string>& in, uint64_t now)
    {
        size_t off = 0;
        while (c.state == State::Phone && !c.dead)
        {
            FrameHead h;
            const char* p = c.in.data() + off;
            FrameParse r = peekFrame(p, c.in.size() - off, h);
            if (r == FrameParse::Incomplete) break;
            if (r == FrameParse::TooLarge)
            {
                closePhone(c, (uint16_t)1009, now);
                return;
            }
            if (r == FrameParse::Bad)
            {
                closePhone(c, (uint16_t)1002, now);
                return;
            }
            off += h.payloadAt + h.len;
            const uint8_t op = h.opcode;
            const bool reserved = (op >= 0x3 && op <= 0x7) || op >= 0xB;
            if (reserved || ((op & 0x8) && h.len > 125))
            {
                closePhone(c, (uint16_t)1002, now);
                return;
            }
            if (op == 0x1)
            {
                std::string text(h.len, '\0');
                unmask(p, h, text.data());
                in.push_back(std::move(text));
            }
            else if (op == 0x8 || op == 0x9)
            {
                char ctl[125];
                unmask(p, h, ctl);
                if (op == 0x8)
                {
                    closePhone(c, ctl, h.len >= 2 ? 2 : 0, now); // echo the status code
                    return;
                }
                enqueue(c, frame(0xA, ctl, h.len), now);
                if (c.queued > kMaxQueuedText) hardClose(c, "text queue over 256 KB");
            }
            // binary frames from a phone and pongs are ignored (a pong already counted as inbound)
        }
        if (c.state == State::Phone && !c.dead) c.in.erase(0, off);
    }
};

} // namespace switchu::daemon::lan
