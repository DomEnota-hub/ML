# QA242-07: подробная диагностика Личного

## Согласованное поведение
Административная сессия живёт до ручного отключения или завершения процесса; навигация, сворачивание и блокировка её не выключают. Отдельное разрешение скриншотов действует только в авторизованном Личном при активном окне. Авторизация, закрытые экраны и Recents защищены. По умолчанию скриншоты запрещены. Подробные логи содержат идентификаторы, имена, пути, операции, этапы, длительности и очищенные от секретов ошибки; не содержат PIN, ключей, токенов и содержимого файлов. Просмотр/экспорт доступны из журнала вне Личного.

## План
- [ ] Сессия и журнал: убрать автоотключение, добавить screenshots, process-local bounded technical entries, корреляцию операций и redaction; тесты persistence/background/manual/restart, buffer, identity, secrets и generation export gate.
- [ ] Окно: единый controller, синхронный запрет на pause/focus loss, независимый Recents API33+, состояние авторизации и session. Для API26–32 сохранять FLAG_SECURE (не обещать защиту Recents при разрешённом захвате без аппаратной проверки). Тесты на 28/34: default/locked/active/background/manual/foreign flags.
- [ ] Инструментировать фактические private operations/file store/privacy cleanup и lifecycle; существующие guards, порядок IO/commit/delete и публичные логи без приватных идентификаторов сохранить.
- [ ] Панель журнала: отдельный screenshots switch, явный статус сессии, просмотр/экспорт подробных событий, защита от позднего экспорта после отключения. Обновить UI regression и inventory.
- [ ] CI v2 quick-privacy + обязательный Lint на точном SHA; проверить XML/coverage/результат и обновить основную Сводку. Версия301 и PR200 draft неизменны, выпуска нет.

## Проверки и ограничения среды
База249d948e, CI348 completed/success; выделенный detached worktree. Локального Gradle/SDK/Kotlin compiler нет; ./gradlew --version не может скачать Gradle (Network is unreachable). Kotlin проверки выполняются штатным CI v2, без альтернативного сборочного маршрута. Не выдавать добавленный тест за выполненный RED/GREEN до результата CI.

Tests written first; local RED cannot run: no Kotlin/Gradle distribution and network download unavailable. No claim of executed RED. Runtime verification deferred to the required CI v2 privacy lane.
