#pragma once

#include "../vkutils/sampler.h"
#include "../VKCompute.h"

#include "upscaling.h"

namespace vk
{
	// Post-process anti-aliasing (FXAA) run on the output of whatever upscaler is selected.
	namespace AA
	{
		class fxaa_pass : public compute_task
		{
			std::unique_ptr<vk::sampler> m_sampler;
			const vk::image_view* m_input_image = nullptr;
			const vk::image_view* m_output_image = nullptr;

			// dstSize@0 uvOffset@8 uvScale@16 invSrcSize@24 strength@32 -> 9 words (36 bytes)
			std::array<u32, 9> m_constants_buf{};

			std::vector<glsl::program_input> get_inputs() override;
			void bind_resources(const vk::command_buffer&) override;

		public:
			fxaa_pass();

			void run(const vk::command_buffer& cmd,
				vk::viewable_image* src,
				vk::viewable_image* dst,
				const size2u& output_size,
				const f32 uv_offset[2],
				const f32 uv_scale[2],
				f32 strength);
		};
	}

	// Wraps another upscaler: runs it without committing, filters its result, then commits.
	class aa_upscale_pass : public upscaler
	{
		std::unique_ptr<vk::upscaler> m_inner;
		std::unique_ptr<vk::viewable_image> m_output_left;
		std::unique_ptr<vk::viewable_image> m_output_right;

		void dispose_images();
		bool initialize_image(u32 w, u32 h, rsx::flags32_t mode);

	public:
		explicit aa_upscale_pass(std::unique_ptr<vk::upscaler> inner)
			: m_inner(std::move(inner))
		{
		}

		~aa_upscale_pass() override;

		bool is_rendering_pass() const override { return m_inner && m_inner->is_rendering_pass(); }

		vk::viewable_image* scale_output(
			const vk::command_buffer& cmd,
			vk::viewable_image* src,
			VkImage present_surface,
			VkImageLayout present_surface_layout,
			const VkImageBlit& request,
			rsx::flags32_t mode
		) override;
	};
}
