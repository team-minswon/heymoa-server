package com.heymoa.project.application

import com.heymoa.project.application.dto.KnowledgeTraversalOptions
import com.heymoa.project.application.dto.KnowledgeTraversalStop
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.dto.ProjectKnowledgeRelation
import com.heymoa.project.application.dto.ProjectKnowledgeRelationsQuery
import com.heymoa.project.application.dto.RelationDirection
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.infra.ProjectKnowledgeTraversalProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk

class ProjectKnowledgeTraversalHandlerTest :
    DescribeSpec({
        it("확장된 frontier도 다음 요청의 입력 상한 안에서 나누어 반환한다") {
            val dao = mockk<ProjectKnowledgeQueryDao>()
            val handler = ProjectKnowledgeTraversalHandler(dao, ProjectKnowledgeTraversalProperties(3, 20, 100))
            val root = "root"
            val middle = (0..29).map { "middle-$it" }.toSet()
            fun relation(id: String, source: String, target: String) = ProjectKnowledgeRelation(
                id, KnowledgeReference(source, 1), KnowledgeReference(target, 1), "CAUSES", "원인", 1,
                null, null, true, emptyList(),
            )
            every {
                dao.relationsTouching(
                    "project",
                    setOf(root),
                    RelationDirection.OUTGOING,
                    emptyList(),
                    true,
                    41,
                    null,
                    null,
                )
            } returns
                middle.mapIndexed { i, id -> relation("edge-$i", root, id) }
            every {
                dao.relationsTouching(
                    "project",
                    middle,
                    RelationDirection.OUTGOING,
                    emptyList(),
                    true,
                    41,
                    null,
                    null,
                )
            } returns
                middle.take(11).mapIndexed { i, id -> relation("next-$i", id, "end-$i") }
            every { dao.itemsByIds("project", any(), false, null) } returns emptyList()
            val result = handler.traverse(
                "project",
                setOf(root),
                ProjectKnowledgeRelationsQuery(
                    null,
                    listOf(root),
                    RelationDirection.OUTGOING,
                    emptyList(),
                    2,
                    40,
                    true,
                ),

                1,
                KnowledgeTraversalOptions(maxNodes = 300),
            )
            result.continuations shouldHaveSize 2
            result.continuations.forEach { it.itemIds.size shouldBeLessThanOrEqual 20 }
            result.continuations.flatMap { it.itemIds }.toSet() shouldHaveSize 30
        }
        it("노드 한도에 걸린 부분 페이지에도 이미 반환한 대상 일치를 남긴다") {
            val dao = mockk<ProjectKnowledgeQueryDao>()
            val handler = ProjectKnowledgeTraversalHandler(dao, ProjectKnowledgeTraversalProperties(3, 20, 100))
            fun relation(id: String, target: String) = ProjectKnowledgeRelation(
                id, KnowledgeReference("root", 1), KnowledgeReference(target, 1), "CAUSES", "원인", 1,
                null, null, true, emptyList(),
            )
            every {
                dao.relationsTouching(
                    "p",
                    setOf("root"),
                    RelationDirection.OUTGOING,
                    emptyList(),
                    true,
                    11,
                    null,
                    null,
                )
            } returns
                listOf(relation("edge1", "task1"), relation("edge2", "task2"))
            every { dao.itemsByIds("p", any(), false, null) } returns emptyList()
            every { dao.itemsByIds("p", setOf("task1"), false, null) } returns listOf(
                ProjectKnowledgeItem(
                    KnowledgeReference(
                        "task1",
                        1,
                    ),
                    ProposalKind.ACTION_ITEM,
                    "내 할 일",
                    true,
                    null,
                    null,
                    null,
                    emptyList(),
                ),

            )
            val result = handler.traverse(
                "p",
                setOf("root"),
                ProjectKnowledgeRelationsQuery(
                    null,
                    listOf("root"),
                    RelationDirection.OUTGOING,
                    emptyList(),
                    1,
                    10,
                    true,
                ),

                1,
                KnowledgeTraversalOptions(maxNodes = 2, stopOnTarget = false),
            ) { items -> items.mapTo(mutableSetOf()) { it.reference.itemId } }
            result.stopReason shouldBe KnowledgeTraversalStop.NODE_LIMIT
            result.matchedItemIds shouldBe setOf("task1")
        }
    })
