package com.storm.shijuan.data.sync

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.*
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec


/**
 * 端到端加密与同步码工具（纯 JVM 实现，服务端 D1 仅存盲密文）。
 *
 * 线格式：[0..3] Magic "SJE1" | [4..15] 12B Random IV | [16..] AES-256-GCM Ciphertext + 16B Tag (AAD = syncId)
 */
object CloudSyncCrypto {
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'J'.code.toByte(), 'E'.code.toByte(), '1'.code.toByte())
    private const val IV_LEN = 12
    private const val TAG_BITS = 128
    private val rng = SecureRandom()

    /** 生成 16 位易读无歧义同步码（80-bit 熵）：XXXX-XXXX-XXXX-XXXX */
    fun generateSyncCode(): String {
        val sb = StringBuilder(19)
        for (i in 0 until 16) {
            if (i > 0 && i % 4 == 0) sb.append('-')
            sb.append(ALPHABET[rng.nextInt(ALPHABET.length)])
        }
        return sb.toString()
    }

    /** 规范化用户输入：去空格与横杠、转大写 */
    fun normalizeSyncCode(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw.uppercase(Locale.US)) {
            if (ch in 'A'..'Z' || ch in '0'..'9') sb.append(ch)
        }
        return sb.toString()
    }

    /** 格式化为 4-4-4-4 形式便于核对 */
    fun formatSyncCode(raw: String): String {
        val norm = normalizeSyncCode(raw)
        if (norm.length <= 4) return norm
        return norm.chunked(4).joinToString("-")
    }

    /** 由同步码派生 64 位十六进制对象键 syncId（发送给 D1 Worker） */
    fun deriveSyncId(code: String): String {
        val norm = normalizeSyncCode(code)
        require(norm.length >= 12) { "同步码长度至少 12 位" }
        return sha256Hex("shijuan-d1-id-v1:$norm")
    }

    /** 由同步码派生 64 位鉴权令牌（Worker 存其二次哈希，防止知道 syncId 就随意篡改） */
    fun deriveAuthToken(code: String): String {
        val norm = normalizeSyncCode(code)
        require(norm.length >= 12) { "同步码长度至少 12 位" }
        return sha256Hex("shijuan-d1-auth-v1:$norm")
    }

    private fun deriveAesKey(code: String): SecretKeySpec {
        val norm = normalizeSyncCode(code)
        require(norm.length >= 12) { "同步码长度至少 12 位" }
        val keyBytes = sha256Bytes("shijuan-d1-key-v1:$norm")
        return SecretKeySpec(keyBytes, "AES")
    }

    /** AES-256-GCM 本地加密 */
    fun encrypt(plain: ByteArray, code: String): ByteArray {
        val syncId = deriveSyncId(code)
        val iv = ByteArray(IV_LEN)
        rng.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveAesKey(code), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(syncId.toByteArray(StandardCharsets.UTF_8))
        val ct = cipher.doFinal(plain)
        val out = ByteArray(MAGIC.size + IV_LEN + ct.size)
        System.arraycopy(MAGIC, 0, out, 0, MAGIC.size)
        System.arraycopy(iv, 0, out, MAGIC.size, IV_LEN)
        System.arraycopy(ct, 0, out, MAGIC.size + IV_LEN, ct.size)
        return out
    }

    /** AES-256-GCM 本地解密 */
    fun decrypt(blob: ByteArray, code: String): ByteArray {
        if (blob.size <= MAGIC.size + IV_LEN + 16) {
            throw IllegalArgumentException("云端加密数据长度异常")
        }
        for (i in MAGIC.indices) {
            if (blob[i] != MAGIC[i]) throw IllegalArgumentException("云端数据格式不匹配")
        }
        val syncId = deriveSyncId(code)
        val iv = blob.copyOfRange(MAGIC.size, MAGIC.size + IV_LEN)
        val ct = blob.copyOfRange(MAGIC.size + IV_LEN, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveAesKey(code), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(syncId.toByteArray(StandardCharsets.UTF_8))
        return try {
            cipher.doFinal(ct)
        } catch (_: Exception) {
            throw IllegalArgumentException("解密失败：请检查同步码是否正确")
        }
    }

    fun sha256Hex(text: String): String = sha256Bytes(text).joinToString("") { "%02x".format(it) }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun sha256Bytes(text: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(StandardCharsets.UTF_8))
}

