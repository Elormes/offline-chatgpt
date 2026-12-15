// Copyright 2026 The spake2-boringssl Authors
// SPDX-License-Identifier: Apache-2.0
//
// Constant-time Edwards25519 arithmetic for SPAKE2.
//
// Field and group arithmetic follow the structure of TweetNaCl (Bernstein,
// van Gastel, Janssen, Lange, Schwabe, Smetsers; public domain): field
// elements are 16 limbs of 16 bits, and every operation on secret data runs
// the same sequence of instructions and memory accesses whatever the values
// (conditional swaps and selects use masks, never branches). Only decode(),
// which handles the peer's public message, is allowed to branch, as in
// BoringSSL's x25519_ge_frombytes_vartime.

package com.trinadhthatakula.wadb.internal.spake2

import java.math.BigInteger

internal object Curve25519 {
    /** A field element mod 2^255 - 19: 16 signed limbs of (nominally) 16 bits. */
    private fun gf(): LongArray = LongArray(16)

    private fun gfOf(v: BigInteger): LongArray {
        val r = gf()
        for (i in 0 until 16) r[i] = v.shiftRight(16 * i).toLong() and 0xffff
        return r
    }

    private val P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val GF0 = gf()
    private val GF1 = gf().also { it[0] = 1 }
    private val D_BIG = BigInteger.valueOf(-121665).mod(P).multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val D = gfOf(D_BIG)
    private val D2 = gfOf(D_BIG.shiftLeft(1).mod(P))
    // BigInteger.TWO is unavailable on Android 12.
    private val SQRT_M1 = gfOf(BigInteger.valueOf(2).modPow(P.subtract(BigInteger.ONE).shiftRight(2), P))

    /** Order of the prime-order subgroup, as 32 little-endian bytes. */
    val L: ByteArray = run {
        val l = BigInteger.ONE.shiftLeft(252).add(BigInteger("27742317777372353535851937790883648493"))
        ByteArray(32) { l.shiftRight(8 * it).toInt().toByte() }
    }
    private val L_LIMBS = LongArray(32) { L[it].toLong() and 0xff }

    // ---------------------------------------------------------------- field

    private fun set(r: LongArray, a: LongArray) = a.copyInto(r)

    /** Carries each limb into the next; the top limb wraps around times 38 (2^256 = 38 mod p). */
    private fun carry(o: LongArray) {
        for (i in 0 until 16) {
            o[i] += 1L shl 16
            val c = o[i] shr 16
            if (i < 15) o[i + 1] += c - 1 else o[0] += 38 * (c - 1)
            o[i] -= c shl 16
        }
    }

    /** If b == 1, swaps p and q; if b == 0, leaves them. Constant time. */
    private fun select(p: LongArray, q: LongArray, b: Long) {
        val c = (b - 1).inv()
        for (i in 0 until 16) {
            val t = c and (p[i] xor q[i])
            p[i] = p[i] xor t
            q[i] = q[i] xor t
        }
    }

    /** Fully reduces [n] mod p and writes 32 little-endian bytes. Constant time. */
    private fun pack25519(o: ByteArray, n: LongArray) {
        val t = n.copyOf()
        val m = gf()
        carry(t)
        carry(t)
        carry(t)
        for (j in 0 until 2) {
            m[0] = t[0] - 0xffed
            for (i in 1 until 15) {
                m[i] = t[i] - 0xffff - ((m[i - 1] shr 16) and 1)
                m[i - 1] = m[i - 1] and 0xffff
            }
            m[15] = t[15] - 0x7fff - ((m[14] shr 16) and 1)
            val b = (m[15] shr 16) and 1
            m[14] = m[14] and 0xffff
            select(t, m, 1 - b)
        }
        for (i in 0 until 16) {
            o[2 * i] = (t[i] and 0xff).toByte()
            o[2 * i + 1] = ((t[i] shr 8) and 0xff).toByte()
        }
    }

    private fun unpack25519(o: LongArray, n: ByteArray) {
        for (i in 0 until 16) o[i] = (n[2 * i].toLong() and 0xff) + ((n[2 * i + 1].toLong() and 0xff) shl 8)
        o[15] = o[15] and 0x7fff
    }

    private fun parity(a: LongArray): Int {
        val d = ByteArray(32)
        pack25519(d, a)
        return d[0].toInt() and 1
    }

    private fun notEqual(a: LongArray, b: LongArray): Boolean {
        val c = ByteArray(32)
        val d = ByteArray(32)
        pack25519(c, a)
        pack25519(d, b)
        var diff = 0
        for (i in 0 until 32) diff = diff or (c[i].toInt() xor d[i].toInt())
        return diff != 0
    }

    private fun add(o: LongArray, a: LongArray, b: LongArray) {
        for (i in 0 until 16) o[i] = a[i] + b[i]
    }

    private fun sub(o: LongArray, a: LongArray, b: LongArray) {
        for (i in 0 until 16) o[i] = a[i] - b[i]
    }

    private fun mul(o: LongArray, a: LongArray, b: LongArray) {
        val t = LongArray(31)
        for (i in 0 until 16) for (j in 0 until 16) t[i + j] += a[i] * b[j]
        for (i in 0 until 15) t[i] += 38 * t[i + 16]
        for (i in 0 until 16) o[i] = t[i]
        carry(o)
        carry(o)
    }

    private fun square(o: LongArray, a: LongArray) = mul(o, a, a)

    /** o = i^(p-2) = 1/i. Fixed exponent: constant time. */
    private fun invert(o: LongArray, i: LongArray) {
        val c = i.copyOf()
        for (a in 253 downTo 0) {
            square(c, c)
            if (a != 2 && a != 4) mul(c, c, i)
        }
        set(o, c)
    }

    /** o = i^((p-5)/8). Fixed exponent: constant time. */
    private fun pow2523(o: LongArray, i: LongArray) {
        val c = i.copyOf()
        for (a in 250 downTo 0) {
            square(c, c)
            if (a != 1) mul(c, c, i)
        }
        set(o, c)
    }

    // ---------------------------------------------------------------- points

    /** A point in extended coordinates (X, Y, Z, T): x = X/Z, y = Y/Z, xy = T/Z. */
    class Point internal constructor(internal val c: Array<LongArray>) {
        internal fun copy() = Point(Array(4) { c[it].copyOf() })
    }

    private fun identity() = Point(arrayOf(gf(), GF1.copyOf(), GF1.copyOf(), gf()))

    /** p = p + q (unified formula; also correct for doubling). */
    private fun addInPlace(p: Point, q: Point) {
        val a = gf(); val b = gf(); val c = gf(); val d = gf(); val t = gf()
        val e = gf(); val f = gf(); val g = gf(); val h = gf()
        val (p0, p1, p2, p3) = p.c
        val (q0, q1, q2, q3) = q.c
        sub(a, p1, p0); sub(t, q1, q0); mul(a, a, t)
        add(b, p0, p1); add(t, q0, q1); mul(b, b, t)
        mul(c, p3, q3); mul(c, c, D2)
        mul(d, p2, q2); add(d, d, d)
        sub(e, b, a); sub(f, d, c); add(g, d, c); add(h, b, a)
        mul(p0, e, f); mul(p1, h, g); mul(p2, g, f); mul(p3, e, h)
    }

    private fun conditionalSwap(p: Point, q: Point, b: Long) {
        for (i in 0 until 4) select(p.c[i], q.c[i], b)
    }

    fun add(p: Point, q: Point): Point = p.copy().also { addInPlace(it, q) }

    fun negate(p: Point): Point {
        val r = p.copy()
        sub(r.c[0], GF0, r.c[0])
        sub(r.c[3], GF0, r.c[3])
        return r
    }

    /**
     * [s]q for a 32-byte little-endian scalar (any value below 2^256).
     * Montgomery-ladder style: 256 iterations of swap/add/double/swap with
     * the swap driven by a mask. Constant time in the scalar.
     */
    fun multiply(q: Point, s: ByteArray): Point {
        require(s.size == 32)
        val p = identity()
        val qq = q.copy()
        for (i in 255 downTo 0) {
            val b = ((s[i ushr 3].toInt() ushr (i and 7)) and 1).toLong()
            conditionalSwap(p, qq, b)
            addInPlace(qq, p)
            addInPlace(p, p)
            conditionalSwap(p, qq, b)
        }
        return p
    }

    /** 32-byte encoding: y little-endian with the sign of x in the top bit. Constant time. */
    fun encode(p: Point): ByteArray {
        val zi = gf(); val tx = gf(); val ty = gf()
        invert(zi, p.c[2])
        mul(tx, p.c[0], zi)
        mul(ty, p.c[1], zi)
        val r = ByteArray(32)
        pack25519(r, ty)
        r[31] = (r[31].toInt() xor (parity(tx) shl 7)).toByte()
        return r
    }

    /**
     * Decodes a peer's (public) point, as BoringSSL's x25519_ge_frombytes_vartime.
     * Returns null if no point with that encoding is on the curve.
     */
    fun decode(bytes: ByteArray): Point? {
        require(bytes.size == 32)
        val x = gf(); val y = gf(); val z = GF1.copyOf(); val t = gf()
        val num = gf(); val den = gf(); val den2 = gf(); val den4 = gf(); val den6 = gf(); val chk = gf(); val w = gf()
        unpack25519(y, bytes)
        square(num, y)
        mul(den, num, D)
        sub(num, num, z)         // y^2 - 1
        add(den, z, den)         // d*y^2 + 1
        square(den2, den)
        square(den4, den2)
        mul(den6, den4, den2)
        mul(w, den6, num)
        mul(w, w, den)
        pow2523(w, w)
        mul(w, w, num)
        mul(w, w, den)
        mul(w, w, den)
        mul(x, w, den)
        square(chk, x); mul(chk, chk, den)
        if (notEqual(chk, num)) mul(x, x, SQRT_M1)
        square(chk, x); mul(chk, chk, den)
        if (notEqual(chk, num)) return null
        if (parity(x) != ((bytes[31].toInt() ushr 7) and 1)) sub(x, GF0, x)
        mul(t, x, y)
        return Point(arrayOf(x, y, z, t))
    }

    /** The base point B (y = 4/5). */
    val BASE: Point = decode(ByteArray(32) { if (it == 0) 0x58 else 0x66 }) ?: error("base point")

    // ---------------------------------------------------------------- scalars

    /** A 64-byte little-endian integer mod L, as 32 bytes. Constant time. */
    fun reduce(bytes64: ByteArray): ByteArray {
        require(bytes64.size == 64)
        val x = LongArray(64) { bytes64[it].toLong() and 0xff }
        for (i in 63 downTo 32) {
            var carry = 0L
            var j = i - 32
            while (j < i - 12) {
                x[j] += carry - 16 * x[i] * L_LIMBS[j - (i - 32)]
                carry = (x[j] + 128) shr 8
                x[j] -= carry shl 8
                j++
            }
            x[j] += carry
            x[i] = 0
        }
        var carry = 0L
        for (j in 0 until 32) {
            x[j] += carry - (x[31] shr 4) * L_LIMBS[j]
            carry = x[j] shr 8
            x[j] = x[j] and 255
        }
        for (j in 0 until 32) x[j] -= carry * L_LIMBS[j]
        val r = ByteArray(32)
        for (i in 0 until 32) {
            x[i + 1] += x[i] shr 8
            r[i] = (x[i] and 255).toByte()
        }
        return r
    }

    /** n * 8 for a 32-byte little-endian scalar (BoringSSL's left_shift_3). */
    fun timesEight(n: ByteArray): ByteArray {
        val r = ByteArray(32)
        var carry = 0
        for (i in 0 until 32) {
            val v = n[i].toInt() and 0xff
            r[i] = ((v shl 3) or carry).toByte()
            carry = v ushr 5
        }
        return r
    }

    /** dest = dest + (src if mask is all ones, 0 if mask is 0); 32-byte little endian. Constant time. */
    fun addIf(dest: ByteArray, src: ByteArray, mask: Int) {
        var carry = 0
        for (i in 0 until 32) {
            val s = dest[i].toInt().and(0xff) + (src[i].toInt().and(0xff) and mask) + carry
            dest[i] = s.toByte()
            carry = s ushr 8
        }
    }
}
