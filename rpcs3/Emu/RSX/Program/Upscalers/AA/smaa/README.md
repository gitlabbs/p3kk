# SMAA 1x — таблицы и план порта

Файлы `AreaTex.h` (160×560, RG8) и `SearchTex.h` (64×16, R8) и `LICENSE.txt` взяты без изменений из
https://github.com/iryoku/smaa (лицензия MIT, совместима с GPL-2.0). В сборку пока **не подключены**
(нет в `CMakeLists.txt`): ядро их не видит, на сборку они не влияют.

Шейдеры `smaa_edges.glsl`, `smaa_weights.glsl`, `smaa_blend.glsl` написаны, компилятором не проверялись.

Три прохода, все compute, как `fxaa_shader.glsl` (8×8 группы, push constants):
1. **Края** (`smaa_edges.glsl`): по яркости, порог 0,1 → RG8 (маска краёв по x и y).
2. **Веса смешивания** (`smaa_weights.glsl`): поиск длины края (SearchTex) и площадь покрытия (AreaTex) → RGBA8.
3. **Смешивание** (`smaa_blend.glsl`): читает цвет и веса, пишет сглаженную картинку.

Нужно в ядре: два служебных образа (edges RG8, weights RGBA8 размером с кадр), две неизменные
текстуры из таблиц (загружаются один раз), обёртка по образцу `aa_upscale_pass`. Режим «SMAA» в
`aa_upscale_pass` вместо FXAA (настройка `Post AA`: 0 выкл, 1 FXAA, 2 SMAA).
