package com.heymoa.note.domain

class ParticipantReplacement(private val requested: Set<String>, private val current: Set<String>) {
    val added: Set<String> = requested - current
    val removed: Set<String> = current - requested

    fun isStale(expected: Set<String>?): Boolean = expected != null && expected != current && requested != current

    fun notAllowed(memberIds: Set<String>): List<String> {
        val allowed = memberIds + current
        return requested.filterNot { it in allowed }
    }
}
