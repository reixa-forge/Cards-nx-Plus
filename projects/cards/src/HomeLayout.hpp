#pragma once
// The home screen's layouts (Y cycles them; Settings > Look > Home layout) and
// the geometry of the newer ones: Wheel, Shelf, List, Timeline and Spaces (the
// row's selection and scroll, laid out differently) and Channels (a grid style),
// with Channels' screen (A on a channel). Pure (no UI): CardsActivity draws what
// these place.

#include "Settings.hpp"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

namespace cards::layout {

enum class Layout : int { Cards, Wheel, Grid, Channels, Cross, Shelf, List, Timeline, Spaces, Count };

constexpr int kRowCards = 0, kRowWheel = 2; // (1 was Flow, then another look: both gone, read as Cards)
constexpr int kRowShelf = 3, kRowList = 4, kRowTimeline = 5, kRowSpaces = 6;
constexpr int kRowStyles = 7; // (Settings reads rowStyle as 0 .. kRowStyles - 1)
static_assert(kRowStyles - 1 == 6, "Settings::load clamps rowStyle to 0 .. 6: keep the two the same");
constexpr int kGridIcons = 0, kGridChannels = 1;

inline Layout current(const Settings& s) {
    if (s.xmbView) return Layout::Cross;
    if (s.gridView) return s.gridStyle == kGridChannels ? Layout::Channels : Layout::Grid;
    switch (s.rowStyle) {
    case kRowWheel: return Layout::Wheel;
    case kRowShelf: return Layout::Shelf;
    case kRowList: return Layout::List;
    case kRowTimeline: return Layout::Timeline;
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
    case Layout::Timeline: return kRowTimeline;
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

// Y: Cards, Wheel, Grid, Channels, Cross, Shelf, List, Timeline, Spaces, and round again.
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
    case Layout::Timeline: return "Timeline";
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
constexpr float kBaseY = 470.f;                   // where they stand (the plank's top)
constexpr float kOpenW = 240.f, kOpenH = 340.f;   // the chosen one: a case cover's shape (as the cards)
constexpr float kSpineH = 300.f;
constexpr float kGap = 8.f;
constexpr float kPlankH = 12.f;
constexpr int kJump = 8;                          // L / R: spines a jump
}
// Settings > Shelf > Spines: thin, medium, wide.
inline float shelfSpineW(int size) { return size <= 0 ? 40.f : size >= 2 ? 64.f : 50.f; }

struct ShelfSlot {
    float x = 0.f, y = 0.f, w = 0.f, h = 0.f;
    float open = 0.f; // 1: facing you (the cover), 0: a spine
    bool shown = false;
};

inline ShelfSlot shelfSlot(float rel, int size = 1) {
    using namespace shelf;
    ShelfSlot s;
    const float sw = shelfSpineW(size), pitch = sw + kGap;
    const float d = std::abs(rel), k = std::min(d, 1.f);
    s.w = kOpenW + (sw - kOpenW) * k;
    s.h = kOpenH + (kSpineH - kOpenH) * k;
    const float first = kOpenW * 0.5f + kGap + sw * 0.5f; // middle to middle: the chosen one to its neighbour
    const float off = d <= 1.f ? d * first : first + (d - 1.f) * pitch;
    const float cx = kMidX + (rel < 0.f ? -off : off);
    s.x = cx - s.w * 0.5f;
    s.y = kBaseY - s.h;
    s.open = 1.f - k;
    s.shown = s.x < 1290.f && s.x + s.w > -10.f;
    return s;
}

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

// ---------------------------------------------------------------- Timeline
// The page by when each game was last played: a column a day (Today, Yesterday,
// the days before), then longer spans; a column holds kPerCol and goes on in the
// next. The page's order decides the columns (Timeline sorts by last played when
// it's chosen, Settings > Timeline): a group that comes back later starts again.
namespace timeline {
constexpr float kX = 40.f, kColW = 228.f, kColGap = 12.f;
constexpr float kHeadY = 126.f;                   // the column's name (middle)
constexpr float kTop = 150.f, kTileH = 100.f, kTileGap = 10.f;
constexpr int kPerCol = 4, kShownCols = 5;
constexpr float kBarY = 616.f, kBarH = 84.f;      // the chosen game's bar along the bottom
constexpr int kToday = 0, kYesterday = 1, kLastWeek = 7, kThisMonth = 8, kEarlier = 9, kLongAgo = 10, kNever = 11;
}

// Days since 1970-01-01 of a calendar date (proleptic Gregorian; Howard Hinnant's days_from_civil).
inline long daysFromCivil(int y, int m, int d) {
    y -= m <= 2 ? 1 : 0;
    const long era = (y >= 0 ? y : y - 399) / 400;
    const long yoe = static_cast<long>(y) - era * 400;
    const long doy = (153L * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1;
    const long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    return era * 146097 + doe - 719468;
}

// A game's group by the day it was last played (both days from daysFromCivil):
// 0 today, 1 yesterday, 2-6 that many days ago, then last week, this month,
// earlier this year, longer ago, never.
inline int dayBucket(long today, long day, bool played) {
    using namespace timeline;
    if (!played) return kNever;
    const long ago = std::max(0L, today - day);
    if (ago <= 6) return static_cast<int>(ago);
    if (ago <= 13) return kLastWeek;
    if (ago <= 30) return kThisMonth;
    if (ago <= 365) return kEarlier;
    return kLongAgo;
}

// Monday .. Sunday of a day (days from daysFromCivil): 0 Monday (1970-01-01 was a Thursday).
inline int weekday(long day) { return static_cast<int>(((day % 7) + 7 + 3) % 7); }

struct TimelineColumn {
    int first = 0, count = 0, bucket = 0;
    bool more = false; // a group's later column (its name isn't said again)
};

// Each item's group, in the page's order -> the columns.
inline std::vector<TimelineColumn> timelineColumns(const std::vector<int>& buckets, int perCol = timeline::kPerCol) {
    std::vector<TimelineColumn> cols;
    perCol = std::max(1, perCol);
    for (int i = 0; i < static_cast<int>(buckets.size()); ++i) {
        const int b = buckets[static_cast<size_t>(i)];
        if (cols.empty() || cols.back().bucket != b || cols.back().count >= perCol) {
            const bool more = !cols.empty() && cols.back().bucket == b;
            cols.push_back({i, 0, b, more});
        }
        ++cols.back().count;
    }
    return cols;
}

// The first column on screen with the chosen one's column at `col` (fractional while
// scrolling): one column before it shows, and the last columns stop at the right.
inline float timelineFirst(float col, int cols) {
    using namespace timeline;
    const float last = static_cast<float>(std::max(0, cols - kShownCols));
    return std::clamp(col - 1.f, 0.f, last);
}

inline Box timelineTile(int col, int row, float first) {
    using namespace timeline;
    return {kX + (static_cast<float>(col) - first) * (kColW + kColGap), kTop + static_cast<float>(row) * (kTileH + kTileGap),
            kColW, kTileH};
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
