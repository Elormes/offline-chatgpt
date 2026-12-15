package com.trinadhthatakula.wadb

import com.trinadhthatakula.wadb.internal.spake2.Spake2Context
import com.trinadhthatakula.wadb.internal.spake2.Spake2Role
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal object PairingProtocol {
    private const val VERSION = 1
    private const val SPAKE_MESSAGE = 0
    private const val PEER_INFO_MESSAGE = 1
    private const val SPAKE_MESSAGE_BYTES = 32
    private const val PEER_INFO_BYTES = 8192
    private const val GCM_TAG_BYTES = 16
    private const val HOST_KEY_TYPE: Byte = 0
    private const val DEVICE_GUID_TYPE: Byte = 1
    private val clientName get() = "adb pair client\u0000".toByteArray(Charsets.UTF_8)
    private val serverName get() = "adb pair server\u0000".toByteArray(Charsets.UTF_8)
    private val keyInfo get() = "adb pairing_auth aes-128-gcm key".toByteArray(Charsets.UTF_8)

    fun clientInfo(publicKey: ByteArray): ByteArray {
        require(publicKey.size < PEER_INFO_BYTES)
        return ByteArray(PEER_INFO_BYTES).apply {
            this[0] = HOST_KEY_TYPE
            publicKey.copyInto(this, destinationOffset = 1)
        }
    }

    fun exchange(input: InputStream, output: OutputStream, secret: ByteArray, clientInfo: ByteArray): String {
        require(clientInfo.size == PEER_INFO_BYTES)
        val reader = DataInputStream(input)
        val writer = DataOutputStream(output)
        val spake = Spake2Context(Spake2Role.ALICE, clientName, serverName)
        try {
            writePacket(writer, SPAKE_MESSAGE, spake.generateMessage(secret))
            val message = readPacket(reader, SPAKE_MESSAGE, SPAKE_MESSAGE_BYTES)
            val sharedSecret = try {
                spake.processMessage(message)
            } catch (error: IllegalArgumentException) {
                throw IOException("Invalid wireless debugging pairing message.", error)
            }
            val key = try {
                deriveKey(sharedSecret)
            } finally {
                sharedSecret.fill(0)
            }

            try {
                writePacket(writer, PEER_INFO_MESSAGE, peerInfoCipher(Cipher.ENCRYPT_MODE, key).doFinal(clientInfo))
                val encryptedPeer = readPacket(reader, PEER_INFO_MESSAGE, PEER_INFO_BYTES + GCM_TAG_BYTES)
                val peer = try {
                    peerInfoCipher(Cipher.DECRYPT_MODE, key).doFinal(encryptedPeer)
                } catch (error: AEADBadTagException) {
                    throw IOException("Wireless debugging pairing authentication failed.", error)
                }
                return readDeviceGuid(peer)
            } finally {
                key.fill(0)
            }
        } finally {
            spake.destroy()
        }
    }

    private fun writePacket(output: DataOutputStream, type: Int, payload: ByteArray) {
        output.writeByte(VERSION)
        output.writeByte(type)
        output.writeInt(payload.size)
        output.write(payload)
        output.flush()
    }

    private fun readPacket(input: DataInputStream, type: Int, size: Int): ByteArray {
        val version = input.readUnsignedByte()
        val actualType = input.readUnsignedByte()
        val actualSize = input.readInt()
        if (version != VERSION || actualType != type || actualSize != size) {
            throw IOException("Unexpected wireless debugging pairing packet.")
        }
        return ByteArray(size).also(input::readFully)
    }

    private fun readDeviceGuid(peerInfo: ByteArray): String {
        val end = peerInfo.indexOf(0, startIndex = 1)
        if (peerInfo[0] != DEVICE_GUID_TYPE || end <= 1 ||
            (1 until end).any { peerInfo[it].toInt() !in 33..126 }
        ) {
            throw IOException("The pairing peer did not return a valid device identity.")
        }
        return String(peerInfo, 1, end - 1, Charsets.US_ASCII)
    }

    private fun ByteArray.indexOf(byte: Byte, startIndex: Int): Int {
        for (index in startIndex until size) {
            if (this[index] == byte) return index
        }
        return -1
    }

    // ADB uses the first 16 bytes of HKDF-SHA256 with the pairing info string.
    private fun deriveKey(sharedSecret: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(ByteArray(mac.macLength), mac.algorithm))
        val extracted = mac.doFinal(sharedSecret)
        try {
            mac.init(SecretKeySpec(extracted, mac.algorithm))
            mac.update(keyInfo)
            mac.update(1.toByte())
            val expanded = mac.doFinal()
            return try {
                expanded.copyOf(16)
            } finally {
                expanded.fill(0)
            }
        } finally {
            extracted.fill(0)
        }
    }

    // Each ADB pairing direction starts at sequence zero and exchanges one PeerInfo packet.
    private fun peerInfoCipher(mode: Int, key: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BYTES * 8, ByteArray(12)))
        }
}
