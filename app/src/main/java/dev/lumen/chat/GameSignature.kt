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
    private fun digest(zip:ByteArray,offset:Int,end:Int):ByteArray {
        val chunks=java.io.ByteArrayOutputStream()
        val md=MessageDigest.getInstance("SHA-256")
        fun section(start:Int,limit:Int){
            for(pos in start until limit step 1048576){
                val size=minOf(limit-pos,1048576)
                md.update(0xa5.toByte())
                md.update(int(size))
                md.update(zip,pos,size)
                chunks.write(md.digest())
            }
        }
        section(0,offset)
        section(offset,end)
        section(end,zip.size)
        md.update(0x5a.toByte())
        md.update(int(chunks.size()/32))
        return md.digest(chunks.toByteArray())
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
        val hash=digest(zip,offset,end)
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
        return ByteBuffer.allocate(zip.size+block.size)
            .put(zip,0,offset).put(block).put(zip,offset,end-offset).put(eocd).array()
    }
}
