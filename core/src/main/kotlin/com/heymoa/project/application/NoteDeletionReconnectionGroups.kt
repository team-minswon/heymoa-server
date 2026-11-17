package com.heymoa.project.application

import com.heymoa.analysis.application.dto.EndedMeeting
import com.heymoa.project.application.dto.NoteDeletionReconnectionInput.Group
import com.heymoa.project.application.dto.NoteDeletionReconnectionInput.Scope
import com.heymoa.project.application.dto.ProjectMeetingLinks
import io.hypersistence.tsid.TSID
import java.time.Instant

object NoteDeletionReconnectionGroups {
    fun collect(deleted: EndedMeeting, meetings: List<EndedMeeting>, links: ProjectMeetingLinks): List<Group> {
        val parent = mutableMapOf<String, String>()
        fun root(key: String): String {
            val next = parent.getOrPut(key) { key }
            if (next == key) return key
            return root(next).also { parent[key] = it }
        }
        fun union(a: String, b: String) {
            parent[root(b)] = root(a)
        }
        deleted.agendas.forEach { agenda ->
            val key = "a:" + agenda.id
            root(key)
            agenda.proposalIds.forEach { union(key, "p:" + it) }
        }
        data class End(val key: String, val noteId: String, val proposalId: String?, val agendaId: String?)
        val before = mutableListOf<End>()
        val after = mutableListOf<End>()
        val byId = meetings.associateBy { it.noteId }
        fun add(
            ends: MutableList<End>,
            key: String,
            noteId: String?,
            proposalId: String?,
            agendaId: String?,
            inOrder: (Instant) -> Boolean,
        ) {
            if (noteId == null || noteId == deleted.noteId) return
            val meeting = byId[noteId] ?: return
            if (!inOrder(meeting.startedAt)) return
            ends.add(End(root(key), noteId, proposalId, agendaId))
        }
        fun addPredecessor(key: String, noteId: String?, proposalId: String?, agendaId: String?) =
            add(before, key, noteId, proposalId, agendaId) { it.isBefore(deleted.startedAt) }
        fun addSuccessor(key: String, noteId: String?, proposalId: String?, agendaId: String?) =
            add(after, key, noteId, proposalId, agendaId) { it.isAfter(deleted.startedAt) }
        (links.meetingLinks + links.conflicts).forEach { link ->
            if (link.source.noteId == deleted.noteId) {
                addPredecessor("p:" + link.source.proposalId, link.target.noteId, link.target.proposalId, null)
            }
            if (link.target.noteId == deleted.noteId) {
                addSuccessor("p:" + link.target.proposalId, link.source.noteId, link.source.proposalId, null)
            }
        }
        links.agendaLinks.forEach { link ->
            if (link.source.noteId == deleted.noteId) {
                addPredecessor("a:" + link.source.agendaId, link.target.noteId, null, link.target.agendaId)
            }
            if (link.target.noteId == deleted.noteId) {
                addSuccessor("a:" + link.target.agendaId, link.source.noteId, null, link.source.agendaId)
            }
        }
        val owner = mutableMapOf<String, String>()
        (before + after).forEach { end ->
            val identities = listOfNotNull(
                end.proposalId?.let { end.noteId + ":p:" + it },
                end.agendaId?.let { end.noteId + ":a:" + it },
            ) + byId[end.noteId]?.agendas.orEmpty().filter { end.proposalId in it.proposalIds }
                .map { end.noteId + ":a:" + it.id }
            identities.forEach { identity ->
                owner.putIfAbsent(identity, end.key)?.let { previous -> union(previous, end.key) }
            }
        }
        fun scopes(ends: List<End>): List<Scope> = ends.groupBy { it.noteId }.toSortedMap().map { (id, items) ->
            Scope(
                id,
                items.mapNotNull {
                    it.proposalId
                }.distinct().sorted(),
                items.mapNotNull { it.agendaId }.distinct().sorted(),
            )
        }
        return (before + after).map { root(it.key) }.distinct().sorted().mapNotNull { key ->
            val predecessors = scopes(before.filter { root(it.key) == key })
            val successors = scopes(after.filter { root(it.key) == key })
            if (predecessors.isEmpty() || successors.isEmpty()) {
                null
            } else {
                Group(TSID.Factory.getTsid().toString(), predecessors, successors)
            }
        }
    }
}
