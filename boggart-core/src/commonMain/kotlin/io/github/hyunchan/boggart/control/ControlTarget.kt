package io.github.hyunchan.boggart.control

import io.github.hyunchan.boggart.PercentEncoding

/** 요청 대상(`/path?query`)을 디코딩된 경로 세그먼트와 쿼리로 나눈다. UTF-8 퍼센트 디코딩은 [PercentEncoding]이 한다. */
internal object ControlTarget {
    fun parse(target: String): Pair<List<String>, Map<String, String>> {
        val withoutFragment = target.substringBefore('#')
        val path = withoutFragment.substringBefore('?')
        val rawQuery = withoutFragment.substringAfter('?', missingDelimiterValue = "")
        val segments = path.split('/').filter { it.isNotEmpty() }.map { decode(it, plusIsSpace = false) }
        val query = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val name = decode(pair.substringBefore('='), plusIsSpace = true)
            val value = decode(pair.substringAfter('=', missingDelimiterValue = ""), plusIsSpace = true)
            if (name in query) throw ControlException(400, "BAD_REQUEST", "Query parameter '$name' is given more than once")
            query[name] = value
        }
        return segments to query
    }

    /** 경로 세그먼트·쿼리 값으로 쓸 수 있게 비예약 문자(RFC 3986) 밖의 바이트를 모두 %XX로 바꾼다. */
    fun encode(text: String): String = PercentEncoding.encode(text)

    /** 깨진 %XX는 400으로 거절한다. 원격 제어 요청은 클라이언트가 만든 것이라 고쳐 보내게 한다. */
    fun decode(text: String, plusIsSpace: Boolean): String = PercentEncoding.decode(text, plusIsSpace, lenient = false)
        ?: throw ControlException(400, "BAD_REQUEST", "Malformed percent-encoding in '$text'")
}
