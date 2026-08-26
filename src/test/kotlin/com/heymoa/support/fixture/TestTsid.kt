package com.heymoa.support.fixture

/**
 * 테스트가 읽히는 이름(`"resolve-run"`)을 유지하면서 TSID 13자 계약을 지킨다.
 *
 * `runKey`가 TSID가 된 뒤로 테스트마다 의미 없는 13자를 손으로 적게 됐고, 그러면 어느 run이
 * 어느 시나리오인지 읽어서 알 수 없다. 같은 이름은 항상 같은 값을 주므로 멱등 재전송 검증이
 * 그대로 성립한다.
 */
object TestTsid {
    /** Crockford base32 — I·L·O·U를 뺀 32자. 계약의 `^[0-9A-HJKMNP-TV-Z]{13}$`와 같은 집합이다. */
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    fun of(name: String): String {
        var hash = -0x340d631b7bdddcdbL
        name.forEach { hash = (hash xor it.code.toLong()) * 0x100000001b3L }
        return buildString {
            repeat(13) { position ->
                append(ALPHABET[(hash ushr (position % 12 * 5) and 0x1FL).toInt()])
                if (position % 4 == 3) hash = hash * 6364136223846793005L + 1442695040888963407L
            }
        }
    }
}
