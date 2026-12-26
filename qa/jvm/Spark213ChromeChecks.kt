package dev.lumen.chat

fun main(){
    with(SparkChromeMotion){
        check(slides(0,1,false)); check(slides(1,0,false))
        check(!slides(null,1,false)); check(!slides(0,0,false)); check(!slides(1,1,false))
        check(!slides(0,1,true)); check(!slides(2,1,false)); check(!slides(0,-1,false))
        for(density in listOf(1,2,3)) for(screen in listOf(180,240,320,393,800)){
            val window=screen*density;val gutter=9*density
            val width=menuWidth(window,308*density,gutter)
            check(width<=window-2*gutter&&width>=0)
            for(anchor in listOf(-5,0,window/2,window-48*density,window)){
                val left=menuLeft(anchor,0,window,width,5*density)
                check(left>=5*density && left+width<=window-5*density)
            }
            for(space in listOf(112,180,400,700)){
                val height=menuHeight(472*density,space*density)
                check(height<=space*density&&height<=472*density&&height>0)
            }
        }
        check(menuWidth(0,308,9)==0);check(menuHeight(400,-10)==0)
    }
    println("PASS chrome policy: changed selection/cold attach/reduced motion; bounded quick menu for five screen sizes and three densities")
}
