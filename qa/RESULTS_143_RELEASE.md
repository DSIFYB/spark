# Spark 1.4.3 Beta — финальные результаты

Package `dev.lumen.chat.preview`, versionCode 29, versionName 1.4.3-beta, SDK35/min API26, прежняя подпись. SHA-256 APK `1adbcebf30c1259694eca3bfaa9c42a78141e6521143c1763fef5548d331ac59`. 136 production files неизменны после компиляции.

Восемь целевых групп на exact final app.jar и точных исходниках:
1. PASS: пример с пользовательского скриншота `hello`, двухbacktick-фрагмент и bold+inline code, точный CRLF исходника, обычный вес текста, ограниченный отступ.
2. PASS: стандартный fenced code, pipes/stars внутри кода, linked labels без исполнения, таблица и math boundaries, literal unmatched syntax, нет молчаливого обрезания длинного ответа.
3. PASS: реальная запись app.js, stdout 100/exit 0, scoped digest match; changed/missing version заблокирована, выбрана последняя подтверждённая правка.
4. PASS: без фальшивых карточек от list/failed/pending receipts, реальный nonzero exit, валидные источники.
5. PASS: source-level плоские file/terminal rows, компактный composer с inline context, 48dp touch targets, pure breakpoint at 320dp/200% переводит workspace в overflow. Это не физический layout test.
6. PASS: точные переводы app-owned ошибок/timeout/repair, произвольные provider details и questions не переводятся; RU branding, size units, локализованные детали.
7. PASS: общий default 16sp sans, прежние keys/font-size prefs, локализованная navigation/Work history и document controls — source-level.
8. PASS: ядро Work, storage, search, terminal и фактические квитанции совпадают с 1.4.2; единственное изменение CodingToolProtocol — допустимое краткое финальное описание результата при наличии подтверждённых файлов/вывода, не вместо объяснения.

Критик независим, обязательные замечания закрыты, PASS по замороженным исходникам. APK: подпись, alignment, ZIP, Android entries, permissions, assets, проверенные Rust ARM64/x86_64 — PASS. No physical Samsung/UI/gestures/large fonts/TalkBack/SAF/live API verification; не обещается полная верификация интерфейса на телефоне. Реальные технические данные и model answers сохраняются на исходном языке.
