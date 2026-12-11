#pragma once
// The in-game Discord chat overlay (projects/discord/overlay, homenx-discord.ovl) asks the daemon,
// which keeps running during games and has the HomeNX Discord sign-in (presence.hpp's thread does the
// asking, with its network and curl). The two talk through two small text files on the SD card, so
// the overlay needs no network, no TLS and no JSON of its own (its memory is a few MB):
//
//   the overlay writes  sdmc:/config/CardsNX/discord_overlay/request.txt  (whole, then renamed in)
//       <id>\n<op>\n<channel id>\n<text>      op: list (your DMs), read (a chat's last messages), send
//   the daemon answers  sdmc:/config/CardsNX/discord_overlay/answer.txt   (whole, then renamed in)
//       <id>\n ok|error <why>\n  then one line each:  c\t<channel id>\t<name>   (list)
//                                                     m\t<1 mine, 0 not>\t<who>\t<text>   (read, oldest first)
//
// Tabs and line breaks in names and messages become spaces. Only parsing and formatting are here
// (tests/discord_overlay_test.cpp); the files and the requests are presence.hpp's.

#include <nlohmann/json.hpp>

#include <algorithm>
#include <string>
#include <vector>

namespace switchu::daemon::discordoverlay {

inline constexpr const char* kDir = "sdmc:/config/CardsNX/discord_overlay";
inline constexpr const char* kRequest = "sdmc:/config/CardsNX/discord_overlay/request.txt";
inline constexpr const char* kAnswer = "sdmc:/config/CardsNX/discord_overlay/answer.txt";
inline constexpr const char* kLists = "sdmc:/config/CardsNX/discord_lists.json"; // (HOME's Discord writes it)
inline constexpr int kMessages = 20;

struct Request {
    std::string id, op, channel, text;
};

// A line of the answer: no tabs or line breaks in it.
inline std::string oneLine(const std::string& s, size_t max = 600) {
    std::string out;
    out.reserve(std::min(s.size(), max));
    for (char c : s) {
        if (out.size() >= max) break;
        out += c == '\t' || c == '\n' || c == '\r' ? ' ' : c;
    }
    return out;
}

// A Discord id: digits only (it goes into a URL).
inline bool isId(const std::string& s) {
    if (s.empty() || s.size() > 20) return false;
    for (char c : s)
        if (c < '0' || c > '9') return false;
    return true;
}

inline bool parseRequest(const std::string& file, Request& r) {
    std::vector<std::string> parts;
    size_t at = 0;
    for (int i = 0; i < 3; ++i) {
        const size_t nl = file.find('\n', at);
        if (nl == std::string::npos) return false;
        parts.push_back(file.substr(at, nl - at));
        at = nl + 1;
    }
    r.id = oneLine(parts[0], 20);
    r.op = parts[1];
    r.channel = parts[2];
    r.text = file.substr(at);
    while (!r.text.empty() && (r.text.back() == '\n' || r.text.back() == '\r')) r.text.pop_back();
    if (r.text.size() > 2000) r.text.resize(2000); // (Discord's limit)
    if (r.op == "list") return true;
    if (r.op != "read" && r.op != "send") return false;
    if (!isId(r.channel)) return false;
    return r.op != "send" || !r.text.empty();
}

// list: HOME's DMs, as discord_lists.json has them (newest first), at most 40.
inline std::string listLines(const std::string& listsJson) {
    const auto j = nlohmann::json::parse(listsJson, nullptr, false);
    if (!j.is_object() || !j.contains("dms") || !j["dms"].is_array()) return {};
    std::string out;
    int n = 0;
    for (const auto& d : j["dms"]) {
        if (!d.is_object() || n >= 40) continue;
        const std::string id = d.value("id", std::string()), name = d.value("name", std::string());
        if (!isId(id)) continue;
        out += "c\t" + id + "\t" + oneLine(name.empty() ? std::string("Chat") : name, 80) + "\n";
        ++n;
    }
    return out;
}

inline std::string myId(const std::string& listsJson) {
    const auto j = nlohmann::json::parse(listsJson, nullptr, false);
    return j.is_object() ? j.value("account", std::string()) : std::string();
}

// read: Discord's messages (newest first) as lines, oldest first. False if it isn't a list.
inline bool messageLines(const std::string& body, const std::string& me, std::string& out) {
    const auto j = nlohmann::json::parse(body, nullptr, false);
    if (!j.is_array()) return false;
    std::vector<std::string> lines;
    for (const auto& m : j) {
        if (!m.is_object()) continue;
        std::string who, author;
        if (m.contains("author") && m["author"].is_object()) {
            const auto& a = m["author"];
            author = a.value("id", std::string());
            if (a.contains("global_name") && a["global_name"].is_string()) who = a["global_name"].get<std::string>();
            if (who.empty()) who = a.value("username", std::string());
        }
        std::string text = m.contains("content") && m["content"].is_string() ? m["content"].get<std::string>() : std::string();
        if (text.empty() && m.contains("attachments") && m["attachments"].is_array() && !m["attachments"].empty()) text = "[a picture or a file]";
        if (text.empty() && m.contains("sticker_items") && m["sticker_items"].is_array() && !m["sticker_items"].empty()) text = "[a sticker]";
        if (text.empty()) continue;
        lines.push_back(std::string("m\t") + (!me.empty() && author == me ? "1" : "0") + "\t" + oneLine(who, 64) + "\t" + oneLine(text) + "\n");
    }
    out.clear();
    for (auto it = lines.rbegin(); it != lines.rend(); ++it) out += *it;
    return true;
}

// The body of a message to send.
inline std::string sendBody(const std::string& text) {
    return nlohmann::json{{"content", text}}.dump(-1, ' ', false, nlohmann::json::error_handler_t::replace);
}

inline std::string answer(const std::string& id, const std::string& status, const std::string& lines = std::string()) {
    return id + "\n" + status + "\n" + lines;
}

} // namespace switchu::daemon::discordoverlay
