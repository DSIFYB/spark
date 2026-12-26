# Lumen: тесты API на JVM

Сетевой модуль не требует Gradle или дополнительных runtime-зависимостей в APK: Android предоставляет `org.json`. Для JVM-теста нужен `org.json:json:20250517`, а также компилятор Kotlin не ниже 2.1, стандартная библиотека Kotlin и JDK 17. Запуск из корня проекта:

```bash
# Укажите локальный путь к jar org.json.
JSON_JAR=/path/to/json-20250517.jar
kotlinc -classpath "$JSON_JAR" \
  app/src/main/java/dev/lumen/chat/Api.kt app/src/main/java/dev/lumen/chat/Reasoning.kt tests/api/ApiTest.kt \
  -include-runtime -d /tmp/lumen-api-test.jar
java -cp "/tmp/lumen-api-test.jar:$JSON_JAR" dev.lumen.chat.ApiTestKt
```

В тестах подменяется только транспорт `HttpURLConnection`. Реальный ключ и доступ в интернет не нужны. Проверяются обнаружение моделей, SSE, формат запросов, ошибки, редиректы и отмена. Совместимость с реальным аккаунтом Lachuga этими тестами не установлена.
