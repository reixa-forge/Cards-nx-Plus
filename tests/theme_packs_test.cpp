#include "ThemePacks.hpp"

#include <cassert>
#include <cmath>
#include <fstream>
#include <sstream>

using namespace cards::themepacks;

static bool near(float a, float b) { return std::abs(a - b) < 0.01f; }

int main()
{
    // Every HomeNX pack in the repo parses, with a background inside it and a colour.
    for (const Builtin& b : builtins()) {
        std::ifstream in(std::string("themes/") + b.id + "/theme.json");
        assert(in);
        std::stringstream ss;
        ss << in.rdbuf();
        Pack p;
        assert(parse(ss.str(), b.id, p));
        assert(p.name == b.name);
        assert(p.hasAccent && !p.wallpaper.empty());
        std::ifstream pic(std::string("themes/") + b.id + "/" + p.wallpaper);
        assert(pic);
    }
    // HSL: red, green, grey.
    float r, g, b;
    hslToRgb(0.f, 1.f, .5f, r, g, b);
    assert(near(r, 1.f) && near(g, 0.f) && near(b, 0.f));
    hslToRgb(1.f / 3, 1.f, .5f, r, g, b);
    assert(near(r, 0.f) && near(g, 1.f) && near(b, 0.f));
    hslToRgb(.7f, 0.f, .4f, r, g, b);
    assert(near(r, .4f) && near(g, .4f) && near(b, .4f));
    // Not a theme, no colours, a background outside the pack.
    Pack p;
    assert(!parse("not json", "x", p));
    assert(parse("{}", "x", p) && p.name == "x" && !p.hasAccent && p.wallpaper.empty());
    assert(parse(R"({"theme":{"background":{"image":{"path":"../../settings.json"}}}})", "x", p) && p.wallpaper.empty());
    assert(parse(R"({"theme":{"background":{"image":{"path":"sdmc:/x.jpg"}}}})", "x", p) && p.wallpaper.empty());
    assert(parse(R"({"theme":{"colors":{"accent":"#ff0000"}}})", "x", p) && !p.hasAccent);
    return 0;
}
