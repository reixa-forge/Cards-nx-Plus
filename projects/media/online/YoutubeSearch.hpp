// Shared catalog search for HOME and the music sysmodule. GPL-3.0-or-later.
#pragma once
#include "YoutubeExtended.hpp"
#include "yt_music_client.hpp"
#include <algorithm>
#include <atomic>
#include <string>
#include <vector>
#include <new>

namespace cards::youtube_extended {
inline bool search(switube::YtMusicClient& client, const std::string& query,
                   std::vector<switube::YtTrack>& out, const std::atomic<bool>* cancel = nullptr) {
    using Filter = switube::YtSearchFilter;
    out.clear();
    auto stopped = [&] { return cancel && cancel->load(); };
    auto add = [&](const switube::YtTrack& track) {
        if (out.size() >= 32 || track.isArtist || track.isPlaylist ||
            !validId(track.id) || track.title.empty()) return;
        if (std::none_of(out.begin(), out.end(), [&](const auto& old) { return old.id == track.id; }))
            out.push_back(track);
    };
    const auto id = videoId(query);
    if (!id.empty()) {
        switube::YtTrack track;
        track.id = id;
        track.title = "YouTube video (" + id + ")";
        track.artist = "YouTube";
        add(track);
        return true;
    }
    if (query.starts_with("https://") || query.starts_with("http://") || query.starts_with("id:")) return false;
    auto music = [&](const std::string& term, Filter filter, size_t limit) {
        if (stopped() || term.find_first_not_of(" \t\r\n") == std::string::npos) return;
        std::vector<switube::YtTrack> tracks;
        std::string continuation;
        try {
            client.searchTracks(term, filter, tracks, continuation, "", limit);
            for (const auto& t : tracks) add(t);
        } catch (const std::bad_alloc&) {
            // Preserve results from the other catalogs under memory pressure.
        }
    };
    auto videos = [&](const std::string& term, size_t limit) {
        if (stopped() || term.find_first_not_of(" \t\r\n") == std::string::npos) return;
        std::vector<switube::YtTrack> tracks;
        try {
            client.searchYoutubeVideos(term, tracks, limit);
            for (const auto& t : tracks) add(t);
        } catch (const std::bad_alloc&) {
            // Preserve earlier results if this catalog exceeds the available heap.
        }
    };
    if (query.starts_with("songs:")) music(query.substr(6), Filter::Songs, 32);
    else if (query.starts_with("videos:")) music(query.substr(7), Filter::Videos, 32);
    else if (query.starts_with("youtube:")) videos(query.substr(8), 32);
    else {
        music(query, Filter::Songs, 12);
        music(query, Filter::Videos, 10);
        videos(query, 10);
    }
    return !out.empty() && !stopped();
}
}
