# HeyMoa API 배포

> 🔴 **2026-09-02 — EC2 배포는 없어졌다.** 서버는 ECS Fargate 에서 돈다(APP-534).
> `deploy/app/compose.yml` 과 `deploy.sh` 는 지웠고 EC2 인스턴스도 종료했다.
> 그 절차가 필요하면 git 이력에 있다 — `git log -- deploy/app/compose.yml`.
>
> **이 문서에 남은 것은 배포 수단이 바뀌어도 그대로인 것들이다** — 시크릿을 다루는 법,
> 오디오 S3, 관측. 배포 절차 자체는 아래로 갔다.

## 지금 배포하는 법

**손으로 누른다.** GitHub Actions 의 `Deploy` 워크플로에 배포할 커밋 SHA 40자를 넣는다.

```
Actions → Deploy → Run workflow → sha: <커밋 SHA>
```

하는 일은 셋이다. ECR 에 그 SHA 이미지가 있는지 보고 → 지금 리비전을 복사해 `image` 만
바꿔 등록하고 → 서비스를 갱신한다. **되돌리기는 같은 칸에 직전 SHA 를 넣는 것**이라
절차가 하나뿐이다.

이미지는 `dev`·`main` push 때 `ci.yml` 의 `image` 잡이 굽는다. **테스트가 초록인 커밋만**
이미지가 되므로, 태그 목록이 곧 되돌릴 수 있는 지점의 목록이다.

배포는 롤링이다(`minimumHealthyPercent: 100` / `maximumPercent: 200`). 새 태스크가 뜬 뒤 옛 태스크가 내려가고, 진행 중인 녹음은
옛 태스크가 새 태스크로 넘긴다(`TranscriptionDrainScheduler`). 넘기기가 정상 길로 열렸는지는 로그 `전사 드레인 시작: trigger=` 로
본다 — `control_plane` 이 정상이고 `alb_unknown`·`alb_timeout`·`shutdown` 은 폴백이다. 부착·전사 경로를 건드린 배포는 진행 중인
녹음이 없을 때 누른다: 새 리비전의 부착이 깨져 있으면 넘긴 녹음이 30초 뒤 멈춘다.

`Dockerfile` 은 이 디렉터리에 그대로 있다 — `ci.yml` 이 그것으로 이미지를 굽는다. 타깃이 둘이다.
`--target` 없이 부르면 소스에서 굽고(`runtime`), CI 는 `build` 잡의 jar 를 COPY 만 하는
`prebuilt` 를 부른다(APP-745).

### 러너가 없을 때

잡은 저장소 변수 `RUNNER` 가 가리키는 러너에서 돈다(`gorae` = self-hosted, 비우면 호스티드 ARM).
gorae 가 죽었으면 변수를 지워 호스티드로 넘긴다(무료 분이 남아 있어야 한다).

```
gh variable delete RUNNER -R team-minswon/heymoa-server
```

둘 다 안 되면 Actions 를 거치지 않고 **이미 등록된 옛 리비전**으로 되돌린다. 새 이미지는 못 올리지만
되돌리기는 된다.

```
aws ecs update-service --cluster heymoa --service heymoa-server --task-definition heymoa-server:<리비전>
```

gorae 에는 `heymoa-runner-prune.timer` 가 매일 18:30 UTC 에 72시간 넘은 도커 캐시를 지운다.

## 앱 설정 Secret (APP-260)

앱 설정은 Secrets Manager의 **`heymoa/server/prod`** 에 JSON 하나로 둔다. ECS 태스크 정의가
`secrets[].valueFrom` 으로 **키마다 하나씩** 가리킨다(`heymoa/server/prod-vqXAje:KEY::`).
값은 태스크가 뜰 때 해석되므로 **바꾼 값은 새 태스크가 떠야 반영된다.** 예전에는 저장소 루트의
`.env.prod` 파일이 이 자리였다 — 파일은 EC2를 잃으면 같이 잃고, 두 서비스의 설정 보관
방식이 달라 heymoa-ai(`heymoa/ai/prod`)와 절차가 갈라졌다.

현재 필요한 키는 다음과 같다. **값은 전부 JSON 문자열이고 개행이 없어야 한다.** 숫자도
따옴표로 감싼다(`"DB_PORT": "5432"`). ⚠️ **이제 이것을 배포 전에 검사해 주는 것이 없다** —
`deploy.sh` 가 하던 일이고, 태스크 정의는 값을 그대로 주입한다.

특히 **JSON `null`을 넣으면 안 된다.** 값이 `null`이면 변환이 `KEY=null`이라는 *문자열*을
만들고, compose의 `${VAR:?}`는 값이 들어왔다고 보고 통과시킨다. `INTERNAL_API_TOKEN`이
그렇게 되면 서버가 `"null"`을 공유 시크릿으로 쓰면서 정상 기동한다. 비워둘 키는 `null`이
아니라 빈 문자열(`""`)을 쓴다.

| 키 | 비고 |
|---|---|
| `DB_HOST` `DB_PORT` `DB_NAME` | RDS endpoint·포트·데이터베이스. 비밀이 아니지만 같이 둔다 |
| `OAUTH2_GOOGLE_CLIENT_ID` `OAUTH2_GOOGLE_CLIENT_SECRET` | |
| `ACCESS_TOKEN_SECRET` `REFRESH_TOKEN_HASH_SECRET` | |
| `SONIOX_API_KEY` | 받아쓰기 업체(APP-417). **필수** — 비우면 전사 연결이 거절된다 |
| `AUDIO_S3_BUCKET` | 오디오 적재(APP-416). 비우면 적재를 안 한다 |
| `PYANNOTE_API_KEY` `PYANNOTE_WEBHOOK_SECRET` | 화자 분리(APP-419). 비우면 화자 분리가 안 돈다. secret 은 webhook 본문 서명 검증에만 쓴다 |
| `INTEGRATION_TOKEN_ENCRYPTION_KEY` `INTEGRATION_TOKEN_ENCRYPTION_SALT` `INTEGRATION_OAUTH_STATE_KEY` `INTERNAL_API_TOKEN` `OAUTH2_LINEAR_CLIENT_ID` `OAUTH2_LINEAR_CLIENT_SECRET` `OAUTH2_GITHUB_CLIENT_ID` `OAUTH2_GITHUB_CLIENT_SECRET` | 도구 연동(APP-68). **8개 전부 필수** — 없으면 컨테이너가 기동에 실패한다 |
| `ANALYSIS_AI_BASE_URL` `ANALYSIS_AI_CALLBACK_BASE_URL` | heymoa-ai 별도 EC2(APP-190). **둘 다 필수** |
| `ANALYSIS_FINAL_SUMMARY_INPUTS` | 회의 뒤 분석 입력 전환 플래그. 값과 전환 조건은 `application.yml`의 `analysis.final-summary-inputs`를 따릅니다. ECS 태스크 정의가 이 키를 참조합니다 |
| `MAIL_UNSUBSCRIBE_SIGNING_KEY` | 메일 수신 거부 링크 서명 키. ECS 태스크 정의가 이 키를 참조합니다 |
| `OTEL_EXPORTER_OTLP_HEADERS` | 관측(APP-254). **필수.** 값은 `Authorization=Basic base64("인스턴스ID:glc_토큰")` **전체**다 — `glc_` 토큰 자체가 아니고, `Authorization=Basic ` 접두도 값에 들어 있다. 2026-09-02에 `GRAFANA_CLOUD_OTLP_TOKEN`을 대체했다 |
| `AWS_SQS_LISTENER_ENABLED` | 큐 소비자. **평소엔 넣지 않는다**(기본 `true`). 리스너가 기동에서 `GetQueueUrl` 을 기다려 SQS 가 안 닿으면 컨테이너가 통째로 안 뜨는데, `false` 를 넣으면 소비자만 떼고 뜬다 — 사고 때의 탈출구다. **빈 값으로 두지 않는다**, 빈 문자열은 꺼진 것으로 읽힌다 |
| `INVITATION_EMAIL_ENABLED` | 초대 이메일 SES 발송(APP-148). `true`가 아니면 초대는 만들어지지만 메일이 안 간다(no-op 발송자). **AWS 액세스 키를 함께 넣지 않는다** — 자격증명은 태스크 역할 `heymoa-ecs-task-role` 에서 온다. SES가 샌드박스인 동안은 인증된 수신자에게만 도착한다 |
| `ONBOARDING_MAIL_ENABLED` | 첫 가입 안내 메일 자동 발송(PRO-73). `true`가 아니면 예약 행은 만들지만 보내지 않는다. 켜기 전에 `onboarding_mail_schedules` 의 `PENDING` 행에서 보내지 않을 사용자(팀·시험 계정)를 `CANCELLED`(+`skipped_reason`)로 바꾼다. 기준 가입 시각·간격·발송 시각의 기본값은 `OnboardingMailProperties` 가 정본이다 |

`DB_USERNAME`·`DB_PASSWORD`는 **여기 넣지 않는다.** RDS 관리형 Secret이 7일마다 회전하므로
복사해두면 회전 즉시 낡는다. **태스크 정의가 `rds!db-...` 를 직접 가리킨다** — `username`·
`password` 두 키를 `secrets` 에 따로 둔다.

### Secret을 다루는 두 가지 원칙

아래 명령들이 왜 이런 모양인지의 이유다. 편해 보이는 축약형이 전부 이 둘을 어긴다.

1. **Secret을 명령줄 인자에 두지 않는다.** `--secret-string "$(...)"`처럼 쓰면 값이 프로세스
   인자로 들어가고, 같은 호스트의 다른 사용자가 `ps`나 `/proc/<pid>/cmdline`으로 읽는다.
   `/proc/<pid>/cmdline`은 다른 사용자에게도 열려 있다. 표준입력으로 넘기고
   `--secret-string file:///dev/stdin`을 쓴다.
2. **Secret을 파일에 떨구지 않는다.** 꼭 필요하면 `umask 077`을 먼저 건다. 기본 `umask 022`로
   만든 파일은 지우기 전까지 누구나 읽을 수 있고, `shred`는 그 창을 좁힐 뿐 없애지 못한다.

3. **Secret을 명령문에 타이핑하지 않는다.** 히스토리가 켜진 셸에서 `KEY='실제값'`을 실행하면
   `~/.bash_history`에 평문으로 남는다. `read -rs`로 받는다 — 화면에도 히스토리에도 안 남는다.

값을 셸 변수로 넘길 때도 `jq --arg`가 아니라 `env.VAR`를 쓴다. `--arg`는 값을 jq의 인자에
실어 다시 1번에 걸린다. 환경변수는 같은 사용자와 root만 읽는다.

### 값을 바꿀 때

전체를 덮어쓰는 API라 한 키만 바꾸려면 읽어서 병합한 뒤 다시 쓴다. 값은 화면·인자·히스토리
어디에도 남지 않는다.

```bash
read -rsp 'SONIOX_API_KEY: ' NEW_VALUE && echo
export NEW_VALUE

aws secretsmanager get-secret-value --region ap-northeast-2 \
  --secret-id heymoa/server/prod --query SecretString --output text --no-cli-pager \
  | jq -c 'if env.NEW_VALUE == null then error("NEW_VALUE is not exported") else .SONIOX_API_KEY = env.NEW_VALUE end' \
  | aws secretsmanager put-secret-value --region ap-northeast-2 \
      --secret-id heymoa/server/prod \
      --secret-string file:///dev/stdin

unset NEW_VALUE
```

**`export`를 빼지 않는다.** `NEW_VALUE=... aws ... | jq ...` 형태로 앞에 붙이면 그 할당은
파이프라인의 **첫 명령에만** 적용된다. `jq`는 변수를 못 보고 `env.NEW_VALUE`가 `null`이 되어
**대상 키를 `null`로 덮어쓴다.** Secrets Manager는 그것을 그대로 저장하고, 다음 배포에서
빈 값으로 앱이 뜬다.

바꾼 뒤에는 **새 태스크가 떠야 반영된다.** 코드가 그대로면
`aws ecs update-service --cluster heymoa --service heymoa-server --force-new-deployment` 다 —
태스크 정의가 안 바뀌므로 이때가 그 플래그를 쓰는 자리다.

### 최초 생성 — Secret을 새로 만들 때만

dotenv를 JSON으로 바꿔 그대로 흘려보낸다. 중간 파일을 만들지 않으므로 지울 것도 없다.

**아래 변환기는 dotenv 파서가 아니다.** 줄을 첫 `=`에서 자를 뿐이라 따옴표·인라인 주석·
이스케이프를 해석하지 못한다. compose는 `KEY="abc"`를 `abc`로 읽지만 이 변환기는 따옴표까지
포함한 `"abc"`를 저장한다 — 토큰이나 키가 그 형태였다면 **배포는 성공하고 인증만 조용히
실패한다.** 그래서 변환 전에 그런 줄이 있는지 먼저 본다.

```bash
# 1. 지원하지 않는 문법 탐지. 출력이 있으면 그 줄은 손으로 옮긴다 (따옴표를 벗기고,
#    인라인 주석을 지우고, 이스케이프를 실제 값으로 편 뒤 다시 돌린다).
grep -nE '=[[:space:]]*["'"'"']|[[:space:]]#|\\' .env.prod
```

출력이 없는 것을 확인한 뒤에 옮긴다.

```bash
readonly ENV_TO_JSON='[inputs
  | select(length > 0 and (startswith("#") | not))
  | split("=")
  | {(.[0]): (.[1:] | join("="))}] | add'

# 2. 개행이 든 값도 이 방식으로는 옮길 수 없다. 출력이 없어야 한다.
jq -Rn "${ENV_TO_JSON}" < .env.prod | jq -r 'to_entries[] | select(.value | test("\n")) | .key'

# 3. 옮긴다.
jq -Rn "${ENV_TO_JSON}" < .env.prod \
  | aws secretsmanager create-secret --region ap-northeast-2 \
      --name heymoa/server/prod \
      --description "heymoa-server runtime secrets" \
      --secret-string file:///dev/stdin
```

옮긴 뒤 키가 빠지지 않았는지 센다. 값은 보지 않는다.

```bash
aws secretsmanager get-secret-value --region ap-northeast-2 \
  --secret-id heymoa/server/prod --query SecretString --output text --no-cli-pager \
  | jq -r 'keys[]' | wc -l
grep -cvE '^\s*(#|$)' .env.prod
```

IAM은 운영자 세션에서 붙인다. **태스크 안에서 실행하면 `AccessDenied`가 난다** — 인스턴스
Role에는 `iam:PutRolePolicy`가 없고, 자기 자신에게 권한을 주는 것도 옳지 않다.

```bash
aws iam put-role-policy --role-name heymoa-ecs-task-role \
  --policy-name heymoa-server-secret-read \
  --policy-document '{
    "Version":"2012-10-17",
    "Statement":[{
      "Effect":"Allow",
      "Action":"secretsmanager:GetSecretValue",
      "Resource":"arn:aws:secretsmanager:ap-northeast-2:110080810555:secret:heymoa/server/prod-*"
    }]
  }'
```

끝의 `-*`를 빼지 않는다. Secrets Manager가 이름 뒤에 6자리 무작위 suffix를 붙이므로 정확한
이름만 적으면 **권한이 매칭되지 않는다.**

초대 이메일(APP-148)을 켤 환경이면 SES 정책도 같이 붙인다. 같은 운영자 세션에서 실행한다.

```bash
aws iam put-role-policy --role-name heymoa-ecs-task-role \
  --policy-name heymoa-ses-send \
  --policy-document '{
    "Version":"2012-10-17",
    "Statement":[{
      "Sid":"SendInvitationEmail",
      "Effect":"Allow",
      "Action":"ses:SendEmail",
      "Resource":[
        "arn:aws:ses:ap-northeast-2:110080810555:identity/heymoa.app",
        "arn:aws:ses:ap-northeast-2:110080810555:configuration-set/my-first-configuration-set"
      ]
    }]
  }'
```

**`Resource`를 자격증명 하나로 좁히지 않는다.** SES 계정에 기본 구성 세트가 지정돼 있으면
발송 한 번이 리소스 두 개(도메인 자격증명 + 구성 세트)에 대해 권한 검사를 받고, 하나만
허용하면 `AccessDeniedException`으로 떨어진다. 앱 로그는 PII 보호로 `errorCode`만 남겨
**어느 리소스가 막혔는지 안 보이므로**, 403이 나면 태스크 역할을 가장해 직접 쏴서 전체 메시지를 본다.

```bash
aws sesv2 send-email --region ap-northeast-2 --from-email-address no-reply@heymoa.app \
  --destination ToAddresses=<인증된주소> \
  --content 'Simple={Subject={Data=권한 테스트,Charset=UTF-8},Body={Text={Data=SES IAM 확인용,Charset=UTF-8}}}'
```

정책 저장 후 전파에 수십 초가 걸린다. 바로 재시도해서 같은 403을 보고 정책이 틀렸다고
오진하지 않는다.

### SES 전달 신호 (APP-1305, 2026-10-23 확인)

**「발송 성공」은 SES 접수다. 전달이 아니다.** `mail.send{outcome=sent}` 와 제품 사건 `..._sent`
(`invitation_email_sent`·`meeting_paused_reminder_sent`·`meeting_auto_end_notice_sent`)는 `SendEmail` 이
성공한 순간에 찍힌다. 억제 목록에 걸려 버려진 메일도 `sent` 다. 전달·반송·컴플레인은 아래 구성 세트
이벤트만 말한다.

계정: 서울, 프로덕션 액세스, 일일 5만·초당 14, `EnforcementStatus=HEALTHY`.
최근 14일(10-09~10-23) `Send` 29 · `Delivery` 28 · `Bounce` 1 · `Complaint` 1 — 반송·컴플레인은 10-22 시뮬레이터 시험분.

**DNS** — `dig` 읽기 전용, 2026-10-23

| 레코드 | 값 | 판정 |
|---|---|---|
| DKIM | CNAME 3개 → `*.dkim.amazonses.com`, SES `DkimAttributes.Status=SUCCESS`·서명 켬 | 통과. DMARC 정렬은 이것으로 된다 |
| SPF `heymoa.app` | `v=spf1 include:_spf.mx.cloudflare.net ~all` | Cloudflare 수신용. SES 는 기본 MAIL FROM(`amazonses.com`)이라 SPF 는 정렬되지 않는다 |
| DMARC `_dmarc` | `v=DMARC1; p=none; rua=mailto:…@dmarc-reports.cloudflare.net` | 보고서는 Cloudflare DMARC Management 로 모인다(10-22 사람이 설정) |

사람이 할 것(급하지 않음)

- [ ] DMARC 보고서로 정렬 실패가 없는지 몇 주 본 뒤 `p=quarantine` 검토
- [ ] 원하면 커스텀 MAIL FROM(`mail.heymoa.app` MX·SPF)으로 SPF 정렬 추가

**구성 세트** — `my-first-configuration-set`. 도메인 identity `heymoa.app` 의 **기본 구성 세트**라
`SesEmailSender` 가 이름을 넘기지 않아도 모든 발송에 붙는다(그래서 코드 설정이 없다). IAM 이 identity 와
구성 세트 두 리소스를 다 허용해야 하는 까닭이 이것이다(위 정책).

이벤트 대상 `heymoa-delivery-cloudwatch`: `SEND`·`DELIVERY`·`BOUNCE`·`COMPLAINT`·`REJECT`·`DELIVERY_DELAY`·
`RENDERING_FAILURE` → CloudWatch `AWS/SES`(차원 `ses:configuration-set`).

**경보 → 중단선** — 전부 SNS `heymoa-alerts` → Slack #alert. 10-22 메일박스 시뮬레이터 반송·컴플레인으로
두 건수 경보가 #alert 에 실제로 도착했다.

| 경보 | 지표 | 조건 | AWS 기준 |
|---|---|---|---|
| `heymoa-ses-bounce-count` | `HeyMoa/SES PermanentBounce`(아래) | 5분 합 ≥ 1 | — |
| `heymoa-ses-complaint-count` | `Complaint` | 5분 합 ≥ 1 | — |
| `heymoa-ses-bounce-rate` | `Reputation.BounceRate` | 1시간 ≥ 2% | 5% 검토 · 10% 중지 가능 |
| `heymoa-ses-complaint-rate` | `Reputation.ComplaintRate` | 1시간 ≥ 0.05% | 0.1% 검토 · 0.5% 중지 가능 |

- **반송 건수 경보는 영구 반송만 센다.** `AWS/SES Bounce` 는 받는 쪽 사서함이 가득 찬 일시 반송(`Transient`)까지
  세서 우리 발송과 무관하게 울렸다(2026-11-04). 그래서 서버 로그 지표 필터 `heymoa-ses-permanent-bounce`
  (`/ecs/heymoa-server`, 패턴 `"SES 전달 이벤트 수신" "eventType=BOUNCE" -"bounceType=Transient"`)가 만드는
  `HeyMoa/SES PermanentBounce` 를 본다. 서버도 일시 반송은 WARN 으로만 남긴다. 서버가 이벤트를 못 받으면
  이 경보도 못 울리므로 `heymoa-ses-feedback-dlq` 경보와 같이 본다.
- **내부 워크스페이스 단계는 비율이 아니라 절대 건수로 판정한다.** 분모가 수십 통이라 비율은 한 통에
  출렁인다. 반송 또는 컴플레인 1건 = 그 메일 종류를 멈추고 원인을 본다.
- 비율 경보는 공개 단계용이다. 기준: [Sending review FAQ](https://docs.aws.amazon.com/ses/latest/dg/faqs-enforcement.html)(반송 Q4, 컴플레인 피드백 루프 Q5).
- **컴플레인 0건은 불만 없음이 아니다.** Gmail 은 컴플레인을 SES 에 주지 않는다. 수신거부 건수와 문의를 같이 본다.

**억제 목록** — 계정 수준, 사유 `BOUNCE`·`COMPLAINT` 켬. 2026-10-23 1건(`BOUNCE`). 주소를 보지 않고 개수만 센다.

```bash
aws sesv2 list-suppressed-destinations --profile heymoa --region ap-northeast-2 \
  --query 'length(SuppressedDestinationSummaries)'
```

억제된 주소로 보내면 SES 는 **거절하지 않고 접수한 뒤 보내지 않는다.** 그 메일은 `Bounce`·`Complaint`
지표에는 세지만 `Reputation.*Rate` 에는 안 들어가고, 일일 한도는 쓴다
([account-level suppression list](https://docs.aws.amazon.com/ses/latest/dg/sending-email-suppression-list.html) 「considerations」).
그래서 앱은 `sent` 로 기록하고, 건수 경보가 울린다.

**보는 곳** — Grafana 에 CloudWatch 데이터소스가 없다(2026-10-23 확인). SES 지표는 콘솔에서 본다.

- CloudWatch → 지표 → `AWS/SES` → 「계정 지표」(`Send`·`Delivery`·`Reputation.BounceRate`·`Reputation.ComplaintRate`)
  또는 `ses:configuration-set` = `my-first-configuration-set`
- SES 콘솔 → 「평판 지표」(계정 상태와 두 비율)
- 앱 쪽 접수 건수는 Grafana `mail_send_total`(`kind`·`outcome`)

### SES 전달 이벤트 진단 (APP-1494)

구성 세트의 기존 `heymoa-events-eventbridge` 대상 → 기본 EventBridge 버스 →
[`ses-feedback.yml`](ses-feedback.yml)의 전용 규칙·SQS → `SesFeedbackListener` 순서입니다.
기존 CloudWatch 대상과 건수·비율 경보는 그대로 둡니다. `RENDERING_FAILURE`도 EventBridge 대상에 포함합니다.

**로그 사건·레벨** — `SES 전달 이벤트 수신`에 `eventType`, 수신 `domain`, `bounceType`,
`bounceSubType`, RFC 상태 코드 `statusCode`, `sesMessageId`만 남깁니다. 반송·컴플레인·거절·렌더링 실패는
ERROR(기존 `heymoa error logs` → Slack), 전달 지연은 WARN, 접수·전달은 INFO입니다.
전체 주소·이름·헤더·본문·`diagnosticCode`는 기록하지 않습니다. 허용하지 않은 코드·도메인은 `UNKNOWN`입니다.
Slack 요약은 길이 제한이 있으므로 자세한 발송 ID는 같은 사건의 Loki 원문에서 확인합니다.
발송 접수 로그의 `sesMessageId`와 대조하면 `referenceId`·메일 종류로 이어집니다. 도메인만으로 개인을 특정하지 않습니다.

**중복과 실패** — 최소 한 번 전달이라 같은 발송 ID의 진단이 다시 남을 수 있습니다.
재발송이나 업무 상태 변경은 없습니다. 문자열을 수신해 직접 파싱하고 수동 ACK합니다.
파싱·ACK 실패는 원문·예외 객체를 던지지 않고 `SES 전달 이벤트 처리 실패` ERROR만 남깁니다.
ACK가 없으면 큐가 재전달하고, 한도를 넘으면 DLQ로 이동합니다. DLQ 경보는 기존 `heymoa-alerts`로 갑니다.
SES → EventBridge는 최선형 전달이므로 이 로그를 완전한 메일 전달 원장으로 간주하지 않습니다.

**원문 보관 경계** — 큐와 DLQ는 SSE-SQS로 암호화합니다. 보존 기간·재시도·권한의 정본은 템플릿입니다.
일반 큐는 1일, DLQ는 4일 보존합니다. EventBridge에는 해당 규칙에서 두 큐로 보내는 권한만,
server task role에는 일반 큐를 읽고 삭제하는 권한만 추가합니다. DLQ 원문 열람·재전송은 AWS 운영 IAM 관리자만 합니다.
운영자가 기존에 가진 광역 권한은 별도로 유지됩니다. 원문은 터미널·공유 로그·Slack에 복사하지 않습니다.
DLQ를 재처리할 때는 장애를 고친 뒤 AWS 콘솔의 SQS redrive를 사용하며, 보존 기간 이후의 원문은 복구하지 못합니다.

**배포 순서**

1. 큐·규칙·IAM·DLQ 경보를 먼저 만듭니다. 기존 경보는 수정하지 않습니다.

   ```bash
   aws cloudformation deploy --profile heymoa --region ap-northeast-2 \
     --stack-name heymoa-ses-feedback --template-file deploy/app/ses-feedback.yml \
     --capabilities CAPABILITY_NAMED_IAM
   ```

2. 기존 SES EventBridge 대상의 이벤트 목록에 `RENDERING_FAILURE`를 추가합니다(CloudWatch 대상은 유지).
3. 운영의 `transcription_sessions status='ACTIVE'`를 확인하고 녹음 중이면 승인을 받은 뒤 server를 배포합니다.
   운영 taskdef는 `AWS_SQS_SES_FEEDBACK_ENABLED=true`를 설정합니다. 로컬·lab 기본값은 꺼짐입니다.
4. 새 큐·권한이 준비됐으면 시뮬레이터 발송 전에 기존 `heymoa-ses-events` 규칙의 `logs` 대상을
   제거하고 규칙을 끕니다. 원문이 일반 로그로 다시 저장되는 것을 막습니다.
   기존 `/heymoa/ses-events` 로그 그룹은 30일 보존이며 새 진단 경로에서는 쓰지 않습니다.
5. SES 메일박스 시뮬레이터 `bounce@simulator.amazonses.com` 한 건으로 접수 ID·도메인·반송 유형을
   로그에서 대조하고 Slack의 상세 진단과 기존 건수 경보를 확인합니다. 실수신자에게 시험 메일을 보내지 않습니다.

**롤백** — 새 규칙만 끄거나 `AWS_SQS_SES_FEEDBACK_ENABLED=false`로 server를 배포합니다.
원문 로그 대상은 다시 켜지 않습니다. 소비자를 끄면 보존 기간 동안만 큐에 쌓입니다.

```bash
aws events disable-rule --profile heymoa --region ap-northeast-2 --name heymoa-ses-feedback
```

기존 SES 지표·건수 경보와 메일 발송은 계속 동작합니다. 스택을 삭제하면 대기 중인 이벤트도 삭제되므로,
롤백만을 위해 스택을 삭제하지 않습니다.

> 🔴 2026-09-02 — 여기 있던 **IMDS hop limit** 항목을 지웠다. EC2 브리지 네트워크를
> 한 번 거치느라 컨테이너만 자격증명을 못 받던 문제이고, Fargate 는 태스크 역할을
> `ECS_CONTAINER_CREDENTIALS_RELATIVE_URI` 로 직접 받아 해당이 없다.

`INTEGRATION_TOKEN_ENCRYPTION_KEY`는 임의의 비밀 문자열, `INTEGRATION_TOKEN_ENCRYPTION_SALT`는
**16진수(hex) 문자열**이어야 한다(예: `openssl rand -hex 8`). `INTEGRATION_OAUTH_STATE_KEY`는 HMAC 서명 키다.
`INTERNAL_API_TOKEN`은 heymoa-ai가 내부 조회 API 호출 시 보내는 공유 시크릿이다(`openssl rand -hex 32` 권장) — heymoa-ai 배포에도 같은 값을 설정한다.
`OAUTH2_LINEAR_*`/`OAUTH2_GITHUB_*`는 각 provider OAuth 앱의 client id/secret이며, provider 콘솔에
redirect URI `{api-base-url}/v1/integrations/{LINEAR|GITHUB}/callback`를 등록해야 한다.

`ANALYSIS_AI_BASE_URL`은 heymoa-ai 가 떠 있는 EC2 의 **사설 IP**에 `:8000` 을 붙인 값이다
(예: `http://10.30.x.x:8000`). ai 가 아직 EC2 라 IP 가 안 바뀌므로 그대로 둔다. Fargate 태스크가
여기 닿으려면 `heymoa-ai-sg` 인바운드 8000 에 `heymoa-ecs-task-sg` 가 있어야 한다
(`sgr-0830c7e6246240a3b`).

`ANALYSIS_AI_CALLBACK_BASE_URL`은 반대 방향으로, heymoa-ai 가 분석 결과 콜백과 컨텍스트 조회
API 를 호출할 때 쓰는 **이 서버 자신의 주소**다. 🔴 2026-09-02 에 사설 IP 에서
`https://api.heymoa.app` 으로 바꿨다 — **Fargate 태스크는 재기동마다 사설 IP 가 바뀌어
가리킬 고정 주소가 없다**(APP-536).

⚠️ **이 값은 heymoa-ai 의 `SERVER_BASE_URL` 과 scheme·host·port 가 정확히 같아야 한다.**
ai 가 콜백 주소의 신뢰 origin 을 그것으로 판정한다(APP-160). 어긋나면 분석 요청이 400 으로
전부 거절된다. **둘은 항상 같이 바꾼다.**

`OPENAI_API_KEY`와 `TZ`는 현재 API 운영 설정에서 사용하지 않는다.

## 앱이 도는 곳

ECS Fargate. 클러스터 `heymoa`, 서비스 `heymoa-server`, 태스크 정의 `heymoa-server:N`.
로그와 지표는 OTel 에이전트로 Grafana Cloud 에 간다. 컨테이너 표준 출력도 `awslogs` 드라이버로 CloudWatch 로그 그룹
`/ecs/heymoa-server`(스트림 접두어 `ecs`)에 남는다(`deploy/ecs/taskdef.json`). 조회는 Grafana 가 기본이다.

```logql
{service_name="heymoa-server", cloud_region="ap-northeast-2"}
```

`cloud_region` 은 Fargate 에만 붙는다. 상태는 `aws ecs describe-services` 와 대상 그룹
`heymoa-app-fargate-tg` 의 헬스로 본다.

## 오디오 S3 — `heymoa-audio` (APP-416)

**만든 날 2026-08-18.** 왜 이렇게 정했는지는 docs repo의
`projects/PRO-31-실시간-전사/prd.md` 「인프라」 절에 있다. 여기는 **지금 어떻게 되어 있나**만 적는다.

| | 값 |
|---|---|
| 버킷 | `heymoa-audio` · `ap-northeast-2` |
| 퍼블릭 액세스 | **4개 전부 차단** |
| 버전 관리 | 끔 — 조건부 PUT(`If-None-Match: *`)이 불변을 보장한다 |
| 암호화 | SSE-S3(AES256) + 버킷 키 |
| 객체 소유권 | `BucketOwnerEnforced` (ACL 끔) |
| 버킷 정책 | TLS 강제 Deny + 서버 태스크 역할 밖의 객체 읽기·쓰기 Deny — 아래 「버킷 정책」 |
| 수명주기 | `share-mails/` 30일 · `notes/` 30일 · 미완료 멀티파트 1일 — 아래 「수명주기」 |

키 레이아웃.

```
notes/{noteId}/sessions/{sessionId}/{epoch}-{firstChunkSeq}.pcm
notes/{noteId}/merged/{jobId}.flac
```

**녹음은 화자 분리가 끝나면 지운다**(APP-1374). 잡이 결과(성공·실패)를 받는 종결 전이와 같은 트랜잭션에
`NOTE_RECORDING_PURGE` 아웃박스 행이 둘(즉시 + lease 만료 뒤) 생기고, 디스패처가 그 노트의 `sessions/`·`merged/`
두 접두어만 지운다. 결과를 받은 뒤 늦게 봉인된 소리는 봉인 때 바로 지운다. 실패는 `outbox.failed.rows`
(`eventType=NOTE_RECORDING_PURGE`)와 「회의 녹음 정리 완료」 줄이 없는 것으로 보인다. 놓친 것은 `notes/` 30일 만료가 줍는다.

`notes/{noteId}/` **하나가 삭제 뿌리다.** 노트를 지울 때 그 접두어만 쓸면 되고 나중에 무엇을
더 넣어도 삭제가 따라온다. 합본만 만료시키는 규칙을 접두어로 못 거는 이유가 이것이다 —
수명주기 필터의 `Prefix`는 순수 접두어 매칭이라 `notes/*/merged/` 같은 중간 와일드카드가 없다.
태그로 합본만 만료시킬 계획이었지만 필요 없어졌다 — 녹음 전체(`notes/`)를 30일에 만료시키고(APP-1375) 화자 분리가 끝나면 바로 지운다(APP-1374).

### 회의록 공유 메일 PDF — `share-mails/` (APP-1113)

사용자가 메일로 보낸 회의록 PDF 가 같은 버킷의 `share-mails/{noteId}/{uuid}.pdf` 에 놓인다. 발송 소비자가 다시 읽어 첨부한다.
**30일 뒤 지운다**(제품 결정). `notes/{noteId}/` 밖에 둔 이유가 이것이다 — 접두어 하나로 만료 규칙을 걸 수 있다.
노트를 지우면 `NOTE_AUDIO_PURGE` 디스패처가 그 노트의 `notes/{noteId}/` 와 함께 `share-mails/{noteId}/` 도 지운다. 접수가 실패한
메일의 PDF 는 바로 지우고, 그 삭제도 실패하면 `NOTE_SHARE_PDF_PURGE` 아웃박스가 다시 지운다. 발송 기록(`note_share_mails`)은 남는다.

| 무엇 | 지금 상태 |
|---|---|
| 수명 주기: `share-mails/` 30일 만료 | **걸었다**(2026-10-16, 규칙 ID `share-mails-30d`). 규칙을 더할 때는 아래 「수명주기」처럼 읽고 합쳐 넣는다 |
| 권한 | 추가 없음 — 아래 `heymoa-s3-audio` 의 `s3:PutObject`·`s3:GetObject` 가 `heymoa-audio/*` 전체에 걸려 있다 |

### 수명주기 (APP-1375, 2026-10-23)

| 규칙 ID | 대상 | 동작 |
|---|---|---|
| `share-mails-30d` | `share-mails/` | 30일 뒤 만료 |
| `notes-recording-30d` | `notes/` | 30일 뒤 만료. 직후 삭제가 놓친 녹음의 그물이다. `notes/warmup/` 은 목록만 읽고 쓰지 않아 객체가 없다 |
| `abort-incomplete-multipart-1d` | 버킷 전체 | 미완료 멀티파트 1일 뒤 정리. 합본 FLAC 은 SDK 가 멀티파트로 올려 조립 중 죽으면 조각이 남는다 |

**30일 넘게 중지·재개를 반복한 회의는 앞 조각이 만료돼 화자 분리 전체가 실패한다.** 회의 최대 기간을 두지 않기로 해서
받아들였다(docs PRO-69 `risks.md`).

**`put-bucket-lifecycle-configuration` 은 규칙 전체를 덮어쓴다.** 먼저 `get-bucket-lifecycle-configuration` 으로
지금 규칙을 읽고, 거기에 더해 넣는다. `TransitionDefaultMinimumObjectSize` 도 같이 넘긴다.

```bash
aws s3api put-bucket-lifecycle-configuration --bucket heymoa-audio \
  --transition-default-minimum-object-size all_storage_classes_128K --lifecycle-configuration '{
  "Rules": [
    {"ID": "share-mails-30d", "Status": "Enabled", "Filter": {"Prefix": "share-mails/"}, "Expiration": {"Days": 30}},
    {"ID": "notes-recording-30d", "Status": "Enabled", "Filter": {"Prefix": "notes/"}, "Expiration": {"Days": 30}},
    {"ID": "abort-incomplete-multipart-1d", "Status": "Enabled", "Filter": {"Prefix": ""},
     "AbortIncompleteMultipartUpload": {"DaysAfterInitiation": 1}}
  ]
}'
```

**버전 관리는 꺼진 채로 둔다.** 켜면 지운 녹음이 이전 버전으로 남아 삭제가 숨김이 된다. 켜야 하면 비현재 버전 만료 규칙을 같이 건다.

### 버킷 정책 (APP-1375, 2026-10-23)

TLS 강제 Deny(`DenyInsecureTransport`)에 하나를 더했다. **서버 태스크 역할이 아닌 주체의 객체 읽기·쓰기를 거부한다** —
사람(SSO)·다른 역할은 녹음을 내려받거나 올릴 수 없고, 목록·삭제(일괄 삭제·장애 정리)만 된다. pyannote 는 태스크 역할이
서명한 1시간짜리 presigned URL 로만 받으므로 그대로 된다.

```json
{
  "Sid": "DenyObjectReadWriteExceptServerTask",
  "Effect": "Deny",
  "Principal": "*",
  "Action": ["s3:GetObject", "s3:GetObjectVersion", "s3:PutObject", "s3:RestoreObject"],
  "Resource": "arn:aws:s3:::heymoa-audio/*",
  "Condition": {"ArnNotEquals": {"aws:PrincipalArn": "arn:aws:iam::110080810555:role/heymoa-ecs-task-role"}}
}
```

태스크 역할 이름을 바꾸면 이 조건도 같이 바꾼다. 안 바꾸면 적재·조립이 전부 `AccessDenied` 다.

확인 명령(완료 기준):

```bash
aws s3api get-bucket-lifecycle-configuration --bucket heymoa-audio --query 'Rules[].ID'
aws s3api get-bucket-versioning --bucket heymoa-audio        # 빈 출력 = 한 번도 안 켰다
aws s3api get-bucket-encryption --bucket heymoa-audio        # AES256 + BucketKeyEnabled
aws s3api get-bucket-policy --bucket heymoa-audio --query Policy --output text
aws s3api get-public-access-block --bucket heymoa-audio      # 4개 true
```

### 직후 삭제 전에 쌓인 녹음 일괄 삭제 (APP-1374)

직후 삭제가 운영에 나간 **뒤** 한 번 돌린다(먼저 돌리면 그사이 새 녹음이 쌓인다). `scripts/purge-legacy-recordings.py` 가
녹음 접두어(`notes/*/sessions/`, `notes/*/merged/`)만 보고, DB(읽기 전용)로 노트마다 판정한다.

| 판정 | 처리 |
|---|---|
| 화자 분리 잡이 결과를 받은 종료 회의 | 지운다 |
| 잡 없이 끝난 지 하루가 넘은 종료 회의 | 지운다 |
| DB 에 없는 노트(지운 노트의 남은 조각) | 지운다 |
| 시작 전·진행 중·중지 회의, 결과를 기다리는 잡, 끝난 지 하루가 안 된 잡 없는 회의 | 남긴다 |

`share-mails/`·`notes/warmup/` 은 대상이 아니다. 운영 DB 는 lab 경유 SSM 포트포워딩(127.0.0.1:15432)으로 붙고,
스크립트가 `default_transaction_read_only=on` 을 건다.

```bash
export PGHOST=127.0.0.1 PGPORT=15432 PGDATABASE=postgres PGUSER=... PGPASSWORD=...   # RDS 마스터 비밀
OUT=<작업 폴더>                                                   # 레포 밖. 키 목록이 들어간다
scripts/purge-legacy-recordings.py plan   --out $OUT   # 개수·용량만. 지우지 않는다 → 사람이 plan.json 을 본다
scripts/purge-legacy-recordings.py apply  --out $OUT   # targets.txt 의 키만 지운다. 삭제 수 = plan 의 targetObjects 여야 한다
scripts/purge-legacy-recordings.py verify --out $OUT   # 대상 잔여 0, share-mails/ 개수(새 메일·30일 만료로 바뀔 수 있다)
scripts/purge-legacy-recordings.py plan   --out $OUT/after   # 다시 세어 delete:* 가 0 인지 본다
```

결과는 Linear APP-1374 댓글에 남긴다(plan·apply·verify 의 JSON). 지운 녹음은 되돌릴 수 없다.

### IAM — `heymoa-ecs-task-role` 인라인 `heymoa-s3-audio`

SES·Secrets Manager와 같은 방식이다. **자격증명을 compose에 넣지 않는다.**

```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Sid": "AudioObjects",
      "Effect": "Allow",
      "Action": ["s3:PutObject", "s3:PutObjectTagging", "s3:GetObject", "s3:DeleteObject"],
      "Resource": "arn:aws:s3:::heymoa-audio/*"
    },
    {
      "Sid": "ListForDeleteAndRecovery",
      "Effect": "Allow",
      "Action": "s3:ListBucket",
      "Resource": "arn:aws:s3:::heymoa-audio"
    }
  ]
}
```

**`s3:PutObjectTagging`은 아직 안 쓴다.** 태그를 붙이는 코드가 없어서다. 수명주기를 걸
때 필요해지고, 그때 `s3:PutObject`만으로는 부족하다 — 둘 다 있어야 `x-amz-tagging` 헤더가
통과한다. 미리 넣어 둔 이유가 그것이다.

`s3:ListBucket`은 객체가 아니라 **버킷 ARN**에 걸린다(`/*` 없음). 노트 삭제가 접두어를
나열해야 해서 필요하다.

`s3:GetObjectTagging`은 **일부러 뺐다.** 태그는 올릴 때 붙이고 수명주기 평가는 S3가 하므로
앱이 읽을 일이 없다.

### presigned URL은 인프라가 아니다

런타임 코드다. SDK가 **태스크 역할의 임시 자격증명**으로 서명하므로, 유효기간을 길게 잡아도
**그 자격증명이 만료되면 URL이 먼저 죽는다.** 실효 수명은 `min(설정한 만료, 자격증명 잔여)`다.

**유효기간 값을 여기 적지 않는다** — 코드(`AssembleDiarizationJobService`)가 원본이고,
여기 적어 두었던 값은 실제로 어긋나 있었다. 재시도할 때는 **다시 서명한다** — 옛 URL을
재사용하면 조용히 403이다.

### 아직 안 한 것

| 무엇 | 지금 상태 |
|---|---|
| 디스크 여유 | 아래. **아직 안 늘렸다** |

### pyannote webhook 때문에 열 것은 없다

**APP-422가 public edge를 ALB + ACM으로 옮긴 뒤로 경로가 이미 열려 있다.** 실측(2026-08-18):

```
heymoa-alb (internet-facing) :443 HTTPS
  └ default rule → forward → heymoa-app-tg :8080     ← 경로 조건이 없다. 전부 넘어간다
```

리스너 규칙도, 보안 그룹도, 별도 리소스도 필요 없다. 전에 이 문서와 APP-419에 「보안 그룹에
막혀 있다」고 적혀 있었는데 그것은 edge가 nginx·certbot이던 시절 이야기고 **지금은 틀리다.**

**webhook URL 은 인프라에 등록하는 값이 아니다** — 제출 요청 본문의 `webhook` 필드다.
그래서 잡마다 바꿀 수 있고, 여기서 관리할 것이 없다.

인증·서명 검증은 앱 안의 일이라 여기 적지 않는다 — `PyannoteWebhookVerifier` 가 원본이다.

### 🔴 조립 임시 공간 — 디스크에서 태스크 크기로 옮겨졌다

EC2 시절에는 root 20 GiB 가 73% 차 있었고 조립이 **회의 시간당 약 290 MB** 를 임시로 써서
「root 가 차면 API 도 멈춘다」가 위험이었다.

Fargate 로 오면서 **성질이 바뀌었다.** 태스크 임시 저장소는 기본 20 GiB 이고 태스크마다
새로 받는다 — 쌓이지 않는다. Docker 빌드 캐시도 없다(빌드는 러너에서 한다). 대신
**한 태스크가 동시에 조립할 수 있는 양**이 상한이 됐다. `DIARIZATION_TMP_DIR=/var/tmp/diarization`
이고 볼륨이 아니라 태스크 저장소를 그대로 쓴다.

**아직 안 쟀다** — 동시 회의 수 × 시간당 290 MB 가 20 GiB 에 언제 닿는지.

### S3 게이트웨이 엔드포인트가 앱 서브넷에 안 걸려 있다

`vpce-0881f772011e57dd1`이 **이미 있는데** 라우트 테이블이 어긋난다 — 엔드포인트는
`rtb-01713391…`·`rtb-009d23f8…`(private)에 걸렸고 앱 서브넷은 `rtb-0c40256d…`다.
**앱의 S3 트래픽은 IGW로 나간다.**

고치는 것은 엔드포인트에 앱 라우트 테이블을 추가하는 것 하나고 무료·무중단이다. 다만 같은
리전 EC2→S3는 IGW로 나가도 전송비가 0이라(NAT가 없다) **이득은 「공용 인터넷을 안 탄다」뿐**이다.

### 확인

**태스크 역할로 도는지**부터 본다.

```bash
aws sts get-caller-identity --query Arn --output text
#   .../assumed-role/heymoa-ecs-task-role/<태스크 id>  이어야 한다

echo probe > /tmp/_probe
aws s3api put-object --bucket heymoa-audio --key _smoke/probe \
  --body /tmp/_probe --tagging kind=merged --query ETag --output text
aws s3api get-object --bucket heymoa-audio --key _smoke/probe /tmp/_got >/dev/null && cat /tmp/_got
aws s3api delete-object --bucket heymoa-audio --key _smoke/probe
rm -f /tmp/_probe /tmp/_got
```

**`--tagging`에서 AccessDenied가 나면** `s3:PutObjectTagging`이 빠진 것이다. 이걸 여기서
안 잡으면 적재 코드를 짜고 나서 처음 밟는다.

`--body -`(stdin)는 CLI v2에서 **안 된다** — 파일 경로여야 한다.

## 관측 — OTel → Grafana Cloud (APP-254)

OTel Java agent가 이미지에 구워져 있고(`/opt/otel/javaagent.jar`), 트레이스·메트릭·로그를
Grafana Cloud OTLP 게이트웨이로 **직접** 보낸다. Collector(Alloy)를 두지 않는다. 그 결정으로
무엇을 감수하는지는 APP-248에 있다 — 특히 **파일 로그는 포렌식 사본이지 Grafana로 백필되는
경로가 아니다.**

설정은 전부 `compose.yml`의 환경변수이고 코드 변경이 없다. agent가 logback appender를 자동
주입하므로 OTLP 로그 전송을 위해 커스텀 logback 설정이 필요 없다 — 그래서 `logback-spring.xml`
자체가 없다(APP-640).

`application.yml` prod 문서의 `logging.pattern.correlation` 한 줄이 파일·콘솔 로그에
`trace_id`를 찍는다. ssh로 파일을 읽을 때 Grafana의 트레이스와 대조하는 유일한 연결 고리다.

### 잘 들어가는지 확인

Grafana Cloud에서:

- **Application Observability** — `heymoa-server` 서비스 카드와 RED 메트릭
- **Explore → Tempo → Search** — Service Name 드롭다운에 `heymoa-server`. 여기가 제일 빨리 반응한다
- 트레이스 스팬 상세 → 그 요청의 로그로 이동되면 상관까지 정상

전송 실패는 agent 가 자기 stdout 에 찍는다. **그 stdout 도 OTLP 로 나가므로** 전송이 아예
안 되면 그 로그도 안 온다 — 그때는 ECS 태스크 중지 사유와 이벤트를 본다.

```logql
{service_name="heymoa-server", cloud_region="ap-northeast-2"} |~ "otel|otlp|Failed to export"
```

| 증상 | 원인 |
|---|---|
| `401`/`403` | 토큰이 `base64("인스턴스ID:glc_토큰")` 형태가 아니다. `glc_`를 그대로 넣었거나 조직 ID(`o`)를 인스턴스 ID로 썼다 |
| `404` | 엔드포인트 끝에 `/otlp`가 빠졌다 |
| 연결 자체 실패 | `OTEL_EXPORTER_OTLP_PROTOCOL`이 `grpc`다. 게이트웨이는 `http/protobuf`만 받는다 |
| 에러는 없는데 안 보임 | 스팬이 아예 안 생긴 것이다. 트래픽을 보냈는지, agent 가 붙었는지(태스크 정의의 `-javaagent:/opt/otel/javaagent.jar`) 확인한다 |
| `400 invalid temporality and type combination` | `OTEL_EXPORTER_OTLP_METRICS_TEMPORALITY_PREFERENCE`를 건드렸다. 기본값(cumulative)을 쓴다 |

⚠️ **메트릭 400은 조용하지 않지만 치명적이다.** OTLP는 메트릭을 배치 하나로 보내므로,
agent 자체 메트릭 하나 때문에 400이 나면 **그 배치의 HTTP 서버 메트릭까지 전부 버려진다.**
트레이스·로그는 별개 요청이라 멀쩡해서 "트레이스는 보이는데 대시보드만 빈" 상태가 된다.
`Failed to export metrics`를 주기적으로 확인한다.

### 대시보드·쿼리를 짤 때 밟는 함정 (APP-405)

셋 다 **오류가 아니라 빈 결과**로 나타난다. 쿼리가 틀린 것인지 데이터가 없는 것인지 구분되지
않아서, 모르면 "관측이 안 되네"로 오진하게 된다.

**1. HTTP 히스토그램에는 `_bucket`·`_count`·`_sum`이 없다.**
`OTEL_EXPORTER_OTLP_METRICS_DEFAULT_HISTOGRAM_AGGREGATION`(위 "비용과 한도")이 지수 버킷을
쓰므로 Grafana Cloud가 **네이티브 히스토그램**으로 저장한다. 인터넷 예제와 Grafana의 기본
대시보드 다수가 `_bucket`을 쓰는데, 그대로 붙이면 패널이 통째로 빈다. 10k active series를
지킨 대가가 이것이다.

```promql
# 안 된다
histogram_quantile(0.95, sum by (le) (rate(http_server_request_duration_seconds_bucket[5m])))

# 이렇게 쓴다
histogram_quantile(0.95, sum(rate(http_server_request_duration_seconds{job="heymoa/heymoa-server"}[5m])))
histogram_count(sum(rate(http_server_request_duration_seconds[5m])))
```

손으로 만든 계측(`TranscriptionMetrics`·`AgentChatMetrics`)은 여기 안 걸린다 — Micrometer
`Timer`는 count·sum·max를 각각 내보내므로 `_count`가 그대로 있다.

**2. Loki 스트림 라벨은 다섯 개뿐이다.**

| | 값 |
|---|---|
| 스트림 라벨 (`{}` 안에 쓸 수 있다) | `service_name` `service_namespace` `service_instance_id` `deployment_environment` `deployment_environment_name` |
| 구조화 메타데이터 (`\|` 뒤에 쓴다) | `trace_id` `span_id` `scope_name` `severity_text` `exception_type` `exception_message` `exception_stacktrace` `requestId` `userAgent` `userId` `workspaceId` `noteId` … |

`{scope_name=~"com.heymoa.agentchat.*"}`는 **오류 없이 0건**을 돌려준다. 로거나 레벨로 거르려면
셀렉터 뒤에 파이프로 붙인다.

```logql
{service_name="heymoa-server"} | severity_text="ERROR"
{service_name="heymoa-server"} | scope_name=~"com.heymoa.agentchat.*"
{service_name="heymoa-server"} | requestId="a3f0..."
```

**3. `detected_level`이 아니라 `severity_text`를 쓴다.**
`detected_level`은 Loki가 추론한 값이라 `info`/`warn`/`error`와 `SEVERE`가 섞여 있다.
`severity_text`가 앱이 실제로 준 값이다.

### 커스텀 메트릭이 들어오는지 확인 (APP-405)

`TranscriptionMetrics`·`AgentChatMetrics`는 **두 설정이 모두 있어야** 나간다. 하나만 있으면
조용히 0이고, 트레이스·로그는 멀쩡해서 티가 안 난다 — 실제로 그 상태로 열흘을 보냈다.

| 어디 | 무엇 |
|---|---|
| `deploy/ecs/taskdef.json` | `OTEL_INSTRUMENTATION_MICROMETER_ENABLED=true` (기본값 false) |
| 코드 | `Metrics.globalRegistry`에 기록 (주입받은 `MeterRegistry` 빈은 그 **자식**이라 위로 안 간다) |

배포 뒤 Grafana Explore에서 확인한다. 값이 없으면 위 둘 중 하나가 빠진 것이다.

```promql
count by (__name__) ({__name__=~"transcription_.*|agentchat_.*", job="heymoa/heymoa-server"})
```

### 시험 트래픽과 봉인 까닭 (APP-755)

사용자 SLI 를 먹이는 계측에 `traffic` 태그(`test`·`user`)가 붙는다. 운영검증 스크립트가 쓰는 워크스페이스를
`app.metrics.test-workspace-ids`(env `METRICS_TEST_WORKSPACE_IDS`, 쉼표 구분)에 두면 거기서 난 것이 `test` 다.

**운영 목록은 `application.yml` prod 문서의 기본값이 정본이다.** `deploy/ecs/taskdef.json` 에 이 환경변수가 없고, 배포가
그 파일로 라이브 리비전을 덮으므로 콘솔에서 넣은 값도 다음 배포에 사라진다. 시험 워크스페이스를 더하거나 뺄 때는 그 기본값을
고친다(검증 판과 시험 보조 둘, APP-875). 태스크 정의에 환경변수를 두면 그것이 기본값을 이긴다. 목록이 비면 전부 `user` 이고
워크스페이스를 찾는 조회도 안 한다. 목록에 없는 시험·개발 워크스페이스는 `user` 로 잡힌다 — 분류는 목록뿐이다.
사용자 패널은 `traffic="user"` 로 거른다 — 태그를 안 거는 `sum` 은 전처럼 둘을 합친다.

| 계측 | 태그 |
|---|---|
| `transcription_session_completed_total` | `traffic` |
| `transcription_session_interrupted_total` | `reason` `traffic` |
| `transcription_session_sealed_total` | `seal` `cause` `traffic` |
| `transcription_audio_lost_total` | `traffic` |
| `transcription_gap_duration_total` | `kind` `traffic` |
| `transcription_reattach_completed_total` | `reason` `slo` `traffic` |
| `transcription_session_duration` · `transcription_reattach_gap` · `transcription_reattach_duration` | 기존 태그 + `traffic` |
| `agentchat_relay_finished_total` (새 카운터) | `outcome` `traffic` |
| `agentchat_relay_duration` · `agentchat_approval_wait` | 기존 태그 + `traffic` |

`cause` 는 봉인한 까닭이다. `stopped`(COMPLETE) · `stop_incomplete` · `abandoned` · `protocol_error` ·
`ended_while_recording` · `settle_timeout`. **0 이 목표인 것은 `stop_incomplete` 하나다** — 나머지 TRUNCATED 는
사용자가 stop 없이 떠났거나 회의를 끝낸 것이다.

`transcription_session_interrupted_total` 은 세션을 닫은 쪽이 한 번 센다. 워치독·새 시작·회의 종료가 닫은 녹음은
그 자리(`InterruptOpenTranscriptionSessionHandler`)가 세고, 스트림이 뒤늦게 접을 때는 세지 않는다.

### 아웃박스 발행 (APP-875)

발행은 DB 트랜잭션을 쥔 채 단일 poller 에서 나가므로 SQS 한 건이 매달리면 뒤가 다 선다. `SendMessage` 에만 시한
(`aws.sqs.send.*`, env `AWS_SQS_SEND_CALL_TIMEOUT`·`AWS_SQS_SEND_ATTEMPT_TIMEOUT`)을 건다. 값은 `application.yml` 이
정본이고, 전체 시한이 `outbox.publish.interval` 보다 짧지 않으면 기동이 실패한다. 시한을 넘긴 행은 실패로 남고 백오프 뒤
재시도된다 — 로그 `아웃박스 발행 실패` 의 `exception=OutboxSendTimeoutException`.

| 계측 | 태그 | 볼 것 |
|---|---|---|
| `outbox_send_failed_total` | `event_type` `reason`(`timeout`·`error`) | 0 선등록. 늘면 SQS 지연·오류 |
| `outbox_republished_total` | `event_type` | 앞선 시도가 실패로 남은 행을 다시 보냄. 중복 발행 가능성의 상한 |
| `outbox_pending_oldest_age_seconds` | 없음 | 안 나간 행 중 가장 오래된 것의 나이. poller 가 멈추면 계속 자란다 |
| `outbox_send_duration` | `event_type` `outcome` | 디스패처 호출 소요. 표본이 있어야 계열이 생긴다 |

### 화자 분리 SLI (APP-1538)

SLO 의 정본은 docs repo `projects/PRO-51-…/docs/slo-전체.md` 「④ 회의 종료 뒤 화자 분리」다. 카운터는 0 선등록이고 커밋 뒤에만 센다.

| 계측 | 태그 | 볼 것 |
|---|---|---|
| `diarization_job_claimed_total` | `slo`(`met`·`missed`) | SLI ① 잡 생성 → 첫 집음이 15초 안인가. `met` 비율 ≥ 95%. 다시 집힌 잡은 안 센다 |
| `diarization_job_claim_wait` | 없음 | SLI ① 의 기다린 시간. 표본이 있어야 계열이 생긴다 |
| `diarization_job_concluded_total` | `outcome`(`succeeded`·`failed`) | SLI ② 결과가 난 비율. `succeeded` 에는 소리가 없어 건너뛴 회의도 들어간다 |
| `diarization_result_received_total` | `origin`(`webhook`·`poll`·`other`) | `poll` 비율이 오르면 webhook 이 새고 있다 |

### 비용과 한도

무료 티어는 **활성 시리즈 10k**이고 넘으면 초과분이 **조용히 버려진다.** 알림이 없어 나중에
"그래프가 비었네"로 발견한다. Grafana의 **Administration → Usage**에서 주기적으로 본다.

`OTEL_EXPORTER_OTLP_METRICS_DEFAULT_HISTOGRAM_AGGREGATION`이 방어의 핵심이다. 기본 explicit
bucket은 (라우트 × 메서드 × 응답코드) 조합마다 18 series를 만든다.

트레이스는 샘플링 없이 100%로 시작한다. **비율을 낮추면 에러 트레이스도 같은 비율로 버려진다**
— head sampling은 에러와 성공을 구분할 수 없다. 실측 후에 정한다 (APP-257).

### 이 서비스의 로그량 특성 (2026-07-26 실측)

감량 전 `app.log`는 8시간에 47MB였고(환산 **4.24GB/월**), 그중 **98.1%가 스택트레이스
프레임**이었다. WARN 2,637건이 46MB를 만들었고 1위는 `Full authentication is required`
2,516건 — 인증 재시도 루프가 `RestAuthenticationEntryPoint`를 때린 흔적이다(APP-205).

감량 후 같은 방법으로 다시 재니 15분에 7.4KB, 환산 **0.021GB/월**이었다. 200배 차이다.

이 수치를 남기는 이유는 **로그량이 트래픽이 아니라 예외 루프에 좌우된다**는 것을 보여주기
때문이다. 지금 하루 8KB~1.7MB는 작아 보이지만, 인증·연동에서 재시도 루프가 하나 생기면
자릿수가 바로 바뀐다. 로그량이 갑자기 뛰면 트래픽이 아니라 예외를 먼저 본다.

(원래 CloudWatch 절에 있던 값이다. CloudWatch는 APP-256·APP-275에서 걷어냈지만 이 관찰은
수집처와 무관하게 유효해서 옮겨 적는다.)

