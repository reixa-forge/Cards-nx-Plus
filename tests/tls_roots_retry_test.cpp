// switchu::tls::perform with a scripted curl: a network error while trying the
// roots must not leave the host "tried" for the whole session.
#include <switchu/tls_roots.hpp>
#include <cassert>
#include <cstdarg>
#include <cstdio>
#include <deque>
#include <iterator>
#include <string>
#include <vector>

namespace {
std::deque<CURLcode> g_script;    // what each curl_easy_perform returns
std::vector<std::string> g_cas;   // the CA file each one used ("" = the console's store)
std::string g_ca;
}

extern "C" CURLcode curl_easy_setopt(CURL*, CURLoption option, ...) {
    va_list args;
    va_start(args, option);
    if (option == CURLOPT_CAINFO) {
        const char* file = va_arg(args, const char*);
        g_ca = file ? file : "";
    }
    va_end(args);
    return CURLE_OK;
}

extern "C" CURLcode curl_easy_perform(CURL*) {
    g_cas.push_back(g_ca);
    assert(!g_script.empty());
    const CURLcode rc = g_script.front();
    g_script.pop_front();
    return rc;
}

int main(int, char** argv) {
    // The roots "exist": certDir is this test's own folder, holding files named as the roots.
    std::string dir = argv[0];
    dir = dir.substr(0, dir.rfind('/') + 1);
    for (const char* file : switchu::tls::kRootFiles) std::fclose(std::fopen((dir + file).c_str(), "w"));
    CURL* c = reinterpret_cast<CURL*>(&g_script);
    const std::string url = "https://www.steamgriddb.com/api/v2/x";

    // 1) The console's store refuses the chain, the first root try hits a network error.
    g_script = {CURLE_PEER_FAILED_VERIFICATION, CURLE_COULDNT_CONNECT};
    assert(switchu::tls::perform(c, url, dir) == CURLE_COULDNT_CONNECT);
    assert(g_script.empty());

    // 2) Next request: refused again, and the roots ARE tried again; the second one works.
    g_cas.clear();
    g_script = {CURLE_PEER_FAILED_VERIFICATION, CURLE_PEER_FAILED_VERIFICATION, CURLE_OK};
    assert(switchu::tls::perform(c, url, dir) == CURLE_OK);
    assert(g_cas.size() == 3 && g_cas[0].empty());
    assert(g_cas[2] == dir + switchu::tls::kRootFiles[1]);

    // 3) That root is kept for the host: used straight away next time.
    g_cas.clear();
    g_script = {CURLE_OK};
    assert(switchu::tls::perform(c, url, dir) == CURLE_OK);
    assert(g_cas.size() == 1 && g_cas[0] == dir + switchu::tls::kRootFiles[1]);

    // 4) Every root refused: tried once per session, not on every request.
    const std::string other = "https://example.invalid/x";
    g_script = {CURLE_PEER_FAILED_VERIFICATION};
    for (size_t i = 0; i < std::size(switchu::tls::kRootFiles); ++i) g_script.push_back(CURLE_PEER_FAILED_VERIFICATION);
    assert(switchu::tls::perform(c, other, dir) == CURLE_PEER_FAILED_VERIFICATION);
    g_cas.clear();
    g_script = {CURLE_PEER_FAILED_VERIFICATION};
    assert(switchu::tls::perform(c, other, dir) == CURLE_PEER_FAILED_VERIFICATION);
    assert(g_cas.size() == 1);

    for (const char* file : switchu::tls::kRootFiles) std::remove((dir + file).c_str());
    return 0;
}
