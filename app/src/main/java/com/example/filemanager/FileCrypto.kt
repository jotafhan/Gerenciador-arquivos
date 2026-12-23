package com.example.filemanager

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Criptografia de arquivos (.ark): AES-256-GCM em blocos de 64 KB, chave derivada da senha com
 * PBKDF2-HMAC-SHA256. Cada bloco é autenticado (senha errada, arquivo alterado ou cortado dá erro).
 */
internal object FileCrypto {
    private val MAGIC = "ARKENC01".toByteArray(Charsets.US_ASCII)
    private const val CHUNK = 64 * 1024
    private const val ITERATIONS = 120_000
    const val EXTENSION = "ark"

    private fun deriveKey(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun nonce(prefix: ByteArray, counter: Long): ByteArray =
        ByteBuffer.allocate(12).put(prefix).putLong(counter).array()

    private fun readChunk(input: InputStream): ByteArray {
        val buf = ByteArray(CHUNK)
        var n = 0
        while (n < CHUNK) {
            val r = input.read(buf, n, CHUNK - n)
            if (r < 0) break
            n += r
        }
        return if (n == CHUNK) buf else buf.copyOf(n)
    }

    fun encrypt(src: File, dest: File, password: CharArray, progress: OpProgress) {
        val random = SecureRandom()
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val prefix = ByteArray(4).also { random.nextBytes(it) }
        val key = deriveKey(password, salt)
        var ok = false
        try {
            DataOutputStream(BufferedOutputStream(FileOutputStream(dest), 1 shl 18)).use { out ->
                out.write(MAGIC)
                out.write(salt)
                out.write(prefix)
                out.writeInt(CHUNK)
                FileInputStream(src).use { input ->
                    var cur = readChunk(input)
                    var counter = 0L
                    while (true) {
                        progress.check()
                        // um bloco curto é o último; senão, olha o próximo para saber se este é o último
                        val next = if (cur.size < CHUNK) ByteArray(0) else readChunk(input)
                        val last = next.isEmpty()
                        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce(prefix, counter)))
                        cipher.updateAAD(byteArrayOf(if (last) 1 else 0))
                        val enc = cipher.doFinal(cur)
                        out.writeInt(enc.size)
                        out.write(enc)
                        progress.done += cur.size
                        if (last) break
                        cur = next
                        counter++
                    }
                }
            }
            ok = true
        } finally {
            if (!ok) dest.delete()
        }
    }

    private fun readEncrypted(input: InputStream, maxLen: Int): ByteArray? {
        val b0 = input.read()
        if (b0 < 0) return null
        val b1 = input.read()
        val b2 = input.read()
        val b3 = input.read()
        if (b1 < 0 || b2 < 0 || b3 < 0) error("Arquivo .ark incompleto")
        val len = (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        if (len < 16 || len > maxLen) error("Arquivo .ark inválido")
        val buf = ByteArray(len)
        var n = 0
        while (n < len) {
            val r = input.read(buf, n, len - n)
            if (r < 0) error("Arquivo .ark incompleto")
            n += r
        }
        return buf
    }

    fun decrypt(src: File, dest: File, password: CharArray, progress: OpProgress) {
        var ok = false
        try {
            BufferedInputStream(FileInputStream(src), 1 shl 18).use { input ->
                val head = ByteArray(MAGIC.size + 16 + 4 + 4)
                var read = 0
                while (read < head.size) {
                    val r = input.read(head, read, head.size - read)
                    if (r < 0) error("Não é um arquivo .ark deste app")
                    read += r
                }
                if (!head.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) error("Não é um arquivo .ark deste app")
                val salt = head.copyOfRange(MAGIC.size, MAGIC.size + 16)
                val prefix = head.copyOfRange(MAGIC.size + 16, MAGIC.size + 20)
                val chunk = ByteBuffer.wrap(head, MAGIC.size + 20, 4).int
                if (chunk <= 0 || chunk > (1 shl 24)) error("Arquivo .ark inválido")
                val key = deriveKey(password, salt)
                FileOutputStream(dest).buffered(1 shl 18).use { out ->
                    var cur = readEncrypted(input, chunk + 16) ?: error("Arquivo .ark incompleto")
                    var counter = 0L
                    while (true) {
                        progress.check()
                        val next = readEncrypted(input, chunk + 16)
                        val last = next == null
                        val plain = try {
                            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce(prefix, counter)))
                            cipher.updateAAD(byteArrayOf(if (last) 1 else 0))
                            cipher.doFinal(cur)
                        } catch (e: GeneralSecurityException) {
                            error("Senha incorreta, ou o arquivo está corrompido")
                        }
                        out.write(plain)
                        progress.done += cur.size
                        if (next == null) break
                        cur = next
                        counter++
                    }
                }
            }
            ok = true
        } finally {
            if (!ok) dest.delete()
        }
    }
}
