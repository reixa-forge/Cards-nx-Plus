#pragma once
// ScreenScraper (screenscraper.fr, API v2): the Shelf's real case spines.
// Only the parts with no network here (host-tested: tests/screenscraper_test.cpp);
// Library.cpp asks. Every request needs a developer login (devid / devpassword,
// given by ScreenScraper on request) and the user's own account (ssid /
// sspassword): both are typed in Settings > Shelf and kept on the SD card only,
// never in the source or the release.
#include <nlohmann/json.hpp>

#include <algorithm>
#include <cstdio>
#include <functional>
#include <string>
#include <vector>

namespace screenscraper {

constexpr int kSwitch = 225; // ScreenScraper's system id for the Switch

struct Login {
    std::string user, password, devId, devPassword;
    bool ready() const { return !user.empty() && !password.empty() && !devId.empty() && !devPassword.empty(); }
    bool operator==(const Login& o) const {
        return user == o.user && password == o.password && devId == o.devId && devPassword == o.devPassword;
    }
    bool operator!=(const Login& o) const { return !(*this == o); }
};

inline std::string encode(const std::string& s) {
    std::string out;
    for (unsigned char c : s) {
        if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.'
            || c == '~') {
            out += static_cast<char>(c);
        } else {
            char buf[4];
            std::snprintf(buf, sizeof(buf), "%%%02X", c);
            out += buf;
        }
    }
    return out;
}

// What every request carries (the login, who asks, JSON back).
inline std::string authQuery(const Login& l) {
    return "devid=" + encode(l.devId) + "&devpassword=" + encode(l.devPassword) + "&softname=CardsNX&output=json&ssid="
         + encode(l.user) + "&sspassword=" + encode(l.password);
}

// A media URL at most `maxHeight` tall (ScreenScraper scales it on its side).
inline std::string sized(const std::string& url, int maxHeight) {
    if (url.empty() || url.find("maxheight=") != std::string::npos) return url;
    return url + (url.find('?') == std::string::npos ? "?" : "&") + "maxheight=" + std::to_string(maxHeight);
}

// How an answer went (its HTTP status, and the text ScreenScraper puts in the body).
enum class Answer { Ok, NotFound, BadLogin, Busy, Quota, Closed, NoAnswer, Other };
inline Answer classify(long status, const std::string& body) {
    if (status == 0) return Answer::NoAnswer;
    if (status == 404) return Answer::NotFound;
    if (status == 403) return Answer::BadLogin;          // the developer login refused
    if (status == 429) return Answer::Busy;              // too many at once for this account
    if (status == 430 || status == 431) return Answer::Quota; // today's requests used up
    if (status == 401 || status == 423 || status == 426) return Answer::Closed;
    if (status != 200) return Answer::Other;
    if (body.find("Erreur de login") != std::string::npos) return Answer::BadLogin; // (the user's own login, refused with a 200)
    return Answer::Ok;
}

struct Spine {
    std::string url;   // empty: none
    bool wrap = false; // the whole case's wrap (back, spine, front): its middle strip is the spine
};

// The media of `type` in the first region of ours that has it (else any).
inline std::string mediaUrl(const nlohmann::json& medias, const char* type) {
    static const char* const kRegions[] = {"us", "wor", "eu", "uk", "ss", "jp"};
    if (!medias.is_array()) return {};
    std::string any;
    for (const char* region : kRegions)
        for (const auto& m : medias) {
            if (!m.is_object() || m.value("type", std::string()) != type) continue;
            const std::string url = m.value("url", std::string());
            if (url.empty()) continue;
            if (any.empty()) any = url;
            if (m.value("region", std::string()) == region) return url;
        }
    return any;
}

// From a jeuRecherche answer, the game named as `want` (both through `key`: case,
// accents and punctuation aside), else one whose name holds it or is held in it;
// its spine, else its wrap. None that fits: no guess (a wrong game's spine is
// worse than the cover's strip).
inline Spine pickSpine(const nlohmann::json& answer, const std::string& want,
                       const std::function<std::string(const std::string&)>& key) {
    Spine none;
    if (!answer.is_object() || !answer.contains("response") || !answer["response"].is_object()) return none;
    const auto& games = answer["response"].value("jeux", nlohmann::json::array());
    if (!games.is_array() || want.empty()) return none;
    const nlohmann::json* exact = nullptr;
    const nlohmann::json* close = nullptr;
    for (const auto& g : games) {
        if (!g.is_object() || !g.contains("noms") || !g["noms"].is_array()) continue;
        for (const auto& n : g["noms"]) {
            if (!n.is_object()) continue;
            const std::string k = key(n.value("text", std::string()));
            if (k.empty()) continue;
            if (k == want) exact = &g;
            else if (!close && (k.find(want) != std::string::npos || want.find(k) != std::string::npos)) close = &g;
        }
        if (exact) break;
    }
    const nlohmann::json* g = exact ? exact : close;
    if (!g || !g->contains("medias")) return none;
    Spine s;
    s.url = mediaUrl((*g)["medias"], "box-2D-side");
    if (s.url.empty()) {
        s.url = mediaUrl((*g)["medias"], "box-texture");
        s.wrap = !s.url.empty();
    }
    return s;
}

// A wrap's spine: the middle strip, as wide as a Switch case's spine is to its
// height (11 mm of 170). x and w in pixels of a wrap `w` x `h`.
inline void wrapSpine(int w, int h, int& x, int& sw) {
    sw = std::max(1, std::min(w, static_cast<int>(static_cast<float>(h) * 11.f / 170.f + 0.5f)));
    x = (w - sw) / 2;
}

} // namespace screenscraper
