package dev.lumen.chat

fun main(){
    val policy=MascotMotion
    val states=SparkMascotView.State.entries
    var eligibility=0
    for(a in listOf(false,true))for(v in listOf(false,true))for(r in listOf(false,true))for(s in listOf(false,true)){
        check(policy.eligible(a,v,r,s)==(a&&v&&!r&&s));eligibility++
    }
    var transitions=0
    for(previous in states)for(next in states)for(visible in listOf(false,true)){
        val actual=policy.transition(previous,next,visible)
        val expected=when{
            !visible||previous==next->null
            policy.active(previous)&&next==SparkMascotView.State.COMPLETED->MascotMotion.Clip.COMPLETE
            policy.active(previous)&&next==SparkMascotView.State.ERROR->MascotMotion.Clip.ERROR
            policy.active(next)&&!policy.active(previous)->MascotMotion.Clip.FOCUS_IN
            policy.active(previous)&&next==SparkMascotView.State.READY->MascotMotion.Clip.SETTLE
            else->null
        }
        check(actual==expected){"unexpected transition $previous to $next visible=$visible: $actual"}
        transitions++
    }
    check(!policy.active(SparkMascotView.State.IDLE)&&!policy.active(SparkMascotView.State.READY))
    check(policy.loop(SparkMascotView.State.PREPARING)==MascotMotion.Clip.PREPARE_LOOP)
    check(policy.loop(SparkMascotView.State.WORKING)==MascotMotion.Clip.WORK_LOOP)
    check(policy.terminal(SparkMascotView.State.READY)==null)
    check(policy.terminal(SparkMascotView.State.COMPLETED)==MascotMotion.Clip.COMPLETE)
    check(policy.terminal(SparkMascotView.State.ERROR)==MascotMotion.Clip.ERROR)
    check(policy.TERMINAL_LAYOUT_GRACE_MS==1200L)
    check(MascotMotion.Clip.entries.filter{it.repeats}.toSet()==setOf(MascotMotion.Clip.PREPARE_LOOP,MascotMotion.Clip.WORK_LOOP))
    check(MascotMotion.Clip.IDLE_BLINK.durationMs==620L)
    check((0..1000).all{policy.idleDelay(-23456,it) in 4000L..6500L})
    check(policy.idleDelay(123,1)!=policy.idleDelay(124,1))
    var frames=0
    for(clip in MascotMotion.Clip.entries)for(cycle in listOf(0,1,2)){
        check(policy.pose(clip,0f,cycle)==policy.STILL)
        check(policy.pose(clip,1f,cycle)==policy.STILL)
        for(i in 0..1000){
            val p=policy.pose(clip,i/1000f,cycle)
            check(p.scale in .98f..policy.MAX_SCALE+.000001f){"bad scale $clip $p"}
            check(p.liftDp in -1.31f..policy.LIFT_DP+.000001f&&p.leftBlink in 0f..1f&&p.rightBlink in 0f..1f&&p.eyeBiasY in -1f..1f&&kotlin.math.abs(p.tiltDegrees)<=policy.MAX_TILT_DEGREES+.000001f)
            check(kotlin.math.abs(p.shiftDp)<=policy.SHIFT_DP+.000001f&&kotlin.math.abs(p.squash)<=policy.MAX_SQUASH+.000001f){"bad whole-body pose $clip $p"}
            check(p.scale*(1f+kotlin.math.abs(p.squash))<=policy.BODY_RESERVE+.000001f){"body reserve too small for $clip $p"}
            if(clip==MascotMotion.Clip.IDLE_BLINK)check(p.scale in 1f..1.026f&&p.liftDp in 0f..1.71f&&kotlin.math.abs(p.shiftDp)<=.801f)
            frames++
        }
    }
    check(policy.pose(MascotMotion.Clip.IDLE_BLINK,.5f).leftBlink==1f)
    check(policy.pose(MascotMotion.Clip.IDLE_BLINK,.5f).liftDp>1f)
    check(policy.pose(MascotMotion.Clip.WORK_LOOP,.5f).let{it.liftDp>5.5f&&it.scale>1.05f})
    // The complete silhouette must visibly change in the active and one-shot clips,
    // with an opposite sway/stretch rather than just eye overlays.
    check(policy.pose(MascotMotion.Clip.WORK_LOOP,.25f).let{it.shiftDp>3f&&it.tiltDegrees>5f&&it.squash>.05f})
    check(policy.pose(MascotMotion.Clip.WORK_LOOP,.75f).let{it.shiftDp< -3f&&it.tiltDegrees< -5f&&it.squash< -.05f})
    check(policy.pose(MascotMotion.Clip.PREPARE_LOOP,.25f).let{it.shiftDp>2f&&it.squash>.025f})
    check(policy.pose(MascotMotion.Clip.SEND_ACK,.34f).let{it.shiftDp< -2f&&it.squash< -.025f})
    check(policy.pose(MascotMotion.Clip.COMPLETE,.34f).let{it.liftDp>6f&&it.shiftDp< -2f&&it.squash< -.05f})
    check(policy.pose(MascotMotion.Clip.ERROR,.5f).let{it.shiftDp>2f&&it.squash>.045f})
    check(policy.pose(MascotMotion.Clip.WORK_LOOP,.73f,1).leftBlink==1f)
    check(policy.pose(MascotMotion.Clip.WORK_LOOP,.73f,0).leftBlink<.15f)
    check(policy.pose(MascotMotion.Clip.COMPLETE,.34f).let{it.liftDp>2f&&it.tiltDegrees< -2f})
    check(policy.pose(MascotMotion.Clip.ERROR,.5f).liftDp<0f)
    check(policy.pose(MascotMotion.Clip.SETTLE,.5f).liftDp<0f)
    check(policy.pose(MascotMotion.Clip.WORK_LOOP,Float.NaN)==policy.STILL)
    // 2.6 identity v3 uses a taller silhouette and a 48dp actual header target.
    // Keep the 46dp regression as a legacy boundary, but replace v2's >26dp
    // width requirement with >=24dp at 46 and >=25dp at the actual 48dp.
    // Conservative rotation/squash envelope is still tested unchanged below.
    val legacyFit=policy.fitInk(46f,46f,46f*.075f,46f*.10f)
    check(legacyFit*(policy.INK_RIGHT-policy.INK_LEFT)>=24f)
    val headerFit=policy.fitInk(48f,48f,48f*.075f,48f*.10f)
    check(headerFit*(policy.INK_RIGHT-policy.INK_LEFT)>=25f)
    // Bounding rectangle of the actual silhouette remains inside the View
    // across each whole-body pose and at small/large densities. Reflect the
    // production Canvas transform order, integer bounds, shifts and rotation.
    for(density in listOf(1f,2.625f,3.5f))for(size in listOf(34f,46f,92f,112f,40f,48f)){
        val px=(size*density).toInt().toFloat()
        val liftCap=minOf(policy.LIFT_DP*density,px*.10f)
        val shiftCap=minOf(policy.SHIFT_DP*density,px*.075f)
        val fit=policy.fitInk(px,px,shiftCap,liftCap)
        val side=kotlin.math.round(policy.VIEWPORT*fit)
        val cx=px/2f
        val left=kotlin.math.round(cx-side*(policy.INK_LEFT+policy.INK_RIGHT)/2f/policy.VIEWPORT)
        val top=kotlin.math.round(cx-side*(policy.INK_TOP+policy.INK_BOTTOM)/2f/policy.VIEWPORT)
        for(clip in MascotMotion.Clip.entries)for(i in 0..100){
            val p=policy.pose(clip,i/100f)
            val rad=p.tiltDegrees*Math.PI/180.0
            val sx=p.scale*(1f+p.squash)
            val sy=p.scale*(1f-p.squash)
            for(x in listOf(policy.INK_LEFT,policy.INK_RIGHT))for(y in listOf(policy.INK_TOP,policy.INK_BOTTOM)){
                val dx=left+x*side/policy.VIEWPORT-cx
                val dy=top+y*side/policy.VIEWPORT-cx
                val screenX=cx+(dx*kotlin.math.cos(rad)-dy*kotlin.math.sin(rad))*sx+
                    (p.shiftDp*density).coerceIn(-shiftCap,shiftCap)
                val screenY=cx+(dx*kotlin.math.sin(rad)+dy*kotlin.math.cos(rad))*sy-
                    (p.liftDp*density).coerceIn(-liftCap,liftCap)
                check(screenX in 0.0..px.toDouble()&&screenY in 0.0..px.toDouble()) {
                    "clip $clip at $size dp / $density pose $p corner($screenX,$screenY)"
                }
            }
        }
    }
    // Activity dots are distinguishable during the work loop but remain
    // quietly static with reduced motion; amplitude is deliberately bounded.
    check(policy.activityDotAlpha(0,.5f,true)>policy.activityDotAlpha(1,.5f,true))
    check((0..2).map{policy.activityDotAlpha(it,.64f,false)}.distinct()==listOf(116))
    check(policy.pose(MascotMotion.Clip.PREPARE_LOOP,.75f).shiftDp>0f)
    check(policy.pose(MascotMotion.Clip.WORK_LOOP,.75f).shiftDp<0f)
    // Preparing crouches/leans, working lifts/sways, success hops once and
    // error dips/shakes. Each is legible even with no eye overlays.
    check(policy.pose(MascotMotion.Clip.PREPARE_LOOP,.5f).let{it.liftDp<-.9f&&it.scale<1f&&it.tiltDegrees>5f})
    check(policy.pose(MascotMotion.Clip.WORK_LOOP,.5f).let{it.liftDp>6f&&it.scale>1f})
    check(policy.pose(MascotMotion.Clip.COMPLETE,.34f).liftDp>7f)
    check(policy.pose(MascotMotion.Clip.ERROR,.5f).liftDp< -1f)
    check(policy.pose(MascotMotion.Clip.ERROR,.38f).tiltDegrees<policy.pose(MascotMotion.Clip.ERROR,.62f).tiltDegrees)
    // Test the production drag/velocity curves (tap, slow pull and fast fling),
    // an exact zero settle, and bounded offsets even for invalid or extreme values.
    val small=policy.bounds(48f,48f,1f,true)
    val spacious=policy.bounds(112f,112f,1f,true)
    val nonInteractive=policy.bounds(112f,112f,1f,false)
    check(spacious.horizontal>2f*small.horizontal&&spacious.horizontal>nonInteractive.horizontal)
    val positive=policy.dragOffset(1e6f,1e6f,spacious)
    val negative=policy.dragOffset(-1e6f,-1e6f,spacious)
    val zero=MascotMotion.DragOffset()
    check(positive==MascotMotion.DragOffset(1f,1f)&&negative==MascotMotion.DragOffset(-1f,-1f))
    check(policy.dragOffset(Float.NaN,Float.POSITIVE_INFINITY,spacious)==zero)
    check(policy.dragOffset(10f,-10f,policy.bounds(0f,0f,1f,true))==zero)
    check(policy.dragVelocity(1e6f,-1e6f,spacious)==MascotMotion.DragOffset(1f,-1f))
    check(policy.dragVelocity(0f,0f,spacious)==zero)
    val tapVelocity=MascotMotion.DragOffset(0f,-1f)
    check(policy.settle(zero,tapVelocity,.16f).y<-.3f)
    check(policy.settle(zero,tapVelocity,.52f).y>0f)
    check(policy.settle(positive,zero,.36f).x<0f)
    check(policy.settle(positive,zero,0f)==positive)
    check(policy.settle(positive,positive,1f)==zero)
    check(policy.settle(positive,positive,Float.NaN)==zero)
    var touchFrames=0
    for(density in listOf(1f,2.625f,3.5f))for(size in listOf(48f,92f,112f)){
        val px=(size*density).toInt().toFloat()
        val bounds=policy.bounds(px,px,density,true)
        val fit=policy.fitInk(px,px,bounds.horizontal,bounds.vertical)
        val side=kotlin.math.round(policy.VIEWPORT*fit);val cx=px/2f
        val left=kotlin.math.round(cx-side*(policy.INK_LEFT+policy.INK_RIGHT)/2f/policy.VIEWPORT)
        val top=kotlin.math.round(cx-side*(policy.INK_TOP+policy.INK_BOTTOM)/2f/policy.VIEWPORT)
        // Rest/operation poses use the same larger hero bounds, including the
        // operational clip's old max-lift/shift clamp. Verify both render paths.
        for(clip in MascotMotion.Clip.entries)for(i in 0..100){
            val p=policy.pose(clip,i/100f)
            val rad=p.tiltDegrees*Math.PI/180.0
            val sx=p.scale*(1f+p.squash);val sy=p.scale*(1f-p.squash)
            for(inkX in listOf(policy.INK_LEFT,policy.INK_RIGHT))for(inkY in listOf(policy.INK_TOP,policy.INK_BOTTOM)){
                val dx=left+inkX*side/policy.VIEWPORT-cx;val dy=top+inkY*side/policy.VIEWPORT-cx
                val screenX=cx+(dx*kotlin.math.cos(rad)-dy*kotlin.math.sin(rad))*sx+
                    (p.shiftDp*density).coerceIn(-bounds.horizontal,bounds.horizontal)
                val screenY=cx+(dx*kotlin.math.sin(rad)+dy*kotlin.math.cos(rad))*sy-
                    (p.liftDp*density).coerceIn(-bounds.vertical,bounds.vertical)
                check(screenX in 0.0..px.toDouble()&&screenY in 0.0..px.toDouble()){"operation body out of hero bounds"}
            }
        }
        for(x in listOf(-1f,0f,1f))for(y in listOf(-1f,0f,1f))
            for(vx in listOf(-1f,0f,1f))for(vy in listOf(-1f,0f,1f))for(i in 0..100){
                val offset=policy.settle(MascotMotion.DragOffset(x,y),MascotMotion.DragOffset(vx,vy),i/100f)
                check(offset.x in -1f..1f&&offset.y in -1f..1f)
                val p=policy.dragPose(offset);val rad=p.tiltDegrees*Math.PI/180.0
                val sx=p.scale*(1f+p.squash);val sy=p.scale*(1f-p.squash)
                for(inkX in listOf(policy.INK_LEFT,policy.INK_RIGHT))for(inkY in listOf(policy.INK_TOP,policy.INK_BOTTOM)){
                    val dx=left+inkX*side/policy.VIEWPORT-cx;val dy=top+inkY*side/policy.VIEWPORT-cx
                    val screenX=cx+(dx*kotlin.math.cos(rad)-dy*kotlin.math.sin(rad))*sx+offset.x*bounds.horizontal
                    val screenY=cx+(dx*kotlin.math.sin(rad)+dy*kotlin.math.cos(rad))*sy+offset.y*bounds.vertical
                    check(screenX in 0.0..px.toDouble()&&screenY in 0.0..px.toDouble()){
                        "touch body out of bounds at $size dp/$density, offset=$offset"}
                }
                touchFrames++
            }
    }
    for(state in states)for(clip in listOf<MascotMotion.Clip?>(null)+MascotMotion.Clip.entries){
        val terminal=clip in setOf(MascotMotion.Clip.COMPLETE,MascotMotion.Clip.ERROR,MascotMotion.Clip.SETTLE)
        check(policy.touchEligible(true,true,state,clip)==(!policy.active(state)&&!terminal))
        check(!policy.touchEligible(false,true,state,clip))
        check(!policy.touchEligible(true,false,state,clip))
    }
    println("PASS bounded drag, velocity, tap-fling, exact settle, $touchFrames viewport frames and verified-operation/reduced-motion priority")
    val action=SparkMascotView.UserAction.entries
    var reactions=0
    for(kind in action)for(state in states)for(clip in listOf<MascotMotion.Clip?>(null)+MascotMotion.Clip.entries)
        for(ready in listOf(false,true))for(verified in listOf(false,true)){
            val actual=policy.reaction(kind,state,clip,ready,verified)
            val terminal=clip in setOf(MascotMotion.Clip.COMPLETE,MascotMotion.Clip.ERROR,MascotMotion.Clip.SETTLE)
            val expected=when{
                terminal -> null
                kind==SparkMascotView.UserAction.MESSAGE_ACCEPTED ->
                    if(policy.active(state)&&verified)MascotMotion.Clip.SEND_ACK else null
                !policy.active(state)&&ready&&clip!=MascotMotion.Clip.INPUT_GLANCE -> MascotMotion.Clip.INPUT_GLANCE
                else -> null
            }
            check(actual==expected){"unexpected user event $kind / $state / $clip / $ready / $verified: $actual"}
            reactions++
        }
    check(MascotMotion.Clip.INPUT_GLANCE.durationMs in 200L..450L&&!MascotMotion.Clip.INPUT_GLANCE.repeats)
    check(MascotMotion.Clip.SEND_ACK.durationMs in 200L..450L&&!MascotMotion.Clip.SEND_ACK.repeats)
    check(policy.pose(MascotMotion.Clip.INPUT_GLANCE,.5f).let{it.eyeBiasY>.7f&&it.liftDp<0f})
    check(policy.pose(MascotMotion.Clip.SEND_ACK,.34f).let{it.eyeBiasY<-.4f&&it.liftDp>1f})
    check(policy.ACK_LAYOUT_GRACE_MS==600L)
    val gate=MascotReactionGate()
    check(gate.attentionReady(0L))
    check(gate.claimAttention(0L))
    for(t in 1L until policy.ATTENTION_COOLDOWN_MS)check(!gate.claimAttention(t))
    check(gate.claimAttention(policy.ATTENTION_COOLDOWN_MS))
    check(!gate.claimAttention(policy.ATTENTION_COOLDOWN_MS))
    check(!gate.claimAcknowledgement(null))
    check(gate.newAcknowledgement(42L)&&gate.claimAcknowledgement(42L))
    check(!gate.newAcknowledgement(42L)&&!gate.claimAcknowledgement(42L))
    check(gate.claimAcknowledgement(43L)&&!gate.claimAcknowledgement(42L))
    // Eligibility query does not consume any event until a visually accepted reaction.
    check(gate.newAcknowledgement(44L)&&gate.newAcknowledgement(44L)&&gate.claimAcknowledgement(44L))
    println("PASS $reactions action/state/clip/cooldown/verified combinations, actual event gate cooldown and duplicate-id checks; glance and ACK are bounded one-shots")
    println("PASS $eligibility lifecycle eligibility combinations; $transitions visible/hidden state transitions, $frames bounded whole-body poses, active sway/stretch, rare one-shot idle blink and finite verified terminal events")
}
