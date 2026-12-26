# Spark 4.0.8 (77) — явный режим Image

База опубликованной 4.0.7 (76): `d85e77f116356f2175d3bce0caed70399fdba80d08a5c9afad27fd4f83c119a7`, дерево `7eaad28de09e9ef3bc5fccef4aa79dea36262b51270651e97b072f30129cae31` совпадает с исходным проверенным коммитом; точный JAR `7ecec7a91767550c075f16a0525f26e456c942c1ed162dddd943c14994390c10`.

## Воспроизведение и выбранное решение

На старом JAR реальный `GenerationRunner` и `ChatStore` в синтетическом чате создали PNG, затем корректно выполнили изменение цвета. После повторного открытия короткая команда о полном росте не совпала со старой визуальной grammar: ушёл 1 mock запрос Chat, 0 к Images, обычный текстовый ответ сохранился без PNG. Проверено отдельно с точной короткой фразой владельца, **без использования его PNG/фотографий и без публикации личной переписки**. Старые PNG сохранены. Реальный Tooken и Lachuga не вызывались.

Владелец выбрал простой явный режим вместо расширения автоматического распознавания. В composer рядом с 🌐 появилась иконка Image с активной подсветкой и доступным именем. Когда режим включён, компактный chip показывает «Новое» или «Правка последней», его можно переключить; на новой пустой истории это «Новое». При успешном результате той же задачи режим переходит к правке последнего PNG. OFF оставляет прежние маршруты 4.0.7; для свободных визуальных формулировок нужно включить Image, а не рассчитывать на old trigger grammar. Состояние только в памяти текущего владельца/проекта, выключается при смене чата/проекта и не восстанавливается после перезапуска как неявное разрешение. Временный чат не поддерживает Image. Поиск и Image взаимоисключающие; режим/навык и вложения блокируют Image, а не активируют другой маршрут.

## Границы и сохранность

- `ExplicitImageTurn` замораживает видимый New/Edit + точный `SparkImageTarget(owner,messageId,imageId,hash)` при Send. Это именно действие UI, а не разрешение из текста/модели/метаданных истории. `GenerationRunner` проверяет `consumeDraft`, owner/project, точный новый user turn/marker, отсутствие конфликтного режима и памяти. Затем checked save user turn, один image POST; **0 Chat model calls**, независимо от подключения или ключа Chat. Никакого fallback.
- Новое: `/images/generations`, только текущий raw trimmed prompt и выбранная отдельная модель/key (не прошлый PNG, история, origin или prose). Правка: `/images/edits`, один multipart PNG из фактически последней подтверждённой квитанции того же чата, только текущая команда плюс короткая инструкция сохранить остальные детали. Повторно проверяются точный сохранённый lineage, target, файл SHA/размер/формат и отдельная ревизия настройки. Даже после неудачного обычного текстового ответа режим может явно выбрать последнюю фактическую PNG-квитанцию; нет произвольного выбора старых/чужих/нескольких файлов. Повреждённая новая квитанция — барьер, не основание молча выбрать старый PNG. Выбор New никогда не читает прежний PNG. Проверка нового запроса без источника заново сверяет committed user lineage перед provider open.
- Независимая negative-only проверка сырого описания не требует слова «нарисуй»/визуальной грамматики. Ограничены длина, секреты и фактические ключи, внешние действия, смешанные задачи, ссылки, отсутствующие документы/файлы, устаревшие/множественные ссылки на изображения и точный pixel-edit. Какое-либо упоминание визуального объекта/диаграммы не само по себе основание отказа. Последняя узкая правка по замечанию критика — явная ссылка «на основе документа», `based on my file` и аналогичные ссылки на отсутствующий документ не оплачиваются даже в ON. Нет повторов, ложной квитанции, несанкционированной передачи файла, автоматической эскалации на Chat.
- Локальный marker `explicitImageRequest` в **user turn** хранит только факт прежней явно отправленной команды и запрещает исторический Retry превратить её в новый платный запрос/обычный ответ. Marker не авторизует ничего сам по себе, удаляется из модельной проекции. `imageReceiptUnavailable` — локальный barrier при malformed сохранённой image receipt; при неизвестной ссылке уборка консервативно сохраняет кандидатов, а не удаляет байты или выдаёт разрешение чтения. Старые версии без новых полей открываются, режим OFF по умолчанию. Старые PNG и чат-сообщения не меняются при успешных новых операциях.

## Проверки точного кандидата

Финальный JAR `705ba029ac8f162318afcc4a13a203fe0915967ef1043167cd6394b3039e6d5f`; неподписанный APK `1e06f625cb46066f27d323efae5820a3b217c572fbd0f1d03c0048772ff3da52`. `bash build-cli.sh --unsigned`, проверенные pinned SDK/Kotlin/native/vendor hashes. `unzip -tq`, `zipalign -c -P 16 4`, `aapt dump badging` — PASS. Номер 4.0.8 / 77, package `dev.lumen.chat.preview`, minSdk 26, targetSdk 34.

| Проверка | Статус |
|---|---|
| Exact 4.0.7 исходный+color edit → открыть сохранённый чат → короткий framing | REPRO 1 mock Chat / 0 image POST; две действительные квитанции остались; private exact phrase отдельно |
| `qa/run-image-mode-408.sh` exact 4.0.8 | PASS: сохранённая прежняя ошибка → выбранная правка newest PNG; ON raw NEW 0 Chat + 1 generation; два переоткрытия/edits 0 Chat + 1 multipart each с байтами последнего PNG; New override без чтения старого PNG |
| Owner/scope/marker/retention | PASS: смена владельца, OFF restart, retry blocked, source changed/missing/older/multiple/malformed, settings revoked, unsafe/mixed/secret/files/URLs/отсутствующий документ RU/EN, отсутствие Chat fallback; реальное повреждение raw receipt → reopen/save/GC сохраняет байты |
| UI wiring + geometry | PASS источник выбора/доступное имя/0 Chat direct routing, две группы 48dp и existing composer reflow 320/360/411dp, font2x; Samsung UI NOT_RUN |
| Независимый критик на точном финальном JAR | PASS отдельные real Worker+ChatStore+mock transport три группы; ON New/Edit/latest, OFF, stale source/setting/owner, marker, cancellation/error, missing-source RU/EN 0 calls |
| `qa/offline-regressions.sh`, 18 JVM suites + source checks / mascot | PASS |
| `qa/run-image-polite-407.sh` | PASS прежние 15 успешных + 20 локальных отказов + 11 обычных |
| `qa/run-image-context-405.sh` | PASS весь прежний multipart/context/migration/source/race/error/cancel + image retention |
| `qa/run-image-stability-406.sh` | PASS fixed/chunked 48/64/96 MiB, edit56, при 24 MiB safe image_memory, strict JSON, worker/store, thumbs, старый отчёт |
| Host ICU76 | PASS 568 literal Regex, 148 dynamic/incomplete skipped; 223 expanded static fields, 892 коротких finds. Android NOT_RUN |
| `qa/doc35/run-crash-guard.sh`, `qa/acceptance-integrity.py` | PASS; structural integrity не означает новый живой frozen gate |


Команды:

```bash
bash qa/run-image-mode-408.sh "$BASE407" "$CANDIDATE" out/image-mode/pair
bash qa/offline-regressions.sh "$CANDIDATE"
bash qa/run-image-polite-407.sh "$BASE406" "$CANDIDATE" out/image-polite/pair
bash qa/run-image-context-405.sh "$BASE404" "$CANDIDATE" out/image-context/pair
bash qa/run-image-stability-406.sh "$BASE404" "$CANDIDATE" out/image-stability/pair
bash qa/doc35/run-crash-guard.sh "$CANDIDATE"
python3 qa/ui_image_mode_408_checks.py
python3 qa/acceptance-integrity.py
```

Физический Samsung, реальный Tooken/Lachuga, внешний UI/TalkBack и модельное качество картинок, подпись/обновление и новый живой frozen 13-task — **NOT_RUN**. На устройстве проверить: включить Image в пустом чате, отправить короткое описание без magic words, после реального PNG отправить два коротких уточнения, выбрать «Новое», выключить Image и продолжить обычный разговор. Оригиналы не удалять. Не обещать точное пиксельное сохранение лица/сцены и не повторять оплаченный запрос автоматически.
