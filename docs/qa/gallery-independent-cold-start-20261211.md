# Независимый холодный запуск Галереи

11.12.2026. Рабочая ветка `research/gallery-independent-cold-start`, база `fe52f738f958d0e813f59fadcd1057f919de2a82` из объединённой рабочей ветки. Версия 1.7.264/324. Последующие пользовательские исправления CI40–43 входят в базу.

## Причины и изменения

В исходном критическом пути `visualCatalog` подписывался на объединённый `appReferences`, музыку и весь guard. Пока визуальные связи готовились, их обработчик мог ждать сканирование до 1800 мс, затем читать ещё один постоянный источник, сопоставлять и повторно захватывать недостающие идентичности. Общий индекс также вызывал visual worker с промежуточными входами, создавая конкурирующие поколения. Альбомы после этого вычисляли назначения повторно и читали отдельный кеш с проверкой полного набора.

Теперь visualCatalog получает визуальную историю отдельно. Аудио участвует через узкий поток фактов идентичности для обязательной проверки межтиповых коллизий. Названия/теги аудио, его очередь и готовность аудиоиндекса не являются входами Галереи. Сохранённые аудио aliases принимаются только под прежним поколением/приватностью и после проверки физического stat, иначе выполняется прежний свежий захват. Неизвестные/неоднозначные связи сохраняют консервативную обработку.

Визуальный worker имеет одного владельца. Смешанный индекс подписывается на готовый результат и принимает его только при совпадении истории, приватности, видимости, ревизии и эпохи доступа. При ожидании нового визуального поколения ранее подтверждённая смешанная модель остаётся под действующими фильтрами доступа каждого типа. Отзыв доступа и неизвестная приватность продолжают исключать недопустимые строки.

`VisualAppLinkCatalog` хранит подтверждённые кандидаты связей в существующем SQLite Галереи. Отдельный визуальный JSON больше не читается и не обновляется. Ключ включает ID истории, полный URI, тип, размер и исходную дату. Версия MediaStore, поколение и приватность хранятся в транзакционной квитанции. Неизменные строки не перезаписываются. Изменения, удаления связей и квитанция атомарны, отмена/утрата допуска дают rollback. Сброс производной базы отзывает и эти связи. Повреждение/отсутствие таблиц приводит к свежей проверке. Существующие Room ID, файлы и пользовательские аннотации сохраняются в своих источниках.

Попадание в индекс связей остаётся кандидатом. Сохранены exact-generation и свежие физические проверки, пакетный fallback, сверка stamp до/после и CAS/журналы исходных файловых операций. Массовое открытие файлов и ожидание сканирования из этого этапа убраны. При изменившемся поколении кандидаты переподтверждаются.

Галерея использует собственные фильтры архива и назначения из той же визуальной модели. Альбомы строятся непосредственно из неё без GalleryAlbumSnapshotCache на обычном пути. Существующий GalleryAlbumDeltaIndex сохранён в оперативной памяти: небольшие изменения пересчитывают затронутые альбомы, а смена доступа, скрытый scope или недоказанная эквивалентность используют полный расчёт. Отфильтрованное представление Архива подготавливается вне главного потока. Допуск зависит от готовности именно текущих правил и строк. Изменение метаданных guard проходит через актуальный фильтр строк, но не принуждает индекс связей перестраивать все компоненты. Источник APP сохраняет прежнюю политику принадлежности, PHONE — дедупликацию и исторические даты.

```mermaid
flowchart TD
  Provider[Подтверждённый каталог MediaStore] --> Visual[Один визуальный индекс]
  Links[SQLite связей и актуальная визуальная история] --> Visual
  Privacy[Доступ, приватность, архив и видимость] --> Visual
  Collisions[Узкие факты межтиповых коллизий] --> Visual
  Visual --> Albums[Альбомы, счётчики и содержимое]
  Visual --> Viewer[Адресный просмотрщик]
  Visual --> Mixed[Совместимый смешанный индекс]
  Mixed --> Other[Музыка и дополнительные потребители]
```

## Диагностика

В сессию и экспорт включён SOURCE_ID с SHA и отметкой dirty. При отсутствии Git явно записывается unavailable. `Gallery stage` содержит время этапа и возраст процесса по монотонным часам Android. Различаются первый кадр, чтение/подтверждение provider SQL, визуальная модель, альбомы, содержимое, фактическая отрисовка первой обычной/предварительной миниатюры, выбранный файл просмотрщика (`VIEWER_SELECTION`), готовность адресного просмотрщика (`VIEWER_READY`) и его действий (`ACTIONS_READY`), первый реально отрисованный bitmap фото (`PHOTO_FRAME`), первый кадр видео из Player.Listener (`VIDEO_FRAME`) и адреса проверенной отправки (`ACTIONS_VERIFIED`). Отрисовка миниатюры учитывается один раз на процесс. Новые события имеют человекочитаемые пояснения. Выбор файла и готовность кнопок не объявляются декодированием фото или первым кадром видеоплеера. ACTIONS_VERIFIED ставится после свежих проверок при отправке, а не утверждает заранее завершённую проверку всех будущих действий. Плеер, его владелец, приватные проверки и очередь не заменялись.

В `App identity index ready` разделены linkReadMs, exactVerifyMs, providerReadMs, providerMatchMs, batchLookupMs и captureMs. Имена, URI, aliases и содержимое файлов в эти измерения не записываются.

## Проверки

Рабочий source HEAD `d54aa74b9b3301b6e3e23ad9a20cf2e76ccddecd`; последующий коммит отчёта меняет только документацию. Доказательства: [точные testcase ID, статусы, SHA-256 XML, исходников и отчёта lint](evidence/gallery-independent-cold-start-20261211.json). Результаты разных SHA не складываются в якобы единый успешный прогон.

| Проверка | Источник | Фактический результат |
|---|---|---|
| Основной целевой JVM/Robolectric | `c35b32082e13bec6a1af0f1102c3ace5fae8a589` | 164 tests: 163 PASS, 1 FAIL, 0 SKIP; новый Archive Compose fixture падал в SDK34 Environment/StorageManager |
| Диагностика, просмотрщик, фото-кеш, Archive Compose | `31a8e20a36c77f0a4c9e6f789b0850b7070a24ba` | 19 tests: 18 PASS, 1 FAIL, 0 SKIP; возврат уже подтверждён, ожидание приватности требовало drain Compose |
| Повтор только изменённого Archive Compose | `d54aa74b9b3301b6e3e23ad9a20cf2e76ccddecd` | 1/1 PASS, 0 SKIP; восстановление и отзыв приватности, все допущенные промежуточные состояния |
| Компиляция runtime Kotlin/Java | `0ad620c756bfc8c494eec9fdf3c6a92389a4915b` | PASS; все последующие изменения app — только fixture этого теста, runtime/build.gradle побайтно неизменны |
| Android lintDebug | финальный source HEAD | PASS; 0 ошибок, 132 предупреждения, 167 issues всего |
| Source guards, diff whitespace, exact inventory gate для последнего теста | финальный source HEAD | PASS; 389 UI/XML, 1/1 exact registered testcase без пропусков |

Предыдущие fixture-попытки и их ошибки сохранены в evidence, а не выданы за PASS. Сначала не сработала имитация StorageVolume; затем реальная логика возврата проходила, но Compose waitUntil не дренировал Android recomposition в PAUSED Robolectric. Добавлен waitForIdle после каждой внешней смены состояния. Проверки запрещённых строк, ожидаемые значения и условия отзыва доступа сохранены; утверждения о пустом архиве и полном prepared display добавлены. Разрешение all-files в sandbox явно DENIED; в коде приложения guard не подменён.

Для fixture-only повторов использованы уже скомпилированные runtime-классы, совпадение всех production-исходников проверено через git diff и SHA-256 скомпилированного BuildConfig. Источник метаданных остался `SOURCE_ID=0ad620c…`; это **не квалификация APK финального SHA**. Внешний init-script отключал только повторную генерацию этой неизменённой для данного прогона provenance-записи:

```groovy
gradle.projectsEvaluated {
    rootProject.project(':app').tasks.named('generateDebugBuildConfig').configure { enabled = false }
}
```

Все штатные compile-зависимости оставались в графе и получили UP-TO-DATE; изменённые тесты компилировались заново. Предшествующая попытка исключить compile-задачи через -x отвергнута Kotlin provider API и не считается тестовым результатом. Обычная будущая CI/QA-сборка запускается **без** этого локального script и создаёт SOURCE_ID своего точного HEAD. Локально использованы JDK21, Gradle8.9, Android SDK35, 1 worker и in-process Kotlin compiler. Полного глобального JVM, GitHub Actions, version bump, APK, подписи, доставки, release и merge в этом цикле нет.

## Аппаратная приёмка

На Xiaomi с той же медиатекой выполнить три повторных холодных запуска после формирования каталога. Завершать предыдущий процесс, сохранять одинаковые права и диагностические настройки. Учитывать SOURCE_ID. Отсчёт начинается с запуска процесса. Полноценная готовность требует полного списка альбомов, корректных счётчиков и первой видимой обложки. Отдельно измерять содержимое открытого альбома, выбранный файл и первый фактический кадр просмотра. Цель 0,5–1,5 с устанавливается аппаратно.

Проверить APP/PHONE, исторический порядок, избранное, поиск/даты, коллекции, фото/видео, очередь и возврат из просмотра. На искусственных файлах проверить добавление/удаление/перемещение/изменение по тому же URI, удаление обложки, Архив, Личное/возврат, selected-only и отзыв прав, смену версии/поколения MediaStore, отсутствие/повреждение производного каталога. Во время актуализации проверять промежуточные кадры на отсутствие запрещённых пикселей и ложных счётчиков. Обновление аудиотегов должно сохранять визуальную модель, реальные изменения межтиповых aliases — перепроверяться.

## Ограничения

Свежие stat и проверки неоднозначных/legacy связей остаются обязательными. Промах новой таблицы связей после обновления требует однократного заполнения. Синтетические замеры описывают работу с метаданными на host JVM, аппаратную скорость и декодирование не подтверждают. Старые производные файлы автоматически не очищаются. Смешанные коллекции и служебные потребители сохраняют совместимый общий индекс, который получает визуальный результат по направлению от Галереи. Оригинальный видеоплеер и файловые транзакции не переработаны в этом цикле.

## Сравнение критического пути

| Раньше | Теперь | Что остаётся обязательным |
|---|---|---|
| `appReferences` объединяет аудио и визуальные пачки перед visualCatalog | Визуальная история публикуется независимо | Отдельные аудио-факты идентичности для коллизий |
| Ожидание сканирования до 1800 мс, визуальный JSON, provider matching и capture | SQLite-кандидаты, exact-generation, адресный/пакетный fallback без этого ожидания | Свежие stat и stamp до/после допуска |
| Визуальный worker повторно вызывается смешанным индексом | Один владелец, смешанный индекс принимает его подтверждённое поколение | Старые правила merge при нетипичной межтиповой коллизии |
| Альбомы повторно разрешают назначения и читают отдельный disk snapshot | Назначения из визуальной модели, альбомный delta index в RAM | FULL при смене доступа, скрытом scope и недоказанной эквивалентности |
| Архивное display-представление строится в композиции | Фоновая подготовка под текущим guard | Доступ закрыт до готовности текущего результата |

Устранены зависимости от готовности очереди/аудиоиндекса, промежуточного смешанного display, визуального JSON и второго постоянного снимка альбомов. Остаются загрузка визуальной истории Room, текущая приватность/видимость/Архив, согласованная ревизия MediaStore, физические доказательства исторических адресов и узкие факты межтиповой идентичности. Аудиоистория при их подготовке всё ещё может потребовать чтения своего старого кеша/свежего захвата: это сохранённая цена безопасной дедупликации, а не утверждение об отсутствии любых обращений к аудио.

## Синтетические измерения

Все строки, ссылки и данные тестов искусственные. Приведены все три наблюдения, без выбора удобного минимума; это host JVM/Robolectric, не Android cold start.

| Прогон | JSON read+verify, мс | SQL read+verify, мс |
|---|---|---|
| Ранний широкий кандидат | 78.623 / 74.353 / 70.923 | 109.437 / 39.034 / 37.689 |
| Основной кандидат `c35b320` | 90.099 / 90.186 / 75.158 | 115.858 / 104.124 / 52.659 |

В основном прогоне медиана SQL 104.124 мс против JSON 90.099 мс. Самостоятельного стабильного выигрыша чтения SQL эти данные **не доказывают**. SQLite выбран для единого владельца, транзакционных частичных обновлений и отказа от ещё одного полного JSON-прохода в реальном пути, а не на основании обещания более быстрой конкретной операции. Удалённое ожидание до 1800 мс — кодовая верхняя граница прежнего ожидания, не измеренное аппаратное ускорение.

Модель 12 000 фото/видео, 1000 исторических связей, 65 альбомов: 118.979 / 91.458 / 140.781 мс на основном кандидате. Проверены равенство с прежним merge, исторические даты, 12 000 элементов, сумма счётчиков и 65 альбомов. Эти времена включают подготовку индекса/визуальных запросов/альбомов из готовых объектов; не включают запуск Android, чтение реального MediaStore, декодирование и отрисовку. Цель 0,5–1,5 с ещё не доказана.

## Новые проверки

- `VisualAppLinkCatalogTest` (4): точные поля истории/приватность/version, сохранение поколения кандидата, rollback при утрате допуска, сброс производной базы, запрет неоднозначных/blocked aliases, сравнение 1000 SQL/JSON-связей.
- `GalleryColdStartModelTest` (2): паритет 12k/1k/65; delta/full после удаления обложки, перемещения, смены доступа и scoped fallback.
- `GalleryArchiveDisplayTest` (1): каждая допущенная Compose-публикация `GalleryVisualState` исключает Архив, восстановление добавляет строку, изменение приватности закрывает доступ. На SDK34 sandbox явно моделирует **отсутствие** all-files-разрешения; реальные проверки приложения не подменены. Физические storage-переходы проверяются отдельными существующими suites.
- `VisualCatalogQueriesTest` (+2): нерелевантные аудиометаданные не меняют факты коллизий; реальные изменения идентичности/папки и поколения не принимаются как прежний результат.

Существующие адресные suites охватывают MediaStore delta/provider, исторический порядок, mixed merge, аудио-кеш, альбомы, просмотрщик, приватную очередь, архив, visibility read policy/read sequence и materialization/validation gates. Регистрация новых case ID не содержит разрешённых пропусков или ожидаемых падений.

## Риски при аппаратной приёмке

Независимость здесь означает отсутствие ожидания готовности объединённого индекса/аудиоочереди, а не отсутствие фоновой музыки и её конкуренции за CPU. Смешанные коллекции и служебные действия продолжают использовать общий индекс. Новая таблица сначала заполняется; отсутствующие stat/legacy-доказательства по-прежнему требуют свежих обращений. Первое заполнение, смену версии MediaStore и сформированный неизменный каталог необходимо измерять отдельно. Пиковая память, Android GC, Binder и реальная декодировка на Xiaomi в этом окружении не измерены. Предварительные обложки нельзя использовать как подтверждение полной готовности.

## Рекомендуемый CI после review владельцем

Точный план проверен локальным planner без запуска Actions: 200 уникальных тестов, 3 тестовых shards, Lint и Guards, максимум 3 jobs одновременно. Защитные GUARDS перечислены явно: при одних exact filters они не добавляются автоматически. Не добавлять full/build/device без отдельной задачи. Маркер ниже — рекомендация, не команда уже выполненного запуска.

```text
[ci lint,guards,tests filters=core.logging.JournalSourceInventoryTest,core.logging.LogDisplayTest,core.logging.StructuredLogExplanationTest,data.archive.SimpleArchivePolicyTest,data.archive.SimpleArchiveStoreTest,data.catalog.visibility.FolderVisibilityReadPolicyTest,data.library.AppAudioIdentityCacheTest,data.library.PhoneLibraryChronologyTest,data.library.PhoneMediaLibraryTest,data.library.PhoneVisualDeltaTest,data.library.UnifiedMediaLibraryTest,data.library.VisualAppLinkCatalogTest,data.library.VisualProviderCatalogTest,data.playback.PrivateViewerQueueTest,data.privatevault.PrivateMovePrivacyBarrierTest,ui.FolderVisibilityReadSequenceTest,ui.GalleryArchiveDisplayTest,ui.GalleryColdStartModelTest,ui.LibraryDisplayInventoryTest,ui.LibraryReadModelMaterializationTest,ui.LibraryValidationGateTest,ui.VisualCatalogQueriesTest,ui.screens.GalleryBrowseInventoryTest,ui.screens.GalleryViewerStateTest,ui.screens.gallery.GalleryStage5ViewerTest,ui.screens.PhotoPreviewCacheTest,ui.components.PrivateAccessGateTest,ui.components.PrivatePlaybackAliasTest,ui.components.PrivatePlaybackPolicyTest,data.privatevault.PrivateAccessManagerTest,data.library.MediaWriteAccessTest,data.playback.FolderVisibilityPlaybackSafetyTest,ui.screens.BatchPhotoPreviewCacheTest shards=3 parallel=3]
```

## Изменённые файлы

- `app/build.gradle`
- `app/src/main/java/com/domenota/medialoader/MainActivity.kt`
- `app/src/main/java/com/domenota/medialoader/core/logging/AppLog.kt`
- `app/src/main/java/com/domenota/medialoader/core/logging/GalleryStartupTrace.kt`
- `app/src/main/java/com/domenota/medialoader/core/logging/StructuredLogExplanation.kt`
- `app/src/main/java/com/domenota/medialoader/data/library/VisualAppLinkCatalog.kt`
- `app/src/main/java/com/domenota/medialoader/ui/GalleryReadModel.kt`
- `app/src/main/java/com/domenota/medialoader/ui/GalleryVisualState.kt`
- `app/src/main/java/com/domenota/medialoader/ui/LibraryViewModel.kt`
- `app/src/main/java/com/domenota/medialoader/ui/MediaLoaderApp.kt`
- `app/src/main/java/com/domenota/medialoader/ui/VisualCatalogQueries.kt`
- `app/src/main/java/com/domenota/medialoader/ui/components/DownloadThumbnail.kt`
- `app/src/main/java/com/domenota/medialoader/ui/screens/GalleryModeScreen.kt`
- `app/src/main/java/com/domenota/medialoader/ui/screens/MediaViewerScreen.kt`
- `app/src/main/java/com/domenota/medialoader/ui/screens/gallery/GalleryBrowseInventory.kt`
- `app/src/main/java/com/domenota/medialoader/ui/screens/gallery/GalleryMediaViewer.kt`
- `app/src/main/java/com/domenota/medialoader/ui/screens/gallery/GalleryStartupPreview.kt`
- `app/src/test/java/com/domenota/medialoader/data/library/VisualAppLinkCatalogTest.kt`
- `app/src/test/java/com/domenota/medialoader/ui/GalleryArchiveDisplayTest.kt`
- `app/src/test/java/com/domenota/medialoader/ui/GalleryColdStartModelTest.kt`
- `app/src/test/java/com/domenota/medialoader/ui/VisualCatalogQueriesTest.kt`
- `docs/ci/required-jvm-tests.json`
- `docs/qa/gallery-independent-cold-start-20261211.md`
- `docs/qa/evidence/gallery-independent-cold-start-20261211.json`
