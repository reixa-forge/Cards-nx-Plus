// ScreenScraper's answers -> the Shelf's spine (projects/cards/src/ScreenScraper.hpp).
#include "ScreenScraper.hpp"

#include <cassert>
#include <cctype>

using namespace screenscraper;
using nlohmann::json;

static std::string key(const std::string& s) { // (as Library's nameKey: letters and digits, lower case)
    std::string out;
    for (unsigned char c : s) {
        if (std::isalnum(c)) out += static_cast<char>(std::tolower(c));
        else if (!out.empty() && out.back() != ' ') out += ' ';
    }
    while (!out.empty() && out.back() == ' ') out.pop_back();
    return out;
}

static json game(const char* name, json medias) {
    return {{"id", "1"}, {"noms", json::array({{{"region", "wor"}, {"text", name}}})}, {"medias", std::move(medias)}};
}

int main() {
    // The login and the query: every part encoded, nothing left out.
    Login l{"me", "p&ss word", "dev", "d=pw"};
    assert(l.ready());
    assert(authQuery(l) == "devid=dev&devpassword=d%3Dpw&softname=CardsNX&output=json&ssid=me&sspassword=p%26ss%20word");
    assert(!Login{}.ready());
    assert(!(Login{"me", "p", "", "x"}).ready());
    assert(encode("Zelda: BotW") == "Zelda%3A%20BotW");

    // sized: once, with ? or &.
    assert(sized("https://x/m.php?a=1", 720) == "https://x/m.php?a=1&maxheight=720");
    assert(sized("https://x/m.png", 720) == "https://x/m.png?maxheight=720");
    assert(sized("https://x/m.php?maxheight=5", 720) == "https://x/m.php?maxheight=5");
    assert(sized("", 720).empty());

    // classify.
    assert(classify(0, "") == Answer::NoAnswer);
    assert(classify(200, "{}") == Answer::Ok);
    assert(classify(200, "Erreur de login : Verifier vos identifiants") == Answer::BadLogin);
    assert(classify(403, "") == Answer::BadLogin);
    assert(classify(404, "") == Answer::NotFound);
    assert(classify(429, "") == Answer::Busy);
    assert(classify(430, "") == Answer::Quota && classify(431, "") == Answer::Quota);
    assert(classify(423, "") == Answer::Closed && classify(401, "") == Answer::Closed);
    assert(classify(500, "") == Answer::Other);

    // The spine in our region first; else the wrap; the right game, never a guess.
    const json side = json::array({{{"type", "box-2D"}, {"region", "us"}, {"url", "front-us"}},
                                   {{"type", "box-2D-side"}, {"region", "jp"}, {"url", "side-jp"}},
                                   {{"type", "box-2D-side"}, {"region", "eu"}, {"url", "side-eu"}},
                                   {{"type", "box-2D-side"}, {"region", "us"}, {"url", "side-us"}}});
    const json wrapOnly = json::array({{{"type", "box-texture"}, {"region", "jp"}, {"url", "tex-jp"}}});
    {
        const json answer = {{"response", {{"jeux", json::array({game("Other Game", side), game("Super Mario Odyssey", side)})}}}};
        const Spine s = pickSpine(answer, key("Super Mario Odyssey"), key);
        assert(s.url == "side-us" && !s.wrap);
    }
    {
        const json answer = {{"response", {{"jeux", json::array({game("Splatoon 3", wrapOnly)})}}}};
        const Spine s = pickSpine(answer, key("Splatoon 3"), key);
        assert(s.url == "tex-jp" && s.wrap);
    }
    { // a near name (an edition's): taken when nothing's exact
        const json answer = {{"response", {{"jeux", json::array({game("Minecraft: Nintendo Switch Edition", side)})}}}};
        assert(pickSpine(answer, key("Minecraft"), key).url == "side-us");
    }
    { // no game of that name: none
        const json answer = {{"response", {{"jeux", json::array({game("Tetris 99", side)})}}}};
        assert(pickSpine(answer, key("Kirby"), key).url.empty());
    }
    { // no spine or wrap: none; odd answers: none, never a throw
        const json answer = {{"response", {{"jeux", json::array({game("Kirby", json::array({{{"type", "box-2D"}, {"url", "f"}}}))})}}}};
        assert(pickSpine(answer, key("Kirby"), key).url.empty());
        assert(pickSpine(json::object(), "kirby", key).url.empty());
        assert(pickSpine(json{{"response", {{"jeux", json::array({json::object()})}}}}, "kirby", key).url.empty());
        assert(pickSpine(json{{"response", {{"jeux", json::array({json{{"noms", "x"}}})}}}}, "kirby", key).url.empty());
        assert(pickSpine(json{{"response", 5}}, "kirby", key).url.empty());
        assert(pickSpine(json::array(), "kirby", key).url.empty());
    }

    // A wrap's spine: the middle strip, 11/170 of its height, inside it.
    int x = 0, w = 0;
    wrapSpine(2000, 1700, x, w);
    assert(w == 110 && x == 945);
    wrapSpine(10, 1700, x, w);
    assert(w == 10 && x == 0);
    wrapSpine(100, 1, x, w);
    assert(w == 1 && x >= 0 && x + w <= 100);
    return 0;
}
