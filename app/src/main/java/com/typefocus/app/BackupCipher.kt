package com.typefocus.app
import java.security.SecureRandom
import javax.crypto.*
import javax.crypto.spec.*
internal object BackupCipher {
    fun crypt(bytes:ByteArray,pw:String,encrypt:Boolean):ByteArray {
        val random=SecureRandom()
        val salt=if(encrypt)ByteArray(16).also(random::nextBytes) else bytes.copyOfRange(0,16)
        val iv=if(encrypt)ByteArray(12).also(random::nextBytes) else bytes.copyOfRange(16,28)
        val k=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pw.toCharArray(),salt,210000,256))
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(if(encrypt)Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE,SecretKeySpec(k.encoded,"AES"),GCMParameterSpec(128,iv))
        return if(encrypt)salt+iv+c.doFinal(bytes) else c.doFinal(bytes,28,bytes.size-28)
    }
}
