package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ContextClassificationSnapshot
import com.heymoa.note.application.exception.NoteNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class GetContextClassificationSnapshotService(
    private val queryDao: ContextClassificationQueryDao,
    private val rangeValidator: ContextSnapshotRangeValidator,
    private val keyCalculator: ContextSnapshotKeyCalculator,
) {
    operator fun invoke(
        noteId: String,
        afterSequence: Long,
        toSequence: Long,
        contextFromSequence: Long?,
    ): ContextClassificationSnapshot {
        val material = queryDao.readSnapshot(noteId, afterSequence, toSequence, contextFromSequence)
            ?: throw NoteNotFoundException()
        rangeValidator(afterSequence, toSequence, contextFromSequence, material.contextWindow, material.batch)
        return ContextClassificationSnapshot(keyCalculator(material), material)
    }
}
