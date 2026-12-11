#include <switchu/steamgriddb_status.hpp>
#include <cassert>
#include <initializer_list>

int main() {
    using namespace switchu::steamgriddb;
    // HTTP answers.
    static_assert(classify(200, 0) == KeyCheck::Works);
    static_assert(classify(401, 0) == KeyCheck::Refused);
    static_assert(classify(403, 0) == KeyCheck::Refused);
    static_assert(classify(429, 0) == KeyCheck::RateLimited);
    static_assert(classify(500, 0) == KeyCheck::ServerError);
    static_assert(classify(503, 0) == KeyCheck::ServerError);
    static_assert(classify(404, 0) == KeyCheck::Other);
    // No answer: curl's error says why (no longer always "check the internet").
    static_assert(classify(0, 6) == KeyCheck::NoDns);
    static_assert(classify(0, 7) == KeyCheck::NoConnection);
    static_assert(classify(0, 28) == KeyCheck::NoConnection);
    static_assert(classify(0, 56) == KeyCheck::NoConnection);
    static_assert(classify(0, 35) == KeyCheck::Certificate);
    static_assert(classify(0, 60) == KeyCheck::Certificate);
    static_assert(classify(0, 77) == KeyCheck::Certificate);
    static_assert(classify(0, 1) == KeyCheck::Other);
    // An HTTP status wins over a stale curl code.
    static_assert(classify(200, 6) == KeyCheck::Works);
    // The single number the key check returns, and back.
    static_assert(encode(200, 0) == 200);
    static_assert(encode(0, 6) == -6);
    static_assert(encode(403, 0) == 403);
    for (long status : {200L, 401L, 403L, 429L, 500L, 404L})
        assert(classifyEncoded(encode(status, 0)) == classify(status, 0));
    for (int curl : {6, 7, 28, 35, 60, 77, 1})
        assert(classifyEncoded(encode(0, curl)) == classify(0, curl));
    return 0;
}
