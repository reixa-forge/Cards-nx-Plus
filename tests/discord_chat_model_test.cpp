#include "chat_model.hpp"

#include <cassert>

using namespace hnxdiscord;

int main()
{
    assert(request(4, "send", "42", "hi\r\nyou") == "4\nsend\n42\nhi \nyou");
    assert(request(5, "list") == "5\nlist\n\n");
    Answer a;
    assert(parseAnswer("5\nok\nc\t1\tAlex\nc\t2\tSam\n", a) && a.ok && a.id == "5" && a.chats.size() == 2 && a.chats[1].name == "Sam");
    assert(parseAnswer("6\nok\nm\t1\tme\thello\nm\t0\tSam\thi\tthere\nm\t0\tSam\tyo\n", a) && a.lines.size() == 2 && a.lines[0].mine);
    assert(parseAnswer("7\nerror Sign in to Discord on HOME first.\n", a) && !a.ok && a.error == "Sign in to Discord on HOME first.");
    assert(!parseAnswer("", a) && !parseAnswer("7\nmaybe\n", a));
    auto chars = [](const std::string& s) { return static_cast<int>(s.size()); };
    auto lines = wrap("the quick brown fox jumps", 10, chars);
    assert((lines == std::vector<std::string>{"the quick", "brown fox", "jumps"}));
    lines = wrap("aaaaaaaaaaaaaaaaaaaaaaa b", 10, chars);
    assert((lines == std::vector<std::string>{"aaaaaaaaaa", "aaaaaaaaaa", "aaa b"}));
    lines = wrap("  spaced   out  ", 40, chars);
    assert(lines.size() == 1 && lines[0] == "spaced out");
    lines = wrap("\xC3\xA9\xC3\xA9\xC3\xA9\xC3\xA9", 3, chars); // (é é é é: not cut inside a letter)
    for (const auto& l : lines) assert((static_cast<unsigned char>(l[0]) & 0xC0) != 0x80);
    return 0;
}
