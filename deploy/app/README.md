# HeyMoa API 배포

**EC2는 더 이상 빌드하지 않는다** (APP-532). GitHub Actions가 `dev`·`main`에 들어온
커밋을 이미지로 구워 ECR에 올리고, EC2는 그것을 받아 띄우기만 한다. `deploy.sh`가
Secrets Manager에서 앱 설정과 RDS 자격증명을 읽어 환경변수로 주입한다.

```
Actions   →  ECR: heymoa-server:<커밋SHA>
EC2       →  git pull → 그 SHA의 이미지를 pull → up -d
```

**돌아가는 코드와 이미지가 정의상 같다.** `deploy.sh`가 체크아웃된 `HEAD`로 태그를
만들기 때문이다. 되돌리기는 「옛 커밋으로 체크아웃하고 다시 배포」 하나다.

## 사전 조건

EC2에 다음 명령이 설치되어 있어야 한다.

```bash
docker --version
docker compose version
aws --version
jq --version
```

EC2에 연결된 IAM Role(`heymoa-ec2-role`)에는 **앱 설정 Secret과 RDS Secret 둘 다**에 대한
`secretsmanager:GetSecretValue` 권한이 있어야 한다. EC2에 AWS Access Key를 저장하거나
`aws configure`를 실행하지 않는다.

**AWS SDK를 쓰는 기능의 권한은 전부 이 Role에 붙인다.** 앱은 자격증명을 명시하지 않고 SDK
기본 체인에 맡기므로, EC2에서는 인스턴스 메타데이터(IMDS)에서 임시 자격증명을 받아 쓴다.
지금 붙어 있는 것은 둘이다.

| 인라인 정책 | 무엇 |
|---|---|
| `heymoa-server-secret-read` | Secrets Manager 읽기 |
| `heymoa-ses-send` | 초대 이메일 발송(APP-148) |

둘 다 아래 "앱 설정 Secret"의 `put-role-policy` 절에서 붙인다. **정책을 붙이지 않고
`INVITATION_EMAIL_ENABLED=true`로 배포하면** 초대는 만들어지는데 SES 호출만 403으로 죽어
메일이 안 간다.

IAM Role 적용 여부는 다음 명령으로 확인한다.

```bash
aws sts get-caller-identity
```

## 앱 설정 Secret (APP-260)

앱 설정은 Secrets Manager의 **`heymoa/server/prod`** 에 JSON 하나로 둔다. `deploy.sh`가 이
Secret의 모든 키를 환경변수로 export하고 compose가 그것을 읽는다. 예전에는 저장소 루트의
`.env.prod` 파일이 이 자리였다 — 파일은 EC2를 잃으면 같이 잃고, 두 서비스의 설정 보관
방식이 달라 heymoa-ai(`heymoa/ai/prod`)와 절차가 갈라졌다.

현재 필요한 키는 다음과 같다. **값은 전부 JSON 문자열이고 개행이 없어야 한다.** 숫자도
따옴표로 감싼다(`"DB_PORT": "5432"`). `deploy.sh`가 배포 전에 둘 다 검사해서 막는다.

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
| `OTEL_EXPORTER_OTLP_HEADERS` | 관측(APP-254). **필수.** 값은 `Authorization=Basic base64("인스턴스ID:glc_토큰")` **전체**다 — `glc_` 토큰 자체가 아니고, `Authorization=Basic ` 접두도 값에 들어 있다. 2026-09-02에 `GRAFANA_CLOUD_OTLP_TOKEN`을 대체했다 |
| `INVITATION_EMAIL_ENABLED` | 초대 이메일 SES 발송(APP-148). `true`가 아니면 초대는 만들어지지만 메일이 안 간다(no-op 발송자). **AWS 액세스 키를 함께 넣지 않는다** — 자격증명은 EC2 Role에서 온다(아래 "IAM Role" 참고). SES가 샌드박스인 동안은 인증된 수신자에게만 도착한다 |

`DB_USERNAME`·`DB_PASSWORD`는 **여기 넣지 않는다.** RDS 관리형 Secret이 7일마다 회전하므로
복사해두면 회전 즉시 낡는다. `deploy.sh`가 매 배포에 `rds!db-...`에서 직접 읽는다.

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

바꾼 뒤에는 `deploy.sh`를 다시 실행해야 반영된다. `docker restart`는 기존 컨테이너의
환경변수를 그대로 유지한다.

### 최초 생성 — 인스턴스를 재생성했거나 Secret을 새로 만들 때만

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

IAM은 운영자 세션에서 붙인다. **EC2 안에서 실행하면 `AccessDenied`가 난다** — 인스턴스
Role에는 `iam:PutRolePolicy`가 없고, 자기 자신에게 권한을 주는 것도 옳지 않다.

```bash
aws iam put-role-policy --role-name heymoa-ec2-role \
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
aws iam put-role-policy --role-name heymoa-ec2-role \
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
**어느 리소스가 막혔는지 안 보이므로**, 403이 나면 EC2에서 직접 쏴서 전체 메시지를 본다.

```bash
aws sesv2 send-email --region ap-northeast-2 --from-email-address no-reply@heymoa.app \
  --destination ToAddresses=<인증된주소> \
  --content 'Simple={Subject={Data=권한 테스트,Charset=UTF-8},Body={Text={Data=SES IAM 확인용,Charset=UTF-8}}}'
```

정책 저장 후 전파에 수십 초가 걸린다. 바로 재시도해서 같은 403을 보고 정책이 틀렸다고
오진하지 않는다.

**컨테이너가 IMDS에 닿는지도 새 환경에서 한 번 확인한다.** 앱은 자격증명을 SDK 기본 체인에
맡기고 컨테이너는 브리지 네트워크에 뜨는데, 인스턴스의 IMDSv2 응답 hop limit이 기본값 `1`이면
브리지를 한 번 거치는 사이 TTL이 소진돼 **컨테이너만 자격증명을 못 받는다.** 호스트에서
`aws sts get-caller-identity`가 되는데 컨테이너 안에서만 실패하면 이것이다.

```bash
docker exec heymoa-app curl -s -m 2 -X PUT http://169.254.169.254/latest/api/token \
  -H 'X-aws-ec2-metadata-token-ttl-seconds: 60'
```

토큰이 나오면 정상이고, 비면 인스턴스 메타데이터 옵션의 `HttpPutResponseHopLimit`을 `2`로
올린다. 현재 프로덕션은 SES 발송이 실제로 되므로 이 조건을 이미 만족한다.

`curl`은 런타임 이미지에 들어 있다 — `eclipse-temurin:21-jre`의 amd64·arm64 양쪽에서 확인했다
(curl 8.18.0). 진단용 컨테이너를 따로 띄울 필요가 없다.

`INTEGRATION_TOKEN_ENCRYPTION_KEY`는 임의의 비밀 문자열, `INTEGRATION_TOKEN_ENCRYPTION_SALT`는
**16진수(hex) 문자열**이어야 한다(예: `openssl rand -hex 8`). `INTEGRATION_OAUTH_STATE_KEY`는 HMAC 서명 키다.
`INTERNAL_API_TOKEN`은 heymoa-ai가 내부 조회 API 호출 시 보내는 공유 시크릿이다(`openssl rand -hex 32` 권장) — heymoa-ai 배포에도 같은 값을 설정한다.
`OAUTH2_LINEAR_*`/`OAUTH2_GITHUB_*`는 각 provider OAuth 앱의 client id/secret이며, provider 콘솔에
redirect URI `{api-base-url}/v1/integrations/{LINEAR|GITHUB}/callback`를 등록해야 한다.

`ANALYSIS_AI_BASE_URL`은 heymoa-ai가 떠 있는 EC2의 **사설(private) IP**에 `:8000`을 붙인 값이다
(예: `http://10.30.x.x:8000`). `ANALYSIS_AI_CALLBACK_BASE_URL`은 반대 방향으로, heymoa-ai가 분석
결과 콜백과 컨텍스트 조회 API를 호출할 때 쓰는 **이 서버 자신의 사설 IP**다(예: `http://10.30.12.229:8080`).
둘 다 퍼블릭 IP나 도메인이 아니라 VPC 내부 사설 IP를 쓴다 — 두 EC2 사이에는 인터넷 게이트웨이를
거치지 않는다. 이 값이 바뀌는 경우(heymoa-ai EC2 재생성 등)는 [문제 확인](#문제-확인)의
`analysis.ai` 관련 오류를 참고한다.

`OPENAI_API_KEY`와 `TZ`는 현재 API 운영 설정에서 사용하지 않는다.

```bash
chmod 700 deploy/app/deploy.sh
```

## 최초 배포

명령은 저장소 루트에서 실행한다.

```bash
cd /home/ubuntu/heymoa-server
git switch dev
git pull --ff-only origin dev
./deploy/app/deploy.sh
```

저장소 위치가 다르면 첫 번째 `cd`만 실제 경로에 맞춘다. `deploy.sh`는 자신의 위치를
기준으로 저장소 루트를 찾으므로 절대 경로로 실행해도 된다.

기본 AWS 리전과 두 Secret ID는 스크립트에 설정되어 있다. 다른 값을 사용할 때만 실행
환경변수로 덮어쓴다.

```bash
AWS_REGION=ap-northeast-2 \
APP_SECRET_ID='heymoa/server/staging' \
DB_SECRET_ID='rds!db-다른-secret-id' \
./deploy/app/deploy.sh
```

## 새 버전 배포

반복 배포도 같은 순서로 진행한다.

```bash
cd /home/ubuntu/heymoa-server
git pull --ff-only origin dev
./deploy/app/deploy.sh
```

스크립트가 실행하는 핵심 명령은 다음과 같다.

```bash
aws ecr get-login-password --region ap-northeast-2 \
  | docker login --username AWS --password-stdin 110080810555.dkr.ecr.ap-northeast-2.amazonaws.com
export APP_IMAGE=110080810555.dkr.ecr.ap-northeast-2.amazonaws.com/heymoa-server:$(git rev-parse HEAD)
docker compose -f deploy/app/compose.yml pull api-server
docker compose -f deploy/app/compose.yml up -d api-server
```

이 명령만 직접 실행하면 두 Secret에서 가져오는 앱 설정과 `DB_USERNAME`·`DB_PASSWORD`가
셸 환경에 없어서 `is required`로 실패한다. 실제 배포에는 항상 `deploy.sh`를 사용한다.

**`pull`을 `up`과 따로 부른다.** `up`에 맡기면 이미지가 없어도 이미 있는 것으로 진행할
여지가 있고, 그러면 옛 코드가 도는 채로 배포가 성공했다고 보고한다. `deploy.sh`는 pull이
실패하면 거기서 죽는다.

⚠️ **이미지가 없는 커밋이면 배포가 안 된다.** CD가 아직 도는 중이거나, 그 커밋이
`dev`·`main`에 없는 경우다 (예: 로컬 브랜치를 박스에서 체크아웃). Actions 탭을 본다.

Secret이 회전된 경우에도 `deploy.sh`를 다시 실행해야 한다. `docker restart`만 하면 기존
컨테이너에 저장된 환경변수가 유지되어 새 Secret이 반영되지 않는다.

## 상태와 로그 확인

실행 상태:

```bash
docker ps --filter name=heymoa-app
```

최근 로그:

```bash
docker logs --tail 200 heymoa-app
```

실시간 로그:

```bash
docker logs --tail 200 --follow heymoa-app
```

`docker logs`는 **현재 컨테이너의 로그만** 보여준다. 배포는 컨테이너를 교체하므로 이전
배포의 로그는 여기서 사라진다. 배포 이전 기록은 호스트의 파일을 본다.

```bash
sudo tail -n 200 -f /var/log/heymoa/app.log
sudo zgrep 'ERROR' /var/log/heymoa/app.*.log.gz
```

`prod` 프로파일에서 logback이 `/var/log/heymoa`에 롤링 저장한다(파일 50MB, 보관 14일,
합계 1GB 중 먼저 걸리는 상한 적용, 지난 파일은 `.gz` 압축). 이 디렉터리는 컨테이너에
바인드 마운트되어 있어 컨테이너를 지워도 남는다. 저장 위치를 바꾸려면 `LOG_DIR`
환경변수와 `compose.yml`의 볼륨 경로를 같이 바꾼다.

애플리케이션과 DB 연결 상태:

```bash
curl --fail --silent --show-error \
  http://127.0.0.1:8081/actuator/health
```

정상이면 `status`가 `UP`인 JSON이 반환된다. actuator의 `8081`은 ALB가 대상 그룹
헬스체크를 보내는 포트라 **루프백에 묶지 않는다.** 인터넷에서 접근되지 않는 것은 EC2 보안
그룹이 담당한다 — 인바운드는 `heymoa-alb-sg`(ALB)에서만 허용하고, 그 외 원본은 전부 막는다.
루프백에 묶으면 ALB가 닿지 못해 대상이 영구히 `unhealthy`가 된다.

애플리케이션 API의 `8080`은 heymoa-ai가 콜백·컨텍스트 조회로 호출해야 해서
**루프백에 묶지 않는다.** 인터넷에서 접근되지 않는 것은 EC2 보안 그룹이 담당한다 —
인바운드는 `heymoa-ai-sg`(heymoa-ai EC2)와 `heymoa-alb-sg`(ALB)에서만 허용하고, 그 외
원본은 전부 막는다.

**두 포트 다 보안 그룹이 유일한 방어선이다.** 이 규칙이 없는 상태로 배포하면 API와
actuator가 서브넷 전체에 열린다.

컨테이너 내부 셸:

```bash
docker exec -it heymoa-app sh
```

컨테이너 환경변수에는 Secret이 포함되므로 전체 환경변수를 출력하거나
`docker inspect` 결과를 공유하지 않는다.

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
| 버킷 정책 | TLS 강제 Deny 하나 |
| 수명주기 | **없다.** 보존 기간이 제품 결정이라 보류했다 — 아래 |

키 레이아웃.

```
notes/{noteId}/sessions/{sessionId}/{objectSeq:000000}.pcm
notes/{noteId}/merged/{jobId}.flac
```

`notes/{noteId}/` **하나가 삭제 뿌리다.** 노트를 지울 때 그 접두어만 쓸면 되고 나중에 무엇을
더 넣어도 삭제가 따라온다. 합본만 만료시키는 규칙을 접두어로 못 거는 이유가 이것이다 —
수명주기 필터의 `Prefix`는 순수 접두어 매칭이라 `notes/*/merged/` 같은 중간 와일드카드가 없다.
**그래서 태그를 쓸 계획이었다. 아직 안 붙인다** — 수명주기가 보류라 붙일 이유가 없다.

### IAM — `heymoa-ec2-role` 인라인 `heymoa-s3-audio`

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

런타임 코드다. SDK가 **인스턴스 Role의 임시 자격증명**으로 서명하므로, 유효기간을 길게 잡아도
**그 자격증명이 만료되면 URL이 먼저 죽는다.** 실효 수명은 `min(설정한 만료, 자격증명 잔여)`다.

**유효기간 값을 여기 적지 않는다** — 코드(`AssembleDiarizationJobService`)가 원본이고,
여기 적어 두었던 값은 실제로 어긋나 있었다. 재시도할 때는 **다시 서명한다** — 옛 URL을
재사용하면 조용히 403이다.

### 아직 안 한 것

| 무엇 | 지금 상태 |
|---|---|
| 수명주기: 미완료 멀티파트 1일 | **보류.** 합본 FLAC 은 SDK 가 자동으로 멀티파트로 올려서, 조립 중 죽으면 조각난 업로드가 **콘솔에 안 보이면서 과금된다** |
| 수명주기: 합본 만료 | **보류** — 보존 기간이 제품 결정이다. 거는 순간 태그를 붙이는 코드도 필요하다 |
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

### 🔴 디스크가 빠듯하다 (2026-08-18 실측)

```
/dev/root   19G   14G 사용   5.1G 남음   (73%)      gp3 20 GiB

/home                 3.6G
Docker Build Cache    3.9G   ← 3.2G 회수 가능
Docker Images         1.2G
```

조립은 **회의 시간당 약 290 MB**를 임시로 쓴다. **root가 차면 조립만 실패하는 게 아니라
API도 멈춘다.**

```bash
sudo docker builder prune -f     # 3.2 GB 회수. 빌드마다 다시 쌓이므로 임시방편이다
```

**아직 안 늘렸다.** 지금 조립은 compose 의 이름 있는 볼륨 `diarization-tmp`
(`/var/tmp/diarization`)를 쓰는데, 그 볼륨도 결국 root 디스크(`/var/lib/docker`)에 산다 —
**옮긴 것이 아니라 API 와 같은 디스크를 계속 쓴다.** 볼륨을 키우거나(20 → 30 GiB) 별도
EBS 를 붙여 그 마운트 지점을 옮겨야 실제로 갈린다.

### S3 게이트웨이 엔드포인트가 앱 서브넷에 안 걸려 있다

`vpce-0881f772011e57dd1`이 **이미 있는데** 라우트 테이블이 어긋난다 — 엔드포인트는
`rtb-01713391…`·`rtb-009d23f8…`(private)에 걸렸고 앱 서브넷은 `rtb-0c40256d…`다.
**앱의 S3 트래픽은 IGW로 나간다.**

고치는 것은 엔드포인트에 앱 라우트 테이블을 추가하는 것 하나고 무료·무중단이다. 다만 같은
리전 EC2→S3는 IGW로 나가도 전송비가 0이라(NAT가 없다) **이득은 「공용 인터넷을 안 탄다」뿐**이다.

### 확인

EC2에서 — **인스턴스 Role로 도는지**부터 본다.

```bash
aws sts get-caller-identity --query Arn --output text
#   .../assumed-role/heymoa-ec2-role/i-...  이어야 한다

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
주입하므로 OTLP 로그 전송을 위해 `logback-spring.xml`을 건드릴 필요도 없다.

`application-prod.yml`의 `logging.pattern.correlation` 한 줄이 파일·콘솔 로그에 `trace_id`를
찍는다. ssh로 파일을 읽을 때 Grafana의 트레이스와 대조하는 유일한 연결 고리다.

### 잘 들어가는지 확인

Grafana Cloud에서:

- **Application Observability** — `heymoa-server` 서비스 카드와 RED 메트릭
- **Explore → Tempo → Search** — Service Name 드롭다운에 `heymoa-server`. 여기가 제일 빨리 반응한다
- 트레이스 스팬 상세 → 그 요청의 로그로 이동되면 상관까지 정상

EC2에서 전송 실패를 보려면 앱 로그를 본다. agent는 실패를 자기 stdout에 찍는다.

```bash
docker logs --since 10m heymoa-app 2>&1 | grep -i 'otel\|otlp\|Failed to export'
```

| 증상 | 원인 |
|---|---|
| `401`/`403` | 토큰이 `base64("인스턴스ID:glc_토큰")` 형태가 아니다. `glc_`를 그대로 넣었거나 조직 ID(`o`)를 인스턴스 ID로 썼다 |
| `404` | 엔드포인트 끝에 `/otlp`가 빠졌다 |
| 연결 자체 실패 | `OTEL_EXPORTER_OTLP_PROTOCOL`이 `grpc`다. 게이트웨이는 `http/protobuf`만 받는다 |
| 에러는 없는데 안 보임 | 스팬이 아예 안 생긴 것이다. 트래픽을 보냈는지, agent가 붙었는지(`docker exec heymoa-app ls /opt/otel`) 확인한다 |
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
| 구조화 메타데이터 (`\|` 뒤에 쓴다) | `trace_id` `span_id` `scope_name` `severity_text` `exception_type` `exception_message` `exception_stacktrace` `requestId` `clientIp` `userAgent` … |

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
| `compose.yml` | `OTEL_INSTRUMENTATION_MICROMETER_ENABLED=true` (기본값 false) |
| 코드 | `Metrics.globalRegistry`에 기록 (주입받은 `MeterRegistry` 빈은 그 **자식**이라 위로 안 간다) |

배포 뒤 Grafana Explore에서 확인한다. 값이 없으면 위 둘 중 하나가 빠진 것이다.

```promql
count by (__name__) ({__name__=~"transcription_.*|agentchat_.*", job="heymoa/heymoa-server"})
```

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
자릿수가 바로 바뀐다. `/var/log/heymoa`가 갑자기 커지면 트래픽이 아니라 예외를 먼저 본다.

(원래 CloudWatch 절에 있던 값이다. CloudWatch는 APP-256·APP-275에서 걷어냈지만 이 관찰은
수집처와 무관하게 유효해서 옮겨 적는다.)

## 재시작과 중지

같은 이미지와 같은 Secret 값으로 단순 재시작:

```bash
docker restart heymoa-app
```

컨테이너 중지:

```bash
docker stop heymoa-app
```

중지된 컨테이너 시작:

```bash
docker start heymoa-app
```

코드나 앱 설정 Secret, DB Secret이 변경되었다면 `docker restart` 대신 반드시 새 배포를
실행한다.

```bash
git pull --ff-only origin dev
./deploy/app/deploy.sh
```

## 문제 확인

컨테이너가 반복 재시작하면 먼저 상태와 로그를 확인한다.

```bash
docker ps --all --filter name=heymoa-app
docker logs --tail 300 heymoa-app
```

Secret 조회만 확인할 때는 값을 화면에 출력하지 않고 ARN만 조회한다. 둘 다 읽히는지 본다.

```bash
for secret_id in 'heymoa/server/prod' 'rds!db-6e699368-28b6-44df-a65c-203c66dc1d32'; do
  aws secretsmanager get-secret-value \
    --region ap-northeast-2 \
    --secret-id "${secret_id}" \
    --query ARN \
    --output text \
    --no-cli-pager
done
```

값을 보지 않고 어떤 키가 들어 있는지만 확인할 때는 키 목록만 뽑는다.

```bash
aws secretsmanager get-secret-value \
  --region ap-northeast-2 \
  --secret-id heymoa/server/prod \
  --query SecretString --output text --no-cli-pager | jq -r 'keys[]'
```

주요 실패 원인은 다음과 같다.

- `AccessDeniedException`: EC2 IAM Role의 Secret 읽기 권한 확인. 앱 설정 Secret을 새로
  만들었다면 인라인 정책(`heymoa-server-secret-read`)의 리소스 ARN 끝에 `-*`가 있는지 본다
- `Required command not found`: EC2에 표시된 명령 설치
- `Secret values must not contain newlines`: 해당 키의 값에서 개행을 없애고 Secret을 다시 쓴다
- Compose의 `is required` 오류: 앱 설정 Secret에 그 키가 있는지 위 키 목록 명령으로 확인
- DB 연결 실패: RDS Security Group, Secret 상태, `DB_NAME=postgres` 확인
- Docker 빌드 중 메모리 부족: 기존 불필요 컨테이너와 이미지 사용량 확인
- 분석 요청이 안 나가거나(`analysis.ai.base-url` 오류) 콜백이 안 옴: 앱 설정 Secret의
  `ANALYSIS_AI_BASE_URL`·`ANALYSIS_AI_CALLBACK_BASE_URL`이 heymoa-ai EC2의 실제 사설
  IP로 설정됐는지 확인. heymoa-ai EC2를 재생성했다면 사설 IP가 바뀌었을 수 있다
- heymoa-ai 쪽에서 `/internal/**` 호출이 401: 이 서버의 `INTERNAL_API_TOKEN`과
  heymoa-ai `.env`의 `INTERNAL_TOKEN`이 같은 값인지 확인(변수명은 repo마다 다르다)
- heymoa-ai에서 이 서버로 연결 자체가 안 됨: `heymoa-app-sg` 인바운드에 8080이
  `heymoa-ai-sg` 원본으로 등록됐는지 확인
