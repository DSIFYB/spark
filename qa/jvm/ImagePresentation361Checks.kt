package dev.lumen.chat

import kotlin.math.abs

fun main() {
    val fit=SparkImagePresentation::fit
    val landscape=fit(1536,1024,320,360)
    val portrait=fit(1024,1536,320,360)
    check(landscape==SparkImagePresentation.Size(320,213))
    check(portrait==SparkImagePresentation.Size(240,360))
    check(fit(1,2048,160,360)==SparkImagePresentation.Size(1,360))
    check(fit(2048,1,160,360)==SparkImagePresentation.Size(160,1))
    check(fit(100,100,320,360)==SparkImagePresentation.Size(320,320))
    val originalPixels=2048*2048
    val sample=SparkImagePresentation.thumbnailSample(2048,2048,1160)
    val afterPixels=(2048/sample)*(2048/sample)
    check(sample==2&&afterPixels==originalPixels/4)
    check(SparkImagePresentation.thumbnailSample(1536,1024,720)==2)
    check(SparkImagePresentation.thumbnailSample(1024,1536,780)==2)
    check(SparkImagePresentation.thumbnailSample(1200,800,1024)==1)
    check(SparkImagePresentation.thumbnailSample(51,37,1000)==1)
    for(w in listOf(1,51,512,1024,1536,2048))for(h in listOf(1,512,1300,2048))for(edge in listOf(1,320,768,1024,1600)){
        val value=SparkImagePresentation.thumbnailSample(w,h,edge)
        check(value>0&&(value and (value-1))==0)
        check((w+value-1)/value*((h+value-1)/value)<=1_100_000)
    }
    println("PASS fit geometry (portrait/landscape/extreme aspect), decode caps. 2048² dense card drops from 4194304 to 1048576 decoded pixels (analytical, not device timing)")

    val view=SparkImagePresentation.Size(320,400)
    val flat=SparkImagePresentation.Size(320,240)
    val initial=SparkImageViewport()
    val magnified=initial.pinch(2f,60f,25f,0f,0f,flat,view)
    check(magnified.scale==2f&&magnified.x==-60f&&magnified.y==-25f)
    val panned=magnified.pan(-10000f,-10000f,flat,view)
    check(panned.x==-160f&&panned.y==-40f)
    check(panned.pan(20000f,20000f,flat,view)==SparkImageViewport(2f,160f,40f))
    check(magnified.pinch(100f,0f,0f,0f,0f,flat,view).scale==5f)
    check(panned.pinch(.1f,0f,0f,0f,0f,flat,view)==initial)
    check(panned.pan(Float.NaN,0f,flat,view)==panned)
    check(panned.pinch(Float.POSITIVE_INFINITY,0f,0f,0f,0f,flat,view)==panned)
    check(abs(magnified.pinch(1.05f,0f,0f,10f,0f,flat,view).x+53f)<.001f)
    println("PASS focal zoom, pinch centroid movement, bounded pan, reset, invalid movement ignored")

    val receipt=GeneratedChatImage(newLocalId(),1536,1024,4567,"a".repeat(64))
    val answer=ChatMessage("assistant","Изображение готово.",generatedImage=receipt)
    val chat=ChatThread(messages=listOf(answer))
    val target=checkNotNull(SparkImageTarget.of(chat.id,answer.id,receipt))
    check(SparkImageTarget.parse(target.values())==target&&target.receipt(chat)==receipt)
    check(target.receipt(chat.copy(id=newLocalId()))==null)
    check(target.receipt(chat.copy(messages=listOf(answer.copy(role="user"))))==null)
    check(target.receipt(chat.copy(messages=listOf(answer,answer)))==null)
    check(target.receipt(chat.copy(messages=emptyList()))==null)
    check(target.receipt(chat.copy(temporary=true))==null)
    check(target.receipt(chat.copy(messages=listOf(answer.copy(generatedImage=receipt.copy(sha256="b".repeat(64))))))==null)
    for(fields in listOf(arrayOf("fake"),target.values().apply{this[0]="../cache"},
        target.values().apply{this[3]="A".repeat(64)},target.values().apply{this[2]=""}))
        check(SparkImageTarget.parse(fields)==null)
    println("PASS stable 3.6 local receipt: denies cross-chat, removed/changed/ambiguous assistant entry and malformed paths")

    var now=100L
    val tickets=SparkImageShareTickets{now}
    val token=tickets.issue(target,receipt.sizeBytes)
    check(tickets.find("invalid")==null&&tickets.find(token)?.target==target)
    repeat(4){check(tickets.find(token,claim=true)?.bytes==receipt.sizeBytes)}
    check(tickets.find(token,claim=true)==null&&tickets.find(token)!=null)
    now+=300_000
    check(tickets.find(token)==null)
    val displaced=tickets.issue(target,receipt.sizeBytes)
    val retained=List(8){tickets.issue(target,receipt.sizeBytes)}
    check(tickets.find(displaced)==null&&retained.all{tickets.find(it)!=null})
    check(SparkImageShareTickets{now}.find(retained.last())==null)
    println("PASS exact per-share token, read budget, time and capacity expiry, fail closed after process restart")

    for((request,brief) in listOf(
        "Сгенерируй, пожалуйста, изображение: ель в снегу, линогравюра" to "ель в снегу, линогравюра",
        "Create a new image of a glass cube, hard light" to "a glass cube, hard light",
        "Draw a picture of an owl, charcoal and ink" to "an owl, charcoal and ink",
        "Create a photograph of an owl, shallow focus" to "Photo: an owl, shallow focus",
        "Draw an illustration of a fox, lino print" to "Illustration: a fox, lino print",
        "Сделай фото лисы в снегу" to "Фото: лисы в снегу",
        "Нарисуй, пожалуйста, пеликана на велосипеде" to "пеликана на велосипеде"
    )) check(SparkImageIntent.brief(request)==brief&&!SparkImageIntent.needsBrief(request)){request}
    for(request in listOf("Нарисуй картинку", "Создай изображение, пожалуйста.", "Can you draw an image?", "Generate a new image.","Draw","Нарисуй это","Draw another one"))
        check(SparkImageIntent.needsBrief(request)&&SparkImageIntent.brief(request)==null){request}
    for(request in listOf("Нарисуй график","Draw an SVG of a bird","Нарисуй интерактив", "Нарисуй пароль", "Не нарисуй картинку",
        "Создай картинку по приложенному документу","Create an image then explain the result","Нарисуй картинку с паролем TEST-ONLY")){
        check(!SparkImageIntent.needsBrief(request)&&SparkImageIntent.brief(request)==null){request}
    }
    check(SparkImageIntent.sensitiveBrief("Нарисуй картинку с паролем TEST-ONLY"))
    check(!SparkImageIntent.sensitiveBrief("Объясни, что сделать с паролем"))
    println("PASS explicit current prompt alternatives, preserved visual directions, bare clarification and SVG/interactive/private negatives")
}
