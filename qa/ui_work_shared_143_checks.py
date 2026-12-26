#!/usr/bin/env python3
"""Small source-level gate for shared visual preferences/navigation, not a device UI test."""
from pathlib import Path
import re, zipfile
root=Path(__file__).resolve().parents[1]
src=root/'app/src/main/java/dev/lumen/chat'
read=lambda name:(src/name).read_text()
prefs=read('AnswerSizePreview.kt');main=read('MainActivity.kt');work=read('WorkActivity.kt');nav=read('SparkCompactNavigation.kt');doc=read('DocumentEditorActivity.kt')
assert 'const val DEFAULT_SP = 16' in prefs and 'const val DEFAULT_STYLE = "sans"' in prefs
assert 'getString("answer_font",AnswerSizePreview.DEFAULT_STYLE)' in main and 'getInt("answer_size",AnswerSizePreview.DEFAULT_SP)' in main
assert 'AnswerSizePreview.DEFAULT_STYLE' in work and 'AnswerSizePreview.DEFAULT_SP' in work
assert 'SparkLocale.t(c,"Работа","Work")' in nav and 'labelPaint.measureText(workLabel)' in nav
assert 'choice(workLabel,isWork)' in nav and 'SparkLocale.t(c,"Агент","Agent")' in nav
assert 'modes.addView(choice(chatLabel,!isWork),LinearLayout.LayoutParams(0,dp(c,48),1f))' in nav
assert 'bar.addView(destination(SparkLocale.t(c,"Чаты","Chats")' in nav
assert 'work.status==WorkStatus.COMPLETE->tr("Работа · готово","Work · complete")' in main
assert 'tr("Удалить рабочий чат?","Delete Work chat?")' in main
assert 'setFontVariationSettings("\'wght\' 400")' in doc and 'tr("Сохранить","Save")' in doc
assert 'modelButton=action(tr("ИИ","AI"))' in doc
print('PASS shared 16sp sans defaults, stored preference keys retained, localized Work/Agent navigation/history/design, regular document controls — source-level only')
# The visual release must not modify core execution, data, actual file evidence or search/terminal behavior.
archive=root.parent/'Spark-1.4.2-release-source.zip'
with zipfile.ZipFile(archive) as z:
 for n in ('WorkRunner.kt','WorkspaceRepository.kt','CodingTerminal.kt','CodingJavaScript.kt','CodingWorkspace.kt','WorkResultProjection.kt','WorkService.kt','WorkInternet.kt','Api.kt','ArtifactStore.kt','DocumentStructure.kt','DocumentVersions.kt'):
  p=src/n;assert p.read_bytes()==z.read('Lumen/'+p.relative_to(root).as_posix()),n
 # Only final-answer guidance changed in the coding protocol, not the parser/registry/dispatch.
 protocol=src/'CodingToolProtocol.kt'
 brief=" When delivering verified files or terminal results, summarize briefly: Spark shows file cards and tool output directly. Do not duplicate complete source/output or add filler unless the user asks for it. For explanations and questions, give the requested detail."
 assert protocol.read_text().replace(brief,'',1).encode()==z.read('Lumen/'+protocol.relative_to(root).as_posix())
print('PASS Work execution, search, storage, verified-file projection and terminal unchanged; coding protocol only concise final-answer guidance changed')
