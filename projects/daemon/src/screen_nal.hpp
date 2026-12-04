#pragma once
// The screen stream's H.264 access units (grc:d's video), made playable from any keyframe: the
// Switch's recorder sends its SPS and PPS only once, when a game starts recording, so a phone
// that starts watching later gets keyframes without them and can't set a decoder up. Each frame
// is checked for a keyframe and parameter sets; the sets seen last are kept, and a keyframe
// without them gets them put in front. Until the stream has shown its own, the recorder's fixed
// ones stand in (1280x720, High profile, level 3.2: what grc:d always encodes; SysDVR injects the
// same bytes, sysmodule/source/capture.c). No libnx here: tests/lan_screen_test.cpp runs it on a PC.
#include <cstddef>
#include <cstdint>
#include <iterator>
#include <vector>

namespace switchu::daemon::screen {

// grc:d's SPS and PPS (NAL units without start codes).
inline constexpr uint8_t kSwitchSps[] = {0x67, 0x64, 0x0C, 0x20, 0xAC, 0x2B, 0x40, 0x28,
                                         0x02, 0xDD, 0x35, 0x01, 0x0D, 0x01, 0xE0, 0x80};
inline constexpr uint8_t kSwitchPps[] = {0x68, 0xEE, 0x3C, 0xB0};

// One stream's parameter sets, from its first frame on.
class ParamSets {
public:
    ParamSets()
        : sps_(std::begin(kSwitchSps), std::end(kSwitchSps)), pps_(std::begin(kSwitchPps), std::end(kSwitchPps)) {}

    // What one access unit is.
    struct Scan {
        bool key = false;    // it holds an IDR slice
        bool hasSps = false; // and an SPS
        bool hasPps = false; // and a PPS
    };

    // Reads [au, au + n) (Annex B), keeping any SPS and PPS in it for later keyframes.
    Scan scan(const uint8_t* au, size_t n) {
        Scan s;
        size_t i = 0;
        while (i + 3 <= n) {
            if (au[i] || au[i + 1] || au[i + 2] != 1) {
                ++i;
                continue;
            }
            const size_t from = i + 3;
            size_t to = from;
            while (to + 3 <= n && (au[to] || au[to + 1] || au[to + 2] != 1)) ++to;
            const size_t next = to + 3 <= n ? to : n; // (where the next start code begins, or the end)
            to = next;
            while (to > from && !au[to - 1]) --to; // (a 4-byte start's leading zero, trailing zeros)
            if (to > from) {
                const int type = au[from] & 0x1F;
                if (type == 5) s.key = true;
                if (type == 7) {
                    sps_.assign(au + from, au + to);
                    s.hasSps = true;
                }
                if (type == 8) {
                    pps_.assign(au + from, au + to);
                    s.hasPps = true;
                }
            }
            i = next;
        }
        return s;
    }

    // Bytes to put in front of a keyframe scanned as [s] (start codes included), 0 if none.
    size_t prefixSize(const Scan& s) const {
        if (!s.key) return 0;
        return (s.hasSps ? 0 : 4 + sps_.size()) + (s.hasPps ? 0 : 4 + pps_.size());
    }

    // Writes prefixSize(s) bytes to [out]: the SPS and/or PPS the keyframe lacks.
    size_t writePrefix(const Scan& s, uint8_t* out) const {
        size_t k = 0;
        if (!s.key) return 0;
        auto put = [&](const std::vector<uint8_t>& nal) {
            out[k++] = 0, out[k++] = 0, out[k++] = 0, out[k++] = 1;
            for (const uint8_t b : nal) out[k++] = b;
        };
        if (!s.hasSps) put(sps_);
        if (!s.hasPps) put(pps_);
        return k;
    }

    const std::vector<uint8_t>& sps() const { return sps_; }
    const std::vector<uint8_t>& pps() const { return pps_; }

private:
    std::vector<uint8_t> sps_, pps_;
};

} // namespace switchu::daemon::screen
