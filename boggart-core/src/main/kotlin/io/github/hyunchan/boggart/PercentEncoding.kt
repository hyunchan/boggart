package io.github.hyunchan.boggart

/** UTF-8 퍼센트 인코딩(RFC 3986). `java.net` 없이 core 어디서나 쓴다. */
internal object PercentEncoding {
    /** 비예약 문자 밖의 바이트를 모두 %XX로 바꾼다. 경로 세그먼트·쿼리 값으로 그대로 쓸 수 있다. */
    fun encode(text: String): String = buildString {
        for (byte in text.encodeToByteArray()) {
            val c = byte.toInt() and 0xFF
            if ((c < 0x80 && c.toChar().isLetterOrDigit()) || c.toChar() in "-._~") {
                append(c.toChar())
            } else {
                append('%').append(HEX[c shr 4]).append(HEX[c and 0x0F])
            }
        }
    }

    /**
     * %XX를 바이트로 바꾼 뒤 UTF-8로 읽는다. [plusIsSpace]면 `+`를 공백으로 본다(쿼리).
     * 뒤에 16진 숫자 두 개가 오지 않는 `%`는 [lenient]면 그대로 두고, 아니면 null을 돌려준다.
     */
    fun decode(text: String, plusIsSpace: Boolean, lenient: Boolean): String? {
        if ('%' !in text && !(plusIsSpace && '+' in text)) return text
        // 인코딩되지 않은 글자는 UTF-8 바이트로 두고, %XX는 바이트 하나로 바꾼 뒤 한 번에 UTF-8로 읽는다.
        val bytes = (if (plusIsSpace) text.replace('+', ' ') else text).encodeToByteArray()
        val out = ByteArray(bytes.size)
        var size = 0
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i]
            val high = if (b == PERCENT && i + 2 < bytes.size) hexValue(bytes[i + 1]) else -1
            val low = if (high >= 0) hexValue(bytes[i + 2]) else -1
            when {
                low >= 0 -> {
                    out[size++] = (high shl 4 or low).toByte()
                    i += 3
                }
                b == PERCENT && !lenient -> return null
                else -> {
                    out[size++] = b
                    i++
                }
            }
        }
        return out.decodeToString(0, size)
    }

    private fun hexValue(byte: Byte): Int = when (val c = byte.toInt().toChar()) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    private const val PERCENT = '%'.code.toByte()
    private const val HEX = "0123456789ABCDEF"
}
