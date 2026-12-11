#pragma once
// The overlay's side of the files it shares with the daemon (projects/daemon/src/discord_overlay.hpp
// has the format): requests out, answers in. No libnx here (tests/discord_chat_model_test.cpp).

#include <string>
#include <vector>

namespace hnxdiscord {

struct Chat {
    std::string id, name;
};
struct Line {
    bool mine = false;
    std::string who, text;
};
struct Answer {
    std::string id;
    bool ok = false;
    std::string error; // (when not ok)
    std::vector<Chat> chats;
    std::vector<Line> lines;
};

inline std::vector<std::string> split(const std::string& s, char by) {
    std::vector<std::string> out;
    size_t at = 0;
    for (;;) {
        const size_t next = s.find(by, at);
        out.push_back(s.substr(at, next == std::string::npos ? std::string::npos : next - at));
        if (next == std::string::npos) return out;
        at = next + 1;
    }
}

// The request file's text (the daemon reads the first three lines whole, the rest is the message).
inline std::string request(unsigned id, const std::string& op, const std::string& channel = {}, const std::string& text = {}) {
    std::string clean;
    for (char c : text) clean += c == '\r' ? ' ' : c;
    return std::to_string(id) + "\n" + op + "\n" + channel + "\n" + clean;
}

inline bool parseAnswer(const std::string& file, Answer& a) {
    const auto rows = split(file, '\n');
    if (rows.size() < 2 || rows[0].empty()) return false;
    a = Answer{};
    a.id = rows[0];
    if (rows[1] == "ok") a.ok = true;
    else if (rows[1].rfind("error", 0) == 0) a.error = rows[1].size() > 6 ? rows[1].substr(6) : std::string("Something went wrong.");
    else return false;
    for (size_t i = 2; i < rows.size(); ++i) {
        const auto f = split(rows[i], '\t');
        if (f.size() == 3 && f[0] == "c") a.chats.push_back({f[1], f[2]});
        else if (f.size() == 4 && f[0] == "m") a.lines.push_back({f[1] == "1", f[2], f[3]});
    }
    return true;
}

// Words to lines no wider than `room`, by a measure of the font (UTF-8 kept whole: only spaces
// break; a word wider than a line is cut where it reaches the edge, at a letter's start).
template <class Measure>
std::vector<std::string> wrap(const std::string& text, int room, Measure width) {
    std::vector<std::string> out;
    std::string line;
    for (const std::string& word : split(text, ' ')) {
        if (word.empty()) continue;
        const std::string tried = line.empty() ? word : line + " " + word;
        if (width(tried) <= room) {
            line = tried;
            continue;
        }
        if (!line.empty()) out.push_back(line);
        line = word;
        while (width(line) > room && line.size() > 1) { // (a very long word: cut it)
            size_t cut = line.size() - 1;
            while (cut > 1 && (width(line.substr(0, cut)) > room || (static_cast<unsigned char>(line[cut]) & 0xC0) == 0x80)) --cut;
            out.push_back(line.substr(0, cut));
            line = line.substr(cut);
        }
    }
    if (!line.empty()) out.push_back(line);
    return out;
}

} // namespace hnxdiscord
