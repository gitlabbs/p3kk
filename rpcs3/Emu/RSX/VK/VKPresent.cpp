#include "stdafx.h"
#include "Emu/RSX/Core/RSXPhaseTrace.h"
#include "Emu/android_app_state.h"
#include "VKCommandStream.h"
#include "VKGSRender.h"
#include "vkutils/buffer_object.h"
#include "vkutils/memory.h"
#include "Emu/RSX/Overlays/overlay_manager.h"
#include "Emu/RSX/Overlays/overlay_debug_overlay.h"
#include "Emu/Cell/Modules/cellVideoOut.h"
#include "Emu/RSX/rsx_profiler.h"
#include "vkutils/gpu_timer.h"
#include "p3fg/p3fg.h"
#include "ZeroFG/VKZeroFG.h"

#include "upscalers/bilinear_pass.hpp"
#include "upscalers/fsr_pass.h"
#ifdef __ANDROID__
#include "upscalers/sgsr_pass.h"
#endif
#include "upscalers/aa_pass.h"
#include "upscalers/nearest_pass.hpp"
#include "upscalers/librashader_pass.h"
#include "util/asm.hpp"
#include "util/video_provider.h"

#include <bit>
#include <chrono>

#ifdef __ANDROID__
#include <android/hardware_buffer.h>
#endif
#include "Emu/RSX/NV47/HW/context_accessors.define.h"

extern atomic_t<bool> g_user_asked_for_screenshot;
extern atomic_t<bool> g_flush_pipeline_cache_requested;
extern atomic_t<u64> g_pipeline_cache_flush_generation;
extern atomic_t<recording_mode> g_recording_mode;
// android/src/ps3k-core.cpp: Cardboard VR, packed (see _ps3k_setCardboardVr)
extern atomic_t<u32> g_cardboard_vr;

namespace vk
{
	// Set in swapchain.cpp: whether the WSI images can be read back (TRANSFER_SRC).
	extern bool g_swapchain_transfer_src;
}

namespace
{
	VkFormat RSX_display_format_to_vk_format(u8 format)
	{
		switch (format)
		{
		default:
			rsx_log.error("Unhandled video output format 0x%x", static_cast<s32>(format));
			[[fallthrough]];
		case CELL_VIDEO_OUT_BUFFER_COLOR_FORMAT_X8R8G8B8:
			return VK_FORMAT_B8G8R8A8_UNORM;
		case CELL_VIDEO_OUT_BUFFER_COLOR_FORMAT_X8B8G8R8:
			return VK_FORMAT_R8G8B8A8_UNORM;
		case CELL_VIDEO_OUT_BUFFER_COLOR_FORMAT_R16G16B16X16_FLOAT:
			return VK_FORMAT_R16G16B16A16_SFLOAT;
		}
	}
}

void VKGSRender::zerofg_update_authority()
{
#if defined(ANDROID)
	const bool wanted = zerofg_wanted();
	VKZeroFG::SetUserSettings(wanted, zerofg_multiplier());

	auto* wsi = dynamic_cast<vk::swapchain_WSI*>(m_swapchain.get());
	if (!wsi || swapchain_unavailable || m_zerofg_handoff_reinit)
	{
		// A rebuild is under way; reinitialize_swapchain deals with ZeroFG's side of it.
		return;
	}

	// ARMSX3: ZeroFG's device B exists only while ZeroFG is on. Switched on in game, it comes up here, before
	// the swapchain is rebuilt for it below. Switched off, it goes once the window is this renderer's again:
	// the swapchain rebuilt without ZeroFG and nothing connected, so no frame of this or an earlier flip
	// still feeds it (the release also waits for this device to go idle).
	if (wanted)
	{
		VKZeroFG::BringUpForSetting();
	}
	else if (m_swapchain_zerofg == wanted && !wsi->is_offscreen() && !VKZeroFG::Connected())
	{
		VKZeroFG::ReleaseForSetting();
	}

	if (m_swapchain_zerofg != wanted)
	{
		// ZeroFG was switched on or off in game, and the swapchain was built for the other state: its
		// images lack TRANSFER_SRC when built with ZeroFG off, so nothing could be captured (this is
		// why switching it back on never armed). ZeroFG leaves the window first, then the swapchain is
		// rebuilt (reinitialize_swapchain sets m_swapchain_zerofg); the next flip offers the window again.
		if (VKZeroFG::Connected())
		{
			VKZeroFG::DisconnectSurface();
		}

		if (wsi->is_offscreen())
		{
			wsi->set_offscreen(false);
		}

		swapchain_unavailable = true;
		return;
	}

	const bool failed = VKZeroFG::ReconnectRequested();

	if (failed || (VKZeroFG::Connected() && (!wanted || VKZeroFG::ModeChanged() || VKZeroFG::CaptureChanged())))
	{
		// The presenter gave the window back, or ZeroFG was switched off (or to another engine) in
		// game, or the output path changed what kind of frame it gets (CaptureChanged: a new connection
		// generates at the new kind's size): take it off the window, and give this renderer a real
		// swapchain on the surface again. CanConnect offers the window again on a later flip.
		if (failed)
		{
			VKZeroFG::FailOpen();
		}
		else
		{
			VKZeroFG::DisconnectSurface();
		}

		if (wsi->is_offscreen())
		{
			wsi->set_offscreen(false);
			swapchain_unavailable = true;
		}
	}
	else if (!wsi->is_offscreen() && wanted && VKZeroFG::CanConnect() &&
		(m_swapchain->supports_automatic_wm_reports() ||
			(m_swapchain_dims.width == m_frame->client_width() + 0u &&
				m_swapchain_dims.height == m_frame->client_height() + 0u)))
	{
		// Only on a swapchain that matches the window. Right after a rotation the window has its new
		// size but the swapchain still has the old one (the size check in flip, below this call,
		// rebuilds it): connected then, the presenter took the old size, the game's next frames did
		// not fit it (invalid_geometry), and it gave the window back, one of its three fail-opens.
		VKZeroFG::OutputSurface output;
		output.window = std::get<ANativeWindow*>(m_frame->handle());
		output.surface = wsi->get_surface();
		output.width = m_swapchain->get_width();
		output.height = m_swapchain->get_height();
		output.format = m_swapchain->get_surface_format();
		VKZeroFG::ConnectSurface(output);
	}
	else if (!wsi->is_offscreen() && VKZeroFG::OwnsOutput() && VKZeroFG::MainSurfaceHandoffPending())
	{
		// The swapchain goes, the surface stays for ZeroFG's presenter. Rebuilt as offscreen images
		// by reinitialize_swapchain (which drains the device first); ZeroFG is told once that is done.
		wsi->set_offscreen(true);
		m_zerofg_handoff_reinit = true;
		swapchain_unavailable = true;
	}
#endif
}

bool VKGSRender::reinitialize_swapchain()
{
	// Never rebuild a swapchain on a lost device.
	//
	// Guarded at the function rather than at its three call sites, because enumerating call sites
	// is how the previous two attempts at this missed one.
	//
	// Measured on the Odin 3: with the waits latched but this unguarded, the latch fired, flip()
	// carried on, vkAcquireNextImageKHR returned VK_ERROR_OUT_OF_DATE_KHR, and the recreate path
	// ran against the dead device. libvulkan logged "getting images for non-active swapchain
	// 0x6f1dfaf8d0" twice and scudo then aborted the process with "corrupted chunk header at
	// address 0x200006f1dfaf8d0" -- the same swapchain pointer -- inside rsx::thread. So the
	// recreate attempt is not merely futile here, it corrupts the heap and turns a recoverable
	// stop into SIGABRT.
	if (g_gpu_device_lost)
	{
		return false;
	}

	// Пересоздание, пока ZeroFG держит окно (изменение размера, поворот, новое окно): его показ идёт на
	// поверхности, вокруг которой это пересоздаёт, поэтому он уходит первым, а рендерер возвращается к
	// настоящему swapchain. Следующий flip снова предлагает окно (zerofg_update_authority). Сама
	// передача окна тоже пересоздание, но такое, что должно кончиться внеэкранным.
	if (auto* zerofg_wsi = dynamic_cast<vk::swapchain_WSI*>(m_swapchain.get());
		zerofg_wsi && zerofg_wsi->is_offscreen() && !m_zerofg_handoff_reinit)
	{
		VKZeroFG::DisconnectSurface();
		zerofg_wsi->set_offscreen(false);

		// Внеэкранные образы не узнают, что окно заменили; настоящий swapchain узнаёт сбоем, и к тому
		// времени пересоздавать нужно поверхность.
		if (m_display_epoch != m_frame->display_epoch())
		{
			m_surface_lost = true;
		}
	}

	if (m_surface_lost)
	{
		// ZeroFG мог остаться на поверхности, которую сейчас уничтожат.
		VKZeroFG::DisconnectSurface();

		// Not while the emulator is stopping. Leaving a game closes its screen, so Android destroys
		// the window while the renderer is still drawing its last frames, and the surface is lost
		// mid-stop. handle() cannot wait for a new window then and hands back the one it already
		// had, which is the window being destroyed: building a surface on it failed with
		// VK_ERROR_NATIVE_WINDOW_IN_USE_KHR, a fatal error, on every exit that hit this window.
		// Seen on an Odin 3 and in issue #180 (Galaxy S25 Ultra): "surface event 2", "Stopping
		// emulator...", then the fatal in make_WSI_surface. Nothing is shown again once stopping.
		if (Emu.IsStopped())
		{
			swapchain_unavailable = true;
			return false;
		}

		// handle() blocks until the app hands us a live native window again, so
		// this parks here for as long as the user is away and resumes the moment
		// they come back.
		if (auto* wsi = dynamic_cast<vk::swapchain_WSI*>(m_swapchain.get()))
		{
			const display_handle_t window = m_frame->handle();

			// The same case, starting while handle() waited.
			if (Emu.IsStopped())
			{
				swapchain_unavailable = true;
				return false;
			}

			rsx_log.warning("Surface was lost; rebuilding it from the current native window.");

			// ORDER MATTERS. The swapchain has to be destroyed before the surface
			// it was built from -- Vulkan forbids destroying a surface that a live
			// swapchain still references, and doing it the other way round faulted
			// inside the driver on the very next present.
			wsi->destroy_swapchain_only();
			wsi->replace_surface(m_instance.recreate_surface(window));
		}

		// A NEW surface is new state, so the SUBOPTIMAL latch from the old one must not carry
		// over. m_suboptimal_handled_at is set once when a rebuild is attempted at a given width
		// and was never cleared anywhere, so after the window was destroyed and recreated -- which
		// Android does routinely -- the recovery stayed disarmed at that width for the rest of the
		// process. The swapchain then sat SUBOPTIMAL forever and the picture never came back,
		// which is why rotating the device "fixed" it: rotating changes the width.
		//
		// Cleared here and not in the general rebuild path below, because the latch still has to
		// stop a rebuild that changes nothing from repeating every frame.
		m_suboptimal_handled_at = 0;

		m_surface_lost = false;
	}

	m_swapchain_dims.width = m_frame->client_width();
	m_swapchain_dims.height = m_frame->client_height();
	m_display_epoch = m_frame->display_epoch();

	// A genuine rebuild re-arms the SUBOPTIMAL handling above: the latch exists to stop a rebuild
	// that changes nothing from repeating, not to disable the signal for the rest of the session.
	m_suboptimal_present_count = 0;

	// Reject requests to acquire new swapchain if the window is minimized
	// The NVIDIA driver will spam VK_ERROR_OUT_OF_DATE_KHR if you try to acquire an image from the swapchain and the window is minimized
	// However, any attempt to actually renew the swapchain will crash the driver with VK_ERROR_DEVICE_LOST while the window is in this state
	if (m_swapchain_dims.width == 0 || m_swapchain_dims.height == 0)
	{
		swapchain_unavailable = true;
		return false;
	}

	// NOTE: This operation will create a hard sync point
	if (rsx::prof::enabled()) [[unlikely]] rsx::prof::g_flush_sites[12]++; close_and_submit_command_buffer();
	m_current_command_buffer->reset();
	m_current_command_buffer->begin();

	for (auto &ctx : m_frame_context_storage)
	{
		if (ctx.present_image == umax)
			continue;

		// Release present image by presenting it
		frame_context_cleanup(&ctx);
	}

	// NOTE: frame_context_cleanup alters the queued_frames structure.
	while (!m_queued_frames.empty())
	{
		auto& frame = m_queued_frames.front();
		if (!frame->swap_command_buffer)
		{
			// Drop it
			m_queued_frames.pop_front();
			continue;
		}

		frame_context_cleanup(frame);
	}
	ensure(m_queued_frames.empty());

	// Discard the current upscaling pipeline if any
	m_upscaler.reset();

	// P3FG images were made for the old swapchain; they are made again on the next frame
	vk::P3FG::destroy();

	// Drain all the queues
	vkDeviceWaitIdle(*m_device);

	// Clean the FBO caches
	for (u32 i = 0; i < m_swapchain->get_swap_image_count(); ++i)
	{
		vk::remove_framebuffers_with_image(m_swapchain->get_image(i));
	}

	// The upright frame of a turned swapchain is shaped for that swapchain (see flip()); the next
	// turned flip makes one for the new one. The queues are idle, so it can go now.
	if (m_prerotation_frame)
	{
		vk::remove_framebuffers_with_image(m_prerotation_frame->value);
		m_prerotation_frame.reset();
	}

	// Reset frame context storage
	for (auto& ctx : m_frame_context_storage)
	{
		ctx.destroy(*m_device);
	}
	m_current_frame = nullptr;
	m_max_async_frames = 0;
	m_current_queue_index = 0;
	m_frame_context_storage.clear();

	m_swapchain_zerofg = zerofg_wanted();
	m_swapchain_prerotation = !g_cfg.video.disable_swapchain_prerotation;

	// Rebuild swapchain. Old swapchain destruction is handled by the init_swapchain call
	if (!m_swapchain->init(m_swapchain_dims.width, m_swapchain_dims.height))
	{
		rsx_log.warning("Swapchain initialization failed. Request ignored [%dx%d]", m_swapchain_dims.width, m_swapchain_dims.height);
		swapchain_unavailable = true;

		if (m_zerofg_handoff_reinit)
		{
			// Внеэкранные образы не удалось создать: ZeroFG уходит, повтор строит настоящий swapchain.
			m_zerofg_handoff_reinit = false;
			VKZeroFG::DisconnectSurface();

			if (auto* zerofg_wsi = dynamic_cast<vk::swapchain_WSI*>(m_swapchain.get()))
			{
				zerofg_wsi->set_offscreen(false);
			}
		}

		// Distinguish "no usable window right now" from "the VkSurfaceKHR is dead". Retrying
		// against a dead surface queries the same dead handle forever; the block at the top of
		// this function is what rebuilds it, and it only runs when this flag is set.
		if (auto* wsi = dynamic_cast<vk::swapchain_WSI*>(m_swapchain.get());
			wsi && wsi->surface_is_lost())
		{
			m_surface_lost = true;
		}

		return false;
	}

	// Adopt the size the swapchain came back with. The WSI backend prefers the surface's
	// currentExtent over the requested one, and every platform that reports an extent will
	// therefore hand back something we did not ask for the moment the window changes shape.
	//
	// m_swapchain_dims is not just bookkeeping: it sizes the framebuffer that the swapchain
	// image is attached to, and the present blit region. Leaving the requested value in it
	// draws a frame of one size into images of another, which on Android rotation is a
	// screenful of garbage that never recovers -- the mismatch is also what the resize check
	// in flip() compares against, so it re-confirms the stale size forever.
	if (m_swapchain->get_width() != m_swapchain_dims.width ||
		m_swapchain->get_height() != m_swapchain_dims.height)
	{
		rsx_log.notice("Swapchain: surface returned %dx%d for a %dx%d request.",
			m_swapchain->get_width(), m_swapchain->get_height(), m_swapchain_dims.width, m_swapchain_dims.height);

		m_swapchain_dims.width = m_swapchain->get_width();
		m_swapchain_dims.height = m_swapchain->get_height();
	}

	// Re-initialize CPU frame contexts
	m_max_async_frames = m_swapchain->get_swap_image_count();
	m_frame_context_storage.resize(m_max_async_frames);
	for (auto& ctx : m_frame_context_storage)
	{
		ctx.init(*m_device);
	}
	m_current_queue_index = 0;
	m_current_frame = &m_frame_context_storage[0];

	// Prepare new swapchain images for use.
	//
	// Headless only -- see the identical block in VKGSRender::on_init_thread for why touching
	// un-acquired WSI images is a spec violation. flip() starts every acquired image at
	// UNDEFINED, so nothing downstream needs these images pre-transitioned.
	if (m_swapchain->is_headless())
	{
		for (u32 i = 0; i < m_swapchain->get_swap_image_count(); ++i)
		{
			const auto target_layout = m_swapchain->get_optimal_present_layout();
			const auto target_image = m_swapchain->get_image(i);
			VkClearColorValue clear_color{};
			VkImageSubresourceRange range = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};

			vk::change_image_layout(*m_current_command_buffer, target_image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, range);
			vkCmdClearColorImage(*m_current_command_buffer, target_image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &clear_color, 1, &range);
			vk::change_image_layout(*m_current_command_buffer, target_image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, target_layout, range);
		}
	}

	// Will have to block until rendering is completed
	vk::fence resize_fence(*m_device);

	// Flush the command buffer
	if (rsx::prof::enabled()) [[unlikely]] rsx::prof::g_flush_sites[13]++; close_and_submit_command_buffer(&resize_fence);
	vk::wait_for_fence(&resize_fence);

	m_current_command_buffer->reset();
	m_current_command_buffer->begin();

	swapchain_unavailable = false;
	should_reinitialize_swapchain = false;
	m_vsync_mode = g_cfg.video.vsync;

	if (m_zerofg_handoff_reinit)
	{
		// Окно свободно от swapchain этого рендерера: его берёт показ ZeroFG.
		m_zerofg_handoff_reinit = false;

		if (m_swapchain->is_offscreen())
		{
			VKZeroFG::MainSurfaceReleasedByA();
		}
	}

	return true;
}

void VKGSRender::on_fifo_idle()
{
}

void VKGSRender::present(vk::frame_context_t *ctx, bool lock_queue)
{
	// Both of these are torn down by frame_context_cleanup, and frame generation's deferred
	// present is the one caller that can hold a context across the throttle that reclaims them.
	// The reclaim itself is prevented in advance_queued_frames, but a present owed by a context
	// that has already been recycled must not take the RSX thread down with it -- dropping the
	// present costs one frame on screen, and says so.
	if (ctx->present_image == umax || !ctx->swap_command_buffer)
	{
		rsx_log.error("Present requested for a frame context that was already retired; dropping it.");
		return;
	}

	// Partial CS flush
	ps3k_rsx_phase("present: flush swap command buffer");
	ctx->swap_command_buffer->flush();

	if (!swapchain_unavailable)
	{
		// A present frame generation held back goes out mid-frame, while the offloader may be
		// submitting the next frame's work to this same queue, so it takes the lock the queue's
		// other users take. Only after the flush above: that can wait on the offloader, and the
		// offloader on this lock.
		ps3k_rsx_phase("present: global submit lock");
		if (lock_queue) vk::acquire_global_submit_lock();
		ps3k_rsx_phase("present: vkQueuePresentKHR");
		const VkResult present_result = m_swapchain->present(ctx->present_wait_semaphore, ctx->present_image);
		if (lock_queue) vk::release_global_submit_lock();
		ps3k_rsx_phase("present: done");
		g_android_presented_frames.fetch_add(1, std::memory_order_relaxed);

		switch (VkResult error = present_result)
		{
		case VK_SUCCESS:
			m_suboptimal_present_count = 0;
			break;
		case VK_SUBOPTIMAL_KHR:
#ifndef ANDROID
			should_reinitialize_swapchain = true;
#else
			// Android used to drop this signal entirely, which left no way back from a swapchain
			// the surface has outgrown.
			//
			// SUBOPTIMAL is what the driver reports when the swapchain no longer suits the surface
			// -- most often because its preTransform (forced to IDENTITY when the surface supports
			// it, see swapchain.cpp) disagrees with a currentTransform that has since rotated.
			// Opening a game the moment the app starts is how that happens: the swapchain is built
			// while the surface is still portrait and the landscape surface arrives a second later.
			// With this ignored, the only remaining recovery was VK_ERROR_OUT_OF_DATE_KHR, which is
			// what a MANUAL orientation change produces -- hence a black picture that the user could
			// only fix by rotating the device.
			//
			// It was ignored for a reason, though: some Android drivers report SUBOPTIMAL as a
			// standing condition, and rebuilding the swapchain on every frame that reports it would
			// be far worse than the problem. So act on it only once it has persisted, and only once
			// per surface size -- a rebuild that does not clear the condition must not be retried
			// forever.
			// Turning the device from one landscape to the other keeps the size, so nothing else
			// rebuilds for it, and a swapchain pre-rotated for the old turn leaves the compositor
			// turning every frame again. Rebuild for the new turn at once. Asked only while
			// pre-rotation is allowed; a turn it does not apply (270, see swapchain.cpp) was what the
			// surface asked for at build time too, so it does not read as a change.
			if (m_swapchain_prerotation && m_swapchain->surface_rotation_changed())
			{
				rsx_log.notice("Swapchain: the surface turned; rebuilding the swapchain for its new rotation.");
				m_suboptimal_present_count = 0;
				should_reinitialize_swapchain = true;
				break;
			}

			if (++m_suboptimal_present_count > 8 && m_suboptimal_handled_at != m_swapchain_dims.width)
			{
				m_suboptimal_handled_at = m_swapchain_dims.width;
				m_suboptimal_present_count = 0;
				should_reinitialize_swapchain = true;

				rsx_log.warning("Swapchain reported SUBOPTIMAL persistently at %ux%u; rebuilding.",
					m_swapchain_dims.width, m_swapchain_dims.height);
			}
#endif
			break;
		case VK_ERROR_OUT_OF_DATE_KHR:
			swapchain_unavailable = true;
			break;
		case VK_ERROR_SURFACE_LOST_KHR:
			// See the acquire path: the window went away, so the surface has to be
			// rebuilt before the swapchain can be.
			swapchain_unavailable = true;
			m_surface_lost = true;
			break;
		case VK_ERROR_DEVICE_LOST:
			// Terminal. Not something a new swapchain can fix.
			//
			// This used to fall into the default below and be treated as a 3rd-party-injector
			// problem worth recovering from, so a lost device was answered by building a swapchain
			// on it. Every call after the loss is undefined, so what actually followed was a burst
			// of "CB chain has run out of free entries!" and then a fatal DEVICE_LOST from
			// wait_for_event ten milliseconds later -- at a site with no connection to the present
			// that really lost the device. That misattribution sent a long investigation after the
			// command buffer chain, which was only ever a symptom of driving a dead device.
			//
			// Reported here instead, where the loss is actually observed. The acquire path already
			// does this by falling through to die_with_error; this makes present agree with it.
			//
			// die_with_error no longer kills the RSX thread: it marks the device lost and either
			// lets the core replace the renderer or, when that is not allowed, latches a clean stop.
			// The frame is abandoned either way.
			vk::die_with_error(error);
			break;
		default:
			// Other errors not part of rpcs3. This can be caused by 3rd party injectors with bad code, of which we have no control over.
			// Let the application attempt to recover instead of crashing outright.
			rsx_log.error("VkPresent returned unexpected error code %lld. Will attempt to recreate the swapchain. Please disable 3rd party injector tools.", static_cast<s64>(error));
			swapchain_unavailable = true;
			break;
		}
	}

	// Presentation image released; reset value
	ctx->present_image = -1;
}

void VKGSRender::advance_queued_frames()
{
	// Reclaiming finished frames happens in the throttle below, not here. This call pokes the
	// oldest frame's fence, and a poke blocks on this driver, so running it before the frame's
	// own bookkeeping just moved the same GPU sync a few lines earlier.

	// Run video memory balancer
	m_device->rebalance_memory_type_usage();
	vk::vmm_check_memory_usage();
#ifdef __APPLE__
	enforce_texture_cache_quota();
#endif

	if (const auto resources = res())
	{
		// Surface storage is double buffered and should be safe to tag on frame boundary
		resources->surface_cache.trim(*m_current_command_buffer, vk::vmm_determine_memory_load_severity());

		// Texture cache is also double buffered to prevent use-after-free
		resources->texture_cache.on_frame_end();
	}
	m_samplers_dirty.store(true);

	vk::remove_unused_framebuffers();

	if (const auto resources = res())
	{
		resources->vertex_cache->purge();
	}
	m_current_frame->tag_frame_end();

	// Throttle here rather than by accident.
	//
	// The queue used to stay at one entry because the poll above blocked until the oldest
	// frame had finished, so the pipeline was bounded by never actually having one. Now that
	// the poll returns honestly, frames accumulate until the GPU retires them, and the
	// rotation below would eventually hand out a context that is still in flight.
	//
	// Wait only when the pipeline is genuinely full, which is the one moment a wait is worth
	// what it costs. It is charged to swap_wait, so what used to hide in a status query is
	// now visible as the frame pacing it always was.
	//
	// One below the context count, not equal to it. The queue and the rotation below advance
	// in the same order, so the frame this retires is the one the rotation is about to hand
	// out. Allowing the full count would hand out a context that is still in flight and push
	// every frame down the single aux context borrow path, which has room for one such frame
	// and an ensure() waiting for the second.
	// Pipelining costs memory: a second frame in flight means a second frame's resources are
	// alive before anything retires them. That is worth it at rest and not worth a fatal
	// VK_ERROR_OUT_OF_DEVICE_MEMORY, which on this GPU means system memory, shared with
	// everything else on a handheld. Under pressure, fall back to the single frame this used
	// to run with: slower, and slower is recoverable.
#ifdef __APPLE__
	// VMA pressure only: iOS headroom pressure already evicts caches every flip
	const u32 depth_limit = (vk::vmm_determine_memory_load_severity(false) > rsx::problem_severity::low)
#else
	const u32 depth_limit = (vk::vmm_determine_memory_load_severity() > rsx::problem_severity::low)
#endif
		? 2u
		: std::max(m_max_async_frames, 2u);

	const u32 max_frames_in_flight = depth_limit - 1u;

	while (m_queued_frames.size() >= max_frames_in_flight)
	{
		auto frame = m_queued_frames.front();

		if (!frame->swap_command_buffer)
		{
			m_queued_frames.pop_front();
			continue;
		}

		frame_context_cleanup(frame);
	}

	m_queued_frames.push_back(m_current_frame);
	ensure(m_queued_frames.size() <= m_max_async_frames);

	m_current_queue_index = (m_current_queue_index + 1) % m_max_async_frames;
	m_current_frame = &m_frame_context_storage[m_current_queue_index];
	m_current_frame->flags |= frame_context_state::dirty;

	vk::advance_frame_counter();
}

void VKGSRender::queue_swap_request()
{
	ensure(!m_current_frame->swap_command_buffer);
	m_current_frame->swap_command_buffer = m_current_command_buffer;

	if (m_swapchain->is_headless())
	{
		m_swapchain->end_frame(*m_current_command_buffer, m_current_frame->present_image);
		if (rsx::prof::enabled()) [[unlikely]] rsx::prof::g_flush_sites[14]++; close_and_submit_command_buffer();
	}
	else if (m_swapchain->is_offscreen())
	{
		// Окно у ZeroFG. Ничего не получено от показывающего движка, ждать и сигналить семафор нечего;
		// кадр закрывает только собственный fence.
		if (rsx::prof::enabled()) [[unlikely]] rsx::prof::g_flush_sites[14]++; close_and_submit_command_buffer();
	}
	else
	{
		if (rsx::prof::enabled()) [[unlikely]] rsx::prof::g_flush_sites[15]++; close_and_submit_command_buffer(nullptr,
			m_current_frame->acquire_signal_semaphore,
			m_current_frame->present_wait_semaphore,
			VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT);
	}

	if (m_zerofg_captured)
	{
		// ZeroFG копирует кадр из промежуточного образа отдельной отправкой на этой же очереди «после
		// кадра». При многопоточном RSX отправка этого кадра может ещё лежать у offloader, поэтому сначала
		// ждём, пока она дойдёт до очереди (present() делает то же перед показом). ZeroFG берёт
		// блокировку, которую остальные берут вокруг своих отправок, только на отправку: публикация
		// может ждать буферы ZeroFG (обратное давление источника), и держать при этом должен только
		// этот поток, а не каждый, кто отправляет.
		m_zerofg_captured = false;
		m_current_frame->swap_command_buffer->flush();
		VKZeroFG::PublishCapturedFrame();
	}

	// Set up a present request for this frame as well
	present(m_current_frame);

	// Grab next cb in line and make it usable
	m_current_command_buffer = m_primary_cb_list.next();
	m_current_command_buffer->reset();
	m_current_command_buffer->begin();

	// Open the frame region here, on the path every frame actually takes.
	//
	// It was only opened at device init and in flush_command_queue, and this title triggers
	// flush_command_queue about zero times a frame, so the region opened once at boot, closed
	// on the first submit and never reopened. Everything downstream depends on it: the slot's
	// query range is reset when this region opens, the ring only advances once a slot has a
	// completed region in it, and collection refuses a slot that was never reset. So the timer
	// reported nothing at all for the whole session while looking perfectly healthy.
	vk::get_gpu_timer().begin(*m_current_command_buffer, vk::gpu_timer::region::frame);

	// Restart CPU pass numbering HERE, where the GPU timer's slot actually rotates, so an
	// ordinal names the same pass on both sides. It used to reset in tick_frame, which runs
	// from on_frame_end -- before flip -- while flip's own overlay and calibration passes went
	// on incrementing it and were dropped GPU-side. The CPU ordinal therefore ran ahead by the
	// number of present-path passes and the two by-pass tables described different passes.
	//
	// This site rather than next_frame(): queue_swap_request has one call site, so the mid-frame
	// flush_command_queue reopen cannot falsely restart numbering, and flip's passes land after
	// the reset where they belong rather than taking ordinals 0..k-1.
	rsx::prof::g_pass_ordinal = umax;

	// Set up new pointers for the next frame
	advance_queued_frames();
}

void VKGSRender::frame_context_cleanup(vk::frame_context_t *ctx)
{
	ensure(ctx->swap_command_buffer);

	if (rsx::prof::enabled()) [[unlikely]] rsx::prof::g_frame_cleanups++;

	// Perform hard swap here
	{
		// Split from the reclaim below because the two mean opposite things: time here is the
		// RSX thread blocked on the GPU, time below is the RSX thread doing CPU work. Both
		// were unscoped and landed in whatever called this.
		RSX_PROF_SCOPE(swap_wait);

		if (ctx->swap_command_buffer->wait(FRAME_PRESENT_TIMEOUT) != VK_SUCCESS)
		{
			// Lost surface/device, release swapchain
			swapchain_unavailable = true;
		}

	}

	// Resource cleanup.
	{
		RSX_PROF_SCOPE(res_trim);

		const auto overlay_manager = RSX(m_ctx)->overlay_manager();
		if (overlay_manager && overlay_manager->has_dirty())
		{
			auto ui_renderer = vk::get_overlay_pass<vk::ui_overlay_renderer>();
			overlay_manager->lock_shared();

			std::vector<u32> uids_to_dispose;
			uids_to_dispose.reserve(overlay_manager->get_dirty().size());

			for (const auto& view : overlay_manager->get_dirty())
			{
				ui_renderer->remove_temp_resources(view->uid);
				uids_to_dispose.push_back(view->uid);
			}

			overlay_manager->unlock_shared();
			overlay_manager->dispose(uids_to_dispose);
		}

		vk::get_resource_manager()->trim();

		vk::reset_global_resources();

		if (ctx->last_frame_sync_time > m_last_heap_sync_time)
		{
			m_last_heap_sync_time = ctx->last_frame_sync_time;

			// Heap cleanup; deallocates memory consumed by the frame if it is still held
			vk::data_heap_manager::restore_snapshot(ctx->heap_snapshot, ctx->heap_snapshot_id);
		}
	}

	ctx->swap_command_buffer = nullptr;

	// Remove from queued list
	while (!m_queued_frames.empty())
	{
		auto frame = m_queued_frames.front();
		m_queued_frames.pop_front();

		if (frame == ctx)
		{
			break;
		}
	}

	vk::advance_completed_frame_counter();
}

vk::viewable_image* VKGSRender::get_present_source(/* inout */ vk::present_surface_info* info, const rsx::avconf& avconfig)
{
	vk::viewable_image* image_to_flip = nullptr;

	// @FIXME: This entire function needs to be rewritten to go through the texture cache's "upload_texture" routine.
	// That method is not a 1:1 replacement due to handling of insets that is done differently here.

	// Check the surface store first
	const auto format_bpp = rsx::get_format_block_size_in_bytes(info->format);
	const auto overlap_info = res()->surface_cache.get_merged_texture_memory_region(*m_current_command_buffer,
		info->address, info->width, info->height, info->pitch, format_bpp, rsx::surface_access::transfer_read);

	if (m_frame_dump.take_final) [[unlikely]]
	{
		// Frame dump: what the image shown is assembled from, since a wrong piece here is its own bug.
		fmt::append(m_frame_dump.index, "The final image is display buffer 0x%x, %ux%u, pitch %u, format %d, from %u surface(s):\n",
			info->address, info->width, info->height, info->pitch, static_cast<int>(info->format), static_cast<u32>(overlap_info.size()));

		for (const auto& section : overlap_info)
		{
			const auto rtt = vk::as_rtt(section.surface);
			fmt::append(m_frame_dump.index, "  surface 0x%x, %ux%u%s%s%s, from [%u,%u %ux%u] to [%u,%u %ux%u]\n",
				rtt->base_addr, rtt->get_surface_width<rsx::surface_metrics::samples>(), rtt->get_surface_height<rsx::surface_metrics::samples>(),
				section.is_depth ? ", depth" : "", section.is_clipped ? ", clipped" : "", section.is_reloaded ? ", reloaded" : "",
				section.src_area.x, section.src_area.y, section.src_area.width, section.src_area.height,
				section.dst_area.x, section.dst_area.y, section.dst_area.width, section.dst_area.height);
		}
	}

	if (!overlap_info.empty())
	{
		const auto& section = overlap_info.back();
		auto surface = vk::as_rtt(section.surface);
		bool viable = false;

		if (section.base_address >= info->address)
		{
			const auto surface_width = surface->get_surface_width<rsx::surface_metrics::samples>();
			const auto surface_height = surface->get_surface_height<rsx::surface_metrics::samples>();

			if (section.base_address == info->address)
			{
				// Check for fit or crop
				viable = (surface_width >= info->width && surface_height >= info->height);
			}
			else
			{
				// Check for borders and letterboxing
				const u32 inset_offset = section.base_address - info->address;
				const u32 inset_y = inset_offset / info->pitch;
				const u32 inset_x = (inset_offset % info->pitch) / format_bpp;

				const u32 full_width = surface_width + inset_x + inset_x;
				const u32 full_height = surface_height + inset_y + inset_y;

				viable = (full_width == info->width && full_height == info->height);
			}

			if (viable)
			{
				image_to_flip = section.surface->get_surface(rsx::surface_access::transfer_read);

				std::tie(info->width, info->height) = rsx::apply_resolution_scale<true>(
					RSX(m_ctx)->resolution_scaling_config,
					std::min(surface_width, info->width),
					std::min(surface_height, info->height));
			}
		}
	}
	else if (auto surface = res()->texture_cache.find_texture_from_dimensions<true>(info->address, info->format);
			 surface && surface->get_width() >= info->width && surface->get_height() >= info->height)
	{
		// Hack - this should be the first location to check for output
		// The render might have been done offscreen or in software and a blit used to display
		image_to_flip = dynamic_cast<vk::viewable_image*>(surface->get_raw_texture());
	}

	// The correct output format is determined by the AV configuration set in CellVideoOutConfigure by the game.
	// 99.9% of the time, this will match the backbuffer fbo format used in rendering/compositing the output.
	// But in some cases, let's just say some devs are creative.
	const auto expected_format = RSX_display_format_to_vk_format(avconfig.format);

	if (!image_to_flip) [[ unlikely ]]
	{
		// Read from cell
		const auto range = utils::address_range32::start_length(info->address, info->pitch * info->height);
		const u32  lookup_mask = rsx::texture_upload_context::blit_engine_dst | rsx::texture_upload_context::framebuffer_storage;
		const auto overlap = res()->texture_cache.find_texture_from_range<true>(range, 0, lookup_mask);

		for (const auto & section : overlap)
		{
			if (!section->is_synchronized())
			{
				section->copy_texture(*m_current_command_buffer, true);
			}
		}

		if (m_current_command_buffer->flags & vk::command_buffer::cb_has_dma_transfer)
		{
			// Submit for processing to lower hard fault penalty
			if (rsx::prof::enabled()) [[unlikely]] rsx::prof::g_flush_sites[16]++; flush_command_queue();
		}

		res()->texture_cache.invalidate_range(*m_current_command_buffer, range, rsx::invalidation_cause::read);
		image_to_flip = res()->texture_cache.upload_image_simple(*m_current_command_buffer, expected_format, info->address, info->width, info->height, info->pitch);
	}
	else if (image_to_flip->format() != expected_format)
	{
		// Devs are being creative. Force-cast this to the proper pixel layout.
		auto dst_img = res()->texture_cache.create_temporary_subresource_storage(
			RSX_FORMAT_CLASS_COLOR, expected_format, info->width, info->height, 1, 1, 1,
			VK_IMAGE_TYPE_2D, 0, VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT);

		if (dst_img)
		{
			const areai src_rect = { 0, 0, static_cast<int>(info->width), static_cast<int>(info->height) };
			const areai dst_rect = src_rect;

			dst_img->change_layout(*m_current_command_buffer, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);

			if (vk::formats_are_bitcast_compatible(dst_img.get(), image_to_flip))
			{
				vk::copy_image(*m_current_command_buffer, image_to_flip, dst_img.get(), src_rect, dst_rect);
			}
			else
			{
				vk::copy_image_typeless(*m_current_command_buffer, image_to_flip, dst_img.get(), src_rect, dst_rect);
			}

			image_to_flip = dst_img.get();
			res()->texture_cache.dispose_reusable_image(dst_img);
		}
	}

	return image_to_flip;
}

// P3FG: настоящий flip превращается в два показа: сначала сгенерированный кадр между предыдущим и этим,
// затем сам кадр. Пейсинг даёт swapchain (FIFO): каждый показ ждёт своего vblank.
// Пробный проход доходит до получения кадра и ничего не показывает: генерация записывается в текущий
// командный буфер, который уходит вместе с показом сгенерированного кадра.
bool VKGSRender::present_frame(const rsx::display_flip_info_t& info)
{
	if (!p3fg_wanted() || !info.emu_flip || info.skip_frame)
	{
		if (m_p3fg_prev_w)
		{
			vk::P3FG::destroy();
			m_p3fg_output = nullptr;
			m_p3fg_prev_w = m_p3fg_prev_h = 0;
		}

		return present_frame_impl(info);
	}

	m_p3fg_prev_w = 1; // кольцо создаётся при первом кадре; при выключении освобождается выше

	// Пауза, меню, загрузка, провал частоты: между кадрами больше 100 мс интерполировать нечего
	// (движение за такой промежуток не оценить, а показ «середины» выглядел бы рывком назад).
	{
		static std::chrono::steady_clock::time_point s_last_flip{};
		const auto now = std::chrono::steady_clock::now();
		if (s_last_flip.time_since_epoch().count() != 0 && now - s_last_flip > std::chrono::milliseconds(100))
		{
			vk::P3FG::reset();
		}

		s_last_flip = now;
	}
	m_p3fg_phase = p3fg_phase::probe;
	m_p3fg_source = nullptr;
	m_p3fg_output = nullptr;
	m_p3fg_probe_done = false;
	present_frame_impl(info);

	if (m_p3fg_probe_done && m_p3fg_output)
	{
		m_p3fg_phase = p3fg_phase::generated;
		present_frame_impl(info);
	}

	m_p3fg_phase = p3fg_phase::off;
	m_p3fg_output = nullptr;
	m_p3fg_source = nullptr;
	const bool presented = present_frame_impl(info);

	if (const auto line = vk::P3FG::take_stats(); !line.empty())
	{
		rsx_log.notice("%s", line);
	}

	return presented;
}

bool VKGSRender::present_frame_impl(const rsx::display_flip_info_t& info)
{
	ps3k_rsx_phase("flip: begin");
	if (m_device->is_lost())
	{
		// A lost device presents nothing. The core replaces the renderer.
		return false;
	}

	// Serviced before the swapchain checks below, so it also runs while the surface is gone
	// (the app was just sent to the background and the frame will not be presented).
	if (g_flush_pipeline_cache_requested.exchange(false)) [[unlikely]]
	{
		m_device->flush_pipeline_cache();
		g_pipeline_cache_flush_generation++;
	}

	if (!info.emu_flip)
	{
		// Native UI flips are requested from the local task. Submit outstanding work first.
		if (rsx::prof::enabled()) [[unlikely]] rsx::prof::g_flush_sites[8]++; flush_command_queue(true);
	}

#ifdef __APPLE__
	if (m_async_skipped_draws)
	{
		rsx_log.notice("vk: %u of %u draws skipped waiting for an async pipeline (tiny fragment program %u, first write to a target %u)",
			m_async_skipped_draws, info.stats.draw_calls, m_async_skipped_tiny, m_async_skipped_first_write);
		m_async_skipped_draws = 0;
		m_async_skipped_tiny = 0;
		m_async_skipped_first_write = 0;
	}

	if (const u32 jobs = vk::g_pipe_compile_stats.jobs.exchange(0); m_program_misses || jobs)
	{
		const u64 job_us = vk::g_pipe_compile_stats.total_us.exchange(0);
		const u64 job_max_us = vk::g_pipe_compile_stats.max_us.exchange(0);
		const u32 job_max_qos = vk::g_pipe_compile_stats.max_qos.exchange(0);

		rsx_log.notice("vk: frame compile time: RSX thread %llu ms in %u missed program loads (max %llu ms), %u built inline (%u tiny, %llu ms, max %llu ms); workers %u pipelines in %llu ms (max %llu ms at QoS 0x%x)",
			m_program_miss_us / 1000, m_program_misses, m_program_miss_max_us / 1000,
			m_program_inline, m_program_inline_tiny, m_program_inline_us / 1000, m_program_inline_max_us / 1000,
			jobs, job_us / 1000, job_max_us / 1000, job_max_qos);

		m_program_misses = 0;
		m_program_miss_us = 0;
		m_program_miss_max_us = 0;
		m_program_inline = 0;
		m_program_inline_tiny = 0;
		m_program_inline_us = 0;
		m_program_inline_max_us = 0;
	}

#endif
	// Frame dumps (VKFrameDump.cpp) start, wait and finish on flips.
	frame_dump_on_flip(info);

	// GPU timing is driven from the flip, the only place that corresponds to a real
	// presented frame. collect() is non-blocking: anything the GPU has not finished is
	// left for a later call rather than waited on.
	if (g_cfg.video.rsx_profiler)
	{
		auto& timer = vk::get_gpu_timer();
		timer.next_frame();
		timer.collect();

		// A collector that harvests nothing prints nothing, which reads exactly like a GPU
		// doing nothing. Say so periodically instead, with enough state to tell which of the
		// collection preconditions is the one not being met.
		if (timer.collected_frames() < 300 && timer.flips() && (timer.flips() % 300) == 0)
		{
			rsx_log.warning("[gpu_timer] no report yet: %s", timer.debug_state());
		}

		if (timer.collected_frames() >= 300)
		{
			const auto ms = timer.per_frame_ms();
			const auto counts = timer.event_counts();
			std::string report = fmt::format("GPU profile over %u frames", timer.collected_frames());

			for (u32 i = 0; i < vk::gpu_timer::region_count; i++)
			{
				if (ms[i] <= 0.0) continue;
				// Worst single frame alongside the mean. A mean of 14ms is equally consistent
				// with a steady 14 and with 250 cheap frames plus 44 expensive ones; only the
				// second is a churn, and only this column separates them.
				fmt::append(report, "\n\t%-14s %7.3f ms/frame  %5.1f events/frame  worst %7.3f ms",
					vk::gpu_timer::name_of(static_cast<vk::gpu_timer::region>(i)), ms[i],
					static_cast<double>(counts[i]) / static_cast<double>(timer.collected_frames()),
					timer.worst_ms(static_cast<vk::gpu_timer::region>(i)));
			}

			// Per-pass, so the draw total stops being a single number that only says "inside
			// render passes". One pass carrying most of it is a target; thirty even ones mean
			// the pass and draw count is the wall.
			if (const auto passes = timer.draw_pass_costs(); !passes.empty())
			{
				std::string list;
				for (u32 i = 0; i < passes.size() && i < 8; i++)
				{
					fmt::append(list, "\n\t  pass #%-3u %7.3f ms/frame  seen %llu",
						passes[i].ordinal, passes[i].ms_per_frame, passes[i].samples);
				}

				fmt::append(report, "\n\tdraw by pass (%u distinct)%s", ::size32(passes), list);
			}

			if (const u64 dropped = timer.dropped_events())
			{
				// Untimed events mean the regions below are an underestimate, so say so
				// rather than let the numbers read as complete.
				fmt::append(report, "\n\t%llu events went untimed (per-frame cap reached)", dropped);
			}

			// The texture cache's own view of the same frames. Readbacks per frame have
			// stayed near seven under load despite the eager copy, and these separate the
			// possible reasons: speculations are copies made before the guest asked, misses
			// are sections faulted on regardless, and unavoidable hard faults are the ones
			// upstream considers unpredictable because they are flush_always.
			if (const auto resources = res())
			{
				fmt::append(report, "\n\ttexture cache   %u flushes, %u misses, %u speculations, %u hard faults (this frame)",
					resources->texture_cache.get_num_flush_requests(),
					resources->texture_cache.get_num_cache_misses(),
					resources->texture_cache.get_num_cache_speculative_writes(),
					resources->texture_cache.get_num_unavoidable_hard_faults());
			}

			rsx_log.success("%s", report);
			timer.reset();
		}
	}

	// ZeroFG (Main Surface Authority): кто держит окно на этом flip. Ниже может потребоваться пересоздание.
	zerofg_update_authority();

	// Check swapchain condition/status
	if (!m_swapchain->supports_automatic_wm_reports())
	{
		if (m_swapchain_dims.width != m_frame->client_width() + 0u ||
			m_swapchain_dims.height != m_frame->client_height() + 0u)
		{
			swapchain_unavailable = true;
		}
	}

	// A replacement window is not a resize, and the size check above cannot see one.
	//
	// Opening a game the instant the app starts swaps the SurfaceView under a swapchain that has
	// already been built, at identical dimensions -- so nothing above fired and the renderer went
	// on presenting into a window that was no longer composited. That is the black screen that
	// "fixed itself" on rotation: rotating changes the size, which is the trigger that did exist.
	if (m_display_epoch != m_frame->display_epoch())
	{
		swapchain_unavailable = true;
	}

	if (m_vsync_mode != g_cfg.video.vsync)
	{
		swapchain_unavailable = true;
	}

	// Pre-rotation is decided when the swapchain is built too (swapchain.cpp): rebuild on a change.
	if (m_swapchain_prerotation != !g_cfg.video.disable_swapchain_prerotation)
	{
		swapchain_unavailable = true;
	}

	if (swapchain_unavailable || should_reinitialize_swapchain)
	{
		// Reinitializing the swapchain is a failable operation. However, not all failures are fatal (e.g minimized window).
		// In the worst case, we can have the driver refuse to create the swapchain while we already deleted the previous one.
		// In such scenarios, we have to retry a few times before giving up as we cannot proceed without a swapchain.
		for (int i = 0; i < 10; ++i)
		{
			if (reinitialize_swapchain() || m_current_frame)
			{
				// If m_current_frame exists, then the initialization failure is non-fatal. Proceed as usual.
				break;
			}

			if (Emu.IsStopped())
			{
				m_frame->flip(m_context);
				return false;
			}

			std::this_thread::sleep_for(100ms);
		}
	}

	m_profiler.start();

	ensure(m_current_frame, "Invalid swapchain setup. Resizing the game window failed.");

	if (m_current_frame == &m_aux_frame_context)
	{
		m_current_frame = &m_frame_context_storage[m_current_queue_index];
		if (m_current_frame->swap_command_buffer)
		{
			// Its possible this flip request is triggered by overlays and the flip queue is in undefined state
			frame_context_cleanup(m_current_frame);
		}

		// Swap aux storage and current frame; aux storage should always be ready for use at all times
		m_current_frame->grab_resources(m_aux_frame_context);
	}
	else if (m_current_frame->swap_command_buffer)
	{
		if (info.stats.draw_calls > 0)
		{
			// This can be 'legal' if the window was being resized and no polling happened because of swapchain_unavailable flag
			rsx_log.error("Possible data corruption on frame context storage detected");
		}

		// There were no draws and back-to-back flips happened
		frame_context_cleanup(m_current_frame);
	}

	if (info.skip_frame || swapchain_unavailable)
	{
		if (!info.skip_frame)
		{
			ensure(swapchain_unavailable);

			// Perform a mini-flip here without invoking present code
			m_current_frame->swap_command_buffer = m_current_command_buffer;
			if (rsx::prof::enabled()) [[unlikely]] rsx::prof::g_flush_sites[17]++; flush_command_queue(true);
			vk::advance_frame_counter();
			frame_context_cleanup(m_current_frame);
		}

		m_frame->flip(m_context);
		return false;
	}

	const auto& display_buffer = m_ctx->display_buffers[info.buffer];
	u32 buffer_width = display_buffer.width;
	u32 buffer_height = display_buffer.height;
	u32 buffer_pitch = display_buffer.pitch;

	u32 av_format;
	const auto& avconfig = g_fxo->get<rsx::avconf>();

	if (!buffer_width)
	{
		buffer_width = avconfig.resolution_x;
		buffer_height = avconfig.resolution_y;
	}

	if (avconfig.state)
	{
		av_format = avconfig.get_compatible_gcm_format();
		if (!buffer_pitch)
			buffer_pitch = buffer_width * avconfig.get_bpp();

		const size2u video_frame_size = avconfig.video_frame_size();
		buffer_width = std::min(buffer_width, video_frame_size.width);
		buffer_height = std::min(buffer_height, video_frame_size.height);
	}
	else
	{
		av_format = CELL_GCM_TEXTURE_A8R8G8B8;
		if (!buffer_pitch)
			buffer_pitch = buffer_width * 4;
	}

	// Scan memory for required data. This is done early to optimize waiting for the driver image acquire below.
	vk::viewable_image* image_to_flip = nullptr;
	vk::viewable_image* image_to_flip2 = nullptr;
	// PS3K Cardboard VR: the game drew both eyes of a stereo pair into the one image_to_flip.
	bool stereo_single_image = false;

	if (res() && info.buffer < m_ctx->display_buffers_count && buffer_width && buffer_height)
	{
		vk::present_surface_info present_info
		{
			.address = rsx::get_address(m_ctx, display_buffer.offset, CELL_GCM_LOCATION_LOCAL),
			.format = av_format,
			.width = buffer_width,
			.height = buffer_height,
			.pitch = buffer_pitch,
			.eye = 0
		};
		image_to_flip = get_present_source(&present_info, avconfig);

		// P3FG, второй проход: показываем сгенерированный кадр вместо настоящего (размеры те же).
		if (m_p3fg_phase == p3fg_phase::generated && m_p3fg_output)
		{
			image_to_flip = m_p3fg_output;
		}

		if (m_frame_dump.take_final) [[unlikely]]
		{
			m_frame_dump.take_final = false;

			if (image_to_flip)
			{
				// Recorded into this frame's commands and written after the frame is submitted. A GPU
				// wait here, between choosing the present source and presenting it, can let a temporary
				// source go while the flip still uses it: the first version of this crashed the RSX
				// thread on its next draw with an invalid layout.
				frame_dump_record({ image_to_flip }, "final", "final image", fmt::format("the image this flip shows (%ux%u)", image_to_flip->width(), image_to_flip->height()));
			}
			else
			{
				m_frame_dump.index += "This flip had no image to show.\n";
			}
		}

		if (avconfig.stereo_enabled) [[unlikely]]
		{
			const auto [unused, min_expected_height] = rsx::apply_resolution_scale<true>(RSX(m_ctx)->resolution_scaling_config, RSX_SURFACE_DIMENSION_IGNORED, buffer_height + 30);
			if (image_to_flip->height() < min_expected_height)
			{
				// Get image for second eye
				const u32 image_offset = (buffer_height + 30) * buffer_pitch + display_buffer.offset;
				present_info.width = buffer_width;
				present_info.height = buffer_height;
				present_info.address = rsx::get_address(m_ctx, image_offset, CELL_GCM_LOCATION_LOCAL);
				present_info.eye = 1;

				image_to_flip2 = get_present_source(&present_info, avconfig);
			}
			else
			{
				// Account for possible insets
				const auto [unused2, scaled_buffer_height] = rsx::apply_resolution_scale<true>(RSX(m_ctx)->resolution_scaling_config, RSX_SURFACE_DIMENSION_IGNORED, buffer_height);
				buffer_height = std::min<u32>(image_to_flip->height() - min_expected_height, scaled_buffer_height);
				stereo_single_image = true;
			}
		}

		buffer_width = present_info.width;
		buffer_height = present_info.height;
	}

	if (m_p3fg_phase == p3fg_phase::probe)
	{
		// P3FG, пробный проход: записываем генерацию и выходим до захвата образа swapchain.
		// Стерео и отсутствие кадра генерацию не получают (результат nullptr).
		if (image_to_flip && !image_to_flip2 && !stereo_single_image && !avconfig.stereo_enabled)
		{
			m_p3fg_output = vk::P3FG::process(*m_current_command_buffer, image_to_flip, buffer_width, buffer_height);
		}

		m_p3fg_source = image_to_flip;
		m_p3fg_probe_done = true;
		return false;
	}

	if (info.emu_flip)
	{
		RSX(m_ctx)->display_ctrl().evaluate_cpu_usage_reduction_limits();
	}

	// Prepare surface for new frame. Set no timeout here so that we wait for the next image if need be
	ensure(m_current_frame->present_image == umax);
	ensure(m_current_frame->swap_command_buffer == nullptr);

	ps3k_rsx_phase("flip: acquire swapchain image");
	u64 timeout = m_swapchain->get_swap_image_count() <= 2? 0ull: 100000000ull;
	// Braced so the scope covers the acquire and nothing else. Declared at function
	// scope it lived until flip() returned, so the bucket was silently charging the
	// whole present path -- overlays, blit, submit -- as swapchain wait.
	{
	rsx::prof::scope acquire_scope{rsx::prof::bucket::present_wait};
	// Bounds THIS flip's acquire loop. m_consecutive_swapchain_rebuild_failures only counts
	// rebuilds that FAIL, and the OUT_OF_DATE arm resets it to 0 and continues whenever a rebuild
	// SUCCEEDS -- so a swapchain that rebuilds cleanly and then immediately reports out-of-date
	// again spins here forever inside one flip(). Measured: 30939 identical acquire warnings in a
	// single capture, which is also enough log volume to stall the emulator on its own.
	u32 acquire_attempts = 0;
	u32 acquire_stall_rebuilds = 0;
	bool acquire_spin_started = false;
	std::chrono::steady_clock::time_point acquire_spin_begin;
	while (VkResult status = m_swapchain->acquire_next_swapchain_image(m_current_frame->acquire_signal_semaphore, timeout, &m_current_frame->present_image))
	{
		switch (status)
		{
		case VK_TIMEOUT:
		case VK_NOT_READY:
		{
			// In some cases, after a fullscreen switch, the driver only allows N-1 images to be acquirable, where N = number of available swap images.
			// This means that any acquired images have to be released
			// before acquireNextImage can return successfully. This is despite the driver reporting 2 swap chain images available
			// This makes fullscreen performance slower than windowed performance as throughput is lowered due to losing one presentable image
			// Found on AMD Crimson 17.7.2


			// Whatever returned from status, this is now a spin
			timeout = 0ull;
			check_present_status();

			// Watchdog. Observed on device (2026-12-04): after a fast restart of the same game the
			// RSX thread sat here for 25 s at 0.4 fps -- no image ever came back, so the guest
			// (pkgi) waiting for its flip looked completely frozen while audio kept playing. A
			// swapchain that gives out no image for a second is not going to start doing so; rebuild
			// it, and if that does not help either, drop the frame instead of spinning.
			if (!acquire_spin_started)
			{
				acquire_spin_started = true;
				acquire_spin_begin = std::chrono::steady_clock::now();
			}
			else if (std::chrono::steady_clock::now() - acquire_spin_begin > std::chrono::seconds(1))
			{
				rsx_log.error("vkAcquireNextImageKHR returned no image for 1 s (status=%d). Rebuilding the swapchain (attempt %u).", static_cast<int>(status), acquire_stall_rebuilds + 1);
				acquire_spin_started = false;

				if (++acquire_stall_rebuilds > 3 || !reinitialize_swapchain())
				{
					swapchain_unavailable = true;
					m_frame->flip(m_context);
					return false;
				}
			}
			continue;
		}
		case VK_SUBOPTIMAL_KHR:
			should_reinitialize_swapchain = true;
			break;
		case VK_ERROR_OUT_OF_DATE_KHR:
		{
			// Bounded, and the rebuild's result is not ignored.
			//
			// This used to warn, call reinitialize_swapchain() without looking at what it
			// returned, and `continue` -- an unbounded retry inside one flip(). Measured on the
			// Odin 3 after a GPU hang: acquire returned OUT_OF_DATE forever and this spun,
			// emitting thousands of identical warnings within a single millisecond, with the RSX
			// thread pinned. The device was gone, so no rebuild was ever going to succeed.
			//
			// VK_ERROR_SURFACE_LOST_KHR immediately below already had the right shape: check the
			// rebuild, and drop the frame rather than spin. This matches it.
			if (++acquire_attempts > 8)
			{
				rsx_log.error("vkAcquireNextImageKHR kept returning VK_ERROR_OUT_OF_DATE_KHR across %u rebuilds in one flip. Dropping the frame.", acquire_attempts);
				swapchain_unavailable = true;
				m_frame->flip(m_context);
				return false;
			}

			rsx_log.warning("vkAcquireNextImageKHR failed with VK_ERROR_OUT_OF_DATE_KHR. Flip request ignored until surface is recreated.");
			swapchain_unavailable = true;

			if (!reinitialize_swapchain())
			{
				// A swapchain that cannot be rebuilt is not a transient resize. Give it a few
				// flips in case the window is genuinely mid-change, then treat it as terminal --
				// otherwise the game runs on with no picture and no way out, which is the same
				// frozen-app-with-audio this whole path exists to avoid.
				if (++m_consecutive_swapchain_rebuild_failures >= 8)
				{
					rsx::request_device_lost_shutdown("the swapchain could not be rebuilt");
				}

				// Drop this frame; the next flip retries. Never spin here.
				m_frame->flip(m_context);
				return false;
			}

			m_consecutive_swapchain_rebuild_failures = 0;
			ensure(m_current_frame, "Could not reinitialize swapchain after VK_ERROR_OUT_OF_DATE_KHR signal!");
			continue;
		}
		case VK_ERROR_SURFACE_LOST_KHR:
		{
			// Recoverable, and on Android routine: the ANativeWindow is destroyed
			// every time the app leaves the foreground, taking the VkSurfaceKHR
			// with it. This fell through to die_with_error below, which killed the
			// RSX thread outright -- the picture never came back and the game ran
			// on with sound only until it was force-closed.
			rsx_log.warning("vkAcquireNextImageKHR failed with VK_ERROR_SURFACE_LOST. Rebuilding the surface.");
			swapchain_unavailable = true;
			m_surface_lost = true;

			if (!reinitialize_swapchain())
			{
				// Still no usable window. Drop this frame rather than spinning in
				// the acquire loop; the next flip retries.
				m_frame->flip(m_context);
				return false;
			}
			continue;
		}
		default:
			if (vk::die_with_error(status))
				return false;
		}

		if (should_reinitialize_swapchain)
		{
			// Image is valid, new swapchain will be generated later
			break;
		}
	}
	}

	// Confirm that the driver did not silently fail
	ensure(m_current_frame->present_image != umax);

	// Calculate output dimensions. Done after swapchain acquisition in case it was recreated.
	areai aspect_ratio;
	if (!g_cfg.video.stretch_to_display_area)
	{
		const auto converted = rsx::apply_render_position(
			avconfig.aspect_convert_region({ buffer_width, buffer_height }, m_swapchain_dims), m_swapchain_dims);
		aspect_ratio = static_cast<areai>(converted);
	}
	else
	{
		aspect_ratio = { 0, 0, s32(m_swapchain_dims.width), s32(m_swapchain_dims.height) };
	}

	// Cardboard VR: the picture twice, one in each half of the screen, for a phone in a VR headset
	// (the PS3K community asked for PPSSPP's mode). Each picture is fitted to its half exactly as
	// the whole picture is fitted to the window, scaled to the chosen size, then moved apart or
	// together across the space beside it and up or down. Only with a game image: the screens
	// drawn without one (the compile banner, a cleared frame) stay as they are.
	const u32 cardboard = g_cardboard_vr.load();
	const bool cardboard_on = (cardboard & 0x8000'0000u) && image_to_flip && m_swapchain_dims.width >= 2;
	areai cardboard_eye[2]{};

	if (cardboard_on)
	{
		const s32 half = s32(m_swapchain_dims.width) / 2;
		const s32 height = s32(m_swapchain_dims.height);
		const s32 size = s32(cardboard & 0xff);
		const s32 spacing = s32((cardboard >> 8) & 0xff) - 128;
		const s32 vertical = s32((cardboard >> 16) & 0xff) - 128;

		areai fit = { 0, 0, half, height };

		if (!g_cfg.video.stretch_to_display_area)
		{
			fit = static_cast<areai>(avconfig.aspect_convert_region({ buffer_width, buffer_height }, { u32(half), u32(height) }));
		}

		const s32 w = std::max(1, fit.width() * size / 100);
		const s32 h = std::max(1, fit.height() * size / 100);
		const s32 room_x = std::max(0, half - w) / 2;
		const s32 room_y = std::max(0, height - h) / 2;
		const s32 shift_x = room_x * spacing / 100;
		const s32 y = room_y - room_y * vertical / 100;

		cardboard_eye[0] = { room_x - shift_x, y, room_x - shift_x + w, y + h };
		cardboard_eye[1] = { half + room_x + shift_x, y, half + room_x + shift_x + w, y + h };
	}

	// Blit contents to screen..
	VkImage target_image = m_swapchain->get_image(m_current_frame->present_image);
	const auto present_layout = m_swapchain->get_optimal_present_layout();

	const VkImageSubresourceRange subresource_range = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 };

	// The contents of a just-acquired presentable image are UNDEFINED by spec, and declaring
	// PRESENT_SRC_KHR here only asked the driver to preserve pixels we are about to overwrite.
	// It is also what forced every swapchain image to be transitioned into PRESENT_SRC_KHR
	// before it had ever been acquired; that pre-init is now headless-only.
	//
	// This makes full coverage of the target load-bearing, so the clear-to-black branch below
	// no longer tests the top-left inset alone -- it tests coverage explicitly, because
	// x1 == 0 && y1 == 0 does NOT imply the blit fills the surface. Read the comment there
	// before changing either.
	//
	// The native/headless swapchain is not acquired from a presentation engine and end_frame()
	// DMAs out of its images, so it keeps the tracked layout it has always used.
	VkImageLayout target_layout = m_swapchain->is_headless()
		? present_layout
		: VK_IMAGE_LAYOUT_UNDEFINED;

	// Pre-rotation (swapchain_WSI::init). A turned swapchain's images are the window turned on its
	// side. Everything below assembles the frame exactly as it always has, in the window's own
	// shape, but into m_prerotation_frame; the frame is turned into the swapchain image as the last
	// pass before the present. So no writer below (clear, blit, upscalers, calibration, overlays,
	// frame dump) changes at all. Frame generation is the one thing that moves: see the turn.
	const u32 pre_rotation = m_swapchain->is_headless() ? 0u : m_swapchain->get_pre_rotation();
	const VkImage swapchain_image = target_image;

	if (pre_rotation)
	{
		// The size every framebuffer and region below is cut to.
		const u32 frame_w = m_swapchain_dims.width;
		const u32 frame_h = m_swapchain_dims.height;
		const VkFormat frame_format = m_swapchain->get_surface_format();

		if (m_prerotation_frame &&
			(m_prerotation_frame->width() != frame_w || m_prerotation_frame->height() != frame_h || m_prerotation_frame->format() != frame_format))
		{
			vk::remove_framebuffers_with_image(m_prerotation_frame->value);
			vk::get_resource_manager()->dispose(m_prerotation_frame);
		}

		if (!m_prerotation_frame)
		{
			m_prerotation_frame = std::make_unique<vk::viewable_image>(*m_device, m_device->get_memory_mapping().device_local, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT,
				VK_IMAGE_TYPE_2D, frame_format, frame_w, frame_h, 1, 1, 1, VK_SAMPLE_COUNT_1_BIT,
				VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_TILING_OPTIMAL,
				VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
				0, VMM_ALLOCATION_POOL_SYSTEM);
		}

		target_image = m_prerotation_frame->value;

		// The last flip's turn read this image (fragment shader) and its frame dump may have copied
		// it (transfer). The first write below starts from UNDEFINED, which waits for nothing, so
		// order it after those reads here.
		vk::insert_global_memory_barrier(*m_current_command_buffer,
			VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT,
			VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
			VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_TRANSFER_READ_BIT,
			VK_ACCESS_TRANSFER_WRITE_BIT | VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_SHADER_WRITE_BIT);
	}

	VkRenderPass single_target_pass = VK_NULL_HANDLE;
	vk::framebuffer_holder* direct_fbo = nullptr;
	rsx::simple_array<vk::viewable_image*> calibration_src;

	const auto overlay_manager = RSX(m_ctx)->overlay_manager();
	const bool has_overlay = (overlay_manager && overlay_manager->has_visible());
#ifdef __APPLE__
	// Frames the GPU finished since the last flip go to the recorder first, so it does not ask for one it already has.
	recording_readback_drain();
#endif
	const bool user_asked_for_screenshot = g_user_asked_for_screenshot.exchange(false);
	const bool user_is_recording = (g_recording_mode != recording_mode::stopped && m_frame->can_consume_frame());
	const bool need_media_capture = user_asked_for_screenshot || user_is_recording;

#ifdef __APPLE__
	const auto render_overlays = [&](vk::framebuffer_holder* fbo, const areau& area, bool advance = true)
#else
	const auto render_overlays = [&](vk::framebuffer_holder* fbo, const areau& area)
#endif
	{
		if (!has_overlay) return;

		// Lock to avoid modification during run-update chain
		auto ui_renderer = vk::get_overlay_pass<vk::ui_overlay_renderer>();
		std::lock_guard lock(*overlay_manager);

		const areau display_area = {0, 0, static_cast<u32>(m_swapchain_dims.width), static_cast<u32>(m_swapchain_dims.height)};
		for (const auto& view : overlay_manager->get_views())
		{
			const areau render_area = view->use_window_space ? display_area : area;
#ifdef __APPLE__
			ui_renderer->run(*m_current_command_buffer, render_area, fbo, single_target_pass, m_texture_upload_buffer_ring_info, *view.get(), advance);
#else
			ui_renderer->run(*m_current_command_buffer, render_area, fbo, single_target_pass, m_texture_upload_buffer_ring_info, *view.get());
#endif
		}
	};

	// As render_overlays, once per eye. The second eye draws without stepping the overlays
	// (advance = false), so the performance overlay still counts each frame once.
	const auto render_overlays_cardboard = [&](vk::framebuffer_holder* fbo)
	{
		if (!has_overlay) return;

		auto ui_renderer = vk::get_overlay_pass<vk::ui_overlay_renderer>();
		std::lock_guard lock(*overlay_manager);

		const areau display_area = {0, 0, static_cast<u32>(m_swapchain_dims.width), static_cast<u32>(m_swapchain_dims.height)};
		for (const auto& view : overlay_manager->get_views())
		{
			if (view->use_window_space)
			{
				ui_renderer->run(*m_current_command_buffer, display_area, fbo, single_target_pass, m_texture_upload_buffer_ring_info, *view.get());
				continue;
			}

			ui_renderer->run(*m_current_command_buffer, areau(cardboard_eye[0]), fbo, single_target_pass, m_texture_upload_buffer_ring_info, *view.get());
			ui_renderer->run(*m_current_command_buffer, areau(cardboard_eye[1]), fbo, single_target_pass, m_texture_upload_buffer_ring_info, *view.get(), false);
		}
	};

	// WARNING: We have to do this here. We cannot touch the acquired image on the CB and then do a hard sync on it before it is submitted to the presentation engine.
	// That introduces a WRITE_AFTER_PRESENT (from the previous present) when we later try to present on a different CB
#ifdef __APPLE__
	// A recorded frame goes to a readback slot, and is dropped when none is free; a screenshot still waits for the GPU.
	recording_readback_slot* readback_slot = nullptr;
	if (image_to_flip && user_is_recording && !user_asked_for_screenshot)
	{
		readback_slot = recording_readback_acquire(usz{buffer_height} * buffer_width * 4);
	}

	if (image_to_flip && need_media_capture && (user_asked_for_screenshot || readback_slot))
#else
	if (image_to_flip && need_media_capture)
#endif
	{
		const usz sshot_size = buffer_height * buffer_width * 4;

#ifdef __APPLE__
		std::unique_ptr<vk::buffer> sshot_owned;
		if (!readback_slot)
		{
			sshot_owned = std::make_unique<vk::buffer>(*m_device, utils::align(sshot_size, 0x100000), m_device->get_memory_mapping().host_visible_coherent,
				VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, VK_BUFFER_USAGE_TRANSFER_DST_BIT, 0, VMM_ALLOCATION_POOL_UNDEFINED);
		}
		vk::buffer& sshot_vkbuf = readback_slot ? *readback_slot->buffer : *sshot_owned;
#else
		vk::buffer sshot_vkbuf(*m_device, utils::align(sshot_size, 0x100000), m_device->get_memory_mapping().host_visible_coherent,
			VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, VK_BUFFER_USAGE_TRANSFER_DST_BIT, 0, VMM_ALLOCATION_POOL_UNDEFINED);
#endif

		VkBufferImageCopy copy_info{};
		copy_info.bufferOffset = 0;
		copy_info.bufferRowLength = 0;
		copy_info.bufferImageHeight = 0;
		copy_info.imageSubresource.aspectMask = VK_IMAGE_ASPECT_COLOR_BIT;
		copy_info.imageSubresource.baseArrayLayer = 0;
		copy_info.imageSubresource.layerCount = 1;
		copy_info.imageSubresource.mipLevel = 0;
		copy_info.imageOffset.x = 0;
		copy_info.imageOffset.y = 0;
		copy_info.imageOffset.z = 0;
		copy_info.imageExtent.width = buffer_width;
		copy_info.imageExtent.height = buffer_height;
		copy_info.imageExtent.depth = 1;

		vk::image* image_to_copy = image_to_flip;

		if (g_cfg.video.record_with_overlays && has_overlay)
		{
			// The overlays are drawn into a copy of the game's frame, so the render pass has to be
			// in that copy's format, not the swapchain's. The two only agree by luck: a PS3 frame is
			// usually B8G8R8A8 while Android swapchains are R8G8B8A8, and the validation layer
			// flagged the framebuffer (VUID-VkFramebufferCreateInfo-pAttachments-00880).
			// single_target_pass is set again, for the swapchain, before the present path uses it.
			const auto key = vk::get_renderpass_key(image_to_flip->format());
			single_target_pass = vk::get_renderpass(*m_device, key);
			ensure(single_target_pass != VK_NULL_HANDLE);

			if (m_overlay_recording_img)
			{
				// Validate
				if (m_overlay_recording_img->format() != image_to_flip->format() ||
					m_overlay_recording_img->width() != image_to_flip->width() ||
					m_overlay_recording_img->height() != image_to_flip->height())
				{
					// Dispose correctly
					vk::remove_framebuffers_with_image(m_overlay_recording_img.get());
					vk::get_resource_manager()->dispose(m_overlay_recording_img);
				}
			}

			if (!m_overlay_recording_img)
			{
				m_overlay_recording_img = std::make_unique<vk::image>(*m_device, m_device->get_memory_mapping().device_local, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT,
					VK_IMAGE_TYPE_2D, image_to_flip->format(), image_to_flip->width(), image_to_flip->height(), 1, 1, 1, VK_SAMPLE_COUNT_1_BIT,
					VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_TILING_OPTIMAL, VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
					0, VMM_ALLOCATION_POOL_SYSTEM);
			}

			m_overlay_recording_img->change_layout(*m_current_command_buffer, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
			image_to_flip->push_layout(*m_current_command_buffer, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);

			const areai rect = areai(0, 0, buffer_width, buffer_height);
			vk::copy_image(*m_current_command_buffer, image_to_flip, m_overlay_recording_img.get(), rect, rect);

			image_to_flip->pop_layout(*m_current_command_buffer);
			m_overlay_recording_img->change_layout(*m_current_command_buffer, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

			vk::framebuffer_holder* sshot_fbo = vk::get_framebuffer(*m_device, buffer_width, buffer_height, VK_FALSE, single_target_pass, { m_overlay_recording_img.get() });
			sshot_fbo->add_ref();
#ifdef __APPLE__
			// The screen's draw later in this flip steps the overlays; stepping them here too doubled the performance overlay's FPS.
			render_overlays(sshot_fbo, areau(rect), false);
#else
			render_overlays(sshot_fbo, areau(rect));
#endif
			sshot_fbo->release();

			image_to_copy = m_overlay_recording_img.get();
		}

		image_to_copy->push_layout(*m_current_command_buffer, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
		vk::copy_image_to_buffer(*m_current_command_buffer, image_to_copy, &sshot_vkbuf, copy_info);
		image_to_copy->pop_layout(*m_current_command_buffer);

#ifdef __APPLE__
		if (readback_slot)
		{
			recording_readback_queue(*readback_slot, buffer_width, buffer_height, image_to_copy->format() == VK_FORMAT_B8G8R8A8_UNORM);
		}
		else
		{
#endif
		// We need to disable the driver manager temporarily as this next section is out of sequence.
		// We're not supposed to be halting the GPU here and we certainly do not want to run driver management as we will end up deleting temp resources too early.
		auto& driver_manager = g_fxo->get<vk::driver_manager_thread>();
		driver_manager.set_enabled(false);

#if defined(__APPLE__) || defined(__ANDROID__)
		// Keep the disposed present source alive past this hard sync, as VKGSRender does before its async flush
		vk::get_resource_manager()->push_down_current_scope();
#endif
		if (rsx::prof::enabled()) [[unlikely]] rsx::prof::g_flush_sites[18]++; flush_command_queue(true);
		const auto src = sshot_vkbuf.map(0, sshot_size);
		std::vector<u8> sshot_frame(sshot_size);
		memcpy(sshot_frame.data(), src, sshot_size);
		sshot_vkbuf.unmap();

		// Restore the driver manager state to keep things from crashing...
		driver_manager.set_enabled(true);
#ifdef __APPLE__
		// The disabled manager dropped this sync's completions; without them a recording never frees what it disposes.
		driver_manager.notify_completed(vk::last_completed_event_id());
#endif

		const bool is_bgra = image_to_copy->format() == VK_FORMAT_B8G8R8A8_UNORM;
		if (user_asked_for_screenshot)
		{
			m_frame->take_screenshot(std::move(sshot_frame), buffer_width, buffer_height, is_bgra);
		}
		else
		{
			m_frame->present_frame(std::move(sshot_frame), buffer_width * 4, buffer_width, buffer_height, is_bgra);
		}
#ifdef __APPLE__
		}
#endif
	}

	// ZeroFG takes the game's own image, at the game's size, on the plain output path: no calibration
	// pass, no stereo or Cardboard, and a blit upscaler (bilinear or nearest), which its Post repeats
	// when it scales the frame into the same area. Generating from the upscaled screen instead cost
	// the ratio of the two sizes (a 1280x720 game on a 2560x1200 window: 3.3x the pixels) for no
	// detail the game drew. RPCS3's overlays go apart then (zerofg_overlay_layer below). The other
	// output paths keep handing it the finished screen. Pre-rotation does not matter here: the game's
	// image and the layer are upright, and ZeroFG's presenter turns its own output.
	const output_scaling_mode zerofg_scaling = g_cfg.video.output_scaling.get();
	// SGSR too: the Post runs the same shaders, compiled from the same sources, on every output, Real and generated.
	u32 zerofg_upscaler = 0;
#ifdef __ANDROID__
	if (zerofg_scaling == output_scaling_mode::sgsr)
		zerofg_upscaler = 1;
	else if (zerofg_scaling == output_scaling_mode::sgsr_edge)
		zerofg_upscaler = 2;
#endif
	VKZeroFG::GameFrame::OutputPath zerofg_output_path;
	zerofg_output_path.gamma = avconfig.gamma;
	zerofg_output_path.full_rgb = g_cfg.video.full_rgb_range_output.get();
	zerofg_output_path.stereo = avconfig.stereo_enabled;
	zerofg_output_path.cardboard = cardboard_on;
	zerofg_output_path.has_game_image = image_to_flip != nullptr;
	zerofg_output_path.scaler = static_cast<u32>(zerofg_scaling);
	zerofg_output_path.scaler_supported = zerofg_scaling == output_scaling_mode::bilinear ||
		zerofg_scaling == output_scaling_mode::nearest || zerofg_upscaler != 0;
	// The game's gamma and the limited RGB range stay on the game's image in mono: the Post repeats the renderer's
	// video-out calibration (VideoOutCalibrationPass.glsl) on every output. That pass samples linearly and skips SGSR
	// (FSR alone runs before it, and FSR is not a scaler the Post has), so a calibrated frame goes to the Post as
	// linear and without the upscaler, the way the renderer would have drawn it.
	const bool zerofg_calibrated = !zerofg_output_path.full_rgb || !rsx::fcmp(zerofg_output_path.gamma, 1.f);
	if (zerofg_calibrated)
		zerofg_upscaler = 0;
	const bool zerofg_game_path = !zerofg_output_path.cardboard && !zerofg_output_path.stereo &&
		zerofg_output_path.scaler_supported;
	const bool zerofg_game_frame = zerofg_output_path.has_game_image && zerofg_game_path;
	// The game's picture size on that path, also for a present without a game image (a boot screen,
	// handed over finished): the output resolution at the resolution scale, which the game's image
	// will have. ZeroFG never generates past it (GameFrame::game_width).
	u32 zerofg_game_w = 0;
	u32 zerofg_game_h = 0;
	const u32 zerofg_game_scale = zerofg_game_path ? static_cast<u32>(g_cfg.video.resolution_scale_percent) : 0;
	if (zerofg_game_path)
	{
		if (image_to_flip)
			std::tie(zerofg_game_w, zerofg_game_h) = std::make_tuple(buffer_width, buffer_height);
		else
			std::tie(zerofg_game_w, zerofg_game_h) = rsx::apply_resolution_scale<true>(
				RSX(m_ctx)->resolution_scaling_config, static_cast<u16>(buffer_width), static_cast<u16>(buffer_height));
	}
	// ... and while its presenter owns the window, this renderer's offscreen image reaches no screen:
	// nothing is cleared, scaled or drawn into it then (a frame dump still gets it whole).
	const bool zerofg_screen_unused = zerofg_game_frame && m_swapchain->is_offscreen() && VKZeroFG::OwnsOutput() &&
		VKZeroFG::WantsFrames() && !m_frame_dump.take_screen;

	// Coverage, not just inset.
	//
	// target_layout is now UNDEFINED on the WSI path, so any pixel the blit does not write is
	// genuine driver garbage rather than the previous frame -- and on a UBWC-capable tiler an
	// UNDEFINED transition can reset compression metadata for the whole image, so the leftover
	// strip is noise, not stale pixels. x1/y1 alone do not prove full coverage:
	// convert_aspect_ratio_impl (rsx_utils.cpp) computes width = output.width * ratio with a
	// truncating cast and then x1 = (output.width - width) / 2 with INTEGER division, so a
	// one-pixel shortfall lands entirely on x2/y2 with x1/y1 still 0. 1366x768 at 16:9 yields
	// exactly (0,0,1365,768). aspect_convert_region reproduces the same shape for any
	// non-integral stretch, and returns a degenerate areau{}, which this also catches.
	//
	// Compared against the swapchain's real extent rather than m_swapchain_dims, because
	// vkCmdClearColorImage clears the whole VkImage regardless, and this also covers the transient
	// window where m_swapchain_dims lags the actual image size (Android rotation, a WSI
	// currentExtent override). Exact-fit and stretch_to_display_area cases are unaffected, so the
	// extra clear costs nothing in the normal path.
	if (!zerofg_screen_unused && (!image_to_flip || cardboard_on || aspect_ratio.x1 || aspect_ratio.y1 ||
		u32(aspect_ratio.x2) < m_swapchain->get_width() ||
		u32(aspect_ratio.y2) < m_swapchain->get_height()))
	{
		// Clear the window background to black
		VkClearColorValue clear_black {};
		vk::change_image_layout(*m_current_command_buffer, target_image, target_layout, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, subresource_range);

		// Assign BEFORE the WAW barrier below, not after it.
		//
		// The barrier orders the clear against the writes that follow, both of them in
		// TRANSFER_DST_OPTIMAL. It was passing target_layout, which at this point still held
		// present_layout -- so it declared a PRESENT_SRC_KHR -> PRESENT_SRC_KHR transition on an
		// image the line above had already moved to TRANSFER_DST_OPTIMAL. That is an oldLayout
		// that does not match the image's real layout, and on any driver that honours the
		// declaration it is a full-surface re-tile/decompress on every letterboxed frame.
		target_layout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;

		vkCmdClearColorImage(*m_current_command_buffer, target_image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &clear_black, 1, &subresource_range);

		// Prevent WAW on transfer writes
		vk::insert_image_memory_barrier(
			*m_current_command_buffer,
			target_image,
			target_layout,
			target_layout,
			VK_PIPELINE_STAGE_TRANSFER_BIT,
			VK_PIPELINE_STAGE_TRANSFER_BIT,
			VK_ACCESS_TRANSFER_WRITE_BIT,
			VK_ACCESS_TRANSFER_WRITE_BIT,
			subresource_range
		);
	}

	const output_scaling_mode output_scaling = g_cfg.video.output_scaling.get();

	const bool post_fxaa = g_cfg.video.post_fxaa.get();

	if (!m_upscaler || m_output_scaling != output_scaling || m_post_fxaa != post_fxaa)
	{
		m_output_scaling = output_scaling;
		m_post_fxaa = post_fxaa;

		// Hand the outgoing upscaler to the GC instead of letting the assignment below delete it.
		//
		// This runs on the flip path, so it fires the moment the setting changes -- with the frame
		// that was just submitted still in flight. Destroying it here destroys pipelines, samplers
		// and descriptor sets that command buffers on the GPU still reference, which is undefined
		// and surfaces as a fault inside the driver rather than in our code: switching output
		// scaling to SGSR mid-game crashed at 0xe1 inside vulkan.ad08xx.so, one frame after the
		// switch. The GC already exists for exactly this and releases the pointer, so the branches
		// below still assign into an empty unique_ptr.
		if (m_upscaler)
		{
			vk::get_resource_manager()->dispose(m_upscaler);
		}

		if (m_output_scaling == output_scaling_mode::nearest)
		{
			m_upscaler = std::make_unique<vk::nearest_upscale_pass>();
		}
		else if (m_output_scaling == output_scaling_mode::fsr)
		{
			m_upscaler = std::make_unique<vk::fsr_upscale_pass>();
		}
		else if (m_output_scaling == output_scaling_mode::shader)
		{
			m_upscaler = std::make_unique<vk::librashader_upscale_pass>();
		}
#ifdef __ANDROID__
		else if (m_output_scaling == output_scaling_mode::sgsr)
		{
			m_upscaler = std::make_unique<vk::sgsr_upscale_pass>(false);
		}
		else if (m_output_scaling == output_scaling_mode::sgsr_edge)
		{
			m_upscaler = std::make_unique<vk::sgsr_upscale_pass>(true);
		}
		else if (m_output_scaling == output_scaling_mode::lanczos)
		{
			m_upscaler = std::make_unique<vk::sgsr_upscale_pass>(false, true);
		}
#endif
		else
		{
			m_upscaler = std::make_unique<vk::bilinear_upscale_pass>();
		}

		// FXAA runs on the picture the chosen upscaler produced. Not on a RetroArch chain, which
		// renders into the swapchain itself and brings its own anti-aliasing.
		if (post_fxaa && !m_upscaler->is_rendering_pass())
		{
			m_upscaler = std::make_unique<vk::aa_upscale_pass>(std::move(m_upscaler));
		}
	}

	if (cardboard_on)
	{
		// Each eye through the calibration pass: it samples its source, so the same picture can be
		// drawn twice, and it applies gamma and the RGB range the same way the single picture gets
		// them. A game drawing in stereo 3D gives each eye its own view (left, right) instead of
		// the side-by-side or anaglyph composition the 3D modes make of the pair: from its two
		// images, or from the two parts of its one image when it drew the pair into one.
		//
		// FSR scales the picture to the eye's size first, as for the whole picture on the
		// calibration path; not for a pair in one image, which it would scale as one picture. The
		// other upscalers (SGSR, RetroArch shaders) are not run in this mode: the pass filters the
		// picture to each eye's size bilinearly.
		const bool use_full_rgb_range_output = g_cfg.video.full_rgb_range_output.get();
		const bool stereo_pair = avconfig.stereo_enabled && image_to_flip2;
		const bool stereo_one_image = avconfig.stereo_enabled && stereo_single_image;
		vk::viewable_image* eye_source[2] = { image_to_flip, stereo_pair ? image_to_flip2 : image_to_flip };

		if (m_output_scaling == output_scaling_mode::fsr && !stereo_one_image)
		{
			VkImageBlit request = {};
			request.srcSubresource = { image_to_flip->aspect(), 0, 0, 1 };
			request.dstSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 };
			request.srcOffsets[0] = { 0, 0, 0 };
			request.srcOffsets[1] = { s32(buffer_width), s32(buffer_height), 1 };
			request.dstOffsets[0] = { 0, 0, 0 };
			request.dstOffsets[1] = { cardboard_eye[0].width(), cardboard_eye[0].height(), 1 };

			eye_source[0] = m_upscaler->scale_output(*m_current_command_buffer, image_to_flip, VK_NULL_HANDLE, VK_IMAGE_LAYOUT_UNDEFINED, request, UPSCALE_LEFT_VIEW);
			eye_source[1] = stereo_pair
				? m_upscaler->scale_output(*m_current_command_buffer, image_to_flip2, VK_NULL_HANDLE, VK_IMAGE_LAYOUT_UNDEFINED, request, UPSCALE_RIGHT_VIEW)
				: eye_source[0];
		}

		vk::change_image_layout(*m_current_command_buffer, target_image, target_layout, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, subresource_range);
		target_layout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;

		const auto key = vk::get_renderpass_key(m_swapchain->get_surface_format());
		single_target_pass = vk::get_renderpass(*m_device, key);
		ensure(single_target_pass != VK_NULL_HANDLE);

		direct_fbo = vk::get_framebuffer(*m_device, m_swapchain_dims.width, m_swapchain_dims.height, VK_FALSE, single_target_pass, m_swapchain->get_surface_format(), target_image);
		direct_fbo->add_ref();

		for (u32 eye = 0; eye < 2; ++eye)
		{
			rsx::simple_array<vk::viewable_image*> eye_src;
			eye_src.push_back(eye_source[eye]);

			vk::get_overlay_pass<vk::video_out_calibration_pass>()->run(
				*m_current_command_buffer, areau(cardboard_eye[eye]), direct_fbo, eye_src,
				avconfig.gamma, !use_full_rgb_range_output, false, single_target_pass,
				stereo_one_image ? s32(eye) : -1);
		}

		direct_fbo->release();
	}
	else if (image_to_flip && !zerofg_screen_unused)
	{
		const bool use_full_rgb_range_output = g_cfg.video.full_rgb_range_output.get();

		if (!use_full_rgb_range_output || !rsx::fcmp(avconfig.gamma, 1.f) || avconfig.stereo_enabled) [[unlikely]]
		{
			if (image_to_flip) calibration_src.push_back(image_to_flip);
			if (image_to_flip2) calibration_src.push_back(image_to_flip2);

			if (m_output_scaling == output_scaling_mode::fsr && !avconfig.stereo_enabled) // 3D will be implemented later
			{
				// Run upscaling pass before the rest of the output effects pipeline
				// This can be done with all upscalers but we already get bilinear upscaling for free if we just out the filters directly
				VkImageBlit request = {};
				request.srcSubresource = { image_to_flip->aspect(), 0, 0, 1 };
				request.dstSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 };
				request.srcOffsets[0] = { 0, 0, 0 };
				request.srcOffsets[1] = { s32(buffer_width), s32(buffer_height), 1 };
				request.dstOffsets[0] = { 0, 0, 0 };
				request.dstOffsets[1] = { aspect_ratio.width(), aspect_ratio.height(), 1 };

				for (unsigned i = 0; i < calibration_src.size(); ++i)
				{
					const rsx::flags32_t mode = (i == 0) ? UPSCALE_LEFT_VIEW : UPSCALE_RIGHT_VIEW;
					calibration_src[i] = m_upscaler->scale_output(*m_current_command_buffer, image_to_flip, VK_NULL_HANDLE, VK_IMAGE_LAYOUT_UNDEFINED, request, mode);
				}
			}

			vk::change_image_layout(*m_current_command_buffer, target_image, target_layout, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, subresource_range);
			target_layout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;

			const auto key = vk::get_renderpass_key(m_swapchain->get_surface_format());
			single_target_pass = vk::get_renderpass(*m_device, key);
			ensure(single_target_pass != VK_NULL_HANDLE);

			direct_fbo = vk::get_framebuffer(*m_device, m_swapchain_dims.width, m_swapchain_dims.height, VK_FALSE, single_target_pass, m_swapchain->get_surface_format(), target_image);
			direct_fbo->add_ref();

			vk::get_overlay_pass<vk::video_out_calibration_pass>()->run(
				*m_current_command_buffer, areau(aspect_ratio), direct_fbo, calibration_src,
				avconfig.gamma, !use_full_rgb_range_output, avconfig.stereo_enabled, single_target_pass);

			direct_fbo->release();
		}
		else
		{
			// Do raw transfer here as there is no image object associated with textures owned by the driver (TODO)
			VkImageBlit rgn = {};
			rgn.srcSubresource = { image_to_flip->aspect(), 0, 0, 1 };
			rgn.dstSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 };
			rgn.srcOffsets[0] = { 0, 0, 0 };
			rgn.srcOffsets[1] = { s32(buffer_width), s32(buffer_height), 1 };
			rgn.dstOffsets[0] = { aspect_ratio.x1, aspect_ratio.y1, 0 };
			rgn.dstOffsets[1] = { aspect_ratio.x2, aspect_ratio.y2, 1 };

			if (target_layout != VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
			{
				vk::change_image_layout(*m_current_command_buffer, target_image, target_layout, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, subresource_range);
				target_layout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
			}

			// target_image is the swapchain image, so the swapchain owns its format. Passes that
			// render into it rather than blitting need the real one; see upscaler::set_present_format.
			m_upscaler->set_present_format(m_swapchain->get_surface_format());
			m_upscaler->scale_output(*m_current_command_buffer, image_to_flip, target_image, target_layout, rgn, UPSCALE_AND_COMMIT | UPSCALE_DEFAULT_VIEW);

			// Flush a pass that RENDERS into the swapchain image, before anything waits on it.
			//
			// Same hazard the frame generator hit: queue_submit defers to the offloader thread when
			// multithreaded RSX is on, so work recorded here has not been submitted when the present
			// path goes on to wait for it. The blit upscalers survive that because vkCmdBlitImage
			// leaves nothing for the present to synchronise against; a chain that renders its own
			// passes does, and the wait never completes -- the RSX ends up spinning in
			// fence::wait_flush for a submit that is still sitting in the offloader queue.
			//
			// Reported as RetroArch shaders hanging the emulator, with the game then refusing to
			// restart because the RSX thread could not be joined.
			if (m_upscaler->is_rendering_pass() && g_cfg.video.multithreaded_rsx)
			{
				m_current_command_buffer->flush();
			}
		}
	}

	if (g_cfg.video.debug_overlay || has_overlay)
	{
		// У неиспользуемого экрана оверлеев нет: они идут на слой ZeroFG, который их там и рисует.
		if (!zerofg_screen_unused)
		{
			if (target_layout != VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
			{
				// Change the image layout whilst setting up a dependency on waiting for the blit op to finish before we start writing
				VkImageMemoryBarrier barrier = {};
				barrier.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
				barrier.newLayout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
				barrier.oldLayout = target_layout;
				barrier.image = target_image;
				barrier.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
				barrier.dstAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_COLOR_ATTACHMENT_READ_BIT;
				barrier.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
				barrier.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
				barrier.subresourceRange = subresource_range;
				vkCmdPipelineBarrier(*m_current_command_buffer, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_DEPENDENCY_BY_REGION_BIT, 0, nullptr, 0, nullptr, 1, &barrier);

				target_layout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
			}

			if (!direct_fbo)
			{
				const auto key = vk::get_renderpass_key(m_swapchain->get_surface_format());
				single_target_pass = vk::get_renderpass(*m_device, key);
				ensure(single_target_pass != VK_NULL_HANDLE);

				direct_fbo = vk::get_framebuffer(*m_device, m_swapchain_dims.width, m_swapchain_dims.height, VK_FALSE, single_target_pass, m_swapchain->get_surface_format(), target_image);
			}

			direct_fbo->add_ref();

			if (cardboard_on)
			{
				render_overlays_cardboard(direct_fbo);
			}
			else
			{
				render_overlays(direct_fbo, areau(aspect_ratio));
			}

			direct_fbo->release();
		}

		if (g_cfg.video.debug_overlay && res())
		{
			const auto num_dirty_textures = res()->texture_cache.get_unreleased_textures_count();
			const auto texture_memory_size = res()->texture_cache.get_texture_memory_in_use() / (1024 * 1024);
			const auto tmp_texture_memory_size = res()->texture_cache.get_temporary_memory_in_use() / (1024 * 1024);
			const auto num_flushes = res()->texture_cache.get_num_flush_requests();
			const auto num_mispredict = res()->texture_cache.get_num_cache_mispredictions();
			const auto num_speculate = res()->texture_cache.get_num_cache_speculative_writes();
			const auto num_misses = res()->texture_cache.get_num_cache_misses();
			const auto num_unavoidable = res()->texture_cache.get_num_unavoidable_hard_faults();
			const auto cache_miss_ratio = static_cast<u32>(ceil(res()->texture_cache.get_cache_miss_ratio() * 100));
			const auto num_texture_upload = res()->texture_cache.get_texture_upload_calls_this_frame();
			const auto num_texture_upload_miss = res()->texture_cache.get_texture_upload_misses_this_frame();
			const auto texture_upload_miss_ratio = res()->texture_cache.get_texture_upload_miss_percentage();
			const auto texture_copies_ellided = res()->texture_cache.get_texture_copies_ellided_this_frame();
			const auto vertex_cache_hit_count = (info.stats.vertex_cache_request_count - info.stats.vertex_cache_miss_count);
			const auto vertex_cache_hit_ratio = info.stats.vertex_cache_request_count
				? (vertex_cache_hit_count * 100) / info.stats.vertex_cache_request_count
				: 0;
			const auto program_cache_lookups = info.stats.program_cache_lookups_total;
			const auto program_cache_ellided = info.stats.program_cache_lookups_ellided;
			const auto program_cache_ellision_rate = program_cache_lookups
				? (program_cache_ellided * 100) / program_cache_lookups
				: 0;

			rsx::overlays::set_debug_overlay_text(fmt::format(
				"Internal Resolution:      %s\n"
				"RSX Load:                 %3d%%\n"
				"draw calls: %17d\n"
				"submits: %20d\n"
				"draw call setup: %12dus\n"
				"vertex upload time: %9dus\n"
				"texture upload time: %8dus\n"
				"draw call execution: %8dus\n"
				"submit and flip: %12dus\n"
				"Unreleased textures: %8d\n"
				"Texture cache memory: %7dM\n"
				"Temporary texture memory: %3dM\n"
				"Flush requests: %13d  = %2d (%3d%%) hard faults, %2d unavoidable, %2d misprediction(s), %2d speculation(s)\n"
				"Texture uploads: %12u (%u from CPU - %02u%%, %u copies avoided)\n"
				"Vertex cache hits: %10u/%u (%u%%)\n"
				"Program cache lookup ellision: %u/%u (%u%%)",
				info.stats.framebuffer_stats.to_string(RSX(m_ctx)->resolution_scaling_config, !m_config.supports_hw_msaa),
				RSX(m_ctx)->get_load(), info.stats.draw_calls, info.stats.submit_count, info.stats.setup_time, info.stats.vertex_upload_time,
				info.stats.textures_upload_time, info.stats.draw_exec_time, info.stats.flip_time,
				num_dirty_textures, texture_memory_size, tmp_texture_memory_size,
				num_flushes, num_misses, cache_miss_ratio, num_unavoidable, num_mispredict, num_speculate,
				num_texture_upload, num_texture_upload_miss, texture_upload_miss_ratio, texture_copies_ellided,
				vertex_cache_hit_count, info.stats.vertex_cache_request_count, vertex_cache_hit_ratio,
				program_cache_ellided, program_cache_lookups, program_cache_ellision_rate)
			);
		}
	}

	// ZeroFG takes the game's own image on the same plain path (zerofg_game_frame), with RPCS3's
	// overlays (performance overlay, dialogs, trophies) on a layer of their own its Post lays over
	// every output, Real and generated, sharp and never interpolated. On the other paths it takes this
	// image, the finished screen with the overlays on it. Either way the Post puts the frame back where
	// this present drew it.
	//
	// NOT only once it owns the window. ZeroFG counts the game's frames (NoteSourceFrame) and qualifies
	// their cadence while this renderer still presents on a real swapchain; only then does it accept
	// frames, take the window and have this renderer go offscreen. Gating this on is_offscreen() waited
	// for a handoff that needs these very calls, and ZeroFG never armed.
	{
		VKZeroFG::NoteSourceFrame();

		if (VKZeroFG::WantsFrames() && zerofg_game_frame)
		{
			VKZeroFG::GameFrame zerofg_frame;

			if (has_overlay)
			{
				// The overlays over black (P, top half) and over white (W, bottom half): P is their colour
				// weighted by their coverage and W - P what they leave of the picture under them, all the
				// Post needs (P + frame * (W - P)) through ZeroFG's 10-bit handoff, whose alpha has two
				// bits. Stepped here only when the screen above did not draw them.
				const u32 layer_w = m_swapchain_dims.width;
				const u32 layer_h = m_swapchain_dims.height;
				constexpr VkFormat layer_format = VK_FORMAT_R8G8B8A8_UNORM;

				if (m_zerofg_overlay_layer && (m_zerofg_overlay_layer->width() != layer_w || m_zerofg_overlay_layer->height() != layer_h * 2))
				{
					vk::remove_framebuffers_with_image(m_zerofg_overlay_layer.get());
					vk::get_resource_manager()->dispose(m_zerofg_overlay_layer);
				}

				if (!m_zerofg_overlay_layer)
				{
					m_zerofg_overlay_layer = std::make_unique<vk::image>(*m_device, m_device->get_memory_mapping().device_local, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT,
						VK_IMAGE_TYPE_2D, layer_format, layer_w, layer_h * 2, 1, 1, 1, VK_SAMPLE_COUNT_1_BIT,
						VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_TILING_OPTIMAL, VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT,
						0, VMM_ALLOCATION_POOL_SYSTEM);
				}

				vk::image* const layer = m_zerofg_overlay_layer.get();

				// All of it black, then the bottom half white inside the render pass the overlays draw in.
				layer->change_layout(*m_current_command_buffer, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
				const VkClearColorValue black {};
				const VkImageSubresourceRange whole = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 };
				vkCmdClearColorImage(*m_current_command_buffer, layer->value, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &black, 1, &whole);
				layer->change_layout(*m_current_command_buffer, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

				const VkRenderPass layer_pass = vk::get_renderpass(*m_device, vk::get_renderpass_key(layer_format));
				ensure(layer_pass != VK_NULL_HANDLE);
				vk::framebuffer_holder* layer_fbo = vk::get_framebuffer(*m_device, layer_w, layer_h * 2, VK_FALSE, layer_pass, { layer });
				layer_fbo->add_ref();

				vk::get_overlay_pass<vk::attachment_clear_pass>()->run(*m_current_command_buffer, layer_fbo,
					VkRect2D{ { 0, s32(layer_h) }, { layer_w, layer_h } }, 0xF0, color4f(1.f, 1.f, 1.f, 1.f), layer_pass);

				{
					auto ui_renderer = vk::get_overlay_pass<vk::ui_overlay_renderer>();
					std::lock_guard lock(*overlay_manager);

					const areau game_area = areau(aspect_ratio);
					for (const auto& view : overlay_manager->get_views())
					{
						for (u32 plane = 0; plane < 2; ++plane)
						{
							const u32 top = plane * layer_h;
							const areau area = view->use_window_space ? areau{ 0, top, layer_w, top + layer_h }
								: areau{ game_area.x1, game_area.y1 + top, game_area.x2, game_area.y2 + top };
							ui_renderer->run(*m_current_command_buffer, area, layer_fbo, layer_pass, m_texture_upload_buffer_ring_info,
								*view.get(), plane == 1 && zerofg_screen_unused);
						}
					}
				}

				layer_fbo->release();
				layer->change_layout(*m_current_command_buffer, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);

				zerofg_frame.overlay = layer->value;
				zerofg_frame.overlay_width = layer_w;
				zerofg_frame.overlay_height = layer_h;
			}

			// The game's picture, the part the blit above takes, and where it draws it.
			image_to_flip->push_layout(*m_current_command_buffer, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
			zerofg_frame.image = image_to_flip->value;
			zerofg_frame.src[2] = static_cast<s32>(buffer_width);
			zerofg_frame.src[3] = static_cast<s32>(buffer_height);
			zerofg_frame.draw[0] = static_cast<float>(aspect_ratio.x1);
			zerofg_frame.draw[1] = static_cast<float>(aspect_ratio.y1);
			zerofg_frame.draw[2] = static_cast<float>(aspect_ratio.x2);
			zerofg_frame.draw[3] = static_cast<float>(aspect_ratio.y2);
			zerofg_frame.linear = zerofg_calibrated || zerofg_scaling != output_scaling_mode::nearest;
			zerofg_frame.upscaler = zerofg_upscaler;
			// As sgsr_pass.cpp: Qualcomm's edge_sharpness is 0..2, one percent of the slider worth 0.01.
			zerofg_frame.upscaler_sharpness = g_cfg.video.sgsr_sharpening_intensity * 0.01f;
			zerofg_frame.game_width = zerofg_game_w;
			zerofg_frame.game_height = zerofg_game_h;
			zerofg_frame.resolution_scale = zerofg_game_scale;
			zerofg_frame.output_path = zerofg_output_path;
			zerofg_frame.output_width = m_swapchain_dims.width;
			zerofg_frame.output_height = m_swapchain_dims.height;
			VKZeroFG::CaptureGameFrame(*m_current_command_buffer, zerofg_frame);
			image_to_flip->pop_layout(*m_current_command_buffer);
			m_zerofg_captured = true;
		}
		// A real swapchain's image can be read only if it was made with TRANSFER_SRC (swapchain.cpp).
		else if (VKZeroFG::WantsFrames() && (m_swapchain->is_offscreen() || vk::g_swapchain_transfer_src))
		{
			vk::change_image_layout(*m_current_command_buffer, target_image, target_layout, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, subresource_range);
			target_layout = VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL;

			const s32 screen_w = static_cast<s32>(m_swapchain_dims.width);
			const s32 screen_h = static_cast<s32>(m_swapchain_dims.height);

			VKZeroFG::GameFrame zerofg_frame;
			zerofg_frame.image = target_image;
			zerofg_frame.src[2] = screen_w;
			zerofg_frame.src[3] = screen_h;
			zerofg_frame.draw[2] = static_cast<float>(screen_w);
			zerofg_frame.draw[3] = static_cast<float>(screen_h);
			zerofg_frame.linear = true;
			zerofg_frame.game_width = zerofg_game_w;
			zerofg_frame.game_height = zerofg_game_h;
			zerofg_frame.resolution_scale = zerofg_game_scale;
			zerofg_frame.output_path = zerofg_output_path;
			zerofg_frame.output_width = m_swapchain_dims.width;
			zerofg_frame.output_height = m_swapchain_dims.height;
			VKZeroFG::CaptureGameFrame(*m_current_command_buffer, zerofg_frame);
			m_zerofg_captured = true;
		}
	}

	// Frame dump: copy out the swapchain image as it will be presented, to tell a frame that was
	// rendered wrong from one that only reached the screen wrong. It joins the final image's copy,
	// and both are written once this frame's commands have finished.
	vk::command_buffer_chunk* dump_cb = nullptr;

	if (m_frame_dump.take_screen) [[unlikely]]
	{
		m_frame_dump.take_screen = false;

		if (!m_frame_dump.stop_reason.empty())
		{
			// A limit was reached: frame_dump_finish says which, and nothing more is written.
		}
		else if (m_swapchain->is_headless() || !vk::g_swapchain_transfer_src)
		{
			// Reading a WSI image needs TRANSFER_SRC, which the swapchain only asks for when frame
			// generation is on or PS3K_DUMP_PASSES was set at boot.
			m_frame_dump.index += "The screen buffer was not saved: this swapchain cannot be read back.\n";
		}
		else
		{
			frame_dump_copy copy;
			copy.width = m_swapchain->get_width();
			copy.height = m_swapchain->get_height();
			copy.format = m_swapchain->get_surface_format();
			copy.bpp = vk::get_format_texel_width(copy.format);
			copy.size = u64{copy.width} * copy.height * copy.bpp;
			copy.why = "screen";
			copy.desc = "the swapchain image, as it is handed to the display";
			copy.draws = umax;
			copy.name = fmt::format("%03u_screen_%ux%u.png", m_frame_dump.images + static_cast<u32>(m_frame_dump_pending.size()), copy.width, copy.height);
			copy.buf = std::make_unique<vk::buffer>(*m_device, copy.size,
				m_device->get_memory_mapping().host_visible_coherent, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT,
				VK_BUFFER_USAGE_TRANSFER_DST_BIT, 0, VMM_ALLOCATION_POOL_SYSTEM);

			vk::change_image_layout(*m_current_command_buffer, target_image, target_layout, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, subresource_range);
			target_layout = VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL;

			VkBufferImageCopy region{};
			region.imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 };
			region.imageExtent = { copy.width, copy.height, 1 };
			vkCmdCopyImageToBuffer(*m_current_command_buffer, target_image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, copy.buf->value, 1, &region);

			m_frame_dump_pending.push_back(std::move(copy));
		}

		if (!m_frame_dump_pending.empty())
		{
			vk::insert_global_memory_barrier(*m_current_command_buffer, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_HOST_BIT,
				VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_HOST_READ_BIT);
		}

		dump_cb = m_current_command_buffer;
	}

	if (pre_rotation)
	{
		// The turn: the assembled frame into the swapchain image, turned to the panel.
		vk::change_image_layout(*m_current_command_buffer, target_image, target_layout, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, subresource_range);
		m_prerotation_frame->current_layout = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;

		// Acquired images are undefined, and the turn writes every pixel of this one.
		vk::change_image_layout(*m_current_command_buffer, swapchain_image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, subresource_range);

		const auto turn_key = vk::get_renderpass_key(m_swapchain->get_surface_format());
		const VkRenderPass turn_pass = vk::get_renderpass(*m_device, turn_key);
		ensure(turn_pass != VK_NULL_HANDLE);

		auto* turn_fbo = vk::get_framebuffer(*m_device, m_swapchain->get_image_width(), m_swapchain->get_image_height(), VK_FALSE,
			turn_pass, m_swapchain->get_surface_format(), swapchain_image);
		turn_fbo->add_ref();

		switch (pre_rotation)
		{
		case 1:
			vk::get_overlay_pass<vk::present_rotation_pass_90>()->run(*m_current_command_buffer, turn_fbo, m_prerotation_frame.get(), turn_pass);
			break;
		case 2:
			vk::get_overlay_pass<vk::present_rotation_pass_180>()->run(*m_current_command_buffer, turn_fbo, m_prerotation_frame.get(), turn_pass);
			break;
		default:
			vk::get_overlay_pass<vk::present_rotation_pass_270>()->run(*m_current_command_buffer, turn_fbo, m_prerotation_frame.get(), turn_pass);
			break;
		}

		turn_fbo->release();

		target_image = swapchain_image;
		target_layout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
	}

	if (target_layout != present_layout)
	{
		vk::change_image_layout(*m_current_command_buffer, target_image, target_layout, present_layout, subresource_range);
	}

	queue_swap_request();

	if (dump_cb) [[unlikely]]
	{
		// The copies ride in this frame's own command buffers, so wait for the last one to land.
		if (!m_frame_dump_pending.empty())
		{
			dump_cb->wait(FRAME_PRESENT_TIMEOUT);
			frame_dump_write_pending();
		}

		frame_dump_finish();
	}

	m_ctx->stats.flip_time = m_profiler.duration();

	m_frame->flip(m_context);
	return true;
}

void VKGSRender::post_present()
{
	// Data sync
	const rsx::surface_scaling_config_t active_res_scaling_config =
	{
		.scale_percent = static_cast<u16>(g_cfg.video.resolution_scale_percent),
		.min_scalable_dimension = static_cast<u16>(g_cfg.video.min_scalable_dimension),
	};

	if (res() && active_res_scaling_config != res()->surface_cache.scaling_config())
	{
		// First, try to reclaim any memory since the res scale upgrade is so memory intensive
		if (const auto severity = vk::vmm_determine_memory_load_severity();
			severity > rsx::problem_severity::low && res()->surface_cache.handle_memory_pressure(*m_current_command_buffer, severity))
		{
			if (rsx::prof::enabled()) [[unlikely]] rsx::prof::g_flush_sites[19]++; flush_command_queue(true);
		}

		// Then apply the change
		res()->surface_cache.sync_scaling_config(*m_current_command_buffer, active_res_scaling_config);
		RSX(m_ctx)->resolution_scaling_config = active_res_scaling_config;

		// Finally reclaim any unused resources
		if (const auto severity = vk::vmm_determine_memory_load_severity();
			severity > rsx::problem_severity::low && res()->surface_cache.handle_memory_pressure(*m_current_command_buffer, severity))
		{
			if (rsx::prof::enabled()) [[unlikely]] rsx::prof::g_flush_sites[20]++; flush_command_queue(true);
		}
	}
#ifdef __APPLE__
	// Write the driver pipeline cache back during play, at most once a minute
	m_device->save_pipeline_cache(std::chrono::seconds(60));
#else
	// PS3K: the same during play on Android, so a kill from the background keeps what was compiled.
	m_device->flush_pipeline_cache_periodic(std::chrono::seconds(90));
#endif
}

#ifdef __APPLE__
// A free slot whose buffer holds size bytes, or null when every slot still waits for the GPU or the recorder.
VKGSRender::recording_readback_slot* VKGSRender::recording_readback_acquire(usz size)
{
	recording_readback_slot* slot = nullptr;
	for (auto& candidate : m_recording_readback)
	{
		if (!candidate.seq)
		{
			slot = &candidate;
			break;
		}
	}

	if (!slot)
	{
		return nullptr;
	}

	if (!slot->buffer || slot->buffer->size() < size)
	{
		if (slot->buffer)
		{
			slot->buffer->unmap();
			vk::get_resource_manager()->dispose(slot->buffer);
		}

		slot->buffer = std::make_unique<vk::buffer>(*m_device, utils::align(size, 0x100000), m_device->get_memory_mapping().host_visible_coherent,
			VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, VK_BUFFER_USAGE_TRANSFER_DST_BIT, 0, VMM_ALLOCATION_POOL_UNDEFINED);
		slot->data = static_cast<const u8*>(slot->buffer->map(0, slot->buffer->size()));
	}

	if (!m_recording_readback_marker)
	{
		m_recording_readback_marker = std::make_unique<vk::buffer>(*m_device, 0x100, m_device->get_memory_mapping().host_visible_coherent,
			VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, VK_BUFFER_USAGE_TRANSFER_DST_BIT, 0, VMM_ALLOCATION_POOL_UNDEFINED);
		auto markers = static_cast<u32*>(m_recording_readback_marker->map(0, sizeof(u32) * m_recording_readback.size()));
		std::memset(markers, 0, sizeof(u32) * m_recording_readback.size());
		m_recording_readback_markers = markers;
	}

	return slot;
}

// Called once the frame's copy into the slot is recorded: the marker write after it tells the drain the frame is in.
void VKGSRender::recording_readback_queue(recording_readback_slot& slot, u32 width, u32 height, bool bgra)
{
	auto& cmd = *m_current_command_buffer;
	const usz index = &slot - m_recording_readback.data();
	const usz size = usz{width} * height * 4;

	vk::insert_buffer_memory_barrier(cmd, slot.buffer->value, 0, size,
		VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_HOST_BIT,
		VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_HOST_READ_BIT);

	if (!++m_recording_readback_seq)
	{
		// 0 marks a free slot.
		++m_recording_readback_seq;
	}

	vkCmdFillBuffer(cmd, m_recording_readback_marker->value, index * sizeof(u32), sizeof(u32), m_recording_readback_seq);
	vk::insert_buffer_memory_barrier(cmd, m_recording_readback_marker->value, index * sizeof(u32), sizeof(u32),
		VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_HOST_BIT, VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_HOST_READ_BIT);

	slot.seq = m_recording_readback_seq;
	slot.width = width;
	slot.height = height;
	slot.bgra = bgra;
	slot.captured_us = get_system_time();
}

// RSX thread, every flip. Hands the recorder each finished frame, oldest first, timed from its capture, and frees the
// slots once recording has stopped.
void VKGSRender::recording_readback_drain()
{
	if (!m_recording_readback_markers)
	{
		return;
	}

	while (true)
	{
		recording_readback_slot* oldest = nullptr;
		for (auto& slot : m_recording_readback)
		{
			if (slot.seq && (!oldest || static_cast<s32>(slot.seq - oldest->seq) < 0))
			{
				oldest = &slot;
			}
		}

		if (!oldest)
		{
			break;
		}

		const usz index = oldest - m_recording_readback.data();
		if (atomic_storage<u32>::load(m_recording_readback_markers[index]) != oldest->seq)
		{
			// The queue completes in order, so nothing newer is in either.
			return;
		}

		std::atomic_thread_fence(std::memory_order_acquire);

		const usz size = usz{oldest->width} * oldest->height * 4;
		std::vector<u8> frame(oldest->data, oldest->data + size);
		oldest->seq = 0;
		g_fxo->get<utils::video_provider>().present_frame(std::move(frame), oldest->width * 4, oldest->width, oldest->height, oldest->bgra, oldest->captured_us);
	}

	if (g_recording_mode == recording_mode::stopped)
	{
		recording_readback_release(false);
	}
}

// device_idle: nothing is in flight, so the buffers go now rather than through the resource manager.
void VKGSRender::recording_readback_release(bool device_idle)
{
	const auto discard = [device_idle](std::unique_ptr<vk::buffer>& buffer)
	{
		if (!buffer)
		{
			return;
		}

		buffer->unmap();

		if (device_idle)
		{
			buffer.reset();
		}
		else
		{
			vk::get_resource_manager()->dispose(buffer);
		}
	};

	for (auto& slot : m_recording_readback)
	{
		discard(slot.buffer);
		slot = {};
	}

	discard(m_recording_readback_marker);
	m_recording_readback_markers = nullptr;
}
#endif
