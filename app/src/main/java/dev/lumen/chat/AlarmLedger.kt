package dev.lumen.chat

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** All scheduling is for the phone's wall-clock calendar, not UTC weekdays.
 * A DST gap follows java.time's forward adjustment; overlap chooses the first occurrence. */
internal object AlarmTiming {
    private fun at(request:AgentAlarmIntent.Request,date:LocalDate,zone:ZoneId):Instant =
        LocalDateTime.of(date,LocalTime.of(request.hour,request.minute)).atZone(zone).toInstant()
    private fun calendarDay(date:LocalDate)=date.dayOfWeek.value%7+1
    fun next(request:AgentAlarmIntent.Request,now:Instant,zone:ZoneId,onceDate:LocalDate?=null,skipDate:LocalDate?=null):Instant? {
        val today=now.atZone(zone).toLocalDate()
        if(request.days.isEmpty()){
            val fixed=onceDate?:request.dateOffset?.let{today.plusDays(it.toLong())}
            if(fixed!=null)return at(request,fixed,zone).takeIf{it>now}
            return (0L..1L).asSequence().map{at(request,today.plusDays(it),zone)}.firstOrNull{it>now}
        }
        // Moving the clock backwards must not re-arm a consumed local date.
        val first=if(skipDate!=null&&skipDate>=today)skipDate.plusDays(1) else today
        return (0L..7L).asSequence().map{first.plusDays(it)}.filter{calendarDay(it) in request.days}
            .map{at(request,it,zone)}.firstOrNull{it>now}
    }
    fun display(at:Long,zone:ZoneId)=DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm",Locale.ROOT)
        .format(Instant.ofEpochMilli(at).atZone(zone))
    /** A clock/zone change must not leave the old civil occurrence eligible. */
    fun matches(record:SparkAlarmRecord,zone:ZoneId):Boolean{
        val date=record.onceDate?:Instant.ofEpochMilli(record.triggerAt).atZone(zone).toLocalDate()
        return (record.onceDate!=null||calendarDay(date) in record.request.days)&&
            at(record.request,date,zone).toEpochMilli()==record.triggerAt
    }
    /** Ledger evidence only; callers still verify current OS access. */
    fun confirmsFuture(record:SparkAlarmRecord,now:Instant,zone:ZoneId):Boolean=
        record.phase==AlarmPhase.ARMED&&record.triggerAt>now.toEpochMilli()&&matches(record,zone)
}

internal enum class AlarmPhase { ARMING, ARMED, WAITING_PERMISSION, DISABLED, FIRED, MISSED, FAILED }
internal data class SparkAlarmRecord(
    val id:String, val request:AgentAlarmIntent.Request, val onceDate:LocalDate?, val triggerAt:Long,
    val phase:AlarmPhase, val createdAt:Long, val lastRingAt:Long?=null, val lastOccurrenceDate:LocalDate?=null
) {
    /** A durably consumed occurrence proves this recurring schedule was
     * already registered. Keep that user intent through an interrupted
     * next-occurrence registration, without rearming first-time ARMING. */
    private val hasConsumedRecurrence:Boolean get()=request.days.isNotEmpty()&&lastOccurrenceDate!=null
    val enabled:Boolean get()=when(phase){
        AlarmPhase.ARMING,AlarmPhase.ARMED,AlarmPhase.WAITING_PERMISSION->true
        AlarmPhase.FIRED,AlarmPhase.MISSED,AlarmPhase.FAILED->hasConsumedRecurrence
        AlarmPhase.DISABLED->false
    }
    val restorable:Boolean get()=enabled&&(phase!=AlarmPhase.ARMING||hasConsumedRecurrence)
    fun sameSlot(value:AgentAlarmIntent.Request,date:LocalDate?)=
        request.hour==value.hour&&request.minute==value.minute&&request.days.toSet()==value.days.toSet()&&onceDate==date
    fun summary():String = request.summary()
    fun summary(english:Boolean):String=request.summary(english)
}
internal data class AlarmRingClaim(val id:String,val at:Long)
internal data class AlarmLedgerResult(val text:String,val success:Boolean,val registeredRecord:SparkAlarmRecord?=null,val registrationZone:ZoneId?=null)

/** Minimal local metadata, no chat text, endpoint, credential, or attachment.
 * Fail closed on malformed storage. No partial parse followed by destructive save. */
internal object AlarmRecordCodec {
    const val MAX_RECORDS=32
    private val idPattern=Regex("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")
    fun validId(id:String)=idPattern.matches(id)
    fun encode(records:List<SparkAlarmRecord>):String {
        validate(records)
        return JSONArray(records.map{r->JSONObject()
            .put("id",r.id).put("hour",r.request.hour).put("minute",r.request.minute)
            .put("days",JSONArray(r.request.days)).put("date",r.onceDate?.toString()?:JSONObject.NULL)
            .put("at",r.triggerAt).put("phase",r.phase.name).put("created",r.createdAt)
            .put("ring",r.lastRingAt?:JSONObject.NULL).put("lastDate",r.lastOccurrenceDate?.toString()?:JSONObject.NULL)}).toString()
    }
    fun decode(raw:String):List<SparkAlarmRecord>{
        require(raw.length<=64_000)
        val arr=JSONArray(raw);require(arr.length()<=MAX_RECORDS)
        fun integer(value:Any?):Long=when(value){is Int->value.toLong();is Long->value;else->error("invalid alarm number")}
        fun str(value:Any?)=value as? String?:error("invalid alarm text")
        return List(arr.length()){i->
            val o=arr.getJSONObject(i);val days=o.getJSONArray("days");require(days.length()<=7)
            require(o.keys().asSequence().toSet()==setOf("id","hour","minute","days","date","at","phase","created","ring","lastDate"))
            val h=integer(o.get("hour"));val m=integer(o.get("minute"));require(h in 0..23&&m in 0..59)
            SparkAlarmRecord(str(o.get("id")),AgentAlarmIntent.Request(h.toInt(),m.toInt(),
                List(days.length()){integer(days.get(it)).also{n->require(n in 1..7)}.toInt()}),
                if(o.isNull("date"))null else LocalDate.parse(str(o.get("date"))),
                integer(o.get("at")),AlarmPhase.valueOf(str(o.get("phase"))),integer(o.get("created")),
                if(o.isNull("ring"))null else integer(o.get("ring")),
                if(o.isNull("lastDate"))null else LocalDate.parse(str(o.get("lastDate"))))
        }.also(::validate)
    }
    private fun validate(records:List<SparkAlarmRecord>){
        require(records.size<=MAX_RECORDS&&records.map{it.id}.distinct().size==records.size)
        require(records.all{r->validId(r.id)&&r.request.dateOffset==null&&
            (r.request.days.isEmpty()==(r.onceDate!=null))&&r.triggerAt>0&&r.createdAt>0&&
            (r.lastRingAt==null||r.lastRingAt>0)})
    }
}
internal interface ExactAlarmBackend {
    fun allowed():Boolean
    /** Throws if platform refused scheduling; returns only after registration. */
    fun arm(record:SparkAlarmRecord)
    fun cancel(record:SparkAlarmRecord)
    /** Register only a silent reconciliation after the existing delivery
     * window closes. Never create or re-send an audible occurrence. */
    fun deferExpired(record:SparkAlarmRecord,after:Long):Boolean=false
}

/** The owner serializes all access. A record is not ARMED unless persistence,
 * OS registration, and post-registration commit have all succeeded. An ARMING
 * record after process death is never replayed or allowed to ring. */
internal class AlarmLedger(
    initial:List<SparkAlarmRecord>, private val save:(List<SparkAlarmRecord>)->Unit,
    private val backend:ExactAlarmBackend, private val now:()->Instant, private val zone:()->ZoneId
) {
    var records:List<SparkAlarmRecord> = initial;private set
    private fun write(next:List<SparkAlarmRecord>){save(next);records=next}
    /**
     * An initial ARMING row is not a registration receipt. After a lost
     * final commit or process death it must not ring, count as an active
     * alarm, or permanently block the user from starting new alarms.
     * Keep its ID in the ordinary history (the separate turn journal
     * also fences it), and cancel any orphan OS trigger after saving.
     * A recurring alarm with a consumed occurrence was already authorized
     * and stays eligible for the existing future-only restore path.
     */
    private fun retireUnconfirmedRegistrations(){
        val abandoned=records.filter{it.phase==AlarmPhase.ARMING&&!it.restorable}
        if(abandoned.isEmpty())return
        val ids=abandoned.mapTo(hashSetOf()){it.id}
        write(records.map{if(it.id in ids)it.copy(phase=AlarmPhase.FAILED,lastRingAt=null) else it})
        abandoned.forEach{runCatching{backend.cancel(it)}}
    }
    private fun replace(record:SparkAlarmRecord){
        val newest=records.filterNot{it.id==record.id}+record
        val excess=(newest.size-AlarmRecordCodec.MAX_RECORDS).coerceAtLeast(0)
        val discard=newest.filter{it.id!=record.id&&!it.enabled&&it.lastRingAt==null}.sortedBy{it.createdAt}.take(excess).map{it.id}.toSet()
        require(discard.size==excess)
        write(newest.filterNot{it.id in discard})
    }
    private fun arm(candidate:SparkAlarmRecord,restore:Boolean=false):Boolean{
        val old=records.firstOrNull{it.id==candidate.id}
        val pending=candidate.copy(phase=AlarmPhase.ARMING)
        replace(pending) // invalidate old delivery before touching OS
        if(old!=null)runCatching{backend.cancel(old)}
        if(!backend.allowed()){
            replace(pending.copy(phase=if(restore)AlarmPhase.WAITING_PERMISSION else AlarmPhase.FAILED))
            return false
        }
        return try{
            backend.arm(pending)
            try{replace(pending.copy(phase=AlarmPhase.ARMED));true}
            catch(_:Exception){runCatching{backend.cancel(pending)};false}
        }catch(_:Exception){
            runCatching{backend.cancel(pending)}
            runCatching{replace(pending.copy(phase=AlarmPhase.FAILED))}
            false
        }
    }

    private fun armedText(record:SparkAlarmRecord,existing:Boolean):String=
        (if(existing)"Такой будильник Spark уже установлен" else "Будильник Spark установлен")+
            ": "+record.summary()+".\nСледующий звонок: "+AlarmTiming.display(record.triggerAt,zone())+"."
    fun create(request:AgentAlarmIntent.Request,id:String):AlarmLedgerResult {
        require(AlarmRecordCodec.validId(id))
        retireUnconfirmedRegistrations()
        expireRingClaims()
        val at=now();val z=zone()
        val previous=records.firstOrNull{it.id==id}
        if(previous!=null){
            // A pre-journal record still provides an exact legacy request ID.
            // Never acknowledge an ID attached to a different requested slot.
            if(previous.request.hour!=request.hour||previous.request.minute!=request.minute||previous.request.days.toSet()!=request.days.toSet())
                return AlarmLedgerResult("Этот запрос уже связан с другим будильником. Отправь новую команду.",false)
            return if(AlarmTiming.confirmsFuture(previous,at,z)&&backend.allowed())
                AlarmLedgerResult(armedText(previous,true),true,previous,z)
            else AlarmLedgerResult("Этот запрос уже обработан. Проверь будильники Spark и при необходимости отправь новую команду.",false)
        }
        if(!backend.allowed())return AlarmLedgerResult("Будильник не установлен: нет разрешения Android на точные будильники.",false)
        val next=AlarmTiming.next(request,at,z)?:return AlarmLedgerResult("Это время уже прошло. Укажи будущее время.",false)
        val fixed=if(request.days.isEmpty())next.atZone(z).toLocalDate() else null
        val normalized=request.copy(dateOffset=null,days=request.days.sorted())
        val same=records.firstOrNull{it.enabled&&it.sameSlot(normalized,fixed)}
        if(same!=null){
            // Explicit retransmission of an identical request replaces the
            // same OS alarm, not a second recurrence. No stale pending grant
            // may later arm a competing record for this identical slot.
            // A time-zone broadcast may still be queued. Do not claim the
            // old instant is valid for this civil-time slot.
            if(AlarmTiming.confirmsFuture(same,at,z))
                return AlarmLedgerResult(armedText(same,true),true,same,z)
            val refreshed=AlarmTiming.next(normalized,at,z,fixed,same.lastOccurrenceDate)
                ?:return AlarmLedgerResult("Это время уже прошло. Укажи будущее время.",false)
            return if(arm(same.copy(triggerAt=refreshed.toEpochMilli())))AlarmLedgerResult(armedText(same.copy(triggerAt=refreshed.toEpochMilli()),true),true,records.single{it.id==same.id&&it.phase==AlarmPhase.ARMED},z)
                else AlarmLedgerResult("Будильник не удалось точно назначить.",false)
        }
        if(records.count{it.enabled||it.lastRingAt!=null}>=16)return AlarmLedgerResult("Слишком много будильников Spark (максимум 16). Отмени ненужный.",false)
        val record=SparkAlarmRecord(id,normalized,fixed,next.toEpochMilli(),AlarmPhase.ARMING,at.toEpochMilli())
        return if(arm(record))AlarmLedgerResult(armedText(record,false),true,records.single{it.id==record.id&&it.phase==AlarmPhase.ARMED},z)
        else AlarmLedgerResult("Будильник не удалось точно назначить. Проверь разрешения Android и попробуй снова.",false)
    }

    /** The receiver may claim only the exact pending occurrence, once. Never ring
     * an old/cancelled intent or ring overdue on boot/large delivery delays. */
    fun claim(id:String,expectedAt:Long,allowSound:Boolean):AlarmRingClaim? {
        val record=records.firstOrNull{it.id==id&&it.phase==AlarmPhase.ARMED&&it.triggerAt==expectedAt}?:return null
        val at=now();val z=zone()
        if(!AlarmTiming.matches(record,z))return null
        if(at.toEpochMilli()<expectedAt)return null
        val allowed=allowSound&&at.toEpochMilli()-expectedAt<=MAX_LATE_MS
        val occurrence=Instant.ofEpochMilli(expectedAt).atZone(z).toLocalDate()
        val nextRecord=record.copy(phase=if(allowed)AlarmPhase.FIRED else AlarmPhase.MISSED,
            lastRingAt=if(allowed)expectedAt else null,lastOccurrenceDate=occurrence)
        replace(nextRecord) // consumes the occurrence before starting audio or rescheduling
        runCatching{backend.cancel(record)} // includes any silent expiry watchdog
        if(record.request.days.isNotEmpty()){
            AlarmTiming.next(record.request,at,z,skipDate=occurrence)?.let{next->
                // A failed future registration does not revoke the actual current ring.
                runCatching{arm(nextRecord.copy(triggerAt=next.toEpochMilli()),restore=true)}
            }
        }
        return if(allowed)AlarmRingClaim(id,expectedAt) else null
    }

    fun ringClaimValid(claim:AlarmRingClaim):Boolean=
        records.any{it.id==claim.id&&it.lastRingAt==claim.at&&it.phase!=AlarmPhase.DISABLED}&&
            now().toEpochMilli()-claim.at in 0..MAX_LATE_MS

    /** Only previously authorized future occurrences. A consumed recurring
     * occurrence is never rung on restore, even if rearming was interrupted.
     * An initial ARMING record or overdue single alarm is not replayed. */
    fun reschedule(clearRings:Boolean=false,preserveQueuedDelivery:Boolean=false){
        retireUnconfirmedRegistrations()
        if(clearRings&&records.any{it.lastRingAt!=null})write(records.map{it.copy(lastRingAt=null)})
        for(record in records.filter{it.restorable}){
            val at=now();val z=zone()
            // Opening the app may reach this lock before the OS-delivered
            // occurrence does. Do not overwrite that exact, eligible token.
            // The watchdog cannot ring; if no delivery arrives (e.g. stopped
            // app), it advances the ledger to the next future occurrence.
            if(preserveQueuedDelivery&&record.phase==AlarmPhase.ARMED&&backend.allowed()&&
                at.toEpochMilli()-record.triggerAt in 0..MAX_LATE_MS&&AlarmTiming.matches(record,z)&&
                runCatching{backend.deferExpired(record,record.triggerAt+MAX_LATE_MS+1)}.getOrDefault(false))continue
            reconcileFuture(record,at,z)
        }
    }
    /** Exact silent expiry token. It cannot consume a newer repetition or a
     * cancelled occurrence, and cannot produce an AlarmRingClaim. */
    fun expireUndelivered(id:String,expectedAt:Long){
        val record=records.firstOrNull{it.id==id&&it.phase==AlarmPhase.ARMED&&it.triggerAt==expectedAt}?:return
        val at=now()
        if(at.toEpochMilli()-expectedAt<=MAX_LATE_MS){
            // A clock rollback can deliver a previously scheduled watchdog
            // early. Move only that silent watchdog; never touch the ring.
            runCatching{backend.deferExpired(record,expectedAt+MAX_LATE_MS+1)}
            return
        }
        val z=zone()
        // Consume a missed civil date just as a late delivery would, so a
        // subsequent wall-clock rollback cannot reinstate it.
        if(AlarmTiming.matches(record,z))claim(id,expectedAt,allowSound=false)
        else reconcileFuture(record,at,z)
    }
    private fun reconcileFuture(record:SparkAlarmRecord,at:Instant,z:ZoneId){
        val missedDate=if(record.phase==AlarmPhase.ARMED&&record.triggerAt<=at.toEpochMilli()&&AlarmTiming.matches(record,z))
            Instant.ofEpochMilli(record.triggerAt).atZone(z).toLocalDate() else null
        val skipped=listOfNotNull(record.lastOccurrenceDate,missedDate).maxOrNull()
        val reconciled=record.copy(lastOccurrenceDate=skipped)
        val next=AlarmTiming.next(record.request,at,z,record.onceDate,skipped)
        if(next==null){
            replace(reconciled.copy(phase=AlarmPhase.MISSED,lastRingAt=null))
            runCatching{backend.cancel(record)}
        }else runCatching{arm(reconciled.copy(triggerAt=next.toEpochMilli()),restore=true)}
    }
    fun disable(ids:Set<String>):Int{
        val targeted=records.filter{it.id in ids&&(it.enabled||it.lastRingAt!=null)}
        if(targeted.isEmpty())return 0
        write(records.map{r->if(targeted.any{it.id==r.id})r.copy(phase=AlarmPhase.DISABLED,lastRingAt=null) else r})
        targeted.forEach{runCatching{backend.cancel(it)}}
        return targeted.size
    }
    enum class ReceiptCancellation { CANCELLED, ALREADY_DISABLED, ELAPSED, UNAVAILABLE, UNCONFIRMED }
    /** Match the exact durable alarm identity and schedule. New receipts are
     * authorized via their journal fingerprint (including alias registrations);
     * pre-journal records must reproduce their original registered occurrence.
     * A recurrence may have advanced since registration, but cannot select a
     * different record at the same time or a later replacement. */
    fun cancelReceipt(receipt:SparkAlarmReceipt,journalVerified:Boolean):ReceiptCancellation {
        val record=records.firstOrNull{r->r.id==receipt.id&&r.request.hour==receipt.hour&&
            r.request.minute==receipt.minute&&r.request.days.toSet()==receipt.days.toSet()}?:return ReceiptCancellation.UNAVAILABLE
        if(!journalVerified){
            val original=runCatching{AlarmTiming.next(record.request,Instant.ofEpochMilli(record.createdAt),ZoneId.of(receipt.zoneId),record.onceDate)}.getOrNull()
            if(original?.toEpochMilli()!=receipt.triggerAt)return ReceiptCancellation.UNAVAILABLE
        }
        if(record.enabled||record.lastRingAt!=null)
            return if(disable(setOf(record.id))==1)ReceiptCancellation.CANCELLED else ReceiptCancellation.UNCONFIRMED
        return when(record.phase){
            AlarmPhase.DISABLED->ReceiptCancellation.ALREADY_DISABLED
            AlarmPhase.FIRED,AlarmPhase.MISSED->ReceiptCancellation.ELAPSED
            else->ReceiptCancellation.UNCONFIRMED
        }
    }
    fun clearRings(claims:Set<AlarmRingClaim>?=null):Int {
        val targeted=records.filter{r->r.lastRingAt?.let{at->claims==null||AlarmRingClaim(r.id,at) in claims}==true}
        if(targeted.isNotEmpty())write(records.map{r->if(targeted.any{it.id==r.id})r.copy(lastRingAt=null)else r})
        return targeted.size
    }
    fun expireRingClaims(){
        val current=now().toEpochMilli()
        val stale=records.mapNotNull{r->r.lastRingAt?.takeIf{current-it !in 0..MAX_LATE_MS}?.let{AlarmRingClaim(r.id,it)}}.toSet()
        if(stale.isNotEmpty())clearRings(stale)
    }
    companion object{const val MAX_LATE_MS=120_000L}
}
