# 설계 문서: 도메인 캡슐화 및 Querydsl 마이그레이션 (Issue #32)

본 문서는 `ApiKey` 및 `Organization` 도메인의 비즈니스 규칙과 속성을 각 도메인 엔티티 내부로 응집하고, N+1 쿼리 등의 성능 저하가 발생하는 복잡한 조회를 Querydsl 기반의 전용 `Dao`로 이관하여 아키텍처 일관성과 성능을 확보하기 위한 설계안입니다.

---

## 1. 개요 및 배경

현재 `realillust-server`는 다음과 같은 설계/성능 개선 영역이 존재합니다.
1. **도메인 모델의 빈약함(Anemic Domain Model)**:
   - `ApiKey`에 종속된 비즈니스 규칙(이름 정규화/검증, `maskedKey`, `status` 등)이 `ApiKeyService`에 private extension 함수 등으로 분산되어 있습니다.
   - `Organization` 객체의 이름 변경 유효성 검증이 `OrganizationService`에 위치해 도메인의 캡슐화가 부족합니다.
2. **N+1 쿼리 및 비효율적 조회**:
   - `OrganizationService.getMyOrganizations` 호출 시 회원이 속한 모든 조직의 상세 정보 및 플랜 권한(Entitlement)을 반복 쿼리(N+1)합니다.
   - `OrganizationService.getOrganizationMembers` 호출 시 회원 목록을 가져온 뒤 각 회원의 상세 정보(`User`)를 개별 쿼리(N+1)합니다.
   - `WebhookDeliveryRepository.findDue`에서 DB로부터 전체 대량 로드를 한 후 메모리상에서 `.take(limit)`로 자르는 비효율적인 조회가 이루어지고 있습니다.
3. **무의미한 테스트 정리 및 중요한 테스트 보강**:
   - 단순 HTTP 위임만 확인하는 불필요한 환경 설정 중심 테스트를 정리하고, 캡슐화된 도메인 모델에 대한 빠른 단위 테스트(Kotest)와 Querydsl 최적화 쿼리를 검증할 수 있는 통합 테스트를 보강합니다.

---

## 2. 상세 변경 설계

### 2.1 도메인 모델 고도화 (Rich Domain Model)

#### `ApiKey` ([com.realillust.apikey.domain.ApiKey](file:///Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/apikey/domain/ApiKey.kt))
- **역할 및 책임**:
  - API Key의 유효성, 복제 방지 해시, 마스킹 및 상태 값을 직접 관리합니다.
- **변경 사항**:
  - `status` 프로퍼티 추가: `val status: String get() = if (revokedAt == null) "ACTIVE" else "REVOKED"`
  - `maskedKey` 프로퍼티 추가: `val maskedKey: String get() = "sk_live_...$secretSuffix"`
  - 생성 팩터리 메서드 추가 (`companion object`): `create(...)` 호출 시 `normalizeName` 및 255자 검증 수행.
  - `rename(...)` 메서드 추가: 이름 수정 시 정규화 및 검증 로직 자체 수행.

#### `Organization` ([com.realillust.organization.domain.Organization](file:///Users/kms/Desktop/realillust/realillust-server/src/main/kotlin/com/realillust/organization/domain/Organization.kt))
- **변경 사항**:
  - `rename(newName: String)` 메서드 추가: 공백 검증 및 255자 초과 유효성 검사 적용.

---

### 2.2 Querydsl 기반 조회 분리 (Dao 구조)

단순 CUD와 단건 Id 조회는 JPA Repository를 그대로 유지하고, 조인/목록 조회성 기능은 Querydsl `Dao`로 이관하여 기존 `UserDao` 패턴을 따릅니다.

#### `OrganizationDao` 신설
- **위치**: `com.realillust.organization.application.OrganizationDao`
- **구현체**: `com.realillust.organization.infra.persistence.OrganizationDaoImpl` (Querydsl `JPAQueryFactory` 사용)
- **제공 메서드**:
  1. `findMyOrganizations(userId: Long): List<OrganizationSummaryResult>`
     - `OrganizationMember`, `Organization`, `OrganizationEntitlement`를 단일 쿼리로 Inner Join하여 N+1 쿼리 해소.
  2. `findMembersByOrganizationPublicId(publicId: String): List<OrganizationMemberResult>`
     - `OrganizationMember`와 `User`를 조인하여 한 번에 상세 회원 프로필을 프로젝션(Projection)하여 N+1 쿼리 해소.

#### `WebhookDeliveryDao` 신설
- **위치**: `com.realillust.webhook.application.WebhookDeliveryDao`
- **구현체**: `com.realillust.webhook.infra.persistence.WebhookDeliveryDaoImpl` (Querydsl 사용)
- **제공 메서드**:
  1. `findDue(limit: Int, now: Instant): List<WebhookDelivery>`
     - DB 조회 시점에 `.limit(limit.toLong())` 및 정렬 조건을 주어 필요한 데이터만 부분 조회하도록 최적화.

---

### 2.3 서비스 계층 리팩토링

- **`ApiKeyService`**:
  - `normalizeName`, `maskedKey`, `status` 등 중복/분산 로직을 `ApiKey` 도메인 호출로 대체.
- **`OrganizationService`**:
  - `getMyOrganizations` 및 `getOrganizationMembers` 호출을 `OrganizationDao`로 위임하여 N+1 성능 개선.
  - `updateOrganizationName` 호출 시 `organization.rename(name)`으로 검증/상태 변경을 위임.
- **`WebhookDeliveryService`**:
  - `deliveryRepository.findDue` 대신 `webhookDeliveryDao.findDue`를 호출하도록 수정.

---

## 3. 테스트 및 검증 계획

### 3.1 불필요한 환경 설정 검증용 테스트 정리 (삭제 대상)
- **`ImageAnalysisWorkerRestClientTest`**: 단순히 `ImageAnalysisWorkerHttpClient`로 위임만 하는 무의미한 테스트이므로 제거합니다.

### 3.2 단위 테스트 보강 (Kotest + Mockk)
- **`ApiKeyTest` 신설**:
  - `ApiKey` 생성 및 `rename` 시 이름 검증/정규화 규칙 검증.
  - 마스킹 키 생성 규칙 및 상태(`ACTIVE`/`REVOKED`) 상태 전이 검증.
- **`OrganizationTest` 신설**:
  - `Organization.rename` 시 공백 입력이나 글자 수 초과 예외 검증.

### 3.3 통합 테스트 보강 (JUnit `AbstractIntegrationTest`)
- **`OrganizationServiceTest` 및 `ApiKeyServiceTest` 수정**:
  - 마이그레이션된 Dao가 조인을 통해 기대하는 데이터를 정확하게 반환하는지, 서비스 레이어와 매끄럽게 연결되는지 검증합니다.
  - 데이터 조회 쿼리가 루프가 아닌 단일 쿼리로 잘 묶여 실행되는지 쿼리 로그 검토.
- **`WebhookDeliveryServiceTest` 수정**:
  - `findDue` 쿼리 호출이 limit를 정확히 준수하여 필요한 수만큼만 DB에서 페이징되어 로드되는지 검증.
