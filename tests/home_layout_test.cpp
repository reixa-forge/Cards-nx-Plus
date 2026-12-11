#include "HomeLayout.hpp"

#include <cassert>
#include <cmath>

using namespace cards;
using namespace cards::layout;

static bool near(float a, float b, float eps = 0.01f) { return std::abs(a - b) <= eps; }

int main()
{
    // The model: every layout applies and reads back; the cycle visits all five.
    for (int i = 0; i < static_cast<int>(Layout::Count); ++i) {
        const Layout l = static_cast<Layout>(i);
        for (int from = 0; from < static_cast<int>(Layout::Count); ++from) {
            Settings s;
            apply(s, static_cast<Layout>(from));
            apply(s, l);
            assert(current(s) == l);
            assert(!(s.xmbView && s.gridView));
        }
    }
    {
        Layout l = Layout::Cards;
        const Layout order[] = {Layout::Wheel, Layout::Grid, Layout::Channels, Layout::Cross, Layout::Shelf,
                                Layout::List, Layout::Spaces, Layout::Cards};
        for (Layout want : order) assert((l = next(l)) == want);
        assert(next(Layout::Cards, -1) == Layout::Spaces);
        // The row's looks keep their own rowStyle; an unknown one reads as Cards.
        const Layout rows[] = {Layout::Cards, Layout::Wheel, Layout::Shelf, Layout::List, Layout::Spaces};
        for (Layout want : rows) {
            Settings s;
            apply(s, want);
            assert(!s.gridView && !s.xmbView && s.rowStyle == rowStyleOf(want) && s.rowStyle < kRowStyles);
        }
        Settings odd;
        odd.rowStyle = 99;
        assert(current(odd) == Layout::Cards);
        odd.rowStyle = 5; // (was Timeline: now reads as Cards)
        assert(current(odd) == Layout::Cards);
    }
    {
        Settings s; // old settings files: no rowStyle / gridStyle -> what they were
        assert(current(s) == Layout::Cards);
        s.rowStyle = 1; // (looks since taken out) -> Cards
        assert(current(s) == Layout::Cards);
        s.rowStyle = 0;
        s.gridView = true;
        assert(current(s) == Layout::Grid);
        s.xmbView = true;
        assert(current(s) == Layout::Cross);
        // The grid's size and the cross style are kept through a change.
        Settings t;
        t.gridLayout = 2;
        t.crossStyle = 1;
        apply(t, Layout::Channels);
        apply(t, Layout::Wheel);
        assert(t.gridLayout == 2 && t.crossStyle == 1 && t.gridStyle == kGridChannels);
    }

    // Wheel: the middle row is full size and opaque; rows get smaller and
    // fainter both ways, bend right, and step down by the pitch.
    {
        const WheelSlot m = wheelSlot(0.f);
        assert(m.shown && near(m.scale, 1.f) && near(m.alpha, 1.f) && near(m.x, wheel::kX));
        assert(near(m.y + m.h * 0.5f, wheel::kMidY));
        for (int i = 1; i <= 4; ++i) {
            const WheelSlot d = wheelSlot(static_cast<float>(i)), u = wheelSlot(static_cast<float>(-i)),
                            p = wheelSlot(static_cast<float>(i - 1));
            assert(d.shown && u.shown);
            assert(d.scale < p.scale && near(d.scale, u.scale) && near(d.alpha, u.alpha));
            assert(d.x > p.x && near(d.x, u.x));
            assert(near((d.y + d.h * 0.5f) - (p.y + p.h * 0.5f), wheel::kPitch));
            assert(d.x + d.w <= 1280.f && u.y >= 0.f && d.y + d.h <= 720.f);
        }
        assert(near(wheelSlot(4.f).scale, 0.7f) && near(wheelSlot(4.f).alpha, 0.25f));
        assert(!wheelSlot(4.5f).shown && !wheelSlot(-5.f).shown);
        assert(wheelSlot(4.4f).alpha < wheelSlot(4.f).alpha);
        // The cover on the left stays clear of the rows, and on screen with its two lines under it.
        assert(wheel::kCoverX + wheel::kCoverW + 40.f < wheel::kX);
        assert(wheel::kCoverY > 90.f && wheel::kCoverY + wheel::kCoverH + 80.f < 720.f);
    }
    // Wheel, mirrored and sized: the left one is the right one's mirror image;
    // sizes scale the rows and their spacing; the cover swaps sides with them.
    for (int size = 0; size <= 2; ++size) {
        const float k = wheelSize(size);
        for (float rel = -4.f; rel <= 4.f; rel += 0.5f) {
            const WheelSlot r = wheelSlot(rel, k), l = wheelSlot(rel, k, true);
            assert(near(l.x, 1280.f - r.x - r.w) && near(l.y, r.y) && near(l.w, r.w));
            if (r.shown) assert(r.x >= 0.f && r.x + r.w <= 1280.f && r.y >= 0.f && r.y + r.h <= 720.f);
        }
        const WheelSlot a = wheelSlot(0.f, k), b = wheelSlot(1.f, k);
        assert(near((b.y + b.h * 0.5f) - (a.y + a.h * 0.5f), wheel::kPitch * k));
        const Box cr = wheelCover(false), cl = wheelCover(true);
        assert(cr.x + cr.w + 20.f < wheelSlot(0.f, k).x);                  // the cover clear of the rows
        assert(cl.x > wheelSlot(0.f, k, true).x + wheelSlot(0.f, k, true).w + 20.f);
    }
    assert(wheelSize(0) < wheelSize(1) && wheelSize(1) < wheelSize(2) && near(wheelSize(1), 1.f));
    // The channel screen: its parts inside the panel, the buttons side by side, the disc on the picture.
    {
        using namespace channel;
        auto inside = [](const Box& in, const Box& out) {
            return in.x >= out.x && in.y >= out.y && in.x + in.w <= out.x + out.w && in.y + in.h <= out.y + out.h;
        };
        assert(inside(kArt, kPanel) && inside(kBack, kPanel) && inside(kStart, kPanel));
        assert(kBack.x + kBack.w < kStart.x && near(kBack.y, kStart.y));
        assert(kArt.y + kArt.h < kBack.y);
        assert(kDiscX - kDiscR >= kArt.x && kDiscX + kDiscR <= kArt.x + kArt.w && kDiscY + kDiscR <= kPanel.y + kPanel.h);
        assert(near(kBack.x + kBack.w * 0.5f + kStart.x + kStart.w * 0.5f, 2.f * 640.f)); // centred
        assert(inBox(kStart, kStart.x + 1.f, kStart.y + 1.f) && !inBox(kStart, kBack.x + 1.f, kBack.y + 1.f));
    }
    // Channels' big tiles fit too.
    {
        const GridCell c = channelCell(1);
        assert(c.cols * c.w + (c.cols - 1) * c.padX < 1200.f && c.rows * c.h + (c.rows - 1) * c.padY < 482.f);
        assert(near(c.w / c.h, 16.f / 9.f, 0.02f));
        assert(channelCell(0).cols == 4 && channelCell(5).cols == 4);
    }
    // Channels: four wide tiles fit across with their gaps; the crop is 16:9 and centred.
    {
        const GridCell c = kChannelCell;
        assert(c.cols * c.w + (c.cols - 1) * c.padX < 1280.f - 2.f * 40.f);
        assert(c.rows * c.h + (c.rows - 1) * c.padY < 560.f);
        assert(near(c.w / c.h, 16.f / 9.f, 0.02f));
        const Crop sq = wideCrop(256.f, 256.f);
        assert(near(sq.x, 0.f) && near(sq.w, 256.f) && near(sq.h, 144.f) && near(sq.y, 56.f));
        const Crop wide = wideCrop(1920.f, 600.f);
        assert(near(wide.h, 600.f) && near(wide.w, 1066.67f, 0.1f) && near(wide.x, (1920.f - wide.w) * 0.5f));
        const Crop none = wideCrop(0.f, 10.f);
        assert(none.w == 0.f && none.h == 0.f);
    }

    // Shelf: the chosen one faces you, in the middle, standing on the plank;
    // spines either side a gap apart, also while scrolling (no overlaps).
    for (int size = 0; size <= 3; ++size) {
        const bool real = size == 3; // (3: real spines, the case's own shape)
        const ShelfSlot m = shelfSlot(0.f, size, real);
        assert(near(m.x + m.w * 0.5f, shelf::kMidX) && near(m.w, shelf::kOpenW) && near(m.open, 1.f));
        assert(near(m.y + m.h, shelf::kBaseY) && m.y > 100.f);
        assert(near(shelfSlot(3.f, size, real).w, shelfSpineW(size, real)) && near(shelfSlot(-3.f, size, real).open, 0.f));
        for (float scroll = 0.f; scroll <= 3.f; scroll += 0.125f) {
            for (int i = -12; i < 12; ++i) {
                const ShelfSlot a = shelfSlot(static_cast<float>(i) - scroll, size, real);
                const ShelfSlot b = shelfSlot(static_cast<float>(i + 1) - scroll, size, real);
                assert(near(b.x - (a.x + a.w), shelfGap(real), 0.05f));
                assert(near(a.y + a.h, shelf::kBaseY));
            }
        }
        assert(!shelfSlot(80.f, size, real).shown && !shelfSlot(-80.f, size, real).shown);
    }
    // A real spine is a Switch case's side: 11 by 170.
    assert(near(shelfSpineW(1, true) / shelf::kSpineH, 11.f / 170.f, 0.001f));
    // No panel under the Shelf: its name and details fit under the plank, the open case clear of the top bar.
    assert(shelf::kBaseY + shelf::kPlankH < shelf::kNameY - 14.f && shelf::kFactsY + 14.f < 704.f);
    assert(shelf::kBaseY - shelf::kOpenH > 100.f && shelf::kOpenW > 300.f && shelf::kSpineH < shelf::kOpenH);
    // The 3D case: unturned, its front is exactly the flat cover; turned, the right faces show.
    {
        using namespace box;
        const float w = shelf::kOpenW, h = shelf::kOpenH, d = depth(h), cx = 640.f, cy = 300.f;
        assert(near(backOf(w * 0.5f, h * 0.5f, d * 0.5f, 0.f, 0.f), d * 0.5f));
        const P2 tl = onScreen({-w * 0.5f, -h * 0.5f, d * 0.5f}, 0.f, 0.f, cx, cy, d * 0.5f);
        const P2 br = onScreen({w * 0.5f, h * 0.5f, d * 0.5f}, 0.f, 0.f, cx, cy, d * 0.5f);
        assert(near(tl.x, cx - w * 0.5f, 0.01f) && near(tl.y, cy - h * 0.5f, 0.01f));
        assert(near(br.x, cx + w * 0.5f, 0.01f) && near(br.y, cy + h * 0.5f, 0.01f));
        const P3 front{0.f, 0.f, 1.f}, back{0.f, 0.f, -1.f}, spine{-1.f, 0.f, 0.f}, side{1.f, 0.f, 0.f};
        const P3 top{0.f, -1.f, 0.f}, bottom{0.f, 1.f, 0.f};
        auto at = [&](P3 n) { return P3{n.x * w * 0.5f, n.y * h * 0.5f, n.z * d * 0.5f}; };
        auto sees = [&](P3 n, float yaw, float pitch) {
            return facing(n, at(n), yaw, pitch, backOf(w * 0.5f, h * 0.5f, d * 0.5f, yaw, pitch));
        };
        assert(sees(front, 0.f, 0.f) && !sees(back, 0.f, 0.f) && !sees(spine, 0.f, 0.f) && !sees(side, 0.f, 0.f));
        assert(sees(front, 0.6f, 0.f) && sees(spine, 0.6f, 0.f) && !sees(side, 0.6f, 0.f)); // right: the spine
        assert(sees(side, -0.6f, 0.f) && !sees(spine, -0.6f, 0.f));
        assert(sees(back, 3.1f, 0.f) && !sees(front, 3.1f, 0.f));
        assert(sees(top, 0.f, -0.3f) && !sees(bottom, 0.f, -0.3f) && sees(bottom, 0.f, 0.3f));
        // Just chosen (a quarter turn), its spine faces you on the screen: as wide and tall as
        // the spines beside it.
        assert(near(openYaw(0.f, 0.f), kQuarter) && near(openYaw(1.f, 0.f), kRestYaw));
        const float behind = backOf(w * 0.5f, h * 0.5f, d * 0.5f, kQuarter, 0.f);
        assert(near(behind, w * 0.5f, 0.05f));
        const P2 s0 = onScreen({-w * 0.5f, -h * 0.5f, -d * 0.5f}, kQuarter, 0.f, cx, cy, behind);
        const P2 s1 = onScreen({-w * 0.5f, h * 0.5f, d * 0.5f}, kQuarter, 0.f, cx, cy, behind);
        assert(near(std::abs(s1.x - s0.x), d, 0.1f) && near(s1.y - s0.y, h, 0.1f) && near((s0.x + s1.x) * 0.5f, cx, 0.1f));
        assert(sees(spine, kQuarter, 0.f) && !sees(front, kQuarter + 0.01f, 0.f));
        const WrapParts p = wrapParts(1000.f, 600.f);
        assert(near(p.back0, 0.f) && near(p.front1, 1.f) && p.back1 < p.front0);
        assert(near((p.spine1 - p.spine0) * 1000.f, 600.f * 11.f / 170.f, 0.01f) && near(p.back1, 1.f - p.front0, 0.0001f));
        assert(near(settle(0.3f), 0.f) && near(settle(1.2f), kQuarter) && near(settle(-2.9f), -2.f * kQuarter));
        assert(near(settle(3.3f), 2.f * kQuarter)); // (the short way: not round to -pi)
        assert(near(wrapTurn(4.f * kQuarter), 0.f, 0.001f) && near(wrapTurn(5.f * kQuarter), kQuarter, 0.001f));
    }
    // List: rows a pitch apart, the chosen one in the middle; the far ones fade
    // and go; the panel beside them is clear of the rows on either side.
    {
        const ListSlot m = listSlot(0.f);
        assert(near(m.y + m.h * 0.5f, list::kMidY) && near(m.alpha, 1.f) && m.shown);
        assert(near(listSlot(1.f).y - m.y, list::kPitch));
        assert(!listSlot(-5.f).shown && !listSlot(5.f).shown);
        assert(listSlot(-3.6f).alpha < 1.f);
        const Box a = listArt(false), b = listArt(true);
        assert(a.x > m.x + m.w + 20.f && a.x + a.w <= 1280.f - 40.f && a.y + a.h <= 700.f);
        const ListSlot r = listSlot(0.f, true);
        assert(b.x + b.w + 20.f < r.x && b.x >= 40.f && near(r.x + r.w, 1280.f - list::kX));
    }
    // Spaces: the panels add up to the same width whatever is open, the open one
    // widest; the window keeps the current page in view.
    for (int n = 1; n <= spaces::kMaxShown; ++n) {
        for (float open = 0.f; open <= static_cast<float>(n - 1); open += 0.25f) {
            float x = spaces::kX;
            for (int i = 0; i < n; ++i) {
                const Box c = spacesColumn(i, n, open);
                assert(near(c.x, x, 0.05f) && c.w >= spaces::kClosedW - 0.01f);
                x = c.x + c.w + spaces::kGap;
            }
            assert(near(x - spaces::kGap, spaces::kX + spaces::kW, 0.1f));
        }
        if (n > 1) assert(spacesColumn(0, n, 0.f).w > spacesColumn(1, n, 0.f).w);
    }
    assert(spacesFirst(3, 2, 6) == 0 && spacesFirst(10, 0, 6) == 0 && spacesFirst(10, 9, 6) == 4 && spacesFirst(10, 5, 6) == 3);
    for (int cur = 0; cur < 12; ++cur) {
        const int f = spacesFirst(12, cur, 6);
        assert(cur >= f && cur < f + 6);
    }
    assert(spacesShown(0) == 3 && spacesShown(1) == 4 && spacesShown(2) == 5 && spacesShown(2) <= spaces::kMaxShown);
    {
        const float open = spacesColumn(0, spaces::kMaxShown, 0.f).w; // the narrowest the open panel gets
        assert(open > spaces::kPad * 2.f + spaces::kCoverW + 200.f);
        const int fits = spacesStripFits(open);
        assert(fits >= 3);
        assert(near(spacesStripFirst(0.f, 20, fits), 0.f) && near(spacesStripFirst(19.f, 20, fits), 20.f - fits));
        assert(near(spacesStripFirst(2.f, 2, fits), 0.f));
    }
    // Day and night: across midnight, within a day, and off when both hours are the same.
    assert(isNight(20, 20, 7) && isNight(23, 20, 7) && isNight(0, 20, 7) && isNight(6, 20, 7));
    assert(!isNight(7, 20, 7) && !isNight(12, 20, 7) && !isNight(19, 20, 7));
    assert(isNight(2, 1, 9) && !isNight(0, 1, 9) && !isNight(9, 1, 9));
    assert(!isNight(3, 5, 5));
    {
        Settings s;
        s.style = 1;
        s.otherStyle = 5;
        s.wallpaper = "day.jpg";
        s.otherWallpaper = "night.jpg";
        assert(!turnDayNight(s, true)); // (off: nothing changes)
        s.dayNight = true;
        assert(turnDayNight(s, true) && s.style == 5 && s.wallpaper == "night.jpg" && s.otherStyle == 1 && s.night);
        assert(!turnDayNight(s, true)); // (still night)
        assert(turnDayNight(s, false) && s.style == 1 && s.wallpaper == "day.jpg" && !s.night);
    }
    return 0;
}
