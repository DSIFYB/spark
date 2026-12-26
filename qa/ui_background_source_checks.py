#!/usr/bin/env python3
"""Read-only source gates for Spark 0.9 per-job lifecycle/privacy. Not a device test."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET
p=Path(__file__).resolve().parents[1]/'app/src/main'
src=p/'java/dev/lumen/chat'
main=(src/'MainActivity.kt').read_text(); svc=(src/'GenerationService.kt').read_text(); ledger=(src/'GenerationState.kt').read_text()
root=ET.parse(p/'AndroidManifest.xml').getroot(); a='{http://schemas.android.com/apk/res/android}'
def span(s,lo,hi): return s.split(lo,1)[1].split(hi,1)[0]
def compact(s): return re.sub(r'\s+','',s)
permissions={el.get(a+'name') for el in root.findall('uses-permission')}
assert permissions=={'android.permission.INTERNET','android.permission.FOREGROUND_SERVICE','android.permission.FOREGROUND_SERVICE_DATA_SYNC','android.permission.POST_NOTIFICATIONS','android.permission.WAKE_LOCK','android.permission.RECEIVE_BOOT_COMPLETED','android.permission.SCHEDULE_EXACT_ALARM','android.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED','android.permission.VIBRATE'},permissions
service=next((x for x in root.findall('./application/service') if x.get(a+'name')=='dev.lumen.chat.GenerationService'),None); assert service is not None
assert service.get(a+'name')=='dev.lumen.chat.GenerationService'
assert service.get(a+'exported')=='false' and service.get(a+'stopWithTask')=='false'
assert service.get(a+'foregroundServiceType')=='dataSync' and service.get(a+'process') is None
app=root.find('application');assert app is not None
assert app.get(a+'allowBackup')=='false' and app.get(a+'usesCleartextTraffic')=='false'
print('PASS: private same-process dataSync foreground service, only expected permissions')
coord=span(svc,'fun start(context:', 'fun snapshot(chatId:')
assert 'startForegroundService' in coord and 'putExtra(EXTRA_JOB_ID,job.id)' in compact(coord)
assert 'putExtra(EXTRA_CHAT_ID' not in compact(coord) and 'apiKey' not in coord and 'messages' not in coord
assert 'ledger.begin(request)' in coord and 'ledger.launchFailed(' in coord and 'ledger.expireUnclaimed(job.id)' in coord
prepare=span(main,'private fun prepareAndSend(', 'private fun pollGeneration(')
assert 'GenerationCoordinator.start(this,GenerationRequest(' in compact(prepare)
assert 'disk.execute' not in prepare and 'net.execute' not in prepare
assert prepare.index('GenerationCoordinator.start') < prepare.index('maybeRequestGenerationNotification')
start=span(svc,'override fun onStartCommand(', 'private fun notificationManager(')
promote=span(svc,'private fun promote(', 'private fun createNotification(')
assert 'promote(slot)' in start and start.index('promote(slot)')<start.index('worker.execute')
assert 'startForeground(slot.notificationId,slot.note' in compact(promote)
assert 'ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC' in promote and 'Build.VERSION.SDK_INT>=29' in compact(promote)
assert 'START_NOT_STICKY' in start and not re.search(r'\bSTART_STICKY\b|\bSTART_REDELIVER_INTENT\b',svc)
assert 'ledger.claim(id)' in start and 'GenerationRunner.run' in start
assert 'ApiClient.stream' in start and 'ApiClient.stream' not in main
assert 'MAX_ACTIVE=2' in compact(ledger)
assert 'ThreadPoolExecutor(GenerationLedger.MAX_ACTIVE,GenerationLedger.MAX_ACTIVE,' in compact(svc)
assert 'ArrayBlockingQueue<Runnable>(GenerationLedger.MAX_ACTIVE)' in compact(svc)
print('PASS: two bounded worker slots; process-local IDs, promote before API, no paid redelivery, unclaimed watchdog')
note=span(svc,'private fun createNotification(', 'private fun acquireWakeLock(')
assert 'NotificationManager.IMPORTANCE_LOW' in note and 'Notification.VISIBILITY_SECRET' in note
assert 'PendingIntent.FLAG_IMMUTABLE' in note
assert 'PendingIntent.getService(this,job.id.toInt()' in compact(note) and 'PendingIntent.getActivity(this,job.id.toInt()' in compact(note)
assert 'putExtra(GenerationCoordinator.EXTRA_JOB_ID,job.id)' in compact(note)
assert 'job.request.thread.title' not in note and 'job.request.config' not in note and 'job.request.messages' not in note
assert 'GenerationCoordinator.EXTRA_CHAT_ID' in note and main.count('getStringExtra(GenerationCoordinator.EXTRA_CHAT_ID)')>=2
assert 'POST_NOTIFICATIONS' not in start
assert 'requestPermissions' in main and 'maybeRequestGenerationNotification' in prepare
assert 'GenerationCoordinator.ledger.cancel(id)' in start
assert 'notify(slot.notificationId,slot.note)' in compact(start)
print('PASS: separate private open/stop PendingIntents and notification IDs per job')
acquire=span(svc,'private fun acquireWakeLock(', 'private fun release(')
release=span(svc,'private fun release(', 'private fun finishService(')
finish=span(svc,'private fun finishService(', 'private fun stopIfIdle(')
idle=span(svc,'private fun stopIfIdle(', 'override fun onDestroy(')
destroy=span(svc,'override fun onDestroy()', 'private companion object')
assert 'PARTIAL_WAKE_LOCK' in acquire and 'setReferenceCounted(false)' in compact(acquire)
assert re.search(r'\bacquire\(\d+L\*60L\*1000L\)',compact(acquire))
assert 'slot.timeout' in start and 'slot.wakeLock' in start and 'slot.timeout' in release and 'slot.wakeLock' in release
assert 'running.remove(id)' in compact(finish) and 'release(slot)' in finish
assert finish.index('promote(replacement)')<finish.index('cancel(slot.notificationId)')
assert 'running.isNotEmpty()' in idle and 'ledger.activeCount()!=0' in compact(idle)
assert 'postDelayed(pendingIdleCheck,16_000L)' in compact(idle)
assert 'stopSelfResult' in idle and 'STOP_FOREGROUND_REMOVE' in idle+destroy
assert 'ledger.cancel(slot.jobId)' in destroy and 'release(slot)' in destroy
assert 'main.removeCallbacks(pendingIdleCheck)' in destroy
assert 'serviceDestroyed()' not in destroy
print('PASS: per-job timeout/wake lock and notification cleanup; remaining job promoted before old note removed, idle watchdog and startId; destroy cancels only own slots')
on_destroy=span(main,'override fun onDestroy()', 'override fun onNewIntent(')
on_pause=span(main,'override fun onPause()', 'override fun onDestroy()')
assert 'GenerationCoordinator.cancel' not in on_destroy+on_pause
assert 'persist(' not in on_destroy and 'if(!projectBusy)active?.let(::persist)' in compact(on_pause)
assert 'generationPoll' in on_pause+on_destroy
persist=span(main,'private fun persist(', 'private fun rememberHistory(')
assert 'GenerationCoordinator.saveIfCurrent(thread.id,revision)' in persist and 'GenerationCoordinator.revision(thread.id)' in persist
assert 'owners.containsKey(chatId)||revisionLocked(chatId)!=observedRevision' in compact(ledger)
assert 'synchronized(lock)' in ledger and 'val assistantId' in ledger
stop=span(main,'private fun stopGeneration()', 'private fun generationNotificationsEnabled()')
assert 'GenerationCoordinator.cancel(id,job.id)' in compact(stop) and 'persist(' not in stop
assert 'ledger.finish(' in ledger and 'backend.save(userChat)' in ledger
assert ledger.index('backend.save(userChat)') < ledger.index('backend.streamInfo(')
assert 'store.saveChatChecked(value)' in compact(start) and 'if(!sameHistory(prior,stored.messages))' in compact(start)
print('PASS: Activity does not own/cancel streams on pause/destroy; exact chat epoch, scoped stop, atomic durable history before API')
