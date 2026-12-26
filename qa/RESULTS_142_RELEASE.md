# Spark 1.4.2 Beta — финальные результаты

Package `dev.lumen.chat.preview`, versionCode 28, versionName 1.4.2-beta, прежняя подпись. SHA-256 APK `060a6743a0a40b1d2fcdc19074a7fe69d0ef6bde48b6d5ea0f72e19a7317f3b8`. SDK35, минимальный API26. 133 производственных файла неизменны после компиляции.

## Целевые проверки по этапам, exact final app.jar
- Терминал, 2 группы PASS: actual JS→100, настоящие размер/SHA-256, поиск по workspace, запрет доступа к соседней папке/host/shell; строгий JSON целиком, форматированный ограниченный stdout, ошибки, отмена, неизменность файла.
- Поиск, 2 группы PASS: optional решение модели (JS→JavaScript) + подтверждённые реальные fixture sources + файл/запуск; explicit поиск не пропущен и сохраняется при продолжении; приватный ID Q7, подстрока, email, запрещённая область и повтор не идут в сеть, search-only текст не является выполнением coding. Mock search, не живой провайдер.
- Результаты, 2 группы PASS: actual app.js→100 exit 0, scoped receipt/hash, изменённая/недоступная версия и другой scope, последняя фактическая правка; ложные/незавершённые/list-only receipts не создают карточку, неуспешный exit сохраняется, только валидные HTTPS sources. Native layout/действия reviewed source + compile, не device.
- Документы, 1 группа PASS: реальные DOCX + отдельный MD, байты и метаданные после переоткрытия. DOCX SHA `908e10fd8dbe93f32f4f3c97339c1f69a61700bf44007117f1097631a8c84fc9`, идентичен отрисованному и визуально проверенному одностраничному fixture до финальной сборки. PDF Android renderer в этом релизе не менялся, не проверен живым устройством.
- 5 старых Work групп PASS на том же exact jar: монотонный прогресс/частичный timeout/resume; interrupted mutation no-replay/real JS/изоляция/удаление; choices/stale/caps/provider privacy; прежний запрос с 73 и correction; пустая рамка/дубли/проза, bounded recovery и невозможность false success от текста.

Независимый критик повторно принял исправления (privacy короткий ID/substring, обновление карточки после изменения, метки фаз). APK PASS: подпись, alignment, ZIP, Android entries, permissions, assets, Rust ARM64/x86_64. Установка поверх предыдущей версии на физическом Samsung, SAF, actual UI/gestures/320dp/200% font, живой Lachuga/поиск не проверены. Терминал — изолированный набор команд и JS subset, не полноценный Linux; Work tool calling пока совместимый текстовый протокол.
