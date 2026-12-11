#pragma once
#include <atomic>
#include "util/types.hpp"
#include "Emu/Cell/timers.hpp"

// PS3K: a one-word trace of what the RSX thread is doing, read by the vblank heartbeat.
extern std::atomic<const char*> g_ps3k_rsx_phase;
extern std::atomic<u64> g_ps3k_rsx_phase_since_us;

extern std::atomic<int> g_ps3k_rsx_tid;
int ps3k_current_tid();

inline void ps3k_rsx_phase(const char* what)
{
	static thread_local const int tid = ps3k_current_tid();
	g_ps3k_rsx_tid.store(tid, std::memory_order_relaxed);
	g_ps3k_rsx_phase.store(what, std::memory_order_relaxed);
	g_ps3k_rsx_phase_since_us.store(get_system_time(), std::memory_order_relaxed);
}
