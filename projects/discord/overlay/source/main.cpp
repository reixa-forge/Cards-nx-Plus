// HomeNX Discord: your Discord chats over a game (Tesla / Ultrahand overlay). The daemon does the
// talking to Discord (projects/daemon/src/discord_overlay.hpp, presence.hpp) with HOME's Discord
// sign-in; this only writes a request file and reads the answer (chat_model.hpp), so it needs no
// network or TLS of its own.
#define TESLA_INIT_IMPL
#include <tesla.hpp>

#include "chat_model.hpp"

#include <sys/stat.h>

#include <algorithm>
#include <cstdio>
#include <functional>
#include <memory>
#include <string>
#include <vector>

namespace {

using namespace hnxdiscord;

constexpr const char* kDir = "sdmc:/config/CardsNX/discord_overlay";
constexpr const char* kRequest = "sdmc:/config/CardsNX/discord_overlay/request.txt";
constexpr const char* kRequestPart = "sdmc:/config/CardsNX/discord_overlay/request.txt.part";
constexpr const char* kAnswer = "sdmc:/config/CardsNX/discord_overlay/answer.txt";

const tsl::Color kWhite(0xF, 0xF, 0xF, 0xF), kQuiet(0xB, 0xB, 0xC, 0xF), kBlurple(0x5, 0x6, 0xF, 0xF);
const tsl::Color kMineBubble(0x3, 0x4, 0xA, 0xF), kTheirBubble(0x2, 0x2, 0x3, 0xF), kError(0xF, 0x8, 0x6, 0xF);

unsigned g_nextId = 0;
bool g_sent = false; // a message went: the chat reads its messages again at once

// One request at a time: sent, then its answer looked for four times a second.
class Asking {
    unsigned id = 0;
    u64 sentAt = 0, lookedAt = 0;

  public:
    bool waiting() const { return id != 0; }
    void cancel() { id = 0; } // (another screen asks now: one request file, one answer)
    bool send(const std::string& op, const std::string& channel = {}, const std::string& text = {}) {
        if (!g_nextId) g_nextId = static_cast<unsigned>(armGetSystemTick() % 100000) + 1; // (not an old answer's id)
        const unsigned mine = g_nextId++;
        mkdir("sdmc:/config", 0777);
        mkdir("sdmc:/config/CardsNX", 0777);
        mkdir(kDir, 0777);
        FILE* f = std::fopen(kRequestPart, "wb");
        if (!f) return false;
        const std::string body = request(mine, op, channel, text);
        const bool wrote = std::fwrite(body.data(), 1, body.size(), f) == body.size();
        std::fclose(f);
        std::remove(kRequest);
        if (!wrote || std::rename(kRequestPart, kRequest) != 0) return false;
        id = mine;
        sentAt = lookedAt = armGetSystemTick();
        return true;
    }
    // The answer, once it's in (false meanwhile). After 25 s: an error of its own.
    bool take(Answer& out) {
        if (!id) return false;
        const u64 now = armGetSystemTick();
        if (armTicksToNs(now - lookedAt) < 250'000'000ULL) return false;
        lookedAt = now;
        std::string text;
        if (FILE* f = std::fopen(kAnswer, "rb")) {
            char buf[2048];
            size_t n;
            while ((n = std::fread(buf, 1, sizeof buf, f)) > 0 && text.size() < 128 * 1024) text.append(buf, n);
            std::fclose(f);
        }
        Answer a;
        if (parseAnswer(text, a) && a.id == std::to_string(id)) {
            id = 0;
            out = std::move(a);
            return true;
        }
        if (armTicksToNs(now - sentAt) > 25'000'000'000ULL) {
            id = 0;
            out = Answer{};
            out.error = "No answer. Is HomeNX running, with Discord signed in on HOME?";
            return true;
        }
        return false;
    }
};

// Text that fits a width, by Tesla's own measure (a draw in no colour).
int textWidth(tsl::gfx::Renderer* r, const std::string& s, int size) {
    return static_cast<int>(r->drawString(s.c_str(), false, 0, 0, size, tsl::style::color::ColorTransparent).first);
}

class ChatGui;

// The keyboard: letters, numbers and a few marks; Shift for capitals.
const char* const kKeys[] = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "0",
                             "q", "w", "e", "r", "t", "y", "u", "i", "o", "p",
                             "a", "s", "d", "f", "g", "h", "j", "k", "l", "'",
                             "z", "x", "c", "v", "b", "n", "m", ",", ".", "?",
                             "Shift", "!", "@", "-", ":", ")", "Space", "Del", "Del", "Send"};
constexpr int kKeyCols = 10, kKeyCount = 50;

class Keyboard : public tsl::elm::Element {
  public:
    std::string text;
    int selected = 11;
    bool shift = true; // (the first letter)
    std::function<void(const std::string&)> onSend;

    void press() {
        const std::string key = kKeys[selected];
        if (key == "Send") {
            if (!text.empty() && onSend) onSend(text);
        } else if (key == "Del") {
            erase();
        } else if (key == "Shift") {
            shift = !shift;
        } else if (text.size() < 500) {
            std::string k = key == "Space" ? " " : key;
            if (shift && k.size() == 1 && k[0] >= 'a' && k[0] <= 'z') {
                k[0] = static_cast<char>(k[0] - 'a' + 'A');
                shift = false;
            }
            text += k;
        }
    }
    void erase() {
        while (!text.empty() && (static_cast<unsigned char>(text.back()) & 0xC0) == 0x80) text.pop_back();
        if (!text.empty()) text.pop_back();
    }
    bool input(u64 keys) {
        if (keys & HidNpadButton_Plus) {
            if (!text.empty() && onSend) onSend(text);
        } else if (keys & HidNpadButton_X) erase();
        else if (keys & HidNpadButton_Y) text += " ";
        else if (keys & HidNpadButton_L) shift = !shift;
        else if (keys & HidNpadButton_A) press();
        else if (keys & HidNpadButton_AnyRight) selected = selected / kKeyCols * kKeyCols + (selected + 1) % kKeyCols;
        else if (keys & HidNpadButton_AnyLeft) selected = selected / kKeyCols * kKeyCols + (selected + kKeyCols - 1) % kKeyCols;
        else if (keys & HidNpadButton_AnyDown) selected = (selected + kKeyCols) % kKeyCount;
        else if (keys & HidNpadButton_AnyUp) selected = (selected + kKeyCount - kKeyCols) % kKeyCount;
        else return false;
        return true;
    }
    void layout(u16, u16, u16, u16) override {}
    void draw(tsl::gfx::Renderer* r) override {
        const int x = getX() + 10, y = getY(), w = getWidth() - 20, cell = w / kKeyCols;
        // What's written: its last lines, wrapped.
        const auto lines = wrap(text.empty() ? std::string(" ") : text + "_", w, [r](const std::string& s) { return textWidth(r, s, 20); });
        const size_t first = lines.size() > 4 ? lines.size() - 4 : 0;
        for (size_t i = first; i < lines.size(); ++i)
            r->drawString(lines[i].c_str(), false, x, y + 30 + static_cast<int>(i - first) * 26, 20, text.empty() ? kQuiet : kWhite);
        if (text.empty()) r->drawString("Your message", false, x, y + 30, 20, kQuiet);
        r->drawRect(x, y + 136, w, 2, kBlurple);
        for (int i = 0; i < kKeyCount; ++i) {
            const int left = x + i % kKeyCols * cell, top = y + 150 + i / kKeyCols * 50;
            const bool on = i == selected || (kKeys[i] == std::string("Del") && kKeys[selected] == std::string("Del"));
            const bool lit = kKeys[i] == std::string("Shift") && shift;
            r->drawRect(left, top, cell - 3, 46, on ? kBlurple : lit ? tsl::Color(0x4, 0x4, 0x7, 0xF) : tsl::Color(0x3, 0x3, 0x3, 0xF));
            std::string label = kKeys[i];
            if (shift && label.size() == 1 && label[0] >= 'a' && label[0] <= 'z') label[0] = static_cast<char>(label[0] - 'a' + 'A');
            const bool wide = label.size() > 1;
            r->drawString(label.c_str(), false, left + (wide ? 3 : 12), top + 30, wide ? 12 : 21, kWhite, cell - 6);
        }
        r->drawString(" Space    Delete   L Shift   + Send", false, x, y + 420, 16, kQuiet, w);
    }
    bool onTouch(tsl::elm::TouchEvent event, s32 tx, s32 ty, s32, s32, s32, s32) override {
        if (event != tsl::elm::TouchEvent::Release) return false;
        const int cell = (getWidth() - 20) / kKeyCols, col = tx - getX() - 10, row = ty - getY() - 150;
        if (col < 0 || col >= cell * kKeyCols || row < 0 || row >= 250) return false;
        selected = row / 50 * kKeyCols + col / cell;
        press();
        return true;
    }
};

// Writing a message; Send gives it to the daemon and goes back to the chat.
class ComposeGui : public tsl::Gui {
    std::string channel, name, status;
    Keyboard* keyboard{};
    Asking asking;

  public:
    ComposeGui(std::string id, std::string who) : channel(std::move(id)), name(std::move(who)) {}
    tsl::elm::Element* createUI() override {
        auto* frame = new tsl::elm::HeaderOverlayFrame(97);
        frame->setHeader(new tsl::elm::CustomDrawer([this](tsl::gfx::Renderer* r, s32 x, s32 y, s32 w, s32) {
            r->drawString(("To " + name).c_str(), false, x + 20, y + 50, 26, kWhite, w - 40);
            r->drawString(status.c_str(), false, x + 20, y + 80, 16, status.rfind("Couldn't", 0) == 0 ? kError : kQuiet, w - 40);
        }));
        keyboard = new Keyboard();
        keyboard->onSend = [this](const std::string& text) {
            if (asking.waiting()) return;
            status = asking.send("send", channel, text) ? "Sending..." : "Couldn't write to the SD card.";
        };
        frame->setContent(keyboard);
        return frame;
    }
    bool handleInput(u64 keys, u64, const HidTouchState&, HidAnalogStickState, HidAnalogStickState) override {
        if (asking.waiting()) return !(keys & HidNpadButton_B) ? keys != 0 : false;
        return keyboard->input(keys);
    }
    void update() override {
        Answer a;
        if (!asking.take(a)) return;
        if (a.ok) {
            g_sent = true;
            tsl::goBack(); // (the chat asks again for its messages)
            return;
        }
        status = "Couldn't send: " + (a.error.empty() ? std::string("try again.") : a.error);
    }
};

// Quick answers: one press sends.
class QuickGui : public tsl::Gui {
    std::string channel, name, status;
    Asking asking;

  public:
    QuickGui(std::string id, std::string who) : channel(std::move(id)), name(std::move(who)) {}
    tsl::elm::Element* createUI() override {
        auto* frame = new tsl::elm::HeaderOverlayFrame(97);
        frame->setHeader(new tsl::elm::CustomDrawer([this](tsl::gfx::Renderer* r, s32 x, s32 y, s32 w, s32) {
            r->drawString(("Quick reply to " + name).c_str(), false, x + 20, y + 50, 24, kWhite, w - 40);
            r->drawString(status.c_str(), false, x + 20, y + 80, 16, kQuiet, w - 40);
        }));
        auto* list = new tsl::elm::List();
        for (const char* q : {"On my way!", "Playing a game, I'll answer soon", "Yes", "No", "Give me 5 minutes", "GG!", "brb"}) {
            auto* row = new tsl::elm::ListItem(q);
            row->setClickListener([this, text = std::string(q)](u64 keys) {
                if (!(keys & HidNpadButton_A) || asking.waiting()) return false;
                status = asking.send("send", channel, text) ? "Sending..." : "Couldn't write to the SD card.";
                return true;
            });
            list->addItem(row);
        }
        frame->setContent(list);
        return frame;
    }
    void update() override {
        Answer a;
        if (!asking.take(a)) return;
        if (a.ok) {
            g_sent = true;
            tsl::goBack();
        } else {
            status = "Couldn't send: " + a.error;
        }
    }
};

// One chat: its last messages (yours on the right), new ones every 5 s while it's open.
class ChatGui : public tsl::Gui {
    std::string channel, name, status = "Loading...";
    std::vector<Line> lines;
    // Each message wrapped and measured once (not every frame): its rows and its widest.
    struct Bubble {
        std::vector<std::string> rows;
        int widest = 0;
    };
    std::vector<Bubble> bubbles; // (as `lines`; empty: not laid out yet)
    Asking asking;
    u64 readAt = 0;
    int scroll = 0; // lines up from the newest

    void readNow() {
        if (asking.waiting()) return;
        if (!asking.send("read", channel)) status = "Couldn't write to the SD card.";
        readAt = armGetSystemTick();
    }

  public:
    ChatGui(std::string id, std::string who) : channel(std::move(id)), name(std::move(who)) {}
    tsl::elm::Element* createUI() override {
        auto* frame = new tsl::elm::HeaderOverlayFrame(97);
        frame->setHeader(new tsl::elm::CustomDrawer([this](tsl::gfx::Renderer* r, s32 x, s32 y, s32 w, s32) {
            r->drawString(name.c_str(), false, x + 20, y + 50, 28, kWhite, w - 40);
            r->drawString(status.c_str(), false, x + 20, y + 80, 16, kQuiet, w - 40);
        }));
        frame->setContent(new tsl::elm::CustomDrawer([this](tsl::gfx::Renderer* r, s32 x, s32 y, s32 w, s32 h) { drawLines(r, x, y, w, h); }));
        readNow();
        return frame;
    }
    void drawLines(tsl::gfx::Renderer* r, s32 x, s32 y, s32 w, s32 h) {
        // Bubbles from the bottom up: the newest at the bottom, scrolled with up / down.
        const int pad = 12, bubbleW = w - 90, lineH = 24, bottom = y + h - 44;
        if (bubbles.size() != lines.size()) {
            bubbles.clear();
            for (const Line& l : lines) {
                Bubble b;
                b.rows = wrap(l.text, bubbleW - 2 * pad, [r](const std::string& s) { return textWidth(r, s, 18); });
                b.widest = l.mine ? 0 : textWidth(r, l.who, 15);
                for (const auto& row : b.rows) b.widest = std::max(b.widest, textWidth(r, row, 18));
                bubbles.push_back(std::move(b));
            }
        }
        int at = bottom + scroll * lineH;
        for (size_t k = lines.size(); k-- > 0 && at > y;) {
            const Line* it = &lines[k];
            const auto& rows = bubbles[k].rows;
            const int bh = static_cast<int>(rows.size()) * lineH + (it->mine ? 12 : 34);
            const int top = at - bh;
            if (top < y + h) {
                const int bw = std::min(bubbleW, bubbles[k].widest + 2 * pad);
                const int bx = it->mine ? x + w - 16 - bw : x + 16;
                if (top >= y) {
                    r->drawRect(bx, top, bw, bh - 6, it->mine ? kMineBubble : kTheirBubble);
                    int ty = top + 22;
                    if (!it->mine) {
                        r->drawString(it->who.c_str(), false, bx + pad, ty, 15, kBlurple, bw - 2 * pad);
                        ty += 22;
                    }
                    for (const auto& row : rows) {
                        r->drawString(row.c_str(), false, bx + pad, ty, 18, kWhite);
                        ty += lineH;
                    }
                }
            }
            at = top;
        }
        if (lines.empty() && !asking.waiting()) r->drawString("No messages here yet.", false, x + 20, y + 40, 18, kQuiet);
        r->drawString(" Write    Quick reply    Refresh", false, x + 20, y + h - 14, 16, kQuiet, w - 40);
    }
    bool handleInput(u64 keys, u64, const HidTouchState&, HidAnalogStickState, HidAnalogStickState) override {
        if (keys & HidNpadButton_A) {
            asking.cancel();
            tsl::changeTo<ComposeGui>(channel, name);
            return true;
        }
        if (keys & HidNpadButton_Y) {
            asking.cancel();
            tsl::changeTo<QuickGui>(channel, name);
            return true;
        }
        if (keys & HidNpadButton_X) {
            status = "Loading...";
            readNow();
            return true;
        }
        if (keys & HidNpadButton_AnyUp) {
            scroll = std::min(scroll + 3, 200);
            return true;
        }
        if (keys & HidNpadButton_AnyDown) {
            scroll = std::max(0, scroll - 3);
            return true;
        }
        return false;
    }
    void update() override {
        Answer a;
        if (asking.take(a)) {
            if (a.ok) {
                lines = std::move(a.lines);
                bubbles.clear(); // (laid out again when drawn)
                status = "Up to date";
            } else {
                status = a.error;
            }
        }
        if (!asking.waiting() && (g_sent || armTicksToNs(armGetSystemTick() - readAt) > 5'000'000'000ULL)) {
            g_sent = false;
            readNow();
        }
    }
};

// Your chats (HOME's Discord DMs, newest first).
class ChatsGui : public tsl::Gui {
    std::string status = "Loading your chats...";
    tsl::elm::List* list{};
    Asking asking;

  public:
    tsl::elm::Element* createUI() override {
        auto* frame = new tsl::elm::HeaderOverlayFrame(97);
        frame->setHeader(new tsl::elm::CustomDrawer([this](tsl::gfx::Renderer* r, s32 x, s32 y, s32 w, s32) {
            r->drawString("Discord", false, x + 20, y + 50, 30, kWhite, w - 40);
            r->drawString(status.c_str(), false, x + 20, y + 80, 16, kQuiet, w - 40);
        }));
        list = new tsl::elm::List();
        frame->setContent(list);
        if (!asking.send("list")) status = "Couldn't write to the SD card.";
        return frame;
    }
    void update() override {
        Answer a;
        if (!asking.take(a)) return;
        if (!a.ok) {
            status = a.error;
            return;
        }
        status = a.chats.empty() ? "No chats yet." : "Choose a chat";
        for (const Chat& c : a.chats) {
            auto* row = new tsl::elm::ListItem(c.name);
            row->setClickListener([id = c.id, name = c.name](u64 keys) {
                if (!(keys & HidNpadButton_A)) return false;
                tsl::changeTo<ChatGui>(id, name);
                return true;
            });
            list->addItem(row);
        }
    }
};

class Overlay : public tsl::Overlay {
    void initServices() override { fsdevMountSdmc(); }
    void exitServices() override { fsdevUnmountAll(); }
    std::unique_ptr<tsl::Gui> loadInitialGui() override { return initially<ChatsGui>(); }
};

} // namespace

int main(int argc, char** argv) { return tsl::loop<Overlay>(argc, argv); }
