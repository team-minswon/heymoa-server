package com.heymoa.project.application

import com.heymoa.analysis.application.dto.EndedMeeting
import com.heymoa.project.application.dto.NoteDeletionReconnectionInput.Group
import com.heymoa.project.application.dto.NoteDeletionReconnectionInput.Scope
import com.heymoa.project.application.dto.ProjectMeetingLinks
import io.hypersistence.tsid.TSID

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
        fun add(key: String, noteId: String?, proposalId: String?, agendaId: String?, preceding: Boolean) {
            if (noteId == null || noteId == deleted.noteId) return
            val meeting = byId[noteId] ?: return
            if (preceding && !meeting.startedAt.isBefore(deleted.startedAt)) return
            if (!preceding && !meeting.startedAt.isAfter(deleted.startedAt)) return
            (if (preceding) before else after).add(End(root(key), noteId, proposalId, agendaId))
        }
        (links.meetingLinks + links.conflicts).forEach { link ->
            if (link.source.noteId == deleted.noteId) {
                add("p:" + link.source.proposalId, link.target.noteId, link.target.proposalId, null, true)
            }
            if (link.target.noteId == deleted.noteId) {
                add("p:" + link.target.proposalId, link.source.noteId, link.source.proposalId, null, false)
            }
        }
        links.agendaLinks.forEach { link ->
            if (link.source.noteId == deleted.noteId) {
                add("a:" + link.source.agendaId, link.target.noteId, null, link.target.agendaId, true)
            }
            if (link.target.noteId == deleted.noteId) {
                add("a:" + link.target.agendaId, link.source.noteId, null, link.source.agendaId, false)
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
