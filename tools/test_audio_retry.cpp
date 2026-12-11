#include "../projects/media/online/AudioRetryPolicy.hpp"
#include <cassert>
int main() {
    using switube::native::retryableAudioRequest;
    assert(retryableAudioRequest(CURLE_OPERATION_TIMEDOUT, 0));
    assert(retryableAudioRequest(CURLE_RECV_ERROR, 206));
    assert(retryableAudioRequest(CURLE_HTTP_RETURNED_ERROR, 503));
    assert(retryableAudioRequest(CURLE_PARTIAL_FILE, 206));
    assert(!retryableAudioRequest(CURLE_HTTP_RETURNED_ERROR, 403));
    assert(!retryableAudioRequest(CURLE_HTTP_RETURNED_ERROR, 404));
    assert(!retryableAudioRequest(CURLE_PEER_FAILED_VERIFICATION, 0));
    assert(!retryableAudioRequest(CURLE_ABORTED_BY_CALLBACK, 0));
    assert(!retryableAudioRequest(CURLE_WRITE_ERROR, 200));
}
