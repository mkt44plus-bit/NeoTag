package com.neotag.nfc.util

object Hex {
    fun bytesToHex(b: ByteArray?): String {
        if (b == null) return ""
        val sb = StringBuilder(b.size * 2)
        for (x in b) sb.append(String.format("%02X", x))
        return sb.toString()
    }

    fun hexToBytes(s: String): ByteArray {
        val out = ByteArray(s.length / 2)
        for (i in out.indices) {
            out[i] = ((Character.digit(s[i * 2], 16) shl 4) + Character.digit(s[i * 2 + 1], 16)).toByte()
        }
        return out
    }

    fun isValidKey(s: String): Boolean =
        s.length == 12 && s.all { (it in '0'..'9') || (it in 'A'..'F') || (it in 'a'..'f') }
}
