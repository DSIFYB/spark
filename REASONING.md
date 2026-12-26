# Уровни рассуждений в Lumen 0.3

## Выбор и запрос

- «По умолчанию» не отправляет `reasoning_effort` ни пустой строкой, ни `null`. Значение выбирает провайдер.
- Если ответ `/models` перечисляет уровни, меню использует именно этот список. «Заявлено API» описывает источник списка, а не результат контрольной генерации. Пустые поля не скрывают непустые уровни в другом документированном поле. Явное `supports_reasoning: false` отключает профиль.
- Если метаданных нет, для известных сочетаний адреса и модели предлагается профиль. На прокси это подсказка по возможностям исходной модели, а не подтверждение маршрута или реализации шлюза.
- Ручные уровни отмечены как экспериментальные. Клиент отправляет выбранную строку в верхнеуровневом `reasoning_effort`, без скрытого преобразования в другой уровень. При ошибке не повторяет генерацию автоматически.

## Проверенные спецификации

| Сочетание | Варианты и границы |
| --- | --- |
| Kimi K3.2 Flash | [Moonshot](https://platform.kimi.ai/docs/guide/kimi-k3-2-flash-quickstart): `low`, `medium`, `high`, `xhigh`, `max`; в исходном API при пропуске поля — `max`. Параметр `temperature` для этой модели не отправляется. Moonshot пока не заявляет открытого доступа через свой API-кабинет. [Каталог Lachuga](https://lachuga.shop/api-tokens) модель показывает, но пересылка уровня поставщиком здесь не проверялась. |
| Kimi K3 / K3.1 Pro / Highspeed | [Kimi K3](https://platform.kimi.ai/docs/guide/kimi-k3-quickstart), [K3.1 Pro](https://platform.kimi.ai/docs/guide/use-reasoning-effort): `low`, `high`, `max`. На Lachuga это профиль, а не обещание поддержки. |
| GPT-6, известные модели | [OpenAI](https://developers.openai.com/api/docs/guides/reasoning?api-mode=chat): осторожный профиль `low`, `medium`, `high`, `xhigh`. Набор зависит от модели и маршрута; `max` в Responses не означает `max` в Chat Completions. |
| DeepSeek | [Документация](https://api-docs.deepseek.com/api/create-chat-completion/) прямо описывает `reasoning_effort` с `none`, `low`, `high`, `max`. Lumen также понимает метаданные [`effort.supported_levels`](https://api-docs.deepseek.com/api/list-models/). |
| Gemini | В [совместимом маршруте](https://ai.google.dev/gemini-api/docs/openai) Gemini принимает `reasoning_effort`; уровни зависят от модели. Нативный `generateContent` не используется. |
| Grok 4.5 / 4.6 / 4.7 | [xAI](https://docs.grok.com/developers/model-capabilities/text/reasoning), [Chat Completions](https://docs.grok.com/developers/rest-api-reference/inference/chat-completions): `low`, `medium`, `high`; на 4.6 и 4.7 ещё `xhigh`. |
| MiniMax M4 / M4 Highspeed / M3.1 Flash | [MiniMax](https://platform.minimax.io/docs/api-reference/text-openai-api): `low`, `medium`, `high`, `xhigh`, `max`. Параметр `temperature` опущен по спецификации. |
| GLM 5.3 / 5.3 Flash / 5.4 | [Z.AI](https://docs.z.ai/api-reference/llm/chat-completion): `low`, `high`, `max`. |
| Qwen4 Max | [Alibaba Cloud](https://help.aliyun.com/en/model-studio/qwen4-max): `low`, `high`, `xhigh` как три отдельных уровня. |
| Step 5 | [StepFun](https://platform.stepfun.com/docs/zh/guides/models/step-5): `low`, `medium`, `high`, `xhigh`, `max`. |
| Claude напрямую | [Anthropic](https://platform.claude.com/docs/en/cli-sdks-libraries/libraries/openai-sdk) пишет, что слой совместимости игнорирует `reasoning_effort`. Для прямого адреса Lumen оставляет «По умолчанию». Нативный Messages API и отдельные бюджеты `thinking` эта версия не реализует. На стороннем шлюзе поведение может отличаться. |

## Проверка

В автономных тестах фиксируется тело HTTP-запроса, включая все пять уровней Kimi и отсутствие поля на «По умолчанию». Проверяются приоритет метаданных, экспериментальные варианты, запрет неверного параметра для прямого Claude и отсутствие повторной отправки после 400. Реальные ключи и реальные запросы в Lachuga не используются. Тесты не устанавливают, что шлюз применяет указанный уровень; для этого нужна информация от самого сервера и отдельная проверка.
