#pragma once
// The companion's USB cable link: the phone plugged into a dock's USB port talks to the daemon's
// LAN server (127.0.0.1:8765) through it, exactly as it would over Wi-Fi. Each TCP connection the
// app opens is one numbered channel; this is the framing both ends write on the cable.
//
// A frame is an 8-byte header and its payload: kind (u8), 0 (u8), channel (u16 LE), length (u32
// LE). Kinds: Hello (from the app: it starts over, every channel is gone; payload: version, then a
// nonce; the console answers each with the same payload), Open (the phone opened channel N), Data,
// Close (either side), Pad (ignored).
//
// The two ends read the cable as a byte stream, but a USB bulk read only ends at a short packet
// or a full buffer, so no write may be a whole number of 512-byte packets: [finishWrite] adds a
// 9-byte Pad frame to one that is. A write never exceeds [kMaxWrite] (Android's accessory buffer).
// No libnx here: tests/lan_usb_mux_test.cpp runs it on a PC.
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <vector>

namespace switchu::daemon::usbmux {

enum Kind : uint8_t { Hello = 1, Open = 2, Data = 3, Close = 4, Pad = 5 };

inline constexpr uint8_t kVersion = 1;
inline constexpr size_t kHeader = 8;
inline constexpr size_t kMaxWrite = 16384;
inline constexpr size_t kPacket = 512;
// The most one frame carries, so a full write plus its Pad fits [kMaxWrite].
inline constexpr size_t kMaxPayload = kMaxWrite - kHeader - (kHeader + 1);
// A frame claiming more is a broken stream (both ends only write up to kMaxPayload).
inline constexpr uint32_t kMaxAccepted = 1u << 20;

// Appends one frame to [out].
inline void put(std::vector<uint8_t>& out, Kind kind, uint16_t channel, const uint8_t* data = nullptr, size_t n = 0) {
    const uint8_t h[kHeader] = {kind,
                                0,
                                static_cast<uint8_t>(channel & 0xFF),
                                static_cast<uint8_t>(channel >> 8),
                                static_cast<uint8_t>(n & 0xFF),
                                static_cast<uint8_t>((n >> 8) & 0xFF),
                                static_cast<uint8_t>((n >> 16) & 0xFF),
                                static_cast<uint8_t>((n >> 24) & 0xFF)};
    out.insert(out.end(), h, h + kHeader);
    if (n) out.insert(out.end(), data, data + n);
}

// Makes [out] safe to send as one USB write (see the top).
inline void finishWrite(std::vector<uint8_t>& out) {
    if (!out.empty() && out.size() % kPacket == 0) {
        const uint8_t zero = 0;
        put(out, Pad, 0, &zero, 1);
    }
}

// Turns the bytes read from the cable back into frames, across reads. Its buffer is reserved
// once (the daemon's global heap is small): a frame is at most kHeader + kMaxPayload from a sane
// peer, so it rarely grows.
class Decoder {
public:
    Decoder() { buf_.reserve(2 * kMaxWrite); }

    // Adds [n] bytes; each complete frame goes to onFrame(kind, channel, payload, length), its
    // payload valid only during the call. False: the stream is broken (an unknown kind or a length
    // past kMaxAccepted): drop the link.
    template <typename F>
    bool feed(const uint8_t* data, size_t n, F&& onFrame) {
        buf_.insert(buf_.end(), data, data + n);
        size_t at = 0;
        while (buf_.size() - at >= kHeader) {
            const uint8_t* h = buf_.data() + at;
            const uint32_t len = static_cast<uint32_t>(h[4]) | (static_cast<uint32_t>(h[5]) << 8) |
                                 (static_cast<uint32_t>(h[6]) << 16) | (static_cast<uint32_t>(h[7]) << 24);
            if (h[0] < Hello || h[0] > Pad || len > kMaxAccepted) {
                buf_.clear();
                return false;
            }
            if (buf_.size() - at - kHeader < len) break;
            const Kind kind = static_cast<Kind>(h[0]);
            const uint16_t channel = static_cast<uint16_t>(h[2] | (h[3] << 8));
            at += kHeader + len;
            if (kind != Pad) onFrame(kind, channel, h + kHeader, static_cast<size_t>(len));
        }
        buf_.erase(buf_.begin(), buf_.begin() + static_cast<std::ptrdiff_t>(at));
        return true;
    }

    void reset() { buf_.clear(); }

private:
    std::vector<uint8_t> buf_;
};

} // namespace switchu::daemon::usbmux
