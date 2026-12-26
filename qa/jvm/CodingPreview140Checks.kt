package dev.lumen.chat

import java.nio.file.Files

fun main(){
 val tmp=Files.createTempDirectory("spark-preview-140").toFile()
 try{
  val ws=CodingWorkspace(tmp,newLocalId())
  ws.write("site/index.html","""<!doctype html><html><head><link rel="stylesheet" href="styles.css"></head><body><h1>Hello</h1><script src="app.js"></script></body></html>""")
  ws.write("site/styles.css","h1{color: red}")
  ws.write("site/app.js","document.querySelector('h1').textContent = 'Spark';")
  ws.write("outside.js","OUTSIDE_SENTINEL")
  val expected=ws.list().single{it.path=="site/index.html"}.sha256
  val result=CodingPreview.bundle(ws,"site/index.html",expected)
  check(runCatching{CodingPreview.bundle(ws,"site/index.html","0".repeat(64))}.isFailure)
  check(result.warnings.isEmpty()&&result.html.contains("<style>\nh1{color: red}")&&result.html.contains("<script>\ndocument.querySelector"))
  check(ws.readText("site/index.html").contains("src=\"app.js\""))
  ws.write("site/unsafe.html","""<html><body><script src="../outside.js"></script><script src="https://example.invalid/x.js"></script><link rel="stylesheet" href="file:///private.css"></body></html>""")
  val unsafe=CodingPreview.bundle(ws,"site/unsafe.html")
  check(unsafe.warnings.isNotEmpty()&&"OUTSIDE_SENTINEL" !in unsafe.html)
  ws.write("site/defer.html","""<html><head><script src="app.js" defer></script></head></html>""")
  val defer=CodingPreview.bundle(ws,"site/defer.html")
  check(defer.warnings.isNotEmpty()&&"document.querySelector" !in defer.html)
  val page=InlineWidgetMarkup.page(result.html,false)
  check("sandbox=\"allow-scripts\"" in page&&"connect-src" in page&&"allow-same-origin" !in page)
  println("PASS actual local HTML+CSS+JS linked snapshot, exact source preserved, unsafe relative/external resource not copied, existing opaque sandbox policy")
 }finally{tmp.deleteRecursively()}
}
