# Companion app: the Switch's SD card (browse, download, upload, rename, delete)

## Why
The user wants to see what is on the Switch's SD card from the phone and pull files off it
(logs, saves, screenshots folders, homebrew) without taking the card out.

## Scope
- Goals: list any folder of `sdmc:/`, download any file to the phone (`Download/CardsNX`),
  resume after a Wi-Fi drop, keep the rest of the companion responsive while a file streams.
- Also (the user chose the full file manager on 2026-12-04): upload a file from the phone,
  make a folder, rename, delete (files and whole folders). Not: move between folders,
  overwrite, edit in place.
- Anti-goals: anything that can reach outside `sdmc:/`; anything that grows the daemon's
  memory with the file size; changes to the WebSocket protocol (another thread is changing it).

## Changes (daemon)
- `PUT /fs/file?path=` (Content-Length, at most 4 GB - 1): written to `.<name>.cardsnx-part`
  beside the target, renamed when complete; never replaces a file (409); 507 on a write
  failure; cut or silent for 30 s: the part file is removed. Shares the transfer slot.
- `POST /fs/mkdir`, `POST /fs/rename?to=<name>` (same folder only), `POST /fs/delete` (whole
  folders, 64 names at a time so memory stays small; 503 while a transfer runs).
- Protected (403 "Protected Folder", for every change, either side of a rename): `/`,
  `atmosphere`, `bootloader`, `Nintendo`, `emummc`, `sept`, `exosphere` (any case) and the
  top-level `hbmenu.nro`, `payload.bin`, `boot.dat`, `boot.ini`, `exosphere.ini`,
  `reboot_payload.bin`. Reading them stays allowed.

## Approaches
1. **HTTP endpoints next to `/icon` (chosen).** `/fs/list` and `/fs/file`, key-checked like
   `/icon`. Downloads stream from the SD in 64 KB pieces from their own slot. No WebSocket
   change; Range gives resuming for free; OkHttp on the phone handles it natively.
2. Everything over the WebSocket (base64 parts like pictures): no server change, but +33 %
   size, the 256 KB text queue limits speed, and a big file would starve state/screen frames.
3. Listing over the WebSocket, files over HTTP: splits one feature across two channels and
   touches the protocol another thread is editing.

## Daemon (lan_fs.hpp, lan_server.hpp)
- `GET /fs/list?key=&path=&from=`: `{"path","entries":[{name,dir,size,mtime}],"next"}`,
  256 entries a page (each costs a stat on the SD), readdir order; names repaired to UTF-8.
- `GET /fs/file?key=&path=`: 200 or 206 (one `Range`: `N-`, `N-M`, `-N`), 416 past the end,
  `Content-Disposition` with the UTF-8 name, `no-store`. One download at a time: a second
  one gets 503 + `Retry-After: 2`.
- Path rules: percent-decoded, absolute, no `.`/`..`/empty segments, no `\`, `:`, control
  bytes, at most 768 bytes. `ServerConfig::fsRoot` empty turns the feature off (404).
- Budgets: 1 more socket (listener + 2 phones + 1 HTTP + 1 download = 5 of the 7 in
  presence.hpp's pool). The download holds one 64 KB buffer; at most 8 pieces per pump; the
  companion loop pumps every 1 ms while a download runs (messages wait up to ~20 ms).
- A file that shrinks mid-download cuts the connection (never a wrong Content-Length).

## Changes (daemon)
- `PUT /fs/file?path=` (Content-Length, at most 4 GB - 1): written to `.<name>.cardsnx-part`
  beside the target, renamed when complete; never replaces a file (409); 507 on a write
  failure; cut or silent for 30 s: the part file is removed. Shares the transfer slot.
- `POST /fs/mkdir`, `POST /fs/rename?to=<name>` (same folder only), `POST /fs/delete` (whole
  folders, 64 names at a time so memory stays small; 503 while a transfer runs).
- Protected (403 "Protected Folder", for every change, either side of a rename): `/`,
  `atmosphere`, `bootloader`, `Nintendo`, `emummc`, `sept`, `exosphere` (any case) and the
  top-level `hbmenu.nro`, `payload.bin`, `boot.dat`, `boot.ini`, `exosphere.ini`,
  `reboot_payload.bin`. Reading them stays allowed.

## App
- `SwitchFiles`: list (all pages, max 10 000 entries), download (resume with Range up to 3
  times, wait up to 10 times on 503), over the Wi-Fi-bound client.
- `FilesModel` (lives in AppGraph): folder state, one download, notices to the app's snackbar.
- `FilesScreen`: Settings > Switch > Files on the SD card. Crumbs, folders first, tap a file
  to confirm and download; progress bar with Stop. Saved via MediaStore (Android 10+) or the
  public Download folder after the storage permission (8-9); partial files are removed.

- + menu: Upload a file (system picker), New folder. Each row's ⋮: Rename, Delete (asks
  first; a folder says "and everything in it"). Hidden on protected paths.

## Left to the builder / later
- A foreground service so a multi-GB download survives the app going to the background.
