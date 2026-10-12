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

/** 안건 문장 하나. 안건이 cascade·고아 제거로 함께 쓰고 지운다. 문장은 회의 뒤 요약이 통째로 바꾸므로 고쳐 쓰지 않는다. */
@Entity
@Table(name = "note_agenda_sentences")
class NoteAgendaSentenceEntity private constructor(
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val section: Section,
    @Column(columnDefinition = "text", nullable = false, updatable = false)
    val text: String,
    // 안건 목록을 읽으면 문장 근거도 늘 함께 내보낸다. 안건마다 따로 읽지 않게 한 번에 모아 읽는다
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
