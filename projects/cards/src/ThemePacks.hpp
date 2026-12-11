#pragma once
// Theme packs (Settings > Customisation > Theme pack): HomeNX's own (themes/ in the repo, the Theme
// Shop's catalogue) and any the Theme Shop installed, in sdmc:/config/CardsNX/themes/<id>/. CardsNX
// takes a pack's background and its highlight colour from its theme.json.

#include <nlohmann/json.hpp>

#include <algorithm>
#include <cmath>
#include <string>
#include <vector>

namespace cards::themepacks {

constexpr const char* kDir = "sdmc:/config/CardsNX/themes/";
constexpr const char* kBase = "https://raw.githubusercontent.com/reixa-forge/homenx/master/themes/";

struct Builtin {
    const char* id;
    const char* name;
};
// HomeNX's (tools/make_wallpapers.py, themes.json): downloaded the first time one is chosen.
inline const std::vector<Builtin>& builtins() {
    static const std::vector<Builtin> list = {
        {"homenx-aurora", "Aurora"}, {"homenx-candy", "Candy"}, {"homenx-ember", "Ember"},
        {"homenx-forest-mist", "Forest Mist"}, {"homenx-galaxy", "Galaxy"}, {"homenx-low-poly", "Low Poly Night"},
        {"homenx-midnight-mountains", "Midnight Mountains"}, {"homenx-neon-grid", "Neon Grid"},
        {"homenx-ocean-depths", "Ocean Depths"}, {"homenx-pastel-waves", "Pastel Waves"}, {"homenx-sakura", "Sakura"},
        {"homenx-snow-peaks", "Snow Peaks"}, {"homenx-sunset-dunes", "Sunset Dunes"},
    };
    return list;
}

struct Pack {
    std::string id, name;
    std::string wallpaper;  // its path inside the pack ("" none)
    bool hasAccent = false;
    float r = 0.f, g = 0.f, b = 0.f; // the highlight colour, 0..1
};

// HSL (each 0..1, as the Theme Shop's theme.json has it) to RGB.
inline void hslToRgb(float h, float s, float l, float& r, float& g, float& b) {
    h = h - std::floor(h);
    s = std::clamp(s, 0.f, 1.f);
    l = std::clamp(l, 0.f, 1.f);
    if (s == 0.f) {
        r = g = b = l;
        return;
    }
    const float q = l < .5f ? l * (1 + s) : l + s - l * s, p = 2 * l - q;
    auto hue = [p, q](float t) {
        if (t < 0) t += 1;
        if (t > 1) t -= 1;
        if (t < 1.f / 6) return p + (q - p) * 6 * t;
        if (t < .5f) return q;
        if (t < 2.f / 3) return p + (q - p) * (2.f / 3 - t) * 6;
        return p;
    };
    r = hue(h + 1.f / 3);
    g = hue(h);
    b = hue(h - 1.f / 3);
}

// A theme.json's text; false if it isn't one. A missing name is the id.
inline bool parse(const std::string& text, const std::string& id, Pack& out) {
    const nlohmann::json j = nlohmann::json::parse(text, nullptr, false);
    if (j.is_discarded() || !j.is_object()) return false;
    out = Pack{};
    out.id = id;
    out.name = j.value("name", id);
    if (out.name.empty()) out.name = id;
    const auto theme = j.find("theme");
    if (theme == j.end() || !theme->is_object()) return true;
    if (const auto colors = theme->find("colors"); colors != theme->end() && colors->is_object()) {
        const auto accent = colors->find("accent");
        if (accent != colors->end() && accent->is_array() && accent->size() == 3 && (*accent)[0].is_number()
            && (*accent)[1].is_number() && (*accent)[2].is_number()) {
            hslToRgb((*accent)[0].get<float>(), (*accent)[1].get<float>(), (*accent)[2].get<float>(), out.r, out.g, out.b);
            out.hasAccent = true;
        }
    }
    if (const auto bg = theme->find("background"); bg != theme->end() && bg->is_object())
        if (const auto image = bg->find("image"); image != bg->end() && image->is_object()) {
            std::string path = image->value("path", std::string());
            // Inside the pack only: no "..", no absolute path, no URL.
            if (path.find("..") == std::string::npos && !path.empty() && path[0] != '/' && path.find(':') == std::string::npos)
                out.wallpaper = path;
        }
    return true;
}

} // namespace cards::themepacks
