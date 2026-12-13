# 🧠 Deep3Run

**Android ИИ-агент для разработки прямо на телефоне.**

Deep3Run = база [Aether](https://github.com/aether-aiagent/aether) (интерфейс, модели и провайдеры, браузер, Shizuku/Wireless ADB, плагины/MCP, редактор, локальные модели) + уникальные фичи проекта **deep2run**, которые портируются в эту базу постепенно (см. [PORTING_PLAN.md](PORTING_PLAN.md)).

[![Build](https://github.com/Garickbox/deep3run/actions/workflows/build.yml/badge.svg)](https://github.com/Garickbox/deep3run/actions)
[![minSdk](https://img.shields.io/badge/minSdk-26-16a34a)](https://developer.android.com/about/versions/oreo)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

[📥 Скачать последний APK](https://github.com/Garickbox/deep3run/releases/latest) · [📦 Все релизы](https://github.com/Garickbox/deep3run/releases) · [🐛 Сообщить об ошибке](https://github.com/Garickbox/deep3run/issues)

## Что это сейчас

- Полная кодовая база Aether, ребрендированная в Deep3Run:
  `applicationId = "com.garickbox.deep3run"`, название приложения Deep3Run,
  диплинки `aether://` и `deep3run://`, апдейт-чекер смотрит релизы этого репозитория.
- Внутренний пакет/Kotlin-неймспейс намеренно оставлен `com.aether.app` —
  переименование 1878+ ссылок сломало бы Shizuku-компат и внутренние пути.
- CI (`.github/workflows/build.yml`) на каждый пуш в `main` гоняет
  `:app:testDebugUnitTest` и собирает релизный APK (`-PfastApk`, без R8),
  публикует его релизом `build-N`.

## Дальше по плану

Портирование фич deep2run в эту базу — по приоритету: генератор ГОСТ `.docx`,
OCR Tesseract (рус/eng) с кэшем, SAF-патчи с diff-подтверждением и бэкапом,
импорт скиллов `.deepapk/.deep2run/.deep3run`, GitHub Scout/CI, пулы воркеров,
локальный API, мигратор данных. Детали — в [PORTING_PLAN.md](PORTING_PLAN.md).

## Лицензия и авторство

MIT, см. [LICENSE](LICENSE) и [NOTICE.md](NOTICE.md): база Aether — Copyright (c) 2026 Sanuu7, проект Deep3Run и портируемые фичи deep2run — Copyright (c) 2026 Garickbox.
