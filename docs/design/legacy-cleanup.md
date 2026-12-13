# Остатки наследия ARMSX3: что осталось и как убирать (аудит 2026-12-07)

Правила: удаления кода — только когда есть проверка сборкой (Kotlin check ~2–5 мин, полная — долго); по одному пункту за коммит.

| Пункт | Что нашёл | Рекомендация | Риск |
|---|---|---|---|
| RPCN | 12 файлов; `rpcnGetConfig` (JNI + `PS3K.kt` + `Rpcs3Bridge`), баннер ошибок (`GameErrorBanner`), статус сети в `Settings` («2 = RPCN»), поллинг приглашений в `MainActivityRuntime` | Это не мёртвый код: онлайн-режим игр идёт через RPCN. Убирать только если решишь, что онлайн не нужен. Иначе оставить. | высокий |
| ANGLE/OpenGL | `useAngleOpenGL` в Kotlin уже не встречается; остались `GpuInfo` (3 файла) и комментарии про ANGLE в `MainActivityRuntime` | Удалить `GpuInfo`-ветки (проверка «Adreno» не нужна на Exynos) и комментарии. Небольшая правка Kotlin, проверяется Kotlin check. | низкий |
| Варианты `github`/`play`/`a11`/`a15` | `play` = только `Ps3kDocumentsProvider.kt` и манифест; `github` = манифест и лицензии; workflow собирает `GithubDebug` (`compileGithubDebugKotlin`, `assembleGithubDebug`) | Оставить один вариант = убрать flavor-размерность и поправить 2 команды в workflow. Делать одним коммитом, проверять Kotlin check. | средний |
| RetroAchievements | 9 файлов; 61 ключ `ra.*` в `ru.json` и 25 используемых из кода (меню паузы: сводка достижений, режим hardcore, rich presence); для PS3 функции нет | Убрать блок RA из `EmulationMenuViewModel/Screen`, потом ключи. Правка нескольких экранов. | средний |
| Портальные игрушки | `UsbPassthrough.kt` — реальный проброс USB-порталов (Skylanders); остальные упоминания — игры (Portal 2) | Это рабочая функция, не мусор. Оставить, если не нужна — решить отдельно. | — |
| iOS | `TARGET_OS_IPHONE` в 12 файлах; `__APPLE__` в ≈100 файлах — это апстрим-код RPCS3 для macOS, не iOS | `TARGET_OS_IPHONE` убрать (только 12 файлов); `__APPLE__` не трогать: правка апстрима без выгоды и усложняет слияния. | низкий / не нужно |

Порядок, когда будет сборка: ANGLE/`GpuInfo` → `TARGET_OS_IPHONE` → RetroAchievements → один flavor. RPCN и порталы — по отдельному решению.


## Статус 2026-12-12 (пачка 4)
- Сделано: один вариант сборки (flavor `github`/`play` убраны), блоки `TARGET_OS_IPHONE` (скрипт-«упрощатель» условий: TARGET_OS_IPHONE=0, `defined(__ANDROID__)`=1, остальное не трогает), остатки LSFG в `device.cpp`/`build-variants.sh`, `GpuInfo`.
- Не сделано (решение: только с проверкой сборкой по шагам): OpenGL-бэкенд и offscreen-режим swapchain; RPCN и порталы по решению пользователя.

## Шаг: оставшиеся `TARGET_OS_IPHONE` (2026-12-13)

Тем же скриптом, но с `__APPLE__ = 0`, убраны все директивы `#if`, где встречалось `TARGET_OS_IPHONE` (блоки Apple Silicon W^X, `DKIOC`, `UIView`, и т. д.): 27 файлов, −250 строк. Заголовки `system_config.h`, `system_config_types.h`, `display.h` теперь без условий iOS (настройки шейдерных цепочек и режим `shader` остаются безусловными, как и были на Android). Ключ кэша SPU в этой сборке и так меняется из-за правки `SPUCommonRecompiler.cpp`, поэтому заголовки трогали сейчас. Остались `#include <TargetConditionals.h>` внутри блоков `#ifdef __APPLE__` (на Android не компилируются). Не проверено сборкой.

- 2026-12-13: остатки RetroAchievements в Kotlin/Java убраны (только комментарии и описание полей `PlayTime.Progress`); кода RA не осталось.

## Шаг: OpenGL-бэкенд, часть 1 (2026-12-13)
Отключено, файлы ещё на диске: `RSXRendererFactory.cpp` (нет `GLGSRender`; `opengl` → Vulkan), `ps3k-core.cpp` (нет `#include GLGSRender.h`, хуки контекста пустые, `SetSupportedRenderers` = null+vulkan; сохранённый `opengl` System.cpp заменит на Vulkan по умолчанию, а Kotlin и так всегда пишет Vulkan), `rpcs3/Emu/CMakeLists.txt` (блок `RSX/GL/*` и `OpenGL_ES.cpp`/`GLSLES.cpp`), `3rdparty/CMakeLists.txt` (Android-ветка `3rdparty_opengl` теперь с `WITHOUT_OPENGL=1`, как у не-Android), `title.cpp`. Макрос `RSX_GLES` нигде не определялся, так что GL-контекст на Android и раньше не создавался.
Риск сборки: ссылки на `gl::`/`GL*` вне каталога GL (искал `#include` — остались только `CgBinaryProgram.cpp` под `WITHOUT_OPENGL` и `title.cpp`, оба поправлены). Если сборка упадёт на недостающем символе, это то, что я не нашёл поиском.
Часть 2: удалить `rpcs3/Emu/RSX/GL`, `3rdparty/spirv-cross` (+ ссылку `3rdparty::spirv-cross`), `android/tools/gen_gles_procs.py`, `SPIRVCommon` OpenGL-путь. Часть 3: offscreen-swapchain.
