package dev.lumen.chat

fun main() {
    check(projectWorkClock(360,341,null,true)==WorkClockProjection("6:00",WorkClockSignal.WAITING,"5:41"))
    check(projectWorkClock(361,342,17,true)==WorkClockProjection("6:01",WorkClockSignal.RECEIVED,"0:17"))
    check(projectWorkClock(362,3,18,false)==WorkClockProjection("6:02",WorkClockSignal.NOT_EXPECTED,null))
    check(projectWorkClock(3605,3601,null,true).quiet=="1:00:01")
    println("Work clock: continuous silent wait, last genuine signal and local work")
}
