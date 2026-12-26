#!/usr/bin/env python3
"""Read-only UI/Service whole-chat pin guardrails; not Android runtime test."""
from pathlib import Path
import re
p=Path(__file__).resolve().parents[1]/"app/src/main/java/dev/lumen/chat"
src=(p/"MainActivity.kt").read_text(); svc=(p/"GenerationService.kt").read_text(); data=(p/"Data.kt").read_text()
def compact(s): return re.sub(r"\s+","",s)
drawer=src.split("private fun openHistory()",1)[1].split("private fun drawerButton(",1)[0]
menu=src.split("private fun chatMenu(",1)[1].split("private fun openProjects(",1)[0]
assert "it.projectId==active?.projectId" in compact(drawer)
assert "compareByDescending<ChatThread>{it.chatPinned}.thenByDescending{it.updatedAt}" in compact(drawer)
assert "Закреплённые чаты" in drawer and "Остальные чаты" in drawer
assert 'if(chat.chatPinned)open.addView(decorative("pin")' in compact(drawer)
assert 'Закреплённый чат: ' in drawer and 'it.chatPinned||it.messages.isNotEmpty()' in compact(drawer)
assert 'if(selected.chatPinned)"Открепить чат"else"Закрепить чат"' in compact(menu).replace('"Открепитьчат"','"Открепить чат"').replace('"Закрепитьчат"','"Закрепить чат"')
assert "if(inFlight(chat.id))return" in compact(menu)
assert "if(inFlight(selected.id))return@setItems" in compact(menu)
assert "mutateProjectData(setOf(latest.id),{checkNotNull(store.setChatPinned(latest.id,!latest.chatPinned))})" in compact(menu)
assert "actual.chatPinned!=expected.chatPinned" in compact(svc)
assert "stored.chatPinned!=request.thread.chatPinned" in compact(svc)
assert 'val chatPinned: Boolean = false' in data and 'o.opt("chatPinned") == true' in data
assert "fun setPin(" in data and "fun setChatPinned(" in data
print("PASS: whole-chat pin menu, grouped drawer with pin icon, project-local order, active-chat guard, independent message pins and service CAS")
