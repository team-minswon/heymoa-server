package com.heymoa.note.infra.persistence

import com.heymoa.note.domain.Agenda
import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.OrderColumn
import jakarta.persistence.Table
import org.hibernate.annotations.Fetch
import org.hibernate.annotations.FetchMode

@Entity
@Table(name = "note_agenda_sentences")
class NoteAgendaSentenceEntity private constructor(
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val section: Section,
    @Column(columnDefinition = "text", nullable = false, updatable = false)
    val text: String,
    @ElementCollection(fetch = FetchType.EAGER)
    @Fetch(FetchMode.SUBSELECT)
    @CollectionTable(name = "note_agenda_sentence_proposals", joinColumns = [JoinColumn(name = "sentence_id")])
    @OrderColumn(name = "ordinal")
    @Column(name = "proposal_id", length = 13, nullable = false)
    val proposalIds: List<String>,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null

    enum class Section { DESCRIPTION, CONCLUSION, OPEN_ITEM }

    fun toDomain() = Agenda.Sentence(text, proposalIds.toList())

    companion object {
        fun from(section: Section, sentence: Agenda.Sentence) =
            NoteAgendaSentenceEntity(section, sentence.text, sentence.proposalIds.toMutableList())
    }
}
