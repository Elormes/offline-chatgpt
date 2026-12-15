package com.trinadhthatakula.wadb

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.interfaces.RSAPublicKey
import java.util.Base64

/** Android ADB's 2048-bit public-key wire format. This deals only with public RSA values. */
internal object AdbPublicKey {
    private const val MODULUS_BYTES = 256
    private const val KEY_BYTES = 524
    private val wordRange = BigInteger.ONE.shiftLeft(32)

    fun validateDisplayName(displayName: String) {
        require(displayName.isNotBlank() &&
            displayName.none(Char::isISOControl) &&
            displayName.toByteArray(Charsets.UTF_8).size <= 128
        ) { "Choose a display name of up to 128 UTF-8 bytes without control characters." }
    }

    fun encode(key: RSAPublicKey, displayName: String): ByteArray {
        validateDisplayName(displayName)
        val modulus = key.modulus
        require(modulus.signum() > 0 && modulus.bitLength() == 2048 && modulus.testBit(0)) {
            "ADB pairing requires a 2048-bit RSA public key."
        }
        require(key.publicExponent.signum() > 0 && key.publicExponent.bitLength() <= 31) {
            "Unsupported ADB public-key exponent."
        }

        val inverse = modulus.mod(wordRange).modInverse(wordRange)
        val modulusSquared = BigInteger.ONE.shiftLeft(4096).mod(modulus)
        val wire = ByteBuffer.allocate(KEY_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(MODULUS_BYTES / Int.SIZE_BYTES)
            .putInt(wordRange.subtract(inverse).toInt())
            .put(littleEndian(modulus))
            .put(littleEndian(modulusSquared))
            .putInt(key.publicExponent.toInt())
            .array()

        return (Base64.getEncoder().encodeToString(wire) + " " + displayName + '\u0000')
            .toByteArray(Charsets.UTF_8)
    }

    private fun littleEndian(value: BigInteger): ByteArray =
        value.toByteArray().reversedArray().copyOf(MODULUS_BYTES)
}
