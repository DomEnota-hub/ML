# QA242-07: подробная диагностика Личного

## Согласованное поведение
Административная сессия живёт до ручного отключения или завершения процесса; навигация, сворачивание и блокировка её не выключают. Отдельное разрешение скриншотов действует только в авторизованном Личном при активном окне. Авторизация, закрытые экраны и Recents защищены. По умолчанию скриншоты запрещены. Подробные логи содержат идентификаторы, имена, пути, операции, этапы, длительности и очищенные от секретов ошибки; не содержат PIN, ключей, токенов и содержимого файлов. Просмотр/экспорт доступны из журнала вне Личного.

## План
- [x] Сессия и журнал: убрать автоотключение, добавить screenshots, process-local bounded technical entries, корреляцию операций и redaction; тесты persistence/background/manual/restart, buffer, identity, secrets и generation export gate.
- [x] Окно: единый controller, синхронный запрет на pause/focus loss, независимый Recents API33+, состояние авторизации и session. Для API26–32 сохранять FLAG_SECURE (не обещать защиту Recents при разрешённом захвате без аппаратной проверки). Тесты на 28/34: default/locked/active/background/manual/foreign flags.
- [x] Инструментировать фактические private operations/file store/privacy cleanup и lifecycle; существующие guards, порядок IO/commit/delete и публичные логи без приватных идентификаторов сохранить.
- [x] Панель журнала: отдельный screenshots switch, явный статус сессии, просмотр/экспорт подробных событий, защита от позднего экспорта после отключения. Обновить UI regression и inventory.
- [x] CI v2 quick-privacy + обязательный Lint на точном SHA; проверить XML/coverage/результат и обновить основную Сводку. Версия301 и PR200 draft неизменны, выпуска нет.

## Проверки и ограничения среды
База249d948e, CI348 completed/success; выделенный detached worktree. Локального Gradle/SDK/Kotlin compiler нет; ./gradlew --version не может скачать Gradle (Network is unreachable). Kotlin проверки выполняются штатным CI v2, без альтернативного сборочного маршрута. Не выдавать добавленный тест за выполненный RED/GREEN до результата CI.

Tests written first; local RED cannot run: no Kotlin/Gradle distribution and network download unavailable. No claim of executed RED. Runtime verification deferred to the required CI v2 privacy lane.

## Проверка до CI
- Независимый review: исправлены quoted/JSON/URI credential redaction, экспорт после блокирующего provider open и синхронный window revoke с live state. Добавлены регрессионные проверки.
- Локальные CI helper36/36, source guards и diff-checkPASS.
- Публикация29501cd7 имеет то же полное дерево e24dbdf1, что локальный a55a03f6. Git push без авторизации; опубликовано через GitHub connection.
- CI349 получил старый249d948e из события PR. Не засчитывать новым изменениям. Не менять remote HEAD до terminal349; послеterminal опубликовать подготовленный явный flow.collect import, затем проверить livePRHEAD до метки.

## Итог
CI350/46411779553 completed/success на exact019f2daf98ec57fdedc062694407bd14631b5a7b: compile включаяandroidTestPASS, privacy1059/1059, 0fail/skip, 1isolated/2workers, Lint0errors/124warnings/35information. SHA/CRC обоихZIP, исходный gate.validate_cases, focused.validate_markers и14diagnostic cases проверены. Сводка обновляется результатом. APK/версия/доставка не изменены, аппаратнаяQA ожидается.
