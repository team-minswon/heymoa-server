# Single-Purpose Services Conversion Plan

이 문서는 `realillust-server` 프로젝트 전반의 비즈니스 레이어 서비스를 단일 기능 서비스 패턴으로 전환하고 테스트 코드를 전면 복구 및 보강하기 위한 세부 로드맵입니다.

---

## 1. 작업 범위 요약

| 대상 도메인 | 기존 서비스 | 신규 유스케이스 서비스 | 단위 테스트 전략 |
| :--- | :--- | :--- | :--- |
| **Onboarding** | `OnboardingService` | `SubmitOnboardingProfileService` | Kotest 단위 테스트 이관 |
| **User** | `UserService` | `GetCurrentUserService` | Kotest 단위 테스트 이관 |
| **Analysis** | `AnalysisQueryService` | `GetAnalysisDetailService` | Kotest 단위 테스트 신설 |
| **Webhook** | `WebhookEndpointService` | `CreateWebhookEndpointService`<br/>`GetWebhookEndpointsService`<br/>`UpdateWebhookEndpointService`<br/>`DeleteWebhookEndpointService` | 각 서비스별 Kotest 단위 테스트 신설 |
| **ApiKey** | `ApiKeyService` | `CreateApiKeyService`<br/>`GetApiKeysService`<br/>`UpdateApiKeyNameService`<br/>`RevokeApiKeyService` | 기존 `ApiKeyServiceTest`를 4개 단위 테스트 파일로 해체 및 이관 |
| **Organization** | `OrganizationService` | `CreateDefaultOrganizationService`<br/>`GetMyOrganizationsService`<br/>`GetOrganizationDetailService`<br/>`GetOrganizationMembersService`<br/>`UpdateOrganizationNameService` | 각 서비스별 단위 테스트 이관 및 외부 의존성(requireOwner/Member)을 `OrganizationAccessHandler` 직접 호출로 전환 |
| **Auth** | `AuthService` | `OAuth2LoginService`<br/>`RefreshSessionTokenService`<br/>`LogoutSessionService` | 각 서비스별 단위 테스트 분할 이관 |

---

## 2. 세부 이행 단계 및 체크리스트

### Phase 1: Onboarding, User, Analysis 서비스 전환 (단순 개칭 및 신설)
- [ ] `OnboardingService` ➔ `SubmitOnboardingProfileService`
  - [ ] `SubmitOnboardingProfileService.kt` 생성 및 구현
  - [ ] `OnboardingV1Controller.kt` 의존성 변경
  - [ ] `OnboardingServiceTest.kt` ➔ `SubmitOnboardingProfileServiceTest.kt` 이관
  - [ ] `OnboardingService.kt` 및 `OnboardingServiceTest.kt` 삭제
- [ ] `UserService` ➔ `GetCurrentUserService`
  - [ ] `GetCurrentUserService.kt` 생성 및 구현
  - [ ] `UserV1Controller.kt` 의존성 변경
  - [ ] `UserServiceTest.kt` ➔ `GetCurrentUserServiceTest.kt` 이관
  - [ ] `UserService.kt` 및 `UserServiceTest.kt` 삭제
- [ ] `AnalysisQueryService` ➔ `GetAnalysisDetailService`
  - [ ] `GetAnalysisDetailService.kt` 생성 및 구현
  - [ ] `AnalysisV1Controller.kt` 의존성 변경
  - [ ] `GetAnalysisDetailServiceTest.kt` 단위 테스트 신설 (한글 스펙 적용)
  - [ ] `AnalysisQueryService.kt` 삭제
- [ ] 빌드 정합성 체크 (`./gradlew spotlessApply && ./gradlew compileKotlin compileTestKotlin`)

### Phase 2: Webhook 서비스 해체 및 분할
- [ ] `WebhookEndpointService` ➔ 4개 서비스 분할 (`Create`, `Get`, `Update`, `Delete`)
  - [ ] `CreateWebhookEndpointService.kt` 생성 및 구현
  - [ ] `GetWebhookEndpointsService.kt` 생성 및 구현
  - [ ] `UpdateWebhookEndpointService.kt` 생성 및 구현
  - [ ] `DeleteWebhookEndpointService.kt` 생성 및 구현
  - [ ] `WebhookEndpointV1Controller.kt` 의존성 주입부를 4개 서비스로 교체 및 호출 변경
  - [ ] `WebhookEndpointService.kt` 삭제
- [ ] Webhook 단위 테스트 작성
  - [ ] 4개 서비스 각각에 대응하는 Kotest 기반 단위 테스트 생성 (한글 스펙 준수)
- [ ] 빌드 정합성 체크 (`./gradlew spotlessApply && ./gradlew compileKotlin compileTestKotlin`)

### Phase 3: ApiKey 서비스 해체 및 분할
- [ ] `ApiKeyService` ➔ 4개 서비스 분할 (`Create`, `Get`, `Update`, `Revoke`)
  - [ ] `CreateApiKeyService.kt` 생성 및 구현
  - [ ] `GetApiKeysService.kt` 생성 및 구현
  - [ ] `UpdateApiKeyNameService.kt` 생성 및 구현
  - [ ] `RevokeApiKeyService.kt` 생성 및 구현
  - [ ] `ApiKeyV1Controller.kt` 의존성 주입부 교체
  - [ ] `ApiKeyService.kt` 삭제
- [ ] ApiKey 단위 테스트 해체 및 재배치
  - [ ] 기존 `ApiKeyServiceTest.kt` 내용을 4개 단위 테스트 파일로 정밀 분배 및 한글 명세로 작성
  - [ ] `ApiKeyServiceTest.kt` 삭제
- [ ] 빌드 정합성 체크 (`./gradlew spotlessApply && ./gradlew compileKotlin compileTestKotlin`)

### Phase 4: Organization 서비스 해체 및 의존성 간소화
- [ ] `OrganizationService` ➔ 5개 서비스 분할
  - [ ] `CreateDefaultOrganizationService.kt` 생성 및 구현
  - [ ] `GetMyOrganizationsService.kt` 생성 및 구현
  - [ ] `GetOrganizationDetailService.kt` 생성 및 구현
  - [ ] `GetOrganizationMembersService.kt` 생성 및 구현
  - [ ] `UpdateOrganizationNameService.kt` 생성 및 구현
  - [ ] `OrganizationV1Controller.kt` 의존성 주입부 교체
  - [ ] `OrganizationService.kt` 삭제
- [ ] **Access 검증 다이렉트 이관 (중요)**
  - [ ] 기존 `OrganizationService.requireOwner`/`requireMember` 를 거쳐가던 외부 서비스들을 검색하여 모두 `OrganizationAccessHandler` 직접 참조로 변환
- [ ] Organization 단위 테스트 작성 및 기존 테스트 정리
- [ ] 빌드 정합성 체크 (`./gradlew spotlessApply && ./gradlew compileKotlin compileTestKotlin`)

### Phase 5: Auth 서비스 해체 및 최종 통합 검증
- [ ] `AuthService` ➔ 3개 서비스 분할 (`OAuth2Login`, `RefreshSessionToken`, `LogoutSession`)
  - [ ] `OAuth2LoginService.kt` 생성 및 구현
  - [ ] `RefreshSessionTokenService.kt` 생성 및 구현
  - [ ] `LogoutSessionService.kt` 생성 및 구현
  - [ ] `AuthV1Controller.kt` 의존성 주입부 교체
  - [ ] `OAuth2AuthenticationSuccessHandler.kt` 의존성 주입부 교체
  - [ ] `AuthService.kt` 삭제
- [ ] Auth 단위 테스트 분할 이관
  - [ ] 3개 서비스에 대한 Kotest 단위 테스트 작성 및 기존 테스트 삭제
- [ ] 프로젝트 전체 통합 및 회귀 테스트 동작 검증 (`./gradlew spotlessApply && ./gradlew test`)
