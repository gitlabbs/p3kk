// SPDX-FileCopyrightText: 2026 ZeroFG authors
// SPDX-License-Identifier: GPL-2.0-or-later

// ZeroFG's lines in RPCS3's log. VKZeroFG.cpp formats them with {fmt}, which cannot share a file
// with RPCS3's own fmt (Utilities/StrFmt.h), so the text crosses here already formatted.

#include "stdafx.h"
#include "Utilities/Thread.h"

LOG_CHANNEL(zerofg_log, "ZeroFG");

void vk_zerofg_log(int level, const char* text)
{
	switch (level)
	{
	case 0: zerofg_log.error("%s", text); break;
	case 1: zerofg_log.warning("%s", text); break;
	// success, not notice: the Android build shows warnings, errors and successes in logcat but not
	// notices, and the connection / handoff lines are what tells a ZeroFG that armed from one that did not.
	case 2: zerofg_log.success("%s", text); break;
	default: zerofg_log.trace("%s", text); break;
	}
}

// Crash guard: a marker file with the step ZeroFG's bring-up is on. A native crash inside the driver leaves it
// behind; the next start sees it, keeps ZeroFG off once and says where the last one died.
// op 0: returns 1 and copies the step into out when the last run died in bring-up (marker removed), else 0.
// op 1: writes step. op 2: bring-up finished, removes the marker.
int vk_zerofg_guard(int op, const char* step, char* out, int out_size)
{
	const std::string path = fs::get_cache_dir() + "zerofg_bringup.pending";
	if (op == 0)
	{
		fs::file f(path);
		if (!f)
			return 0;
		const std::string text = f.to_string();
		f.close();
		fs::remove_file(path);
		std::snprintf(out, static_cast<size_t>(out_size), "%s", text.c_str());
		return 1;
	}
	if (op == 1)
	{
		ps3k_breadcrumb((std::string("ZeroFG step ") + step).c_str());
		if (fs::file f{path, fs::rewrite})
			f.write(std::string_view(step));
		return 0;
	}
	fs::remove_file(path);
	return 0;
}
