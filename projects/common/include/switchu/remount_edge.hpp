#pragma once

namespace switchu {

// Switch Frame Tap's remount request is a file the sysmodule makes and only the
// sysmodule deletes (once real binder geometry came, or after 30 s). HOME polls
// it every ~500 ms; a file that stays on the card must not remount HOME over
// and over (each remount drops the picture for a few frames), so it counts only
// when it appears: once per absent -> present change. A file already there at
// the first poll does not count: it is a leftover (the sysmodule deletes it when
// its vi mitm comes up and asks again 1.5 s later, which is a real appearance),
// and if the sysmodule is already up, a HOME that just started opened its
// display through the mitm anyway - remounting before the mitm exists would
// miss it again and only drop the picture.
class RemountEdge {
public:
    // One poll: true when this is the request's appearance (remount now).
    constexpr bool observe(bool present) {
        if (!present) {
            m_armed = true;
            return false;
        }
        if (!m_armed) return false;
        m_armed = false;
        return true;
    }

private:
    bool m_armed = false;
};

} // namespace switchu
