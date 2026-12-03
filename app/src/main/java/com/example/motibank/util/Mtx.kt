package com.example.motibank.util

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 备份文件加密：口令 → PBKDF2-SHA256(120000) → AES-256-GCM。
 * 密文格式：MTX1|<salt_b64>.<iv_b64>.<ct_b64>
 * 只依赖标准 JCE，不引第三方库；口令不存盘（只在网页侧 localStorage 留一份，供本机自动恢复）。
 */
object Mtx {
    private const val HEAD = "MTX1|"
    private const val ITER = 120000
    private const val SALT = 16
    private const val IV = 12

    private fun key(pwd: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pwd.toCharArray(), salt, ITER, 256)
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val raw = f.generateSecret(spec).encoded
        spec.clearPassword()
        return raw
    }

    fun encrypt(pwd: String, plain: String): String? {
        if (pwd.length < 4) return null
        return try {
            val rnd = SecureRandom()
            val salt = ByteArray(SALT).also { rnd.nextBytes(it) }
            val iv = ByteArray(IV).also { rnd.nextBytes(it) }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key(pwd, salt), "AES"), GCMParameterSpec(128, iv))
            val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
            HEAD + Base64.encodeToString(salt, Base64.NO_WRAP) + "." +
                Base64.encodeToString(iv, Base64.NO_WRAP) + "." +
                Base64.encodeToString(ct, Base64.NO_WRAP)
        } catch (e: Throwable) {
            null
        }
    }

    fun decrypt(pwd: String, data: String): String? {
        val s = data.trim()
        if (!s.startsWith(HEAD)) return null
        return try {
            val parts = s.removePrefix(HEAD).split(".")
            if (parts.size != 3) return null
            val salt = Base64.decode(parts[0], Base64.NO_WRAP)
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val ct = Base64.decode(parts[2], Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key(pwd, salt), "AES"), GCMParameterSpec(128, iv))
            String(c.doFinal(ct), Charsets.UTF_8)
        } catch (e: Throwable) {
            null
        }
    }
}
