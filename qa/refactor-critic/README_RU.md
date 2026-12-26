# Независимые гейты аудита

Из корня экспериментальной копии:

```bash
BASE=../spark_micro_ui/out
APP=out/work/app.jar
# На 2.7.1 ожидаются ровно две воспроизведённые ошибки, а не успешная приёмка.
bash qa/refactor-critic/run-storage.sh "$BASE/work/app.jar" deb3267f505e12be11da5269c3aa52ec254a6ed9a317dc581fb9442a28f8c136
# Хеш кандидата брать из проверенной сборки, не из предыдущего релиза.
bash qa/refactor-critic/run-storage.sh "$APP" <SHA256_JAR> --with-work
bash qa/refactor-critic/verify-apk.sh <CANDIDATE_APK> "$APP" "$BASE/Spark-2.7.1-ui-beta.apk" <VERSION_CODE>
```

Опция `--with-work` дополнительно проверяет старый пользовательский сценарий на точном JAR: исходная фраза с опечаткой, неисполнившаяся первая команда, корректное создание файла, реальный вывод 73 и квитанция выполненной версии. Штатный JNI/QuickJS на хосте и состав Android APK проверяются отдельно. Ни сборка, ни эти тесты не доказывают запуск QuickJS по Binder, Android-обновление, работу Samsung/IME/SAF или ответ Lachuga.

См. [архитектурную проверку и план](ARCHITECTURE_RU.md).
