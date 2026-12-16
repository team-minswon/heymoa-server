# APP-1700 구현 계획

spec: [spec.md](spec.md)

1. **표와 도메인.** 마이그레이션 하나, `ProjectDecision`·`ProjectDecisionRevision`과 엔티티. 판 비교·종료 규칙은 단위 시험.
2. **저장소.** `ProjectKnowledgeRepository`에 결정 조회·저장. 회의 결정은 첫 쓰기 때 같은 ID로 행을 만든다.
3. **쓰기 서비스.** 생성·수정·종료·대체. 할 일 핸들러와 같은 잠금 순서.
4. **읽기 합치기.** `ProjectKnowledgeQueryDaoImpl`의 노드·존재·변경·끝점 조회. 공개 조회 DAO는 따로 둔다.
5. **승인과의 만남.** `ApproveMeetingReviewHandler`가 직접 만든 결정을 끝내고 관계 끝점으로 받는다.
6. **컨트롤러와 계약.** `ProjectDecisionController`, DocsTest, `openapi3` 생성.

검증: `./gradlew spotlessApply build`
