# Deep3Run — план портирования фич deep2run в Aether-базу

**База:** Aether (MIT, Copyright (c) 2026 Sanuu7 — см. NOTICE.md).
**Донор фич:** deep2run (Garickbox). До смены базы deep3run успел побыть
каркасом на deep2run с первым портом `SecretRedactor` из Aether; в Aether
SecretRedactor есть родной, поэтому тот порт не переносится.

## Сделано при смене базы

- [x] Дерево deep3run заменено на Aether (коммит поверх истории, без force)
- [x] Ребрендинг: `applicationId = "com.garickbox.deep3run"`, `app_name = Deep3Run`,
      схема `deep3run://` рядом с `aether://`, апдейт-чекер → `Garickbox/deep3run`,
      scratch-пути ShellPolicy дополнены новым пакетом
- [x] CI: один воркфлоу `build.yml` (JDK 21, NDK 27.2, glslc,
      `testDebugUnitTest` + `assembleRelease -PfastApk`, релиз `build-N`)
- [x] Старые Aether-воркфлоу (nightly, install-repair, gpu-runtime и др.) убраны

## Очередь портирования фич deep2run

| # | Фича deep2run | Что брать | Куда в Aether | Примечание |
|---|---|---|---|---|
| 1 | Генератор ГОСТ `.docx` | `docx/` (3 файла) + `DocxEngine.kt`: OOXML ZIP, SVG, HTML-превью | Инструмент агента / действие с файлом | Самая уникальная фича, в Aether аналога нет |
| 3 | OCR Tesseract рус/eng + кэш | `attach/OcrEngine.kt`, `OcrCache.kt`, traineddata | Распознавание изображений рядом с ML Kit | В Aether есть ML Kit; добавляем Tesseract + sha-кэш |
| 4 | SAF-патчи с diff + бэкап/откат | `fs/ProjectFsSafIo.kt`, контроллер подтверждений | Файловые инструменты Aether | У Aether свои diff; переносим семантику бэкапа и отката в один тап |
| 5 | Импорт скиллов `.deepapk/.deep2run/.deep3run` | `SkillPackage.kt` (форматы v1 всех трёх) | Скиллы Aether | Адаптер импорта в формат скиллов Aether |
| 6 | GitHub Scout + CI из приложения | `scout/`, `ci/CiPipeline*` | GitHub-инструменты Aether | Предложения-разведчики поверх готового GitHub-стека |
| 7 | Пул воркеров + сжатие больших логов | `worker/WorkerKeyPool.kt`, summarize в job_output | Ротация ключей/субагенты Aether | Сравнить с `RotatingKeyProvider`, перенести компрессию |
| 8 | Пресеты и автообучение `<skill_save>` | `PresetStore.kt` | Память/скиллы Aether | Сравнить с ProjectMemory |
| 9 | Локальный API-сервер | `api/` (LocalAppApi*) | Плагин | Уникальная фича, низший приоритет |
| 2 | Termux RUN_COMMAND bridge | `TermuxBridge.kt`, `termux/` | Шелл Aether уже есть, но bridge работает без поднятого Linux-env | Приоритет поднят владельцем: сразу после ГОСТ `.docx` |
| 10 | Мигратор данных DeepApk/deep2run | `migration/DeepApkMigrator.kt` | Room-БД Aether | Отдельный срез в конце |

## Известные долги ребрендинга

- Внутренний пакет `com.aether.app` сохранён (см. NOTICE.md) — переименование
  пакета это отдельный большой рефактор с риском для Shizuku/путей.
- Часть пользовательских строк в локалях и уведомлениях всё ещё про «Aether».
- Иконка лаунчера — оригинальная Aether; своя иконка Deep3Run позже.
- In-app апдейт-чекер смотрит релизы этого репозитория, но теги `build-N`
  не парсятся как версии — нужна схема тегов вида `vX.Y.Z` (отдельный срез).
- Подпись релиза: секрет `DEEP3RUN_DEBUG_KEYSTORE_B64` (debug.keystore).
  Без него CI подписывает временным ключом раннера — обновления между
  сборками не встанут. Свой release-keystore deep2run сюда не подходит:
  Aether подписывает release debug-конфигом (`androiddebugkey`).
- Публикация GPU-runtime пакетов локальных моделей (отдельный upstream-репозиторий)
  в CI не настроена; локальные GGUF-модели могут требовать ручной настройки runtime.
- Сборка arm64-only: `prepareGpuRuntime` пропускает отсутствующие ABI
  (armeabi-v7a/x86/x86_64), GPU-манифест генерируется только для arm64-v8a.
