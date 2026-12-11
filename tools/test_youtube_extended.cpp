#include "../projects/media/online/YoutubeExtended.hpp"
#include <cassert>
int main() {
    using cards::youtube_extended::videoId;
    assert(videoId("https://www.youtube.com/watch?v=abcdefghijk") == "abcdefghijk");
    assert(videoId(" https://youtu.be/abcdefghijk?si=abc ") == "abcdefghijk");
    assert(videoId("https://music.youtube.com/watch?list=abc&v=abcdefghijk") == "abcdefghijk");
    assert(videoId("https://www.youtube.com/shorts/abcdefghijk") == "abcdefghijk");
    assert(videoId("id:abcdefghijk") == "abcdefghijk");
    assert(videoId("https://youtube.com.evil.example/watch?v=abcdefghijk").empty());
    assert(videoId("https://youtube.com/watch?v=abcdefghijkZ").empty());
    assert(videoId("https://youtube.com/watch?v=abc#abcdefghijk").empty());
    assert(videoId("cumbia nightcore").empty());
    assert(videoId("https://m.youtube.com/watch?feature=share&v=Ab_12-xyz90#t=10") == "Ab_12-xyz90");
    assert(videoId("https://www.youtube.com/live/Ab_12-xyz90?feature=share") == "Ab_12-xyz90");
    assert(videoId("https://youtu.be/Ab_12-xyz90/extra") == "Ab_12-xyz90");
    assert(videoId("https://www.youtube.com/playlist?list=PL123").empty());
    assert(videoId("https://www.youtube.com@evil.example/watch?v=abcdefghijk").empty());
    assert(videoId("id:abcdefghij!").empty());
    assert(videoId(" \t\n").empty());
}
