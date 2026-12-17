#pragma once

#include "util/types.hpp"

#include <algorithm>
#include <atomic>
#include <cstdio>
#include <string>
#include <utility>
#include <chrono>
#include <mutex>
#include <vector>

// Frame pacing numbers for the log. The RSX thread calls on_frame() once per presented frame; the
// performance sensor takes the collected frame times every few seconds and logs fps, percentile
// frame times and the number of hitches. It costs one clock read and a vector push per frame.
namespace frame_stats
{
	struct window
	{
		std::vector<float> ms; // frame times in milliseconds, in presentation order
	};

	inline std::mutex g_mutex;
	inline std::vector<float> g_ms;
	inline std::chrono::steady_clock::time_point g_last{};

	// Last frame that took longer than 50 ms (and under 1 s): its length in microseconds and a counter.
	// The hitch watcher in perf_monitor.cpp polls these and explains what the threads did meanwhile.
	inline std::atomic<u32> g_hitch_us{0};
	inline std::atomic<u32> g_hitch_seq{0};

	// DXT/BC textures decoded on the CPU because the GPU has no BC support (Xclipse): how much,
	// and how long the RSX thread spent on it. Updated by the decoders, read by the sensor.
	inline std::atomic<u64> g_dxt_levels{0};
	inline std::atomic<u64> g_dxt_texels{0};
	inline std::atomic<u64> g_dxt_ns{0};

	struct dxt_scope
	{
		std::chrono::steady_clock::time_point start = std::chrono::steady_clock::now();
		u64 texels;

		explicit dxt_scope(u64 blocks) : texels(blocks * 16) {}

		~dxt_scope()
		{
			g_dxt_ns += static_cast<u64>(std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now() - start).count());
			g_dxt_texels += texels;
			g_dxt_levels++;
		}
	};

	// "DXT decoded on CPU: 41 levels, 3.2 Mtexels, 52.4 ms (1.0% of 5.0 s)"; empty when nothing was decoded.
	inline std::string summarize_dxt(double seconds)
	{
		const u64 levels = g_dxt_levels.exchange(0);
		const u64 texels = g_dxt_texels.exchange(0);
		const u64 ns = g_dxt_ns.exchange(0);

		if (!levels || seconds <= 0.0)
		{
			return {};
		}

		char buf[160];
		std::snprintf(buf, sizeof(buf), "DXT decoded on CPU: %llu levels, %.2f Mtexels, %.1f ms (%.1f%% of %.1f s)",
			static_cast<unsigned long long>(levels), static_cast<double>(texels) / 1e6, static_cast<double>(ns) / 1e6,
			static_cast<double>(ns) / 1e9 / seconds * 100.0, seconds);
		return buf;
	}

	inline void on_frame()
	{
		const auto now = std::chrono::steady_clock::now();

		std::lock_guard lock(g_mutex);

		if (g_last.time_since_epoch().count() != 0)
		{
			const float ms = std::chrono::duration<float, std::milli>(now - g_last).count();

			// A pause, the home menu or a load screen is not a hitch.
			if (ms < 1000.0f && g_ms.size() < 4096)
			{
				g_ms.push_back(ms);

				if (ms > 50.0f)
				{
					g_hitch_us.store(static_cast<u32>(ms * 1000.0f), std::memory_order_relaxed);
					g_hitch_seq.fetch_add(1, std::memory_order_release);
				}
			}
		}

		g_last = now;
	}

	// Called when emulation stops or resumes, so the gap is not counted as a frame.
	inline void reset_clock()
	{
		std::lock_guard lock(g_mutex);
		g_last = {};
	}

	inline std::vector<float> take()
	{
		std::lock_guard lock(g_mutex);
		return std::exchange(g_ms, {});
	}

	// "fps 29.8 (frames 298), frame ms p50 33.4 p95 35.1 p99 66.9 max 118.2, hitches>50ms: 3, >1.5x median: 9"
	inline std::string summarize(std::vector<float> ms, double seconds)
	{
		if (ms.size() < 5 || seconds <= 0.0)
		{
			return {};
		}

		const usz n = ms.size();
		std::vector<float> sorted = ms;
		std::sort(sorted.begin(), sorted.end());

		const auto pct = [&](double p) { return sorted[std::min<usz>(n - 1, static_cast<usz>(p * static_cast<double>(n)))]; };
		const float median = pct(0.5);

		usz over50 = 0, over_med = 0;

		for (const float v : ms)
		{
			over50 += v > 50.0f;
			over_med += v > median * 1.5f;
		}

		char buf[256];
		std::snprintf(buf, sizeof(buf),
			"Frames: fps %.1f (%zu frames), frame ms p50 %.1f p95 %.1f p99 %.1f max %.1f, hitches >50ms: %zu, >1.5x median: %zu",
			static_cast<double>(n) / seconds, n, median, pct(0.95), pct(0.99), sorted.back(), over50, over_med);
		return buf;
	}
}
