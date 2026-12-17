#include "stdafx.h"
#include "perf_monitor.hpp"

#include "Emu/System.h"
#include "Emu/Cell/timers.hpp"
#include "Emu/frame_stats.hpp"
#include "util/cpu_stats.hpp"
#include "util/sysinfo.hpp"
#include "Utilities/Thread.h"
#include "Emu/IdManager.h"
#include "Emu/Cell/SPUThread.h"
#include "Emu/Cell/SPUAnalyser.h"

LOG_CHANNEL(perf_log, "PERF");

#ifdef ANDROID
#include "Emu/system_config.h"

#include <dirent.h>
#include <fcntl.h>
#include <sched.h>
#include <unistd.h>
#include <map>
#include <set>
#include <vector>
#include <algorithm>

// The emulator's busy threads get every core back whenever something outside narrows them.
//
// A phone's game mode can pin a game's busy threads to the cores it thinks matter. OnePlus Game
// Space puts every busy thread of ours on cpu2-4 and cpu7 of a Snapdragon 8 Gen 3 (and the UI
// threads on cpu2-6), leaving cpu5-6 to everything else. Tuned for a game with two or three busy
// threads, it packs six SPU threads, the main PPU and the RSX thread onto four cores: they waited
// for a core 27-46% of the time, against 6-18% with Game Space off, where they also use cpu5-6, and
// LittleBigPlanet 2 ran at 18 fps instead of 30. Pinning them elsewhere ourselves did not hold: it
// pins them again within seconds. So every half second, a PPU, SPU or RSX thread allowed fewer
// than all the cores is given all of them again, and the scheduler places it as it does with Game
// Space off.
//
// Only under Thread Scheduler Mode "OS", the default, which leaves these threads unpinned: the
// other modes pin them on purpose (thread_ctrl::get_affinity_mask). Helper threads that PS3K pins
// itself (RSX.W*, SPU Worker, PPU Loader) do not match the names below.
namespace
{
	struct ps3k_affinity_guard
	{
		std::map<u32, std::string> ours; // tid -> name, for the threads it looks after
		std::set<u32> others;            // tids already seen not to be one of them
		u32 restored = 0;
		std::string last;
		u64 last_report = 0;
	};

	ps3k_affinity_guard s_affinity_guard;

	std::string ps3k_read_comm(const std::string& path, usz max_len = 32)
	{
		std::string out(max_len, '\0');
		const int fd = ::open(path.c_str(), O_RDONLY | O_CLOEXEC);

		if (fd < 0)
		{
			return {};
		}

		const ssize_t n = ::read(fd, out.data(), out.size());
		::close(fd);
		out.resize(n > 0 ? static_cast<usz>(n) : 0);

		while (!out.empty() && (out.back() == '\n' || out.back() == ' '))
		{
			out.pop_back();
		}

		return out;
	}

	std::string ps3k_cpu_list(const cpu_set_t& set)
	{
		std::string out;

		for (int cpu = 0; cpu < CPU_SETSIZE; cpu++)
		{
			if (!CPU_ISSET(cpu, &set))
			{
				continue;
			}

			int last = cpu;

			while (last + 1 < CPU_SETSIZE && CPU_ISSET(last + 1, &set))
			{
				last++;
			}

			fmt::append(out, "%s%d", out.empty() ? "" : ",", cpu);

			if (last > cpu)
			{
				fmt::append(out, "-%d", last);
			}

			cpu = last;
		}

		return out;
	}

	void ps3k_restore_affinity(u64 now_us)
	{
		if (g_cfg.core.thread_scheduler != thread_scheduler_mode::os)
		{
			return;
		}

		// Only in the foreground. A background cpuset narrows every thread on purpose, and Game
		// Space leaves the app in top-app while it pins the threads.
		if (!ps3k_read_comm("/proc/self/cpuset").ends_with("top-app"))
		{
			return;
		}

		static const cpu_set_t s_all = []
		{
			cpu_set_t set;
			CPU_ZERO(&set);

			const long count = ::sysconf(_SC_NPROCESSORS_CONF);

			for (long cpu = 0; cpu < count && cpu < CPU_SETSIZE; cpu++)
			{
				CPU_SET(static_cast<int>(cpu), &set);
			}

			return set;
		}();

		auto& g = s_affinity_guard;
		DIR* d = ::opendir("/proc/self/task");

		if (!d)
		{
			return;
		}

		std::set<u32> alive;

		while (const dirent* e = ::readdir(d))
		{
			if (e->d_name[0] == '.')
			{
				continue;
			}

			const u32 tid = static_cast<u32>(std::strtoul(e->d_name, nullptr, 10));
			alive.insert(tid);

			if (g.others.contains(tid))
			{
				continue;
			}

			auto found = g.ours.find(tid);

			if (found == g.ours.end())
			{
				std::string comm = ps3k_read_comm(fmt::format("/proc/self/task/%u/comm", tid));
				const std::string_view name = comm;

				if (!name.starts_with("PPU[") && !name.starts_with("SPU[") && name != "rsx::thread")
				{
					g.others.insert(tid);
					continue;
				}

				found = g.ours.emplace(tid, std::move(comm)).first;
			}

			cpu_set_t have;
			CPU_ZERO(&have);

			if (::sched_getaffinity(static_cast<pid_t>(tid), sizeof(have), &have) != 0 || CPU_EQUAL(&have, &s_all))
			{
				continue;
			}

			if (::sched_setaffinity(static_cast<pid_t>(tid), sizeof(s_all), &s_all) == 0)
			{
				g.restored++;
				g.last = fmt::format("%s was on %s", found->second, ps3k_cpu_list(have));
			}
		}

		::closedir(d);

		std::erase_if(g.ours, [&](const auto& entry) { return !alive.contains(entry.first); });
		std::erase_if(g.others, [&](u32 tid) { return !alive.contains(tid); });

		if (g.restored && now_us - g.last_report >= 10'000'000)
		{
			perf_log.notice("Affinity: gave %u narrowed thread(s) back every core since the last report (last: %s)", g.restored, g.last);
			g.restored = 0;
			g.last_report = now_us;
		}
	}
}
#endif

#ifdef ANDROID
// Clocks and heat, once per report: current frequency of each core against its maximum, and the
// hottest thermal zone. Answers "is the phone throttling, or are there simply too few fast cores"
// from one log. Reads sysfs only; a file that is not readable is left out.
namespace
{
	std::string ps3k_sysfs_line(const char* path)
	{
		const int fd = ::open(path, O_RDONLY | O_CLOEXEC);
		if (fd < 0) return {};
		char buf[64]{};
		const auto got = ::read(fd, buf, sizeof(buf) - 1);
		::close(fd);
		return got > 0 ? std::string(buf, static_cast<usz>(got)) : std::string();
	}

	std::string ps3k_clock_report()
	{
		std::string out;
		for (u32 core = 0; core < 16u; core++)
		{
			const std::string cur = ps3k_sysfs_line(fmt::format("/sys/devices/system/cpu/cpu%u/cpufreq/scaling_cur_freq", core).c_str());
			if (cur.empty()) continue;
			const std::string max = ps3k_sysfs_line(fmt::format("/sys/devices/system/cpu/cpu%u/cpufreq/cpuinfo_max_freq", core).c_str());
			const long c = std::atol(cur.c_str()) / 1000, m = std::atol(max.c_str()) / 1000;
			fmt::append(out, "%scpu%u %ld/%ld MHz", out.empty() ? "" : ", ", core, c, m);
		}
		long hottest = 0;
		std::string hot_name;
		for (u32 zone = 0; zone < 64u; zone++)
		{
			const std::string t = ps3k_sysfs_line(fmt::format("/sys/class/thermal/thermal_zone%u/temp", zone).c_str());
			if (t.empty()) continue;
			const long v = std::atol(t.c_str());
			if (v > hottest)
			{
				hottest = v;
				hot_name = ps3k_sysfs_line(fmt::format("/sys/class/thermal/thermal_zone%u/type", zone).c_str());
				while (!hot_name.empty() && (hot_name.back() == '\n' || hot_name.back() == '\r')) hot_name.pop_back();
			}
		}
		if (hottest) fmt::append(out, "; hottest zone %s %.1f C", hot_name, hottest / (hottest > 1000 ? 1000.0 : 1.0));
		return out;
	}
}
#endif

#ifdef ANDROID
// Which threads are busy, on which core, and how long they wait for one.
//
// The process total says little: a phone whose cores are 30% busy overall can still be limited by
// one thread running flat out (the RSX thread, the main PPU thread) or by threads that wait for a
// core. Per thread, over the interval: share of one core spent running, share spent runnable but
// not scheduled (run-queue delay, from schedstat), and the core it last ran on. Names are the
// thread names the emulator sets (PPU[..], SPU[..], rsx::thread, Shader/Compile workers).

// Where the SPU time goes. Samples the guest PC of every running SPU thread 100 times a second and
// counts it by 64-byte code window plus a hash of the window's bytes: SPURS loads different task
// programs into the same local-store addresses, so the address alone does not tell programs apart.
// The PC is only stored by compiled code at block exits, so this is coarse, but it ranks the hot
// regions without changing what the SPU recompiler emits (and so without touching its cache).
// Reported with the Threads line, then reset.
#include <thread>
#include <mutex>
#include <unordered_map>
#include <atomic>
const extern spu_decoder<spu_itype> g_spu_itype;

namespace
{
	// Instruction mix of the code that is running: every sampled 64-byte window is decoded (16 words) and
	// its instructions counted by class. This is a static read of the bytes in the local store, so it adds
	// nothing to the generated code and leaves the SPU object cache alone. Classes tell whether the hot code
	// is permutes (SHUFB and the quadword shifts and rotates, which are the expensive ones on NEON), float
	// math, local-store traffic, branches, plain integer work, constants, channels or nops.
	enum spu_mix_class : u32 { mix_perm, mix_float, mix_mem, mix_branch, mix_int, mix_const, mix_chan, mix_nop, mix_other, mix_count };
	u64 s_spu_mix[mix_count]{};

	spu_mix_class ps3k_spu_classify(spu_itype::type t)
	{
		using T = spu_itype;
		switch (t)
		{
		case T::SHUFB: case T::ROTQBY: case T::ROTQBYI: case T::ROTQBYBI: case T::ROTQBI: case T::ROTQBII:
		case T::ROTQMBY: case T::ROTQMBYI: case T::ROTQMBYBI: case T::ROTQMBI: case T::ROTQMBII:
		case T::SHLQBY: case T::SHLQBYI: case T::SHLQBYBI: case T::SHLQBI: case T::SHLQBII:
		case T::GB: case T::GBH: case T::GBB: case T::ORX:
			return mix_perm;
		case T::NOP: case T::LNOP: case T::SYNC: case T::DSYNC:
			return mix_nop;
		case T::RDCH: case T::WRCH: case T::RCHCNT: case T::MFSPR: case T::MTSPR: case T::STOP: case T::STOPD:
			return mix_chan;
		default:
			break;
		}
		if (t & T::floating) return mix_float;
		if (t & T::memory) return mix_mem;
		if (t & T::branch) return mix_branch;
		if (t & T::constant) return mix_const;
		if ((t & T::integer) || (t & T::shiftrot) || (t & T::compare)) return mix_int;
		return mix_other;
	}

	std::mutex s_spu_prof_mutex;
	std::unordered_map<u64, u32> s_spu_prof_counts; // (fingerprint << 20 | window) -> samples
	u32 s_spu_prof_total = 0;
	u32 s_spu_prof_idle = 0;
	std::atomic<bool> s_spu_prof_started{false};

	// A registered emulator thread, like the SPU LLVM profiler that walks the same list: a bare
	// std::thread calling into idm was the prime suspect when build 32 died within seconds of the
	// first report (device log 073025). It is created once and never destroyed.
	void ps3k_spu_prof_start()
	{
		if (s_spu_prof_started.exchange(true))
		{
			return;
		}

		new named_thread("PS3K SPU Sampler"sv, []
		{
			{
				// Little cores only: the sampler must not compete with SPU/RSX/PPU for the fast ones.
				cpu_set_t little;
				CPU_ZERO(&little);
				for (int c = 0; c < 4; c++) CPU_SET(c, &little);
				::sched_setaffinity(0, sizeof(little), &little);
			}

			while (thread_ctrl::state() != thread_state::aborting)
			{
				thread_ctrl::wait_for(10000, false);

				// Crash report 055333: x0=0xcccccccccccccccc inside this thread at app start, i.e. idm::select reached
				// g_fxo's id_map before the emulator had built it. Only while running, and only once the map exists.
				if (!Emu.IsRunning() || !g_fxo->is_init<id_manager::id_map<named_thread<spu_thread>>>())
				{
					continue;
				}

				std::unordered_map<u64, u32> local;
				u32 total = 0, idle = 0;
				u64 mix[mix_count]{};

				idm::select<named_thread<spu_thread>>([&](u32, spu_thread& spu)
				{
					const auto state = +spu.state;
					total++;

					if (state & (cpu_flag::wait + cpu_flag::stop + cpu_flag::exit + cpu_flag::pause + cpu_flag::suspend))
					{
						idle++;
						return;
					}

					const u32 window = spu.pc & 0x3ffc0;
					u64 h = 0xcbf29ce484222325ull;
					const u8* p = spu.ls + window;
					for (u32 i = 0; i < 64; i++)
					{
						h = (h ^ p[i]) * 0x100000001b3ull;
					}

					local[(h << 20) | window]++;

					for (u32 i = 0; i < 16; i++)
					{
						const u32 word = *reinterpret_cast<const be_t<u32>*>(p + i * 4);
						mix[ps3k_spu_classify(g_spu_itype.decode(word))]++;
					}
				});

				std::lock_guard lock(s_spu_prof_mutex);
				for (u32 i = 0; i < mix_count; i++) s_spu_mix[i] += mix[i];
				for (const auto& [k, v] : local) s_spu_prof_counts[k] += v;
				s_spu_prof_total += total;
				s_spu_prof_idle += idle;
			}
		});
	}


	// ---- Hitch watcher -------------------------------------------------------------------------
	// Every 50 ms it records how much CPU time each thread has run and waited for a core (schedstat, ns
	// precision). When the RSX thread reports a frame over 50 ms, the snapshot from the start of that frame is
	// compared with now: the log says which threads ran, which waited for a core and on which cores, so a hitch
	// can be pinned on PPU, SPU, RSX or the scheduler instead of guessed.
	struct ps3k_snap_thread { u64 run_ns = 0; u64 wait_ns = 0; int cpu = -1; char state = '?'; };
	struct ps3k_snap
	{
		u64 t_us = 0;
		std::map<u32, ps3k_snap_thread> th;
	};

	std::map<u32, std::string> s_hw_names;

	void ps3k_take_snap(ps3k_snap& out)
	{
		out.t_us = get_system_time();
		out.th.clear();

		DIR* d = ::opendir("/proc/self/task");
		if (!d) return;

		while (const dirent* e = ::readdir(d))
		{
			if (e->d_name[0] == '.') continue;
			const u32 tid = static_cast<u32>(std::strtoul(e->d_name, nullptr, 10));
			char path[64];

			ps3k_snap_thread t;
			std::snprintf(path, sizeof(path), "/proc/self/task/%u/schedstat", tid);
			const std::string ss = ps3k_read_comm(path, 96);
			unsigned long long run = 0, wait = 0;
			if (std::sscanf(ss.c_str(), "%llu %llu", &run, &wait) != 2) continue;
			t.run_ns = run;
			t.wait_ns = wait;

			if (!s_hw_names.count(tid))
			{
				std::snprintf(path, sizeof(path), "/proc/self/task/%u/comm", tid);
				s_hw_names[tid] = ps3k_read_comm(path, 32);
			}

			out.th[tid] = t;
		}
		::closedir(d);
	}

	// Core a thread last ran on (field 39 of /proc stat); read only for the few threads a Hitch line names.
	int ps3k_thread_cpu(u32 tid)
	{
		char path[64];
		std::snprintf(path, sizeof(path), "/proc/self/task/%u/stat", tid);
		const std::string st = ps3k_read_comm(path, 600);
		const usz close = st.rfind(')');
		if (close == std::string::npos || close + 2 >= st.size()) return -1;
		const char* p = st.c_str() + close + 2;
		for (int i = 0; i < 36 && p; i++)
		{
			p = std::strchr(p, ' ');
			if (p) p++;
		}
		return p ? static_cast<int>(std::strtol(p, nullptr, 10)) : -1;
	}

	std::atomic<bool> s_hw_started{false};

	void ps3k_hitch_watch_start()
	{
		if (s_hw_started.exchange(true)) return;

		new named_thread("PS3K Hitch Watch"sv, []
		{
			// The watcher must not take time from the cores the game needs: little cores only (its own
			// snapshots showed up as 10-25% of a fast core in the first Hitch lines).
			{
				cpu_set_t little;
				CPU_ZERO(&little);
				for (int c = 0; c < 4; c++) CPU_SET(c, &little);
				::sched_setaffinity(0, sizeof(little), &little);
			}

			std::vector<ps3k_snap> ring(24); // 2.4 s of history
			usz head = 0, count = 0;
			u32 seen = frame_stats::g_hitch_seq.load(std::memory_order_acquire);
			u64 last_log = 0;
			u32 skipped = 0;

			while (thread_ctrl::state() != thread_state::aborting)
			{
				thread_ctrl::wait_for(100000, false);

				if (Emu.IsStopped())
				{
					count = 0;
					continue;
				}

				ps3k_take_snap(ring[head]);
				const usz now_i = head;
				head = (head + 1) % ring.size();
				count = std::min(count + 1, ring.size());

				const u32 seq = frame_stats::g_hitch_seq.load(std::memory_order_acquire);
				if (seq == seen) continue;

				const u32 fresh = seq - seen;
				seen = seq;
				const u32 hitch_us = frame_stats::g_hitch_us.load(std::memory_order_relaxed);
				const ps3k_snap& end = ring[now_i];

				// One explained hitch per second at most, the rest are counted.
				if (end.t_us - last_log < 1'000'000)
				{
					skipped += fresh;
					continue;
				}

				// The snapshot taken at or just before the start of the slow frame.
				const ps3k_snap* begin = nullptr;
				for (usz k = 1; k < count; k++)
				{
					const ps3k_snap& c = ring[(now_i + ring.size() - k) % ring.size()];
					begin = &c;
					if (end.t_us - c.t_us >= hitch_us + 100'000) break;
				}
				if (!begin || begin->t_us >= end.t_us) continue;

				const double wall_ms = static_cast<double>(end.t_us - begin->t_us) / 1000.0;

				struct row { std::string name; double run_ms; double wait_ms; u32 tid; };
				std::vector<row> rows;
				double run_total = 0, wait_total = 0;

				for (const auto& [tid, e] : end.th)
				{
					const auto b = begin->th.find(tid);
					const double run = static_cast<double>(e.run_ns - (b != begin->th.end() ? b->second.run_ns : e.run_ns)) / 1e6;
					const double wait = static_cast<double>(e.wait_ns - (b != begin->th.end() ? b->second.wait_ns : e.wait_ns)) / 1e6;
					run_total += run;
					wait_total += wait;
					if (run > 1.0 || wait > 1.0)
					{
						const auto n = s_hw_names.find(tid);
						rows.push_back({n != s_hw_names.end() ? n->second : "?", run, wait, tid});
					}
				}

				std::string by_run, by_wait;
				std::sort(rows.begin(), rows.end(), [](const row& a, const row& b) { return a.run_ms > b.run_ms; });
				for (usz i = 0; i < rows.size() && i < 7; i++)
					fmt::append(by_run, " %s %.0f%%(cpu%d)", rows[i].name, rows[i].run_ms / wall_ms * 100.0, ps3k_thread_cpu(rows[i].tid));
				std::sort(rows.begin(), rows.end(), [](const row& a, const row& b) { return a.wait_ms > b.wait_ms; });
				for (usz i = 0; i < rows.size() && i < 5; i++)
					fmt::append(by_wait, " %s %.0f%%", rows[i].name, rows[i].wait_ms / wall_ms * 100.0);

				perf_log.notice("Hitch: frame %.0f ms (window %.0f ms), CPU used %.1f cores, waiting for a core %.1f cores; ran:%s; waited:%s; slow frames since last note %u (not explained: %u)",
					static_cast<double>(hitch_us) / 1000.0, wall_ms, run_total / wall_ms, wait_total / wall_ms, by_run, by_wait, fresh + skipped, skipped);

				last_log = end.t_us;
				skipped = 0;
			}
		});
	}

	std::string ps3k_spu_prof_report()
	{
		ps3k_spu_prof_start();
		ps3k_hitch_watch_start();

		std::unordered_map<u64, u32> counts;
		u32 total, idle;
		{
			std::lock_guard lock(s_spu_prof_mutex);
			counts.swap(s_spu_prof_counts);
			total = std::exchange(s_spu_prof_total, 0);
			idle = std::exchange(s_spu_prof_idle, 0);
		}

		if (!total)
		{
			return {};
		}

		std::vector<std::pair<u32, u64>> top;
		u32 running = 0;
		for (const auto& [k, v] : counts) { top.emplace_back(v, k); running += v; }
		std::sort(top.rbegin(), top.rend());

		u64 mix[mix_count]{};
		u64 mix_total = 0;
		{
			std::lock_guard lock(s_spu_prof_mutex);
			for (u32 i = 0; i < mix_count; i++) { mix[i] = std::exchange(s_spu_mix[i], 0); mix_total += mix[i]; }
		}

		std::string out = fmt::format("running %u%% of SPU-samples, not running %u%%;", running * 100 / total, idle * 100 / total);
		if (mix_total)
		{
			static constexpr const char* names[mix_count] = { "perm", "float", "mem", "branch", "int", "const", "chan", "nop", "other" };
			out += " mix(";
			for (u32 i = 0; i < mix_count; i++) out += fmt::format("%s%s %u%%", i ? " " : "", names[i], static_cast<u32>(mix[i] * 100 / mix_total));
			out += ");";
		}
		for (usz i = 0; i < top.size() && i < 12; i++)
		{
			out += fmt::format(" [pc 0x%05x fp %06x: %u%%]", top[i].second & 0xfffff, (top[i].second >> 20) & 0xffffff, top[i].first * 100 / std::max(running, 1u));
		}
		return out;
	}
}

namespace
{
	struct ps3k_thread_sample
	{
		u64 ticks = 0;     // utime + stime, clock ticks
		u64 wait_ns = 0;   // run-queue delay
	};

	std::map<u32, ps3k_thread_sample> s_thread_prev;
	u64 s_thread_prev_time = 0;

	std::string ps3k_thread_report(u64 now_us)
	{
		DIR* d = ::opendir("/proc/self/task");

		if (!d)
		{
			return {};
		}

		struct row { std::string name; double busy; double wait; int cpu; };
		std::vector<row> rows;
		std::map<u32, ps3k_thread_sample> cur;

		const double wall_s = s_thread_prev_time ? static_cast<double>(now_us - s_thread_prev_time) / 1e6 : 0.0;
		const double hz = static_cast<double>(::sysconf(_SC_CLK_TCK));

		while (const dirent* e = ::readdir(d))
		{
			if (e->d_name[0] == '.')
			{
				continue;
			}

			const u32 tid = static_cast<u32>(std::strtoul(e->d_name, nullptr, 10));
			const std::string base = fmt::format("/proc/self/task/%u/", tid);

			std::string stat = ps3k_read_comm(base + "stat", 1024);
			const usz close = stat.rfind(')');

			if (close == std::string::npos)
			{
				continue;
			}

			// Fields after the comm: state is 3rd; utime 14th, stime 15th, processor 39th.
			std::vector<std::string_view> f;
			{
				std::string_view rest = std::string_view(stat).substr(close + 2);

				while (!rest.empty())
				{
					const usz sp = rest.find(' ');
					f.push_back(rest.substr(0, sp));

					if (sp == std::string_view::npos) break;
					rest.remove_prefix(sp + 1);
				}
			}

			// f[0] is field 3 (state), so field N is f[N - 3].
			if (f.size() < 37)
			{
				continue;
			}

			ps3k_thread_sample now_s;
			now_s.ticks = std::strtoull(std::string(f[11]).c_str(), nullptr, 10) + std::strtoull(std::string(f[12]).c_str(), nullptr, 10);
			const int cpu = static_cast<int>(std::strtol(std::string(f[36]).c_str(), nullptr, 10));

			// schedstat: run_ns wait_ns slices
			{
				const std::string ss = ps3k_read_comm(base + "schedstat", 128);
				unsigned long long run = 0, wait = 0;
				if (std::sscanf(ss.c_str(), "%llu %llu", &run, &wait) == 2)
				{
					now_s.wait_ns = wait;
				}
			}

			cur[tid] = now_s;

			const auto prev = s_thread_prev.find(tid);

			if (wall_s <= 0.0 || prev == s_thread_prev.end())
			{
				continue;
			}

			const double busy = static_cast<double>(now_s.ticks - prev->second.ticks) / hz / wall_s * 100.0;
			const double wait = static_cast<double>(now_s.wait_ns - prev->second.wait_ns) / 1e9 / wall_s * 100.0;

			if (busy < 3.0 && wait < 3.0)
			{
				continue;
			}

			std::string name = ps3k_read_comm(base + "comm");
			rows.push_back({std::move(name), busy, wait, cpu});
		}

		::closedir(d);

		s_thread_prev = std::move(cur);
		s_thread_prev_time = now_us;

		if (rows.empty())
		{
			return {};
		}

		std::sort(rows.begin(), rows.end(), [](const row& a, const row& b) { return a.busy > b.busy; });

		// What the game is doing, from the load alone: SPU cores kept busy (the emulated work) and
		// SPU cores' worth of time spent waiting for a host core (the starvation). Thresholds come
		// from the DOA5 logs: menus keep the SPUs under ~2.5 cores, a fight 4-5.
		double spu_busy = 0.0, spu_wait = 0.0;

		for (const auto& r : rows)
		{
			if (r.name.starts_with("SPU["))
			{
				spu_busy += r.busy / 100.0;
				spu_wait += r.wait / 100.0;
			}
		}

		const char* scene = spu_busy < 1.0 ? "idle/loading" : spu_busy < 2.5 ? "menu" : spu_busy < 3.5 ? "light game" : "heavy game (fight)";
		static const char* s_scene_prev = "";

		if (s_scene_prev != scene)
		{
			perf_log.notice("Scene: %s -> %s (SPU %.1f cores busy, %.1f cores waiting for a core)", *s_scene_prev ? s_scene_prev : "start", scene, spu_busy, spu_wait);
			s_scene_prev = scene;
		}

		std::string out;
		fmt::append(out, "[%s: SPU %.1f busy / %.1f wait] ", scene, spu_busy, spu_wait);
		const usz n = std::min<usz>(rows.size(), 10);

		for (usz i = 0; i < n; i++)
		{
			fmt::append(out, "%s%s busy %.0f%% wait %.0f%% cpu%d", i ? "; " : "", rows[i].name, rows[i].busy, rows[i].wait, rows[i].cpu);
		}

		return out;
	}
}
#endif

#ifdef __ANDROID__
#include <sys/resource.h>
#include <cerrno>
#include <cstdio>
#include <cstdlib>
#include <cstring>

namespace utils
{
	// rpcs3/util/vm_native.cpp: the process's memory mappings against the kernel's cap
	std::string memory_map_census();
}

namespace
{
	// PS3K: Mesa's shader disk cache (on since d3a5395ad) writes each shader the driver compiles
	// from a queue of its own, whose threads ("disk$0" and up) Mesa puts on SCHED_IDLE: they only
	// run on a core no other thread wants. Until a shader is written, the queue holds a serialized
	// copy of it, and a full queue grows instead of waiting.
	//
	// PS3K.old-8.log reads as those copies never being written while The Last of Us kept every
	// core busy. Once the tester reached areas the cache had never seen (50 minutes in), each newly
	// compiled program left about 16 mappings behind: about 8 blocks over 64 KB, each its own
	// mapping under Scudo, plus their neighbours. Before that, with the shaders already on disk and
	// so nothing to write, programs left about 2, though the session's pipeline cache started empty.
	// 3 h 27 m in, the table hit Android's 65,530-mapping cap and the RSX thread's mprotect failed
	// with 11 GB of RAM free.
	//
	// So each census moves the writers to the normal policy at nice 10, below the emulator's own
	// threads but no longer starved, and reports them with the CPU time they have used: that says
	// whether they run, and the mapping count next to it whether it was the cause.
	std::string mesa_disk_cache_writers()
	{
		static std::set<int> s_moved;
		static bool s_failure_reported = false;

		u32 count = 0;
		u32 moved_now = 0;
		u64 cpu_ticks = 0;

		DIR* dir = ::opendir("/proc/self/task");

		if (!dir)
		{
			return {};
		}

		while (const dirent* ent = ::readdir(dir))
		{
			if (ent->d_name[0] < '0' || ent->d_name[0] > '9')
			{
				continue;
			}

			const int tid = std::atoi(ent->d_name);
			char path[64];
			char comm[32]{};

			std::snprintf(path, sizeof(path), "/proc/self/task/%d/comm", tid);

			if (const int fd = ::open(path, O_RDONLY | O_CLOEXEC); fd >= 0)
			{
				const ssize_t n = ::read(fd, comm, sizeof(comm) - 1);
				::close(fd);
				comm[n > 0 ? n : 0] = 0;
			}

			if (std::strncmp(comm, "disk$", 5) != 0)
			{
				// Any other thread left on SCHED_IDLE is named once, in case a driver names its queue differently
				static std::set<std::string> s_idle_named;

				if (s_idle_named.size() < 16 && ::sched_getscheduler(tid) == SCHED_IDLE)
				{
					if (char* nl = std::strchr(comm, '\n'))
					{
						*nl = 0;
					}

					if (s_idle_named.emplace(comm).second)
					{
						perf_log.notice("Thread %d (%s) runs on SCHED_IDLE", tid, comm);
					}
				}

				continue;
			}

			count++;

			if (::sched_getscheduler(tid) == SCHED_IDLE)
			{
				sched_param param{};

				if (::sched_setscheduler(tid, SCHED_OTHER, &param) == 0)
				{
					::setpriority(PRIO_PROCESS, tid, 10);
					s_moved.insert(tid);
					moved_now++;
				}
				else if (!s_failure_reported)
				{
					s_failure_reported = true;
					perf_log.warning("Mesa disk cache writer %d stays on SCHED_IDLE: %s", tid, std::strerror(errno));
				}
			}

			std::snprintf(path, sizeof(path), "/proc/self/task/%d/stat", tid);

			if (const int fd = ::open(path, O_RDONLY | O_CLOEXEC); fd >= 0)
			{
				char buf[512];
				const ssize_t n = ::read(fd, buf, sizeof(buf) - 1);
				::close(fd);

				if (n > 0)
				{
					buf[n] = 0;

					// utime and stime are fields 14 and 15; the name before them may hold spaces
					if (const char* p = std::strrchr(buf, ')'))
					{
						unsigned long long utime = 0;
						unsigned long long stime = 0;

						if (std::sscanf(p + 1, " %*c %*d %*d %*d %*d %*d %*u %*u %*u %*u %*u %llu %llu", &utime, &stime) == 2)
						{
							cpu_ticks += utime + stime;
						}
					}
				}
			}
		}

		::closedir(dir);

		if (!count)
		{
			return {};
		}

		const long hz = ::sysconf(_SC_CLK_TCK);

		return fmt::format("%u (%u moved off SCHED_IDLE now, %u in all), %u ms CPU", count, moved_now, ::size32(s_moved), cpu_ticks * 1000 / (hz > 0 ? hz : 100));
	}
}
#endif

void perf_monitor::operator()()
{
	ps3k_crash_prepare();
	ps3k_breadcrumb("perf monitor started");
	constexpr u64 update_interval_us = 500000; // Update every half second
	constexpr u64 log_interval_us_max = 10000000; // Log at minimum every 10 seconds
	constexpr u64 log_interval_us_min = 500000;  // Log at maximum every half a second (catching possible memory leak)
	constexpr u64 log_mem_increase = 50 * (1024 * 1024);  // Log when memory usage increased by this amount

	u64 elapsed_us = 0;

	utils::cpu_stats stats;
	stats.init_cpu_query();

	u32 logged_pause = 0;
	u64 last_pause_time = umax;
	u64 max_memory_usage = 0;
	u64 last_frames_report = 0;
#ifdef __ANDROID__
	u64 last_map_census = 0;
#endif

	std::vector<double> per_core_usage;
	std::string msg;

	for (u64 sleep_until = get_system_time();;)
	{
		thread_ctrl::wait_until(&sleep_until, update_interval_us);
		elapsed_us += update_interval_us;

#ifdef ANDROID
		// See ps3k_restore_affinity.
		ps3k_restore_affinity(get_system_time());
#endif

		double total_usage = 0.0;

		stats.get_per_core_usage(per_core_usage, total_usage);

		// OUR resident set, not the machine's. This used to report
		// utils::get_memory_usage().second -- MemTotal minus MemAvailable from /proc/meminfo,
		// which counts every process on the device plus page cache -- under the label "RAM
		// Usage", directly beside this emulator's own CPU figures. On a 7.4 GB phone it read
		// ~5.6 GB while the emulator itself held ~3.3 GB, so three separate investigations into
		// "the emulator is using 5.6 GB" were chasing the device's number. The process RSS is
		// also the figure Android's low-memory killer actually decides on.
		const u64 current_mem_use = utils::get_process_memory_usage();
		const u64 mem_use_increase = current_mem_use >= max_memory_usage ? current_mem_use - max_memory_usage : 0;

		const auto [system_total, system_used] = utils::get_memory_usage();

		const u64 log_interval = (mem_use_increase >= log_mem_increase ? log_interval_us_min : log_interval_us_max);

		if (elapsed_us >= log_interval || thread_ctrl::state() == thread_state::aborting)
		{
			max_memory_usage = std::max<u64>(current_mem_use, max_memory_usage);
			elapsed_us = 0;

			const bool is_paused = Emu.IsPaused();
			const u64 pause_time = Emu.GetPauseTime();

			if (!is_paused || last_pause_time != pause_time)
			{
				// Resumed or not paused since last check
				logged_pause = 0;
				last_pause_time = pause_time;
			}

			if (is_paused)
			{
				if (logged_pause >= 2)
				{
					// Let's not spam the log when emulation is paused
					// But still emit the message two times so even paused state can be debugged and inspected
					continue;
				}

				logged_pause++;
			}

			msg.clear();
			fmt::append(msg, "CPU Usage: Total: %.1f%%", total_usage);

			if (!per_core_usage.empty())
			{
				fmt::append(msg, ", Cores:");
			}

			for (usz i = 0; i < per_core_usage.size(); i++)
			{
				fmt::append(msg, "%s %.1f%%", i > 0 ? "," : "", per_core_usage[i]);
			}

			if (max_memory_usage)
			{
				// Both numbers, each named for what it is. The headroom is what a report about
				// being killed needs: our own total says nothing about how close the device is.
				fmt::append(msg, ", Process RSS: %dMB (Peak: %dMB)",
					current_mem_use / (1024 * 1024), max_memory_usage / (1024 * 1024));
			}

#ifdef __ANDROID__
			// PS3K: the process's memory mappings, at most every 30 seconds: reading the table
			// costs the kernel time in proportion to its size. Past the cap, mprotect and thread
			// creation fail while RAM is free (see utils::memory_map_census).
			if (const u64 now = get_system_time(); now - last_map_census >= 30'000'000 || thread_ctrl::state() == thread_state::aborting)
			{
				last_map_census = now;
				fmt::append(msg, ", Maps: %s", utils::memory_map_census());

				if (const std::string writers = mesa_disk_cache_writers(); !writers.empty())
				{
					fmt::append(msg, ", Mesa disk cache writers: %s", writers);
				}
			}
#endif

			if (system_total)
			{
				fmt::append(msg, ", System: %dMB/%dMB used (%dMB free)",
					system_used / (1024 * 1024), system_total / (1024 * 1024),
					(system_total - system_used) / (1024 * 1024));
			}

			perf_log.notice("%s", msg);

			if (!is_paused)
			{
				// Frames and threads are reported over windows of at least 5 s, whatever the
				// memory-growth logging does to the interval.
				if (const u64 now = get_system_time(); now - last_frames_report >= 5'000'000)
				{
					if (last_frames_report)
					{
						if (const std::string frames = frame_stats::summarize(frame_stats::take(), static_cast<double>(now - last_frames_report) / 1e6); !frames.empty())
						{
							perf_log.notice("%s", frames);
						}

						if (const std::string dxt = frame_stats::summarize_dxt(static_cast<double>(now - last_frames_report) / 1e6); !dxt.empty())
						{
							perf_log.notice("%s", dxt);
						}
					}
					else
					{
						frame_stats::take();
					}

					last_frames_report = now;
				}

#ifdef ANDROID
				if (const std::string threads = ps3k_thread_report(get_system_time()); !threads.empty())
				{
					perf_log.notice("Threads: %s", threads);
				}
				if (const std::string spus = ps3k_spu_prof_report(); !spus.empty())
				{
					perf_log.notice("SPUHot: %s", spus);
				}
				if (const std::string clocks = ps3k_clock_report(); !clocks.empty())
				{
					perf_log.notice("Clocks: %s", clocks);
				}
#endif
			}

			if (thread_ctrl::state() == thread_state::aborting)
			{
				// Log once before terminating
				break;
			}
		}
	}
}

perf_monitor::~perf_monitor()
{
}
