package dev.lumen.chat

fun main(){
    val chatId="b6d048d7-ebc7-41aa-b0e6-55f72a94c37f"
    val workId="f516b799-0f65-48a6-a637-338c33c21271"
    val chat=checkNotNull(SparkLaunchRoute.parse(null,chatId,null))
    val work=checkNotNull(SparkLaunchRoute.parse("work",null,workId))
    val agent=checkNotNull(SparkLaunchRoute.parse("agent",null,null))
    val startup=SparkStartupRoutes()
    check(startup.arrive(chat)==null&&startup.pending==chat)
    check(startup.arrive(work)==null&&startup.pending==work)
    check(startup.arrive(null)==null&&startup.pending==work)
    // The Activity writes pending fields separately alongside existing state.
    val saved=startup.pending!!
    val rotated=SparkStartupRoutes()
    check(rotated.arrive(SparkLaunchRoute.parse(saved.mode?.id,saved.chatId,saved.taskId))==null)
    check(rotated.finish()==work&&rotated.finish()==null)
    check(rotated.arrive(agent)==agent&&rotated.pending==null)
    check(SparkLaunchRoute.parse("unknown","bad","bad")==null)
    check(SparkLaunchRoute.parse("work",null,"bad")?.taskId==null)
    check(SparkLaunchRoute.parse("agent",null,workId)?.taskId==null)
    check(startup.arrive(chat)==null&&startup.finish()==chat)
    println("PASS latest validated notification route survives async startup/recreation, is consumed once, and warm routes dispatch immediately")
}
