# 커넥션을 쥔 채 바깥을 기다리는 자리 — 상한과 타임아웃

- 이슈: [APP-668](https://linear.app/minswon/issue/APP-668)
- spec: docs `origin/docs/app-668/outbound-connection-holds:projects/_미분류/APP-668/spec.md` @ `9d6b261`
- 프로젝트 브랜치: 없음
- APP 브랜치: `feature/app-668/outbound-connection-holds` ← `dev`
- 병합: APP → `dev` 를 PR 로, squash
- 검증: `./gradlew spotlessCheck build`

**이 구현은 실험 브랜치 `실험/동시성-감사` 의 `0d9aaadd` 를 새 `dev` 위로 cherry-pick 한 것이다.** 겹친 파일은 `application.yml` 하나였고 자동 병합됐다.

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | **어긋나지 않는다.** 설정과 조회 한 곳, 마이그레이션 하나다. 컨트롤러 무변경 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | **속성 이름과 기본값은 설치된 라이브러리에서 읽었다** — SQS 리스너 속성명은 spring-cloud-aws-sqs jar 에서, Redis 타임아웃 키는 Boot 의 configuration-metadata 에서 확인했다. 「풀이 마르면 30초」는 Hikari 기본값이고, 초대 열 건이 실제로 풀을 비우는 것은 재지 않았다 — 리스너 동시성 기본값이 풀 크기와 같다는 구조에서 나온 판단이다. 그 사실을 spec 에도 적었다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | **이메일 조회의 호출자를 따라갔다** — 초대 생성이 리포지토리를 통해 부르고 이미 소문자를 넘긴다. 마이그레이션은 인덱스 삭제 하나이고 `ddl-auto: validate` 는 인덱스를 안 본다. 검사 프로필의 풀 크기 5 가 그대로 이긴다(IT 기동으로 확인) |
| 되돌리기 | 복구 비용은 얼마인가 | **값은 커밋 revert, 인덱스는 같은 정의로 재생성.** 데이터 무변경. 마이그레이션 주석에 되돌리는 문장을 적었다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | **안 났고 이 이슈에서 안 닫는다.** RDS `max_connections` 실측과 2태스크 전환이 정해져야 풀 크기를 정할 수 있다. 그래서 풀 크기를 이번 변경에서 뺐다 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `outbox/presentation/consumer/SqsMessageListener.kt` | 동시성 기본값(풀 크기와 같다) | 애노테이션 속성으로 상한 |
| `src/main/resources/application.yml` | Redis 타임아웃·Hikari·JDBC 배치 미설정 | 넷을 설정하고 각 줄에 이유 주석. **풀 크기는 그대로** |
| `user/infra/persistence/UserJpaRepository.kt` | `findByEmailIgnoreCase` (렌더링이 `upper()`) | `lower(u.email)` JPQL |
| `user/infra/persistence/UserRepositoryImpl.kt` | 위를 부른다 | 새 메서드로 |
| `db/migration/V20260922_1152__…sql` | (신규) | 죽은 인덱스 삭제, 주석에 되돌리는 문장 |
| `integration/…/GetToolAccessTokenHandler.kt` · `workspace/…/WorkspaceMemberChangeHandler.kt` · `outbox/…/OutboxEventJpaRepository.kt` | 주석이 실제 잠금과 다르다 | 문구 정정 |
| `config/ApplicationYamlTest.kt` · `outbox/…/SqsMessageListenerTest.kt` · `user/…/UserRepositoryImplIT.kt` | — | 설정 네 값과 소문자 조회를 단언 |

## 순서

한 커밋으로 들어와 있다. 리뷰 순서는 설정 → 조회 → 마이그레이션 → 주석이다.

### 1. 설정 넷과 그 검사

- 검증: `./gradlew test --tests 'com.heymoa.config.*' --tests 'com.heymoa.outbox.*'`

### 2. 이메일 조회와 마이그레이션

- 검증: `./gradlew test --tests 'com.heymoa.user.*' --tests 'com.heymoa.workspace.*'`

### 3. 주석 정정

- 검증: `./gradlew spotlessCheck`

## 마지막 관문

`./gradlew spotlessCheck build` — 통과했다(1,669건 0 실패). JDBC 배치가 전역 설정이라 이 전체 실행이 유일한 회귀 관문이었고, 순서에 기대는 검사는 없었다.

## 안 하는 것

- Hikari 풀 크기 — spec 의 열린 질문
- 정산의 Redis 읽기 위치 — [APP-667](https://linear.app/minswon/issue/APP-667)
- 초대 소비자의 트랜잭션 분리 — 링크가 죽는다

---

<!--
규약
- 날짜를 쓰지 않는다.
- 상태·진행률을 쓰지 않는다.
- 설정값을 옮겨 적지 않는다. application.yml 이 정본이다.
- 이 파일은 작업 레포의 docs/issues/APP-668-outbound-connection-holds/plan.md 에 저장한다.
-->
