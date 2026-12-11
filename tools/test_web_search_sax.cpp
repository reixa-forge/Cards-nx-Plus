#include "../projects/media/online/WebSearchSax.hpp"
#include <cassert>
int main() {
    using nlohmann::json;
    using switube::native::parseWebSearch;
    std::vector<switube::YtTrack> tracks;
    auto item = json::parse(R"({"videoRenderer":{"videoId":"XSe1RncOjIc","title":{"runs":[{"text":"Cumbia"},{"text":" mix"}]},"ownerText":{"runs":[{"text":"DJ"}]},"lengthText":{"simpleText":"29:12"},"trackingParams":"ignored"}})");
    auto second = item;
    second["videoRenderer"]["videoId"] = "abcdefghijk";
    second["videoRenderer"]["title"] = {{"simpleText","Second"}};
    auto live = item;
    live["videoRenderer"]["videoId"] = "lmnopqrstuv";
    live["videoRenderer"].erase("lengthText");
    json response = {{"contents",json::array({item,item,second,live})},{"frameworkUpdates",std::string(500000,'x')}};
    assert(parseWebSearch(response.dump(),tracks,32));
    assert(tracks.size()==2);
    assert(tracks[0].title=="Cumbia mix" && tracks[0].artist=="DJ" && tracks[0].durationMs==1752000);
    assert(tracks[1].title=="Second");
    tracks.clear();
    assert(parseWebSearch(response.dump(),tracks,1) && tracks.size()==1);
    assert(!parseWebSearch("{invalid",tracks,32));
}
