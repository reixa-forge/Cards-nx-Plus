// Switch Frame Tap's remount request (sdmc:/config/switch-frame-tap/
// need_capture_remount): one remount per appearance of the file, none while it
// stays on the card, another only after it went away and came back.
#include <switchu/remount_edge.hpp>

#include <cassert>

int main() {
    using switchu::RemountEdge;

    {   // the usual boot: absent, the sysmodule makes it, deletes it once binders came
        RemountEdge e;
        assert(!e.observe(false));
        assert(e.observe(true));    // appeared: remount
        assert(!e.observe(true));   // still there (30 s at most): nothing more
        assert(!e.observe(true));
        assert(!e.observe(false));  // deleted
        assert(!e.observe(false));
        assert(e.observe(true));    // a new request: one more remount
        assert(!e.observe(true));
    }
    {   // on the card already when HOME starts: a leftover, not an appearance
        RemountEdge e;
        assert(!e.observe(true));
        assert(!e.observe(true));
        assert(!e.observe(false));  // the sysmodule deleted it at vi-up
        assert(e.observe(true));    // and asked again: remount
        assert(!e.observe(true));
    }
    {   // a file left for ever never remounts (and never loops)
        RemountEdge e;
        int remounts = 0;
        for (int i = 0; i < 1000; ++i) remounts += e.observe(true) ? 1 : 0;
        assert(remounts == 0);
    }
    {   // flickering file: one remount per absent -> present edge
        RemountEdge e;
        const bool polls[] = {false, true, false, true, true, false, false, true};
        int remounts = 0;
        for (bool p : polls) remounts += e.observe(p) ? 1 : 0;
        assert(remounts == 3);
    }
    return 0;
}
