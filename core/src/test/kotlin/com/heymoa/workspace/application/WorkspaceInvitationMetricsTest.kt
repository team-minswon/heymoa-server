package com.heymoa.workspace.application

import com.heymoa.support.metrics.MeterCapture
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class WorkspaceInvitationMetricsTest :
    DescribeSpec({
        it("초대 사건을 event 태그별로 센다") {
            MeterCapture().use { capture ->
                val metrics = WorkspaceInvitationMetrics()
                metrics.created()
                metrics.created()
                metrics.accepted()
                metrics.expired()

                capture.counter(WorkspaceInvitationMetrics.INVITATIONS, "event", "created") shouldBe 2.0
                capture.counter(WorkspaceInvitationMetrics.INVITATIONS, "event", "accepted") shouldBe 1.0
                capture.counter(WorkspaceInvitationMetrics.INVITATIONS, "event", "expired") shouldBe 1.0
            }
        }
    })
