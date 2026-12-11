#pragma once
// The home screen's layouts (Y cycles them; Settings > Look > Home layout) and
// the geometry of the newer ones: Wheel, Shelf, List and Spaces (the
// row's selection and scroll, laid out differently) and Channels (a grid style),
// with Channels' screen (A on a channel). Pure (no UI): CardsActivity draws what
// these place.

#include "Settings.hpp"

#include <utility>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

namespace cards::layout {

enum class Layout : int { Cards, Wheel, Grid, Channels, Cross, Shelf, List, Spaces, Count };

constexpr int kRowCards = 0, kRowWheel = 2; // (1 was Flow, then another look: both gone, read as Cards)
constexpr int kRowShelf = 3, kRowList = 4, kRowSpaces = 6; // (5 was Timeline, gone: read as Cards)
constexpr int kRowStyles = 7; // (Settings reads rowStyle as 0 .. kRowStyles - 1)
static_assert(kRowStyles - 1 == 6, "Settings::load clamps rowStyle to 0 .. 6: keep the two the same");
constexpr int kGridIcons = 0, kGridChannels = 1;
static_assert(static_cast<int>(Layout::Count) - 1 == 7, "Settings::load clamps pageLayouts to 0 .. 7: keep the two the same");

inline Layout current(const Settings& s) {
    if (s.xmbView) return Layout::Cross;
    if (s.gridView) return s.gridStyle == kGridChannels ? Layout::Channels : Layout::Grid;
    switch (s.rowStyle) {
    case kRowWheel: return Layout::Wheel;
    case kRowShelf: return Layout::Shelf;
    case kRowList: return Layout::List;
    case kRowSpaces: return Layout::Spaces;
    default: return Layout::Cards;
    }
}

// The row style each of the row's looks keeps in Settings.rowStyle.
inline int rowStyleOf(Layout l) {
    switch (l) {
    case Layout::Wheel: return kRowWheel;
    case Layout::Shelf: return kRowShelf;
    case Layout::List: return kRowList;
    case Layout::Spaces: return kRowSpaces;
    default: return kRowCards;
    }
}

// Only the fields that say which layout it is change (the grid's size, the
// cross view's style and the rest stay as they were).
inline void apply(Settings& s, Layout l) {
    switch (l) {
    case Layout::Cross:
        s.xmbView = true;
        s.gridView = false;
        return;
    case Layout::Grid:
    case Layout::Channels:
        s.xmbView = false;
        s.gridView = true;
        s.gridStyle = l == Layout::Channels ? kGridChannels : kGridIcons;
        return;
    default:
        s.xmbView = false;
        s.gridView = false;
        s.rowStyle = rowStyleOf(l);
        return;
    }
}

// Day and night (Settings.dayNight): night from nightFrom up to dayFrom, across midnight or not;
// the same hour for both: never night.
inline bool isNight(int hour, int nightFrom, int dayFrom) {
    if (nightFrom == dayFrom) return false;
    return nightFrom > dayFrom ? (hour >= nightFrom || hour < dayFrom) : (hour >= nightFrom && hour < dayFrom);
}

// The time of day changes: the shown style and background change places with the other time's.
// True if anything changed.
inline bool turnDayNight(Settings& s, bool night) {
    if (!s.dayNight || s.night == night) return false;
    std::swap(s.style, s.otherStyle);
    std::swap(s.wallpaper, s.otherWallpaper);
    s.night = night;
    return true;
}

// Y: Cards, Wheel, Grid, Channels, Cross, Shelf, List, Spaces, and round again.
inline Layout next(Layout l, int step = 1) {
    constexpr int n = static_cast<int>(Layout::Count);
    return static_cast<Layout>(((static_cast<int>(l) + step) % n + n) % n);
}

inline const char* name(Layout l) {
    switch (l) {
    case Layout::Wheel: return "Wheel";
    case Layout::Grid: return "Grid";
    case Layout::Channels: return "Channels";
    case Layout::Cross: return "Cross view";
    case Layout::Shelf: return "Shelf";
    case Layout::List: return "List";
    case Layout::Spaces: return "Spaces";
    default: return "Cards";
    }
}

// ---------------------------------------------------------------- Wheel
// The page's games on a gentle arc down the right side, the chosen one in the
// middle; smaller and fainter toward the ends.
namespace wheel {
constexpr float kMidY = 380.f, kPitch = 76.f;
constexpr float kX = 680.f, kBend = 14.f;  // the chosen row's left edge; how far rows bend right per step squared
constexpr float kW = 470.f, kH = 66.f;
constexpr float kEnds = 4.f, kShown = 4.5f; // full fall-off at 4 steps; gone by 4.5
constexpr int kJump = 8;                    // L / R: rows a jump
// The chosen game's cover on the left, its name and when it was played under it.
constexpr float kCoverX = 110.f, kCoverY = 118.f, kCoverW = 300.f, kCoverH = 425.f;
}

struct WheelSlot {
    float x = 0.f, y = 0.f, w = 0.f, h = 0.f; // the row's rect
    float scale = 1.f, alpha = 1.f;
    bool shown = false;
};

// Settings > Wheel > Row size: small, medium, large.
inline float wheelSize(int size) { return size <= 0 ? 0.85f : size >= 2 ? 1.15f : 1.f; }

// left: the rows down the left side and the cover on the right (mirrored).
// The fall-off goes by distance on screen (rel x size), so bigger rows show fewer
// of them and smaller ones more, all on screen; the far rows never run off the side.
inline WheelSlot wheelSlot(float rel, float size = 1.f, bool left = false) {
    using namespace wheel;
    WheelSlot s;
    const float d = rel * size, a = std::abs(d);
    s.shown = a < kShown;
    const float k = std::min(a, kEnds) / kEnds;
    s.scale = (1.f - 0.3f * k) * size;
    s.alpha = (1.f - 0.75f * k) * std::clamp((kShown - a) / (kShown - kEnds), 0.f, 1.f);
    s.w = kW * s.scale;
    s.h = kH * s.scale;
    const float x = std::min(kX + kBend * d * d, 1260.f - s.w);
    s.x = left ? 1280.f - x - s.w : x;
    s.y = kMidY + d * kPitch - s.h * 0.5f;
    return s;
}

struct Box { float x, y, w, h; };
inline Box wheelCover(bool left = false) {
    using namespace wheel;
    return {left ? 1280.f - kCoverX - kCoverW : kCoverX, kCoverY, kCoverW, kCoverH};
}

// ---------------------------------------------------------------- Channels
// A grid style: wide tiles, 4 x 3 a page (Settings > Channels > Tiles: or 3 x 2, bigger).
struct GridCell { int cols, rows; float w, h, padX, padY; };
constexpr GridCell kChannelCell{4, 3, 268.f, 151.f, 22.f, 20.f};
constexpr GridCell kChannelCellBig{3, 2, 352.f, 198.f, 26.f, 28.f};
inline GridCell channelCell(int tiles) { return tiles == 1 ? kChannelCellBig : kChannelCell; }

// A channel opened (A on a tile): its picture large, a disc turning in the
// corner, Back and Start under it; L / R the channel before / after.
namespace channel {
constexpr Box kPanel{70.f, 46.f, 1140.f, 628.f};
constexpr Box kArt{100.f, 76.f, 1080.f, 456.f};       // the picture (cropped to its shape)
constexpr float kDiscX = 1040.f, kDiscY = 452.f, kDiscR = 104.f; // over the picture's bottom right
constexpr Box kBack{310.f, 570.f, 300.f, 76.f}, kStart{670.f, 570.f, 300.f, 76.f};
constexpr float kTurnsPerSecond = 0.6f;               // the disc
constexpr float kSwapSec = 0.22f;                     // L / R: the picture slides over
}
inline bool inBox(const Box& b, float x, float y) { return x >= b.x && x < b.x + b.w && y >= b.y && y < b.y + b.h; }
constexpr float kChannelRadius = 22.f;

// The middle 16:9 of a w x h picture, as a source rect {x, y, width, height}.
struct Crop { float x, y, w, h; };
inline Crop wideCrop(float w, float h, float aspect = 16.f / 9.f) {
    if (w <= 0.f || h <= 0.f) return {0.f, 0.f, 0.f, 0.f};
    if (w / h > aspect) { // wider: the middle of its width
        const float cw = h * aspect;
        return {(w - cw) * 0.5f, 0.f, cw, h};
    }
    const float ch = w / aspect; // taller: the middle of its height
    return {0.f, (h - ch) * 0.5f, w, ch};
}

// ---------------------------------------------------------------- Shelf
// The page's games as case spines standing side by side on a shelf; the chosen
// one turned to face you (its whole cover), in the middle. Between whole places
// (scrolling) the size and the place blend, so the two halfway stay a spine's gap
// apart and nothing overlaps.
namespace shelf {
constexpr float kMidX = 640.f;
// Big and legible: no panel under it (its name and details are one line under the plank).
constexpr float kBaseY = 600.f;                   // where they stand (the plank's top)
constexpr float kOpenH = 466.f, kOpenW = kOpenH * 240.f / 340.f; // the chosen one: a case cover's shape (as the cards)
constexpr float kSpineH = 420.f;
constexpr float kGap = 8.f;
constexpr float kPlankH = 12.f;
constexpr float kNameY = 638.f, kFactsY = 672.f;  // the chosen one's name and details, under the plank
constexpr int kJump = 8;                          // L / R: spines a jump
// Real spines (GameTDB's case scans) keep a Switch case's own shape, 11 mm deep by 170 tall:
// stretched to the made-up widths they looked squashed.
constexpr float kRealSpineW = kSpineH * 11.f / 170.f;
constexpr float kRealGap = 3.f;
}
// Settings > Shelf > Spines: thin, medium, wide (real spines: the case's own width).
inline float shelfSpineW(int size, bool real = false) {
    return real ? shelf::kRealSpineW : size <= 0 ? 40.f : size >= 2 ? 64.f : 50.f;
}
inline float shelfGap(bool real = false) { return real ? shelf::kRealGap : shelf::kGap; }

struct ShelfSlot {
    float x = 0.f, y = 0.f, w = 0.f, h = 0.f;
    float open = 0.f; // 1: facing you (the cover), 0: a spine
    bool shown = false;
};

inline ShelfSlot shelfSlot(float rel, int size = 1, bool real = false) {
    using namespace shelf;
    ShelfSlot s;
    const float sw = shelfSpineW(size, real), gap = shelfGap(real), pitch = sw + gap;
    const float d = std::abs(rel), k = std::min(d, 1.f);
    s.w = kOpenW + (sw - kOpenW) * k;
    s.h = kOpenH + (kSpineH - kOpenH) * k;
    const float first = kOpenW * 0.5f + gap + sw * 0.5f; // middle to middle: the chosen one to its neighbour
    const float off = d <= 1.f ? d * first : first + (d - 1.f) * pitch;
    const float cx = kMidX + (rel < 0.f ? -off : off);
    s.x = cx - s.w * 0.5f;
    s.y = kBaseY - s.h;
    s.open = 1.f - k;
    s.shown = s.x < 1290.f && s.x + s.w > -10.f;
    return s;
}

// The chosen case as a box (Settings > Shelf > 3D cases), a Switch case's shape (105 by 170,
// 11 deep), turned about its own middle (yaw: about the upright, positive turns its front to
// the right and shows the spine; pitch: about the level, positive lifts its front and shows
// the bottom). Its nearest corner touches the screen (`back`: how far its middle sits behind),
// seen in perspective from kEye in front. Chosen, it turns out of the row: from its spine
// facing you (a quarter turn) to its front. The wrap (GameTDB's case scan) is back | spine | front.
namespace box {
constexpr float kEye = 1700.f;
constexpr float kMaxPitch = 0.42f;   // the right stick's up / down: a look at the top or the bottom
constexpr float kSpinSpeed = 3.6f;   // radians a second at the stick's edge
constexpr float kRestYaw = 0.42f;    // at rest turned a little: its spine shows (a box, not a picture)
constexpr float kAspect = 105.f / 170.f; // a Switch case's front, width by height
constexpr float kQuarter = 1.5707963f;
struct P3 {
    float x = 0.f, y = 0.f, z = 0.f;
};
struct P2 {
    float x = 0.f, y = 0.f;
};
inline P3 turn(P3 p, float yaw, float pitch) {
    const float cy = std::cos(yaw), sy = std::sin(yaw), cp = std::cos(pitch), sp = std::sin(pitch);
    const P3 a{p.x * cy + p.z * sy, p.y, -p.x * sy + p.z * cy};
    return {a.x, a.y * cp - a.z * sp, a.y * sp + a.z * cp};
}
inline float depth(float h) { return h * 11.f / 170.f; }
// How far the box's middle sits behind the screen so its nearest corner touches it.
inline float backOf(float hw, float hh, float hd, float yaw, float pitch) {
    float most = -1e9f;
    for (float x : {-hw, hw})
        for (float y : {-hh, hh})
            for (float z : {-hd, hd}) most = std::max(most, turn({x, y, z}, yaw, pitch).z);
    return most;
}
// A point of the box (from its middle; x right, y down, z toward you) on the screen, its
// middle at (cx, cy), `back` behind the screen.
inline P2 onScreen(P3 p, float yaw, float pitch, float cx, float cy, float back) {
    P3 q = turn(p, yaw, pitch);
    q.z -= back;
    const float k = kEye / std::max(1.f, kEye - q.z);
    return {cx + q.x * k, cy + q.y * k};
}
// Whether a face with outward normal n through point c (both before turning) faces the eye.
inline bool facing(P3 n, P3 c, float yaw, float pitch, float back) {
    const P3 tn = turn(n, yaw, pitch);
    P3 tc = turn(c, yaw, pitch);
    tc.z -= back;
    return tn.x * -tc.x + tn.y * -tc.y + tn.z * (kEye - tc.z) > 0.f;
}
// Its turn as it's chosen (open 0: its spine faces you, as the rest; 1: its front, a little turned).
inline float openYaw(float open, float spin) { return kQuarter * (1.f - open) + (kRestYaw + spin) * open; }
// The wrap's parts (u from 0 to 1): back, spine, front, for a wrap w by h.
struct WrapParts {
    float back0 = 0.f, back1 = 0.f, spine0 = 0.f, spine1 = 0.f, front0 = 0.f, front1 = 1.f;
};
inline WrapParts wrapParts(float w, float h) {
    WrapParts p;
    if (w <= 0.f) return p;
    const float sw = std::min(w, h * 11.f / 170.f);
    p.back1 = p.spine0 = (w - sw) * 0.5f / w;
    p.spine1 = p.front0 = (w + sw) * 0.5f / w;
    return p;
}
// Where a let-go spin settles: the nearest face (front, a side, the back), the short way.
inline float settle(float yaw) { return std::round(yaw / kQuarter) * kQuarter; }
// The same turn in -pi..pi (once settled: no spin back the long way).
inline float wrapTurn(float yaw) {
    const float twoPi = 4.f * kQuarter;
    return yaw - twoPi * std::round(yaw / twoPi);
}
} // namespace box

// ---------------------------------------------------------------- List
// A plain list of the page down one side, the chosen row in the middle, and a
// large panel beside it: the chosen game's picture and its details.
namespace list {
constexpr float kX = 56.f, kW = 440.f;            // the rows (on the left; mirrored on the right)
constexpr float kRowH = 64.f, kPitch = 72.f, kMidY = 400.f;
constexpr float kTop = 132.f, kBottom = 704.f;    // rows fade out past these
constexpr float kHeadY = 112.f;                   // the page's name and count over the rows
constexpr float kArtX = 536.f, kArtY = 104.f, kArtW = 688.f, kArtH = 584.f;
constexpr int kJump = 8;
}

struct ListSlot {
    float x = 0.f, y = 0.f, w = 0.f, h = 0.f;
    float alpha = 1.f;
    bool shown = false;
};

inline ListSlot listSlot(float rel, bool right = false) {
    using namespace list;
    ListSlot s;
    s.w = kW;
    s.h = kRowH;
    s.x = right ? 1280.f - kX - kW : kX;
    s.y = kMidY + rel * kPitch - kRowH * 0.5f;
    s.shown = s.y + kRowH > kTop && s.y < kBottom;
    const float top = std::clamp((s.y - kTop + 24.f) / 48.f, 0.f, 1.f);
    const float bottom = std::clamp((kBottom - s.y - kRowH + 24.f) / 48.f, 0.f, 1.f);
    s.alpha = s.shown ? top * bottom : 0.f;
    return s;
}

inline Box listArt(bool right = false) {
    using namespace list;
    return {right ? 1280.f - kArtX - kArtW : kArtX, kArtY, kArtW, kArtH};
}

// ---------------------------------------------------------------- Spaces
// The pages side by side as tall panels: the page you're on opens wide (the
// chosen game's cover and details, its games in a strip under them); the others
// stay narrow with their name and how many. ZL / ZR (or L / R) open the next.
namespace spaces {
constexpr float kX = 32.f, kY = 104.f, kW = 1216.f, kH = 560.f;
constexpr float kGap = 12.f, kClosedW = 112.f;
constexpr float kPad = 24.f;
constexpr float kCoverW = 216.f, kCoverH = 306.f;  // the chosen game's cover (top left, inside)
constexpr float kTile = 88.f, kTileGap = 12.f;     // the strip
constexpr int kMaxShown = 5;
}
inline int spacesShown(int setting) { return setting <= 0 ? 3 : setting >= 2 ? 5 : 4; }

// The first page on screen, `current` of `count`, `shown` at once: the current one
// stays in the window, as near its middle as the ends allow.
inline int spacesFirst(int count, int current, int shown) {
    if (count <= shown) return 0;
    return std::clamp(current - (shown - 1) / 2, 0, count - shown);
}

// Column i of n with the open one at `open` (fractional while it changes): the
// widths always add up to the same, so the panels slide and nothing overlaps.
inline Box spacesColumn(int i, int n, float open) {
    using namespace spaces;
    n = std::max(1, n);
    const float spare = kW - static_cast<float>(n - 1) * (kClosedW + kGap) - kClosedW; // the open one's extra width
    float x = kX;
    for (int k = 0; k <= i && k < n; ++k) {
        const float w = kClosedW + spare * std::max(0.f, 1.f - std::abs(static_cast<float>(k) - open));
        if (k == i) return {x, kY, w, kH};
        x += w + kGap;
    }
    return {x, kY, kClosedW, kH};
}

// The strip of the open page's games: how many fit in a panel `w` wide, and the
// first one shown with the chosen one at `at` (it stays in view, near the middle).
inline int spacesStripFits(float w) {
    using namespace spaces;
    return std::max(1, static_cast<int>((w - 2.f * kPad + kTileGap) / (kTile + kTileGap)));
}
inline float spacesStripFirst(float at, int count, int fits) {
    const float last = static_cast<float>(std::max(0, count - fits));
    return std::clamp(at - static_cast<float>(fits - 1) * 0.5f, 0.f, last);
}

} // namespace cards::layout
