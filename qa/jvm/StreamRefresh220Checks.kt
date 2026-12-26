package dev.lumen.chat

fun main(){
    with(StreamRefreshPolicy){
        // First output, changed prefix/citations, provider rewrite and short replies
        // immediately paint; repeated status-only polls don't reconstruct body.
        check(shouldProject(true,false,0,60_000,0))
        check(shouldProject(true,false,20_000,100,0))
        check(shouldProject(true,true,20_000,20_030,0))
        check(shouldProject(false,true,20_000,20_000,0))
        check(!shouldProject(false,false,20_000,20_000,1000))
        check(shouldProject(true,false,32,42,0))
        check(!shouldProject(true,false,12_000,12_080,85))
        check(shouldProject(true,false,12_000,12_080,170))
        check(!shouldProject(true,false,48_000,48_080,170))
        check(shouldProject(true,false,48_000,48_080,255))
        println("PASS 1 — immediate first output/plan/citations/reset; unchanged body skipped; short responses unchanged")

        // Simulate a sustained 85ms snapshot observer. Character work is the
        // number of characters presented to the existing full projection, not
        // claimed CPU/wall time or provider speed. Quiet-tail must catch up.
        var painted=0; var time=-1000L;var oldVisits=0L;var newVisits=0L;var count=0;var polls=0
        for(i in 0..599){
            val length=50_000+i*60; val now=i*85L
            oldVisits+=length;polls++
            if(shouldProject(length!=painted,false,painted,length,now-time)){
                painted=length;time=now;newVisits+=length;count++
            }
        }
        check(count==200&&polls==600)
        val finalLength=50_000+599*60
        check(painted<finalLength)
        // No incoming chunk needed after network becomes quiet.
        val nextQuietPoll=600*85L
        check(shouldProject(true,false,painted,finalLength,nextQuietPoll-time))
        painted=finalLength;newVisits+=painted;count++
        check(painted==finalLength)
        check(newVisits*2<oldVisits)
        println("PASS 2 — sustained long stream: $polls baseline projections vs $count coalesced, processed characters $oldVisits vs $newVisits; quiet tail caught up")
    }
}
