# Deep3Run — план портирования фич Aether

**Стратегия (выбрана владельцем проекта):** база — `deep2run`, фичи
постепенно переносятся из [Aether](https://github.com/aether-aiagent/aether)
(MIT, Copyright (c) 2026 Sanuu7; см. [NOTICE.md](NOTICE.md)).
Прямой `git merge` двух репозиториев не делается: у проектов разные
`applicationId`, сборочные версии и конкурирующие реализации одних и тех же
подсистем. Каждая фича переносится отдельным коммитом с тестом.

## Соотношение проектов на момент старта

| | deep2run (база deep3run) | Aether (источник фич) |
|---|---|---|
| Размер | 93 Kotlin-файла, ~12,9 тыс. строк, один модуль `:app` | 765 Kotlin-файлов в `app/src/main`, ~12 МБ Kotlin + ~11 МБ JS |
| Сборка | AGP 8.7.3, Kotlin 1.9.24, `compileSdk/targetSdk 34` | Version catalog, KSP, Room, Navigation; `compileSdk 37`; опциональный NDK 27.2 + CMake |
| Хранилище | JSON-файлы и SharedPreferences | Room + DataStore |
| Шелл | Внешний Termux (`RUN_COMMAND`) | Встроенный Linux (proot/ALPINE), Shizuku/Wireless ADB, root |
| Лицензия | Не была указана (данный репозиторий — MIT) | MIT |

## Матрица подсистем Aether → deep3run

Статусы: ✅ сделано · 🔜 следующий срез · 📋 позже · ⏭ своя реализация уже есть

| Подсистема Aether | Что это | Статус и план |
|---|---|---|
| `tools/SecretRedactor` | Маскировка ключей/токенов в выводе инструментов | ✅ Портирован и подключён: вывод Termux (`TermuxStorageAndLog.readLogSmart`) и `<job_output>` перед моделью |
| `llm/FallbackPolicy`, `llm/FallbackProvider` | Цепочки запасных моделей/провайдеров при ошибках | 🔜 Адаптировать к `DeepSeekApi`/`ModelCatalog`: при 429/5xx/сетевой ошибке — следующая модель из списка |
| `repomap` | Компактная карта репозитория в контекст | 🔜 Свой вариант поверх SAF `tree`/`grep`: файлы, символы, импорты |
| `tools/mcp` (stdio) | MCP-серверы по stdio | 📋 В deep3run есть только HTTP MCP (`McpHttpClient`); stdio — через Termux (node) |
| `browser` | Агентский браузер на WebView | 📋 Нужна зависимость WebKit; UI и инструменты — с нуля |
| `plugins`, `skills` (JS) | JS-плагины из git/npm, JavaScriptEngine | 📋 В deep3run скиллы — статические `.deep3run`-пакеты; рантайм плагинов позже |
| `data/env/adb`, `terminal` | Shizuku, Wireless ADB pairing, root (libsu) | 📋 Крупный срез: зависимости (libsu, JSch, BouncyCastle, Conscrypt), свой протокол pairing |
| `agent` | Оркестратор, субагенты, компактор истории | ⏭ В deep3run есть `harness/` (оркестратор, `ContextCompactor`, цели/планы) — сравнивать качество и точечно улучшать, не заменять |
| `data/db` (Room) | БД чатов/проектов | ⏭ Свои JSON-сторы работают; Room — только при миграции данных отдельным проектом |
| `local` (GGUF, `local_gpu`) | Локальные модели на устройстве | 📋 Динамический модуль + NDK; вне ближайших срезов |
| `ui/files`, редактор | Файловый менеджер, редактор с подсветкой, поиск/замена | 📋 Улучшать существующие диалоги проекта поверх SAF |
| `chatgpt`, `github` (OAuth) | Аккаунт провайдеров, GitHub через OAuth | 📋 В deep3run GitHub работает по ручному токену (Scout/CI) |
| `automation`, `reminders`, `telegram`, `assistant`, `caveman` | Расписания, напоминания, Telegram, ассистент, стиль ответов | 📋 Отдельные модули по мере интереса владельца |
| `workspace/ProjectMemory` | Память проекта с триггерами | 📋 Адаптировать под существующие `PresetStore`/`GoalAndPlanStore` |

## Совместимость, сохранённая при ребрендинге в deep3run

Сознательно **не переименованы** (иначе сломаются старые данные/форматы):

- внутренний пакет `com.garickbox.deepapk` (namespace) — меняется только `applicationId` на `com.garickbox.deep3run`;
- имена SharedPreferences `deep2run_*`, формат бэкапа `deep2run-backup-v1`, имя файла `*.deep2run.json`;
- чтение скиллов всех форматов: `deepapk-skill-v1`, `deep2run-skill-v1`, `deep3run-skill-v1` и расширений `.deepapk` / `.deep2run` / `.deep3run` (экспорт теперь пишет `.deep3run` + `deep3run-skill-v1`);
- диплинки `deep2run://ask` наряду с `deep3run://ask`;
- папка Termux по умолчанию `~/deep2run` (реальная папка владельца);
- имена секретов CI `DEEP2RUN_*` (переименовать после пересоздания секретов в новом репозитории);
- лог-теги `deep2run` (косметика).

⚠️ Из-за смены `applicationId` deep3run ставится рядом с deep2run как новое
приложение; чаты и настройки автоматически не переносятся — мигратор данных
между приложениями это отдельный будущий срез.

## GitHub: что нужно для публикации

1. Подключить GitHub-токен в настройках Aether (Settings → GitHub) —
   без него пуш в `Garickbox/deep3run` недоступен.
2. Создать репозиторий `Garickbox/deep3run` (публичный, пустой, без README).
3. Залить эту папку первым коммитом; CI (`.github/workflows/build.yml`)
   сам соберёт релизный APK и опубликует релиз `build-N`.
4. В секреты нового репозитория добавить прежние `DEEP2RUN_KEYSTORE_B64`,
   `DEEP2RUN_KEYSTORE_PASS`, `DEEP2RUN_KEY_ALIAS`, `DEEP2RUN_KEY_PASS`
   (алиас ключа в старом keystore — `deep2run`: указать его именно в секрете,
   либо не задавать алиас и тогда CI применит `deep3run` только к новому ключу).
5. `tessdata` для OCR CI докачивает с `Garickbox/DeepApk` — этот URL в
   workflow оставлен намеренно.
