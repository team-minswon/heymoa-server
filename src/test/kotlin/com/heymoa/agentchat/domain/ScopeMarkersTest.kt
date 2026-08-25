package com.heymoa.agentchat.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

/**
 * 첫 질문이 대화 제목이 되므로, 마커 표기가 목록에 그대로 보이면 안 된다.
 *
 * **되돌리기가 자르기보다 먼저다.** 순서를 뒤집으면 200자 경계에서 마커가 반쯤 잘린 채 남는다.
 */
class ScopeMarkersTest :
    DescribeSpec({
        describe("unrender") {
            it("마커를 사람이 쓴 말로 되돌린다") {
                ScopeMarkers.unrender("@[9월 킥오프](noteId:0HZX2K7M9Q4AF) 에서 뭐라고 했지") shouldBe
                    "9월 킥오프 에서 뭐라고 했지"
            }

            it("프로젝트 마커도 되돌린다") {
                ScopeMarkers.unrender("@[출시](projectId:0HZX2K7M9Q4AE) 어때") shouldBe "출시 어때"
            }

            it("마커가 여럿이어도 전부 되돌린다") {
                ScopeMarkers.unrender(
                    "@[A](noteId:0HZX2K7M9Q4AF) 와 @[B](noteId:0HZX2K7M9Q4AG) 를 비교해",
                ) shouldBe "A 와 B 를 비교해"
            }

            // 마커 없는 문장도 유효하다 — 스키마가 마커를 강제하지 않는다.
            it("마커가 없으면 그대로 둔다") {
                ScopeMarkers.unrender("이번 분기 목표가 뭐였지") shouldBe "이번 분기 목표가 뭐였지"
            }

            // 사용자가 본문을 어떻게 편집해도 계약이 안 깨져야 한다 — 배열이 원본이기 때문이다.
            it("깨진 마커는 건드리지 않는다") {
                ScopeMarkers.unrender("@[제목만 있고 괄호가 없다") shouldBe "@[제목만 있고 괄호가 없다"
                ScopeMarkers.unrender("@[제목](noteId:짧다)") shouldBe "@[제목](noteId:짧다)"
            }

            it("이스케이프한 대괄호를 제목 안에서 되살린다") {
                ScopeMarkers.unrender("""@[대괄호 \] 있는 제목](noteId:0HZX2K7M9Q4AF)""") shouldBe "대괄호 ] 있는 제목"
            }
        }
    })
