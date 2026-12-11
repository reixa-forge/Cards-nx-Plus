// Bounded-memory parser for ordinary YouTube search responses.
#pragma once
#include "../upstream/track.hpp"
#include "YoutubeExtended.hpp"
#include <nlohmann/json.hpp>
#include <algorithm>
#include <array>
#include <string_view>
#include <vector>
#include <utility>

namespace switube::native {
class WebSearchSax final : public nlohmann::json_sax<nlohmann::json> {
    using Json = nlohmann::json;
    enum class Key { Other, Video, Id, Title, Owner, Byline, Length, Runs, Text, Simple };
    struct Frame { Key from = Key::Other, pending = Key::Other; };
    std::array<Frame, 96> stack{};
    size_t depth = 0, video = 0;
    std::vector<YtTrack>& tracks;
    size_t limit;
    YtTrack current;
    std::string byline;
    static Key identify(std::string_view s) {
        if (s == "videoRenderer") return Key::Video;
        if (s == "videoId") return Key::Id;
        if (s == "title") return Key::Title;
        if (s == "ownerText") return Key::Owner;
        if (s == "shortBylineText") return Key::Byline;
        if (s == "lengthText") return Key::Length;
        if (s == "runs") return Key::Runs;
        if (s == "text") return Key::Text;
        if (s == "simpleText") return Key::Simple;
        return Key::Other;
    }
    bool push(bool object) {
        if (depth == stack.size()) return false;
        const Key from = depth ? stack[depth-1].pending : Key::Other;
        if (depth) stack[depth-1].pending = Key::Other;
        stack[depth++] = {from, Key::Other};
        if (object && !video && from == Key::Video && tracks.size() < limit) {
            video = depth;
            current = {};
            byline.clear();
        }
        return true;
    }
    static uint32_t duration(std::string_view s) {
        uint64_t seconds = 0, part = 0;
        unsigned fields = 1, digits = 0;
        for (char c : s) {
            if (c >= '0' && c <= '9' && digits < 5) { part = part * 10 + c - '0'; ++digits; }
            else if (c == ':' && digits && fields < 3) {
                seconds = seconds * 60 + part; part = 0; digits = 0; ++fields;
            } else return 0;
        }
        if (!digits || fields < 2) return 0;
        seconds = seconds * 60 + part;
        return seconds <= UINT32_MAX / 1000u ? static_cast<uint32_t>(seconds * 1000) : 0;
    }
    bool pop() {
        if (!depth) return false;
        if (depth == video) {
            video = 0;
            current.durationMs = duration(current.durationStr);
            if (current.artist.empty()) current.artist = std::move(byline);
            if (cards::youtube_extended::validId(current.id) && !current.title.empty() &&
                current.durationMs && tracks.size() < limit &&
                std::none_of(tracks.begin(), tracks.end(), [&](const auto& t) { return t.id == current.id; })) {
                current.imageUrl = "https://i.ytimg.com/vi/" + current.id + "/default.jpg";
                tracks.push_back(std::move(current));
            }
            current = {};
        }
        --depth;
        return true;
    }
    static void append(std::string& dst, const std::string& src, size_t max) {
        if (dst.size() < max) dst.append(src, 0, max - dst.size());
    }
public:
    WebSearchSax(std::vector<YtTrack>& out, size_t count) : tracks(out), limit(count) {}
    bool null() override { return true; }
    bool boolean(bool) override { return true; }
    bool number_integer(Json::number_integer_t) override { return true; }
    bool number_unsigned(Json::number_unsigned_t) override { return true; }
    bool number_float(Json::number_float_t, const Json::string_t&) override { return true; }
    bool binary(Json::binary_t&) override { return true; }
    bool start_object(size_t) override { return push(true); }
    bool end_object() override { return pop(); }
    bool start_array(size_t) override { return push(false); }
    bool end_array() override { return pop(); }
    bool key(Json::string_t& s) override {
        if (depth) stack[depth-1].pending = identify(s);
        return true;
    }
    bool string(Json::string_t& s) override {
        if (!depth) return true;
        const Key key = stack[depth-1].pending;
        stack[depth-1].pending = Key::Other;
        if (!video) return true;
        if (depth == video && key == Key::Id) {
            if (cards::youtube_extended::validId(s)) current.id = s;
            return true;
        }
        const bool simple = depth == video + 1 && key == Key::Simple;
        const bool run = depth == video + 3 && key == Key::Text && stack[video+1].from == Key::Runs;
        if (simple || run) {
            switch (stack[video].from) {
            case Key::Title: append(current.title, s, 256); break;
            case Key::Owner: append(current.artist, s, 256); break;
            case Key::Byline: append(byline, s, 256); break;
            case Key::Length: append(current.durationStr, s, 24); break;
            default: break;
            }
        }
        return true;
    }
    bool parse_error(size_t, const std::string&, const Json::exception&) override { return false; }
};
inline bool parseWebSearch(const std::string& response, std::vector<YtTrack>& out, size_t limit) {
    WebSearchSax sax(out, limit);
    return nlohmann::json::sax_parse(response, &sax);
}
}
