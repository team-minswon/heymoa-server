package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingItemKind

sealed interface PersistAnalysisResultCommand {
    data class Succeeded(val sections: List<Section>) : PersistAnalysisResultCommand
    data class Failed(val code: String, val message: String) : PersistAnalysisResultCommand
    data class Section(val kind: MeetingItemKind, val items: List<Item>)
    data class Item(val content: String, val evidence: List<String>, val sourceCandidates: List<Candidate>)
    data class Candidate(val candidateId: String, val revision: Long)
}
