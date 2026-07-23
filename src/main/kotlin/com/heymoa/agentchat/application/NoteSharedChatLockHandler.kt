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
     * 중계 도중 회의가 끝나거나 멈추지 않았는지 재확인한다. 획득 시점 검증만으로는 부족하다 —
     * 스트림이 도는 동안 시작자가 회의를 종료하면 종료된 회의에 메시지가 기록된다.
     */
    @Transactional(readOnly = true)
    fun requireMeetingStillActive(userId: String, noteId: String) {
        if (!noteAccessHandler.requireNoteMember(userId, noteId).isMeetingActive()) {
            throw MeetingNotActiveException("회의가 진행 중이 아닙니다.")
        }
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

    /**
     * TTL을 넘겨 지속되는 스트림의 만료를 미루고 갱신된 세대를 돌려준다. 갱신하지 못했으면
     * (챗 유실이나 세대 불일치 — 이미 만료돼 남이 가져갔다는 뜻) null을 돌려준다. 이 실패를
     * 감추면 잠금을 잃은 중계가 계속 돌아 두 중계가 같은 히스토리에 동시에 기록한다.
     * 해제와 같은 행 락으로 읽는다 — 일반 조회면 재획득 트랜잭션과 직렬화되지 않아 남의 잠금을
     * 이 flush가 연장해버리는 lost update가 생긴다.
     */
    @Transactional
    fun renew(chatId: String, userId: String, acquiredExpiresAt: Instant): Instant? {
        val chat = noteSharedChatRepository.findByIdForUpdate(chatId) ?: return null
        return chat.renewLockBy(userId, acquiredExpiresAt, Instant.now(), LOCK_TTL_SECONDS)
    }

    companion object {
        const val LOCK_TTL_SECONDS = 300L

        /** 갱신 주기(TTL의 1/5). 이벤트마다 쓰지 않도록 중계 쪽에서 이 간격으로 스로틀한다. */
        const val LOCK_RENEW_INTERVAL_SECONDS = 60L
    }
}
