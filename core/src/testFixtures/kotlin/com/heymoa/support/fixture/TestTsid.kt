package com.heymoa.support.fixture

object TestTsid {
    fun of(name: String): String {
        var hash = -0x340d631b7bdddcdbL
        name.forEach { hash = (hash xor it.code.toLong()) * 0x100000001b3L }
        return io.hypersistence.tsid.TSID.from(hash).toString()
    }
}
