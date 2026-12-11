# План обновления ядра до ARMSX3 1.8

Решено 2026-12-09. Источник: <https://github.com/ARMSX2/ARMSX3/archive/refs/tags/1.8.zip> (тег `1.8`, 2026-12-08, versionCode 123).
Сравнение 1.7.6 → 1.8: 112 файлов, +4815/−306. Один сквош-коммит, поэтому разбирать пришлось по диффу.

## Правило
Не мерж. Выборочный перенос после того, как текущая пачка собрана и проверена на S22+ (Exynos 2200, Xclipse 920, не Mali и не Adreno).

## Разбор по группам

| Группа | Файлы | Решение |
|---|---|---|
| iOS | `ios/**` (в т.ч. `zerofg-apple.patch`, тесты), `include_game_cache` под `__APPLE__` | не нужно |
| Переводы | 19 файлов `i18n/*.json` | не нужно (у нас свой `Ru.kt`) |
| Mali (`MaliSX2`) | `VKRenderPass.*`, `VKRenderTargets.*` (отложенная очистка), `VKDraw.cpp` (чтение цели без барьера), `device.*` | не переносим: Xclipse это RDNA 2, правки трогают рендер-пассы, где лежат наши FXAA/SMAA/P3FG. Вернуться, только если замеры покажут выигрыш |
| Подсказка про драйвер Qualcomm | `VKProgramPipeline.*`, `armsx3-core.cpp` (`_armsx3_takeDriverHint`) | не нужно (Samsung/Exynos) |
| Обновление приложения | `UpdaterEntry.kt`, `DiscordPresence.kt`, `CustomDriver.kt`, `GameErrorBanner.kt` | не нужно (без Discord) |
| ZCULL | `RSXZCULL.cpp`, `RSXThread.cpp`, `RSXFIFO.cpp` | кандидат: флаг «страницы сняты» читается без блокировки, исправлена блокировка FIFO |
| ISO | `rpcs3/Loader/ISO.cpp`, `unpkg.cpp` | кандидат: защита от битых записей и рекурсии, нулевые байты заполнения |
| NP | `sceNp.cpp`, `np_handler.cpp` | кандидат: проверка entitlement, код `SCE_NP_ERROR_ID_NOT_FOUND`; сверить с нашим `Ps3kFeatures.RPCN=false` |
| Память/профайлер | `vm.cpp`, `vm_native.cpp`, `perf_monitor.cpp`, `rsx_profiler.*`, `System.cpp` | кандидат по выбору: сводка RSS по `/proc/self/smaps` полезна для замеров |
| CPU | `PPUThread.cpp`, `SPUThread.cpp`, `sys_process.cpp` | посмотреть дифф вручную |
| Шейдеры | `FragmentInterpreter.glsl`, `RSXFragmentTextureOps.glsl`, `VKFragmentProgram.cpp`, `VKShaderInterpreter.cpp` | посмотреть: возможны правки корректности |
| LLVM | `3rdparty/llvm/llvm` | проверить версию подмодуля, на сборку влияет |
| Версия | `build.gradle.kts` | только `versionName` по своей схеме |

## Порядок работ
1. Дождаться зелёной полной сборки и проверки текущей пачки на устройстве.
2. Скачать тег `1.8`, сверить с `1.7.6` ещё раз по файлам из «кандидатов».
3. Переносить по одной группе, каждая отдельным коммитом с `[build]`, сборка CI после каждой.
4. Наши защищённые файлы (FXAA, Lanczos, SMAA, P3FG, `Post FXAA`, `ps3k-core.cpp`, удалённые Remote Play/XMB/порталы) не перезаписывать целиком.
5. Лицензии и README после переноса.

## Открыто
- Нужно ли что-то из пунктов 1.7.5 (тег есть, не разбирался).
- LOAD_OP_CLEAR из плана 1.7.6 теперь связан с Mali-правками 1.8 и, вероятно, отпадает.

## Ход переноса (2026-12-10)
Перенесено (в локальных коммитах, ждёт сборки):
- `PPUThread.cpp`: слэб PPU-шлюза 8 КиБ → 64 КиБ (функции > 8 КиБ, Prototype 2 и Max Payne 3, затирали кадр вызывающего). Затрагивает ARM64 напрямую.
- `RSXZCULL.cpp`: гонка по флагу страниц отчётов (флаг поднимается последним, чтение без блокировки, нет блокировки FIFO под замком страниц). Патч применился без конфликтов.
- `sceNp.cpp`, `np_handler.cpp`: `sceNpManagerGetEntitlementById` с нулевым указателем на результат больше не ошибка, нет записи возвращает `ID_NOT_FOUND`.
- `SPUThread.cpp`: `status_npc.notify_all()` вместо `notify_one()` при остановке SPU.

Проверено и не переносится:
- `ISO.cpp` (161 строка), `vm_native.cpp`, `vm.cpp`, часть `SPUThread.cpp` (DMA/MMIO): под `__APPLE__`, для Android не нужны.
- `RSXFIFO.cpp` (parked jump, Ridge Racer 7 / Super Robot Wars): в нашей базе этого кода нет, патч не применяется.
- `RSXThread.cpp` (профайлер по переменной окружения): не нужно.
- Шейдеры (`FragmentInterpreter.glsl`, `RSXFragmentTextureOps.glsl`, `VKFragmentProgram.cpp`, `VKShaderInterpreter.cpp`): ещё не смотрел; рядом с нашими FXAA/SMAA, требуют осторожности.
- Перенесён также `FragmentInterpreter.glsl` (исправления IFE и REP интерпретатора фрагментных шейдеров).
- `try_compile`/`try_link` (шейдер или конвейер, не создавшийся в драйвере, пропускает свои отрисовки вместо остановки игры): патч применяется, но вплетён в Mali-правки (`get_malisx2`, `renderpass_has_input_attachments`, `note_failed_programs` и `VKGSRender::load_program`), которых у нас нет. Нужно аккуратно вынуть только логику пропуска отрисовок; отдельная задача, не переносить патчем целиком.
