#include "stdafx.h"
#include "p3fg.h"

#include "../vkutils/barriers.h"
#include "../vkutils/sampler.h"
#include "../VKHelpers.h"
#include "../VKResourceManager.h"
#include "../VKCompute.h"

#include "Emu/system_config.h"

#include <array>
#include <chrono>

namespace vk
{
	namespace P3FG
	{
		namespace
		{
			// Общая обвязка: N текстур + M storage-образов + push-константы (до 32 байт).
			class p3fg_task : public compute_task
			{
				std::unique_ptr<vk::sampler> m_sampler;
				std::array<const vk::image_view*, 4> m_sampled{};
				std::array<const vk::image_view*, 2> m_stored{};
				u32 m_n_sampled;
				u32 m_n_stored;
				std::array<u32, 8> m_pc{};

				std::vector<glsl::program_input> get_inputs() override
				{
					std::vector<vk::glsl::program_input> inputs;
					for (u32 i = 0; i < m_n_sampled; ++i)
					{
						inputs.push_back(glsl::program_input::make(::glsl::program_domain::glsl_compute_program,
							"sampled" + std::to_string(i), vk::glsl::input_type_texture, 0, i));
					}

					for (u32 i = 0; i < m_n_stored; ++i)
					{
						inputs.push_back(glsl::program_input::make(::glsl::program_domain::glsl_compute_program,
							"stored" + std::to_string(i), vk::glsl::input_type_storage_texture, 0, m_n_sampled + i));
					}

					auto result = compute_task::get_inputs();
					result.insert(result.end(), inputs.begin(), inputs.end());
					return result;
				}

				void bind_resources(const vk::command_buffer&) override
				{
					if (!m_sampler)
					{
						const auto pdev = vk::get_current_renderer();
						m_sampler = std::make_unique<vk::sampler>(*pdev,
							VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE, VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE, VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
							VK_FALSE, 0.f, 1.f, 0.f, 0.f, VK_FILTER_LINEAR, VK_FILTER_LINEAR, VK_SAMPLER_MIPMAP_MODE_NEAREST, VK_BORDER_COLOR_FLOAT_OPAQUE_BLACK);
					}

					for (u32 i = 0; i < m_n_sampled; ++i)
					{
						m_program->bind_uniform({ *m_sampled[i], *m_sampler }, 0, i);
					}

					for (u32 i = 0; i < m_n_stored; ++i)
					{
						m_program->bind_uniform({ *m_stored[i] }, 0, m_n_sampled + i);
					}
				}

			protected:
				p3fg_task(const char* source, u32 sampled, u32 stored, u32 push_bytes)
					: m_n_sampled(sampled), m_n_stored(stored)
				{
					m_src = source;
					ssbo_count = 0;
					use_push_constants = true;
					push_constants_size = push_bytes;
					create();
				}

			public:
				void dispatch(const vk::command_buffer& cmd,
					std::initializer_list<const vk::image_view*> sampled,
					std::initializer_list<const vk::image_view*> stored,
					std::initializer_list<u32> push,
					u32 groups_x, u32 groups_y)
				{
					u32 i = 0;
					for (auto* v : sampled) m_sampled[i++] = v;
					i = 0;
					for (auto* v : stored) m_stored[i++] = v;
					i = 0;
					m_pc.fill(0);
					for (u32 w : push) m_pc[i++] = w;

					if (!m_program)
					{
						load_program(cmd);
					}

					vkCmdPushConstants(cmd, m_program->layout(), VK_SHADER_STAGE_COMPUTE_BIT, 0, push_constants_size, m_pc.data());
					compute_task::run(cmd, groups_x, groups_y, 1);
				}
			};

			struct luma_task : p3fg_task
			{
				luma_task() : p3fg_task(
#include "Emu/RSX/Program/P3FG/luma.glsl"
					, 1, 2, 16) {}
			};

			struct motion_task : p3fg_task
			{
				motion_task() : p3fg_task(
#include "Emu/RSX/Program/P3FG/motion.glsl"
					, 2, 1, 16) {}
			};

			struct interp_task : p3fg_task
			{
				interp_task() : p3fg_task(
#include "Emu/RSX/Program/P3FG/interp.glsl"
					, 3, 1, 24) {}
			};

			struct slot
			{
				std::unique_ptr<vk::viewable_image> color; // RGBA8, область кадра
				std::unique_ptr<vk::viewable_image> luma;  // R32F, 1/4 размера
			};

			struct state
			{
				std::array<slot, 2> ring;
				std::unique_ptr<vk::viewable_image> motion; // RGBA16F, блоки 8x8 карты яркости (32x32 пикселя кадра)
				std::unique_ptr<vk::viewable_image> output; // RGBA8, промежуточный кадр
				u32 width = 0;
				u32 height = 0;
				u64 counter = 0;       // сколько кадров попало в кольцо
				bool unsupported = false;

				// Счётчики для лога.
				u64 generated = 0;
				u64 resets = 0;
				u64 record_ns = 0;
				std::chrono::steady_clock::time_point last_report = std::chrono::steady_clock::now();
				u64 reported_generated = 0;
				u64 reported_ns = 0;
			};

			state g_state;

			std::unique_ptr<vk::viewable_image> make_image(u32 w, u32 h, VkFormat format, VkImageUsageFlags usage)
			{
				const auto pdev = vk::get_current_renderer();
				return std::make_unique<vk::viewable_image>(
					*pdev,
					pdev->get_memory_mapping().device_local,
					VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT,
					VK_IMAGE_TYPE_2D,
					format,
					w, h, 1, 1, 1, VK_SAMPLE_COUNT_1_BIT,
					VK_IMAGE_LAYOUT_UNDEFINED,
					VK_IMAGE_TILING_OPTIMAL,
					usage,
					VK_IMAGE_CREATE_ALLOW_NULL_RPCS3,
					VMM_ALLOCATION_POOL_SWAPCHAIN,
					RSX_FORMAT_CLASS_COLOR);
			}

			bool format_ok(VkFormat format)
			{
				const auto pdev = vk::get_current_renderer();
				const VkFlags need = VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT | VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT;
				return (pdev->get_format_properties(format).optimalTilingFeatures & need) == need;
			}

			void drop_images(state& s)
			{
				auto drop = [](std::unique_ptr<vk::viewable_image>& image)
				{
					if (image) vk::get_resource_manager()->dispose(image);
				};

				for (auto& r : s.ring)
				{
					drop(r.color);
					drop(r.luma);
				}

				drop(s.motion);
				drop(s.output);
				s.width = s.height = 0;
				s.counter = 0;
			}

			// Переход образа: описывает и зависимость от предыдущей записи/чтения в compute и в показе.
			void transition(const vk::command_buffer& cmd, vk::viewable_image* image, VkImageLayout to)
			{
				vk::insert_image_memory_barrier(cmd,
					image->value,
					image->current_layout, to,
					VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
					VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
					VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_TRANSFER_READ_BIT,
					VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_TRANSFER_READ_BIT,
					{ VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 });
				image->current_layout = to;
			}

			const vk::image_view* view_of(vk::viewable_image* image)
			{
				return image->get_view(rsx::default_remap_vector.with_encoding(VK_REMAP_IDENTITY));
			}
		}

		vk::viewable_image* process(const vk::command_buffer& cmd, vk::viewable_image* src, u32 w, u32 h)
		{
			auto& s = g_state;
			if (s.unsupported || !src || w < 64 || h < 64)
			{
				return nullptr;
			}

			const auto t0 = std::chrono::steady_clock::now();

			if (s.width != w || s.height != h || !s.output)
			{
				if (!format_ok(VK_FORMAT_R8G8B8A8_UNORM) || !format_ok(VK_FORMAT_R32_SFLOAT) || !format_ok(VK_FORMAT_R16G16B16A16_SFLOAT))
				{
					rsx_log.error("P3FG: нет поддержки форматов RGBA8/R32F/RGBA16F для storage+sampled; генерация кадров отключена.");
					s.unsupported = true;
					return nullptr;
				}

				drop_images(s);
				const u32 lw = (w + 3) / 4;
				const u32 lh = (h + 3) / 4;
				const u32 bw = (lw + 7) / 8;
				const u32 bh = (lh + 7) / 8;
				const VkFlags rw = VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
				for (auto& r : s.ring)
				{
					r.color = make_image(w, h, VK_FORMAT_R8G8B8A8_UNORM, rw);
					r.luma = make_image(lw, lh, VK_FORMAT_R32_SFLOAT, rw);
				}

				s.motion = make_image(bw, bh, VK_FORMAT_R16G16B16A16_SFLOAT, rw);
				s.output = make_image(w, h, VK_FORMAT_R8G8B8A8_UNORM, rw | VK_IMAGE_USAGE_TRANSFER_SRC_BIT);
				s.width = w;
				s.height = h;
				s.resets++;
				rsx_log.notice("P3FG: кольцо %ux%u, яркость %ux%u, карта движения %ux%u", w, h, lw, lh, bw, bh);
			}

			const u32 lw = (w + 3) / 4;
			const u32 lh = (h + 3) / 4;
			const u32 bw = (lw + 7) / 8;
			const u32 bh = (lh + 7) / 8;

			auto& cur = s.ring[s.counter & 1];
			auto& prev = s.ring[(s.counter + 1) & 1];
			const bool have_prev = s.counter > 0;

			// Проход 1: кадр -> копия + яркость.
			src->push_layout(cmd, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
			vk::insert_image_memory_barrier(cmd,
				src->value,
				src->current_layout, src->current_layout,
				VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_VERTEX_SHADER_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
				VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
				VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_TRANSFER_WRITE_BIT,
				VK_ACCESS_SHADER_READ_BIT,
				{ src->aspect(), 0, src->mipmaps(), 0, src->layers() });

			transition(cmd, cur.color.get(), VK_IMAGE_LAYOUT_GENERAL);
			transition(cmd, cur.luma.get(), VK_IMAGE_LAYOUT_GENERAL);

			vk::get_compute_task<luma_task>()->dispatch(cmd,
				{ view_of(src) }, { view_of(cur.color.get()), view_of(cur.luma.get()) },
				{ w, h, lw, lh }, (lw + 7) / 8, (lh + 7) / 8);

			vk::insert_image_memory_barrier(cmd,
				src->value,
				src->current_layout, src->current_layout,
				VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
				VK_PIPELINE_STAGE_VERTEX_SHADER_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
				0, 0,
				{ src->aspect(), 0, src->mipmaps(), 0, src->layers() });
			src->pop_layout(cmd);

			vk::viewable_image* result = nullptr;
			if (have_prev)
			{
				// Яркость и цвет обоих кадров читаются как текстуры.
				transition(cmd, cur.luma.get(), VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
				transition(cmd, cur.color.get(), VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
				if (prev.luma->current_layout != VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL) transition(cmd, prev.luma.get(), VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
				if (prev.color->current_layout != VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL) transition(cmd, prev.color.get(), VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

				// Проход 2: движение. Одна группа на блок.
				transition(cmd, s.motion.get(), VK_IMAGE_LAYOUT_GENERAL);
				vk::get_compute_task<motion_task>()->dispatch(cmd,
					{ view_of(prev.luma.get()), view_of(cur.luma.get()) }, { view_of(s.motion.get()) },
					{ lw, lh, bw, bh }, bw, bh);
				transition(cmd, s.motion.get(), VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

				// Проход 3: промежуточный кадр.
				transition(cmd, s.output.get(), VK_IMAGE_LAYOUT_GENERAL);
				const f32 block_scale = 32.f;
				const f32 min_conf = 0.15f;
				vk::get_compute_task<interp_task>()->dispatch(cmd,
					{ view_of(prev.color.get()), view_of(cur.color.get()), view_of(s.motion.get()) }, { view_of(s.output.get()) },
					{ w, h, bw, bh, std::bit_cast<u32>(block_scale), std::bit_cast<u32>(min_conf) },
					(w + 7) / 8, (h + 7) / 8);
				transition(cmd, s.output.get(), VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

				result = s.output.get();
				s.generated++;
			}

			s.counter++;
			s.record_ns += std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now() - t0).count();
			return result;
		}

		void reset()
		{
			g_state.counter = 0;
		}

		void destroy()
		{
			drop_images(g_state);
		}

		std::string take_stats()
		{
			auto& s = g_state;
			const auto now = std::chrono::steady_clock::now();
			const double secs = std::chrono::duration<double>(now - s.last_report).count();
			if (secs < 5.0 || !s.output)
			{
				return {};
			}

			const u64 n = s.generated - s.reported_generated;
			const u64 ns = s.record_ns - s.reported_ns;
			s.last_report = now;
			s.reported_generated = s.generated;
			s.reported_ns = s.record_ns;
			return fmt::format("P3FG: %.1f сгенерированных кадров/с, запись команд %.0f мкс/кадр, кольцо %ux%u, пересозданий %llu",
				n / secs, n ? static_cast<double>(ns) / 1000.0 / n : 0.0, s.width, s.height, s.resets);
		}
	}
}
