# 영속 분리 기반 — 감사 기반 클래스·식별자 부여·조회 투영 규약, 알림으로 증명 — 구현 기록

- 이슈: APP-949 (PRO-57-I56). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I56-persistence-split-foundation-notification.md`
- 알림 하나(엔티티 하나, 변경 감지 읽음 처리, 비관적 락, 조회 투영 하나)만 분리했다. 스키마·마이그레이션·API 변경 없음

## 변경 목록

| 대상 | 변경 |
|---|---|
| `core` `notification/domain/Notification.kt` | JPA 를 모르는 순수 모델. `id`·`createdAt`·`updatedAt` 은 저장 전 null, `restore(...)` 로 되살린다 |
| `persistence` `NotificationEntity` | 매핑(`@Entity`·`@Table("notifications")`·`@Tsid`). `from(model)`·`toDomain()`·`reflect(model)` 이 변환 |
| `persistence` `common/infra/persistence/AuditableJpaEntity` | 영속 모듈의 감사 기반 클래스. 공용 `AuditableEntity` 는 I46 까지 남김 |
| `persistence` `NotificationRow` | `@QueryProjection` 은 여기로. `core` 의 `NotificationProjection` 은 어노테이션 없는 일반 data class |
| `NotificationJpaRepository` | `JpaRepository<NotificationEntity, …>`, JPQL `select n from NotificationEntity n` |
| `NotificationRepositoryImpl` | `save` 가 저장된 모델을 돌려줌(id 없으면 `from`, 있으면 읽어서 `reflect`) |
| `NotificationQueryDaoImpl` | `QNotificationEntity`·`QNotificationRow` 로 조회 뒤 `toProjection()` |
| `MarkNotificationReadService` | `markRead` 뒤 `notificationRepository.save` 명시 |
| 테스트 | `GetNotificationsServiceIT` 준비 코드의 타입만 포트(`NotificationRepository`)로. 단언 0 변경. 새 `NotificationRepositoryImplIT` 2건 |
| 규칙 테스트 목록 | `entity-declarations.txt` 1줄 삭제(`notification/domain/Notification.kt`), `common-ownership.txt` 1줄 추가(새 파일 분류 — 예외 목록이 아니라 분류표) |
| `harness/rules/architecture.md` | 「엔티티는 스스로를 지킵니다」에 가른 애그리거트 규약 표 추가 |

## 규약 결정 (architecture.md 에 적음)

- **식별자·감사 시각**: 도메인이 만들지 않는다. 엔티티의 `@Tsid`·`AuditingEntityListener` 가 persist 시점에 채우고 `save` 반환 모델에 담긴다.
- **변환 위치**: 엔티티 안(`from`/`toDomain`). `core` 는 엔티티를 모르고 모델의 `restore` 만 연다.
- **엔티티 이름**: 클래스 `NotificationEntity`, JPA 이름도 그대로. 바뀌는 범위 = 그 애그리거트 `persistence` 의 `@Query` JPQL 문자열과 Q 클래스 이름. 전체 repo `rg` 로 `Notification` 을 쓰는 JPQL·`@Convert`·SQL 은 이것 하나뿐. `@Entity(name="Notification")` 로 옛 이름을 잇지 않았다(도메인 모델과 이름이 겹쳐 혼동).
- **조회 투영**: `Row`(persistence, `@QueryProjection`) → `Projection`(core, 일반). APP-1000 수직 절편의 결정을 알림 하나에 실제 적용.

## 변경 감지 의존 목록 (이 이슈 범위 = 알림)

| 위치 | 전 | 후 |
|---|---|---|
| `MarkNotificationReadService` | `findByIdForUpdate` 로 잠그고 `markRead` 만 호출, 커밋 때 dirty checking | `markRead` 뒤 `save` 명시. 잠금은 그대로(같은 트랜잭션의 `save` 가 잠긴 인스턴스를 갱신) |

`AppendNotificationHandler` 는 신규 저장이라 변경 감지가 아니다. 저장에 쓴 인스턴스를 저장 뒤에 읽는 지점: `AppendNotificationHandler` 가 `save` 반환값을 돌려주고 호출자(`AppendWorkspaceInvitationNotificationOnInvitationCreated`)는 버린다. 테스트(`GetNotificationsServiceIT`·`MarkNotificationReadServiceIT`)는 이미 반환값의 `id` 를 썼다. 틀어지는 곳 없음.

## 증거

| 기준 | 결과 |
|---|---|
| 알림 통합·인수 테스트 이전 전후 | 단언 변경 0, 전체 통과 |
| 읽음 처리 명시 저장 | `NotificationRepositoryImplIT.읽음 처리한 모델은 저장해야 반영된다`(save 전에는 DB 불변) + `MarkNotificationReadServiceIT` |
| 컨텍스트 기동·JPQL 검증 | 전체 `build` 통합 테스트 통과(Spring Data 가 `@Query` 를 기동 때 검증). 인벤토리 `inventory.sh compare` 차이 없음 |
| 마이그레이션 변경 | 0개 |
| core+persistence KSP 과도기 | `:core:kspKotlin`·`:persistence:kspKotlin` 모두 돌고, persistence 가 `QNotificationEntity`·`QNotificationRow`(자기 KSP)와 core 의 `QUser`·`QWorkspace`(core KSP)를 함께 컴파일 |
| 계약 해시 | `contract.sh` 차이 없음 (`openapi3.yml 2f7b0792…`, `asyncapi.yml 56b8892c…`) |
| 리스너 | `listeners.sh compare` 차이 없음 |
| 테스트 목록 | 기준 대비 감소·개명 0, 늘어난 것 `NotificationRepositoryImplIT` 2건 |
| 전체 `clean spotlessCheck build` | 통과 |

## 남은 위험·충돌 가능 파일

- `harness/rules/architecture.md`(엔티티 절)·`src/test/resources/boundary/entity-declarations.txt`·`common-ownership.txt`: 형제 이슈도 같은 파일의 다른 줄을 건드린다
- 이후 분리 이슈는 `Repository.save` 반환값 사용과 `save` 명시를 목록으로 확인해야 한다(위 표 형식)
- `AuditableJpaEntity` 와 `AuditableEntity` 두 벌이 I46 까지 공존한다
