package com.heymoa.eventstream.application

import com.heymoa.support.RepoLayout
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe

class UserEventHintSourceCoverageTest :
    DescribeSpec({
        val notes = setOf("NotesChanged")
        val chats = setOf("ChatsChanged")
        val notifications = setOf("NotificationsChanged")
        val membership = setOf("MembershipChanged")

        val expected = mapOf(
            "CreateNoteService" to notes,
            "SetDemoMeetingDateService" to notes,
            "PatchNoteHandler" to notes,
            "UpdateNoteContextService" to notes,
            "NoteDeletionHandler" to notes,
            "ReplaceNoteParticipantsService" to notes,
            "ReplaceNoteGuestParticipantsService" to notes,
            "CreateNoteGuestParticipantService" to notes,
            "NoteChangedHintListener" to setOf("NoteChanged", "NotesChanged"),
            "CreateAgentChatService" to chats,
            "AgentChatDeletionHandler" to chats,
            "AgentChatTurnCreationHandler" to chats,
            "SettleAgentChatTurnHandler" to chats,
            "ToolApprovalResolutionHandler" to chats,
            "RenameAgentChatService" to chats,
            "ApplyAiAgentChatTitleService" to chats,
            "AcceptWorkspaceInvitationService" to membership + notifications,
            "AcceptWorkspaceInvitationByTokenService" to membership + notifications,
            "ChangeWorkspaceMemberRoleService" to membership,
            "MembershipEndedHintListener" to membership,
            "NotificationDispatcher" to notifications,
            "MarkNotificationReadService" to notifications,
            "MarkAllNotificationsReadService" to notifications,
            "DeclineWorkspaceInvitationService" to notifications,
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
