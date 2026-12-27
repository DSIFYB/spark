package dev.lumen.chat

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate

/** A separate non-exportable signing identity per Work conversation. */
internal object GameKey {
    @Synchronized fun sign(id:String,bytes:ByteArray):ByteArray{
        require(id.matches(Regex("[0-9a-f]{16}")))
        val alias="monolith.game.v1.$id"
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        if(!store.containsAlias(alias)){
            val params=KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setKeySize(2048).setDigests(KeyProperties.DIGEST_SHA256)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1).build()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA,"AndroidKeyStore").apply{
                initialize(params)
            }.generateKeyPair()
        }
        return GameSignature.sign(bytes,store.getKey(alias,null) as PrivateKey,store.getCertificate(alias) as X509Certificate)
    }
}
