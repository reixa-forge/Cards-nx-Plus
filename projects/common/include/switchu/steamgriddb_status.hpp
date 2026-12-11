#pragma once

// What a SteamGridDB key check's answer means, for the message CardsNX shows.
// "Check the internet connection" was shown for every failure, even when the
// internet worked (CardsNX#96, #97, #66): the real reason is told now.
namespace switchu::steamgriddb {

enum class KeyCheck {
    Works,        // 200
    Refused,      // 401/403: the key is wrong
    RateLimited,  // 429: too many requests, try again in a minute
    ServerError,  // 5xx: SteamGridDB itself is having trouble
    NoDns,        // the name steamgriddb.com wasn't found (DNS, blocked by a hosts file)
    NoConnection, // couldn't connect, or no answer in time
    Certificate,  // the secure connection was refused (certificate, TLS)
    Other,        // anything else: the code is shown
};

// httpStatus: the HTTP status (0: no answer); curlCode: curl's error when there was none.
// (curl's codes as numbers: CURLE_COULDNT_RESOLVE_HOST 6, CURLE_COULDNT_CONNECT 7,
// CURLE_OPERATION_TIMEDOUT 28, CURLE_GOT_NOTHING 52, CURLE_SEND_ERROR 55, CURLE_RECV_ERROR 56,
// CURLE_SSL_CONNECT_ERROR 35, CURLE_PEER_FAILED_VERIFICATION 60, CURLE_SSL_CACERT_BADFILE 77,
// CURLE_SSL_ISSUER_ERROR 83, CURLE_SSL_INVALIDCERTSTATUS 91.)
constexpr KeyCheck classify(long httpStatus, int curlCode) {
    if (httpStatus == 200) return KeyCheck::Works;
    if (httpStatus == 401 || httpStatus == 403) return KeyCheck::Refused;
    if (httpStatus == 429) return KeyCheck::RateLimited;
    if (httpStatus >= 500 && httpStatus < 600) return KeyCheck::ServerError;
    if (httpStatus != 0) return KeyCheck::Other;
    switch (curlCode) {
        case 6: return KeyCheck::NoDns;
        case 7:
        case 28:
        case 52:
        case 55:
        case 56: return KeyCheck::NoConnection;
        case 35:
        case 60:
        case 77:
        case 83:
        case 91: return KeyCheck::Certificate;
        default: return KeyCheck::Other;
    }
}

// The key check's single number: the HTTP status, or minus curl's error when no answer came.
constexpr long encode(long httpStatus, int curlCode) { return httpStatus != 0 ? httpStatus : -static_cast<long>(curlCode); }
constexpr KeyCheck classifyEncoded(long code) { return code > 0 ? classify(code, 0) : classify(0, static_cast<int>(-code)); }

} // namespace switchu::steamgriddb
