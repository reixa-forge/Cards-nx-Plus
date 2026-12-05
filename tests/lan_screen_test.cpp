// screen_nal.hpp: a keyframe from the Switch's recorder gets the SPS and PPS it lacks, so a phone
// that starts watching after the game has loaded can still set its decoder up.
#include "screen_nal.hpp"

#include <cstdio>
#include <cstdlib>
#include <vector>

using switchu::daemon::screen::kSwitchPps;
using switchu::daemon::screen::kSwitchSps;
using switchu::daemon::screen::ParamSets;

#define CHECK(c)                                                                            \
    do                                                                                      \
    {                                                                                       \
        if (!(c))                                                                           \
        {                                                                                   \
            std::fprintf(stderr, "%s:%d: CHECK failed: %s\n", __FILE__, __LINE__, #c);      \
            std::abort();                                                                   \
        }                                                                                   \
    } while (0)

using Bytes = std::vector<uint8_t>;

static Bytes nal(std::initializer_list<uint8_t> body, bool longStart = true) {
    Bytes out = longStart ? Bytes{0, 0, 0, 1} : Bytes{0, 0, 1};
    out.insert(out.end(), body);
    return out;
}

static Bytes cat(std::initializer_list<Bytes> parts) {
    Bytes out;
    for (const Bytes& p : parts) out.insert(out.end(), p.begin(), p.end());
    return out;
}

// What the companion sends: the prefix, then the frame.
static Bytes fixed(ParamSets& sets, const Bytes& au, ParamSets::Scan* scanOut = nullptr) {
    const ParamSets::Scan s = sets.scan(au.data(), au.size());
    if (scanOut) *scanOut = s;
    Bytes out(sets.prefixSize(s));
    CHECK(sets.writePrefix(s, out.data()) == out.size());
    out.insert(out.end(), au.begin(), au.end());
    return out;
}

static Bytes startCoded(const uint8_t* p, size_t n) {
    Bytes out{0, 0, 0, 1};
    out.insert(out.end(), p, p + n);
    return out;
}

int main() {
    const Bytes idr = nal({0x65, 0x88, 0x84, 0x21, 0xA0});
    const Bytes pslice = nal({0x41, 0x9A, 0x02, 0x04}, false);

    { // Watching starts mid-game: the keyframe gets the recorder's own SPS and PPS in front.
        ParamSets sets;
        ParamSets::Scan s;
        const Bytes out = fixed(sets, idr, &s);
        CHECK(s.key && !s.hasSps && !s.hasPps);
        const Bytes want = cat({startCoded(kSwitchSps, sizeof(kSwitchSps)), startCoded(kSwitchPps, sizeof(kSwitchPps)), idr});
        CHECK(out == want);
    }
    { // A P frame is left alone.
        ParamSets sets;
        ParamSets::Scan s;
        CHECK(fixed(sets, pslice, &s) == pslice);
        CHECK(!s.key);
    }
    { // The stream's own sets win, and are kept for later keyframes.
        ParamSets sets;
        const Bytes sps = nal({0x67, 0x42, 0x00, 0x1F, 0xAB});
        const Bytes pps = nal({0x68, 0xCE, 0x01}, false);
        const Bytes first = cat({sps, pps, idr});
        ParamSets::Scan s;
        CHECK(fixed(sets, first, &s) == first); // (nothing added: it has both)
        CHECK(s.key && s.hasSps && s.hasPps);
        CHECK((sets.sps() == Bytes{0x67, 0x42, 0x00, 0x1F, 0xAB}));
        CHECK((sets.pps() == Bytes{0x68, 0xCE, 0x01}));
        const Bytes later = fixed(sets, idr);
        CHECK(later == cat({nal({0x67, 0x42, 0x00, 0x1F, 0xAB}), nal({0x68, 0xCE, 0x01}), idr}));
    }
    { // Only the one that's missing is added.
        ParamSets sets;
        const Bytes sps = nal({0x67, 0x64, 0x00, 0x28});
        const Bytes out = fixed(sets, cat({sps, idr}));
        CHECK(out == cat({startCoded(kSwitchPps, sizeof(kSwitchPps)), sps, idr}));
    }
    { // Trailing zeros (and a 4-byte start's leading zero) aren't part of a kept set.
        ParamSets sets;
        const Bytes au = cat({nal({0x67, 0x11, 0x22, 0x00, 0x00}), nal({0x68, 0x33}), idr});
        sets.scan(au.data(), au.size());
        CHECK((sets.sps() == Bytes{0x67, 0x11, 0x22}));
        CHECK((sets.pps() == Bytes{0x68, 0x33}));
    }
    { // Empty or cut input: nothing found, nothing read past the end.
        ParamSets sets;
        CHECK(!sets.scan(nullptr, 0).key);
        const Bytes cut{0, 0, 1};
        const ParamSets::Scan s = sets.scan(cut.data(), cut.size());
        CHECK(!s.key && !s.hasSps && !s.hasPps);
        const Bytes noStart{0x65, 0x88};
        CHECK(!sets.scan(noStart.data(), noStart.size()).key);
        CHECK((sets.sps() == Bytes(std::begin(kSwitchSps), std::end(kSwitchSps))));
    }
    std::puts("lan_screen_test: ok");
    return 0;
}
