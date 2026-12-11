#pragma once

// P3FG: каркас генерации кадров. НЕ подключён к сборке (нет в CMakeLists.txt) и ничего не делает;
// описание и стадии: docs/design/p3fg.md.

#include "../vkutils/image.h"

#include <array>
#include <memory>

namespace vk
{
	namespace P3FG
	{
		// Кольцо из двух последних настоящих кадров.
		struct frame_ring
		{
			std::array<std::unique_ptr<vk::viewable_image>, 2> frames;
			u64 counter = 0;            // сколько настоящих кадров показано
			u64 generated = 0;          // сколько сгенерировано
			u64 fallbacks = 0;          // сколько раз вернулись к настоящему кадру

			vk::viewable_image* previous() const { return frames[(counter + 1) & 1].get(); }
			vk::viewable_image* current() const { return frames[counter & 1].get(); }
		};
	}
}
