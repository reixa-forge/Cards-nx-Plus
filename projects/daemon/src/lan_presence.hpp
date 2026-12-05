#pragma once
// A friend's presence key-values (the 0xC0-byte app field of nn::friends' presence): pairs of
// NUL-terminated key and value, packed one after the other, an empty key ending the list.
// "sys_description" is the in-game status a game sets ("Playing online: Turf War").
// No libnx here, so the host tests can build it.
#include <cstddef>
#include <cstring>
#include <string>

namespace switchu::daemon::lan {

// The value of `key`, or empty when the field doesn't hold it (or is malformed).
inline std::string presenceValue(const unsigned char* field, std::size_t size, const char* key) {
    const char* p = reinterpret_cast<const char*>(field);
    const char* const end = p + size;
    while (p < end && *p) {
        const char* k = p;
        const char* kEnd = static_cast<const char*>(std::memchr(k, 0, static_cast<std::size_t>(end - k)));
        if (!kEnd || kEnd + 1 >= end) return {};
        const char* v = kEnd + 1;
        const char* vEnd = static_cast<const char*>(std::memchr(v, 0, static_cast<std::size_t>(end - v)));
        if (!vEnd) return {};
        if (std::strcmp(k, key) == 0) return std::string(v, vEnd);
        p = vEnd + 1;
    }
    return {};
}

} // namespace switchu::daemon::lan
