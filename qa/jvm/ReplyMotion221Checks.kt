package dev.lumen.chat

fun main(){
    val gate=ReplyMotionGate()
    check(!gate.firstBody(7,"chat",true,true))
    gate.begin(7,"chat")
    check(!gate.firstBody(8,"chat",true,true));check(!gate.firstBody(7,"other",true,true))
    check(!gate.firstBody(7,"chat",false,true))
    check(gate.firstBody(7,"chat",true,true))
    repeat(25){check(!gate.firstBody(7,"chat",true,true))}
    check(gate.finish(7,"chat",true,true)==ReplyMotionGate.Terminal.ACTIONS)
    check(gate.finish(7,"chat",true,true)==ReplyMotionGate.Terminal.NONE)
    gate.begin(9,"chat")
    check(gate.finish(9,"chat",true,true)==ReplyMotionGate.Terminal.FIRST_AND_ACTIONS)
    gate.begin(10,"chat")
    check(!gate.firstBody(10,"chat",true,false))
    check(!gate.firstBody(10,"chat",true,true)) // no delayed replay after reduced motion or scroll away
    check(gate.finish(10,"chat",true,false)==ReplyMotionGate.Terminal.NONE)
    gate.begin(11,"chat")
    check(gate.finish(11,"chat",false,true)==ReplyMotionGate.Terminal.NONE)
    gate.begin(12,"chat");gate.clear()
    check(gate.finish(12,"chat",true,true)==ReplyMotionGate.Terminal.NONE)
    println("PASS one-shot reply motion: fresh accepted job only; exact ownership; stream/instant terminal; suppressed/offscreen and failed not replayed")
}
