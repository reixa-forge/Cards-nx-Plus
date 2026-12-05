// lan_presence.hpp: reading a friend's presence key-values (the in-game status line).
#include "lan_presence.hpp"

#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>

using namespace switchu::daemon::lan;

#define CHECK(c)                                                                       \
    do {                                                                               \
        if (!(c)) {                                                                    \
            std::fprintf(stderr, "%s:%d: CHECK failed: %s\n", __FILE__, __LINE__, #c); \
            std::abort();                                                              \
        }                                                                              \
    } while (0)

namespace {

struct Field {
    unsigned char b[0xC0] = {};
    std::size_t at = 0;
    Field& add(const char* s) {
        const std::size_t n = std::strlen(s) + 1;
        std::memcpy(b + at, s, n);
        at += n;
        return *this;
    }
};

} // namespace

int main() {
    {
        Field f;
        f.add("sys_description").add("Playing online: Turf War");
        CHECK(presenceValue(f.b, sizeof f.b, "sys_description") == "Playing online: Turf War");
        CHECK(presenceValue(f.b, sizeof f.b, "missing").empty());
    }
    {
        Field f;
        f.add("mode").add("").add("sys_description").add("Lobby");
        CHECK(presenceValue(f.b, sizeof f.b, "mode").empty());
        CHECK(presenceValue(f.b, sizeof f.b, "sys_description") == "Lobby");
    }
    {
        Field f; // empty field
        CHECK(presenceValue(f.b, sizeof f.b, "sys_description").empty());
    }
    {
        // No terminators at all: never reads past the end.
        unsigned char b[0xC0];
        std::memset(b, 'a', sizeof b);
        CHECK(presenceValue(b, sizeof b, "sys_description").empty());
        // Key fills the field up to the last byte, value cut off.
        b[sizeof b - 1] = 0;
        CHECK(presenceValue(b, sizeof b, "sys_description").empty());
    }
    {
        // Value runs to the end without a NUL.
        unsigned char b[0x20] = {};
        std::memcpy(b, "sys_description", 16);
        std::memset(b + 16, 'x', sizeof b - 16);
        CHECK(presenceValue(b, sizeof b, "sys_description").empty());
    }
    std::puts("lan_presence_test: ok");
    return 0;
}
