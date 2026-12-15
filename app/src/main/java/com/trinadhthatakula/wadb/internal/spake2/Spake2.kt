// Copyright 2026 The spake2-boringssl Authors
// SPDX-License-Identifier: Apache-2.0
//
// SPAKE2 over Edwards25519, wire-compatible with BoringSSL's SPAKE2_*
// functions (crypto/curve25519/spake25519.cc, Copyright 2016 The BoringSSL
// Authors, Apache-2.0) and therefore with Android's ADB wireless pairing.
// See NOTICE.

package com.trinadhthatakula.wadb.internal.spake2

import java.security.MessageDigest
import java.security.SecureRandom

/** Which side of the exchange this context is. The two sides must use different roles. */
internal enum class Spake2Role { ALICE, BOB }

/**
 * One SPAKE2 exchange, compatible with BoringSSL.
 *
 * ```
 * val alice = Spake2Context(Spake2Role.ALICE, "alice".toByteArray(), "bob".toByteArray())
 * val bob = Spake2Context(Spake2Role.BOB, "bob".toByteArray(), "alice".toByteArray())
 * val aliceMsg = alice.generateMessage(password)   // send to Bob
 * val bobMsg = bob.generateMessage(password)       // send to Alice
 * val aliceKey = alice.processMessage(bobMsg)      // 64 bytes
 * val bobKey = bob.processMessage(aliceMsg)        // equal to aliceKey iff the passwords match
 * ```
 *
 * A context is single use: call [generateMessage] once, then [processMessage] once.
 */
internal class Spake2Context @JvmOverloads constructor(
    private val role: Spake2Role,
    myName: ByteArray,
    theirName: ByteArray,
    private val random: SecureRandom = SecureRandom(),
) {
    private val myName = myName.copyOf()
    private val theirName = theirName.copyOf()

    private enum class State { INIT, MSG_GENERATED, KEY_GENERATED, DESTROYED }

    private var state = State.INIT
    // Secret scalars as 32 little-endian bytes; all arithmetic on them is
    // constant time (see Curve25519).
    private var privateKey = ByteArray(32)
    private var passwordScalar = ByteArray(32)
    private var passwordHash = ByteArray(0)
    private var myMessage = ByteArray(0)

    /**
     * Compatibility switch matching BoringSSL's `disable_password_scalar_hack`.
     * Leave false (the default, as in BoringSSL and Android).
     */
    var disablePasswordScalarHack: Boolean = false

    /** Returns this side's 32-byte message. [password] must be the same bytes on both sides. */
    fun generateMessage(password: ByteArray): ByteArray {
        check(state == State.INIT) { "generateMessage can only be called once" }

        // Ephemeral scalar: 64 random bytes reduced mod L, times the cofactor 8.
        val seed = ByteArray(64).also(random::nextBytes)
        privateKey = Curve25519.timesEight(Curve25519.reduce(seed))
        seed.fill(0)

        val pub = Curve25519.multiply(Curve25519.BASE, privateKey)

        // mask = h(password) * (M for Alice, N for Bob).
        passwordHash = sha512(password)
        val ps = Curve25519.reduce(passwordHash)
        if (!disablePasswordScalarHack) {
            // As BoringSSL: add L, 2L, 4L depending on the low three bits so the
            // scalar becomes a multiple of eight (BoringSSL explains why). The
            // bits are secret, so this uses masks, not branches.
            var order = Curve25519.L.copyOf()
            for (bit in 0..2) {
                val mask = -((ps[0].toInt() ushr bit) and 1) // all ones if the bit is set
                Curve25519.addIf(ps, order, mask)
                order = doubled(order)
            }
        }
        passwordScalar = ps

        val mask = Curve25519.multiply(if (role == Spake2Role.ALICE) M else N, passwordScalar)
        myMessage = Curve25519.encode(Curve25519.add(pub, mask))
        state = State.MSG_GENERATED
        return myMessage.copyOf()
    }

    /**
     * Processes the other side's 32-byte message and returns the 64-byte key.
     * Both sides get the same key only if they used the same password.
     *
     * @throws IllegalArgumentException if the message isn't a valid curve point.
     */
    fun processMessage(theirMessage: ByteArray): ByteArray {
        check(state == State.MSG_GENERATED) { "call generateMessage first, and processMessage only once" }
        require(theirMessage.size == 32) { "message must be 32 bytes" }
        val qStar = Curve25519.decode(theirMessage) ?: throw IllegalArgumentException("peer message is not a curve point")

        // Unmask: Q = Q* - h(password) * (N for Alice, M for Bob).
        val peersMask = Curve25519.multiply(if (role == Spake2Role.ALICE) N else M, passwordScalar)
        val q = Curve25519.add(qStar, Curve25519.negate(peersMask))
        val dhShared = Curve25519.encode(Curve25519.multiply(q, privateKey))

        val sha = MessageDigest.getInstance("SHA-512")
        if (role == Spake2Role.ALICE) {
            sha.updateWithLength(myName)
            sha.updateWithLength(theirName)
            sha.updateWithLength(myMessage)
            sha.updateWithLength(theirMessage)
        } else {
            sha.updateWithLength(theirName)
            sha.updateWithLength(myName)
            sha.updateWithLength(theirMessage)
            sha.updateWithLength(myMessage)
        }
        sha.updateWithLength(dhShared)
        sha.updateWithLength(passwordHash)
        state = State.KEY_GENERATED
        val result = sha.digest()
        dhShared.fill(0)
        return result
    }

    /** Tely addition: erase the exchange material when Kadb closes its pairing context. */
    fun destroy() {
        privateKey.fill(0)
        passwordScalar.fill(0)
        passwordHash.fill(0)
        myMessage.fill(0)
        myName.fill(0)
        theirName.fill(0)
        state = State.DESTROYED
    }

    private fun MessageDigest.updateWithLength(data: ByteArray) {
        val len = ByteArray(8)
        var l = data.size.toLong()
        for (i in 0 until 8) {
            len[i] = (l and 0xff).toByte()
            l = l ushr 8
        }
        update(len)
        update(data)
    }

    private fun sha512(data: ByteArray) = MessageDigest.getInstance("SHA-512").digest(data)

    /** 2n for a 32-byte little-endian value (public data: the order L). */
    private fun doubled(n: ByteArray): ByteArray {
        val r = ByteArray(32)
        var carry = 0
        for (i in 0 until 32) {
            val v = (n[i].toInt() and 0xff shl 1) or carry
            r[i] = v.toByte()
            carry = v ushr 8
        }
        return r
    }

    companion object {
        /** BoringSSL's SPAKE2 point M (generated from the seed "edwards25519 point generation seed (M)"). */
        private val M = Curve25519.decode(hex("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e"))!!

        /** BoringSSL's SPAKE2 point N (generated from the seed "edwards25519 point generation seed (N)"). */
        private val N = Curve25519.decode(hex("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778"))!!

        private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
