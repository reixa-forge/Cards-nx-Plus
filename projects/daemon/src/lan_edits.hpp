#pragma once
// The companion app's edits and notices, the parts without libnx (so the host tests build them):
// - the games in CardsNX's My order with their renames, as the phone shows them for Arrange;
// - a new My order and renames from the phone, checked;
// - a settings backup's parts (base64) both ways, and a restore put together from its parts;
// - the Discord messages in notifications.txt's new lines, for the phone's notifications.
#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <map>
#include <set>
#include <string>
#include <vector>

namespace switchu::daemon::lan {

// A title id as CardsNX writes it (16 hex digits, capitals): `s` made so, or empty when it isn't one.
inline std::string tidText(const std::string& s) {
    if (s.size() != 16) return {};
    std::string out(s);
    for (char& c : out) {
        if (c >= 'a' && c <= 'f') c = static_cast<char>(c - 'a' + 'A');
        else if (!((c >= '0' && c <= '9') || (c >= 'A' && c <= 'F'))) return {};
    }
    return out;
}

// A name from the phone: trimmed, no control characters, at most 64 bytes (cut on a UTF-8 boundary).
inline std::string cleanName(const std::string& s) {
    std::string out;
    for (const char c : s)
        if (static_cast<unsigned char>(c) >= 0x20 && c != 0x7F) out += c;
    const auto first = out.find_first_not_of(' ');
    if (first == std::string::npos) return {};
    out = out.substr(first, out.find_last_not_of(' ') - first + 1);
    if (out.size() > 64) {
        size_t n = 64;
        while (n > 0 && (static_cast<unsigned char>(out[n]) & 0xC0) == 0x80) --n; // (not inside a character)
        out.resize(n);
    }
    return out;
}

struct ShownGame {
    std::string tid, name, own; // own: its own name when renamed, else empty
};

// The games as CardsNX's Games page lists them in My order: the saved ids first, in their order,
// the rest after by name (as applyOrder does). Each with its rename, if any.
inline std::vector<ShownGame> arrange(const std::vector<std::pair<std::string, std::string>>& games,
                                      const std::vector<std::string>& order, const std::map<std::string, std::string>& names) {
    std::map<std::string, size_t> at;
    for (size_t i = 0; i < order.size(); ++i) at.emplace(order[i], i);
    std::vector<ShownGame> out;
    std::set<std::string> seen;
    for (const auto& [tid, name] : games) {
        if (!seen.insert(tid).second) continue;
        ShownGame g{tid, name, {}};
        const auto it = names.find(tid);
        if (it != names.end() && !it->second.empty() && it->second != name) {
            g.own = name;
            g.name = it->second;
        }
        out.push_back(std::move(g));
    }
    auto lower = [](std::string s) {
        for (char& c : s)
            if (c >= 'A' && c <= 'Z') c = static_cast<char>(c - 'A' + 'a');
        return s;
    };
    std::stable_sort(out.begin(), out.end(), [&](const ShownGame& a, const ShownGame& b) {
        const auto ia = at.find(a.tid), ib = at.find(b.tid);
        const size_t ra = ia == at.end() ? SIZE_MAX : ia->second, rb = ib == at.end() ? SIZE_MAX : ib->second;
        if (ra != rb) return ra < rb;
        return lower(a.name) < lower(b.name);
    });
    return out;
}

// The phone's new order (its ids, checked, each once), then what the old order held that the phone
// didn't send (forwarders and games it doesn't know keep their places after them).
inline std::vector<std::string> newOrder(const std::vector<std::string>& phone, const std::vector<std::string>& old,
                                         size_t most = 4000) {
    std::vector<std::string> out;
    std::set<std::string> seen;
    for (const std::string& s : phone) {
        const std::string t = tidText(s);
        if (!t.empty() && out.size() < most && seen.insert(t).second) out.push_back(t);
    }
    for (const std::string& s : old)
        if (out.size() < most && seen.insert(s).second) out.push_back(s);
    return out;
}

// ---- Base64 (a backup goes to the phone in it; a restore comes back in it). The string types are
// the caller's: the daemon keeps these in newlib's heap, not the small shared one.
template <class Str = std::string> Str base64Encode(const unsigned char* in, size_t n) {
    static const char* const k = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    Str out;
    out.reserve((n + 2) / 3 * 4);
    for (size_t i = 0; i < n; i += 3) {
        const unsigned v = in[i] << 16 | (i + 1 < n ? in[i + 1] << 8 : 0) | (i + 2 < n ? in[i + 2] : 0);
        out += k[v >> 18 & 63];
        out += k[v >> 12 & 63];
        out += i + 1 < n ? k[v >> 6 & 63] : '=';
        out += i + 2 < n ? k[v & 63] : '=';
    }
    return out;
}

// False on anything that isn't base64 (padding only at the end).
template <class In, class Out> bool base64Decode(const In& in, Out& out) {
    auto val = [](char c) -> int {
        if (c >= 'A' && c <= 'Z') return c - 'A';
        if (c >= 'a' && c <= 'z') return c - 'a' + 26;
        if (c >= '0' && c <= '9') return c - '0' + 52;
        if (c == '+') return 62;
        if (c == '/') return 63;
        return -1;
    };
    if (in.size() % 4) return false;
    out.clear();
    out.reserve(in.size() / 4 * 3);
    for (size_t i = 0; i < in.size(); i += 4) {
        const bool last = i + 4 == in.size();
        const int a = val(in[i]), b = val(in[i + 1]);
        const int c = in[i + 2] == '=' && last && in[i + 3] == '=' ? -2 : val(in[i + 2]);
        const int d = in[i + 3] == '=' && last ? -2 : val(in[i + 3]);
        if (a < 0 || b < 0 || c == -1 || d == -1 || (c == -2 && d != -2)) return false;
        out += static_cast<char>(a << 2 | b >> 4);
        if (c >= 0) out += static_cast<char>((b & 15) << 4 | c >> 2);
        if (d >= 0) out += static_cast<char>((c & 3) << 6 | d);
    }
    return true;
}

// A restore from the phone, in parts (each under the server's 64 KB frame): part 0 starts it again;
// a part out of turn or past `most` bytes of base64 drops what was gathered.
template <class Str = std::string> struct PartsIn {
    Str text;
    int next = 0, parts = 0;
    size_t most = 1024 * 1024;

    enum class Got { More, Done, Bad };
    Got add(int part, int count, const std::string& data) { // (data: one message's, small)
        if (part == 0) {
            text.clear();
            next = 0;
            parts = count;
        }
        if (count < 1 || count != parts || part != next || text.size() + data.size() > most) {
            clear();
            return Got::Bad;
        }
        text += data;
        ++next;
        return next == parts ? Got::Done : Got::More;
    }
    void clear() {
        Str().swap(text);
        next = parts = 0;
    }
};

// Restored settings look like CardsNX's: a JSON object (the caller parses it too).
template <class Str> bool looksLikeSettings(const Str& s) {
    const auto first = s.find_first_not_of(" \t\r\n");
    const auto last = s.find_last_not_of(" \t\r\n");
    return first != Str::npos && s[first] == '{' && s[last] == '}' && s.find("\"style\"") != Str::npos;
}

// ---- notifications.txt (HOME and the Discord overlay append lines: time, kind, title, text, by tabs).
struct Notice {
    std::string title, text;
};

// The Discord messages among complete lines in `chunk` (what was appended since the last read);
// a line cut short at the end stays in `carry` for the next chunk.
inline std::vector<Notice> discordNotices(std::string& carry, const std::string& chunk) {
    std::vector<Notice> out;
    carry += chunk;
    size_t from = 0;
    for (size_t nl; (nl = carry.find('\n', from)) != std::string::npos; from = nl + 1) {
        std::string line = carry.substr(from, nl - from);
        if (!line.empty() && line.back() == '\r') line.pop_back();
        std::vector<std::string> f;
        size_t at = 0;
        for (int i = 0; i < 3; ++i) {
            const size_t tab = line.find('\t', at);
            if (tab == std::string::npos) break;
            f.push_back(line.substr(at, tab - at));
            at = tab + 1;
        }
        if (f.size() == 3 && f[1].rfind("discord/", 0) == 0) out.push_back({f[2], line.substr(at)});
    }
    carry.erase(0, from);
    if (carry.size() > 4096) carry.clear(); // (no line is that long: not ours)
    return out;
}

} // namespace switchu::daemon::lan
