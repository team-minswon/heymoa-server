# 영속 분리 6 — 워크스페이스 · 사용자 (멤버 · 초대 · 게스트) — 구현 기록

- 이슈: APP-997 (PRO-57-I43, 선행 I39 = APP-978). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I43-persistence-split-workspace-user.md`
- 규약은 APP-949·959·976·954·978이 정한 그대로 따른다(`AuditableJpaEntity`·`XxxEntity`·`from`/`toDomain`/`reflect`·변경 감지 → 명시 `save`·`@QueryProjection` 은 persistence 의 `Row`). 스키마·마이그레이션·API 변경 없음
- 이 묶음의 엔티티는 **다섯**이다(이슈의 rg 목록과 같다): `Workspace`·`WorkspaceMember`·`WorkspaceInvitation`·`WorkspaceGuest`·`User`. 임베더블·컨버터는 없다

## 변경 목록 (엔티티 대응표)

| 전 (`core`) | 후 도메인 모델 (`core`, JPA 모름) | 후 엔티티 (`persistence`) | 테이블 |
|---|---|---|---|
| `workspace/domain/Workspace` | `Workspace` (`create`·`createDefault`·`restore`, `update`) | `WorkspaceEntity` | `workspaces` |
| `workspace/domain/WorkspaceMember` | `WorkspaceMember` (`create`·`restore`, `changeRole`) | `WorkspaceMemberEntity` | `workspace_members` |
| `workspace/domain/WorkspaceInvitation` | `WorkspaceInvitation` (`create`·`restore`, 전이·`requirePendingAt`·`markEmailSent`·`reissueToken`·`assignInvitee`) | `WorkspaceInvitationEntity` | `workspace_invitations` |
| `workspace/domain/WorkspaceGuest` | `WorkspaceGuest` (`create`·`restore`, `rename`) | `WorkspaceGuestEntity` | `workspace_guests` |
| `user/domain/User` | `User` (`create`·`restore`) | `UserEntity` | `users` |

- 공용 계층에 JPA 매핑 선언이 남지 않는다: `rg -l '^@(Entity|Embeddable|Converter|MappedSuperclass)' core/src/main/kotlin/com/heymoa/workspace core/src/main/kotlin/com/heymoa/user` 가 비어 있다(위 표가 이전 목록과 일대일 대응)
- 엔티티는 `AuditableJpaEntity` 를 상속한다. `workspaceId`·`userId`·`inviterUserId`·`inviteeEmail`·`expiresAt`·`role`(초대) 처럼 처음에만 쓰는 열은 `reflect` 가 건드리지 않는다. 열 선언(길이·nullable·updatable)은 원본 그대로여서 `ddl-auto: validate` 를 통과한다. **초대의 부분 유니크 인덱스(`uk_workspace_invitations_pending`)와 `uk_users_email_lower` 는 마이그레이션에 있는 그대로**이고 엔티티가 건드리지 않는다
- 정규화는 `create` 경로에서 한다(`Workspace.create`·`createDefault`·`WorkspaceGuest.create`·`WorkspaceInvitation.create` 의 이메일). `restore` 는 저장된 값을 다시 검증하지 않는다 — Hibernate 가 옛 엔티티를 기본 생성자로 되살려 init 검증을 거치지 않던 것과 같다. 기존 행에 규칙 이전 값이 있어도 읽기에서 예외가 나지 않는다
- JPA 저장소 다섯은 `…Entity` 를 다룬다. 비관적 락 변종(`findByIdForUpdate`·`findAllByWorkspaceIdAndIdInForUpdate` 의 **`order by g.id`**·`findByTokenDigestForUpdate`·`…StatusForUpdate`)과 `uk_users_email_lower` 를 타는 `lower(u.email)` 조회는 영속 모듈에 그대로 있고 JPQL 의 엔티티 이름만 바뀌었다
- `…RepositoryImpl.save` 는 저장된 모델을 돌려준다(id 없으면 `from`, 있으면 읽어서 `reflect`). **초대의 `save` 는 `saveAndFlush` 를 유지한다** — `DataIntegrityViolationException`(부분 유니크)이 `CreateWorkspaceInvitationService` 의 `catch` 안에서 올라와야 하고, 옛 PENDING 을 EXPIRED 로 먼저 쓴 뒤 새 PENDING 을 넣는 순서가 flush 때 뒤집히지 않아야 한다. 삭제(멤버·임시 참여자)는 모델의 id 로 한다(`deleteById`)
- Q 타입: 다른 도메인 Dao 다섯이 `QUser`·`QWorkspace`·`QWorkspaceGuest`·`QWorkspaceInvitation` 을 참조하던 것을 `QUserEntity` 등으로 바꿨다 — `SpeakerAssignmentRepositoryImpl`·`AgentDelegationQueryDaoImpl`·`ToolConnectionQueryDaoImpl`·`NotificationQueryDaoImpl`·`NoteQueryDaoImpl`. 별칭 import(`… .userEntity as user`)로 본문은 안 바꿨고 쿼리 형태는 같다. 이 묶음 자신의 Dao 넷(`WorkspaceQueryDaoImpl`·`WorkspaceMemberQueryDaoImpl`·`WorkspaceInvitationQueryDaoImpl`·`WorkspaceGuestQueryDaoImpl`·`WorkspaceGuestLinkQueryDaoImpl`·`UserDaoImpl`)도 같다
- 조회 투영: `core` 의 `@QueryProjection` 여섯을 뗐다.

| 전 (`core` `…/application/dto`) | 후 (`persistence`) |
|---|---|
| `CurrentUserInfoProjection` | `CurrentUserInfoRow`(`@QueryProjection`, `toProjection()`) |
| `WorkspaceSummaryProjection` | `WorkspaceSummaryRow` |
| `WorkspaceMemberProjection` | `WorkspaceMemberRow` |
| `WorkspaceInvitationProjection` | `WorkspaceInvitationRow` |
| `WorkspaceGuestProjection` | `WorkspaceGuestRow` |
| `GuestLinkPlanProjection` | `GuestLinkPlanRow` |

포트는 어노테이션 없는 일반 `…Projection` 을 돌려준다. Dao 가 `fetch().map { it.toProjection() }`(단건은 `?.toProjection()`)로 옮긴다.

## 새로 생긴 것 하나 — `InvitationPendingHandler`

`WorkspaceInvitation.requirePendingAt` 은 만료된 PENDING 을 EXPIRED 로 바꾼 **뒤 예외를 던진다.** 수락·거절·취소 서비스(`@Transactional(noRollbackFor = [InvitationExpiredException::class])`)는 그 전이를 변경 감지로 커밋했다. 모델은 영속 컨텍스트에 안 붙어 있어 **던지기 전에 `save` 해야** 전이가 남는다(APP-978 `TranscriptionSessionLifecycleHandler.activate` 와 같은 모양). 네 서비스(수락·토큰 수락·거절·취소)가 같은 try/catch 를 복붙하지 않도록 `application` 의 Handler 하나로 내렸다(Service → Handler, 새 의존 방향 없음). 만료가 아닌 통과 경로는 `save` 를 부르지 않는다.

## 변경 감지 의존 지점 목록 (이 묶음) — 전부 명시 `save`

| 위치 | 전 | 후 |
|---|---|---|
| `UpdateWorkspaceService` | `workspace.update` 뒤 `save` (이미 명시) | 그대로. 응답은 반환값 |
| `ChangeWorkspaceMemberRoleService` | `target.changeRole` 만, 커밋 때 변경 감지 | `changeRole` 뒤 `save` |
| `CancelWorkspaceInvitationService` | `cancel()` 만 | `cancel()` 뒤 `save`, 응답은 반환값 |
| `DeclineWorkspaceInvitationService` | `decline()` 만 | `decline()` 뒤 `save`, 응답은 반환값 |
| `AcceptWorkspaceInvitationService` | `accept()` 만 | `accept()` 뒤 `save`, 응답은 반환값 |
| `AcceptWorkspaceInvitationByTokenService` | `assignInvitee`·`accept()` 만 | 둘 뒤 한 번 `save`(초대 대상 연결과 수락을 한 행에) |
| 위 네 서비스의 만료 경로 | `requirePendingAt` 이 EXPIRED 로 바꾼 채 던지고 `noRollbackFor` 가 커밋 | `InvitationPendingHandler` 가 던지기 전에 `save` |
| `CreateWorkspaceInvitationService` | 만료된 옛 PENDING `expire()` 뒤 `save`(이미 명시, flush 를 위해) | 그대로. `save` 가 `saveAndFlush` 라 순서가 같다 |
| `InvitationEmailConsumer.consume` (api) | `reissueToken` · `markEmailSent` 가 커밋 때 반영 | 보낸 **뒤** `markEmailSent` 다음에 한 번 `save`. 발송이 던지면 저장 없이 롤백이라 재발급한 digest 도 남지 않는다(전과 같다). `findByIdForUpdate` 잠금은 그대로 |

**변경 감지가 아니라서 그대로인 곳.** `CreateWorkspaceService`·`ProvisionGoogleUserHandler`·`AcceptWorkspaceInvitation*Service` 의 멤버 추가·`CreateNoteGuestParticipantService` 의 임시 참여자·`CreateWorkspaceInvitationService` 의 새 초대는 새 행이라 `save` 가 원래 명시였다. `RemoveWorkspaceMemberService`·`LeaveWorkspaceService`·`DeleteWorkspaceGuestService`·`LinkWorkspaceGuestService` 의 삭제는 모델의 id 로 지운다. `WorkspaceMemberChangeHandler.lock` 은 `findByIdForUpdate` 로 행만 잠그고(반환 모델을 쓰지 않는다) `Propagation.MANDATORY` 가 그대로라 락은 트랜잭션이 끝날 때까지 간다. 읽기만 하는 곳(`WorkspaceAccessHandler`·조회 서비스·`WorkspaceGuestLinkHandler`·`AssigneeHandler`·`UserNameHandler`)은 변경 감지에 기대지 않는다. `WorkspaceGuest.rename` 과 `User` 는 서비스에서 바꾸는 곳이 없다.

`save` 를 빼면 **조용히 반영되지 않는다.** 위 목록이 이 묶음의 전부이고 통합 테스트(`ChangeWorkspace…`→`WorkspaceMemberChangeIT`·`CancelWorkspaceInvitationServiceIT`·`DeclineWorkspaceInvitationServiceIT`·`AcceptWorkspaceInvitationServiceIT`·`AcceptWorkspaceInvitationByTokenServiceIT`(만료 경로 포함)·`CreateWorkspaceInvitationServiceIT`·`InvitationEmailConsumerIT`·`WorkspaceControllerApiTest`)가 반영 여부를 본다.

## `save` 반환값을 쓰는 지점

- `CreateWorkspaceService`·`ProvisionGoogleUserHandler`: 새 워크스페이스·사용자의 `save` 반환값에서 `id` 를 쓴다(멤버 저장·응답·로그) — 기존 코드가 이미 반환값을 썼다
- `UpdateWorkspaceService`: 반환값으로 응답을 만든다(기존 그대로)
- `CreateWorkspaceInvitationService`: 새 초대의 `save` 반환값에서 `id` 를 쓴다(이벤트·아웃박스·응답)
- `CreateNoteGuestParticipantService`: 임시 참여자의 `save` 반환값 `id` 를 쓴다(기존 그대로)
- `AcceptWorkspaceInvitationService`·`…ByTokenService`·`CancelWorkspaceInvitationService`·`DeclineWorkspaceInvitationService`: 응답을 `save` 반환값으로 만든다(`WorkspaceInvitationResult.from`)
- 그 밖의 `save`(멤버 추가·`ChangeWorkspaceMemberRoleService`·`InvitationEmailConsumer`)는 반환값을 버린다
- **저장 뒤 그 인스턴스를 읽던 테스트 준비 코드**: `Fixtures.workspace`·`user`·`member` 는 Store 의 `saveAndFlush` 반환값을 돌려준다(전에도 저장소의 반환값이었다). `AcceptWorkspaceInvitationByTokenServiceIT` 의 준비 헬퍼 같은 곳은 반환값의 `id` 를 이미 쓰고 있었다. 넘긴 인스턴스의 `id` 를 저장 뒤에 읽던 곳은 없다(컴파일·전체 통과로 확인)

## 테스트 준비 코드 변경 (단언 변경 0)

- `persistence/src/testFixtures/…/fixture/` 에 `UserStore`·`WorkspaceStore`·`WorkspaceMemberStore` 를 더했다. `NoteStore`(APP-978)와 같은 모양으로 포트를 거치고, 포트에 없는 `count`·`findAll`·`deleteAll`·flush·`deleteById` 만 영속 저장소를 쓴다. `Fixtures` 의 생성자 인자와 조각 세 개가 이것을 쓴다. 초대·임시 참여자는 기존 테스트가 이미 포트(`WorkspaceInvitationRepository`·`WorkspaceGuestRepository`)를 쓰므로 Store 를 안 더했다
- Spring Data 저장소를 직접 부르던 테스트 파일은 타입과 이름만 `UserJpaRepository`/`WorkspaceJpaRepository`/`WorkspaceMemberJpaRepository` → `UserStore`/`WorkspaceStore`/`WorkspaceMemberStore`: `AgentTokenAuthenticationFilterIT`·`AgentOAuthTokenFlowIT`·`ResolveAgentDelegationHandlerIT`·`ToolApprovalResolutionHandlerIT`·`GetAgentChatMessagesServiceIT`·`AuthSessionApiTest`·`OAuth2LoginServiceIT`·`AccountRepositoryIT`·`NoteDeleteCascadeIT`·`NoteQueryDaoIT`·`ProjectQueryDaoIT`·`ProjectControllerApiTest`·`UserControllerApiTest`·`WorkspaceControllerApiTest`·`WorkspaceQueryDaoIT`(같은 패키지라 import 만 더함)·`WorkspaceMemberChangeIT`·`WorkspaceMemberConcurrencyIT`·`CreateWorkspaceServiceIT`·`CreateWorkspaceInvitationServiceIT`·`AcceptWorkspaceInvitationServiceIT`·`AcceptWorkspaceInvitationByTokenServiceIT`·`DeclineWorkspaceInvitationServiceIT`
- 공개 생성자 호출 `User(…)`·`WorkspaceMember(…)` 는 `User.create(…)`·`WorkspaceMember.create(…)` 로 바꿨다(생성자가 private 이 됐다). `WorkspaceMemberChangeHandlerTest`(core) 포함
- `CoreEntityOpenTest` 의 「core 에 남은 엔티티」 단언에서 이름을 `WorkspaceMember` → `Project` 로 바꿨다(더는 core 의 엔티티가 아니다. APP-978 이 `Note` 를 뺀 것과 같다). 그 밖의 단언은 한 줄도 안 바꿨다
- 새 시험은 더하지 않았다 — 만료 경로의 저장은 기존 `…InvitationServiceIT` 의 만료 시험(`AcceptWorkspaceInvitationServiceIT` 등 EXPIRED 단언 7곳)이 지킨다

## 증거

| 기준 | 결과 |
|---|---|
| 공용 계층에 이 묶음의 JPA 매핑 선언 없음 | 위 rg 가 비었다. 영속 모듈 대응은 위 표 5건 |
| 기준선 대조 — 테스트 목록 | 기준 `base-tests.txt` 3024건 대비 **감소 0, 개명 0(이 이슈 몫)**. 현재 3033건 전부 통과(실패 0). 차이는 이 이슈 밖의 앞선 이슈 몫 11건: 늘어난 9건(`EndMeetingServiceIT` 1·`NoteRepositoryIT` 3·`NotificationRepositoryImplIT` 2·`TranscriptGapRecorderTest` 1·`TranscriptionSessionRepositoryIT` 2)과 이름이 바뀐 2건(`TranscriptionPersistenceBehaviorIT`, APP-978). 이 이슈는 테스트를 더하지도 빼지도 않았다 |
| 기준선 대조 — 계약 해시 | `contract.sh build` 후 `compare` 기준 `base-contract.sha256`: **차이 없음, 종료 0** (`openapi3.yml 2f7b0792…`, `asyncapi.yml 56b8892c…`) |
| 기준선 대조 — 리스너 처리 시점 | `listeners.sh gen` 결과를 `base-listeners.txt` 와 `diff`: 차이 없음 |
| 기준선 대조 — 인벤토리 | `inventory.sh compare` 의 기준 `base-inventory.txt` 와 비교: `rest`·`stomp`·`scheduled`·`event-listeners` 등은 같고 `beans` 만 달랐다(1276→1285). 이 이슈 몫은 운영 빈 `invitationPendingHandler`(새 Handler) 1개와 테스트 지원 빈 3개(`userStore`·`workspaceStore`·`workspaceMemberStore`)이고, 나머지 5개(`noteStore` 등)는 앞선 이슈의 테스트 지원 빈이다 |
| 컨텍스트 기동·JPQL 검증 | 전체 `clean spotlessCheck build` 통과(통합 컨텍스트가 `…Entity` JPQL 을 기동 때 검증) |
| 마이그레이션 변경 | 0개 |
| 전체 `clean spotlessCheck build` | 통과(3분 58초). 앞서 증분 `spotlessCheck build` 도 통과(4분 11초) |

## 허용 목록 변화

- `src/test/resources/boundary/entity-declarations.txt`: **5줄 삭제**(`user/domain/User.kt`·`workspace/domain/Workspace.kt`·`WorkspaceGuest.kt`·`WorkspaceInvitation.kt`·`WorkspaceMember.kt`), 추가 0
- `backward-imports.txt`·`common-ownership.txt`·`core-infra-imports.txt`·`presentation-infra-imports.txt`·`realtime-*`: 변화 없음(이 다섯 파일 줄이 원래 없었다. `core-infra-imports.txt` 의 `AuditableEntity` 줄은 아직 안 가른 다른 도메인이 쓴다)

## 규칙 문서

- `harness/rules/architecture.md`: 가른 애그리거트 목록에 「워크스페이스·사용자 APP-997」 추가, 「명시 저장에서 지켜야 하는 것」 셋 → **넷**(「예외를 던져도 커밋되는 상태 전이는 던지기 전에 저장」 + 초대 `save` 가 flush 하는 이유)

## 설계와 달라진 것

없습니다. 이슈 「하는 것」 두 항목을 그대로 했다. 판단한 점만 적는다.

- 이슈 문구는 「`@QueryProjection` 투영 타입」을 I56 규약대로 바꾸라고만 했고, 여섯을 모두 `Row` 로 갈랐다(알림·노트와 같다)
- 새 Handler(`InvitationPendingHandler`)는 이슈가 말하지 않았다. 만료 전이를 `noRollbackFor` 로 커밋하던 자리가 명시 저장에서 같은 동작을 유지하려면 필요해서 넣었다(위)
- 초대·임시 참여자의 테스트 Store 는 만들지 않았다(기존 테스트가 이미 포트를 쓴다)

## 범위 판단

- 워크스페이스·사용자를 읽는 다른 도메인의 서비스(분석 `AssigneeHandler`·알림·인증·프로젝트)는 포트의 반환 타입이 그대로 `User`·`Workspace…` 라 코드를 안 고쳤다. 다른 도메인 Dao 의 Q 타입 이름만 위 다섯 곳에서 바뀌었다(범위 안: 이 엔티티를 가리키는 참조)
- 이번 PR 의 베이스(`410627e9`)에는 `build/classes/kotlin/test/…` 아래 20개 파일이 이미 추적되어 있다(앞선 PR 이 섞어 넣은 것으로 보인다). 이 커밋은 그것을 건드리지 않았다. 정리는 별도 이슈 몫이다

## 남은 위험 · 충돌 가능 파일

- 도메인 모델의 `save` 누락은 컴파일이 못 잡는다. 이 묶음의 읽고 바꾸는 자리는 위 목록이 전부이고, 새로 초대·멤버를 바꾸는 서비스를 더하는 쪽은 **바꾼 뒤 `save`, 예외를 던지고도 커밋하는 곳은 던지기 전에 저장**을 지켜야 한다
- `InvitationEmailConsumer` 는 `api` 모듈에 있다. 토큰 재발급과 발송 표시를 보낸 뒤 한 번에 저장하므로 저장 전 JVM 이 죽으면 전과 같이 아무것도 안 남는다(롤백)
- 같은 행의 모델을 한 트랜잭션에서 둘 들고 둘 다 저장하면 나중 `save` 가 앞의 변경을 되돌린다(스냅샷). 지금 호출 흐름에는 없다(초대는 `findByIdForUpdate` 한 인스턴스를 핸들러와 서비스가 같이 쓴다)
- `harness/rules/architecture.md`: 병렬 APP-983(I40)·APP-985(I41)도 같은 문서의 「가른 애그리거트」 문장과 규약 문단을 건드릴 수 있다 — 첫 문장은 같은 줄이라 괄호 안 목록을 합치기만 하면 된다
- `src/test/resources/boundary/entity-declarations.txt`: 서로 다른 줄을 지운 충돌은 둘 다 지운 것이 정답이다
- `persistence/src/testFixtures/…/fixture/Fixtures.kt`: import 두 줄(`UserJpaRepository`·`WorkspaceJpaRepository`·`WorkspaceMemberJpaRepository` 삭제)·생성자 인자 세 줄이 병렬 이슈가 건드리는 줄과 이웃해 있다
- 다른 도메인 Dao 의 Q 타입 import 줄: `NotificationQueryDaoImpl`·`NoteQueryDaoImpl`·`AgentDelegationQueryDaoImpl`·`ToolConnectionQueryDaoImpl`·`SpeakerAssignmentRepositoryImpl`(병렬 이슈가 같은 파일에서 다른 Q 타입 import 를 바꾸면 이웃 줄에서 충돌할 수 있다)
- `src/test/kotlin/…/CoreEntityOpenTest.kt`: `"Project"` 이름은 I40·I41 이 `Project` 를 가르는 쪽이 아니면 안전하지만(`Project` 는 다른 이슈 몫) 병렬 이슈도 이 단언을 바꿀 수 있다 — 충돌하면 그 시점에 core 에 남는 엔티티 이름으로 맞춘다
- `AuditableJpaEntity` 와 `AuditableEntity` 두 벌이 I46 까지 공존한다
