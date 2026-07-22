package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.MeetingNotActiveException
import com.heymoa.agentchat.domain.NoteSharedChat
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.domain.Note
import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.application.exception.ProjectNotFoundException
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * 공유 챗 확보(findOrCreate) + 입력 잠금 획득/해제. 획득은 노트 행 락(requireNoteMemberForUpdate)으로
 * 같은 노트에 대한 경합을 직렬화하고, 이어서 챗 행 자체도 락(findByNoteIdForUpdate, PESSIMISTIC_WRITE)해
 * acquireLock을 적용한다.
 */
@Component
class NoteSharedChatLockHandler(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteSharedChatRepository: NoteSharedChatRepository,
    private val projectRepository: ProjectRepository,
) {
    /**
     * 조회 경로용 챗 확보. 폴링이 대부분인 정상 경로(챗 존재)에서는 노트 행 락을 잡지 않고,
     * 생성이 필요할 때만 락을 잡아 acquire와 서로 직렬화한다.
     */
    @Transactional
    fun findOrCreateFor(userId: String, noteId: String): NoteSharedChat = noteSharedChatRepository.findByNoteId(noteId)
        ?: findOrCreate(noteAccessHandler.requireNoteMemberForUpdate(userId, noteId))

    /**
     * 스트림을 열기 전 잠금 가용성 선검사. 획득과 같은 도메인 판정(requireAcquirableAt)을 쓰므로
     * 선검사와 실제 획득의 결과가 어긋나지 않는다. 챗이 아직 없으면 잠금도 없다.
     */
    @Transactional(readOnly = true)
    fun requireAcquirable(noteId: String) {
        noteSharedChatRepository.findByNoteId(noteId)?.requireAcquirableAt(Instant.now())
    }

    @Transactional
    fun acquire(userId: String, noteId: String): NoteSharedChat {
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
        if (!note.isMeetingActive()) throw MeetingNotActiveException("회의가 진행 중이 아닙니다.")

        val chat = findOrCreate(note)
        chat.acquireLock(userId, Instant.now(), LOCK_TTL_SECONDS)
        return chat
    }

    /**
     * 노트의 공유 챗을 찾거나 만든다. 호출자가 먼저 노트 행 락(requireNoteMemberForUpdate)을 잡은 상태여야
     * 동시 생성이 직렬화되어 uq_note_shared_chats_note 위반을 피한다.
     * 격리 수준 READ COMMITTED 전제 — 락 획득 후 재조회해야 먼저 커밋한 쪽이 만든 챗이 보인다.
     * REPEATABLE READ 이상이면 트랜잭션 스냅샷 탓에 재조회가 여전히 null이라 이 방식이 깨진다.
     * MANDATORY — 트랜잭션 밖에서 호출하면 행 락이 문장 종료와 함께 풀려 unique 위반 레이스가
     * 조용히 부활하므로, 그 경우를 런타임에 실패시킨다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun findOrCreate(note: Note): NoteSharedChat {
        val noteId = requireNotNull(note.id)
        return noteSharedChatRepository.findByNoteIdForUpdate(noteId)
            ?: noteSharedChatRepository.save(
                NoteSharedChat.create(
                    noteId,
                    projectRepository.findById(note.projectId)?.workspaceId ?: throw ProjectNotFoundException(),
                ),
            )
    }

    /**
     * 자신이 획득한 세대(acquire가 돌려준 만료 시각)일 때만 해제한다.
     * 획득과 같은 행 락으로 읽어야 한다. 일반 조회면 재획득 트랜잭션과 직렬화되지 않아, 이전 소유자 상태를
     * 읽은 뒤 상대가 커밋한 새 잠금을 이 flush가 null로 덮어쓰는 lost update가 생긴다.
     */
    @Transactional
    fun release(chatId: String, userId: String, acquiredExpiresAt: Instant) {
        val chat = noteSharedChatRepository.findByIdForUpdate(chatId) ?: return
        chat.releaseLockBy(userId, acquiredExpiresAt)
    }

    companion object {
        const val LOCK_TTL_SECONDS = 300L
    }
}
