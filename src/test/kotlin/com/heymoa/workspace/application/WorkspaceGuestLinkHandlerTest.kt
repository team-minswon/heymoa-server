package com.heymoa.workspace.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.workspace.application.dto.GuestLinkPlanProjection
import com.heymoa.workspace.domain.WorkspaceGuest
import com.heymoa.workspace.domain.WorkspaceMember
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verifyOrder

private const val WORKSPACE_ID = "0HZX2K7M9Q4AW"
private const val ACTOR_ID = "0HZX2K7M9Q4AC"
private const val GUEST_ID = "0HZX2K7M9Q4AR"
private const val TARGET_ID = "0HZX2K7M9Q4AT"
private const val NOTE_B = "0HZX2K7M9Q4BB"
private const val NOTE_A = "0HZX2K7M9Q4AA"

/**
 * **락 순서만 본다.** 값 검증은 [LinkWorkspaceGuestServiceIT]가 진짜 Postgres에서 한다.
 *
 * 연동은 `회의 → 임시 참여자` 로 잠가야 한다. 반대로 잡으면 임시 참여자 전체 교체와 엇갈린다 —
 * 저쪽은 노트를 잠그고 그다음 이 행을 기다린다(`ReplaceNoteGuestParticipantsService`).
 * **`guestIds=[]` 로 빼기만 해도 재현된다.**
 *
 * **데드락 자체는 IT로 못 본다.** 두 락 사이의 창이 마이크로초라 재현하려면 운영 코드에 테스트
 * 훅이 있어야 하고, 없이 쓴 IT는 순서를 뒤집어도 초록이었다 — 규칙이 금하는 「실패할 수 없는
 * 테스트」다. 그래서 데드락 대신 **그것을 막는 순서**를 여기서 못 박는다.
 */
class WorkspaceGuestLinkHandlerTest :
    DescribeSpec({
        lateinit var accessHandler: WorkspaceAccessHandler
        lateinit var memberRepository: WorkspaceMemberRepository
        lateinit var guestRepository: WorkspaceGuestRepository
        lateinit var queryDao: WorkspaceGuestLinkQueryDao
        lateinit var noteRepository: NoteRepository
        lateinit var handler: WorkspaceGuestLinkHandler

        beforeEach {
            accessHandler = mockk(relaxed = true)
            memberRepository = mockk()
            guestRepository = mockk()
            queryDao = mockk()
            noteRepository = mockk(relaxed = true)
            handler = WorkspaceGuestLinkHandler(
                accessHandler,
                memberRepository,
                guestRepository,
                queryDao,
                noteRepository,
            )

            val guest = mockk<WorkspaceGuest>()
            every { guest.workspaceId } returns WORKSPACE_ID
            every { guestRepository.findById(GUEST_ID) } returns guest
            every { guestRepository.findByIdForUpdate(GUEST_ID) } returns guest
            every { memberRepository.findByWorkspaceIdAndUserId(WORKSPACE_ID, TARGET_ID) } returns
                mockk<WorkspaceMember>()
            // 회의 둘을 일부러 **역순**으로 돌려준다 — 정렬이 쿼리에 있는지 보려는 것이다
            every { queryDao.findLinkPlan(GUEST_ID, TARGET_ID) } returns
                listOf(planOf(NOTE_B), planOf(NOTE_A))
        }

        describe("실행 경로") {
            it("임시 참여자보다 회의를 먼저 잠근다") {
                handler.plan(WORKSPACE_ID, ACTOR_ID, GUEST_ID, TARGET_ID, lockGuest = true)

                // **횟수까지 못 박는다.** `verifyOrder` 는 사이에 낀 호출을 허용해서, 앞에
                // 락을 하나 더 잡아도 뒤의 것으로 순서가 맞아 통과한다 — 실제로 그랬다.
                io.mockk.verify(exactly = 1) { guestRepository.findByIdForUpdate(GUEST_ID) }
                io.mockk.verify(exactly = 1) { noteRepository.findAllByIdInForUpdate(any()) }
                verifyOrder {
                    noteRepository.findAllByIdInForUpdate(any())
                    guestRepository.findByIdForUpdate(GUEST_ID)
                }
            }

            // 잠그기 전 판정은 창을 지난 값이다. 잠근 뒤 다시 읽어야 잠근 의미가 있다
            it("잠근 뒤에 다시 판정한다") {
                handler.plan(WORKSPACE_ID, ACTOR_ID, GUEST_ID, TARGET_ID, lockGuest = true)

                verifyOrder {
                    queryDao.findLinkPlan(GUEST_ID, TARGET_ID)
                    guestRepository.findByIdForUpdate(GUEST_ID)
                    queryDao.findLinkPlan(GUEST_ID, TARGET_ID)
                }
            }
        }

        describe("미리보기") {
            // 아무것도 안 지우므로 잠글 이유가 없고, `readOnly` 라 잠글 수도 없다
            it("아무것도 안 잠근다") {
                handler.plan(WORKSPACE_ID, ACTOR_ID, GUEST_ID, TARGET_ID)

                io.mockk.verify(exactly = 0) { noteRepository.findAllByIdInForUpdate(any()) }
                io.mockk.verify(exactly = 0) { guestRepository.findByIdForUpdate(any()) }
            }
        }
    })

private fun planOf(noteId: String) = GuestLinkPlanProjection(noteId, "회의", "0HZX2K7M9Q4AP", false, null)
