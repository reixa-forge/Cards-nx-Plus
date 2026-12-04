// SD card browsing for the LAN companion (read-only): the pure pieces, std only, tested on the host.
// The server side (listing a folder, streaming a file) is in lan_server.hpp.
//
// A path from the phone is a URL query value (`/fs/list?path=...`), percent-encoded. It is always
// absolute inside the browsing root ("/" is the root itself) and must not be able to leave it:
// fsPath() rejects "." and ".." segments, empty segments, backslashes, colons (libnx reads
// "name:" as a device), control bytes (NUL included) and anything over kMaxFsPath bytes.
#pragma once

#include <cstddef>
#include <cstdint>
#include <optional>
#include <string>
#include <string_view>

namespace switchu::daemon::lan
{

inline constexpr size_t kMaxFsPath = 768; // libnx's FS_MAX_PATH is 0x301 (with the device and NUL)

// %XX decoded (either case). '+' stays '+' (a file name can hold one; clients send a space as
// %20). nullopt on a broken escape.
inline std::optional<std::string> percentDecode(std::string_view s)
{
    auto hex = [](char c) -> int {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    };
    std::string out;
    out.reserve(s.size());
    for (size_t i = 0; i < s.size(); i++)
    {
        if (s[i] != '%')
        {
            out += s[i];
            continue;
        }
        if (i + 2 >= s.size()) return std::nullopt;
        const int hi = hex(s[i + 1]), lo = hex(s[i + 2]);
        if (hi < 0 || lo < 0) return std::nullopt;
        out += (char)(hi << 4 | lo);
        i += 2;
    }
    return out;
}

// The decoded, checked path ("/" or "/a/b", never a trailing slash), or nullopt.
inline std::optional<std::string> fsPath(std::string_view encoded)
{
    auto decoded = percentDecode(encoded);
    if (!decoded || decoded->empty() || (*decoded)[0] != '/') return std::nullopt;
    std::string p = std::move(*decoded);
    if (p.size() > 1 && p.back() == '/')
    {
        if (p[p.size() - 2] == '/') return std::nullopt; // "//", "/a//"
        p.pop_back();
    }
    if (p.size() > kMaxFsPath) return std::nullopt;
    for (char c : p)
        if ((unsigned char)c < 0x20 || c == 0x7F || c == '\\' || c == ':') return std::nullopt;
    if (p == "/") return p;
    std::string_view rest = std::string_view(p).substr(1);
    while (true)
    {
        const size_t slash = rest.find('/');
        const std::string_view seg = rest.substr(0, slash);
        if (seg.empty() || seg == "." || seg == "..") return std::nullopt;
        if (slash == std::string_view::npos) break;
        rest.remove_prefix(slash + 1);
    }
    return p;
}

// A new name for something in a folder (rename's `to`, percent-encoded): one segment, the same
// rules as a path's. nullopt if it isn't one.
inline std::optional<std::string> fsName(std::string_view encoded)
{
    auto decoded = percentDecode(encoded);
    if (!decoded || decoded->empty() || decoded->find('/') != std::string::npos) return std::nullopt;
    auto p = fsPath("/" + *decoded);
    if (!p) return std::nullopt;
    return p->substr(1);
}

// What the phone may never change (upload into, rename, delete, make a folder in): the card
// itself, the CFW's and the console's own folders, and the files the boot chain reads at the top.
// Reading and downloading them stays allowed.
inline bool fsProtected(std::string_view path)
{
    if (path.empty() || path == "/") return true;
    std::string_view top = path.substr(1, path.find('/', 1) == std::string_view::npos ? std::string_view::npos : path.find('/', 1) - 1);
    std::string low(top);
    for (char& c : low)
        if (c >= 'A' && c <= 'Z') c = (char)(c - 'A' + 'a');
    for (const char* dir : {"atmosphere", "bootloader", "nintendo", "emummc", "sept", "exosphere"})
        if (low == dir) return true;
    if (path.find('/', 1) == std::string_view::npos) // a file right at the top
        for (const char* f : {"hbmenu.nro", "payload.bin", "boot.dat", "boot.ini", "exosphere.ini", "reboot_payload.bin"})
            if (low == f) return true;
    return false;
}

// The largest file FAT32 holds (exFAT cards hold more, but an upload this big over Wi-Fi is not
// what this is for).
inline constexpr uint64_t kMaxUpload = 0xFFFFFFFFull;

// The last segment of a checked path ("" for "/").
inline std::string_view baseName(std::string_view path)
{
    const size_t slash = path.rfind('/');
    return slash == std::string_view::npos ? path : path.substr(slash + 1);
}

// `s` as a JSON string literal, quotes included. `s` must already be valid UTF-8 (toValidUtf8).
template <class Out> inline void appendJsonString(Out& out, std::string_view s)
{
    static const char* hex = "0123456789abcdef";
    out += '"';
    for (char c : s)
    {
        const unsigned char u = (unsigned char)c;
        if (c == '"') out += "\\\"";
        else if (c == '\\') out += "\\\\";
        else if (u < 0x20)
        {
            out += "\\u00";
            out += hex[u >> 4];
            out += hex[u & 15];
        }
        else out += c;
    }
    out += '"';
}

// Content-Disposition for a download of `name` (RFC 6266): an ASCII fallback, then the UTF-8 name.
inline std::string contentDisposition(std::string_view name)
{
    static const char* hex = "0123456789ABCDEF";
    std::string ascii, ext;
    for (char c : name)
    {
        const unsigned char u = (unsigned char)c;
        if (u >= 0x20 && u < 0x7F && c != '"' && c != '\\') ascii += c;
        else if (u < 0x80 || u >= 0xC0) ascii += '_'; // one per character (not per UTF-8 byte)
        const bool attr = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') ||
                          std::string_view("!#$&+-.^_`|~").find(c) != std::string_view::npos;
        if (attr) ext += c;
        else
        {
            ext += '%';
            ext += hex[u >> 4];
            ext += hex[u & 15];
        }
    }
    return "attachment; filename=\"" + ascii + "\"; filename*=UTF-8''" + ext;
}

// A single byte range of a `size`-byte file from a Range header.
struct ByteRange
{
    enum Kind { Whole, Part, Unsatisfiable } kind = Whole;
    uint64_t first = 0, last = 0; // inclusive (Part)
};

// "bytes=N-", "bytes=N-M" and "bytes=-N" (the last N). Anything else (several ranges, other
// units, garbage) is ignored: the whole file, as RFC 9110 allows.
inline ByteRange parseRange(std::string_view h, uint64_t size)
{
    ByteRange r;
    if (h.substr(0, 6) != "bytes=") return r;
    h.remove_prefix(6);
    const size_t dash = h.find('-');
    if (dash == std::string_view::npos || h.find(',') != std::string_view::npos) return r;
    auto num = [](std::string_view s, uint64_t& v) {
        if (s.empty() || s.size() > 19) return false;
        v = 0;
        for (char c : s)
        {
            if (c < '0' || c > '9') return false;
            v = v * 10 + (uint64_t)(c - '0');
        }
        return true;
    };
    const std::string_view a = h.substr(0, dash), b = h.substr(dash + 1);
    uint64_t x = 0, y = 0;
    if (a.empty())
    {
        if (!num(b, y)) return r;
        if (y == 0 || size == 0) return {ByteRange::Unsatisfiable};
        r.kind = ByteRange::Part;
        r.first = y >= size ? 0 : size - y;
        r.last = size - 1;
        return r;
    }
    if (!num(a, x)) return r;
    if (!b.empty() && (!num(b, y) || y < x)) return r;
    if (x >= size) return {ByteRange::Unsatisfiable};
    r.kind = ByteRange::Part;
    r.first = x;
    r.last = b.empty() || y >= size ? size - 1 : y;
    return r;
}

} // namespace switchu::daemon::lan
