package com.heymoa.workspace.application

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

class WorkspaceGuestLinkHandlerTest :
    DescribeSpec({
        lateinit var accessHandler: WorkspaceAccessHandler
        lateinit var memberRepository: WorkspaceMemberRepository
        lateinit var guestRepository: WorkspaceGuestRepository
        lateinit var queryDao: WorkspaceGuestLinkQueryDao
        lateinit var noteRepository: GuestLinkNotePort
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
            every { queryDao.findLinkPlan(GUEST_ID, TARGET_ID) } returns
                listOf(planOf(NOTE_B), planOf(NOTE_A))
        }

        describe("실행 경로") {
            it("임시 참여자보다 회의를 먼저 잠근다") {
                handler.plan(WORKSPACE_ID, ACTOR_ID, GUEST_ID, TARGET_ID, lockGuest = true)

                io.mockk.verify(exactly = 1) { guestRepository.findByIdForUpdate(GUEST_ID) }
                io.mockk.verify(exactly = 1) { noteRepository.lockNotes(any()) }
                verifyOrder {
                    noteRepository.lockNotes(any())
                    guestRepository.findByIdForUpdate(GUEST_ID)
                }
            }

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
            it("아무것도 안 잠근다") {
                handler.plan(WORKSPACE_ID, ACTOR_ID, GUEST_ID, TARGET_ID)

                io.mockk.verify(exactly = 0) { noteRepository.lockNotes(any()) }
                io.mockk.verify(exactly = 0) { guestRepository.findByIdForUpdate(any()) }
            }
        }
    })

private fun planOf(noteId: String) = GuestLinkPlanProjection(noteId, "회의", "0HZX2K7M9Q4AP", false, null)
