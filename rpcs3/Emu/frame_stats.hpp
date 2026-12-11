#pragma once

#include "util/types.hpp"

#include <algorithm>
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
