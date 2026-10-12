package com.heymoa.proposal.application

import com.heymoa.note.application.NoteProposalReader
import com.heymoa.note.application.dto.NoteProposals
import com.heymoa.shared.domain.ProposalCloseReason
import org.springframework.stereotype.Component

/** 명제 원장의 현재 판으로 노트의 명제를 냅니다. */
@Component
class LedgerNoteProposalReader(private val proposals: ProposalQueryDao) : NoteProposalReader {
    override fun read(noteId: String): NoteProposals {
        val heads = proposals.findHeads(noteId)
        return NoteProposals(
            all = heads.map { it.key.proposalId }.toSet(),
            retracted = heads.filter {
                it.closeReason == ProposalCloseReason.RETRACTED
            }.map { it.key.proposalId }.toSet(),
        )
    }
}
