package dev.lumen.chat

import java.io.File
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate

fun main(args:Array<String>){
    val secret=System.getenv("GAME_PASS").toCharArray()
    val store=KeyStore.getInstance("PKCS12")
    File(args[0]).inputStream().use{store.load(it,secret)}
    val key=store.getKey("qa",secret) as PrivateKey
    val cert=store.getCertificate("qa") as X509Certificate
    val input=File(args[1]).readBytes()
    val output=GameSignature.sign(input,key,cert)
    check(output.contentEquals(GameSignature.sign(input,key,cert)))
    check(runCatching{GameSignature.sign(input.copyOf(input.size-1),key,cert)}.isFailure)
    check(runCatching{GameSignature.sign(input,key,store.getCertificate("other") as X509Certificate)}.isFailure)
    File(args[2]).writeBytes(output)
}
