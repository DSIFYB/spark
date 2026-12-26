# Spark 4.0.4 (73) · дополнительный персонаж C

## Основание и критерии

Изолированный исходный кандидат от 4.0.3 (72), `54fee59d0388d1ddb73ae40e5288e745edbe266bb4d221108ce1103a4d35c8b6`. Владелец выбрал дополнительную иллюстрацию C (каре, блузка, чёрная юбка/чулки). Она не заменяет прежний маскот, не меняет launcher, логотип, темы, чат, API или инструменты. Не выполнялись сетевые модельные запросы и подпись.

- Appearance/Oформление → «Маскот агента» → нативный выбор «Классический Spark» / «Аниме · C», превью в текущей теме, явное действие сохраняет выбор локально (`spark_visual`, отдельный ключ `agent_mascot`). Обе стороны переключения и неизвестное/повреждённое значение: Classic по умолчанию. Выбор недоступного изображения не предлагается как успешный; сохранённое недоступное изображение отображает прежний маскот и понятное пояснение в настройке.
- Точный исходный PNG включён как bundled asset `app/src/main/assets/spark_mascot_alt_c.png`: SHA-256 `4ca9685ed676ea74658b937c2a82edd43f74691b5e70a5d093abea274ef1d681`, RGBA 1024×1536, 1 356 530 байт. Без перекодирования, фона, подкрашивания, внешних ссылок и фотографий-референсов. Проверяется исходный размер/формат/alpha/не более 6 MiB decoded bitmap. Один экземпляр на процесс, загружается только для выбранного варианта или при открытом выборе. При отсутствии/ошибке нет повторного чтения; fallback Classic.
- Нативное рисование `Canvas.drawBitmap` с source rect `(307,18,746,1513)` для пустого Agent; все пиксели alpha≥8 внутри, виден полный рост. На header 32/48 dp, адаптивной строке и dock 23 dp — портрет `(358,18,655,315)` (явный crop лица, волос, части плеч). Размеры hero 100×172 dp при ширине <340 dp или fontScale >1.3, иначе 112×208. Не изменены геометрия Classic и поведение gesture-first/обычных маршрутов. Сохранены исходные зоны касания, рулёжка исходной навигации и composer.
- Использованы существующие `MascotMotion`, `MascotReactionGate`, реальные состояния и жизненный цикл `SparkMascotView`; вариант C получает только ограниченный поворот (≤3°), равномерный масштаб (≤1.04) и сдвиг/плавный возврат. Отдельные покадровые спрайты, движение глаз/губ, смена выражений лица не реализованы. Нет дополнительного таймера, сети, состояния задачи или семантического ввода. Прежние правила idle/working/verified complete/error, отключение motion, скрытие/отсоединение и декоративные превью сохранены. Альтернативный персонаж — декорация, не отдельное управление и не источник статуса задачи.

## Точные артефакты

- JAR: `6150949bc45c71941562329bc181474e637360090b993f6e6100a45ee8575e7a`.
- Неподписанный технический APK: `7085f6acfba2091d797c66c5fdc6caf736176fdeb76ffac3c4ab69a6cd72415e` (15 533 717 байт). `dev.lumen.chat.preview`, 4.0.4 / 73, min26 / target34. AAPT, D8, ZIP test и zipalign 16 KiB PASS. Проверено наличие ровно одного неизменённого PNG в APK; восемь оригинальных ресурсов Classic/launcher побайтово совпадают с 4.0.3.

## Проверки

| Проверка | Статус и доказательство |
|---|---|
| `bash build-cli.sh --unsigned` | PASS, точные суммы выше; подпись не выполнялась. |
| `bash qa/run_mascot_alt_checks.sh "$APP" "$APK"` | PASS на точном JAR: 95 040 поз clip/drag, 380 160 ограниченных углов bitmap для нескольких плотностей и размеров/режимов; сохранение пропорций и reduced-motion. Выбор/возврат/восстановление обоих вариантов в отдельных JVM через реальный production preference caller и **host-only** SharedPreferences substitute. Неуспешная запись, неизвестное значение, неправильный тип, отсутствующий asset, один cache; PNG и двоичная упаковка подтверждены. Первый запуск QA не скомпилировался из-за имени вложенного типа в новом тесте, исправление только теста и повтор PASS; JAR неизменён. |
| `bash qa/run_mascot_checks.sh` | PASS: 27 027 прежних поз, 73 629 прежних viewport frames, 720 реакций, 16 lifecycle комбинаций, 72 перехода, прежняя очередь и отмена. |
| `python3 qa/mascot_alt_source_checks.py "$APK"` | PASS: SHA восьми исходных ресурсов; тело старого draw, motion/reaction, touch и lifecycle побайтово; wiring фактических Activity/settings/gesture/normal/dock entry points. |
| `python3 qa/mascot-alt/preview-crops.py` | PASS: просмотр actual crops на светлом и тёмном фоне, 23/32/48 dp, 320/411 dp hero. PNG render только на host, не скриншот Android. |
| Независимый критик | PASS точного JAR: 48 000 randomized corners для обоих source rect и clip/spring, arbitrary density/viewport, reduced-motion identity. 16 одновременных consumers — один bitmap, два opens; wrong-size RGBA/correct-size opaque RGB/truncated PNG fallback, без повторов. Прошли проверки сохранения и предыдущая MascotMotion suite. Android runtime не подменялся. |
| `bash qa/offline-regressions.sh "$APP"` | PASS точного JAR после исправления указанной выше опечатки в тесте: 17 прежних JVM-наборов, три source-проверки и новый набор. |
| `bash qa/gate.sh --preflight` | PASS, замороженные inputs и SHA JAR совпали; Chromium 158, replay V02 44/44 + V03 88/88, `browser_verified=true`, `release_gate_run=false`. На восстановленном хосте Playwright 1.62 применён уже проверенный внешний QA-only адаптер точного string wait predicate в эквивалентную closure `() => window.__lumenWidgetHeight > 0`, без изменения scorer/CSP, таймаута или production. |
| `bash qa/render-long.sh "$R"` | PASS: независимый LibreOffice, 120 A4 страниц, 120 таблиц/дробей, начало и конец каждого раздела. |
| `bash qa/run_api_integration.sh "$APP"` | PASS: 8 API integration + 5 reasoning/JSON groups на локальном loopback, без внешнего API. |
| `python3 qa/acceptance-integrity.py` + `python3 qa/android-regex-icu-audit.py` | PASS: исторические frozen predicates, ICU 76 — 544 полных литерала Regex, 0 ошибок; 137 динамических/неполных отдельно. |
| Android на Samsung / реальный TalkBack / Canvas, переключение и перезапуск, время первого decode, обновление поверх старого APK | NOT_RUN: `adb devices` без устройств; технический unsigned APK не установлен. Host-only stubs и PNG preview не доказывают Android layout, lifecycle и persisted SharedPreferences на реальном телефоне. |
| 13/13 живых сценариев, внешние chat/Images API | NOT_RUN: вне объёма этого локального патча; нет платных запросов и попыток. Исторический 11/13 относится к 4.0.0, не к 4.0.4. |

## Воспроизведение

```bash
bash build-cli.sh --unsigned
APP=out/work/app.jar
APK=out/work/aligned.apk
bash qa/run_mascot_alt_checks.sh "$APP" "$APK"
bash qa/run_mascot_checks.sh
bash qa/offline-regressions.sh "$APP"
bash qa/run_api_integration.sh "$APP"
python3 qa/acceptance-integrity.py
python3 qa/android-regex-icu-audit.py
bash qa/gate.sh --preflight
# R — каталог прогона из строки Run; не подменять JAR.
cmp "$APP" "$R/app.jar"
sha256sum --quiet -c "$R/frozen.sha256"
bash qa/render-long.sh "$R"
```

На Android проверить шаги: оставить Classic после обновления, открыть настройки и выбрать C, вернуться в Agent с пустой/непустой историей, открыть Chat и Agent обычным/жестовым маршрутом, сменить тему и масштаб, перейти в фон, перезапустить процесс, затем выбрать Classic и повторить. При отключённых системных анимациях персонаж статичен. Проверить чтение выбора TalkBack и сохранность чатов/черновика/поручений. Это обязательная отдельная приёмка. Не удалять старую установку.

Итог: локальный кандидат и независимая проверка PASS, реальное устройство и live acceptance не подтверждены. Не подписан, не опубликован и не передан владельцу данным исполнителем.
