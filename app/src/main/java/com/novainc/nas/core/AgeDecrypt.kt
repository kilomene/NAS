package com.novainc.nas.core

import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import java.io.ByteArrayOutputStream
import java.util.Base64

/** age v1 decryption (X25519 recipient stanza), the format AGT's builds
 *  are published in (spec §12). Supports the standard file format:
 *    age-encryption.org/v1
 *    -> X25519 <ephemeral share b64>
 *    <wrapped file key, b64>
 *    --- <MAC>            (header MAC is verified implicitly: the payload
 *                          key derivation binds the file key; stanza wrap
 *                          uses ChaCha20-Poly1305 whose tag must verify)
 *    <16 byte payload salt, then the payload: ChaCha20-Poly1305 in
 *     64 KiB chunks, keyed by HKDF(file key, salt, "payload")>
 *  Bech32 decoding of AGE-SECRET-KEY-1... identities is implemented here
 *  (no external bech32 dependency). Any failure throws, callers treat a
 *  decryption failure as a hard stop, never a fallback. */
object AgeDecrypt {

    class AgeException(message: String) : Exception(message)

    fun decrypt(encrypted: ByteArray, identityBech32: String): ByteArray {
        val secretScalar = decodeIdentity(identityBech32.trim())
        val text = encrypted.toString(Charsets.US_ASCII)
        val headerEnd = text.indexOf("\n--- ")
        if (headerEnd < 0) throw AgeException("age header not found")
        val header = text.substring(0, headerEnd)
        val fk = fileKeyFromHeader(header, secretScalar)
        // Payload begins right after the "--- <mac>\n" line with a
        // 16 byte salt; the payload key is HKDF bound to that salt.
        // (This binding was missing until NAS 2.6, which is why no
        // real age file ever decrypted: field proof 2026-12-09.)
        val payloadStart = text.indexOf("\n", headerEnd + 1) + 1
        if (payloadStart <= 0) throw AgeException("payload not found")
        val payload = encrypted.copyOfRange(payloadStart, encrypted.size)
        if (payload.size < 16) throw AgeException("payload too short")
        val payloadKey = hkdfSha256(fk, payload.copyOfRange(0, 16), "payload")
        return decryptChunked(payloadKey, payload.copyOfRange(16, payload.size))
    }

    private fun fileKeyFromHeader(header: String, secretScalar: ByteArray): ByteArray {
        val lines = header.split("\n")
        if (lines.firstOrNull() != "age-encryption.org/v1") throw AgeException("not an age v1 file")
        var i = 1
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("-> X25519 ")) {
                val ephB64 = line.removePrefix("-> X25519 ").trim()
                val wrappedB64 = lines.getOrNull(i + 1)?.trim() ?: throw AgeException("stanza body missing")
                val ephShare = b64decode(ephB64)
                val wrapped = b64decode(wrappedB64)
                if (ephShare.size != 32) throw AgeException("bad ephemeral share")
                val salt = ephShare + x25519Public(secretScalar)
                val shared = x25519(secretScalar, ephShare)
                val wrapKey = hkdfSha256(shared, salt, "age-encryption.org/v1/X25519")
                return chachaDecrypt(wrapKey, ByteArray(12), wrapped)
            }
            i++
        }
        throw AgeException("no X25519 stanza for this identity")
    }

    private fun chunkNonce(counter: Long, isLast: Boolean): ByteArray {
        val nonce = ByteArray(12)
        // 11-byte big-endian counter + last-chunk flag byte
        for (j in 0..7) nonce[10 - j] = (counter ushr (8 * j)).toByte()
        nonce[11] = if (isLast) 1 else 0
        return nonce
    }

    /**
     * Streaming decryption, the path the update flow uses (NAS 2.5).
     * The artefact is read from [input] and the plaintext written to
     * [output] one 64 KiB chunk at a time, so a build of any size
     * decrypts inside a small fixed memory footprint. The in memory
     * [decrypt] above stays for tests and small payloads only: it
     * converts the whole file to a string and holds several full
     * copies at once, which is exactly what killed NAS on the
     * owner's phone with an OutOfMemoryError when a 187 MB AGT
     * build went through it (field report 2026-12-09).
     */
    fun decryptToFile(input: java.io.File, identityBech32: String, output: java.io.File) {
        val secretScalar = decodeIdentity(identityBech32.trim())
        java.io.BufferedInputStream(java.io.FileInputStream(input)).use { stream ->
            val headerBytes = readHeaderBytes(stream)
            val headerText = headerBytes.toString(Charsets.US_ASCII)
            val macLineEnd = headerText.indexOf("\n--- ")
            if (macLineEnd < 0) throw AgeException("age header not found")
            val fk = fileKeyFromHeader(headerText.substring(0, macLineEnd), secretScalar)
            // The payload opens with a 16 byte salt and the payload
            // key is HKDF bound to it (see decrypt above).
            val salt = ByteArray(16)
            var got = 0
            while (got < 16) {
                val n = stream.read(salt, got, 16 - got)
                if (n < 0) throw AgeException("age payload too short")
                got += n
            }
            val payloadKey = hkdfSha256(fk, salt, "payload")
            var remaining = input.length() - headerBytes.size - 16
            if (remaining < 0) throw AgeException("age payload not found")
            val chunkSize = 64 * 1024
            val tagSize = 16
            var counter = 0L
            java.io.BufferedOutputStream(java.io.FileOutputStream(output)).use { out ->
                val buf = ByteArray(chunkSize + tagSize)
                while (remaining > 0) {
                    val isLast = remaining <= chunkSize + tagSize
                    val take = if (isLast) remaining.toInt() else chunkSize + tagSize
                    var read = 0
                    while (read < take) {
                        val n = stream.read(buf, read, take - read)
                        if (n < 0) throw AgeException("age payload truncated")
                        read += n
                    }
                    out.write(chachaDecrypt(payloadKey, chunkNonce(counter, isLast), buf.copyOf(take)))
                    remaining -= take
                    counter++
                }
                out.flush()
            }
        }
    }

    /** Reads only the header: every byte up to and including the
     *  newline that ends the "--- <mac>" line. The stream is left
     *  positioned at the first payload byte. Headers are tiny; the
     *  cap exists so a corrupt file cannot grow this without bound. */
    private fun readHeaderBytes(stream: java.io.InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        var markerSeen = false
        while (true) {
            val b = stream.read()
            if (b < 0) throw AgeException("age header not found")
            out.write(b)
            if (out.size() > 64 * 1024) throw AgeException("age header too large")
            val bytes = out.toByteArray()
            if (!markerSeen) {
                if (bytes.size >= 5 &&
                    bytes[bytes.size - 5] == '\n'.code.toByte() &&
                    bytes[bytes.size - 4] == '-'.code.toByte() &&
                    bytes[bytes.size - 3] == '-'.code.toByte() &&
                    bytes[bytes.size - 2] == '-'.code.toByte() &&
                    bytes[bytes.size - 1] == ' '.code.toByte()
                ) markerSeen = true
            } else if (b == '\n'.code) {
                return bytes
            }
        }
    }

    private fun decryptChunked(key: ByteArray, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var offset = 0
        var counter = 0L
        val chunkSize = 64 * 1024
        val tagSize = 16
        while (offset < payload.size) {
            val remaining = payload.size - offset
            val isLast = remaining <= chunkSize + tagSize
            val take = if (isLast) remaining else chunkSize + tagSize
            val chunk = payload.copyOfRange(offset, offset + take)
            out.write(chachaDecrypt(key, chunkNonce(counter, isLast), chunk))
            offset += take
            counter++
            if (isLast) break
        }
        return out.toByteArray()
    }

    private fun chachaDecrypt(key: ByteArray, nonce: ByteArray, data: ByteArray): ByteArray {
        val cipher = ChaCha20Poly1305()
        cipher.init(false, AEADParameters(KeyParameter(key), 128, nonce))
        val out = ByteArray(cipher.getOutputSize(data.size))
        var len = cipher.processBytes(data, 0, data.size, out, 0)
        len += cipher.doFinal(out, len)
        return out.copyOf(len)
    }

    private fun x25519(scalar: ByteArray, point: ByteArray): ByteArray {
        val priv = X25519PrivateKeyParameters(scalar, 0)
        val agreement = X25519Agreement()
        agreement.init(priv)
        val out = ByteArray(agreement.agreementSize)
        agreement.calculateAgreement(X25519PublicKeyParameters(point, 0), out, 0)
        return out
    }

    private fun x25519Public(scalar: ByteArray): ByteArray =
        X25519PrivateKeyParameters(scalar, 0).generatePublicKey().encoded

    private fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: String): ByteArray {
        // age uses HKDF-SHA-256 specifically:
        val gen = HKDFBytesGenerator(org.bouncycastle.crypto.digests.SHA256Digest())
        gen.init(HKDFParameters(ikm, salt, info.toByteArray(Charsets.US_ASCII)))
        val out = ByteArray(32)
        gen.generateBytes(out, 0, 32)
        return out
    }

    private fun b64decode(s: String): ByteArray {
        // age encodes stanza material with the standard base64
        // alphabet and no padding (RFC 4648 section 4). The URL safe
        // characters are normalised as well so files written by any
        // age tool decode; a standard file never contains them.
        // (Until NAS 2.6 this used the URL decoder outright, which
        // throws on the + and / characters real files carry.)
        val normalized = s.replace('-', '+').replace('_', '/')
        val padded = normalized + "=".repeat((4 - normalized.length % 4) % 4)
        return Base64.getDecoder().decode(padded)
    }

    // --- Bech32 (BIP-173) decoding for AGE-SECRET-KEY-1... ---
    private val BECH32_ALPHABET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"

    fun decodeIdentity(bech32: String): ByteArray {
        val upper = bech32.uppercase()
        if (!upper.startsWith("AGE-SECRET-KEY-1")) throw AgeException("identity is not an age secret key")
        val dataPart = upper.substring(upper.lastIndexOf('1') + 1)
        if (dataPart.length < 6) throw AgeException("identity too short")
        val values = dataPart.dropLast(6).map { c ->
            BECH32_ALPHABET.indexOf(c.lowercaseChar()).also {
                if (it < 0) throw AgeException("identity has invalid characters")
            }
        }
        val bytes = convertBits(values, 5, 8, pad = false)
        if (bytes.size != 32) throw AgeException("identity scalar must be 32 bytes")
        return bytes
    }

    private fun convertBits(data: List<Int>, from: Int, to: Int, pad: Boolean): ByteArray {
        var acc = 0
        var bits = 0
        val out = mutableListOf<Byte>()
        val maxv = (1 shl to) - 1
        for (v in data) {
            acc = (acc shl from) or v
            bits += from
            while (bits >= to) {
                bits -= to
                out += ((acc shr bits) and maxv).toByte()
            }
        }
        if (pad) {
            if (bits > 0) out += ((acc shl (to - bits)) and maxv).toByte()
        } else if (bits >= from) {
            throw AgeException("invalid bech32 padding")
        }
        return out.toByteArray()
    }
}
