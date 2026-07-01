# Single-Purpose Services Conversion Design Spec

## 1. 개요
`realillust-server` 전반의 모든 비즈니스 레이어 서비스를 유스케이스 단위의 **단일 기능 서비스(Single-Purpose Service) 패턴**으로 일괄 전환하여 관심사를 분리하고 결합도를 낮춥니다.

## 2. 패키지 아키텍처 및 의존성 흐름

```mermaid
flowchart TD
    Controller["Controller (Web)"] --> Service["Service (단일 책임 구현체)"]
    Service --> Handler["Handler (Application 계층 내 재사용/조율 컴포넌트)"]
    Service --> Repository["Repository / QueryDao (DB)"]
    Handler --> Repository
```

- **규칙 1**: 하나의 서비스 클래스는 오직 한 가지 비즈니스 유스케이스(책임)만 맡으며, 스프링 빈(`@Service`)으로 직접 선언하되 접미사는 **`Service`**로 통일합니다 (예: `CreateApiKeyService`).
- **규칙 2**: 불필요한 포트 인터페이스 선언을 배제하고 단일 클래스 구현체로 직접 사용하여 보일러플레이트(YAGNI 위반)를 방지합니다.
- **규칙 3**: `Service -> Service` 직접 의존을 엄격히 금지하고, 공통/재사용 로직은 `Handler` 계층으로 위임합니다.

---

## 3. 세부 리팩토링 분할 설계

### ① API Key 도메인
* **기존**: `ApiKeyService`
* **분할**:
  1. **`CreateApiKeyService`**: API 키 신규 생성 (`createApiKey`)
  2. **`GetApiKeysService`**: API 키 리스트 조회 (`getApiKeys`)
  3. **`UpdateApiKeyNameService`**: API 키 이름 변경 (`updateApiKeyName`)
  4. **`RevokeApiKeyService`**: API 키 폐기 (`revokeApiKey`)

### ② Organization 도메인
* **기존**: `OrganizationService`
* **분할**:
  1. **`CreateDefaultOrganizationService`**: 신규 사용자의 기본 조직 생성 (`createDefaultOrganizationForNewUser`)
  2. **`GetMyOrganizationsService`**: 본인의 조직 목록 조회 (`getOrganizationsForUser`)
  3. **`GetOrganizationDetailService`**: 조직 상세 조회 (`getOrganizationDetail`)
  4. **`GetOrganizationMembersService`**: 조직원 목록 조회 (`getOrganizationMembers`)
  5. **`UpdateOrganizationNameService`**: 조직 이름 변경 (`updateOrganizationName`)
* **Access 검증 간소화**: `requireOwner`, `requireMember` 위임 메소드는 제거하고, 소비처에서 `OrganizationAccessHandler`를 직접 주입받아 사용하도록 정리합니다.

### ③ Webhook 도메인
* **기존**: `WebhookEndpointService`
* **분할**:
  1. **`CreateWebhookEndpointService`**: 웹훅 엔드포인트 생성 (`createWebhookEndpoint`)
  2. **`GetWebhookEndpointsService`**: 웹훅 엔드포인트 목록 조회 (`getWebhookEndpoints`)
  3. **`UpdateWebhookEndpointService`**: 웹훅 엔드포인트 수정 (`updateWebhookEndpoint`)
  4. **`DeleteWebhookEndpointService`**: 웹훅 엔드포인트 삭제 (`deleteWebhookEndpoint`)

### ④ Auth 도메인
* **기존**: `AuthService`
* **분할**:
  1. **`OAuth2LoginService`**: OAuth2 구글 로그인 및 세션 처리 (`handleOAuth2Login`)
  2. **`RefreshSessionTokenService`**: 세션 토큰 재발급 (`refreshSessionTokens`)
  3. **`LogoutSessionService`**: 세션 로그아웃 (`logoutSession`)

### ⑤ Onboarding / User / Analysis 도메인
* **기존**: `OnboardingService`, `UserService`, `AnalysisQueryService`
* **개칭 (단일 책임 명확화)**:
  * `OnboardingService` ➔ **`SubmitOnboardingProfileService`**
  * `UserService` ➔ **`GetCurrentUserService`**
  * `AnalysisQueryService` ➔ **`GetAnalysisDetailService`**

---

## 4. 검증 계획
- **의존성 갱신**: 모든 Controller, Security, Interceptor 및 관련 단위 테스트에서 기존 `Service` 주입부를 쪼개진 `Service` 주입으로 갱신합니다.
- **테스트 정합성**: 각 서비스에 대응하는 Kotest 단위 테스트 파일을 매칭 생성하고, 전체 테스트(157개 케이스) 통과를 확인합니다.
