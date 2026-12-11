#include "../projects/media/online/YoutubeSearch.hpp"
#include <cassert>
#include <utility>

static std::vector<std::string> calls;
namespace switube {
YtMusicClient::YtMusicClient() = default;
YtMusicClient::~YtMusicClient() = default;
static YtTrack track(std::string id, std::string title = "Title") {
    YtTrack t;
    t.id = std::move(id); t.title = std::move(title);
    return t;
}
bool YtMusicClient::searchTracks(const std::string& q, YtSearchFilter f,
    std::vector<YtTrack>& out, std::string&, const std::string&, size_t limit) {
    calls.push_back((f == YtSearchFilter::Songs ? "songs:" : "videos:") + q);
    auto t = track("abcdefghijk");
    out.push_back(t);
    if (f == YtSearchFilter::Videos) out.push_back(track("lmnopqrstuv"));
    auto invalid = track("invalid");
    out.push_back(invalid);
    auto playlist = track("zzzzzzzzzzz");
    playlist.isPlaylist = true;
    out.push_back(playlist);
    assert(limit <= 32);
    return true;
}
bool YtMusicClient::searchYoutubeVideos(const std::string& q, std::vector<YtTrack>& out, size_t limit) {
    calls.push_back("youtube:" + q);
    out.push_back(track("abcdefghijk"));
    out.push_back(track("1234567890_"));
    assert(limit <= 32);
    return true;
}
}
int main() {
    switube::YtMusicClient c;
    std::vector<switube::YtTrack> out;
    using cards::youtube_extended::search;
    assert(search(c, "mix", out));
    assert((calls == std::vector<std::string>{"songs:mix","videos:mix","youtube:mix"}));
    assert(out.size() == 3);
    calls.clear();
    assert(search(c, "youtube:mix", out) && calls.size() == 1 && out.size() == 2);
    calls.clear();
    assert(search(c, "songs:mix", out) && calls.size() == 1 && out.size() == 1);
    calls.clear();
    assert(search(c, "https://youtu.be/abcdefghijk", out) && calls.empty() && out.size() == 1);
    assert(!search(c, "https://example.com/abcdefghijk", out) && calls.empty());
    std::atomic<bool> cancelled{true};
    assert(!search(c, "mix", out, &cancelled) && calls.empty());
    assert(!search(c, "youtube:  ", out) && calls.empty());
}
