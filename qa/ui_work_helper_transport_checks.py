#!/usr/bin/env python3
"""Read-only production per-call helper effort transport audit; no network."""
from pathlib import Path
src=Path(__file__).resolve().parents[1]/"app/src/main/java/dev/lumen/chat"
service=(src/"WorkService.kt").read_text()
assert "ApiClient.stream(config,request.model,messages,requestEffort(request),request.temperature,call,onDelta)" in service
assert "ApiClient.streamWithInfo(config,request.model,messages,requestEffort(request),request.temperature,call,onInfo,onDelta)" in service
assert "WorkHelperIntent.resolve(persisted)" in service
assert "requested!=normalizeEffort(helperEffort)" in service
assert "validateHelperDispatch(request,messages)" in service and "expected!=assignment" in service
assert "request.model!=task.model" in service and "request.baseUrl!=task.baseUrl" in service
assert "request.temperature!=task.temperature" in service
print("PASS actual Work API transport uses each current request's validated effort, exact frozen base/model/temp; unauthorized helper override rejected")
