package com.heymoa.eventstream.application

import com.heymoa.support.RepoLayout
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe

/**
 * 목록·알림·멤버십 힌트의 **원천 목록**이다 (APP-1343). 원천 하나가 힌트를 빠뜨리면 web 이 그 목록의 폴링을 줄인 순간 목록이
 * 조용히 멈춘다. 소스를 훑어 `UserEventHint.<힌트>(` 를 만드는 클래스와 힌트를 모으고 아래 표와 맞댄다. 원천을 지우거나 힌트를
 * 바꾸면 깨지고, 표에 없는 새 원천도 깨진다(표에 더하고 커밋·롤백 시험을 함께 쓴다). 커밋 뒤에만 나가는지는
 * `UserEventHintSourcesIT`·`EventListenerTimingBaselineTest` 가 본다.
 */
class UserEventHintSourceCoverageTest :
    DescribeSpec({
        val notes = setOf("NotesChanged")
        val chats = setOf("ChatsChanged")
        val notifications = setOf("NotificationsChanged")
        val membership = setOf("MembershipChanged")

        val expected = mapOf(
            // notes.changed: 생성·제목·맥락·삭제·참석자 교체(계정·임시)·임시 참석자 추가·회의 상태
            "CreateNoteService" to notes,
            "SetDemoMeetingDateService" to notes,
            "PatchNoteHandler" to notes,
            "UpdateNoteContextService" to notes,
            "NoteDeletionHandler" to notes,
            "ReplaceNoteParticipantsService" to notes,
            "ReplaceNoteGuestParticipantsService" to notes,
            "CreateNoteGuestParticipantService" to notes,
            "NoteChangedHintListener" to setOf("NoteChanged", "NotesChanged"),
            // chats.changed: 생성·삭제(대화를 지우는 하나의 길, APP-1409·1415)·턴 시작·접수 전 거절로 지운 턴·정산(펌프·중지·워치독)·승인 재개와 되돌림
            "CreateAgentChatService" to chats,
            "AgentChatDeletionHandler" to chats,
            "AgentChatTurnCreationHandler" to chats,
            "SettleAgentChatTurnHandler" to chats,
            "ToolApprovalResolutionHandler" to chats,
            // 이름 변경과 AI 제목(APP-1431)
            "RenameAgentChatService" to chats,
            "ApplyAiAgentChatTitleService" to chats,
            // membership.changed + 초대 알림 상태
            "AcceptWorkspaceInvitationService" to membership + notifications,
            "AcceptWorkspaceInvitationByTokenService" to membership + notifications,
            "ChangeWorkspaceMemberRoleService" to membership,
            "MembershipEndedHintListener" to membership,
            // notifications.changed: 생성·읽음·모두 읽음·초대 거절·취소·만료
            "NotificationDispatcher" to notifications,
            "MarkNotificationReadService" to notifications,
            "MarkAllNotificationsReadService" to notifications,
            "DeclineWorkspaceInvitationService" to notifications,
            // 워크스페이스 삭제가 대기 초대를 만료시킨다(PRO-69)
            "WorkspaceDeletionHandler" to notifications,
            "CancelWorkspaceInvitationService" to notifications,
            "InvitationPendingHandler" to notifications,
        )

        val construct = Regex("""UserEventHint\.([A-Z][a-z]\w*)\(""")
        val actual = RepoLayout.current.kotlinSources()
            .associate {
                it.nameWithoutExtension to
                    construct.findAll(it.readText()).map { m -> m.groupValues[1] }.toSet()
            }
            .filterValues { it.isNotEmpty() }

        it("힌트를 내는 클래스와 힌트가 원천 목록과 같다") {
            val diff = (expected.keys + actual.keys).associateWith { (expected[it] to actual[it]) }
                .filterValues { (want, got) -> want != got }
            diff.shouldBeEmpty()
        }

        it("소스를 실제로 읽었다 — 빈 입력으로 통과하지 않는다") {
            actual.isNotEmpty() shouldBe true
        }
    })
