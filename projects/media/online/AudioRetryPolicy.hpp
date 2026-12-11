#pragma once
#include <curl/curl.h>

namespace switube::native {
inline bool retryableAudioRequest(CURLcode code, long status) {
    if (status >= 400) return status == 408 || status == 429 || status == 500 ||
                               status == 502 || status == 503 || status == 504;
    return code == CURLE_OPERATION_TIMEDOUT || code == CURLE_COULDNT_CONNECT ||
           code == CURLE_COULDNT_RESOLVE_HOST || code == CURLE_RECV_ERROR ||
           code == CURLE_SEND_ERROR || code == CURLE_PARTIAL_FILE || code == CURLE_GOT_NOTHING;
}
}
