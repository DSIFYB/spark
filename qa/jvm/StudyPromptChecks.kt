package dev.lumen.chat

fun main(){
    val original="Строение плазматической мембраны\nМой текст"
    val explain=StudyPrompt.prepare(StudyMode.EXPLAIN,original)
    check(explain.endsWith(original)&&explain.contains("наглядный пример"))
    check(StudyPrompt.prepare(StudyMode.EXPLAIN,explain)==explain)
    val quiz=StudyPrompt.prepare(StudyMode.QUIZ,explain)
    check(quiz.endsWith(original)&&quiz.contains("ровно один вопрос")&&quiz.contains("дождись моего ответа")&&!quiz.contains("Учебный режим — объяснение"))
    val review=StudyPrompt.prepare(StudyMode.REVIEW,quiz)
    check(review.endsWith(original)&&review.contains("не придумай ошибки"))
    for(mode in StudyMode.entries){
        val empty=StudyPrompt.prepare(mode,"")
        check(StudyPrompt.needsTopic(empty)&&StudyPrompt.needsTopic(empty.trim()))
        check(!StudyPrompt.needsTopic(StudyPrompt.prepare(mode,"Экология")))
    }
    check(!StudyPrompt.needsTopic(original))
    check(!StudyPrompt.needsTopic("Учебный режим"))
    println("Study prompt fixtures PASS: three real editable protocols, exact draft preservation, idempotent mode switching, blank-topic guard")
}
