# HeyMoa API 배포

EC2에서는 Docker가 애플리케이션을 빌드하고 실행한다. EC2 호스트에 JDK나 Gradle을
설치하지 않는다. `deploy.sh`가 Secrets Manager에서 앱 설정과 RDS 자격증명을 읽어
환경변수로 주입하고, Docker의 builder 단계가 `bootJar`를 만든 뒤 JRE 실행 이미지를
생성한다.

## 사전 조건

EC2에 다음 명령이 설치되어 있어야 한다.

```bash
docker --version
docker compose version
aws --version
jq --version
```

EC2에 연결된 IAM Role에는 **앱 설정 Secret과 RDS Secret 둘 다**에 대한
`secretsmanager:GetSecretValue` 권한이 있어야 한다. EC2에 AWS Access Key를 저장하거나
`aws configure`를 실행하지 않는다.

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
| `ELEVENLABS_API_KEY` | 사용하지 않을 때는 빈 문자열로 둘 수 있다 |
| `INTEGRATION_TOKEN_ENCRYPTION_KEY` `INTEGRATION_TOKEN_ENCRYPTION_SALT` `INTEGRATION_OAUTH_STATE_KEY` `INTERNAL_API_TOKEN` `OAUTH2_LINEAR_CLIENT_ID` `OAUTH2_LINEAR_CLIENT_SECRET` `OAUTH2_GITHUB_CLIENT_ID` `OAUTH2_GITHUB_CLIENT_SECRET` | 도구 연동(APP-68). **8개 전부 필수** — 없으면 컨테이너가 기동에 실패한다 |
| `ANALYSIS_AI_BASE_URL` `ANALYSIS_AI_CALLBACK_BASE_URL` | heymoa-ai 별도 EC2(APP-190). **둘 다 필수** |
| `GRAFANA_CLOUD_OTLP_TOKEN` | 관측(APP-254). **필수.** 값은 `base64("인스턴스ID:glc_토큰")`이고 `glc_` 토큰 자체가 아니다 |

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
read -rsp 'ELEVENLABS_API_KEY: ' NEW_VALUE && echo
export NEW_VALUE

aws secretsmanager get-secret-value --region ap-northeast-2 \
  --secret-id heymoa/server/prod --query SecretString --output text --no-cli-pager \
  | jq -c 'if env.NEW_VALUE == null then error("NEW_VALUE is not exported") else .ELEVENLABS_API_KEY = env.NEW_VALUE end' \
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
docker compose \
  -f deploy/app/compose.yml \
  up -d --build api-server
```

이 명령만 직접 실행하면 두 Secret에서 가져오는 앱 설정과 `DB_USERNAME`·`DB_PASSWORD`가
셸 환경에 없어서 `is required`로 실패한다. 실제 배포에는 항상 `deploy.sh`를 사용한다.

`--build`가 Docker 내부에서 최신 소스로 JAR와 이미지를 다시 만든다. 빌드가 성공하면
Compose가 기존 컨테이너를 새 이미지로 교체한다. 빌드가 실패하면 새 이미지로 교체하지
않으므로 기존 컨테이너는 계속 실행된다.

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

정상이면 `status`가 `UP`인 JSON이 반환된다. actuator의 `8081`은 EC2의
`127.0.0.1`에만 바인딩되어 외부 인터넷에 공개되지 않는다.

애플리케이션 API의 `8080`은 heymoa-ai가 콜백·컨텍스트 조회로 호출해야 해서
**루프백에 묶지 않는다.** 인터넷에서 접근되지 않는 것은 EC2 보안 그룹이 담당한다 —
인바운드는 `heymoa-ai-sg`(heymoa-ai EC2)에서만 허용하고, 그 외 원본은 전부 막는다.
이 보안 그룹 규칙이 없는 상태로 배포하면 API가 서브넷 전체에 열린다.

컨테이너 내부 셸:

```bash
docker exec -it heymoa-app sh
```

컨테이너 환경변수에는 Secret이 포함되므로 전체 환경변수를 출력하거나
`docker inspect` 결과를 공유하지 않는다.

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

### 비용과 한도

무료 티어는 **활성 시리즈 10k**이고 넘으면 초과분이 **조용히 버려진다.** 알림이 없어 나중에
"그래프가 비었네"로 발견한다. Grafana의 **Administration → Usage**에서 주기적으로 본다.

`OTEL_EXPORTER_OTLP_METRICS_DEFAULT_HISTOGRAM_AGGREGATION`이 방어의 핵심이다. 기본 explicit
bucket은 (라우트 × 메서드 × 응답코드) 조합마다 18 series를 만든다.

트레이스는 샘플링 없이 100%로 시작한다. **비율을 낮추면 에러 트레이스도 같은 비율로 버려진다**
— head sampling은 에러와 성공을 구분할 수 없다. 실측 후에 정한다 (APP-257).

## CloudWatch Logs (APP-206)

> ⚠️ 이 절은 APP-256에서 제거된다. 로그는 위 OTel 경로로 Grafana Cloud에 들어간다.

배포가 컨테이너를 교체하므로 `docker logs`가 들고 있던 것은 배포 시점에 사라진다. 호스트
바인드 마운트(`/var/log/heymoa`)가 그것을 보완하지만 인스턴스를 잃으면 같이 잃는다.
CloudWatch는 그 바깥에 두는 사본이다.

### 수집원은 **하나만** 고른다 — 돈이 걸린 결정

prod 프로파일은 **같은 로그를 콘솔과 파일에 둘 다 쓴다**(`logback-spring.xml`). 에이전트가
양쪽을 수집하면 **전량이 두 번 과금된다.**

권장은 **CloudWatch Agent가 `/var/log/heymoa/app.log`만 tail** 하는 것이다.

| | `awslogs` 드라이버 | **Agent가 파일 tail (권장)** |
|---|---|---|
| compose 변경 | `logging.driver`를 교체 | **없음** |
| 배포 흐름 영향 | 이미지 재빌드·재기동에 얽힌다 | **없음** — 호스트 데몬이라 배포와 독립 |
| `docker logs` | **죽는다** | 그대로 산다 |

이 레포는 EC2에서 `git pull → docker build → 재기동` 한다. Agent는 그 흐름 **바깥**에 있어
배포 스크립트를 안 건드리고, 재빌드·재기동 중에도 파일을 계속 따라간다.

### 지금 붙어 있는 것

2026-07-26에 설치를 마쳤다. 로그 그룹은 **`/heymoa/app`**, 스트림은 인스턴스 ID
(`i-0364e2cd1bbbd3ad8`), 보존 기간은 **30일**이다. 인스턴스를 새로 만들지 않는 한 아래
설치 절차를 다시 밟을 일은 없다.

### 설치 — 인스턴스를 재생성했을 때만

**1. IAM — 운영자 자격증명으로, EC2 밖에서.** EC2 Role(`heymoa-ec2-role`)에 관리형 정책
하나를 붙인다. **Access Key를 새로 만들지 않는다** — 기존 `secretsmanager:GetSecretValue`와
같은 방식이다.

```bash
aws iam attach-role-policy --role-name heymoa-ec2-role \
  --policy-arn arn:aws:iam::aws:policy/CloudWatchAgentServerPolicy
```

**이 명령을 EC2 안에서 실행하면 `AccessDenied`가 난다.** 인스턴스 Role에는
`iam:AttachRolePolicy`가 없고, 자기 자신에게 정책을 붙일 권한을 주는 것도 옳지 않다.
운영자 세션(SSO 등)에서 실행한다.

**기존 `heymoa-ec2-role`을 그대로 쓰는 인스턴스라면 이 단계는 건너뛴다** — 정책은 Role에
붙어 있고 인스턴스는 프로파일로 물려받는다. 아래로 확인한다.

```bash
aws iam list-attached-role-policies --role-name heymoa-ec2-role
```

`CloudWatchAgentServerPolicy`에는 `logs:CreateLogGroup`·`CreateLogStream`·`PutLogEvents`·
`DescribeLogStreams`·`DescribeLogGroups`에 더해 **`logs:PutRetentionPolicy`까지** 들어 있다.
그래서 보존 기간도 인스턴스가 스스로 건다 — 로그 그룹을 손으로 만들 필요가 없다.

**2. 에이전트 — EC2 안에서.** 호스트는 **Ubuntu 24.04 / arm64(Graviton)** 다. `dnf`도 `yum`도 없고,
배포판·아키텍처가 URL에 박혀 있으니 그대로 복사하기 전에 `uname -m`과 `/etc/os-release`를
확인한다.

```bash
curl -fsSL -o /tmp/amazon-cloudwatch-agent.deb \
  https://amazoncloudwatch-agent.s3.amazonaws.com/ubuntu/arm64/latest/amazon-cloudwatch-agent.deb
sudo dpkg -i -E /tmp/amazon-cloudwatch-agent.deb

sudo tee /opt/aws/amazon-cloudwatch-agent/etc/heymoa.json >/dev/null <<'JSON'
{
  "logs": {
    "logs_collected": {
      "files": {
        "collect_list": [
          {
            "file_path": "/var/log/heymoa/app.log",
            "log_group_name": "/heymoa/app",
            "log_stream_name": "{instance_id}",
            "retention_in_days": 30,
            "timestamp_format": "%Y-%m-%dT%H:%M:%S.%f",
            "timezone": "UTC",
            "multi_line_start_pattern": "^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}"
          }
        ]
      }
    }
  }
}
JSON

sudo /opt/aws/amazon-cloudwatch-agent/bin/amazon-cloudwatch-agent-ctl \
  -a fetch-config -m ec2 -s -c file:/opt/aws/amazon-cloudwatch-agent/etc/heymoa.json
```

설정에서 뺄 수 없는 둘:

- **`retention_in_days`** — 로그 그룹 기본값은 "만료 없음"이라 안 걸면 저장 비용이 영구히
  누적된다. 에이전트가 그룹을 만들면서 같이 걸어주므로 별도 명령이 필요 없다.
  검증: 그룹의 보존 정책을 `aws logs delete-retention-policy`로 지운 뒤 에이전트를 재기동하면
  30일로 되돌아온다
- **`multi_line_start_pattern`** — Java 스택트레이스는 여러 줄이다. 이게 없으면 `at ...`
  프레임 하나하나가 별개 이벤트가 되어 예외 하나를 재조립할 수 없다. 패턴은 logback의
  `FILE_LOG_PATTERN`이 내는 ISO-8601 머리(`2026-07-26T15:24:05.831Z`)에 맞춘 것이라,
  로그 패턴을 바꾸면 여기도 같이 바꾼다

`agent.run_as_user`는 **넣지 않는다.** Linux에서 에이전트는 기본으로 root로 뜨고
(`ps -o user= -C amazon-cloudwatch-agent`로 확인), `app.log`는 `0644`에 상위 디렉터리도 전부
통과 가능이라 `cwagent`로도 읽힌다. 굳이 root를 명시하면 나중에 최소 권한 사용자로 내리는
길만 막는다.

`app.log.*.gz`(회전 산출물)는 수집 대상에 넣지 않는다. 같은 내용이 두 번 들어간다.

### 상태 확인

```bash
sudo /opt/aws/amazon-cloudwatch-agent/bin/amazon-cloudwatch-agent-ctl -a status
sudo tail -50 /opt/aws/amazon-cloudwatch-agent/logs/amazon-cloudwatch-agent.log
```

실제로 들어가는지는 CloudWatch 쪽에서 본다.

```bash
aws logs tail /heymoa/app --region ap-northeast-2 --since 10m --follow
```

`--region`을 빼면 기본 리전이 설정 안 된 환경에서 `You must specify a region`으로 실패한다.
(`aws iam attach-role-policy`는 IAM이 전역 서비스라 리전이 필요 없다.)

⚠️ **Logs Insights는 로그 그룹 생성 시각보다 앞선 구간을 아예 질의하지 못한다.** 범위를
그 앞으로 잡으면 `MalformedQueryException: Query's end date and time is either before the log
groups creation time`이 난다. 첫 기동 때 딸려 올라간 백필분(아래 참고)이 여기 걸린다 —
데이터는 들어가 있고 `filter-log-events`·`get-log-events`로는 읽히는데 Insights에서만 안 보인다.
"Insights가 0건이니 로그가 안 들어왔다"고 읽으면 틀린다.

### 배포할 때 주의할 것

- Agent는 배포와 **독립**이다. `git pull → docker build → 재기동`이 Agent를 건드리지 않고,
  Agent도 컨테이너 교체를 신경쓰지 않는다. 배포 절차에 추가할 단계가 없다
- 컨테이너를 바꿔도 `/var/log/heymoa`는 호스트에 남아 Agent가 이어서 읽는다. 다만
  **파일을 지우거나 옮기면** Agent가 offset을 잃는다 — 청소는 logback의 롤링 정책
  (50MB·14일·1GB)에 맡기고 손으로 지우지 않는다
- **처음 켤 때 Agent는 파일을 끝이 아니라 처음부터 읽는다.** 47 MB가 쌓인 상태에서 켜면
  그 47 MB가 한 번에 수집된다(1회 약 $0.04). 알고 켜면 놀랄 일이 아니지만, 감량 전
  수백 MB가 쌓인 파일에 붙이면 얘기가 달라진다
- 인스턴스를 재생성하면 IAM Role을 다시 붙이고 Agent를 다시 설치해야 한다

### 실측 (2026-07-26, 감량 전)

| | 값 |
|---|---|
| `app.log` | 47,246,837 B / 8시간 1분 |
| 총 줄 수 | 406,505 |
| **스택트레이스 프레임** | **395,621줄 · 46,338,922 B (98.1%)** |
| WARN 이벤트 | 2,637건 |
| 환산 | 141 MB/일 · **4.24 GB/월** |

WARN 2,637건이 46 MB를 만들었다. 1위는 `Full authentication is required` 2,516건으로,
APP-205의 인증 재시도 루프가 `RestAuthenticationEntryPoint`를 때린 흔적이다.

서울(ap-northeast-2) 단가는 **수집 $0.76/GB**, **저장 $0.0314/GB-월**
(AWS 공개 가격 파일 `pricing.us-east-1.amazonaws.com/.../ap-northeast-2/index.json`,
`APN2-DataProcessing-Bytes`·`APN2-TimedStorage-ByteHrs`).

### 실측 (2026-07-26, 감량 후)

감량 배포 직후 15분(15:21~15:36 UTC) 구간을 같은 방법으로 다시 쟀다.

| | 값 |
|---|---|
| 바이트 | 7,406 B / 15분 |
| 줄 수 | 58 |
| 환산 | 0.7 MB/일 · **0.021 GB/월** |

| | GB/월 | 수집 비용 |
|---|---|---|
| 감량 전 | 4.24 | 약 $3.2 |
| **감량 후 (실측)** | **0.021** | **약 $0.02** |

**절대 금액은 작다.** 이 작업의 값은 요금이 아니라 (1) 트래픽이 늘면 저 98%가 같이 늘고,
(2) 46 MB의 스택 속에서 진짜 오류를 찾을 수 없다는 데 있다.

측정 구간이 15분으로 짧아 트래픽 편차를 못 걸렀다. 자릿수를 보는 용도이지 정밀한
월 요금 예측이 아니다. 정확한 값은 이제 CloudWatch의 `IncomingBytes` 지표가 알려준다.

⚠️ 그 15분의 7.4 KB 중 대부분이 **`AnalysisDispatchHandler`의 디스패치 실패 스택 2건**이다.
heymoa-ai가 `400 Bad Request: body: Field required`를 돌려준다. 이건 로그 문제가 아니라
실제 연동 결함이며 — 붙이자마자 CloudWatch가 잡아준 첫 건이다 — **APP-217**로 분리했다.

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
