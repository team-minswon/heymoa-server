# Single-Purpose Services Conversion Design Spec

## 1. 개요
`realillust-server` 프로젝트 전반의 비즈니스 레이어 서비스를 유스케이스 단위의 **단일 기능 서비스(Single-Purpose Service) 패턴**으로 일괄 리팩토링합니다. 이 리팩토링은 서버 프로젝트 내에 국한하여 진행되며, 의존성 관계를 단순화하고 결합도를 제거하는 데 목적이 있습니다.

---

## 2. 아키텍처 규칙 및 컴포넌트 분류 규칙

### ① 단일 기능 서비스 패턴 (Single-purpose Service)
- 하나의 서비스 클래스는 스프링 빈(`@Service`)으로 등록하여 사용하되, 오직 **하나의 유스케이스(책임)**만 담당합니다.
- 클래스명은 비즈니스 유스케이스를 표현하는 **동사형 접두어 + Service**로 통일합니다 (예: `CreateApiKeyService`).
- 인터페이스(Port) 계층은 다형성이 불필요하므로 YAGNI 원칙에 따라 생략하고 클래스 구현체를 직접 구현 및 주입합니다.

### ② 의존성 격리 및 횡단 참조 금지
- **`Service ➔ Service` 간의 직접 참조 및 호출은 엄격히 금지**됩니다. 이는 순환 참조(Circular Dependency)를 방지하기 위함입니다.
- 두 개 이상의 유스케이스 서비스가 공동으로 필요로 하거나 컨트롤러에 노출되지 않고 내부적으로 부가 처리되는 로직은 **`Handler`**로 분리하여 위임합니다.

### ③ Handler의 정의
- **Handler**는 애플리케이션 계층(`application` 패키지) 내에 위치하며, **컨트롤러에서 직접 사용되지 않는 부가적/재사용 가능한 컴포넌트**들입니다.
  - 예: 권한 검증 조율 (`OrganizationAccessHandler`), 공통 데이터 적재 및 생성 조율 (`OrganizationProvisioningHandler`), 사용량 차감/예약 (`AnalysisUsageHandler`), 비동기 잡 스케줄링 발행 (`AnalysisJobHandler`).
- 의존성 단방향 흐름: **`Service ➔ Handler ➔ Repository / Infra`**

```mermaid
flowchart TD
    Controller["Controller (Presentation)"] --> Service["Service (단일 책임)"]
    Service --> Handler["Handler (재사용 / 부가 로직)"]
    Service --> Repository["Repository / QueryDao (Persistence)"]
    Handler --> Repository
```

---

## 3. 도메인별 세부 분할 명세

### ① API Key 도메인
- **기존**: `ApiKeyService`
- **리팩토링 분할**:
  1. **`CreateApiKeyService`**: API 키 신규 생성 및 해시 보관 (`createApiKey`)
  2. **`GetApiKeysService`**: API 키 목록 조회 (`getApiKeys`)
  3. **`UpdateApiKeyNameService`**: API 키 이름 수정 (`updateApiKeyName`)
  4. **`RevokeApiKeyService`**: API 키 만료/폐기 처리 (`revokeApiKey`)
- **공통/재사용 의존성**: `OrganizationAccessHandler`, `UserRepository`, `ApiKeyRepository`, `ApiKeyQueryDao`

### ② Organization 도메인
- **기존**: `OrganizationService`
- **리팩토링 분할**:
  1. **`CreateDefaultOrganizationService`**: 신규 가입 시 기본 조직 자동 프로비저닝 (`createDefaultOrganizationForNewUser`)
  2. **`GetMyOrganizationsService`**: 유저의 소속 조직 목록 요약 조회 (`getOrganizationsForUser`)
  3. **`GetOrganizationDetailService`**: 조직 상세 조회 (`getOrganizationDetail`)
  4. **`GetOrganizationMembersService`**: 조직원 목록 및 역할 조회 (`getOrganizationMembers`)
  5. **`UpdateOrganizationNameService`**: 조직 이름 변경 (`updateOrganizationName`)
- **Access 검증 위임 코드 정리**: 기존 `OrganizationService.requireOwner` / `requireMember` 와 같은 껍데기 위임 함수를 완전히 삭제하고, 해당 검증이 필요한 서비스들은 내부에서 **`OrganizationAccessHandler`**를 직접 주입받아 사용하도록 리팩토링합니다.

### ③ Webhook 도메인
- **기존**: `WebhookEndpointService`
- **리팩토링 분할**:
  1. **`CreateWebhookEndpointService`**: 웹훅 엔드포인트 등록 (`createWebhookEndpoint`)
  2. **`GetWebhookEndpointsService`**: 특정 조직의 웹훅 목록 조회 (`getWebhookEndpoints`)
  3. **`UpdateWebhookEndpointService`**: URL 및 활성화 상태 변경 (`updateWebhookEndpoint`)
  4. **`DeleteWebhookEndpointService`**: 웹훅 엔드포인트 물리 삭제 (`deleteWebhookEndpoint`)
- **공통/재사용 의존성**: `OrganizationAccessHandler`, `WebhookEndpointRepository`

### ④ Auth 도메인
- **기존**: `AuthService`
- **리팩토링 분할**:
  1. **`OAuth2LoginService`**: Google 구글 로그인 성공 후 계정 조회/생성 및 세션 발급 (`handleOAuth2Login`)
  2. **`RefreshSessionTokenService`**: 만료 임박한 세션 토큰 로테이션 처리 (`refreshSessionTokens`)
  3. **`LogoutSessionService`**: 세션 토큰 만료 처리 (`logoutSession`)
- **공통/재사용 의존성**: `UserRepository`, `AccountRepository`, `SessionRepository`, `TokenProvider`, `RefreshTokenGenerator`, `OrganizationProvisioningHandler`

### ⑤ Onboarding / User / Analysis 도메인
- **기존**: `OnboardingService`, `UserService`, `AnalysisQueryService`
- **단일 기능 명확화 개칭**:
  - `OnboardingService` ➔ **`SubmitOnboardingProfileService`**
  - `UserService` ➔ **`GetCurrentUserService`**
  - `AnalysisQueryService` ➔ **`GetAnalysisDetailService`**
- **특기 사항**: `AnalysisAdmissionPipeline`은 이미 제거되었으므로, 분석 접수 시 `QuotaGate` 주입은 `AnalysisReceiptService`로 바로 유지합니다.

---

## 4. 테스트 가이드라인 세부사항
- **단위 테스트 (Unit Test)**: Kotest (`DescribeSpec`) 및 MockK 사용. 기존 통합/대형 서비스 테스트 파일을 쪼개진 단위 서비스 테스트 파일들로 해체하여 매칭합니다.
- **통합 테스트 (Integration Test)**: JUnit 5 및 `AbstractIntegrationTest` 활용.
- **테스트 명명 규약**: 모든 테스트 시나리오 설명(Kotest `describe/it` 및 JUnit `@Test` 메서드명)은 **한글**로 명명하여 비즈니스 유스케이스 의미를 정확하게 노출합니다.
