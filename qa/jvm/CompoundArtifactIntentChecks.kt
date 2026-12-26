package dev.lumen.chat
fun main(){
    val yes=listOf(
        "Реши лабораторную работу 7 со страницы 61 прикреплённого документа и создай файл DOCX с решением.",
        "Выполни упражнение 7, затем подготовь документ Word.",
        "Solve exercise 7 and create a DOCX file."
    )
    for(q in yes)check(ChatArtifactIntent.parse(q)?.format==ArtifactFormat.DOCX){q}
    val no=listOf(
        "Реши лабораторную работу 7 из файла DOCX.",
        "Реши упражнение 7 и не создавай файл DOCX.",
        "Реши упражнение 7 и объясни формат DOCX.",
        "Реши задачу и создай пример JSON.",
        "Solve exercise 7 and create example HTML.",
        "Реши упражнение 7, в тексте есть «и создай файл DOCX».",
        "Как создать файл DOCX и решить задачу?"
    )
    for(q in no)check(ChatArtifactIntent.parse(q)==null){q}
    println("PASS explicit compound solve+DOCX output; source format, quoted/negative/educational commands do not create files")
}
