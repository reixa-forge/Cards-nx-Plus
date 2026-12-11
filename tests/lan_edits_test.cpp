// lan_edits.hpp: My order and renames for the phone, a backup's base64, a restore's parts and the
// Discord lines of notifications.txt.
#include "lan_edits.hpp"

#include <cstdio>
#include <cstdlib>
#include <string>

using namespace switchu::daemon::lan;

#define CHECK(c)                                                                       \
    do {                                                                               \
        if (!(c)) {                                                                    \
            std::fprintf(stderr, "%s:%d: CHECK failed: %s\n", __FILE__, __LINE__, #c); \
            std::abort();                                                              \
        }                                                                              \
    } while (0)

int main() {
    // Title ids: capitals, 16 hex digits.
    CHECK(tidText("0100f2c0115b6000") == "0100F2C0115B6000");
    CHECK(tidText("0100F2C0115B600").empty());
    CHECK(tidText("0100F2C0115B600G").empty());

    // Names: trimmed, no control characters, at most 64 bytes and never half a character.
    CHECK(cleanName("  Zelda\t ") == "Zelda");
    CHECK(cleanName(" \n ").empty());
    {
        std::string longName(63, 'a');
        longName += "\xC3\xA9xyz"; // é straddles byte 64
        const std::string c = cleanName(longName);
        CHECK(c.size() == 63);
    }

    // My order: saved ids first, the rest by name; renames shown with their own name kept.
    {
        const std::vector<std::pair<std::string, std::string>> games = {
            {"0100000000000003", "zelda"}, {"0100000000000001", "Animal"}, {"0100000000000002", "Mario"}, {"0100000000000001", "dup"}};
        const auto shown = arrange(games, {"0100000000000002"}, {{"0100000000000003", "Breath"}});
        CHECK(shown.size() == 3);
        CHECK(shown[0].tid == "0100000000000002");
        CHECK(shown[1].tid == "0100000000000001");
        CHECK(shown[2].name == "Breath" && shown[2].own == "zelda");
        CHECK(shown[1].own.empty());
    }

    // A new order: the phone's ids (checked, once each), then the old ones it didn't send.
    {
        const auto o = newOrder({"0100000000000002", "bad", "0100000000000001", "0100000000000002"},
                                {"0100000000000001", "01000000000000FF"});
        CHECK(o.size() == 3);
        CHECK(o[0] == "0100000000000002" && o[1] == "0100000000000001" && o[2] == "01000000000000FF");
    }

    // Base64 both ways.
    for (const std::string& s : {std::string(), std::string("a"), std::string("ab"), std::string("abc"), std::string("{\"style\":4}\n")}) {
        const std::string b = base64Encode<>(reinterpret_cast<const unsigned char*>(s.data()), s.size());
        std::string back;
        CHECK(base64Decode(b, back));
        CHECK(back == s);
    }
    {
        std::string out;
        CHECK(!base64Decode(std::string("abc"), out));
        CHECK(!base64Decode(std::string("a=bc"), out));
        CHECK(!base64Decode(std::string("ab=c"), out));
        CHECK(!base64Decode(std::string("ab!c"), out));
    }

    // A restore's parts: in turn only; part 0 starts again; too much is dropped.
    {
        PartsIn<> in;
        CHECK(in.add(0, 2, "AB") == PartsIn<>::Got::More);
        CHECK(in.add(1, 2, "CD") == PartsIn<>::Got::Done);
        CHECK(in.text == "ABCD");
        CHECK(in.add(0, 3, "x") == PartsIn<>::Got::More);
        CHECK(in.add(2, 3, "z") == PartsIn<>::Got::Bad);
        CHECK(in.text.empty());
        CHECK(in.add(1, 3, "y") == PartsIn<>::Got::Bad); // (not started)
        in.most = 3;
        CHECK(in.add(0, 2, "ab") == PartsIn<>::Got::More);
        CHECK(in.add(1, 2, "cd") == PartsIn<>::Got::Bad);
        CHECK(in.add(0, 0, "") == PartsIn<>::Got::Bad);
    }
    CHECK(looksLikeSettings(std::string(" {\"style\":4} \n")));
    CHECK(!looksLikeSettings(std::string("[1]")));
    CHECK(!looksLikeSettings(std::string("{\"a\":1}")));

    // notifications.txt: Discord lines only, a cut line waits for the rest.
    {
        std::string carry;
        auto n = discordNotices(carry, "1\tbattery\tLeft\tlow\n2\tdiscord/5/0\tSam\thi there\n3\tdiscord/6/0\tAl");
        CHECK(n.size() == 1);
        CHECK(n[0].title == "Sam" && n[0].text == "hi there");
        CHECK(carry == "3\tdiscord/6/0\tAl");
        n = discordNotices(carry, "\tyo\twith tab\r\n");
        CHECK(n.size() == 1);
        CHECK(n[0].title == "Al" && n[0].text == "yo\twith tab");
        CHECK(carry.empty());
    }
    std::puts("lan_edits: ok");
    return 0;
}
