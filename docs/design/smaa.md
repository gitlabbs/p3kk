# SMAA 1x — основа (локально, не в сборке)

Состояние: таблицы и лицензия добавлены в `rpcs3/Emu/RSX/Program/Upscalers/AA/smaa/` и **не
подключены** к сборке. См. README рядом с ними.

Остаётся:
- [x] порт трёх проходов в GLSL-compute (`smaa_edges.glsl`, `smaa_weights.glsl`, `smaa_blend.glsl`): яркость, поиск длины краёв с угловым скруглением, без диагоналей; **не проверены компилятором** (в этом окружении нет glslang) и не подключены к сборке;
- [ ] диагональные паттерны (`SMAACalculateDiagWeights`) как следующий шаг качества;
- [ ] загрузка `AreaTex`/`SearchTex` в `vk::viewable_image` (один раз, staging-буфер);
- [ ] расширить `aa_upscale_pass`: режим 2 = три прохода вместо одного;
- [ ] настройка `Post AA` (enum) вместо `Post FXAA` (bool), переход в Kotlin (поле `fxaa` → `aaMode`);
- [ ] замер: цель ≤ 1,5 мс на 1080p (S22+).
