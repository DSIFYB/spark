package dev.lumen.chat

fun main(){
    check(InlineWidgets.initialHeight(320)==180)
    check(InlineWidgets.initialHeight(640) in 210..230)
    check(InlineWidgets.initialHeight(1200)==260)
    for(width in listOf(240,280,320,360,400,720))for(scale in listOf(1f,1.2f,1.5f,2f)){
        val route=RouteChatCardView.diagramHeight(width,scale)
        val geometry=CircleGeometry.diagramHeight(width,scale)
        check(route in 112..160&&geometry in 190..280)
        if(scale>1.3f)check(route>=140&&geometry>=220)
    }
    check(WeatherForecastCard.inlineMetrics(288,1f))
    check(!WeatherForecastCard.inlineMetrics(240,1f)&&!WeatherForecastCard.inlineMetrics(288,2f))
    check(MarkdownTableLayoutPolicy.pairRecords(320f,16f))
    check(!MarkdownTableLayoutPolicy.pairRecords(240f,16f))
    check(!MarkdownTableLayoutPolicy.pairRecords(320f,32f))
    check(MarkdownTableLayoutPolicy.pairRecords(720f,32f))
    check(!MarkdownTableLayoutPolicy.pairRecords(Float.NaN,16f))
    println("PASS compact widget placeholder, bounded route/geometry, weather stack for narrow/large type, table pair vs fully readable stacked values")
}
