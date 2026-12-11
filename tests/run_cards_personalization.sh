#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."

json_include=""
for candidate in /usr/include "${DEVKITPRO:-/opt/devkitpro}/portlibs/switch/include" \
    "$HOME"/.xmake/packages/n/nlohmann_json/*/*/include; do
    if [[ -f "$candidate/nlohmann/json.hpp" ]]; then json_include="$candidate"; break; fi
done
if [[ -z "$json_include" ]]; then
    echo 'nlohmann/json.hpp is required (install the project dependencies with xmake).' >&2
    exit 1
fi
test_dir="$(mktemp -d /tmp/homenx-cards-tests.XXXXXX)"
trap 'rm -rf -- "$test_dir"' EXIT
sanitizer_flags=(-fsanitize=address,undefined -fno-pie -no-pie -g)
c++ -std=gnu++20 -Iprojects/cards/src -Iprojects/common/include -I"$json_include" \
    "${sanitizer_flags[@]}" tests/cards_personalization_test.cpp -o "$test_dir/test"
ASAN_OPTIONS=detect_leaks=0 timeout --kill-after=5s 20s "$test_dir/test"
echo 'Cards personalization tests passed.'
c++ -std=gnu++20 -Iprojects/cards/src -Iprojects/common/include -I"$json_include" \
    "${sanitizer_flags[@]}" tests/move_targets_test.cpp -o "$test_dir/move-test"
ASAN_OPTIONS=detect_leaks=0 timeout --kill-after=5s 20s "$test_dir/move-test"
echo 'Move destination tests passed.'
c++ -std=gnu++20 -Iprojects/cards/src \
    "${sanitizer_flags[@]}" tests/plus_menu_test.cpp -o "$test_dir/plus-menu-test"
ASAN_OPTIONS=detect_leaks=0 timeout --kill-after=5s 20s "$test_dir/plus-menu-test"
echo 'Plus menu model tests passed.'
c++ -std=gnu++20 -Iprojects/cards/src \
    -Iprojects/common/include -I"$json_include" "${sanitizer_flags[@]}" tests/home_layout_test.cpp -o "$test_dir/home-layout-test"
ASAN_OPTIONS=detect_leaks=0 timeout --kill-after=5s 20s "$test_dir/home-layout-test"
echo 'Home layout tests passed.'
c++ -std=gnu++20 -Iprojects/cards/src -I"$json_include" "${sanitizer_flags[@]}" tests/theme_packs_test.cpp -o "$test_dir/theme-packs-test"
ASAN_OPTIONS=detect_leaks=0 timeout --kill-after=5s 20s "$test_dir/theme-packs-test"
echo 'Theme pack tests passed.'
c++ -std=gnu++20 -Iprojects/daemon/src -I"$json_include" "${sanitizer_flags[@]}" tests/discord_overlay_test.cpp -o "$test_dir/discord-overlay-test"
ASAN_OPTIONS=detect_leaks=0 timeout --kill-after=5s 20s "$test_dir/discord-overlay-test"
echo 'Discord overlay bridge tests passed.'
c++ -std=gnu++20 -Iprojects/discord/overlay/source "${sanitizer_flags[@]}" tests/discord_chat_model_test.cpp -o "$test_dir/discord-chat-test"
ASAN_OPTIONS=detect_leaks=0 timeout --kill-after=5s 20s "$test_dir/discord-chat-test"
echo 'Discord overlay chat tests passed.'
c++ -std=gnu++20 -Iprojects/cards/src \
    "${sanitizer_flags[@]}" tests/menu_motion_test.cpp -o "$test_dir/menu-motion-test"
ASAN_OPTIONS=detect_leaks=0 timeout --kill-after=5s 20s "$test_dir/menu-motion-test"
echo 'Menu motion tests passed.'
c++ -std=gnu++20 -Iprojects/common/include -I"$json_include" \
    "${sanitizer_flags[@]}" tests/lock_screen_wake_test.cpp -o "$test_dir/wake-test"
ASAN_OPTIONS=detect_leaks=0 timeout --kill-after=5s 20s "$test_dir/wake-test"
echo 'Wake lock-screen and controller notification tests passed.'
c++ -std=gnu++20 -Wall -Wextra -Werror -Iprojects/common/include \
    "${sanitizer_flags[@]}" tests/steamgriddb_status_test.cpp -o "$test_dir/steamgriddb-status-test"
ASAN_OPTIONS=detect_leaks=0 timeout --kill-after=5s 20s "$test_dir/steamgriddb-status-test"
echo 'SteamGridDB key check status tests passed.'
curl_include=""
for candidate in /usr/include "${DEVKITPRO:-/opt/devkitpro}/portlibs/switch/include"; do
    if [[ -f "$candidate/curl/curl.h" ]]; then curl_include="$candidate"; break; fi
done
if [[ -z "$curl_include" ]]; then
    echo 'curl/curl.h is required for the TLS root fallback test.' >&2
    exit 1
fi
c++ -std=gnu++20 -Wall -Wextra -Werror -Iprojects/common/include -idirafter "$curl_include" \
    "${sanitizer_flags[@]}" tests/tls_roots_retry_test.cpp -o "$test_dir/tls-roots-test"
ASAN_OPTIONS=detect_leaks=0 timeout --kill-after=5s 20s "$test_dir/tls-roots-test"
echo 'TLS root fallback retry tests passed.'
nx_include="${DEVKITPRO:-/opt/devkitpro}/libnx/include"
if [[ ! -f "$nx_include/switch/services/ns.h" ]]; then
    echo 'The installed libnx headers are required for the storage protocol test.' >&2
    exit 1
fi
c++ -std=gnu++20 -Itests/support -Iprojects/common/include -I"$nx_include" \
    "${sanitizer_flags[@]}" tests/software_move_test.cpp -o "$test_dir/storage-test"
ASAN_OPTIONS=detect_leaks=0 timeout --kill-after=5s 20s "$test_dir/storage-test"
echo 'Software transfer protocol and cleanup tests passed.'
c++ -std=gnu++20 -Itests/support -Iprojects/cards/src -Iprojects/common/include -I"$nx_include" \
    "${sanitizer_flags[@]}" tests/game_card_test.cpp projects/cards/src/GameCard.cpp \
    -lz -o "$test_dir/game-card-test"
ASAN_OPTIONS=detect_leaks=0 timeout --kill-after=5s 20s "$test_dir/game-card-test"
c++ -std=gnu++20 -Iprojects/menu/src -Iprojects/common/include -I"$json_include" \
    "${sanitizer_flags[@]}" tests/grid_navigation_test.cpp projects/menu/src/widgets/GridNavigation.cpp \
    -o "$test_dir/grid-test"
ASAN_OPTIONS=detect_leaks=0 timeout --kill-after=5s 20s "$test_dir/grid-test"
echo 'Grid navigation tests passed.'
c++ -std=gnu++20 -Itests/support -Ilib/nxui/include -Iprojects/menu/src -Iprojects/common/include \
    -I"$json_include" -I"$nx_include" "${sanitizer_flags[@]}" tests/widget_model_test.cpp \
    projects/menu/src/core/WidgetStore.cpp projects/menu/src/core/WidgetModel.cpp -o "$test_dir/widget-test"
ASAN_OPTIONS=detect_leaks=0 timeout --kill-after=5s 20s "$test_dir/widget-test"
echo 'Widget model tests passed.'
c++ -std=gnu++20 -Iprojects/common/include "${sanitizer_flags[@]}" tests/safe_file_test.cpp -o "$test_dir/safe-file-test"
ASAN_OPTIONS=detect_leaks=0 timeout --kill-after=5s 20s "$test_dir/safe-file-test"
c++ -std=gnu++20 -Iprojects/common/include "${sanitizer_flags[@]}" tests/remount_edge_test.cpp -o "$test_dir/remount-edge-test"
ASAN_OPTIONS=detect_leaks=0 timeout --kill-after=5s 20s "$test_dir/remount-edge-test"
echo 'Remount request edge tests passed.'
