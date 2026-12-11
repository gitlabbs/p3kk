#include "../../vkutils/barriers.h"
#include "../../VKHelpers.h"
#include "../../VKResourceManager.h"

#include "../aa_pass.h"

#include "Emu/system_config.h"

namespace vk
{
	namespace AA
	{
		fxaa_pass::fxaa_pass()
		{
			m_src =
				#include "Emu/RSX/Program/Upscalers/AA/fxaa_shader.glsl"
			;

			std::fill(m_constants_buf.begin(), m_constants_buf.end(), 0u);

			ssbo_count = 0;

			use_push_constants = true;
			push_constants_size = 36;

			create();
		}

		std::vector<glsl::program_input> fxaa_pass::get_inputs()
		{
			std::vector<vk::glsl::program_input> inputs =
			{
				glsl::program_input::make(::glsl::program_domain::glsl_compute_program, "InputTexture", vk::glsl::input_type_texture, 0, 0),
				glsl::program_input::make(::glsl::program_domain::glsl_compute_program, "OutputTexture", vk::glsl::input_type_storage_texture, 0, 1),
			};

			auto result = compute_task::get_inputs();
			result.insert(result.end(), inputs.begin(), inputs.end());
			return result;
		}

		void fxaa_pass::bind_resources(const vk::command_buffer& /*cmd*/)
		{
			if (!m_sampler)
			{
				const auto pdev = vk::get_current_renderer();
				m_sampler = std::make_unique<vk::sampler>(*pdev,
					VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE, VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE, VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
					VK_FALSE, 0.f, 1.f, 0.f, 0.f, VK_FILTER_LINEAR, VK_FILTER_LINEAR, VK_SAMPLER_MIPMAP_MODE_NEAREST, VK_BORDER_COLOR_FLOAT_OPAQUE_BLACK);
			}

			m_program->bind_uniform({ *m_input_image, *m_sampler }, 0, 0);
			m_program->bind_uniform({ *m_output_image }, 0, 1);
		}

		void fxaa_pass::run(const vk::command_buffer& cmd,
			vk::viewable_image* src,
			vk::viewable_image* dst,
			const size2u& output_size,
			const f32 uv_offset[2],
			const f32 uv_scale[2],
			f32 strength)
		{
			m_input_image = src->get_view(rsx::default_remap_vector.with_encoding(VK_REMAP_IDENTITY));
			m_output_image = dst->get_view(rsx::default_remap_vector.with_encoding(VK_REMAP_IDENTITY));

			const f32 src_w = static_cast<f32>(src->width());
			const f32 src_h = static_cast<f32>(src->height());

			auto write_u32 = [this](usz word, u32 v) { m_constants_buf[word] = v; };
			auto write_f32 = [this](usz word, f32 v) { m_constants_buf[word] = std::bit_cast<u32>(v); };

			write_u32(0, output_size.width);
			write_u32(1, output_size.height);
			write_f32(2, uv_offset[0]);
			write_f32(3, uv_offset[1]);
			write_f32(4, uv_scale[0]);
			write_f32(5, uv_scale[1]);
			write_f32(6, 1.f / src_w);
			write_f32(7, 1.f / src_h);
			write_f32(8, strength);

			if (!m_program)
			{
				load_program(cmd);
			}

			ensure(push_constants_size <= (m_constants_buf.size() * sizeof(decltype(m_constants_buf)::value_type)));
			vkCmdPushConstants(cmd, m_program->layout(), VK_SHADER_STAGE_COMPUTE_BIT, 0, push_constants_size, m_constants_buf.data());

			constexpr auto wg_size = 8;
			compute_task::run(cmd, utils::aligned_div(output_size.width, wg_size), utils::aligned_div(output_size.height, wg_size), 1);
		}
	}

	aa_upscale_pass::~aa_upscale_pass()
	{
		dispose_images();
	}

	void aa_upscale_pass::dispose_images()
	{
		if (m_output_left) vk::get_resource_manager()->dispose(m_output_left);
		if (m_output_right) vk::get_resource_manager()->dispose(m_output_right);
	}

	bool aa_upscale_pass::initialize_image(u32 w, u32 h, rsx::flags32_t mode)
	{
		const auto pdev = vk::get_current_renderer();

		VkFormat data_format = VK_FORMAT_UNDEFINED;
		const VkFlags required = VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT | VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT | VK_FORMAT_FEATURE_TRANSFER_SRC_BIT;

		// RGBA8 first: the shader declares its output as rgba8.
		for (const auto format : { VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_B8G8R8A8_UNORM })
		{
			if ((pdev->get_format_properties(format).optimalTilingFeatures & required) == required)
			{
				data_format = format;
				break;
			}
		}

		if (data_format == VK_FORMAT_UNDEFINED)
		{
			rsx_log.error("FXAA: no writable output format is available; filter skipped.");
			return false;
		}

		rsx_log.notice("FXAA: %ux%u output", w, h);

		const VkFlags usage = VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
		auto make = [&]()
		{
			return std::make_unique<vk::viewable_image>(
				*pdev,
				pdev->get_memory_mapping().device_local,
				VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT,
				VK_IMAGE_TYPE_2D,
				data_format,
				w, h, 1, 1, 1, VK_SAMPLE_COUNT_1_BIT,
				VK_IMAGE_LAYOUT_UNDEFINED,
				VK_IMAGE_TILING_OPTIMAL,
				usage,
				VK_IMAGE_CREATE_ALLOW_NULL_RPCS3,
				VMM_ALLOCATION_POOL_SWAPCHAIN,
				RSX_FORMAT_CLASS_COLOR);
		};

		if (mode & UPSCALE_LEFT_VIEW)
		{
			if (m_output_left) vk::get_resource_manager()->dispose(m_output_left);
			m_output_left = make();
		}

		if (mode & UPSCALE_RIGHT_VIEW)
		{
			if (m_output_right) vk::get_resource_manager()->dispose(m_output_right);
			m_output_right = make();
		}

		return true;
	}

	vk::viewable_image* aa_upscale_pass::scale_output(
		const vk::command_buffer& cmd,
		vk::viewable_image* src,
		VkImage present_surface,
		VkImageLayout present_surface_layout,
		const VkImageBlit& request,
		rsx::flags32_t mode)
	{
		m_inner->set_present_format(m_present_format);

		const bool commit = (mode & UPSCALE_AND_COMMIT) != 0;

		// The inner upscaler runs without committing, so it hands its picture back instead of
		// blitting it to the swapchain.
		vk::viewable_image* image = m_inner->scale_output(cmd, src, VK_NULL_HANDLE, VK_IMAGE_LAYOUT_UNDEFINED, request, mode & ~UPSCALE_AND_COMMIT);

		auto finish_plain = [&](vk::viewable_image* img, const VkImageBlit& rq) -> vk::viewable_image*
		{
			if (!commit) return img;
			img->push_layout(cmd, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
			vkCmdBlitImage(cmd, img->value, img->current_layout, present_surface, present_surface_layout, 1, &rq, VK_FILTER_LINEAR);
			img->pop_layout(cmd);
			return nullptr;
		};

		if (!image || !g_cfg.video.post_fxaa)
		{
			return image ? finish_plain(image, request) : nullptr;
		}

		// The picture is either the whole inner output (it upscaled) or the displayed rectangle
		// of the source (it passed the source through).
		const bool upscaled = image != src;
		f32 x0 = 0.f, y0 = 0.f;
		u32 w, h;
		if (upscaled)
		{
			w = image->width();
			h = image->height();
		}
		else
		{
			x0 = static_cast<f32>(std::min(request.srcOffsets[0].x, request.srcOffsets[1].x));
			y0 = static_cast<f32>(std::min(request.srcOffsets[0].y, request.srcOffsets[1].y));
			w = static_cast<u32>(std::abs(request.srcOffsets[1].x - request.srcOffsets[0].x));
			h = static_cast<u32>(std::abs(request.srcOffsets[1].y - request.srcOffsets[0].y));
		}

		if (w == 0 || h == 0 || (mode & (UPSCALE_LEFT_VIEW | UPSCALE_RIGHT_VIEW)) == (UPSCALE_LEFT_VIEW | UPSCALE_RIGHT_VIEW))
		{
			return finish_plain(image, request);
		}

		auto& out = (mode & UPSCALE_LEFT_VIEW) ? m_output_left : m_output_right;
		if (!out || out->width() != w || out->height() != h)
		{
			if (!initialize_image(w, h, mode) || !out)
			{
				return finish_plain(image, request);
			}
		}

		const f32 iw = static_cast<f32>(image->width());
		const f32 ih = static_cast<f32>(image->height());
		const f32 uv_offset[2] = { x0 / iw, y0 / ih };
		const f32 uv_scale[2] = { static_cast<f32>(w) / iw, static_cast<f32>(h) / ih };

		auto* task = vk::get_compute_task<vk::AA::fxaa_pass>();

		image->push_layout(cmd, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

		vk::insert_image_memory_barrier(cmd,
			image->value,
			image->current_layout, image->current_layout,
			VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
			VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
			VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_TRANSFER_WRITE_BIT | VK_ACCESS_SHADER_WRITE_BIT,
			VK_ACCESS_SHADER_READ_BIT,
			{ image->aspect(), 0, image->mipmaps(), 0, image->layers() });

		vk::insert_image_memory_barrier(cmd,
			out->value,
			out->current_layout, VK_IMAGE_LAYOUT_GENERAL,
			VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
			VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
			VK_ACCESS_SHADER_WRITE_BIT,
			VK_ACCESS_SHADER_WRITE_BIT,
			{ VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 });

		out->current_layout = VK_IMAGE_LAYOUT_GENERAL;

		task->run(cmd, image, out.get(), { w, h }, uv_offset, uv_scale, 1.0f);

		vk::insert_image_memory_barrier(cmd,
			image->value,
			image->current_layout, image->current_layout,
			VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
			VK_PIPELINE_STAGE_VERTEX_SHADER_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
			0,
			0,
			{ image->aspect(), 0, image->mipmaps(), 0, image->layers() });

		image->pop_layout(cmd);

		if (!commit)
		{
			vk::insert_image_memory_barrier(cmd,
				out->value,
				out->current_layout, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
				VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
				VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
				VK_ACCESS_SHADER_WRITE_BIT,
				VK_ACCESS_SHADER_READ_BIT,
				{ VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 });

			out->current_layout = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
			return out.get();
		}

		vk::insert_image_memory_barrier(cmd,
			out->value,
			out->current_layout, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
			VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
			VK_PIPELINE_STAGE_TRANSFER_BIT,
			VK_ACCESS_SHADER_WRITE_BIT,
			VK_ACCESS_TRANSFER_READ_BIT,
			{ VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 });

		out->current_layout = VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL;

		VkImageBlit rq = request;
		rq.srcOffsets[0].x = 0;
		rq.srcOffsets[1].x = static_cast<s32>(w);
		rq.srcOffsets[0].y = 0;
		rq.srcOffsets[1].y = static_cast<s32>(h);

		// Preserve mirroring/flipping requested by the caller
		if (request.srcOffsets[0].x > request.srcOffsets[1].x) std::swap(rq.srcOffsets[0].x, rq.srcOffsets[1].x);
		if (request.srcOffsets[0].y > request.srcOffsets[1].y) std::swap(rq.srcOffsets[0].y, rq.srcOffsets[1].y);

		vkCmdBlitImage(cmd, out->value, out->current_layout, present_surface, present_surface_layout, 1, &rq, VK_FILTER_LINEAR);
		return nullptr;
	}
}
