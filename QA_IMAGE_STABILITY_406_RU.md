# Spark 4.0.6 (75) — локальная проверка стабильности изображений

База: опубликованный исходный 4.0.5 (74), `3ccc30b0be75576f9c00dd7a1f6744d0bbc764ee0e00b1109a6c0a8090d49211`. Причина расследования: приложение могло закрываться при сообщении в 15–20 слов и пользователь не мог сохранить диагностический отчёт. Реальный журнал текущего вылета и Samsung не доступны; **причина именно вылета на телефоне не установлена**. Старый отчёт 3.5/57 о `PatternSyntaxException` не доказывает ошибку 4.0.4.

## Воспроизведённый дефект

- Точный исходный JAR 4.0.4: `6150949bc45c71941562329bc181474e637360090b993f6e6100a45ee8575e7a`.
- Синтетическая команда создания пейзажа (16 слов), настоящий синтетический PNG 1800×1100 RGBA, 7 923 583 байта, SHA-256 `157096652b462a4070e73afdeffcd353615a5889e619f94088ef5968586d8890`. JSON-ответ подаётся из файла через mock `HttpURLConnection`, не из второй большой копии в тестовой памяти. Нет сети, реального ключа, платного вызова или пользовательского содержимого.
- Full UTF-16 JVM (`-XX:-CompactStrings`, Java 21): прежний `TookenImageClient.generate` при 48 MiB выбрасывает `OutOfMemoryError` при создании строки из тела ответа; при 56–96 MiB — в накоплении строки `JSONTokener`. Контрольный парный скрипт воспроизводит OOM при 64 MiB. Это свидетельство конкретной нагрузки на heap, **не замер Android/ART или порог памяти Samsung**. Даже короткий запрос может получить большой PNG. В ScrollView прежняя карточка, ставшая невидимой, оставляла bitmap в ImageView после вытеснения из LRU; размер самого LRU не ограничивал суммарное удержание ранее посещённых карточек.

## Исправление

- `TookenImageResponse.read`: общий ответ для `/images/generations` и `/images/edits`. Тот же HTTP/MIME, лимит Base64/JSON, длина, CRC и PNG, cancellation/timeout; без двойной копии всего wire body и без большого `JSONObject`/UTF-16 StringBuilder. Для известных длин выделяется точный байтовый массив, неизвестные растут до прежнего жёсткого предела. `ApiWireJson.Scanner` проверяет весь JSON (синтаксис, глубина48, уникальные ключи), извлекает только строку root.data[0].b64_json при единственном элементе data; валидирует ASCII/escape/count и передаёт поток Base64 существующему JDK декодеру непосредственно в массив PNG. Не разрешаются URL, несколько изображений, вложенный или поддельный data, дубли полей. Модельный JSON-парсер остаётся прежним.
- Нехватка heap внутри изолированного приёма ответа или bitmap-проверки получает честный `image_memory`, без автоматического повтора, ложной квитанции или сброса уже сохранённого user turn. Catch только в этих границах; системное убийство процесса, общая нехватка памяти в других слоях и невозможность создать даже текст ошибки не гарантируются.
- `SparkGeneratedImageThumb` освобождает drawable и подписку при уходе из viewport, скрытии окна и detach; callback повторно проверяет видимость. LRU 6 MiB, один worker, прежние decode limits и локальный кэш остаются. Не делать `recycle()` общего bitmap; повторный вход читает локальный PNG/кэш, не скачивает и не генерирует заново. Исходный PNG, размер/качество, просмотр, SAF/share и typed receipt не изменены.
- Настройки → Диагностика API: сохраненный crash receipt показывает версию/код и пометку другой версии. Явное ручное копирование/экспорт доступны независимо от активного API-журнала (одновременно один picker); файл отчёта сохраняется в приложении и после отмены/несостоявшегося экспорта. Текст прямо описывает best-effort Java capture и возможное отсутствие отчёта после завершения Android-процесса. Запись по-прежнему только вручную, одна сессия; никаких ключей/сообщений/автоотправки.
- История/черновик: доказана фактическая запись user turn до mock-image POST; при ошибке он остаётся в повторно открытом `ChatStore` ровно один раз, без orphan PNG. Дебаунс редактирования, временные чаты и модельный wire не менялись. Вылет до отправки и принудительное завершение Android процесса не проверены.

## Результаты точной локальной сборки

JAR: `68f916528efe6f013e209592af0d01a74f8b9a16cb540c5f96bc1386034d68eb`.
Неподписанный APK: `39363f1290aea62907206cb3ef3d801530721a5b069cb0116fa56672f11b1aaf`.
Сборка `bash build-cli.sh --jar` с зафиксированным toolchain; затем тот же D8, удаление META-INF multi-release, merge ZIP и `zipalign -f -P 16 4` из `build-cli.sh` на копии точных `base.apk` и `app.jar` без перекомпиляции. `cmp` JAR, `unzip -tq`, `zipalign -c -P 16 4`, `aapt dump badging` PASS. Package `dev.lumen.chat.preview`, versionName 4.0.6, versionCode 75, minSdk 26, targetSdk 34.

| Проверка | Результат |
|---|---|
| Исторический 4.0.4, heap64 UTF-16 JVM | REPRO OOM |
| Кандидат, fixed и chunked 48/64/96 MiB | PASS; точный SHA PNG |
| Кандидат, fixed и chunked 24/32/36 MiB | локально наблюдался `image_memory`, не fatal OOM; порог не универсален. Отдельный проход 40 MiB PASS, 36 MiB overlay PASS, exact/full 36 MiB FAILED cleanly |
| Кандидат edit source+response по 7.9 MB, heap56 | PASS, точный исходник отправлен одним mock multipart POST и тот же SHA ответа |
| Strict JSON/Base64, differential | PASS 2000 escaped/cap случаев + отрицательные дубли/форма/глубина/алфавит |
| Actual `GenerationWorkerExecution` / `GenerationRunner`, reopened `ChatStore` | PASS создание и правка, сохранение исходного PNG, 1 mock POST, точный текст, injected response/bitmap OOM → failure, 0 ложных квитанций/лишних файлов |
| Host Android test seams `SparkGeneratedImageThumb` / `SparkGeneratedImageThumbs` | PASS восемь attached cards, offscreen release, bounded reuse, hidden/detached completion. Не Android rendering |
| `qa/run-image-context-405.sh`, вся 405 multipart/context regression | PASS |
| `qa/offline-regressions.sh`, 18 JVM suites + source checks / mascot | PASS |
| `qa/doc35/run-crash-guard.sh` | PASS старый одноразовый приватный отчёт, делегирование fatal handler, bounds и reject неизвестных полей |
| ICU76 literal + actual initialized regex fields | PASS 556 literals (142 dynamic/incomplete skipped), 205 expanded static fields, 820 finds коротких синтетических RU/EN запросов. Не полный Android runtime |
| Независимый критик на точном JAR | PASS отдельный constrained-heap генерация/правка, 25 531 Base64 проверок, ошибка памяти и приватность отчёта |
| Реальный Tooken/Lachuga API, Samsung / ART runtime, Android scroll/frame memory, системный process kill, SAF/clipboard, подпись/установка, живой frozen 13-task | NOT_RUN |

Команды (из корня проекта, точный кандидат `CANDIDATE`, прежний `BASE404`):

```bash
bash qa/run-image-stability-406.sh "$BASE404" "$CANDIDATE" out/image-stability/pair
bash qa/run-image-context-405.sh "$BASE404" "$CANDIDATE" out/image-context/pair
bash qa/offline-regressions.sh "$CANDIDATE"
bash qa/doc35/run-crash-guard.sh "$CANDIDATE"
```

На телефоне: не удаляя приложение и историю, проверить обновление по прежней подписи, короткий обычный текст, короткую команду изображения и несколько явных правок; прокрутить длинную историю с PNG, открыть полноэкранный просмотр, сохранить оригинал и отчёт. При повторном вылете заранее включить ручную запись Java-исключения и проверить версию сохранённого отчёта; отсутствие отчёта не означает отсутствие системного убийства процесса. Не повторять платный запрос автоматически.
