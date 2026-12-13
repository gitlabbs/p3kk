#pragma once

#include <atomic>
#include <cstdint>
#include <string_view>

// PS3K: the Android app is out of sight (its activity is stopped: home, recents, another app,
// or the screen locked). Set through _ps3k_setAppBackgrounded. Threads that keep polling while a
// game is paused read it to poll less, since nobody can resume a game they cannot see (#196).
inline std::atomic<bool> g_android_app_backgrounded{false};

// PS3K: a paused game draws its frame again only until this get_system_time() (microseconds).
// RPCS3 draws it 30 times a second for the whole pause, for its "Press and hold the START button
// to resume" notice. Each draw is a full present. The pause itself (the notice's fade-in), a setting
// changed over the paused game and a new or resized window each ask for a short while of drawing
// (System.cpp, ps3k-core.cpp); in between, the frame on screen stays as it is.
inline std::atomic<std::uint64_t> g_android_paused_redraw_until{0};

// PS3K: PPU code compiling while a game runs, for the app's "Compiling PPU modules" banner.
// ppu_initialize keeps both: compiling counts compile workloads in flight during play, done counts
// the modules that finished. _ps3k_getPlayCompileState turns them into a banner that shows only
// once compiling has gone on for ten seconds without a two-second break, the kind that holds the
// game up (Castlevania: Harmony of Despair compiles 61 DLC modules on one loading screen), never
// the short compiles games do in passing. Loading modules that are already compiled is not
// compiling and does not count.
inline std::atomic<int> g_android_play_compiling{0};

// PS3K: frames presented since the game was booted (VKPresent). The app's "game preparation"
// screen stays up until the first frames reach the display, i.e. through the cold shader
// compile that used to show as a black screen. Reset by _ps3k_boot.
inline std::atomic<unsigned> g_android_presented_frames{0};
inline std::atomic<unsigned> g_android_play_compile_done{0};

// PS3K: set once the PPU's startup ppu_initialize() has returned (all modules compiled and linked).
// Until then _ps3k_getBootFrames reports 0: the frames RPCS3 draws for its own "PPU compilation"
// hint overlay are not the game, and counting them made the app think the game was ready within
// seconds of the boot, long before the modules were compiled. Reset by _ps3k_boot.
inline std::atomic<bool> g_android_ppu_ready{false};

// PS3K: called by sys_prx with the guest path of every module a game loads. ps3k-core.cpp sets
// it to count the modules the compile banner is watching, so the banner can say "N of M".
inline void (*g_android_on_prx_loaded)(std::string_view vpath) = nullptr;
