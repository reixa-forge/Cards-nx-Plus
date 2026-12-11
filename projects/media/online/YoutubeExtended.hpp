// URL parsing for the extended audio search. GPL-3.0-or-later.
#pragma once
#include <string>
#include <string_view>

namespace cards::youtube_extended {
inline bool validId(std::string_view id) {
    return id.size() == 11 && id.find_first_not_of(
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-") == std::string_view::npos;
}
inline std::string videoId(std::string_view s) {
    const auto first = s.find_first_not_of(" \t\r\n");
    if (first == s.npos) return {};
    s = s.substr(first, s.find_last_not_of(" \t\r\n") - first + 1);
    if (s.starts_with("id:")) {
        s.remove_prefix(3);
        return validId(s) ? std::string(s) : std::string{};
    }
    if (s.starts_with("https://")) s.remove_prefix(8);
    else if (s.starts_with("http://")) s.remove_prefix(7);
    else return {};
    const auto slash = s.find('/');
    if (slash == s.npos) return {};
    const auto host = s.substr(0, slash);
    s.remove_prefix(slash);
    auto segment = [](std::string_view v) {
        return v.substr(0, v.find_first_of("?#/&"));
    };
    std::string_view id;
    if (host == "youtu.be") id = segment(s.substr(1));
    else if (host == "youtube.com" || host == "www.youtube.com" ||
             host == "m.youtube.com" || host == "music.youtube.com") {
        if (s.starts_with("/shorts/")) id = segment(s.substr(8));
        else if (s.starts_with("/live/")) id = segment(s.substr(6));
        else if (s.starts_with("/watch?")) {
            auto args = s.substr(7);
            while (!args.empty()) {
                auto part = args.substr(0, args.find_first_of("&#"));
                if (part.starts_with("v=")) { id = part.substr(2); break; }
                if (part.size() >= args.size() || args[part.size()] == '#') break;
                args.remove_prefix(part.size() + 1);
            }
        }
    }
    return validId(id) ? std::string(id) : std::string{};
}
} // namespace cards::youtube_extended
