#pragma once
// The companion web app: this Switch's side, served on the home network. With CardsNX's Settings >
// Internet > Companion app on (config/CardsNX/companion.json: {"enabled":true,"key":"<32 hex>"}),
// the daemon listens on port 8765 (lan_server.hpp): a phone on the same Wi-Fi opens the page
// (sdmc:/switch/CardsNX/companion), the title icons (/icon/<tid>) and a WebSocket (/ws), each with
// ?key=. Up to 2 phones at once. Each gets a hello with the last state, then what's playing, the
// battery and today's play time, and each new screenshot. The web app asks for the rest
// ({"cmd":...}): games, launch (main.cpp hands it to the menu), album, profile, friends,
// achievements, settings and set (CardsNX takes config/CardsNX/companion_set.json). The Files tab
// browses and downloads from the SD over plain HTTP (/fs/list, /fs/file, read-only). Pictures go as
// base64 parts ({"type":"pic"}). Arrange and rename (order, rename) and a restore go to the menu
// through companion_set.json / companion_restore.json; a backup goes to the phone in base64 parts
// ({"type":"backup"}); Discord messages HOME logs in notifications.txt go to it as notices. It uses the Discord status's network pieces (presence.hpp): the
// newlib heap (the server's buffers too) and the shared network start.
#include "achievements_watch.hpp"
#include "lan_edits.hpp"
#include "lan_presence.hpp"
#include "lan_server.hpp"
#include "presence.hpp"
#include "remote.hpp"
#include "screen_nal.hpp"
#include "usb_link.hpp"
#include <switube/ipc_protocol.h>

#include <switchu/achievements.hpp>
#include <switchu/control_cache.hpp>

#include <filesystem>
#include <memory>

namespace switchu::daemon::companion {
namespace detail {
using namespace switchu::daemon::presence::detail;
using switchu::daemon::lan::LanServer;

inline constexpr uint16_t kPort = 8765;
inline constexpr const char* kPageDir = "sdmc:/switch/CardsNX/companion"; // (no trailing slash: the server adds it)
inline constexpr size_t kMaxPhones = 2;
inline constexpr int kIdleWaitMs = 500; // the loop's longest wait with nobody connected
inline constexpr const char* kPhoneSettings = "sdmc:/config/CardsNX/companion_set.json";
inline constexpr const char* kCardsSettings = "sdmc:/config/CardsNX/settings.json";
inline constexpr const char* kRestore = "sdmc:/config/CardsNX/companion_restore.json"; // (the menu takes it)
inline constexpr const char* kNotifications = "sdmc:/config/CardsNX/notifications.txt";
inline Thread g_thread;
inline std::atomic<bool> g_run{false};
inline std::atomic<bool> g_asleep{false}; // the console sleeps: no connection kept open
inline bool g_started = false;
inline std::atomic<u64> g_launch{0};           // a game the phone asked for (main.cpp takes it to the menu)
inline std::atomic<bool> g_settingsNew{false}; // the phone changed settings (main.cpp tells the menu)
inline u64 g_screenUntil = 0;                  // the phone watches the screen until then (ms; it asks again every few seconds)

struct Cfg {
    bool enabled = false;
    std::string key;
};

inline Cfg readCfg() {
    Cfg c;
    try {
        std::ifstream f("sdmc:/config/CardsNX/companion.json");
        if (!f) return c;
        const auto j = nlohmann::json::parse(f, nullptr, false);
        if (!j.is_object()) return c;
        c.enabled = j.contains("enabled") && j["enabled"].is_boolean() && j["enabled"].get<bool>();
        if (j.contains("key") && j["key"].is_string()) c.key = j["key"].get<std::string>();
        bool hex = c.key.size() == 32;
        for (char ch : c.key) hex = hex && ((ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f'));
        if (!hex) c.enabled = false;
    } catch (...) {
        c.enabled = false;
    }
    return c;
}

inline u64 msNow() { return armTicksToNs(armGetSystemTick()) / 1'000'000ULL; }

// A buffer from newlib's heap, freed on every way out (the server can throw: bad_alloc).
struct NlFree {
    void operator()(void* p) const { nlFree(p); }
};
template <class T> using NlPtr = std::unique_ptr<T, NlFree>;

// What the phones sent and who came in, kept until the companion thread's loop answers them (a
// picture's sending pumps the server too: see roomToSend). The phones' ids: the newest few (one
// that's gone has nothing waiting). The last state sent (or kept, with no phone): each new phone's
// hello. Only the companion thread touches these.
inline std::vector<std::string> g_inbox;
inline std::vector<int> g_joined, g_phoneIds;
inline std::string g_lastState;

// The phones that just came in: each gets its hello before anything else, and is counted in
// roomToSend's wait from now on.
// What happened to the phones (who came, who left and why, errors): config/CardsNX/companion.log,
// kept small. For finding out why a phone keeps reconnecting.
inline void clog(const char* fmt, ...) {
    constexpr const char* kPath = "sdmc:/config/CardsNX/companion.log";
    FILE* f = std::fopen(kPath, "a");
    if (!f) return;
    std::fseek(f, 0, SEEK_END);
    if (std::ftell(f) > 64 * 1024) {
        std::fclose(f);
        f = std::fopen(kPath, "w");
        if (!f) return;
    }
    std::fprintf(f, "[%lld] ", static_cast<long long>(std::time(nullptr)));
    va_list args;
    va_start(args, fmt);
    std::vfprintf(f, fmt, args);
    va_end(args);
    std::fputc('\n', f);
    std::fclose(f);
}

inline void greetJoined(LanServer& gw) {
    for (const int id : g_joined) {
        clog("phone %d joined (%zu connected)", id, gw.phones());
        g_phoneIds.push_back(id);
        if (g_phoneIds.size() > 4) g_phoneIds.erase(g_phoneIds.begin());
        gw.sendTextTo(id, "{\"type\":\"hello\",\"online\":true,\"state\":"
                              + (g_lastState.empty() ? std::string("null") : g_lastState) + "}");
    }
    g_joined.clear();
}

// Text queued for a phone past 256 KB drops it, and a picture is many 96 KB parts: before each
// part, wait (pumping, so the page and icons are still served) until every phone has at most
// 64 KB still to take. After 5 s it goes anyway (a phone that stopped reading is dropped by the
// server). False when no phone is left or the companion is stopping.
inline bool roomToSend(LanServer& gw) {
    constexpr size_t kRoom = 64 * 1024;
    const u64 until = msNow() + 5000;
    while (gw.phones() && g_run.load()) {
        size_t most = 0;
        for (const int id : g_phoneIds) most = std::max(most, gw.pendingBytes(id));
        if (most <= kRoom || msNow() > until) return true;
        svcSleepThread(5'000'000ULL);
        gw.pump(g_inbox, g_joined);
        usblink::service(gw);
        greetJoined(gw);
    }
    return false;
}

inline std::string hex16(u64 v) {
    char buf[17];
    std::snprintf(buf, sizeof(buf), "%016lX", static_cast<unsigned long>(v));
    return buf;
}

// The software on this Switch, by name: HomeNX's icon cache knows every title it has seen.
inline std::vector<std::pair<u64, std::string>> knownGames() {
    std::vector<std::pair<u64, std::string>> out;
    std::error_code ec;
    for (const auto& e : std::filesystem::directory_iterator(switchu::control_cache::kCacheDir, ec)) {
        const std::string file = e.path().filename().string();
        if (file.size() != 21 || file.compare(16, 5, ".meta") != 0) continue;
        const u64 tid = std::strtoull(file.substr(0, 16).c_str(), nullptr, 16);
        switchu::control_cache::Meta meta;
        if (!tid || !switchu::control_cache::readMeta(tid, meta)) continue;
        const char* name = meta.name[0] ? meta.name : meta.english_name;
        if (name[0]) out.emplace_back(tid, name);
    }
    return out;
}

inline nlohmann::json readJson(const char* path);

// CardsNX's My order (Games page) and renames: the settings', with the phone's changes not yet
// taken by the menu (companion_set.json) over them.
struct Edits {
    std::vector<std::string> order;
    std::map<std::string, std::string> names;
};

inline Edits readEdits() {
    Edits e;
    const auto cards = readJson(kCardsSettings), pending = readJson(kPhoneSettings);
    const auto& o = pending.contains("orderGames") ? pending : cards;
    if (o.contains("orderGames") && o["orderGames"].is_array())
        for (const auto& t : o["orderGames"])
            if (t.is_string()) e.order.push_back(t.get<std::string>());
    for (const auto* from : {&cards, &pending})
        if (from->contains("names") && (*from)["names"].is_object())
            for (const auto& [k, v] : (*from)["names"].items())
                if (v.is_string()) e.names[k] = v.get<std::string>(); // ("" from the phone: its own name again)
    return e;
}

// The games by name (as before) with their renames ("own": the real name), and "order": every
// one's id in My order (the phone's Arrange).
inline std::string gamesJson() {
    std::vector<std::pair<std::string, std::string>> known;
    for (const auto& [tid, name] : knownGames()) known.emplace_back(hex16(tid), name);
    const Edits e = readEdits();
    const auto shown = lan::arrange(known, e.order, e.names);
    std::string out = "{\"type\":\"games\",\"games\":[";
    bool first = true;
    for (const auto& g : shown) {
        out += std::string(first ? "" : ",") + "{\"tid\":\"" + g.tid + "\",\"name\":" + jsonText(g.name)
             + (g.own.empty() ? std::string() : ",\"own\":" + jsonText(g.own)) + "}";
        first = false;
    }
    out += "],\"order\":[";
    first = true;
    for (const auto& g : shown) {
        out += std::string(first ? "\"" : ",\"") + g.tid + "\"";
        first = false;
    }
    return out + "]}";
}

// Today's date where the Switch is (for "played today").
inline int today() {
    TimeCalendarTime t{};
    TimeCalendarAdditionalInfo info{};
    if (R_FAILED(timeToCalendarTimeWithMyRule(static_cast<u64>(std::time(nullptr)), &t, &info))) return 0;
    return t.year * 10000 + t.month * 100 + t.day;
}

// Who's using the Switch, for the profile, friends and the state's "user": the account picked on
// HOME (see menuUser; games start as it), else the account the running game opened (ListOpenUsers,
// acc cmd 3: libnx has no wrapper), else the one the last game was started with (main.cpp:
// noteLaunchUser), else the account last opened, else the first. The launch user is written by the
// main thread.
inline std::mutex g_userMu;
inline AccountUid g_launchUser{};

inline bool openUser(AccountUid& out) {
    AccountUid list[ACC_USER_LIST_SIZE]{};
    if (R_FAILED(serviceDispatch(accountGetServiceSession(), 3, .buffer_attrs = {SfBufferAttr_HipcPointer | SfBufferAttr_Out},
                                 .buffers = {{list, sizeof(list)}})))
        return false;
    for (const AccountUid& u : list) {
        if (accountUidIsValid(&u)) {
            out = u;
            return true;
        }
    }
    return false;
}

// "0123...": 32 hex digits, uid[0] first (how both menus save it).
inline bool uidFromHex(const std::string& s, AccountUid& out) {
    if (s.size() != 32) return false;
    for (const char c : s)
        if (!std::isxdigit(static_cast<unsigned char>(c))) return false;
    AccountUid u{};
    u.uid[0] = std::strtoull(s.substr(0, 16).c_str(), nullptr, 16);
    u.uid[1] = std::strtoull(s.substr(16).c_str(), nullptr, 16);
    if (!accountUidIsValid(&u)) return false;
    out = u;
    return true;
}

// One menu's saved pick, read again whenever its file changes (time or size). Companion thread only.
struct SavedUser {
    const char* path;
    const char* key;     // the uid's key
    const char* enabled; // a bool key that must be true, or null
    bool known = false, have = false;
    time_t mtime = 0;
    off_t size = 0;
    AccountUid uid{};

    // Reads the file again if it changed; false when it isn't there. [have]/[uid]: its pick.
    bool refresh() {
        struct stat st{};
        if (stat(path, &st) != 0) {
            known = have = false;
            mtime = 0;
            return false;
        }
        if (!known || st.st_mtime != mtime || st.st_size != size) {
            known = true;
            mtime = st.st_mtime;
            size = st.st_size;
            have = false;
            bool whole = false;
            try {
                std::ifstream f(path);
                const auto j = f ? nlohmann::json::parse(f, nullptr, false) : nlohmann::json();
                whole = j.is_object();
                const bool on = !enabled || (whole && j.contains(enabled) && j[enabled].is_boolean() && j[enabled].get<bool>());
                if (on && whole && j.contains(key) && j[key].is_string()) have = uidFromHex(j[key].get<std::string>(), uid);
            } catch (...) {
                have = false;
            }
            if (!whole) known = false; // (half-written: read again next time)
        }
        return true;
    }
};

// The account picked on HOME. CardsNX's Cards screen keeps it as settings.json "user" (its user
// pill; with none saved it shows the account last opened, else the first); the other layout's menu
// keeps a locked launch profile in home.json. Each menu writes only its own file, so the newer file
// is the menu in use: a file left from a layout no longer used is older and loses. False when the
// menu in use has no pick saved (the caller falls back as the Cards screen does).
inline bool menuUser(AccountUid& out) {
    static SavedUser cards{"sdmc:/config/CardsNX/settings.json", "user", nullptr};
    static SavedUser home{"sdmc:/config/CardsNX/home.json", "defaultProfileUid", "defaultProfileEnabled"};
    const bool haveCards = cards.refresh(), haveHome = home.refresh();
    SavedUser* in = nullptr;
    if (haveCards && (!haveHome || cards.mtime >= home.mtime)) in = &cards;
    else if (haveHome) in = &home;
    if (!in || !in->have) return false;
    out = in->uid;
    return true;
}

inline const char* userSource(int i) {
    static constexpr const char* kNames[] = {"none", "home screen", "game", "launch", "last opened", "first"};
    return kNames[i];
}

inline AccountUid user(int* source = nullptr) {
    AccountUid uid{};
    auto from = [&](int s) {
        if (source) *source = s;
        return uid;
    };
    if (menuUser(uid)) return from(1);
    if (openUser(uid)) return from(2);
    {
        std::lock_guard<std::mutex> lk(g_userMu);
        if (accountUidIsValid(&g_launchUser)) {
            uid = g_launchUser;
            return from(3);
        }
    }
    if (R_SUCCEEDED(accountGetLastOpenedUser(&uid)) && accountUidIsValid(&uid)) return from(4);
    AccountUid all[ACC_USER_LIST_SIZE]{};
    s32 n = 0;
    if (R_SUCCEEDED(accountListAllUsers(all, ACC_USER_LIST_SIZE, &n)) && n > 0) {
        uid = all[0];
        return from(5);
    }
    uid = AccountUid{};
    return from(0);
}

inline std::string uidHex(const AccountUid& u) {
    char buf[33];
    std::snprintf(buf, sizeof(buf), "%016llX%016llX", static_cast<unsigned long long>(u.uid[0]),
                  static_cast<unsigned long long>(u.uid[1]));
    return buf;
}

inline size_t base64(const u8* in, size_t n, char* out) {
    static constexpr char kAbc[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    size_t k = 0;
    for (size_t i = 0; i < n; i += 3) {
        const u32 v = (static_cast<u32>(in[i]) << 16) | (i + 1 < n ? static_cast<u32>(in[i + 1]) << 8 : 0u)
                    | (i + 2 < n ? static_cast<u32>(in[i + 2]) : 0u);
        out[k++] = kAbc[(v >> 18) & 63];
        out[k++] = kAbc[(v >> 12) & 63];
        out[k++] = i + 1 < n ? kAbc[(v >> 6) & 63] : '=';
        out[k++] = i + 2 < n ? kAbc[v & 63] : '=';
    }
    return k;
}

// A JPEG to the phones, in parts of up to 96 KB of base64 (each waits for room: roomToSend):
// {"type":"pic","kind":...,"key":...,<meta>"part":i,"parts":n,"data":"..."}; `meta` is more fields,
// each with its comma. All of it in newlib's heap.
inline bool sendPicture(LanServer& gw, const char* kind, const std::string& key, const std::string& meta, const u8* jpg, size_t n) {
    constexpr size_t kPart = 96 * 1024; // (a multiple of 4)
    const size_t textLen = (n + 2) / 3 * 4;
    const NlPtr<char> text(static_cast<char*>(nlMalloc(textLen + 1)));
    if (!text) return false;
    base64(jpg, n, text.get());
    const size_t parts = (textLen + kPart - 1) / kPart;
    const std::string head = std::string("{\"type\":\"pic\",\"kind\":\"") + kind + "\",\"key\":" + jsonText(key) + "," + meta;
    const size_t room = head.size() + 64;
    const NlPtr<char> msg(static_cast<char*>(nlMalloc(room + kPart + 2)));
    bool ok = msg != nullptr;
    for (size_t i = 0; ok && i < parts; ++i) {
        if (!roomToSend(gw)) {
            ok = false;
            break;
        }
        const size_t from = i * kPart, len = std::min(kPart, textLen - from);
        size_t k = static_cast<size_t>(std::snprintf(msg.get(), room, "%s\"part\":%u,\"parts\":%u,\"data\":\"", head.c_str(),
                                                     static_cast<unsigned>(i), static_cast<unsigned>(parts)));
        std::memcpy(msg.get() + k, text.get() + from, len);
        k += len;
        msg.get()[k++] = '"';
        msg.get()[k++] = '}';
        gw.sendText(msg.get(), k);
    }
    return ok;
}

// ---- The Album: screenshots by when they were taken (YYYYMMDDhhmmss and their number that second).
inline std::string shotKey(const CapsAlbumFileId& id) {
    const CapsAlbumFileDateTime& t = id.datetime;
    char key[24];
    std::snprintf(key, sizeof(key), "%04u%02u%02u%02u%02u%02u%02u", t.year, t.month, t.day, t.hour, t.minute, t.second, t.id);
    return key;
}

struct Shot {
    CapsAlbumEntry entry;
    std::string key;
};

// The screenshots and videos taken after `after` (and before `before`, when given: the phone
// asking for older ones): the newest `most` of them, oldest first (`most` 0: none, just the
// count). `count`, if given, gets how many there are.
inline constexpr u8 kAlbumKinds = CapsAlbumFileContentsFlag_ScreenShot | CapsAlbumFileContentsFlag_Movie;
inline bool isVideo(const CapsAlbumEntry& e) {
    return e.file_id.content == CapsAlbumFileContents_Movie || e.file_id.content == CapsAlbumFileContents_ExtraMovie;
}
inline std::vector<Shot> newShots(const std::string& after, size_t most, u64* count, const std::string& before = {}) {
    std::vector<Shot> out;
    if (count) *count = 0;
    if (R_FAILED(capsaInitialize())) return out;
    for (const CapsAlbumStorage storage : {CapsAlbumStorage_Nand, CapsAlbumStorage_Sd}) {
        u64 n = 0, got = 0;
        if (R_FAILED(capsaGetAlbumFileCountEx0(storage, kAlbumKinds, &n)) || n == 0) continue;
        if (count) *count += n;
        if (!most) continue;
        const NlPtr<CapsAlbumEntry> holder(static_cast<CapsAlbumEntry*>(nlCalloc(n, sizeof(CapsAlbumEntry))));
        CapsAlbumEntry* list = holder.get();
        if (!list) continue;
        if (R_SUCCEEDED(capsaGetAlbumFileListEx0(storage, kAlbumKinds, &got, list, n)))
            for (u64 i = 0; i < std::min(got, n); ++i) {
                std::string key = shotKey(list[i].file_id);
                if (key <= after || (!before.empty() && key >= before)) continue;
                if (out.size() < most) {
                    out.push_back({list[i], std::move(key)});
                    continue;
                }
                auto oldest = std::min_element(out.begin(), out.end(), [](const Shot& a, const Shot& b) { return a.key < b.key; });
                if (key > oldest->key) *oldest = {list[i], std::move(key)};
            }
    }
    capsaExit();
    std::sort(out.begin(), out.end(), [](const Shot& a, const Shot& b) { return a.key < b.key; });
    return out;
}

// Each one as a "photo" picture with its game's name; the newest key sent back. A video goes as
// its Album thumbnail marked "video" (the video itself, tens of MB, plays on the Switch).
inline std::string sendShots(LanServer& gw, const std::vector<Shot>& shots, std::string newest) {
    for (const Shot& s : shots) {
        if (!gw.phones() || !g_run.load()) break; // (they left, or stopping: the rest stay new for next time)
        const bool video = isVideo(s.entry);
        const u64 size = video ? 0x50000 : s.entry.size;
        if (size && size <= 0x200000) {
            const NlPtr<u8> jpg(static_cast<u8*>(nlMalloc(size)));
            u64 got = 0;
            bool ok = false;
            if (jpg && R_SUCCEEDED(capsaInitialize())) {
                const Result rc = video ? capsaLoadAlbumFileThumbnail(&s.entry.file_id, &got, jpg.get(), size)
                                        : capsaLoadAlbumFile(&s.entry.file_id, &got, jpg.get(), size);
                ok = R_SUCCEEDED(rc) && got > 0 && got <= size;
                capsaExit();
            }
            if (ok) {
                const u64 app = s.entry.file_id.application_id;
                sendPicture(gw, "photo", s.key, std::string(video ? "\"video\":true," : "") + "\"game\":"
                            + jsonText(app ? gameName(app) : std::string()) + ",", jpg.get(), got);
            }
        }
        if (s.key > newest) newest = s.key;
    }
    return newest;
}

// ---- Profile: name, picture, friend code and play time.
inline void openFriends() {
    if (R_FAILED(friendsInitialize(FriendsServiceType_Administrator))) friendsInitialize(FriendsServiceType_System);
}

inline std::string friendCode(AccountUid uid) {
    std::string code;
    openFriends();
    const NlPtr<FriendsUserSetting> set(static_cast<FriendsUserSetting*>(nlCalloc(1, sizeof(FriendsUserSetting))));
    if (set && R_SUCCEEDED(friendsGetUserSetting(uid, set.get())))
        code.assign(set->friend_code, strnlen(set->friend_code, sizeof(set->friend_code)));
    friendsExit();
    return code;
}

inline void sendProfile(LanServer& gw) {
    const AccountUid uid = user();
    std::string name;
    NlPtr<u8> avatar;
    u32 avatarSize = 0;
    AccountProfile prof;
    if (accountUidIsValid(&uid) && R_SUCCEEDED(accountGetProfile(&prof, uid))) {
        AccountProfileBase base{};
        AccountUserData data{};
        if (R_SUCCEEDED(accountProfileGet(&prof, &data, &base))) name.assign(base.nickname, strnlen(base.nickname, sizeof(base.nickname)));
        u32 size = 0;
        if (R_SUCCEEDED(accountProfileGetImageSize(&prof, &size)) && size > 0 && size <= 0x40000
            && (avatar.reset(static_cast<u8*>(nlMalloc(size))), avatar)
            && R_FAILED(accountProfileLoadImage(&prof, avatar.get(), size, &avatarSize)))
            avatarSize = 0;
        accountProfileClose(&prof);
    }
    // Play time: this user's, every game HomeNX knows, the most played first.
    struct Played {
        u64 tid, minutes;
        s64 last;
        std::string name;
    };
    std::vector<Played> played;
    u64 total = 0;
    if (accountUidIsValid(&uid) && R_SUCCEEDED(pdmqryInitialize())) {
        for (auto& [tid, game] : knownGames()) {
            PdmPlayStatistics st{};
            if (R_FAILED(pdmqryQueryPlayStatisticsByApplicationIdAndUserAccountId(tid, uid, false, &st)) || !st.playtime) continue;
            const u64 minutes = st.playtime / 60'000'000'000ULL;
            const s64 last = st.last_timestamp_user && st.last_timestamp_user < 100'000'000ULL
                           ? static_cast<s64>(pdmPlayTimestampToPosix(static_cast<u32>(st.last_timestamp_user)))
                           : static_cast<s64>(st.last_timestamp_user);
            total += minutes;
            played.push_back({tid, minutes, last, std::move(game)});
        }
        pdmqryExit();
    }
    std::sort(played.begin(), played.end(), [](const Played& a, const Played& b) { return a.minutes > b.minutes; });
    std::string out = "{\"type\":\"profile\",\"name\":" + jsonText(name) + ",\"code\":" + jsonText(friendCode(uid))
                    + ",\"minutes\":" + std::to_string(total) + ",\"games\":" + std::to_string(played.size()) + ",\"top\":[";
    for (size_t i = 0; i < played.size() && i < 12; ++i)
        out += std::string(i ? "," : "") + "{\"tid\":\"" + hex16(played[i].tid) + "\",\"name\":" + jsonText(played[i].name)
             + ",\"minutes\":" + std::to_string(played[i].minutes) + ",\"last\":" + std::to_string(played[i].last) + "}";
    gw.sendText(out + "]}");
    if (avatarSize) sendPicture(gw, "avatar", "me", "", avatar.get(), avatarSize);
}

// ---- Friends: the console's list (the friends service keeps it offline too). The layouts and
// commands are FriendStore.cpp's (HomeNX's friends screen), which has the notes.
// The first 16 bytes are the friend's current (or last) game, not a user id: nn::friends'
// ApplicationInfo {application id, presence group id}.
struct UserPresence {
    u64 applicationId;
    u64 presenceGroupId;
    s64 lastOnline;
    u32 status;
    u8 samePresenceGroup;
    u8 pad[3];
    u8 appKeyValue[0xC0];
};
static_assert(sizeof(UserPresence) == 0xE0);

struct FriendImpl {
    AccountUid uid;
    u64 networkId;
    char nickname[0x21];
    u8 pad[7];
    UserPresence presence;
    u8 favourite;
    u8 isNew;
    u8 unknown[6];
    u8 valid;
    u8 reserved[0x200 - 0x129];
};
static_assert(sizeof(FriendImpl) == 0x200);

inline constexpr int kMaxFriends = 300;

inline Result getFriendList(Service* s, AccountUid uid, FriendImpl* list, s32& count, bool offsetFirst) {
    count = 0;
    if (!offsetFirst) {
        struct { AccountUid uid; u8 filter[0x10]; u64 pidPlaceholder; s32 offset; u32 pad; } in{uid, {}, 0, 0, 0};
        return serviceDispatchInOut(s, 10101, in, count, .buffer_attrs = {SfBufferAttr_HipcMapAlias | SfBufferAttr_Out},
                                    .buffers = {{list, sizeof(FriendImpl) * kMaxFriends}}, .in_send_pid = true);
    }
    struct { s32 offset; u32 pad; AccountUid uid; u8 filter[0x10]; u64 pidPlaceholder; } in{0, 0, uid, {}, 0};
    return serviceDispatchInOut(s, 10101, in, count, .buffer_attrs = {SfBufferAttr_HipcMapAlias | SfBufferAttr_Out},
                                .buffers = {{list, sizeof(FriendImpl) * kMaxFriends}}, .in_send_pid = true);
}

// The list, then the pictures the phone doesn't have yet (`have`: their ids).
inline void sendFriends(LanServer& gw, const std::vector<std::string>& have) {
    const AccountUid uid = user();
    const NlPtr<FriendImpl> holder(static_cast<FriendImpl*>(nlCalloc(kMaxFriends, sizeof(FriendImpl))));
    FriendImpl* list = holder.get();
    if (!list || !accountUidIsValid(&uid)) {
        gw.sendText("{\"type\":\"friends\",\"friends\":[]}");
        return;
    }
    openFriends();
    Service* s = friendsGetServiceSession_IFriendsService();
    s32 count = 0;
    if (R_FAILED(getFriendList(s, uid, list, count, false)) || count == 0) getFriendList(s, uid, list, count, true);
    count = std::clamp(count, 0, kMaxFriends);
    std::string out = "{\"type\":\"friends\",\"friends\":[";
    std::map<u64, std::string> names;
    for (s32 i = 0; i < count; ++i) {
        const FriendImpl& f = list[i];
        out += std::string(i ? "," : "") + "{\"id\":\"" + hex16(f.networkId) + "\",\"name\":"
             + jsonText(std::string(f.nickname, strnlen(f.nickname, sizeof(f.nickname)))) + ",\"status\":"
             + std::to_string(f.presence.status) + ",\"last\":" + std::to_string(f.presence.lastOnline)
             + ",\"fav\":" + (f.favourite ? "true" : "false");
        // What they're playing: only while online (offline it's their last game, which the
        // console's own list doesn't show either). The name when this Switch knows the game.
        if (f.presence.status != 0 && f.presence.applicationId != 0) {
            const u64 app = f.presence.applicationId;
            auto it = names.find(app);
            if (it == names.end()) it = names.emplace(app, gameName(app)).first;
            out += ",\"app\":\"" + hex16(app) + "\",\"game\":" + jsonText(it->second) + ",\"desc\":"
                 + jsonText(switchu::daemon::lan::presenceValue(f.presence.appKeyValue, sizeof(f.presence.appKeyValue), "sys_description"));
        }
        out += "}";
    }
    gw.sendText(out + "]}");
    constexpr size_t kImage = 0x20000;
    const NlPtr<u8> image(static_cast<u8*>(nlMalloc(kImage)));
    for (s32 i = 0; image && i < count; ++i) {
        const std::string id = hex16(list[i].networkId);
        if (std::find(have.begin(), have.end(), id) != have.end()) continue;
        struct { AccountUid uid; u64 networkId; } in{uid, list[i].networkId};
        s32 size = 0;
        if (R_SUCCEEDED(serviceDispatchInOut(s, 10110, in, size, .buffer_attrs = {SfBufferAttr_HipcMapAlias | SfBufferAttr_Out},
                                             .buffers = {{image.get(), kImage}}))
            && size > 0 && static_cast<size_t>(size) <= kImage)
            sendPicture(gw, "friend", id, "", image.get(), static_cast<size_t>(size));
    }
    friendsExit();
}

// ---- Achievements: what HomeNX has awarded (config/CardsNX/achievements.txt) and what's left.
inline std::string achievementsJson() {
    namespace ach = switchu::achievements;
    const ach::Earned e = ach::load();
    std::map<u64, std::string> names;
    std::string out = std::string("{\"type\":\"achievements\",\"watching\":") + (switchu::daemon::achievements_watch::detail::g_started ? "true" : "false")
                    + ",\"hours\":" + std::to_string(e.totalSeconds / 3600) + ",\"played\":" + std::to_string(e.gamesPlayed) + ",\"earned\":[";
    bool first = true;
    for (const auto& [k, when] : e.when) {
        const size_t sp = k.find(' ');
        if (sp == std::string::npos) continue;
        const std::string who = k.substr(0, sp), id = k.substr(sp + 1);
        std::string game;
        if (who != "all") {
            const u64 tid = std::strtoull(who.c_str(), nullptr, 16);
            auto it = names.find(tid);
            if (it == names.end()) it = names.emplace(tid, gameName(tid)).first;
            game = it->second;
        }
        const ach::Milestone* m = ach::milestone(id.c_str());
        const std::string name = m ? std::string(m->name) : id.rfind("p.", 0) == 0 ? id.substr(2) : id;
        out += std::string(first ? "" : ",") + "{\"game\":" + jsonText(game) + ",\"name\":" + jsonText(name) + ",\"about\":"
             + jsonText(m ? m->about : "") + ",\"tier\":" + std::to_string(m ? static_cast<int>(m->tier) : 0)
             + ",\"when\":" + std::to_string(when) + "}";
        first = false;
    }
    out += "],\"left\":[";
    first = true;
    for (const ach::Milestone& m : ach::kOverall) {
        if (e.when.count(ach::overallKey(m.id))) continue;
        out += std::string(first ? "" : ",") + "{\"name\":" + jsonText(m.name) + ",\"about\":" + jsonText(m.about)
             + ",\"tier\":" + std::to_string(static_cast<int>(m.tier)) + "}";
        first = false;
    }
    return out + "]}";
}

// ---- Settings: a few of CardsNX's (its settings.json), changed through companion_set.json.
struct Knob {
    const char* key;
    int lo, hi, def; // lo -1: on or off
};
inline constexpr Knob kKnobs[] = {
    {"style", 0, 5, 0},           {"layout", 0, 1, 0},          {"accent", 0, 6, 0},         {"glass", 0, 2, 1},
    {"launchStyle", 0, 5, 0},     {"haze", 0, 80, 45},          {"musicVolume", 0, 100, 60}, {"soundVolume", 0, 100, 80},
    {"motion", -1, 1, 1},         {"bgMotion", -1, 1, 1},       {"clock24", -1, 1, 1},       {"showFree", -1, 1, 1},
    {"showTemp", -1, 1, 1},       {"music", -1, 1, 1},          {"shuffle", -1, 1, 0},       {"sounds", -1, 1, 1},
    {"notificationCards", -1, 1, 1},
};

inline nlohmann::json readJson(const char* path) {
    std::ifstream f(path);
    auto j = f ? nlohmann::json::parse(f, nullptr, false) : nlohmann::json();
    return j.is_object() ? j : nlohmann::json::object();
}

inline std::string settingsJson() {
    const auto cards = readJson(kCardsSettings), pending = readJson(kPhoneSettings);
    nlohmann::json values = nlohmann::json::object();
    for (const Knob& k : kKnobs) {
        const auto& from = pending.contains(k.key) ? pending : cards;
        if (k.lo < 0) values[k.key] = from.contains(k.key) && from[k.key].is_boolean() ? from[k.key].get<bool>() : k.def != 0;
        else values[k.key] = from.contains(k.key) && from[k.key].is_number_integer() ? from[k.key].get<int>() : k.def;
    }
    return nlohmann::json{{"type", "settings"}, {"values", values}}.dump();
}

inline bool setSetting(const nlohmann::json& m) {
    if (!m.contains("key") || !m["key"].is_string() || !m.contains("value")) return false;
    const std::string key = m["key"].get<std::string>();
    const auto& value = m["value"];
    for (const Knob& k : kKnobs) {
        if (key != k.key) continue;
        auto pending = readJson(kPhoneSettings);
        if (k.lo < 0 && value.is_boolean()) pending[k.key] = value.get<bool>();
        else if (k.lo >= 0 && value.is_number_integer()) pending[k.key] = std::clamp(value.get<int>(), k.lo, k.hi);
        else return false;
        std::ofstream(kPhoneSettings, std::ios::trunc) << pending.dump();
        g_settingsNew.store(true);
        return true;
    }
    return false;
}

// ---- Arrange and rename from the phone: into companion_set.json, which the menu takes
// (takePhoneSettings: "orderGames" as My order with "sortOrder" 3, "names" merged, "" = own name).
inline void writePending(const nlohmann::json& pending) {
    std::ofstream(kPhoneSettings, std::ios::trunc) << pending.dump();
    g_settingsNew.store(true);
}

inline bool setOrder(const nlohmann::json& m) {
    if (!m.contains("tids") || !m["tids"].is_array() || m["tids"].size() > 4000) return false;
    std::vector<std::string> phone;
    for (const auto& t : m["tids"])
        if (t.is_string()) phone.push_back(t.get<std::string>());
    const auto order = lan::newOrder(phone, readEdits().order);
    if (order.empty()) return false;
    auto pending = readJson(kPhoneSettings);
    pending["orderGames"] = order;
    pending["sortOrder"] = 3;
    writePending(pending);
    return true;
}

inline bool setName(const nlohmann::json& m) {
    if (!m.contains("tid") || !m["tid"].is_string() || !m.contains("name") || !m["name"].is_string()) return false;
    const std::string tid = lan::tidText(m["tid"].get<std::string>());
    if (tid.empty()) return false;
    auto pending = readJson(kPhoneSettings);
    if (!pending.contains("names") || !pending["names"].is_object()) pending["names"] = nlohmann::json::object();
    pending["names"][tid] = lan::cleanName(m["name"].get<std::string>());
    writePending(pending);
    return true;
}

// newlib's heap for a backup's or restore's text (the shared 2 MB one is for little things).
template <class T> struct NlAlloc {
    using value_type = T;
    NlAlloc() = default;
    template <class U> NlAlloc(const NlAlloc<U>&) {}
    T* allocate(size_t n) {
        void* p = nlMalloc(n * sizeof(T));
        if (!p) throw std::bad_alloc();
        return static_cast<T*>(p);
    }
    void deallocate(T* p, size_t) { nlFree(p); }
    template <class U> bool operator==(const NlAlloc<U>&) const { return true; }
};
using NlString = std::basic_string<char, std::char_traits<char>, NlAlloc<char>>;
inline constexpr size_t kMaxSettingsFile = 384 * 1024;

// The settings backup: CardsNX's settings.json as it is on the SD, to the phone in base64 parts
// ({"type":"backup","part":i,"parts":n,"data":...}, each waiting for room like a picture's).
inline void sendBackup(LanServer& gw) {
    NlString text;
    if (FILE* f = std::fopen(kCardsSettings, "rb")) {
        char buf[4096];
        for (size_t n; (n = std::fread(buf, 1, sizeof(buf), f)) > 0 && text.size() <= kMaxSettingsFile;) text.append(buf, n);
        std::fclose(f);
    }
    if (text.empty() || text.size() > kMaxSettingsFile) {
        gw.sendText(std::string("{\"type\":\"toast\",\"text\":\"") + (text.empty() ? "No settings on your Switch yet" : "The settings are too big to send") + "\"}");
        return;
    }
    const auto b64 = lan::base64Encode<NlString>(reinterpret_cast<const unsigned char*>(text.data()), text.size());
    NlString().swap(text);
    constexpr size_t kPart = 96 * 1024;
    const size_t parts = (b64.size() + kPart - 1) / kPart;
    for (size_t i = 0; i < parts; ++i) {
        if (!roomToSend(gw)) return;
        NlString msg("{\"type\":\"backup\",\"part\":");
        msg += std::to_string(i).c_str();
        msg += ",\"parts\":";
        msg += std::to_string(parts).c_str();
        msg += ",\"data\":\"";
        msg.append(b64, i * kPart, kPart);
        msg += "\"}";
        gw.sendText(msg.data(), msg.size());
    }
}

// A restore from the phone, in base64 parts ({"cmd":"restore","part":i,"parts":n,"data":...}).
// Checked whole (JSON, CardsNX's), then left in companion_restore.json for the menu to take in
// place of its settings (it keeps the ones it replaces).
inline lan::PartsIn<NlString> g_restore;

inline void takeRestore(LanServer& gw, const nlohmann::json& m) {
    auto num = [&](const char* k) { return m.contains(k) && m[k].is_number_integer() ? m[k].get<int>() : -1; };
    const std::string data = m.contains("data") && m["data"].is_string() ? m["data"].get<std::string>() : std::string();
    g_restore.most = kMaxSettingsFile / 3 * 4 + 4;
    const auto got = g_restore.add(num("part"), num("parts"), data);
    if (got == lan::PartsIn<NlString>::Got::More) return;
    auto fail = [&](const char* why) { gw.sendText(std::string("{\"type\":\"toast\",\"text\":\"") + why + "\"}"); };
    if (got == lan::PartsIn<NlString>::Got::Bad) return fail("The restore didn't arrive whole: try again");
    NlString text;
    const bool decoded = lan::base64Decode(g_restore.text, text);
    g_restore.clear();
    if (!decoded || !lan::looksLikeSettings(text) || !nlohmann::json::accept(text.begin(), text.end()))
        return fail("That file isn't a CardsNX settings backup");
    FILE* f = std::fopen(kRestore, "wb");
    const bool ok = f && std::fwrite(text.data(), 1, text.size(), f) == text.size();
    if (f) std::fclose(f);
    if (!ok) {
        std::remove(kRestore);
        return fail("Couldn't save it on the SD card");
    }
    clog("restore: %zu bytes from the phone", text.size());
    g_settingsNew.store(true);
    gw.sendText("{\"type\":\"toast\",\"text\":\"Restored: CardsNX uses these settings now\"}");
}

// ---- Discord messages for the phone's notifications: the lines HOME (and the overlay in a game)
// add to notifications.txt while a phone is connected. Read from where the last look ended; a file
// that got shorter (HOME keeps its last 100 lines) is only measured again.
struct NoticeTail {
    long at = -1; // -1: not measured since the first phone came
    std::string carry;
};

inline void sendNotices(LanServer& gw, NoticeTail& tail) {
    FILE* f = std::fopen(kNotifications, "rb");
    long size = 0;
    if (f && std::fseek(f, 0, SEEK_END) == 0) size = std::max(0L, std::ftell(f));
    if (tail.at < 0 || size < tail.at) {
        tail.at = size;
        tail.carry.clear();
    } else if (size > tail.at && f) {
        const long n = std::min(size - tail.at, 16L * 1024);
        std::string chunk(static_cast<size_t>(n), '\0');
        std::fseek(f, tail.at, SEEK_SET);
        chunk.resize(std::fread(chunk.data(), 1, chunk.size(), f));
        tail.at += static_cast<long>(chunk.size());
        for (const auto& n2 : lan::discordNotices(tail.carry, chunk))
            gw.sendText("{\"type\":\"notice\",\"kind\":\"discord\",\"title\":" + jsonText(n2.title) + ",\"text\":" + jsonText(n2.text) + "}");
    }
    if (f) std::fclose(f);
}

inline std::atomic<bool> g_musicWanted{false};

// YouTube Music (the music module's service, when it's running): do `act` (toggle, next, prev,
// volume), then say what's playing. The cover is YouTube's picture of the track (the phone loads it).
inline std::string musicJson(const std::string& act, int value) {
    const auto name = smEncodeName(HOMENX_MUSIC_SERVICE);
    u8 registered = 0;
    Service s{};
    if (R_FAILED(tipcDispatchInOut(smGetServiceSessionTipc(), 65100, name, registered)) || !registered
        || R_FAILED(smGetService(&s, HOMENX_MUSIC_SERVICE))) {
        if (!act.empty()) g_musicWanted.store(true); // (a button on the phone: HOME starts it)
        return "{\"type\":\"music\",\"on\":false}";
    }
    if (act == "toggle") serviceDispatch(&s, SwitubeIpcCommand_PlayPause);
    else if (act == "next") serviceDispatch(&s, SwitubeIpcCommand_Next);
    else if (act == "prev") serviceDispatch(&s, SwitubeIpcCommand_Previous);
    else if (act == "volume") {
        const u32 v = static_cast<u32>(std::clamp(value, 0, 100)) * 10;
        serviceDispatchIn(&s, SwitubeIpcCommand_SetVolume, v);
    }
    SwitubeIpcStatus st{};
    const bool ok = R_SUCCEEDED(serviceDispatchOut(&s, SwitubeIpcCommand_GetStatus, st));
    const bool track = ok && (st.flags & SwitubeStatusFlag_HasTrack);
    std::string id;
    if (track && st.queue_index < st.queue_count) {
        SwitubeIpcBrowseItem item{};
        const u32 at = st.queue_index;
        if (R_SUCCEEDED(serviceDispatchInOut(&s, SwitubeIpcCommand_GetQueueItem, at, item))) {
            std::string d(item.detail, strnlen(item.detail, sizeof(item.detail)));
            if (const auto colon = d.find(':'); colon != std::string::npos) d = d.substr(colon + 1);
            if (d.size() == 11 && d.find_first_not_of("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-") == std::string::npos)
                id = d;
        }
    }
    serviceClose(&s);
    auto text = [](const char* p, size_t n) { return jsonText(std::string(p, strnlen(p, n))); };
    return std::string("{\"type\":\"music\",\"on\":true,\"playing\":") + (ok && st.playback_state == SwitubePlaybackState_Playing ? "true" : "false")
         + ",\"title\":" + (track ? text(st.title, sizeof(st.title)) : std::string("\"\"")) + ",\"artist\":"
         + (track ? text(st.artist, sizeof(st.artist)) : std::string("\"\"")) + ",\"volume\":"
         + std::to_string(std::min<u32>(st.volume_permille, 1000) / 10) + ",\"id\":\"" + id + "\"}";
}

// Homebrew on the SD card (switch/*.nro and switch/*/*.nro), by their own names.
inline std::string homebrewJson() {
    std::vector<std::pair<std::string, std::string>> list; // name, path
    std::error_code ec;
    auto add = [&](const std::filesystem::path& p) {
        if (list.size() < 300 && p.extension() == ".nro") list.emplace_back(nroName(p.string()), p.string());
    };
    for (const auto& e : std::filesystem::directory_iterator("sdmc:/switch", ec)) {
        if (e.is_regular_file(ec)) add(e.path());
        else if (e.is_directory(ec))
            for (const auto& f : std::filesystem::directory_iterator(e.path(), ec))
                if (f.is_regular_file(ec)) add(f.path());
    }
    std::sort(list.begin(), list.end());
    std::string out = "{\"type\":\"homebrew\",\"list\":[";
    for (size_t i = 0; i < list.size(); ++i)
        out += std::string(i ? "," : "") + "{\"name\":" + jsonText(list[i].first) + ",\"path\":" + jsonText(list[i].second) + "}";
    return out + "]}";
}

inline std::atomic<int> g_power{0}; // the phone asked: 1 sleep, 2 power off, 3 restart
// The console woke from sleep. Sleep kills the listening socket without accept() ever failing
// (companion.log: no phone ever joined after a wake until the next boot), so the server is
// started again from scratch on every wake.
inline std::atomic<bool> g_woke{false};

// ---- The screen: the game's own video, as the Switch's recorder makes it (the stream SysDVR reads),
// to the phone while it watches ({"cmd":"screen"} every few seconds; "screen_off" stops it). Its own
// thread waits for each frame (the service holds the call until one comes: nothing comes on HOME);
// the companion thread sends them on as binary messages: a byte (1 a keyframe), then H.264 (Annex B).
inline constexpr size_t kFrameMax = 0x60000;
struct Frame {
    u8* data;
    size_t size;
};
inline std::mutex g_screenMu;
inline std::vector<Frame> g_frames;          // (waiting to be sent, at most a few)
inline std::atomic<bool> g_screenWanted{false}, g_screenRunning{false};
inline std::atomic<u32> g_screenError{0};
inline Thread g_screenThread;
inline bool g_screenThreadMade = false;

// Frames taken from g_frames to send: every one left is freed on the way out, sent or not.
struct FrameBatch {
    std::vector<Frame> list;
    FrameBatch() = default;
    FrameBatch(const FrameBatch&) = delete;
    FrameBatch& operator=(const FrameBatch&) = delete;
    ~FrameBatch() {
        for (Frame& f : list) nlFree(f.data);
    }
};

inline void dropFrames() {
    std::lock_guard<std::mutex> lk(g_screenMu);
    for (Frame& f : g_frames) nlFree(f.data);
    g_frames.clear();
}

// grc:d (the continuous recorder's stream) is opened and begun once for the
// daemon's life: libnx's grcdBegin "must not be called more than once, even from
// a different service session: otherwise the sysmodule will assert". The phone
// stopping and watching again only ends and starts this thread.
// (homenx: libnx has grcdInitialize/grcdBegin/grcdTransfer; there is no
// GrcdService/grcdService* API, so the first version didn't build.)
inline bool g_grcdBegun = false;
// The stream's last SPS and PPS (the recorder's own until it sends them): only the screen thread
// touches it, and one screen thread runs at a time (wantScreen waits for the last one).
inline screen::ParamSets g_paramSets;

inline void screenFunc(void*) {
    u8* buf = static_cast<u8*>(nlMalloc(kFrameMax));
    Result rc = buf ? 0 : MAKERESULT(Module_Libnx, LibnxError_OutOfMemory);
    if (R_SUCCEEDED(rc) && !g_grcdBegun) {
        rc = grcdInitialize();
        if (R_SUCCEEDED(rc)) {
            rc = grcdBegin();
            if (R_SUCCEEDED(rc)) g_grcdBegun = true;
            else grcdExit(); // (not begun: it can be tried again)
        }
    }
    if (R_FAILED(rc)) g_screenError.store(rc);
    bool waitKey = true;
    while (R_SUCCEEDED(rc) && g_screenWanted.load() && g_run.load()) {
        u32 size = 0, frames = 0;
        u64 at = 0;
        if (R_FAILED(grcdTransfer(GrcStream_Video, buf, kFrameMax, &frames, &size, &at)) || !size || size > kFrameMax) {
            svcSleepThread(50'000'000ULL);
            continue;
        }
        // A keyframe without the SPS and PPS (the recorder sends them once, at the game's start)
        // gets them, so a phone can start at any keyframe: see screen_nal.hpp.
        const screen::ParamSets::Scan scan = g_paramSets.scan(buf, size);
        const bool key = scan.key;
        if (waitKey && !key) continue;
        const size_t extra = g_paramSets.prefixSize(scan);
        u8* out = static_cast<u8*>(nlMalloc(1 + extra + size));
        if (!out) continue;
        size_t n = 0;
        out[n++] = key ? 1 : 0;
        n += g_paramSets.writePrefix(scan, out + n);
        std::memcpy(out + n, buf, size), n += size;
        std::lock_guard<std::mutex> lk(g_screenMu);
        if (g_frames.size() >= 6) { // (the network's behind: start again at the next keyframe)
            for (Frame& f : g_frames) nlFree(f.data);
            g_frames.clear();
            waitKey = true;
            if (!key) {
                nlFree(out);
                continue;
            }
        }
        waitKey = false;
        g_frames.push_back({out, n});
    }
    // (grc:d stays open and begun: see g_grcdBegun)
    nlFree(buf);
    g_screenRunning.store(false);
}

// The phone's still watching: the thread runs (made again once the last one has ended).
inline void wantScreen() {
    g_screenWanted.store(true);
    if (g_screenRunning.load()) return;
    if (g_screenThreadMade) {
        threadWaitForExit(&g_screenThread);
        threadClose(&g_screenThread);
        g_screenThreadMade = false;
    }
    static void* stack = _memalign_r(_REENT, 0x1000, 0x10000);
    g_screenRunning.store(true);
    if (stack && R_SUCCEEDED(threadCreate(&g_screenThread, screenFunc, nullptr, stack, 0x10000, 0x2C, -2))
        && R_SUCCEEDED(threadStart(&g_screenThread)))
        g_screenThreadMade = true;
    else
        g_screenRunning.store(false);
}

// One message from the phone.
inline void answer(LanServer& gw, const std::string& text) {
    const auto m = nlohmann::json::parse(text, nullptr, false);
    if (!m.is_object() || !m.contains("cmd") || !m["cmd"].is_string()) return;
    const std::string cmd = m["cmd"].get<std::string>();
    auto str = [&](const char* k) { return m.contains(k) && m[k].is_string() ? m[k].get<std::string>() : std::string(); };
    if (cmd == "ping") { // the phone's latency readout: answered at once, its "t" unchanged
        if (m.contains("t") && m["t"].is_number_integer())
            gw.sendText("{\"type\":\"pong\",\"t\":" + std::to_string(m["t"].get<long long>()) + "}");
    } else if (cmd == "games") {
        gw.sendText(gamesJson());
    } else if (cmd == "launch") {
        const std::string tid = str("tid");
        const u64 id = tid.size() == 16 ? std::strtoull(tid.c_str(), nullptr, 16) : 0;
        if (id) {
            g_launch.store(id);
            gw.sendText("{\"type\":\"toast\",\"text\":\"Starting it on your Switch\"}");
        }
    } else if (cmd == "album") { // the new ones since `after`, or (Load older) the 12 before `before`
        auto key = [&](const char* name) {
            std::string k = str(name);
            return k.size() > 16 || k.find_first_not_of("0123456789") != std::string::npos ? std::string() : k;
        };
        const std::string after = key("after"), before = key("before");
        if (!before.empty()) sendShots(gw, newShots("", 12, nullptr, before), "");
        else sendShots(gw, newShots(after, after.empty() ? 12 : 24, nullptr), after);
    } else if (cmd == "profile") {
        sendProfile(gw);
    } else if (cmd == "friends") {
        std::vector<std::string> have;
        if (m.contains("have") && m["have"].is_array())
            for (const auto& id : m["have"])
                if (id.is_string() && have.size() < kMaxFriends) have.push_back(id.get<std::string>());
        sendFriends(gw, have);
    } else if (cmd == "achievements") {
        gw.sendText(achievementsJson());
    } else if (cmd == "settings") {
        gw.sendText(settingsJson());
    } else if (cmd == "set") {
        if (setSetting(m)) gw.sendText(settingsJson());
    } else if (cmd == "order") { // Arrange: the games' ids in the new order
        if (setOrder(m)) {
            gw.sendText(gamesJson());
            gw.sendText("{\"type\":\"toast\",\"text\":\"Your order is on your Switch now\"}");
        }
    } else if (cmd == "rename") { // a game's new name ("" = its own again)
        if (setName(m)) {
            gw.sendText(gamesJson());
            gw.sendText("{\"type\":\"toast\",\"text\":\"Renamed on your Switch\"}");
        }
    } else if (cmd == "backup") {
        sendBackup(gw);
    } else if (cmd == "restore") {
        takeRestore(gw, m);
    } else if (cmd == "pad") { // the remote: the buttons held, the left stick
        auto num = [&](const char* k) { return m.contains(k) && m[k].is_number() ? m[k].get<double>() : 0.0; };
        remote::pad(static_cast<u64>(std::max(0.0, num("b"))), static_cast<float>(num("x")), static_cast<float>(num("y")),
                    static_cast<float>(num("rx")), static_cast<float>(num("ry")));
    } else if (cmd == "screen") {
        g_screenUntil = armTicksToNs(armGetSystemTick()) / 1'000'000ULL + 12000;
        wantScreen();
    } else if (cmd == "screen_off") {
        g_screenUntil = 0;
    } else if (cmd == "type") {
        remote::type(str("text"));
        gw.sendText("{\"type\":\"toast\",\"text\":\"Typed on your Switch\"}");
    } else if (cmd == "key") {
        if (m.contains("k") && m["k"].is_number_integer()) remote::key(m["k"].get<int>());
    } else if (cmd == "music") {
        gw.sendText(musicJson(str("a"), m.contains("v") && m["v"].is_number() ? m["v"].get<int>() : 0));
    } else if (cmd == "sys") {
        const int b = remote::brightness(m.contains("brightness") && m["brightness"].is_number() ? m["brightness"].get<int>() : -1);
        gw.sendText("{\"type\":\"sys\",\"brightness\":" + std::to_string(b) + "}");
    } else if (cmd == "power") {
        const int p = m.contains("p") && m["p"].is_number_integer() ? m["p"].get<int>() : 0;
        if (p >= 1 && p <= 3) {
            g_power.store(p);
            gw.sendText(std::string("{\"type\":\"toast\",\"text\":\"") + (p == 1 ? "Going to sleep" : p == 2 ? "Turning off" : "Restarting") + "\"}");
        }
    } else if (cmd == "find") {
        gw.sendText("{\"type\":\"toast\",\"text\":\"Buzzing its controllers\"}");
        remote::rumble();
    } else if (cmd == "homebrew") {
        gw.sendText(homebrewJson());
    } else if (cmd == "nro") { // open homebrew: the menu finds it in its list (companion_nro.txt) and opens it
        const std::string path = str("path");
        if (path.rfind("sdmc:/switch/", 0) == 0 && path.size() > 4 && path.size() < 400 && path.find("..") == std::string::npos
            && path.compare(path.size() - 4, 4, ".nro") == 0) {
            std::ofstream("sdmc:/config/CardsNX/companion_nro.txt", std::ios::trunc) << path;
            g_launch.store(1);
            gw.sendText("{\"type\":\"toast\",\"text\":\"Opening it on your Switch\"}");
        }
    }
}

inline void threadFunc(void*) {
    // Every buffer the server holds goes to newlib's heap (the global one is HOME's 2 MB: see
    // presence.hpp's nlMalloc). Set before the server exists, so none is held yet.
    switchu::daemon::lan::setByteHeap(nlMalloc, nlFree);
    LanServer gw;
    switchu::daemon::lan::ServerConfig scfg;
    scfg.port = kPort;
    scfg.root = kPageDir;
    scfg.maxPhones = kMaxPhones;
    scfg.icon = [](uint64_t tid) { return switchu::control_cache::readIcon(tid); };
    scfg.nowMs = msNow;
    scfg.log = [](const char* line) { clog("%s", line); };
    scfg.fsRoot = "sdmc:"; // the Files tab: the SD, read-only (/fs/list, /fs/file: lan_fs.hpp)
    Cfg cfg;
    bool pmUp = false, albumKnown = false, hadPhones = false, slept = false;
    u64 cfgAt = 0, startAt = 0, stateAt = 0, sentAt = 0, lastTick = 0, playedMs = 0, albumAt = 0, albumCount = 0;
    u64 seenTid = 0, hbAt = 0;
    AccountUid loggedUser{}; // (the last account written to companion.log)
    long long sinceMs = 0;
    int day = 0;
    std::string name, hbPath, albumNewest, serverKey;
    std::vector<std::string> msgs;
    NoticeTail notices;
    u64 noticesAt = 0;
    auto now = msNow;
    g_inbox.clear();
    g_joined.clear();
    g_phoneIds.clear();
    g_lastState.clear();
    clog("started");
    while (g_run.load()) {
        // The USB cable link relays to this server: it runs only while the server listens.
        usblink::setServing(cfg.enabled && gw.listening());
        try {
            if (g_asleep.load()) {
                // The server closed for the sleep: the phones' connections and the state sent to
                // them can wake the console from its sleep with Wi-Fi on (warm, the battery going
                // down). The phone sees it offline until the wake; then it listens again at once.
                if (gw.listening()) {
                    clog("the console sleeps: server closed");
                    gw.stop();
                }
                g_inbox.clear();
                g_joined.clear();
                g_phoneIds.clear();
                slept = true;
                svcSleepThread(1'000'000'000ULL);
                continue;
            }
            const u64 t = now();
            if (slept) { // woken: the Wi-Fi needs a moment (start() retries every 5 s anyway)
                slept = false;
                startAt = t + 1000;
            }
            if (t >= cfgAt) {
                cfg = readCfg();
                // Turned off (or not serving yet): look again each second, so turning it on in
                // CardsNX takes effect at once. While serving, every 10 s is enough.
                cfgAt = t + (cfg.enabled && gw.listening() ? 10000 : 1000);
            }
            if (g_woke.exchange(false) && gw.listening()) {
                clog("console woke: restarting the server");
                gw.stop();
                g_inbox.clear();
                g_joined.clear();
                g_phoneIds.clear();
                startAt = t + 1000; // (the Wi-Fi needs a moment after wake; start() retries every 5 s anyway)
            }
            if (!cfg.enabled) {
                if (gw.listening()) gw.stop();
                g_inbox.clear();
                g_joined.clear();
                g_phoneIds.clear();
                svcSleepThread(1'000'000'000ULL);
                continue;
            }
            if (!pmUp) pmUp = R_SUCCEEDED(pmdmntInitialize()) && R_SUCCEEDED(pminfoInitialize());
            if (!ensureNet()) {
                static bool said = false;
                if (!said) clog("no network sockets yet (socketInitialize failed)");
                said = true;
                svcSleepThread(5'000'000'000ULL);
                continue;
            }
            if (!gw.listening()) {
                if (t < startAt) {
                    svcSleepThread(500'000'000ULL);
                    continue;
                }
                scfg.key = cfg.key;
                if (!gw.start(scfg)) {
                    clog("server start failed (errno %d)", errno);
                    startAt = t + 5000;
                    continue;
                }
                {
                    const long host = gethostid(); // (libnx: the console's IPv4, network byte order)
                    const auto a = static_cast<unsigned long>(host);
                    clog("server listening on %lu.%lu.%lu.%lu:%u", a & 0xFF, (a >> 8) & 0xFF, (a >> 16) & 0xFF,
                         (a >> 24) & 0xFF, static_cast<unsigned>(gw.port()));
                }
                serverKey = cfg.key;
            } else if (cfg.key != serverKey) {
                clog("pairing key changed");
                gw.setKey(cfg.key);
                serverKey = cfg.key;
            }
            // The phones: who came in (each gets a hello with the last state), what they asked.
            gw.pump(g_inbox, g_joined);
            usblink::service(gw);
            if (!gw.listening()) { // (it stopped itself: the network under it broke) start again in 5 s
                startAt = t + 5000;
                continue;
            }
            greetJoined(gw);
            msgs.clear();
            msgs.swap(g_inbox);
            const bool phones = gw.phones() > 0;
            if (phones && !hadPhones) stateAt = t; // (the first phone: a fresh state now, not in 10 s)
            hadPhones = phones;
            // Played today: counted here while software runs (since the Switch started).
            const u64 tid = pmUp ? runningGame() : 0;
            if (lastTick && tid) playedMs += std::min<u64>(t - lastTick, 5000);
            lastTick = t;
            if (const int d = today(); d && d != day) {
                day = d;
                playedMs = 0;
            }
            if (tid != seenTid) {
                seenTid = tid;
                sinceMs = static_cast<long long>(std::time(nullptr)) * 1000;
                name = tid ? gameName(tid) : std::string();
                hbPath.clear();
                hbAt = 0;
            }
            if (tid && t >= hbAt) { // homebrew: the .nro by its own name
                hbAt = t + 3000;
                std::string nro = homebrewNow(sinceMs / 1000);
                if (isForwarder(tid)) nro.clear();
                if (nro != hbPath) {
                    hbPath = nro;
                    const std::string own = nro.empty() ? std::string() : nroName(nro);
                    name = own.size() >= 2 ? own : gameName(tid);
                }
            }
            if (t >= stateAt) {
                // With no phone the state is only kept for the next one's hello (and it's sent
                // again as soon as it changes): every 10 s is enough then.
                stateAt = t + (phones ? 2000 : 10000);
                u32 battery = 0;
                PsmChargerType charger = PsmChargerType_Unconnected;
                psmGetBatteryChargePercentage(&battery);
                psmGetChargerType(&charger);
                int whoFrom = 0;
                const AccountUid who = user(&whoFrom); // (the phone asks for the profile again when it changes)
                if (who.uid[0] != loggedUser.uid[0] || who.uid[1] != loggedUser.uid[1]) {
                    loggedUser = who;
                    clog("user %s (%s)", uidHex(who).c_str(), userSource(whoFrom));
                }
                std::string playing = "null";
                if (tid)
                    playing = "{\"name\":" + jsonText(name.empty() ? std::string("a game") : name)
                            + (hbPath.empty() ? ",\"tid\":\"" + hex16(tid & ~0xFFFULL) + "\"" : std::string())
                            + ",\"since\":" + std::to_string(sinceMs) + "}";
                const std::string state = "{\"type\":\"state\",\"playing\":" + playing + ",\"battery\":" + std::to_string(battery)
                                        + ",\"charging\":" + (charger != PsmChargerType_Unconnected ? "true" : "false")
                                        + ",\"todayMinutes\":" + std::to_string(playedMs / 60000)
                                        + (accountUidIsValid(&who) ? ",\"user\":\"" + uidHex(who) + "\"" : std::string()) + "}";
                // Sent when it changes, and every 25 s anyway. With no phone it's only kept (for
                // the next one's hello).
                if (!phones) {
                    g_lastState = state;
                } else if (state != g_lastState || t - sentAt > 25000) {
                    gw.sendText(state);
                    g_lastState = state;
                    sentAt = t;
                }
            }
            // A new screenshot goes to the phones straight away (one they miss, they ask for later).
            // With no phone, nothing: the count starts again when one comes.
            if (!phones) {
                albumKnown = false;
            } else if (t >= albumAt) {
                albumAt = t + 5000;
                u64 count = 0;
                newShots("", 0, &count);
                if (!albumKnown) {
                    const auto last = newShots("", 1, nullptr);
                    albumNewest = last.empty() ? std::string() : last.back().key;
                    albumKnown = true;
                } else if (count > albumCount) {
                    albumNewest = sendShots(gw, newShots(albumNewest, 6, nullptr), albumNewest);
                }
                albumCount = count;
            }
            for (const std::string& m : msgs) {
                clog("phone asked: %.60s", m.c_str());
                answer(gw, m);
            }
            remote::idle();
            { // alerts (achievements, downloads) to the phones
                std::vector<std::string> alerts;
                {
                    std::lock_guard lock(achievements_watch::g_alertMu);
                    alerts.swap(achievements_watch::g_alerts);
                }
                for (const std::string& a : alerts) gw.sendText("{\"type\":\"alert\",\"text\":" + jsonText(a) + "}");
            }
            if (!phones) { // (measured again when one comes: what was logged before isn't news)
                notices.at = -1;
                g_restore.clear();
            } else if (t >= noticesAt) {
                noticesAt = t + 3000;
                sendNotices(gw, notices);
            }
            if (g_screenWanted.load() && now() > g_screenUntil) g_screenWanted.store(false); // (the phone stopped asking)
            if (const u32 rc = g_screenError.exchange(0)) {
                char text[96];
                std::snprintf(text, sizeof(text), "{\"type\":\"toast\",\"text\":\"The screen couldn't start (0x%X)\"}", rc);
                gw.sendText(text);
            }
            FrameBatch out;
            {
                std::lock_guard<std::mutex> lk(g_screenMu);
                out.list.swap(g_frames);
            }
            for (Frame& f : out.list) {
                if (gw.phones()) gw.sendBinary(f.data, f.size); // (it copies; a phone still taking the last one skips it)
                nlFree(f.data);
                f.data = nullptr; // (sent: not freed again by FrameBatch)
            }
            if (gw.streaming()) { // a file download goes out a few pieces per pump: pump it often meanwhile
                for (int i = 0; i < 20 && gw.streaming() && g_run.load(); i++) {
                    svcSleepThread(1'000'000ULL);
                    gw.pump(g_inbox, g_joined); // (what the phones send waits for the next round)
                    usblink::service(gw);
                }
                continue;
            }
            if (g_screenWanted.load()) svcSleepThread(8'000'000ULL);
            // Nobody connected (no phone, no request, no cable channel): wait on the listener
            // instead of the 50 ms step. That step ran this loop (and its pm calls) 20 times a
            // second for as long as HOME was up with the companion on; a phone that connects
            // still wakes it at once. What else this loop watches can wait half a second then.
            else if (!gw.waitIdle(kIdleWaitMs)) svcSleepThread(50'000'000ULL);
        } catch (const std::exception& e) {
            clog("error, restarting in 5 s: %s", e.what());
            gw.stop();
            g_inbox.clear();
            g_joined.clear();
            g_phoneIds.clear();
            startAt = now() + 5000;
            svcSleepThread(1'000'000'000ULL);
        } catch (...) {
            clog("error, restarting in 5 s (unknown exception)");
            gw.stop();
            g_inbox.clear();
            g_joined.clear();
            g_phoneIds.clear();
            startAt = now() + 5000;
            svcSleepThread(1'000'000'000ULL);
        }
    }
    gw.stop();
    g_inbox.clear();
    g_joined.clear();
    g_phoneIds.clear();
    if (pmUp) {
        pminfoExit();
        pmdmntExit();
    }
}

} // namespace detail

inline u64 takeLaunch() { return detail::g_launch.exchange(0); }
// main.cpp: a game was started for [uid] (its profile is the phone's "Me" until another one is).
inline void noteLaunchUser(AccountUid uid) {
    if (!accountUidIsValid(&uid)) return;
    std::lock_guard<std::mutex> lk(detail::g_userMu);
    detail::g_launchUser = uid;
}
inline bool takeSettingsNews() { return detail::g_settingsNew.exchange(false); }
inline int takePower() { return detail::g_power.exchange(0); }
// main.cpp's wake handler: the server is restarted (sleep leaves its socket dead).
inline void onWake() { detail::g_woke.store(true); }
inline bool takeMusicWanted() { return detail::g_musicWanted.exchange(false); }

inline void start() {
    if (detail::g_started) return;
    detail::g_run.store(true);
    static void* stack = _memalign_r(_REENT, 0x1000, 0x40000); // (newlib's heap, as the Discord status's)
    if (!stack) {
        detail::clog("can't start: no memory for the thread's stack");
        return;
    }
    const Result rc = threadCreate(&detail::g_thread, detail::threadFunc, nullptr, stack, 0x40000, 0x3F, -2);
    if (R_FAILED(rc)) {
        detail::clog("can't start: no thread (0x%x)", rc);
        return;
    }
    if (const Result src = threadStart(&detail::g_thread); R_FAILED(src)) {
        detail::clog("can't start: thread didn't start (0x%x)", src);
        threadClose(&detail::g_thread);
        return;
    }
    detail::g_started = true;
    usblink::start([](const char* line) { detail::clog("%s", line); });
}

// The console goes to sleep (true) or has woken (false).
inline void setAsleep(bool asleep) { detail::g_asleep.store(asleep); }

inline void stop() {
    if (!detail::g_started) return;
    detail::g_screenWanted.store(false); // (its thread may wait in the recorder: not waited for)
    detail::g_run.store(false);
    usblink::setServing(false);
    usblink::stop();
    threadWaitForExit(&detail::g_thread);
    threadClose(&detail::g_thread);
    detail::g_started = false;
}

} // namespace switchu::daemon::companion
