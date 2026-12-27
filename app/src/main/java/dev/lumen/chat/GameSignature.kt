package dev.lumen.chat

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate

/** APK Signature Scheme v2 for OfflineApk's own three-entry comment-free ZIP only.
 * https://source.android.com/docs/security/features/apksigning/v2
 * RSA operations are delegated to JCA (AndroidKeyStore on device). */
internal object GameSignature {
    private const val RSA_SHA256=0x0103
    private fun int(n:Int)=ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(n).array()
    private fun long(n:Int)=ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(n.toLong()).array()
    private fun sized(data:ByteArray)=int(data.size)+data
    private fun sha(data:ByteArray)=MessageDigest.getInstance("SHA-256").digest(data)

    private fun digest(vararg parts:ByteArray):ByteArray {
        val chunks=java.io.ByteArrayOutputStream()
        for(part in parts)for(offset in part.indices step 1048576){
            val bytes=part.copyOfRange(offset,minOf(offset+1048576,part.size))
            chunks.write(sha(byteArrayOf(0xa5.toByte())+sized(bytes)))
        }
        return sha(byteArrayOf(0x5a)+int(chunks.size()/32)+chunks.toByteArray())
    }

    fun sign(zip:ByteArray,key:PrivateKey,certificate:X509Certificate):ByteArray{
        require(zip.size in 22..4194304)
        val end=zip.size-22
        val eocd=zip.copyOfRange(end,zip.size)
        val fields=ByteBuffer.wrap(eocd).order(ByteOrder.LITTLE_ENDIAN)
        require(fields.getInt(0)==0x06054b50 && fields.getInt(4)==0 && fields.getShort(20).toInt()==0)
        require(fields.getInt(8)==0x00030003)
        val offset=fields.getInt(16)
        require(offset in 1 until end && fields.getInt(12)==end-offset)
        val body=zip.copyOfRange(0,offset)
        val directory=zip.copyOfRange(offset,end)
        val hash=digest(body,directory,eocd)
        val data=sized(sized(int(RSA_SHA256)+sized(hash)))+sized(sized(certificate.encoded))+int(0)
        val signature=Signature.getInstance("SHA256withRSA").run{
            initSign(key);update(data);sign()
        }
        check(Signature.getInstance("SHA256withRSA").run{
            initVerify(certificate.publicKey);update(data);verify(signature)
        })
        val signatures=sized(sized(int(RSA_SHA256)+sized(signature)))
        val signer=sized(data)+signatures+sized(certificate.publicKey.encoded)
        val pair=int(0x7109871a)+sized(sized(signer))
        val size=long(pair.size+32)
        val block=size+long(pair.size)+pair+size+"APK Sig Block 42".toByteArray()
        fields.putInt(16,offset+block.size)
        return body+block+directory+eocd
    }
}
