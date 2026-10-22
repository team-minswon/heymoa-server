package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteParticipantInfo
import com.heymoa.note.application.dto.ReplaceNoteParticipantsCommand
import com.heymoa.note.application.exception.NotWorkspaceMemberException
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.shared.domain.ProjectView
import com.heymoa.workspace.application.WorkspaceMemberQueryDao
import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import java.time.Instant

private const val WORKSPACE_ID = "0HZX2K7M9Q4AA"
private const val NOTE_ID = "0HZX2K7M9Q4AB"
private const val CALLER_ID = "0HZX2K7M9Q4AC"
private const val MEMBER_ID = "0HZX2K7M9Q4AD"
private const val PARTICIPANT_ID = "0HZX2K7M9Q4AP"
private const val OUTSIDER_ID = "0HZX2K7M9Q4AE"

private fun member(userId: String) = WorkspaceMemberProjection(
    userId,
    "이름",
    "$userId@example.com",
    null,
    WorkspaceMemberRole.MEMBER,
    Instant.parse("2026-07-13T00:00:00Z"),
)

class ReplaceNoteParticipantsServiceTest :
    DescribeSpec({
        lateinit var accessHandler: NoteAccessHandler
        lateinit var participantHandler: NoteParticipantHandler
        lateinit var participantRepository: NoteParticipantRepository
        lateinit var memberQueryDao: WorkspaceMemberQueryDao
        lateinit var service: ReplaceNoteParticipantsService

        fun currentIs(vararg userIds: String) {
            every { participantRepository.findAllByNoteId(NOTE_ID) } returns
                userIds.map { NoteParticipant.member(NOTE_ID, it) }
        }

        beforeEach {
            accessHandler = mockk()
            participantHandler = mockk()
            participantRepository = mockk(relaxed = true)
            memberQueryDao = mockk()
            service = ReplaceNoteParticipantsService(
                accessHandler,
                participantHandler,
                participantRepository,
                memberQueryDao,
                mockk(relaxed = true),
            )
            val project =
                ProjectView(id = "0HZX2K7M9Q4AB", workspaceId = WORKSPACE_ID, name = "프로젝트", approvalVersion = 0)
            every { accessHandler.requireNoteProjectForUpdate(CALLER_ID, NOTE_ID) } returns project
            every { memberQueryDao.findAllByWorkspaceId(WORKSPACE_ID) } returns
                listOf(member(CALLER_ID), member(MEMBER_ID))
            every { participantHandler.resolve(NOTE_ID) } returns emptyList()
            currentIs()
        }

        describe("참여자를 교체하면") {
            // **이 세 개가 APP-480 의 회귀 방어다.** 남는 사람의 참여 기록 행을 지우면
            // speaker_assignments 가 ON DELETE CASCADE 로 함께 사라져 화자 매핑이 풀린다.
            it("이미 있는 사람은 건드리지 않고 새로 들어온 사람만 넣는다") {
                currentIs(MEMBER_ID)
                val saved = slot<List<NoteParticipant>>()
                every { participantRepository.saveAll(capture(saved)) } returns emptyList()

                service(ReplaceNoteParticipantsCommand(CALLER_ID, NOTE_ID, listOf(MEMBER_ID, CALLER_ID)))

                saved.captured.map { it.userId } shouldBe listOf(CALLER_ID)
                verify(exactly = 0) { participantRepository.deleteAllByNoteIdAndUserIdIn(any(), any()) }
            }

            it("빠진 사람의 행만 지우고 남는 사람은 건드리지 않는다") {
                currentIs(MEMBER_ID, CALLER_ID)

                service(ReplaceNoteParticipantsCommand(CALLER_ID, NOTE_ID, listOf(MEMBER_ID)))

                verify(exactly = 1) { participantRepository.deleteAllByNoteIdAndUserIdIn(NOTE_ID, setOf(CALLER_ID)) }
                verify(exactly = 0) { participantRepository.saveAll(any()) }
            }

            it("목록이 그대로면 아무 행도 지우거나 넣지 않는다") {
                currentIs(MEMBER_ID, CALLER_ID)

                service(ReplaceNoteParticipantsCommand(CALLER_ID, NOTE_ID, listOf(CALLER_ID, MEMBER_ID)))

                verify(exactly = 0) { participantRepository.deleteAllByNoteIdAndUserIdIn(any(), any()) }
                verify(exactly = 0) { participantRepository.saveAll(any()) }
            }

            it("한 명을 빼고 한 명을 넣으면 각각 그 사람만 대상으로 부른다") {
                currentIs(MEMBER_ID)
                val saved = slot<List<NoteParticipant>>()
                every { participantRepository.saveAll(capture(saved)) } returns emptyList()

                service(ReplaceNoteParticipantsCommand(CALLER_ID, NOTE_ID, listOf(CALLER_ID)))

                saved.captured.map { it.userId } shouldBe listOf(CALLER_ID)
                verify(exactly = 1) { participantRepository.deleteAllByNoteIdAndUserIdIn(NOTE_ID, setOf(MEMBER_ID)) }
            }

            it("요청한 목록을 그대로 돌려준다") {
                every { participantHandler.resolve(NOTE_ID) } returns listOf(
                    NoteParticipantInfo(
                        participantId = PARTICIPANT_ID,
                        userId = MEMBER_ID,
                        guestId = null,
                        name = "이름",
                        email = "a@example.com",
                        image = null,
                    ),
                )

                val result = service(ReplaceNoteParticipantsCommand(CALLER_ID, NOTE_ID, listOf(MEMBER_ID)))

                result.map { it.userId } shouldBe listOf(MEMBER_ID)
            }

            it("중복 userId를 하나로 접는다") {
                val saved = slot<List<NoteParticipant>>()
                every { participantRepository.saveAll(capture(saved)) } returns emptyList()

                service(ReplaceNoteParticipantsCommand(CALLER_ID, NOTE_ID, listOf(MEMBER_ID, MEMBER_ID)))

                saved.captured.map { it.userId } shouldBe listOf(MEMBER_ID)
            }

            it("빈 목록이면 전원을 지운다") {
                currentIs(MEMBER_ID, CALLER_ID)

                val result = service(ReplaceNoteParticipantsCommand(CALLER_ID, NOTE_ID, emptyList()))

                result shouldBe emptyList()
                verify(exactly = 1) {
                    participantRepository.deleteAllByNoteIdAndUserIdIn(NOTE_ID, setOf(MEMBER_ID, CALLER_ID))
                }
                verify(exactly = 0) { participantRepository.saveAll(any()) }
            }

            it("워크스페이스 멤버가 아닌 유저가 섞이면 아무것도 지우지 않고 거절한다") {
                currentIs(MEMBER_ID)

                shouldThrow<NotWorkspaceMemberException> {
                    service(ReplaceNoteParticipantsCommand(CALLER_ID, NOTE_ID, listOf(MEMBER_ID, OUTSIDER_ID)))
                }

                verify(exactly = 0) { participantRepository.deleteAllByNoteIdAndUserIdIn(any(), any()) }
                verify(exactly = 0) { participantRepository.saveAll(any()) }
            }
        }
    })
