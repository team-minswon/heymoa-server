package com.heymoa.analysis.application

interface SpeakerAssigneeQueryDao {
    fun effectiveParticipants(pairs: Collection<Pair<String, String>>): Map<Pair<String, String>, Set<String?>>

    fun hasUtterance(noteId: String, label: String): Boolean
}
