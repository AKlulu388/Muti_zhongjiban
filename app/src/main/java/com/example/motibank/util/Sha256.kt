package com.example.motibank.util

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

object Sha256 {

    fun ofFile(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return hex(md.digest())
    }

    fun hex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) sb.append(String.format("%02x", b))
        return sb.toString()
    }

    /** 边拷贝边算摘要，避免再扫一遍 2.8GB */
    class DigestingStream(
        private val inner: InputStream,
        private val onProgress: (Long) -> Unit
    ) : InputStream() {
        private val md = MessageDigest.getInstance("SHA-256")
        var copied = 0L
            private set

        override fun read(): Int {
            val b = inner.read()
            if (b >= 0) {
                md.update(b.toByte())
                copied++
                onProgress(copied)
            }
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = inner.read(b, off, len)
            if (n > 0) {
                md.update(b, off, n)
                copied += n
                onProgress(copied)
            }
            return n
        }

        override fun close() = inner.close()

        fun digestHex(): String = hex(md.digest())
    }
}
