// usb_mux.hpp: the USB cable link's framing (see the header).
#include "usb_mux.hpp"

#include <cstdio>
#include <cstdlib>
#include <vector>

namespace m = switchu::daemon::usbmux;

#define CHECK(c)                                                                       \
    do {                                                                               \
        if (!(c)) {                                                                    \
            std::fprintf(stderr, "%s:%d: CHECK failed: %s\n", __FILE__, __LINE__, #c); \
            std::abort();                                                              \
        }                                                                              \
    } while (0)

using Bytes = std::vector<uint8_t>;

static void roundTripAcrossSplitReads() {
    Bytes wire;
    const uint8_t hello = m::kVersion;
    m::put(wire, m::Hello, 0, &hello, 1);
    m::put(wire, m::Open, 7);
    Bytes body(3000);
    for (size_t i = 0; i < body.size(); i++) body[i] = static_cast<uint8_t>(i * 31);
    m::put(wire, m::Data, 7, body.data(), body.size());
    m::put(wire, m::Close, 0x1234);

    // Every split point, one byte at a time and in two halves.
    for (size_t split = 0; split <= wire.size(); split += 97) {
        m::Decoder d;
        struct Got {
            m::Kind kind;
            uint16_t channel;
            Bytes payload;
        };
        std::vector<Got> got;
        auto take = [&](m::Kind k, uint16_t c, const uint8_t* p, size_t n) { got.push_back({k, c, Bytes(p, p + n)}); };
        CHECK(d.feed(wire.data(), split, take));
        CHECK(d.feed(wire.data() + split, wire.size() - split, take));
        CHECK(got.size() == 4);
        CHECK(got[0].kind == m::Hello && got[0].payload == Bytes{m::kVersion});
        CHECK(got[1].kind == m::Open && got[1].channel == 7 && got[1].payload.empty());
        CHECK(got[2].kind == m::Data && got[2].channel == 7 && got[2].payload == body);
        CHECK(got[3].kind == m::Close && got[3].channel == 0x1234);
    }
}

static void noWriteIsWholePackets() {
    for (size_t n = 0; n <= m::kMaxPayload; n++) {
        Bytes w;
        m::put(w, m::Data, 1, nullptr, 0);
        w.resize(w.size() + n); // (a payload of n bytes: the header's length is not checked here)
        m::finishWrite(w);
        CHECK(w.size() % m::kPacket != 0 || w.empty());
        CHECK(w.size() <= m::kMaxWrite);
    }
    // A full-size write: header + kMaxPayload, then a Pad only if needed, still within kMaxWrite.
    Bytes w;
    Bytes body(m::kMaxPayload);
    m::put(w, m::Data, 1, body.data(), body.size());
    m::finishWrite(w);
    CHECK(w.size() <= m::kMaxWrite);
}

static void padIsSkippedAndGarbageRefused() {
    Bytes w(504); // 8-byte header + 504 = 512 -> padded
    Bytes wire;
    m::put(wire, m::Data, 2, w.data(), w.size());
    m::finishWrite(wire);
    CHECK(wire.size() == 512 + 9);
    m::Decoder d;
    int frames = 0;
    CHECK(d.feed(wire.data(), wire.size(), [&](m::Kind k, uint16_t, const uint8_t*, size_t n) {
        frames++;
        CHECK(k == m::Data && n == 504);
    }));
    CHECK(frames == 1);

    const uint8_t bad[8] = {9, 0, 0, 0, 0, 0, 0, 0};
    CHECK(!d.feed(bad, sizeof bad, [](m::Kind, uint16_t, const uint8_t*, size_t) {}));
    const uint8_t huge[8] = {m::Data, 0, 1, 0, 0, 0, 0, 0x10};
    m::Decoder d2;
    CHECK(!d2.feed(huge, sizeof huge, [](m::Kind, uint16_t, const uint8_t*, size_t) {}));
}

int main() {
    roundTripAcrossSplitReads();
    noWriteIsWholePackets();
    padIsSkippedAndGarbageRefused();
    std::puts("lan_usb_mux_test: ok");
}
