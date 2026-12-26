package dev.lumen.chat
fun main(){
    check(SparkModeMotion.duration(1,true,true)==220L)
    check(SparkModeMotion.duration(-1,true,true)==220L)
    for(d in listOf(-1,0,1,2,-2))for(m in listOf(false,true))for(a in listOf(false,true)){
        check((SparkModeMotion.duration(d,m,a)>0)==(d in listOf(-1,1)&&m&&a))
    }
    println("PASS mode switch animation policy only on explicit attached transitions; reduced motion immediate")
}
