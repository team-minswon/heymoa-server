package com.realillust.common.application.pagination

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class PageResultTest :
    DescribeSpec({
        describe("PageResult") {
            data class Item(val cursorId: Long, val name: String)

            it("limit보다 하나 더 조회한 결과로 hasNext와 lastCursor를 계산한다") {
                val page = PageResult.from(
                    fetchedItems = listOf(Item(10, "a"), Item(9, "b"), Item(8, "c")),
                    limit = 2,
                    cursorIdOf = { it.cursorId },
                )

                page.items.map { it.cursorId } shouldBe listOf(10L, 9L)
                page.hasNext shouldBe true
                page.size shouldBe 2
                page.lastCursor shouldBe 9L
            }

            it("다음 페이지가 없으면 lastCursor는 null이다") {
                val page = PageResult.from(
                    fetchedItems = listOf(Item(10, "a")),
                    limit = 2,
                    cursorIdOf = { it.cursorId },
                )

                page.hasNext shouldBe false
                page.lastCursor shouldBe null
                page.size shouldBe 1
            }
        }
    })
