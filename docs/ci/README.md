# MediaLoader CI v3 — независимые проверки (08.12.2026)

Основной маршрут для разработки и APK: `.github/workflows/ml-independent.yml`.
Сборка по умолчанию, без JVM, lint, device test compilation или квалификации. Полный набор — только по явной команде владельца. Старый `ml-ci.yml` сохранён для явно запрошенной прежней квалификации/исследования и исторических receipts; не использовать для обычного выпуска. Независимые проверки не создают QA_ONLY/QUALIFIED и не заменяют подтверждение на телефоне.

## Запуск

В Actions выбрать MediaLoader independent checks, рабочую ветку и stages. Пока workflow отсутствует на default branch, использовать явный маркер в коммите на текущей рабочей ветке. Обычный commit без маркера не выделяет Android runner. Один маркер на commit, без автоматического полного прогона.

| Задача | Маркер коммита |
|---|---|
| Только ARM64 APK | `[ci build]` |
| Только Lint | `[ci lint]` |
| Только Core | `[ci core]` |
| Только App (data и прочие non-UI/non-Core) | `[ci app]` |
| Только UI (host JVM/Robolectric, не эмулятор) | `[ci ui]` |
| Сборка и нужные группы параллельно | `[ci build,core,ui shards=3 parallel=4]` |
| Только профильные тесты | `[ci tests profiles=storage,privacy shards=4 parallel=4]` |
| Конкретный класс или метод | `[ci tests filters=core.diagnostics.AccountBrowserPolicyTest#everyHttpsLoginProviderCanNavigateButOnlyRutubeCanConfirm shards=1]` |
| Сборка и конкретные тесты | `[ci build,tests filters=ui.screens.MusicPlayerControlsTest]` |
| Только тесты планировщика CI (Python, без Android) | `[ci planner]` |
| Только исходные guard-проверки | `[ci guards]` |
| Только компиляция androidTest (без устройства) | `[ci device]` |
| Полный независимый набор, без прежней квалификации | `[ci full shards=4 parallel=6]` |

Dispatch принимает те же stages, profiles, filters, shards, parallel. Профили и точные фильтры объединяются без дубликатов, используются только со stage tests. Не смешивать tests с core/app/ui. Число тестов определяется выбранными классами/методами, не случайным отсечением. Профили сохраняют исходные baseline и профильные защитные классы; lint и device выбираются отдельно. Для хранения/миграций/приватности рекомендуется профиль плюс lint и при необходимости device. Обычный косметический UI: build и ручная проверка на устройстве. Повышение версии: build. Никаких обязательных повторных тестов для сборки.

## Параллельность и достоверность

Планировщик использует точный SHA и актуальный inventory; формирует матрицу независимых runner jobs. shards=1–8 на группу, parallel=1–16 на весь прогон (по умолчанию 2 и 4). Балансировка по количеству тестов без деления одного класса между jobs. fail-fast=false: сбой одного job не отменяет остальных. Фактическая одновременность ограничена доступными GitHub runners. Изолированные Compose-методы сохраняют отдельные свежие JVM внутри своего shard. Тестовые результаты не кэшируются; обязательны точные ID/XML без пропусков сверх уже разрешённых. Старые утверждения о полной квалификации не переносятся на новый SHA.

Build собирает :app:assembleRelease ARM64, сохраняет неподписанный APK, исходный архив и SHA-256, проверяет пакет/ABI/DEX и отсутствие подписи/секретов. Не запускает тесты приложения. Артефакт UNQUALIFIED означает отсутствие полной квалификации, а не неуспешную сборку; использовать только как частный кандидат для ручной проверки владельцем, после проверки источника, хешей и собственной офлайн-подписи. Не маркировать stable или QUALIFIED автоматически. Старые потребители QA_ONLY/QUALIFIED продолжают проверять свои исходные receipts без ослабления. Не загружать ключ/GAPI в CI.

Проверка самого планировщика (без Android): `[ci planner]` или `python3 scripts/ci/test_independent.py`. Активные прогоны не отменять и не менять их рабочий SHA до получения артефакта. Параллельный CI-редизайн вести в отдельной ветке, затем интегрировать после завершения выдачи APK.

## Исторический регламент v2

Далее — прежняя документация для исторических receipt и явно выбранного legacy workflow; её требования о штатном QA/qualify и запрете альтернативного маршрута **заменены** разделами выше.

# MediaLoader CI v2 — актуальный порядок с 26.11.2026

**Единый CI: .github/workflows/ml-ci.yml. Старый универсальный baseline и обязательный полный qualify для каждого QA APK отменены.** Исторические отчёты в docs/ci и docs/qa — доказательства прошлых прогонов, не инструкции. Работать только от текущего HEAD из Сводки.md, не от main/старых PR. Проверенный переход: [#45707065400](https://github.com/DomEnota-hub/ML/actions/runs/45707065400), SHA 5dc52b674ff9cd63bbcdf6f79fd20f765fb5c365, 34 helper PASS, chrome 49/49, 0 skip/isolated, ARM64/DEX 292550 methods 0 findings, QA_ONLY receipt validated. Прогон без подписи и доставки; не является новой версией или stable.

## Выбор режима
| Сценарий | Режим |
|---|---|
| Документы | Без Gradle/CI приложения |
| Локальная правка | quick + релевантный профиль |
| Функциональная правка | quick + затронутые компоненты и их зависимости |
| Критические изменения | профильные защитные тесты + lint; verify при широком/неизвестном риске |
| QA APK | qa + достаточные профили; ARM64/DEX и QA_ONLY |
| Стабильный выпуск | qualify: полный актуальный JVM, lint, ARM64/DEX, QUALIFIED |
| Измерения | perf, без APK и допуска |

Запуск только явный workflow_dispatch либо одна метка ci:quick-<profile>, ci:qa-<profile>, ci:verify, ci:qualify. Через dispatch quick/qa поддерживают quick_profiles (запятая) и quick_lint. Через метку — один профиль; если комбинированный охват необходим, использовать dispatch, а при его недоступности расширенный подход по риску, не притворяться что узкий профиль достаточен. QA с baseline-only запрещён. Полный qualify — stable или обоснованная системная проверка, не штатный QA. При активном прогоне не менять HEAD/не ставить новую CI-метку; удалить метку после терминального статуса.

## Профили и проверки
Состав определяется scripts/ci/focused.py и docs/ci/required-jvm-tests.json; числа не являются нормой. baseline (3 ID) — минимальная промежуточная проверка, не замена тематической. chrome — локальные визуальные правки Header/Drawer/Settings без изменений маршрутов, прав доступа, состояния, persistence и данных; navigation — маршруты/допуск; collections — коллекции, обложки, членство; archive, privacy, library, playback, editors, download, storage, diagnostics — по затронутому функционалу. При общей архитектуре выбирать реальный охват/verify. Защитные проверки привязаны к рискованным областям; archive/privacy/storage требуют lint, в других профилях добавить по риску. Компиляция androidTest обязательна для verify/qualify, archive/privacy/storage/editors, иначе по реальной необходимости. Тестовые результаты не кэшировать. Не скрывать failures/новые skips. Устаревшие тесты удалять после смысловой оценки; совместимость/сохранность пользовательских данных не ослаблять.
Полный JVM: scripts/run-jvm-ci.py full, bulk + граф свежих JVM для изолированных методов. Действующая изоляция сохранена для Compose; Bitmap-only cover fallback вынесен в обычный Robolectric-класс. В LibraryVisualCaptureTest штатно только smoke; PNG по явному ML_VISUAL_CAPTURE_DIR. При точечных проверках выбираются только изолированные методы выбранных классов; не запускать коллекции по привычке. XML/ID и маркеры должны соответствовать выбранному набору. Full inventory сейчас 2542, один ранее разрешённый live Shazam skip, число изменяется при осмысленном обновлении тестов. Raw evidence сохранять. Повтор после доказанного transport failure до тестов допустим; реальный функциональный сбой исправить.

Профиль `media` (метки `ci:quick-media` / `ci:qa-media`) — объединение privacy/storage/library/playback/navigation с дополнительными DownloadQueueTest для общего DAO, EditorExportNotificationsTest, InstagramAutoShareRetryTest и InstagramAutoShareSelectionTest для общей политики необязательных уведомлений; DuplicateScanScopeDialogTest для общих счётчиков области поиска. Дедупликация существующих селекторов; обязательны Lint, androidTest compile и защитные проверки. Использовать для совместных изменений медиатеки, плеера, общей навигации и приватного хранения, когда dispatch нескольких профилей недоступен. Для QA-247 объединение дополнено download/chrome: изменение маршрутов источников, платного резерва, загрузок и настроек вместе с музыкой. Для QA-249 добавлены точные классы PlaylistTracksScreenTest, PhotoEditorStageOneUiTest, PhotoEditorIntegratedRegressionTest, HitMozSearchPageGateTest, HitMozSelectionGuardTest и MuzmoDomProbePolicyTest для изменённых экранов выбора треков, фоторедактора и поиска. Существующая метка media сохраняется, Lint и androidTest обязательны. Не подменяет полное qualify для stable и не применяется к изолированным косметическим правкам.

## Допуск сборки и доставка
QA: successful run с quick+jvm+arm64 (+lint если требовался), QA_ONLY.json, coverage фактических профилей, live HEAD, exact source и хеши. 
`python3 scripts/ci/gate.py consume-qa /path/receipt/QA_ONLY.json /path/candidate`
Stable: success quick+jvm+lint+arm64, QUALIFIED.json, full coverage:
`python3 scripts/ci/gate.py consume /path/receipt/QUALIFIED.json /path/candidate`
QA receipt отвергается stable gate. Не подписывать stale, failed или просто UNQUALIFIED artifact. Успешный предыдущий attempt допустим только того же run/SHA. Сверка SHA в точке запуска и допуска, не повторять без причины. Офлайн подпись DomEnota, v2/v3, сертификат, zipalign, ARM64, package/version, DEX подписанного APK, split и SHA-256. Точные исходники, README и контрольные суммы на Drive. Не публиковать Releases, не передавать ключ/GAPI, не использовать эмулятор. Устройство проверяет владелец; stable только по его решению.

## Эксплуатация
Никаких альтернативных путей сборки. allowed-workflows.json содержит штатный CI и разрешённые ручные model research/signing tools без полномочий выпуска. Исторические workflow/runner/инструкции не возвращать из Git. Не менять версии приложения при инфраструктурной работе, не удалять ранее доставленные APK. При достаточных локальных проверках лишний CI не нужен. При активном CI проверять состояние в текущем сеансе, не обещать фоновых действий. Сводка содержит рабочую ветку и текущую точку. 

## Итог перехода
CI v2 подтверждён: chrome QA #45707065400; full qualify #45710936819 (2567 PASS, 1 согласованный skip); QA-storage с обязательным lint #45715170363 (868/868, 0 skips, QA_ONLY с тремя lanes). Последний run проверил удаление 27 недостижимых тестов старого физического транспорта и новую проверку настоящих входов менеджера, оставив legacy journals/codec/read-only recovery. Полный inventory теперь 2542, 36 isolated methods. Full на этом последнем test-only SHA не запускался; затронутый профиль прошёл полностью. Сохранять fresh workers у реально нестабильных Compose-тестов; не усложнять схему ради редкого full запуска. Полный Lint сохраняется, warm-cache lint 1m46, ARM64 1m30 на test-only SHA, cold/changed-source время не гарантировано. Переиспользовать один активный PR #200 и рабочую ветку, чтобы кеши не терялись при каждой QA. Старые 24 PR закрыты без merge после подтверждения ancestry; 7 старых меток сняты. Старые refs не использовать. Не удалять историю релизов; ограничение GitHub-администратора вне этого регламента.

## Dependency cache correction (QA-233)
The v2 cache namespace ignores only the two base release version fields in app/build.gradle. All other tracked Gradle inputs, dependency and plugin versions remain part of the fingerprint. Actual Gradle inputs, exact source, tests, Lint and QA receipt verification are unchanged. Legacy restoration is limited to the exact current hash and the verified 1.7.234 → 1.7.235 version-only hash transition. CI 268 attempts 1–2 failed before JVM tests due to Maven Central HTTP 429 after the version bump invalidated the cache. Never reuse test results or release receipts across a new SHA.

### QA-237: Compose isolation
CI #293 (46047293395) failed in the unchanged MusicScanModeControlsTest.pausedResultsFollowContinueAndOnlyPositiveSavedGroupsCanOpen at line 53 (AppNotIdleException in bulk, 1199 tests, one failed, exact IDs). Treat shared-worker idling interference as a hypothesis, not a confirmed production diagnosis. The existing music/full isolation group now executes all four methods in fresh JVM workers with original assertions and exact inventory; no retry, skip, timeout increase or test deletion. If the isolated check fails, investigate the underlying failure rather than masking it.

### QA-242: diagnostic panel UI isolation
CI #344: 1046 selected tests, one AppNotIdleException in PrivateAdminJournalControlsTest cleanup. Cleanup no longer waits for idleness and text entry targets editable semantics. Run this test class in a fresh worker through existing isolation; preserve all assertions and inventory, no skip or retry. Shared-worker interference is a hypothesis; if the fresh test fails, diagnose original failure.

CI #345: the isolated diagnostic UI test still failed during initial setContent, before any input or assertions. The shared-worker hypothesis is insufficient. Replace the two extra modal windows with same-window journal panels, and initialize the test's real-sized host before showing the input. Preserve all assertions and the test ID; also check invalid code rejection. This is a UI correction, not a timeout or skip.

### QA-252: drawing gesture coverage
The media label includes PhotoEraserPathTest and PhotoDrawingTest for the shared drawing viewport and mark renderer, VideoGesturePolicyTest and ThumbnailRetryPolicyTest for the previously committed QA-252 changes. Full existing guard, lint, androidTest and ARM64 requirements remain unchanged.

### QA-253: opt-in lyrics alignment
The media label includes AiModelCatalogTest for the experimental model visibility contract. Manual lyrics edits and version-scoped experimental access are covered by LocalTrackLyricsTest, JournalAccessTest, LyricsAlignmentResumeTest and existing playback/task/guard cases. Quick media is the scoped validation for this change; no release or stable qualification is implied.
