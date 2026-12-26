package dev.lumen.chat

fun main(){
    val a="e28de55c-607a-4388-8af1-f52659406341"
    val b="b6d048d7-ebc7-41aa-b0e6-55f72a94c37f"
    val route=WorkHostPolicy.initialRoute(a,null,null,null,null,false,false)
    check(route.page=="detail")
    check(WorkHostPolicy.initialLoad(route.page,route.selected,a,false)==WorkHostPolicy.InitialLoad.RETRY_TARGET)
    check(WorkHostPolicy.initialLoad(route.page,route.selected,a,true)==WorkHostPolicy.InitialLoad.RENDER)
    check(WorkHostPolicy.initialLoad(route.page,route.selected,null,false)==WorkHostPolicy.InitialLoad.SHOW_LIST)
    check(WorkHostPolicy.initialLoad(route.page,route.selected,b,false)==WorkHostPolicy.InitialLoad.SHOW_LIST)
    val lookup=WorkTargetLookup()
    val first=lookup.begin(a)
    val initialRevision=lookup.revision
    check(lookup.begin(a)===first&&lookup.revision==initialRevision)
    val second=lookup.begin(b)
    check(lookup.revision>initialRevision&&!lookup.finish(first)&&lookup.pending===second)
    check(lookup.finish(second)&&lookup.pending==null&&!lookup.finish(second))
    val third=lookup.begin(a);lookup.cancel()
    check(!lookup.finish(third)&&lookup.pending==null)
    println("PASS explicit cold target retries only its ID once; same target coalesces, older notifications and canceled routes cannot consume a newer lookup")
}
