# Независимая приёмка 2.7.1 UI Beta

Скрипты не добавляют производственные классы и не заменяют код приложения. Fixture Kotlin компилируется отдельно с `-Xfriend-paths` против **точного JAR** из APK-сборки. Сравнение APK проверяет прежнюю подпись, стабильный идентификатор, отсутствие новых разрешений, 16 KiB выравнивание, байты прежних native-модулей и изолированный QuickJS. Тест шрифта метаданных использует Python `fontTools`, границы Unicode — JVM `\X`; Android использует ICU на устройстве.

```bash
# Рабочая папка исходников Spark; пути SDK/host JNI и baseline укажи явно при необходимости.
export LUMEN_TOOLCHAIN=../spark-toolchain
bash qa/micro-critic/run-exact.sh out/work/app.jar "$(sha256sum out/work/app.jar | cut -d' ' -f1)" ../spark-quickjs-host
bash qa/micro-critic/check-package.sh out/Spark-2.7.1-ui-beta.apk ../spark_runtime_lab/out/Spark-2.7.0-runtime-beta.apk
```

Проверяются события и статус Work, раскрытие и привязка на уровне исходных маршрутов, настоящие веса и кириллица, редуцированное движение и сроки рендера, SSE/JSON и opt-in диагностика, сохранение прежних настроек, живой локальный таймер на моделированном monotonic clock, строгая таблица/график, Web и QuickJS на контролируемых моделях. Ленты/настройки проверяются на уровне native wiring и JVM-проекций, не на физическом Samsung/TalkBack/IME. Сетевой транспорт Lachuga и Android AlarmManager не подменены пользовательской «проверкой на устройстве».
