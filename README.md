# PS3K

Личный эмулятор PS3 для Android 16 (arm64). Ядро: RPCS3 в Android-порте ARMSX3, интерфейс на Kotlin/Compose (`android/ps3k-ui`), пакет `com.ps3k`.

Проект не содержит игр, прошивки, ключей и каталогов контента. Нужны только собственные копии: прошивка PS3 (BIOS) и игры, снятые со своей консоли.

## Возможности

- Библиотека игр, профили настроек для каждой игры, сохранения-слоты, трофеи.
- Фоновая подготовка (компиляция) игры: «Подготовить игру», адаптивное число потоков.
- Постобработка: FXAA, SMAA, Lanczos, пресеты рендера.
- Установка собственных пакетов `.pkg` / `.rap` через встроенный установщик.
- Расширения: zip-архив ставится вручную (раздел «Установка расширения»).

## Сборка

Нужны Android SDK, NDK 29, CMake 3.30, JDK 17. Ядро: `android/configure.sh`, затем ninja до `android/libps3k-core.so`, копия в `android/ps3k-ui/app/src/main/jniLibs/arm64-v8a/`, потом `./gradlew :app:assembleGithubDebug` в `android/ps3k-ui`. CI: `.github/workflows/ps3k.yml` (полная сборка при `[build]` в сообщении коммита).

## Документы

`docs/design/`: smaa, p3fg, compile, upstream-1.7.6, upstream-1.8, achievements, settings-audit, legacy-cleanup.

## Лицензия

GPL-2.0-only (RPCS3 и ARMSX3). См. `LICENSE` и `NOTICE.md`.
