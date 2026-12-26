package dev.lumen.chat

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

fun main(){
    val policy=SparkAlternateMascotLayout
    check(SparkMascotVariant.stored(null)==SparkMascotVariant.CLASSIC)
    check(SparkMascotVariant.stored("classic")==SparkMascotVariant.CLASSIC)
    check(SparkMascotVariant.stored("anime_c")==SparkMascotVariant.ANIME_C)
    for(unknown in listOf("","Anime_C","old","anime","unknown"))check(SparkMascotVariant.stored(unknown)==SparkMascotVariant.CLASSIC)
    check(policy.source(false)==policy.PORTRAIT&&policy.source(true)==policy.FULL)
    check(policy.FULL.left<=313&&policy.FULL.right>=740&&policy.FULL.top<=24&&policy.FULL.bottom>=1507)
    check(policy.PORTRAIT.left<385&&policy.PORTRAIT.right>625&&policy.PORTRAIT.top<=24&&policy.PORTRAIT.bottom in 285..350)
    check(policy.PORTRAIT.width==policy.PORTRAIT.height)
    check(policy.heroSize(320,1f)==SparkAlternateMascotLayout.HeroSize(100,172))
    check(policy.heroSize(411,1f)==SparkAlternateMascotLayout.HeroSize(112,208))
    check(policy.heroSize(411,2f)==SparkAlternateMascotLayout.HeroSize(100,172))
    var poses=0;var corners=0
    for(density in listOf(1f,1.5f,2.625f,3.5f,4f))for((source,dp) in listOf(
        policy.PORTRAIT to (23 to 23),policy.PORTRAIT to (32 to 32),policy.PORTRAIT to (48 to 48),
        policy.FULL to (76 to 174),policy.FULL to (100 to 172),policy.FULL to (112 to 208))){
        val w=dp.first*density;val h=dp.second*density
        val bounds=policy.bounds(w,h,density)
        val frame=policy.fit(source,w,h,bounds,false)
        val still=policy.fit(source,w,h,bounds,true)
        for(f in listOf(frame,still)){
            check(f.width>0&&f.height>0)
            check(abs(f.width/f.height-source.width.toFloat()/source.height)<.00001f)
        }
        check(still.width>=frame.width&&still.height>=frame.height)
        if(source==policy.PORTRAIT)check(still.width>=w-2.001f&&frame.width>=w*.65f)
        fun verify(pose:MascotMotion.Pose,touch:MascotMotion.DragOffset?=null){
            val t=policy.transform(pose,touch,density,bounds,false)
            check(t.scale in .98f..policy.MAX_SCALE&&abs(t.tilt)<=policy.MAX_TILT)
            check(abs(t.shift)<=bounds.horizontal&&abs(t.lift)<=bounds.vertical)
            check(policy.transform(pose,touch,density,bounds,true)==SparkAlternateMascotLayout.Transform())
            val rad=t.tilt*PI/180
            for(x in listOf(-frame.width/2,frame.width/2))for(y in listOf(-frame.height/2,frame.height/2)){
                val screenX=w/2+t.shift+t.scale*(x*cos(rad)-y*sin(rad))
                val screenY=h/2-t.lift+t.scale*(x*sin(rad)+y*cos(rad))
                check(screenX in 0.0..w.toDouble()&&screenY in 0.0..h.toDouble()){"bitmap escaped $dp at density $density: $t"}
                corners++
            }
            poses++
        }
        for(clip in MascotMotion.Clip.entries)for(cycle in 0..2)for(i in 0..100){
            val pose=MascotMotion.pose(clip,i/100f,cycle)
            verify(pose)
        }
        for(x in -10..10)for(y in -10..10){
            val offset=MascotMotion.DragOffset(x/10f,y/10f)
            verify(MascotMotion.dragPose(offset),offset)
        }
        val idle=policy.transform(MascotMotion.pose(MascotMotion.Clip.IDLE_BLINK,.5f),null,density,bounds,false)
        val active=policy.transform(MascotMotion.pose(MascotMotion.Clip.WORK_LOOP,.25f),null,density,bounds,false)
        val error=policy.transform(MascotMotion.pose(MascotMotion.Clip.ERROR,.5f),null,density,bounds,false)
        val success=policy.transform(MascotMotion.pose(MascotMotion.Clip.COMPLETE,.34f),null,density,bounds,false)
        check(idle.lift>0&&active.shift>0&&success.lift>0&&error.lift<0)
        check(listOf(idle,active,error,success).distinct().size==4)
    }
    println("PASS $poses uniform-scale clip/drag poses, $corners transformed bitmap corners, source crops, narrow/normal heroes, reduced-motion transforms")
}
