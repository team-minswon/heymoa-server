package com.heymoa.common.infra.persistence

import com.heymoa.note.domain.Folder
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.FolderJpaRepository
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class DomainScaffoldingIntegrationTest(
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val folderJpaRepository: FolderJpaRepository,
    private val transcriptionSessionJpaRepository: TranscriptionSessionJpaRepository,
    private val transcriptSegmentJpaRepository: TranscriptSegmentJpaRepository,
) : AbstractIntegrationTest() {

    @Test
    fun `신규 도메인 엔티티를 저장하면 13자리 TSID가 생성된다`() {
        val ids = listOf(
            workspaceJpaRepository.save(Workspace()).id,
            workspaceMemberJpaRepository.save(WorkspaceMember()).id,
            noteJpaRepository.save(Note()).id,
            folderJpaRepository.save(Folder()).id,
            transcriptionSessionJpaRepository.save(TranscriptionSession()).id,
            transcriptSegmentJpaRepository.save(TranscriptSegment()).id,
        )

        ids.forEach { it?.length shouldBe 13 }
    }
}
