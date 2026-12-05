// Read-only SD browsing for the LAN companion: lan_fs.hpp's path checks and the server's
// /fs/list and /fs/file (paging, streaming, ranges, the download slot, memory).
#include "lan_server.hpp"

#include <arpa/inet.h>
#include <cerrno>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iterator>
#include <netinet/in.h>
#include <set>
#include <string>
#include <sys/socket.h>
#include <sys/stat.h>
#include <thread>
#include <unistd.h>
#include <vector>

using namespace switchu::daemon::lan;

#define CHECK(c)                                                                            \
    do                                                                                      \
    {                                                                                       \
        if (!(c))                                                                           \
        {                                                                                   \
            std::fprintf(stderr, "%s:%d: CHECK failed: %s\n", __FILE__, __LINE__, #c);      \
            std::abort();                                                                   \
        }                                                                                   \
    } while (0)

static uint64_t g_now = 1000000;
static const std::string kKey = "k3yK3yk3yK3y0123";

// Counting byte heap: a 16-byte header keeps each block's size.
static size_t g_outstanding = 0, g_peak = 0;
static void* countAlloc(size_t n)
{
    char* p = static_cast<char*>(std::malloc(n + 16));
    if (!p) return nullptr;
    std::memcpy(p, &n, sizeof n);
    g_outstanding += n;
    if (g_outstanding > g_peak) g_peak = g_outstanding;
    return p + 16;
}
static void countFree(void* q)
{
    if (!q) return;
    char* p = static_cast<char*>(q) - 16;
    size_t n = 0;
    std::memcpy(&n, p, sizeof n);
    g_outstanding -= n;
    std::free(p);
}

struct H
{
    LanServer s;
    std::vector<std::string> in;
    std::vector<int> joined;
    void pump()
    {
        s.pump(in, joined);
        CHECK(s.openSockets() <= 1 + 2 + 1 + 1); // listener + maxPhones + one HTTP + one download
    }
};

template <class F> static bool pumpUntil(H& h, F pred, int ms = 5000)
{
    auto end = std::chrono::steady_clock::now() + std::chrono::milliseconds(ms);
    while (true)
    {
        h.pump();
        if (pred()) return true;
        if (std::chrono::steady_clock::now() > end) return false;
        std::this_thread::sleep_for(std::chrono::microseconds(200));
    }
}

struct Client
{
    int fd = -1;
    std::string rx;
    bool eof = false;

    explicit Client(uint16_t port, int rcvbuf = 0)
    {
        fd = ::socket(AF_INET, SOCK_STREAM, 0);
        CHECK(fd >= 0);
        if (rcvbuf) setsockopt(fd, SOL_SOCKET, SO_RCVBUF, &rcvbuf, sizeof rcvbuf);
        sockaddr_in a{};
        a.sin_family = AF_INET;
        a.sin_port = htons(port);
        a.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        CHECK(::connect(fd, (sockaddr*)&a, sizeof a) == 0);
    }
    ~Client() { closeNow(); }
    Client(const Client&) = delete;
    Client& operator=(const Client&) = delete;
    void closeNow()
    {
        if (fd >= 0) ::close(fd);
        fd = -1;
    }
    void send(const std::string& s) { CHECK(::send(fd, s.data(), s.size(), MSG_NOSIGNAL) == (ssize_t)s.size()); }
    // Reads what is there, at most `limit` bytes in all (to keep the server's send blocked).
    void poll(size_t limit = (size_t)-1)
    {
        if (eof || fd < 0) return;
        char buf[65536];
        while (rx.size() < limit)
        {
            const size_t want = std::min(sizeof buf, limit - rx.size());
            ssize_t n = ::recv(fd, buf, want, MSG_DONTWAIT);
            if (n > 0) { rx.append(buf, (size_t)n); continue; }
            if (n == 0 || (errno != EAGAIN && errno != EWOULDBLOCK)) eof = true;
            break;
        }
    }
};

static int status(const std::string& rx)
{
    if (rx.size() < 12 || rx.compare(0, 9, "HTTP/1.1 ") != 0) return -1;
    return std::atoi(rx.substr(9, 3).c_str());
}
static std::string body(const std::string& rx)
{
    size_t p = rx.find("\r\n\r\n");
    return p == std::string::npos ? std::string() : rx.substr(p + 4);
}
static bool has(const std::string& rx, const std::string& s) { return rx.find(s) != std::string::npos; }

static std::string request(H& h, const std::string& target, const std::string& headers = "")
{
    Client c(h.s.port());
    c.send("GET " + target + " HTTP/1.1\r\nHost: sw\r\n" + headers + "\r\n");
    CHECK(pumpUntil(h, [&] { c.poll(); return c.eof; }));
    return c.rx;
}

static std::string q(const std::string& path) { return "key=" + kKey + "&path=" + path; }

static std::string pattern(size_t n)
{
    std::string s(n, '\0');
    uint32_t x = 12345;
    for (size_t i = 0; i < n; i++)
    {
        x = x * 1103515245u + 12345u;
        s[i] = (char)(x >> 16);
    }
    return s;
}

static bool exists(const std::string& p)
{
    struct stat st{};
    return ::stat(p.c_str(), &st) == 0;
}
static bool isDirP(const std::string& p)
{
    struct stat st{};
    return ::stat(p.c_str(), &st) == 0 && S_ISDIR(st.st_mode);
}

static void writeFile(const std::string& p, const std::string& data) { std::ofstream(p, std::ios::binary) << data; }

static void pathTests()
{
    CHECK(fsPath("/") == std::optional<std::string>("/"));
    CHECK(fsPath("%2F") == std::optional<std::string>("/"));
    CHECK(fsPath("/switch") == std::optional<std::string>("/switch"));
    CHECK(fsPath("/switch/") == std::optional<std::string>("/switch"));
    CHECK(fsPath("%2Fswitch%2FCardsNX") == std::optional<std::string>("/switch/CardsNX"));
    CHECK(fsPath("/a%20b+c") == std::optional<std::string>("/a b+c")); // '+' is a plus
    CHECK(fsPath("/caf%C3%A9") == std::optional<std::string>("/caf\xc3\xa9"));
    CHECK(fsPath("/.hidden") == std::optional<std::string>("/.hidden"));
    CHECK(fsPath("/a..b") == std::optional<std::string>("/a..b"));
    CHECK(!fsPath(""));
    CHECK(!fsPath("switch"));
    CHECK(!fsPath("/.."));
    CHECK(!fsPath("/a/../b"));
    CHECK(!fsPath("/%2e%2e/x"));
    CHECK(!fsPath("/%2E%2E"));
    CHECK(!fsPath("/a/./b"));
    CHECK(!fsPath("/a//b"));
    CHECK(!fsPath("//"));
    CHECK(!fsPath("/a%00b"));
    CHECK(!fsPath("/a%0ab"));
    CHECK(!fsPath("/a%5Cb"));
    CHECK(!fsPath("/a\\b"));
    CHECK(!fsPath("/sdmc:/x"));
    CHECK(!fsPath("/a%3Ab"));
    CHECK(!fsPath("/a%"));
    CHECK(!fsPath("/a%4"));
    CHECK(!fsPath("/a%zz"));
    CHECK(fsPath("/" + std::string(kMaxFsPath - 1, 'a')));
    CHECK(!fsPath("/" + std::string(kMaxFsPath, 'a')));

    CHECK(fsName("a%20b") == std::optional<std::string>("a b"));
    CHECK(!fsName("") && !fsName("..") && !fsName(".") && !fsName("a/b") && !fsName("a%2Fb") && !fsName("a%5Cb") && !fsName("a:b"));
    CHECK(fsProtected("/") && fsProtected(""));
    CHECK(fsProtected("/atmosphere") && fsProtected("/Atmosphere/contents/x") && fsProtected("/bootloader/hekate_ipl.ini"));
    CHECK(fsProtected("/Nintendo/Contents") && fsProtected("/emummc") && fsProtected("/payload.bin") && fsProtected("/HBMENU.NRO"));
    CHECK(!fsProtected("/switch") && !fsProtected("/switch/payload.bin") && !fsProtected("/atmosphere2") && !fsProtected("/config/x"));
    CHECK(baseName("/a/b.txt") == "b.txt");
    CHECK(baseName("/") == "");

    std::string j;
    appendJsonString(j, "a\"b\\c\n\x01");
    CHECK(j == "\"a\\\"b\\\\c\\u000a\\u0001\"");

    CHECK(contentDisposition("a b.nsp") == "attachment; filename=\"a b.nsp\"; filename*=UTF-8''a%20b.nsp");
    CHECK(contentDisposition("q\"\xc3\xa9") == "attachment; filename=\"q__\"; filename*=UTF-8''q%22%C3%A9");

    auto R = [](const char* h, uint64_t size) { return parseRange(h, size); };
    CHECK(R("", 10).kind == ByteRange::Whole);
    CHECK(R("items=0-1", 10).kind == ByteRange::Whole);
    CHECK(R("bytes=0-1,3-4", 10).kind == ByteRange::Whole);
    CHECK(R("bytes=x-", 10).kind == ByteRange::Whole);
    CHECK(R("bytes=5-2", 10).kind == ByteRange::Whole);
    CHECK(R("bytes=-", 10).kind == ByteRange::Whole);
    auto p = R("bytes=3-", 10);
    CHECK(p.kind == ByteRange::Part && p.first == 3 && p.last == 9);
    p = R("bytes=3-5", 10);
    CHECK(p.kind == ByteRange::Part && p.first == 3 && p.last == 5);
    p = R("bytes=3-50", 10);
    CHECK(p.kind == ByteRange::Part && p.first == 3 && p.last == 9);
    p = R("bytes=-4", 10);
    CHECK(p.kind == ByteRange::Part && p.first == 6 && p.last == 9);
    p = R("bytes=-40", 10);
    CHECK(p.kind == ByteRange::Part && p.first == 0 && p.last == 9);
    CHECK(R("bytes=10-", 10).kind == ByteRange::Unsatisfiable);
    CHECK(R("bytes=-0", 10).kind == ByteRange::Unsatisfiable);
    CHECK(R("bytes=0-", 0).kind == ByteRange::Unsatisfiable);
    CHECK(R("bytes=99999999999999999999-", 10).kind == ByteRange::Whole); // too long: ignored
}

int main()
{
    pathTests();
    std::puts("LAN fs path tests passed.");

    setByteHeap(countAlloc, countFree);

    char tmpl[] = "/tmp/lan_fs_test.XXXXXX";
    CHECK(::mkdtemp(tmpl) != nullptr);
    const std::string base = tmpl, root = base + "/sd";
    CHECK(::mkdir(root.c_str(), 0700) == 0);
    CHECK(::mkdir((root + "/switch").c_str(), 0700) == 0);
    CHECK(::mkdir((root + "/many").c_str(), 0700) == 0);
    writeFile(base + "/secret.txt", "outside");
    const std::string small = "hello switch";
    writeFile(root + "/a b.txt", small);
    writeFile(root + "/bad\xc3.txt", "x"); // a name cut mid-character
    writeFile(root + "/empty.bin", "");
    const std::string big = pattern(24 * 1024 * 1024 + 123);
    writeFile(root + "/switch/big.nsp", big);
    for (int i = 0; i < 300; i++) writeFile(root + "/many/f" + std::to_string(i), "");

    ServerConfig cfg;
    cfg.port = 0;
    cfg.root = base; // (no page needed here)
    cfg.key = kKey;
    cfg.nowMs = [] { return g_now; };
    cfg.icon = [](uint64_t) { return std::vector<uint8_t>{0xFF, 0xD8, 0xFF}; };

    { // off_without_root
        H h;
        CHECK(h.s.start(cfg));
        CHECK(status(request(h, "/fs/list?" + q("/"))) == 404);
        CHECK(status(request(h, "/fs/file?" + q("/a%20b.txt"))) == 404);
    }
    cfg.fsRoot = root;
    { // key_and_paths
        H h;
        CHECK(h.s.start(cfg));
        CHECK(status(request(h, "/fs/list?key=wrong&path=/")) == 403);
        g_now += 2001; // (the wrong key's pause)
        CHECK(status(request(h, "/fs/list?" + q("/.."))) == 400);
        CHECK(status(request(h, "/fs/list?" + q("/%2e%2e"))) == 400);
        CHECK(status(request(h, "/fs/file?" + q("/..%2Fsecret.txt"))) == 400);
        CHECK(status(request(h, "/fs/file?" + q("/../secret.txt"))) == 400);
        CHECK(status(request(h, "/fs/list?" + q(""))) == 400);
        CHECK(status(request(h, "/fs/list?" + q("/nope"))) == 404);
        CHECK(status(request(h, "/fs/list?" + q("/a%20b.txt"))) == 400); // a file
        CHECK(status(request(h, "/fs/list?" + q("/") + "&from=x")) == 400);
        CHECK(status(request(h, "/fs/file?" + q("/switch"))) == 404); // a folder
        CHECK(status(request(h, "/fs/file?" + q("/nope.bin"))) == 404);
    }
    { // list
        H h;
        CHECK(h.s.start(cfg));
        const std::string r = request(h, "/fs/list?" + q("/"));
        CHECK(status(r) == 200 && has(r, "Content-Type: application/json"));
        const std::string b = body(r);
        CHECK(b.rfind("{\"path\":\"/\",\"entries\":[", 0) == 0);
        CHECK(has(b, "{\"name\":\"a b.txt\",\"dir\":false,\"size\":12,\"mtime\":"));
        CHECK(has(b, "{\"name\":\"switch\",\"dir\":true,\"size\":0,\"mtime\":"));
        CHECK(has(b, "{\"name\":\"empty.bin\",\"dir\":false,\"size\":0,"));
        CHECK(has(b, "{\"name\":\"bad\xef\xbf\xbd.txt\""));
        CHECK(validUtf8(b));
        CHECK(!has(b, "\"name\":\".\"") && !has(b, "\"name\":\"..\""));
        const std::string tail = "],\"next\":null}";
        CHECK(b.size() > tail.size() && b.compare(b.size() - tail.size(), tail.size(), tail) == 0);
        const std::string sub = body(request(h, "/fs/list?" + q("/switch/")));
        CHECK(has(sub, "\"path\":\"/switch\"") && has(sub, "\"name\":\"big.nsp\",\"dir\":false,\"size\":25165947,"));
    }
    { // list_pages
        H h;
        CHECK(h.s.start(cfg));
        std::set<std::string> names;
        std::string from = "0";
        int pages = 0;
        while (true)
        {
            const std::string b = body(request(h, "/fs/list?" + q("/many") + "&from=" + from));
            pages++;
            for (size_t p = b.find("\"name\":\""); p != std::string::npos; p = b.find("\"name\":\"", p + 1))
                names.insert(b.substr(p + 8, b.find('"', p + 8) - p - 8));
            const size_t n = b.find("\"next\":");
            CHECK(n != std::string::npos);
            from = b.substr(n + 7, b.size() - 1 - n - 7);
            if (from == "null") break;
            CHECK(from == std::to_string(kListPage));
        }
        CHECK(pages == 2 && names.size() == 300);
    }
    { // download_small_and_ranges
        H h;
        CHECK(h.s.start(cfg));
        std::string r = request(h, "/fs/file?" + q("/a%20b.txt"));
        CHECK(status(r) == 200 && body(r) == small);
        CHECK(has(r, "Content-Type: application/octet-stream\r\n"));
        CHECK(has(r, "Content-Length: 12\r\n"));
        CHECK(has(r, "Accept-Ranges: bytes\r\n"));
        CHECK(has(r, "Content-Disposition: attachment; filename=\"a b.txt\"; filename*=UTF-8''a%20b.txt\r\n"));
        CHECK(has(r, "Cache-Control: no-store\r\n"));
        r = request(h, "/fs/file?" + q("/a%20b.txt"), "Range: bytes=6-\r\n");
        CHECK(status(r) == 206 && body(r) == "switch" && has(r, "Content-Range: bytes 6-11/12\r\n"));
        r = request(h, "/fs/file?" + q("/a%20b.txt"), "Range: bytes=-5\r\n");
        CHECK(status(r) == 206 && body(r) == "witch");
        r = request(h, "/fs/file?" + q("/a%20b.txt"), "Range: bytes=0-4\r\n");
        CHECK(status(r) == 206 && body(r) == "hello" && has(r, "Content-Length: 5\r\n"));
        r = request(h, "/fs/file?" + q("/a%20b.txt"), "Range: bytes=12-\r\n");
        CHECK(status(r) == 416 && has(r, "Content-Range: bytes */12\r\n"));
        r = request(h, "/fs/file?" + q("/empty.bin"));
        CHECK(status(r) == 200 && has(r, "Content-Length: 0\r\n") && body(r).empty());
        CHECK(!h.s.streaming());
    }
    { // big_download_own_slot: while one download streams the page and icons are still served,
      // a second download waits (503), the server's memory stays small and every byte arrives
        H h;
        CHECK(h.s.start(cfg));
        g_peak = g_outstanding;
        const size_t before = g_outstanding;
        Client d(h.s.port(), 64 * 1024);
        d.send("GET /fs/file?" + q("/switch/big.nsp") + " HTTP/1.1\r\nHost: sw\r\n\r\n");
        CHECK(pumpUntil(h, [&] { d.poll(4096); return h.s.streaming() && d.rx.size() >= 4096; }));
        for (int i = 0; i < 50; i++) h.pump(); // the client isn't reading: the server's send blocks
        CHECK(h.s.streaming());
        CHECK(status(request(h, "/icon/0100000000010000?key=" + kKey)) == 200);
        const std::string again = request(h, "/fs/file?" + q("/a%20b.txt"));
        CHECK(status(again) == 503 && has(again, "Retry-After: 2\r\n"));
        CHECK(status(request(h, "/fs/list?" + q("/"))) == 200);
        CHECK(pumpUntil(h, [&] { return h.s.openSockets() == 2; })); // listener + the download
        CHECK(pumpUntil(h, [&] { d.poll(); return d.eof; }, 20000));
        CHECK(status(d.rx) == 200);
        CHECK(has(d.rx, "Content-Length: 25165947\r\n"));
        CHECK(has(d.rx, "filename=\"big.nsp\""));
        CHECK(body(d.rx) == big);
        CHECK(!h.s.streaming());
        CHECK(g_peak - before < 512 * 1024); // never more than a piece or so of the file at a time
        d.closeNow(); // (until the phone closes, the finished download's socket still holds the slot)
        CHECK(pumpUntil(h, [&] { return h.s.openSockets() == 1; }));
        // a resumed download from the middle
        const std::string r = request(h, "/fs/file?" + q("/switch/big.nsp"), "Range: bytes=20000000-\r\n");
        CHECK(status(r) == 206 && body(r) == big.substr(20000000));
    }
    { // phone_leaves_mid_download: the slot and the file are let go
        H h;
        CHECK(h.s.start(cfg));
        {
            Client d(h.s.port(), 64 * 1024);
            d.send("GET /fs/file?" + q("/switch/big.nsp") + " HTTP/1.1\r\nHost: sw\r\n\r\n");
            CHECK(pumpUntil(h, [&] { d.poll(1000); return h.s.streaming() && !d.rx.empty(); }));
        } // closed here
        CHECK(pumpUntil(h, [&] { return !h.s.streaming(); }));
        CHECK(h.s.openSockets() == 1);
        CHECK(status(request(h, "/fs/file?" + q("/a%20b.txt"))) == 200);
    }
    { // file_shrinks_mid_download: the response is cut (never padded or short-counted silently)
        writeFile(root + "/shrink.bin", pattern(8 * 1024 * 1024));
        H h;
        CHECK(h.s.start(cfg));
        Client d(h.s.port(), 64 * 1024);
        d.send("GET /fs/file?" + q("/shrink.bin") + " HTTP/1.1\r\nHost: sw\r\n\r\n");
        CHECK(pumpUntil(h, [&] { d.poll(1000); return h.s.streaming() && !d.rx.empty(); }));
        CHECK(::truncate((root + "/shrink.bin").c_str(), 100000) == 0);
        CHECK(pumpUntil(h, [&] { d.poll(); return d.eof; }, 20000));
        CHECK(status(d.rx) == 200 && body(d.rx).size() < 8u * 1024 * 1024);
        CHECK(!h.s.streaming());
        ::unlink((root + "/shrink.bin").c_str());
    }
    { // changes: upload (no overwrite, part file, protected folders), mkdir, rename, delete
        CHECK(::mkdir((root + "/atmosphere").c_str(), 0700) == 0);
        writeFile(root + "/atmosphere/x.ini", "keep");
        writeFile(root + "/payload.bin", "keep");
        H h;
        CHECK(h.s.start(cfg));
        auto send = [&](const std::string& method, const std::string& target, const std::string& body = "",
                        const std::string& extra = "") {
            Client c(h.s.port());
            c.send(method + " " + target + " HTTP/1.1\r\nHost: sw\r\n" + extra +
                   (method == "PUT" ? "Content-Length: " + std::to_string(body.size()) + "\r\n" : "") + "\r\n" + body);
            CHECK(pumpUntil(h, [&] { c.poll(); return c.eof; }));
            return c.rx;
        };
        auto slurp = [](const std::string& p) {
            std::ifstream f(p, std::ios::binary);
            return std::string((std::istreambuf_iterator<char>(f)), std::istreambuf_iterator<char>());
        };
        // upload
        CHECK(status(send("PUT", "/fs/file?" + q("/switch/new%20file.txt"), "fresh")) == 201);
        CHECK(slurp(root + "/switch/new file.txt") == "fresh");
        CHECK(!exists(root + "/switch/.new file.txt.cardsnx-part"));
        CHECK(status(send("PUT", "/fs/file?" + q("/switch/new%20file.txt"), "again")) == 409); // never replaced
        CHECK(slurp(root + "/switch/new file.txt") == "fresh");
        CHECK(status(send("PUT", "/fs/file?" + q("/switch/empty"), "")) == 201);
        CHECK(status(send("PUT", "/fs/file?" + q("/nope/x"), "x")) == 404);
        CHECK(status(send("PUT", "/fs/file?" + q("/atmosphere/evil.ini"), "x")) == 403);
        CHECK(status(send("PUT", "/fs/file?" + q("/ATMOSPHERE/evil.ini"), "x")) == 403);
        CHECK(status(send("PUT", "/fs/file?" + q("/payload.bin"), "x")) == 403);
        CHECK(status(send("PUT", "/fs/file?" + q("/../evil"), "x")) == 400);
        CHECK(status(send("PUT", "/fs/file?key=wrong&path=/x", "x")) == 403);
        g_now += 2001;
        { // no length
            Client c(h.s.port());
            c.send("PUT /fs/file?" + q("/switch/nolen") + " HTTP/1.1\r\nHost: sw\r\n\r\n");
            CHECK(pumpUntil(h, [&] { c.poll(); return c.eof; }));
            CHECK(status(c.rx) == 411);
        }
        CHECK(status(send("PUT", "/fs/file?" + q("/switch/huge"), "", "")) == 201); // (a 0-byte one)
        { // too big for FAT32: refused before anything is written
            Client c(h.s.port());
            c.send("PUT /fs/file?" + q("/switch/toobig") + " HTTP/1.1\r\nHost: sw\r\nContent-Length: 4294967296\r\n\r\n");
            CHECK(pumpUntil(h, [&] { c.poll(); return c.eof; }));
            CHECK(status(c.rx) == 413 && !exists(root + "/switch/toobig"));
        }
        { // a big upload in pieces, while listings still answer; memory stays small
            const std::string big2 = pattern(3 * 1024 * 1024 + 7);
            const size_t before = g_outstanding;
            g_peak = g_outstanding;
            Client c(h.s.port());
            c.send("PUT /fs/file?" + q("/switch/up.bin") + " HTTP/1.1\r\nHost: sw\r\nContent-Length: " +
                   std::to_string(big2.size()) + "\r\n\r\n");
            size_t off = 0;
            bool listed = false;
            while (off < big2.size())
            {
                const size_t n = std::min<size_t>(100000, big2.size() - off);
                c.send(big2.substr(off, n));
                off += n;
                h.pump();
                if (!listed && h.s.streaming())
                {
                    CHECK(status(request(h, "/fs/list?" + q("/"))) == 200);
                    CHECK(status(request(h, "/fs/file?" + q("/a%20b.txt"))) == 503); // one transfer
                    CHECK(status(send("POST", "/fs/delete?" + q("/switch/empty"))) == 503);
                    CHECK(!exists(root + "/switch/up.bin")); // not there until complete
                    listed = true;
                }
            }
            CHECK(listed);
            CHECK(pumpUntil(h, [&] { c.poll(); return c.eof; }));
            CHECK(status(c.rx) == 201);
            CHECK(slurp(root + "/switch/up.bin") == big2);
            CHECK(g_peak - before < 256 * 1024);
        }
        { // cut half way: nothing stays
            {
                Client c(h.s.port());
                c.send("PUT /fs/file?" + q("/switch/cut.bin") + " HTTP/1.1\r\nHost: sw\r\nContent-Length: 1000000\r\n\r\n" +
                       std::string(1000, 'x'));
                CHECK(pumpUntil(h, [&] { return h.s.streaming(); }));
            }
            CHECK(pumpUntil(h, [&] { return !h.s.streaming(); }));
            CHECK(!exists(root + "/switch/cut.bin") && !exists(root + "/switch/.cut.bin.cardsnx-part"));
        }
        { // silent for 30 s: dropped, nothing stays
            Client c(h.s.port());
            c.send("PUT /fs/file?" + q("/switch/slow.bin") + " HTTP/1.1\r\nHost: sw\r\nContent-Length: 10\r\n\r\nabc");
            CHECK(pumpUntil(h, [&] { return h.s.streaming(); }));
            g_now += kStallMs;
            CHECK(pumpUntil(h, [&] { return !h.s.streaming(); }));
            CHECK(!exists(root + "/switch/slow.bin") && !exists(root + "/switch/.slow.bin.cardsnx-part"));
        }
        // mkdir
        CHECK(status(send("POST", "/fs/mkdir?" + q("/switch/dir"))) == 201);
        CHECK(isDirP(root + "/switch/dir"));
        CHECK(status(send("POST", "/fs/mkdir?" + q("/switch/dir"))) == 409);
        CHECK(status(send("POST", "/fs/mkdir?" + q("/nope/dir"))) == 404);
        CHECK(status(send("POST", "/fs/mkdir?" + q("/atmosphere/dir"))) == 403);
        // rename (in its folder; the new name is one segment)
        CHECK(status(send("POST", "/fs/rename?" + q("/switch/up.bin") + "&to=moved%20here.bin")) == 200);
        CHECK(exists(root + "/switch/moved here.bin") && !exists(root + "/switch/up.bin"));
        CHECK(status(send("POST", "/fs/rename?" + q("/switch/moved%20here.bin") + "&to=..")) == 400);
        CHECK(status(send("POST", "/fs/rename?" + q("/switch/moved%20here.bin") + "&to=a%2Fb")) == 400);
        CHECK(status(send("POST", "/fs/rename?" + q("/switch/moved%20here.bin") + "&to=")) == 400);
        CHECK(status(send("POST", "/fs/rename?" + q("/switch/moved%20here.bin") + "&to=new%20file.txt")) == 409);
        CHECK(status(send("POST", "/fs/rename?" + q("/switch/nope") + "&to=x")) == 404);
        CHECK(status(send("POST", "/fs/rename?" + q("/atmosphere") + "&to=x")) == 403);
        CHECK(status(send("POST", "/fs/rename?" + q("/switch") + "&to=atmosphere")) == 403);
        CHECK(status(send("POST", "/fs/rename?" + q("/") + "&to=x")) == 403);
        // delete: a file, a whole folder; never protected ones or the card
        writeFile(root + "/switch/dir/a", "1");
        CHECK(::mkdir((root + "/switch/dir/sub").c_str(), 0700) == 0);
        writeFile(root + "/switch/dir/sub/b", "2");
        CHECK(status(send("POST", "/fs/delete?" + q("/switch/moved%20here.bin"))) == 200);
        CHECK(!exists(root + "/switch/moved here.bin"));
        const std::string del = send("POST", "/fs/delete?" + q("/switch/dir"));
        CHECK(status(del) == 200 && body(del) == "{\"deleted\":4}");
        CHECK(!exists(root + "/switch/dir"));
        CHECK(status(send("POST", "/fs/delete?" + q("/switch/dir"))) == 404);
        CHECK(status(send("POST", "/fs/delete?" + q("/atmosphere/x.ini"))) == 403);
        CHECK(status(send("POST", "/fs/delete?" + q("/Atmosphere"))) == 403);
        CHECK(status(send("POST", "/fs/delete?" + q("/payload.bin"))) == 403);
        CHECK(status(send("POST", "/fs/delete?" + q("/"))) == 403);
        CHECK(status(send("POST", "/fs/delete?" + q("/.."))) == 400);
        CHECK(slurp(root + "/atmosphere/x.ini") == "keep" && slurp(root + "/payload.bin") == "keep");
        // other methods still refused elsewhere
        CHECK(status(send("POST", "/fs/list?" + q("/"))) == 405);
        CHECK(status(send("DELETE", "/fs/file?" + q("/switch/new%20file.txt"))) == 405);
        for (const char* f : {"/switch/new file.txt", "/switch/empty", "/switch/huge", "/atmosphere/x.ini", "/payload.bin"})
            ::unlink((root + f).c_str());
        ::rmdir((root + "/atmosphere").c_str());
    }
    { // stop_mid_download releases everything
        H h;
        CHECK(h.s.start(cfg));
        Client d(h.s.port(), 64 * 1024);
        d.send("GET /fs/file?" + q("/switch/big.nsp") + " HTTP/1.1\r\nHost: sw\r\n\r\n");
        CHECK(pumpUntil(h, [&] { d.poll(1000); return h.s.streaming(); }));
        h.s.stop();
        CHECK(!h.s.streaming() && h.s.openSockets() == 0);
    }
    CHECK(g_outstanding == 0);
    setByteHeap(nullptr, nullptr);

    for (int i = 0; i < 300; i++) ::unlink((root + "/many/f" + std::to_string(i)).c_str());
    for (const char* f : {"/a b.txt", "/bad\xc3.txt", "/empty.bin", "/switch/big.nsp"}) ::unlink((root + f).c_str());
    ::rmdir((root + "/many").c_str());
    ::rmdir((root + "/switch").c_str());
    ::rmdir(root.c_str());
    ::unlink((base + "/secret.txt").c_str());
    ::rmdir(base.c_str());
    std::puts("LAN fs server tests passed.");
    return 0;
}
