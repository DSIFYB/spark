# Независимая проверка Spark Runtime

Хостовая проверка фактического JAR из сборки APK, а не Kotlin-оверлея. При наличии финального хеша передайте его третьим параметром. Реальный JS выполняется тем же исходником JNI и QuickJS, пересобранными для хостовой JVM. Это не гарантия запуска Binder, watchdog или ARM-библиотеки на Samsung.

```bash
# Из корня исходников; LUMEN_TOOLCHAIN — абсолютный путь к подготовленному SDK/компилятору.
native/quickjs/build_native.sh --host /tmp/spark-quickjs-qa
qa/runtime-critic/run-exact.sh out/work/app.jar /tmp/spark-quickjs-qa
```

Проверяются: терминал с файлами, выводом, реальными ошибками и лимитами; изоляция рабочих папок; разбор HTML, политика адресов, редиректы и отказ/отмена; реальный цикл `GenerationRunner`/`WorkRunner` с управляемыми ответами модели и проверяемыми квитанциями; существующие сценарии поиска, API и Work. Hook страницы в оркестрационных тестах контролирует сетевой эффект; это не живой Lachuga.

Дополнительно можно указать `SPARK_CRITIC_WEB_CORPUS=/path/to/html` для точного парсера на самостоятельно сохранённых HTML. В исходники копии сторонних страниц не включены. В папке ожидаются файлы:

| Имя | Публичный источник |
|---|---|
| `example.html` | https://example.com/ |
| `mdn-json.html` | https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/JSON |
| `nasa.html` | https://science.nasa.gov/solar-system/ |
| `wikipedia-ru.html` | https://ru.wikipedia.org/wiki/Клетка |

`SPARK_CRITIC_LIVE=live` дополнительно вызовет настоящий HTTPS-транспорт на Example и MDN, если этому окружению доступна прямая сеть. Классифицированная ошибка соединения отмечается `LIVE NOT VERIFIED`, а не засчитывается как успешная загрузка. Парсер на файлах, полученных отдельно, не доказывает полноценный HTTPS-запрос из APK.
