#!/usr/bin/env python3
"""결제 「결과 불명 복구」·거래 대사·카드 등록 재현 하네스 (PRO-75, APP-1557·APP-1561·APP-1585·APP-1600). Python 3 표준 라이브러리만 씁니다.

실행마다 전용 Postgres·Valkey 컨테이너, 독립 fake PG(sqlite), 앱 child JVM(bootJar)을 새로 띄우고 끝나면 모두 지웁니다.
앱은 SIGKILL 로 죽였다 다시 띄울 수 있습니다. 결과는 evidence/<runId>/manifest.json 과 정제한 로그 요약으로 남깁니다.

저장소 루트에서:  python3 -I docs/issues/PRO-75-billing/harness/harness.py all
"""
import argparse
import base64
import hashlib
import hmac
import json
import os
import random
import re
import shutil
import signal
import socket
import sqlite3
import subprocess
import sys
import tempfile
import threading
import time
import traceback
import urllib.error
import urllib.parse
import urllib.request
import uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[3]
EVIDENCE = HERE.parent / 'evidence'
FAKE_PG = HERE.parent / 'fake-pg' / 'fake_pg.py'
JAR = REPO / 'build' / 'libs' / 'heymoa-server-0.0.1-SNAPSHOT.jar'

# local 프로필 값(application.yml 의 local 문서). 시험용 비밀값이라 실제 비밀이 아닙니다
ACCESS_TOKEN_SECRET = 'access-token-jwt-secret-12345678901234567890-!@#$%^&*()'
FAKE_SECRET = 'test_sk_fake_a'
FAKE_MID = 'FAKE_MID_A'
PRODUCT_VERSION = 'TEST_MONTHLY_V1'
AGREEMENT_VERSION = 'BILLING_TEST_V1'
WORKSPACE_NAME = '결제하네스'
CROCKFORD = '0123456789ABCDEFGHJKMNPQRSTVWXYZ'
KST = timezone(timedelta(hours=9))
SCENARIOS = ['A1', 'A2', 'A3', 'A4', 'A5', 'B1', 'S1', 'S2', 'R1', 'R2', 'G1', 'G2', 'C1', 'W1', 'N1']
# fake PG 의 시험 카드번호(fake_pg.TEST_CARDS 와 같다). 로그·DB 에 남으면 안 되는 값이다
CARDS = {'approve': '4111111111111111', 'reject': '4000000000000002', 'decline': '4000000000000069'}
# 앱이 스스로 거래를 수집하게 하는 짧은 간격(운영 기본은 하루, 첫 회 5분 뒤). 분류·적용 tick 도 짧게 둔다
COLLECT_ARGS = ['--billing.collection.cron=* * * * * *', '--billing.collection.apply-interval=PT1S']


def tsid():
    """13자 TSID(Crockford base32, 64비트). 앱이 만든 값과 같은 꼴입니다."""
    n = (int(time.time() * 1000) - 1577836800000) << 22 | random.getrandbits(22)
    return ''.join(CROCKFORD[(n >> (60 - 5 * i)) & 0x1F] if i else CROCKFORD[n >> 60 & 0xF] for i in range(13))


def free_port():
    with socket.socket() as s:
        s.bind(('127.0.0.1', 0))
        return s.getsockname()[1]


def b64(b):
    return base64.urlsafe_b64encode(b).rstrip(b'=').decode()


def access_token(user_id):
    now = int(time.time())
    head = b64(json.dumps({'alg': 'HS256'}).encode())
    body = b64(json.dumps({'sub': user_id, 'token_type': 'access', 'iat': now, 'exp': now + 3600}).encode())
    sig = b64(hmac.new(ACCESS_TOKEN_SECRET.encode(), f'{head}.{body}'.encode(), hashlib.sha256).digest())
    return f'{head}.{body}.{sig}'


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **k):
        return None


OPENER = urllib.request.build_opener(NoRedirect)


def http(method, url, body=None, cookie=None, timeout=30):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    if data is not None:
        req.add_header('Content-Type', 'application/json')
    if cookie:
        req.add_header('Cookie', f'access_token={cookie}')
    try:
        with OPENER.open(req, timeout=timeout) as r:
            raw = r.read()
            return r.status, dict(r.headers), json.loads(raw) if raw else None
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            parsed = json.loads(raw) if raw else None
        except ValueError:
            parsed = None
        return e.code, dict(e.headers), parsed


class Run:
    """실행 하나. 모든 외부 자원(컨테이너·프로세스·임시 폴더)을 소유하고 [close] 가 지웁니다."""

    def __init__(self, scenario, args):
        self.scenario = scenario
        self.args = args
        self.run_id = f"{scenario}-{datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ')}-{uuid.uuid4().hex[:6]}"
        self.tmp = Path(tempfile.mkdtemp(prefix=f'pro75-{self.run_id}-', dir=args.tmp))
        self.out = EVIDENCE / self.run_id
        self.started = time.monotonic()
        self.pg_port, self.valkey_port = free_port(), free_port()
        self.fake_port, self.app_port = free_port(), free_port()
        self.containers = []
        self.fake = None
        self.app = None
        self.app_starts = 0
        self.workspace_id = tsid()
        self.other_workspace_id = tsid()  # 시드만 하는 두 번째 집행 공간
        self.users = {'admin': tsid(), 'admin2': tsid()}
        self.secrets = set(CARDS.values())  # 로그에 있으면 안 되는 값(카드번호·billingKey·시크릿)
        self.timeline = []
        self.app_args = []
        self.fake_args = []

    # ---- 자원 ----
    def mark(self, event, **kv):
        self.timeline.append({'tMs': int((time.monotonic() - self.started) * 1000), 'event': event, **kv})

    def start_infra(self):
        pg = f'pro75h-{self.run_id.lower()}-pg'
        vk = f'pro75h-{self.run_id.lower()}-valkey'
        subprocess.run(['docker', 'run', '-d', '--rm', '--name', pg, '-e', 'POSTGRES_DB=heymoa', '-e',
                        'POSTGRES_USER=heymoa', '-e', 'POSTGRES_PASSWORD=heymoa', '-p',
                        f'127.0.0.1:{self.pg_port}:5432', 'postgres:18.4'], check=True, capture_output=True)
        self.containers.append(pg)
        subprocess.run(['docker', 'run', '-d', '--rm', '--name', vk, '-p', f'127.0.0.1:{self.valkey_port}:6379',
                        'valkey/valkey:9.1'], check=True, capture_output=True)
        self.containers.append(vk)
        self.wait(lambda: subprocess.run(['docker', 'exec', pg, 'pg_isready', '-U', 'heymoa', '-d', 'heymoa'],
                                         capture_output=True).returncode == 0, 60, 'postgres 준비')
        self.pg_container = pg
        self.fake_log = open(self.tmp / 'fake-pg.log', 'ab')
        self.start_fake()
        self.secrets.add(FAKE_SECRET)

    def start_fake(self):
        """같은 포트·같은 sqlite 로 띄운다. 멈췄다 다시 띄워도 장부(승인·요청 수)는 남고 장애 목록·시계는 사라진다."""
        self.fake = subprocess.Popen(
            [sys.executable, '-I', str(FAKE_PG), '--port', str(self.fake_port), '--db', str(self.tmp / 'fake.sqlite3'),
             '--merchant', f'{FAKE_SECRET}={FAKE_MID}'] + self.fake_args,
            stdout=self.fake_log, stderr=subprocess.STDOUT)
        self.wait(lambda: self.fake_admin('GET', '/_admin/health')[0] == 200, 20, 'fake PG 준비')
        self.mark('fake_pg_started')

    def stop_fake(self):
        """프로세스를 죽여 포트에 아무도 듣지 않게 한다 — 앱의 연결이 거부된다(요청이 PG 에 닿지 않는다)."""
        self.fake.kill()
        self.fake.wait(10)
        self.mark('fake_pg_stopped')

    def app_log_count(self, needle):
        return sum(p.read_text(errors='replace').count(needle) for p in sorted(self.tmp.glob('app-*.log')))

    def start_app(self):
        self.app_starts += 1
        env = dict(os.environ)
        env.update({
            'SPRING_DATASOURCE_URL': f'jdbc:postgresql://localhost:{self.pg_port}/heymoa',
            'REDIS_PORT': str(self.valkey_port),
            'AWS_SQS_LISTENER_ENABLED': 'false',
            'BILLING_FAKE_ENABLED': 'true',
            'BILLING_ENFORCED_WORKSPACE_IDS': f'{self.workspace_id},{self.other_workspace_id}',
            'BILLING_FAKE_BASE_URL': f'http://localhost:{self.fake_port}',
        })
        log = open(self.tmp / f'app-{self.app_starts}.log', 'ab')
        cmd = ['java', '-jar', str(self.jar), f'--server.port={self.app_port}',
               f'--app.api.base-url=http://localhost:{self.app_port}'] + self.app_args
        self.app_cmd = cmd
        self.app = subprocess.Popen(cmd, env=env, stdout=log, stderr=subprocess.STDOUT, cwd=self.tmp)
        log_path = self.tmp / f'app-{self.app_starts}.log'
        self.wait(lambda: 'Started Application' in log_path.read_text(errors='replace') or self.app.poll() is not None,
                  180, '앱 기동')
        if self.app.poll() is not None:
            raise RuntimeError(f'앱이 기동 중 종료됐습니다: exit={self.app.returncode}')
        self.mark('app_started', start=self.app_starts)

    def kill_app(self):
        self.app.send_signal(signal.SIGKILL)
        self.app.wait(10)
        self.mark('app_sigkill', start=self.app_starts)

    def close(self):
        for p in (self.app, self.fake):
            if p and p.poll() is None:
                p.kill()
                p.wait(10)
        for c in self.containers:
            subprocess.run(['docker', 'rm', '-f', c], capture_output=True)

    @staticmethod
    def wait(cond, seconds, what):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            try:
                if cond():
                    return
            except Exception:
                pass
            time.sleep(0.2)
        raise TimeoutError(f'{what} 대기 시간 초과({seconds}s)')

    # ---- DB·fake ----
    def sql(self, query):
        r = subprocess.run(['docker', 'exec', '-i', self.pg_container, 'psql', '-U', 'heymoa', '-d', 'heymoa', '-At',
                            '-F', '\t', '-v', 'ON_ERROR_STOP=1', '-c', query], capture_output=True, text=True)
        if r.returncode != 0:
            raise RuntimeError(f'psql 실패: {r.stderr.strip()}')
        return [line.split('\t') for line in r.stdout.splitlines() if line]

    def scalar(self, query):
        rows = self.sql(query)
        return rows[0][0] if rows else None

    def fake_admin(self, method, path, body=None):
        return http(method, f'http://localhost:{self.fake_port}{path}', body)

    def fault(self, **f):
        status, _, resp = self.fake_admin('POST', '/_admin/faults', f)
        assert status == 200, resp
        self.mark('fault_injected', op=f['op'], mode=f['mode'], times=f.get('times', 1))
        return resp

    def ledger(self):
        return self.fake_admin('GET', f'/_admin/ledger?merchantId={FAKE_MID}')[2]

    def seed(self):
        """local-run.md 의 방법: 집행 공간·ADMIN 둘·멤버 행을 psql 로 넣고 HS256 접근 토큰을 쿠키로 씁니다."""
        stmts = []
        for i, uid in enumerate(self.users.values()):
            stmts.append(
                "INSERT INTO users (id, email, name, created_at, updated_at) "
                f"VALUES ('{uid}', 'harness-{i}-{uid.lower()}@example.test', '하네스{i}', now(), now())")
        for ws in (self.workspace_id, self.other_workspace_id):
            stmts.append(f"INSERT INTO workspaces (id, name, created_at, updated_at) "
                         f"VALUES ('{ws}', '{WORKSPACE_NAME}', now(), now())")
            for uid in self.users.values():
                stmts.append("INSERT INTO workspace_members (id, workspace_id, user_id, role, created_at, updated_at) "
                             f"VALUES ('{tsid()}', '{ws}', '{uid}', 'ADMIN', now(), now())")
        self.sql('; '.join(stmts))
        self.cookies = {k: access_token(v) for k, v in self.users.items()}

    # ---- 결제 흐름 ----
    def api(self, method, path, body=None, who='admin'):
        return http(method, f'http://localhost:{self.app_port}{path}', body, self.cookies[who])

    def create_setup(self, request_key=None, who='admin', workspace_id=None):
        return self.api('POST', f'/v1/workspaces/{workspace_id or self.workspace_id}/billing/setups', {
            'purpose': 'PURCHASE', 'expectedProductVersion': PRODUCT_VERSION, 'agreementVersion': AGREEMENT_VERSION,
            'requestKey': request_key or str(uuid.uuid4())}, who)

    def submit_card(self, setup_id, kind='approve', who='admin', workspace_id=None):
        """카드를 제출한다. 서버가 그 자리에서 fake 에 빌키 발급을 부른다(첫 승인은 tick). (상태, 헤더, 본문)."""
        return self.api('POST', f'/v1/workspaces/{workspace_id or self.workspace_id}/billing/setups/{setup_id}/card', {
            'cardNumber': CARDS[kind], 'expiryMonth': '12', 'expiryYear': '30', 'identity': '800101',
            'passwordPrefix': '12'}, who)

    def purchase(self, kind='approve', workspace_id=None):
        status, _, created = self.create_setup(workspace_id=workspace_id)
        assert status == 201, (status, created)
        setup_id = created['data']['setupId']
        status, _, done = self.submit_card(setup_id, kind, workspace_id=workspace_id)
        assert status == 200, (status, done)
        self.mark('card_submitted', kind=kind, setupStatus=done['data']['setupStatus'])
        return setup_id

    def attempt_rows(self):
        return [dict(zip(['id', 'orderId', 'status', 'claimGeneration', 'firstDispatched', 'manualReview', 'errorCode'], r))
                for r in self.sql("SELECT id, order_id, status, claim_generation, first_dispatched_at IS NOT NULL, "
                                  "requires_manual_review, coalesce(error_code, '') FROM billing_payment_attempts ORDER BY created_at")]

    def attempt_dates(self):
        """마지막 시도의 첫 전송·PG 승인 시각을 한국 날짜(YYYYMMDD)로."""
        rows = self.sql("SELECT to_char(first_dispatched_at AT TIME ZONE 'Asia/Seoul', 'YYYYMMDD'), "
                        "coalesce(to_char(approved_at AT TIME ZONE 'Asia/Seoul', 'YYYYMMDD'), '') "
                        'FROM billing_payment_attempts ORDER BY created_at')
        return dict(zip(['dispatchedOn', 'approvedOn'], rows[-1])) if rows else {}

    def wait_attempt(self, status, seconds=90):
        seen = []

        def check():
            rows = self.attempt_rows()
            cur = rows[-1]['status'] if rows else None
            if cur and (not seen or seen[-1] != cur):
                seen.append(cur)
                self.mark('attempt_status', status=cur)
            return cur == status
        self.wait(check, seconds, f'attempt {status}')
        return seen

    def db_summary(self):
        q = lambda s: self.sql(s)
        return {
            'setups': [dict(zip(['status', 'failureCode'], r)) for r in q("SELECT status, coalesce(failure_code,'') FROM billing_setups")],
            'cycles': [dict(zip(['status'], r)) for r in q('SELECT status FROM billing_cycles')],
            'attempts': self.attempt_rows(),
            'grants': [dict(zip(['sourceKind', 'status'], r)) for r in q('SELECT source_kind, status FROM billing_entitlement_grants')],
            'refunds': [dict(zip(['origin', 'status', 'claimGeneration', 'manualReview'], r))
                        for r in q('SELECT origin, status, claim_generation, requires_manual_review FROM billing_refunds')],
            'subscription': [dict(zip(['status', 'closedReason', 'chargeGeneration'], r))
                             for r in q("SELECT status, coalesce(closed_reason,''), charge_generation FROM billing_subscriptions")],
            'commands': int(self.scalar('SELECT count(*) FROM billing_commands')),
        }

    def fake_billing_keys(self):
        with sqlite3.connect(self.tmp / 'fake.sqlite3') as c:
            return [r[0] for r in c.execute('SELECT billing_key FROM billing_keys')]

    # ---- 증거 ----
    def write_evidence(self, inputs, expected, actual, checks, first_pass, limits, error=None, reached_target=True):
        self.out.mkdir(parents=True, exist_ok=True)
        self.secrets.update(self.fake_billing_keys())
        app_logs = sorted(self.tmp.glob('app-*.log'))
        text = ''.join(p.read_text(errors='replace') for p in app_logs)
        fake_text = (self.tmp / 'fake-pg.log').read_text(errors='replace')
        leaks = {'app': sum(text.count(s) for s in self.secrets if s), 'fakePg': sum(fake_text.count(s) for s in self.secrets if s)}
        patterns = {'billingKeyPrefix': 'bk_', 'cardPassword': 'cardPw', 'birthDate': '800101', 'secretKey': FAKE_SECRET}
        greps = {name: {'app': text.count(p), 'fakePg': fake_text.count(p)} for name, p in patterns.items()}
        # 비밀값이 로그에 보이면 다른 검사가 다 맞아도 실패다
        checks = checks + [check('로그 비밀값·패턴 0건', sum(leaks.values()) + sum(sum(g.values()) for g in greps.values()), 0)]
        billing = [line for line in text.splitlines() if re.search(r'결제|거래|fake PG|billing', line)]
        mask = lambda line: re.sub('|'.join(re.escape(s) for s in self.secrets if s) or '$^', '****', line)
        (self.out / 'app-billing.log').write_text('\n'.join(mask(l)[:400] for l in billing[-400:]) + '\n')
        (self.out / 'fake-pg.jsonl').write_text('\n'.join(mask(l) for l in fake_text.splitlines()[-300:]) + '\n')
        if error or not all(c['ok'] for c in checks):
            verdict = 'fail'
        elif not reached_target:
            verdict = 'inconclusive'  # 검사는 맞지만 노린 지점을 재현하지 못했다
        else:
            verdict = 'pass'
        manifest = {
            'runId': self.run_id,
            'scenario': self.scenario,
            # 실행 시작 때 고정한 값이다(끝날 때 HEAD 가 아니다). 앱은 jarSha256 의 jar 로 돌았다
            **self.provenance,
            'reachedTarget': reached_target,
            'appCommand': ' '.join(Path(c).name if c.endswith('.jar') else c for c in self.app_cmd),
            'appStarts': self.app_starts,
            'inputs': inputs,
            'expected': expected,
            'actual': actual,
            'checks': checks,
            'verdict': verdict,
            'firstRunPassed': first_pass,
            'error': error,
            'elapsedMs': int((time.monotonic() - self.started) * 1000),
            'timeline': self.timeline,
            'logSecretScan': {'knownSecretValues': len(self.secrets), 'occurrences': leaks, 'patterns': greps},
            'limits': limits,
        }
        (self.out / 'manifest.json').write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + '\n')
        return manifest


def check(name, actual, expected):
    return {'name': name, 'expected': expected, 'actual': actual, 'ok': actual == expected}


def http_and_effects(led):
    return {'httpRequests': led['httpRequests'], 'effects': led['effects']}


# 망취소 시각은 unknown-recheck × 3 보다 앞이어야 하고 빠른 조회 간격은 그보다 짧아야 기동한다(APP-1687). 단위를 2초로 줄였으니 같이 줄인다.
# 이 시나리오들의 승인 장애는 효과 뒤 응답 유실·보류뿐이라 조회가 승인을 찾고 망취소·갱신 재전송에 닿지 않는다(N1 만 망취소를 본다).
# 승인 복구는 전용 tick(charge-recover-interval)이 하고 recover-interval 은 환불·키 삭제·등록 만료만 돈다
COMMON_ARGS = ['--billing.lease=PT8S', '--billing.unknown-recheck=PT2S', '--billing.tick.execute-interval=PT1S',
               '--billing.tick.recover-interval=PT2S', '--billing.tick.charge-recover-interval=PT2S',
               '--billing.charge-fast-lookup-interval=PT1S', '--billing.net-cancel-after=PT5S']


# ---- 시나리오 ----
def a1(run):
    run.app_args = COMMON_ARGS
    run.start_app()
    run.seed()
    run.fault(op='charge', mode='DROP_RESPONSE_AFTER_EFFECT', match={}, times=1)
    run.purchase()
    seen = run.wait_attempt('SUCCEEDED')
    led, db = run.ledger(), run.db_summary()
    return {
        'inputs': {'faults': [{'op': 'charge', 'mode': 'DROP_RESPONSE_AFTER_EFFECT', 'times': 1}]},
        'expected': {'attemptCount': 1, 'statusPath': ['PROCESSING', 'UNKNOWN', 'SUCCEEDED'], 'approvals': 1,
                     'chargeHttp': 1, 'paidGrants': 1},
        'actual': {'attemptStatusSeen': seen, 'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('attemptCount', len(db['attempts']), 1), check('UNKNOWN 을 거쳤다', 'UNKNOWN' in seen, True),
                   check('approvals', led['effects']['approvals'], 1), check('chargeHttp', led['httpRequests']['charge'], 1),
                   check('paidGrants', sum(g['sourceKind'] == 'PAID' for g in db['grants']), 1),
                   # 화면이 시도 요약의 errorCode 를 「확정 거절 코드」로 읽는다. 성공한 시도에 결과 불명 코드가 남으면 안 된다
                   check('SUCCEEDED 시도의 errorCode', db['attempts'][-1]['errorCode'], '')],
        'limits': ['UNKNOWN 은 DB 폴링(200ms)으로 관측했다. 복구가 그보다 빠르면 놓칠 수 있다',
                   'fake 는 응답 유실을 연결 종료로 만든다(읽기 타임아웃이 아니다)'],
    }


def a2(run):
    run.app_args = COMMON_ARGS
    run.start_app()
    run.seed()
    run.fault(op='charge', mode='HOLD_AFTER_EFFECT', match={}, times=1, barrier='b1')
    run.purchase()
    run.wait(lambda: run.fake_admin('GET', '/_admin/barriers')[2]['b1']['waiting'] == 1, 30, 'HOLD 도착')
    run.mark('charge_held_after_effect')
    run.kill_app()
    before = run.attempt_rows()
    run.fake_admin('POST', '/_admin/barriers/b1/release')
    run.mark('barrier_released')
    run.start_app()
    seen = run.wait_attempt('SUCCEEDED')
    after = run.attempt_rows()
    led, db = run.ledger(), run.db_summary()
    same = [(r['id'], r['orderId']) for r in before] == [(r['id'], r['orderId']) for r in after]
    return {
        'inputs': {'faults': [{'op': 'charge', 'mode': 'HOLD_AFTER_EFFECT', 'barrier': 'b1'}],
                   'kill': 'SIGKILL 앱 JVM (PG 응답 대기 중)'},
        'expected': {'attemptCount': 1, 'sameAttemptAcrossRestart': True, 'approvals': 1, 'chargeHttp': 1, 'paidGrants': 1},
        'actual': {'beforeKill': before, 'afterRestart': after, 'attemptStatusSeen': seen,
                   'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('attemptCount', len(db['attempts']), 1), check('재기동 전후 attempt id·orderId 동일', same, True),
                   check('approvals', led['effects']['approvals'], 1),
                   check('chargeHttp(시도당 1, 재전송 0)', led['httpRequests']['charge'], 1),
                   check('paidGrants', sum(g['sourceKind'] == 'PAID' for g in db['grants']), 1)],
        'limits': ['재기동 뒤 복구는 리스(8s) 만료 뒤 복구 tick 이 조회로만 확정한다(승인을 다시 보내지 않는다)'],
    }


LOCK_APP_NAME = 'pro75-harness-lock'


def a3(run):
    """결과 TX 직전 종료. 결과 반영은 root(구독) 행을 가장 먼저 잠근다(ApplyChargeResultHandler: root → cycle → attempt).
    하네스가 그 행을 먼저 잡아 두면 앱은 PG 응답을 받은 뒤 그 잠금에서 기다린다 — 기다리는 것을 확인하고 죽인다."""
    run.app_args = COMMON_ARGS
    run.start_app()
    run.seed()
    run.fault(op='charge', mode='HOLD_AFTER_EFFECT', match={}, times=1, barrier='b1')
    run.purchase()
    run.wait(lambda: run.fake_admin('GET', '/_admin/barriers')[2]['b1']['waiting'] == 1, 30, 'HOLD 도착')
    run.mark('charge_held_after_effect')
    lock_sql = f"SELECT id FROM billing_subscriptions WHERE workspace_id = '{run.workspace_id}' FOR UPDATE"
    locker = subprocess.Popen(['docker', 'exec', '-i', run.pg_container, 'psql', '-U', 'heymoa', '-d', 'heymoa', '-At',
                               '-v', 'ON_ERROR_STOP=1'], stdin=subprocess.PIPE, stdout=subprocess.DEVNULL,
                              stderr=subprocess.DEVNULL, text=True)
    try:
        locker.stdin.write(f"SET application_name = '{LOCK_APP_NAME}';\nBEGIN;\n{lock_sql};\n")
        locker.stdin.flush()
        run.wait(lambda: run.scalar(f"SELECT count(*) FROM pg_stat_activity WHERE application_name = '{LOCK_APP_NAME}' "
                                    "AND state = 'idle in transaction' AND query ILIKE '%FOR UPDATE%'") == '1',
                 10, '하네스 root 잠금')
        run.mark('root_locked_by_harness')
        # 잠금 전에 시도가 이미 결과를 가졌으면(그럴 수 없지만) 지점이 아니다
        at_lock = run.attempt_rows()[-1]['status']
        run.fake_admin('POST', '/_admin/barriers/b1/release')
        run.mark('barrier_released')
        waiter_q = ("SELECT a.pid, a.wait_event_type, substring(lower(a.query) from '\\sfrom\\s+(\\w+)'), "
                    "a.query ~* 'for\\s+(no key\\s+)?update' "
                    "FROM pg_stat_activity a WHERE a.application_name <> '" + LOCK_APP_NAME + "' AND "
                    "(SELECT pid FROM pg_stat_activity WHERE application_name = '" + LOCK_APP_NAME + "') = ANY(pg_blocking_pids(a.pid))")
        waiters = []
        # fake 어댑터 읽기 타임아웃(10s) 안에 응답이 나갔으니, 그 응답을 받은 결과 TX 가 곧 잠금에 줄 선다
        run.wait(lambda: bool(waiters.extend(run.sql(waiter_q)) or waiters), 8, '결과 TX 의 잠금 대기')
        waiter = [dict(zip(['pid', 'waitEventType', 'table', 'forUpdate'], w)) for w in waiters]
        run.mark('result_tx_waiting_on_root', waiters=len(waiter))
        run.kill_app()
        before = run.attempt_rows()
        locker.stdin.write('COMMIT;\n\\q\n')
        locker.stdin.close()
        locker.wait(10)
        run.mark('harness_lock_released')
    finally:
        if locker.poll() is None:
            locker.kill()
    # 죽은 앱의 백엔드는 잠금을 얻은 뒤 클라이언트가 없어 커밋하지 못하고 끝난다. 풀고 나서도 PROCESSING 이어야 한다
    time.sleep(1)
    after_unlock = run.attempt_rows()
    run.start_app()
    seen = run.wait_attempt('SUCCEEDED')
    after = run.attempt_rows()
    led, db = run.ledger(), run.db_summary()
    same = [(r['id'], r['orderId']) for r in before] == [(r['id'], r['orderId']) for r in after]
    blocked_on_root = any(w['waitEventType'] == 'Lock' and w['table'] == 'billing_subscriptions' and w['forUpdate'] == 't'
                          for w in waiter)
    reached = (at_lock == 'PROCESSING' and blocked_on_root and bool(before) and before[-1]['status'] == 'PROCESSING'
               and after_unlock[-1]['status'] == 'PROCESSING')
    return {
        'reachedTarget': reached,
        'inputs': {'faults': [{'op': 'charge', 'mode': 'HOLD_AFTER_EFFECT', 'barrier': 'b1'}],
                   'lock': f'HOLD 중 별도 psql 세션(application_name={LOCK_APP_NAME})에서 BEGIN; {lock_sql} → HOLD 풂 → '
                           '앱 결과 TX 가 그 잠금에서 기다리는 것을 pg_blocking_pids 로 확인 → SIGKILL → COMMIT 으로 잠금 풂 → 재기동',
                   'kill': 'SIGKILL 앱 JVM (PG 응답 수신 뒤, 결과 TX 가 root 잠금 대기 중)'},
        'expected': {'attemptCount': 1, 'sameAttemptAcrossRestart': True, 'approvals': 1, 'paidGrants': 1,
                     'atKill': 'PROCESSING', 'resultTxBlockedOnRoot': True},
        'actual': {'attemptAtLock': at_lock, 'lockWaiters': waiter, 'beforeKill': before, 'afterUnlock': after_unlock,
                   'afterRestart': after, 'attemptStatusSeen': seen, 'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('attemptCount', len(db['attempts']), 1), check('재기동 전후 attempt id·orderId 동일', same, True),
                   check('approvals', led['effects']['approvals'], 1), check('chargeHttp', led['httpRequests']['charge'], 1),
                   check('paidGrants', sum(g['sourceKind'] == 'PAID' for g in db['grants']), 1)],
        'limits': ['reachedTarget 근거: 잠금 직전 시도 PROCESSING, 잠금 대기자 중 billing_subscriptions 를 잠그려는 Lock 대기가 있음, '
                   '죽인 순간과 잠금을 푼 뒤에도 PROCESSING. 대기자가 결과 TX 라는 것은 쿼리 모양(구독 FOR UPDATE)과 시점(HOLD 를 푼 직후)으로 '
                   '짐작한다 — 같은 행을 잠그는 다른 tick 이 그 순간 줄 섰을 가능성은 배제하지 않았다',
                   '하네스 잠금이 앱의 다른 작업(복구·갱신 tick)도 막을 수 있다. 앱에는 잠금 대기 시간 제한이 없다'],
    }


def a4(run):
    """자정 경계. 응답을 잃은 승인이 PG 에는 전송 다음 날짜(KST)로 잡혀 있다. 조회는 전송 날짜에서 못 찾고 다음 날에서 찾는다.
    fake 의 시계(/_admin/clock)를 다음 한국 자정 직후로 옮겨 승인 시각을 내일로 만든다. 앱 시계는 그대로라 전송은 오늘이다."""
    run.app_args = COMMON_ARGS
    run.start_app()
    run.seed()
    now = datetime.now(timezone.utc)
    kst_now = now.astimezone(KST)
    next_midnight = (kst_now + timedelta(days=1)).replace(hour=0, minute=0, second=1, microsecond=0)
    offset = (next_midnight - kst_now).total_seconds()
    status, _, _ = run.fake_admin('POST', '/_admin/clock', {'offsetSeconds': offset})
    assert status == 200, status
    run.mark('fake_clock_moved_past_midnight', offsetSeconds=int(offset))
    run.fault(op='charge', mode='DROP_RESPONSE_AFTER_EFFECT', match={}, times=1)
    run.purchase()
    seen = run.wait_attempt('SUCCEEDED')
    led, db, dates = run.ledger(), run.db_summary(), run.attempt_dates()
    reached = bool(dates) and dates['dispatchedOn'] != dates['approvedOn'] and 'UNKNOWN' in seen
    return {
        'reachedTarget': reached,
        'inputs': {'faults': [{'op': 'charge', 'mode': 'DROP_RESPONSE_AFTER_EFFECT', 'times': 1}],
                   'fakeClock': f'POST /_admin/clock offsetSeconds={int(offset)} (다음 한국 자정 + 1초)'},
        'expected': {'chargeHttp': 1, 'findHttp': 2, 'approvals': 1, 'final': 'SUCCEEDED', 'paidGrants': 1,
                     'approvedOn': 'dispatchedOn + 1일'},
        'actual': {'attemptStatusSeen': seen, 'dates': dates, 'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('chargeHttp(시도당 1, 재전송 0)', led['httpRequests']['charge'], 1),
                   check('findHttp(전송 날짜 못 찾음 + 다음 날 찾음)', led['httpRequests']['find'], 2),
                   check('approvals', led['effects']['approvals'], 1),
                   check('final', db['attempts'][-1]['status'], 'SUCCEEDED'),
                   check('paidGrants', sum(g['sourceKind'] == 'PAID' for g in db['grants']), 1)],
        'limits': ['fake 의 시계만 옮겨 승인 날짜를 내일로 만든다. 승인 시각이 앱 시계보다 최대 하루 앞서 첫 기간도 그만큼 앞선다',
                   '한국 자정 직전(1초 안)에 돌리면 전송도 내일이 되어 지점에 닿지 못한다(reachedTarget=false → inconclusive)'],
    }


def a5(run):
    run.app_args = COMMON_ARGS
    run.start_app()
    run.seed()
    run.fault(op='charge', mode='HOLD_AFTER_EFFECT', match={}, times=1, barrier='b1')
    run.purchase()
    run.wait(lambda: run.fake_admin('GET', '/_admin/barriers')[2]['b1']['waiting'] == 1, 30, 'HOLD 도착')
    run.mark('charge_held_after_effect')
    status, _, _ = run.api('DELETE', f'/v1/workspaces/{run.workspace_id}/members/me', {'workspaceName': WORKSPACE_NAME})
    assert status == 204, status
    run.mark('payer_left')
    run.fake_admin('POST', '/_admin/barriers/b1/release')
    run.mark('barrier_released')
    run.wait(lambda: run.scalar("SELECT status FROM billing_refunds") == 'SUCCEEDED', 60, '보상 환불 완료')
    run.mark('refund_succeeded')
    led, db = run.ledger(), run.db_summary()
    return {
        'inputs': {'faults': [{'op': 'charge', 'mode': 'HOLD_AFTER_EFFECT', 'barrier': 'b1'}],
                   'action': '응답 대기 중 결제자(ADMIN 2명 중 1명)가 DELETE /v1/workspaces/{id}/members/me'},
        'expected': {'attempt': 'SUCCEEDED', 'grants': 0, 'refund': ['COMPENSATION', 'SUCCEEDED'], 'approvals': 1,
                     'cancels': 1, 'cancelHttp': 1, 'subscription': 'FREE'},
        'actual': {'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('attempt', db['attempts'][-1]['status'], 'SUCCEEDED'), check('grants', len(db['grants']), 0),
                   check('chargeHttp(시도당 1)', led['httpRequests']['charge'], 1),
                   check('refund', [db['refunds'][0]['origin'], db['refunds'][0]['status']] if db['refunds'] else None,
                         ['COMPENSATION', 'SUCCEEDED']),
                   check('approvals', led['effects']['approvals'], 1), check('cancels', led['effects']['cancels'], 1),
                   check('cancelHttp', led['httpRequests']['cancel'], 1),
                   check('subscription', db['subscription'][0]['status'], 'FREE')],
        'limits': ['fake 어댑터 읽기 타임아웃(10s) 안에 나가기·release 를 끝내야 한다. 넘으면 결과 불명 경로로 간다'],
    }


def b1(run):
    run.app_args = COMMON_ARGS
    run.start_app()
    run.seed()
    key = str(uuid.uuid4())
    creates = parallel(10, lambda: run.create_setup(key))
    created = next(r[2] for r in creates if r[0] == 201)
    setup_id = created['data']['setupId']
    run.mark('creates_done', statuses=sorted(r[0] for r in creates))
    submits = parallel(10, lambda: run.submit_card(setup_id))
    run.mark('submits_done', statuses=sorted(r[0] for r in submits))
    run.wait_attempt('SUCCEEDED')
    time.sleep(3)  # 늦은 중복 실행이 없는지 tick 몇 번을 더 본다
    led, db = run.ledger(), run.db_summary()
    create_codes = sorted(r[0] for r in creates)
    submit_codes = sorted(r[0] for r in submits)
    return {
        'inputs': {'concurrency': {'createSameRequestKey': 10, 'submitCardSameSetup': 10}},
        'expected': {'createStatuses': [200] * 9 + [201], 'submitStatuses': [200] * 10, 'setups': 1, 'cycles': 1,
                     'attempts': 1, 'approvals': 1, 'billingKeys': 1, 'issueHttp': 1},
        'actual': {'createStatuses': create_codes, 'submitStatuses': submit_codes,
                   'submitSetupStatuses': sorted(r[2]['data']['setupStatus'] for r in submits if r[2] and r[2].get('data')),
                   'sameSetupId': len({r[2]['data']['setupId'] for r in creates if r[2] and r[2].get('data')}) == 1,
                   'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('createStatuses', create_codes, [200] * 9 + [201]),
                   check('submitStatuses', submit_codes, [200] * 10),
                   check('setups', len(db['setups']), 1), check('cycles', len(db['cycles']), 1),
                   check('attempts', len(db['attempts']), 1), check('approvals', led['effects']['approvals'], 1),
                   check('chargeHttp(시도당 1)', led['httpRequests']['charge'], 1),
                   check('billingKeys', led['effects']['billingKeys'], 1),
                   check('issueHttp(같은 등록의 동시 제출은 발급 한 번)', led['httpRequests']['issue'], 1)],
        'limits': ['동시성은 HTTP 스레드 10개의 시작선을 맞춘 것뿐이다(서버 잠금 대기는 IT 가 따로 본다)'],
    }


def s1(run):
    """빌키 발급 응답을 잃는다(fake 는 키를 만든 뒤 연결을 끊는다). 다시 보내지 않고 등록을 결과 불명으로 닫고, 새 등록으로 구매한다."""
    run.app_args = COMMON_ARGS
    run.start_app()
    run.seed()
    status, _, created = run.create_setup()
    assert status == 201, (status, created)
    lost = created['data']['setupId']
    run.fault(op='issue', mode='DROP_RESPONSE_AFTER_EFFECT', match={'orderId': lost}, times=1)
    status, _, view = run.submit_card(lost)
    run.mark('lost_submitted', status=status, setupStatus=(view or {}).get('data', {}).get('setupStatus'))
    time.sleep(5)  # 복구 tick 몇 번 동안 다시 보내지 않는지 본다
    led_lost = run.ledger()
    run.purchase()
    run.wait_attempt('SUCCEEDED')
    led, db = run.ledger(), run.db_summary()
    return {
        'inputs': {'faults': [{'op': 'issue', 'mode': 'DROP_RESPONSE_AFTER_EFFECT', 'match': 'orderId=첫 등록 id'}]},
        'expected': {'lostView': [200, 'ISSUE_UNKNOWN', ['START_PURCHASE']], 'issueHttpAfterLost': 1,
                     'setups': ['ISSUE_UNKNOWN', 'ISSUED'], 'issueHttp': 2, 'fakeBillingKeys': 2, 'approvals': 1,
                     'subscription': 'ACTIVE'},
        'actual': {'lostView': view, 'fakePgAfterLost': http_and_effects(led_lost), 'fakePg': http_and_effects(led),
                   'db': db},
        'checks': [check('응답 잃은 제출의 뷰', [status, view['data']['setupStatus'], view['data']['allowedActions']],
                         [200, 'ISSUE_UNKNOWN', ['START_PURCHASE']]),
                   check('발급 HTTP(재전송 0)', led_lost['httpRequests']['issue'], 1),
                   check('등록', [s['status'] for s in db['setups']], ['ISSUE_UNKNOWN', 'ISSUED']),
                   check('발급 HTTP 합계', led['httpRequests']['issue'], 2),
                   check('fake 빌링키(우리가 모르는 키 1 + 쓰는 키 1)', led['effects']['billingKeys'], 2),
                   check('수단(쓰는 키만)', int(run.scalar('SELECT count(*) FROM billing_payment_methods')), 1),
                   check('approvals', led['effects']['approvals'], 1),
                   check('구독', db['subscription'][0]['status'], 'ACTIVE')],
        'limits': ['응답 유실은 fake 가 효과 뒤 연결을 끊어 만든다(읽기 시간 초과가 아니다)',
                   '잃은 응답의 빌키는 대행사(fake)에 남는다 — 우리가 지울 길이 없다(contract 「한계」)'],
    }


def s2(run):
    """카드사가 발급을 거절하는 카드로 제출한다. 등록은 거절로 닫히고, 다른 카드로 새 등록해 구매한다."""
    run.app_args = COMMON_ARGS
    run.start_app()
    run.seed()
    status, _, created = run.create_setup()
    assert status == 201, (status, created)
    status, _, view = run.submit_card(created['data']['setupId'], kind='reject')
    run.mark('rejected_submitted', status=status, setupStatus=(view or {}).get('data', {}).get('setupStatus'))
    run.purchase()
    run.wait_attempt('SUCCEEDED')
    led, db = run.ledger(), run.db_summary()
    return {
        'inputs': {'cards': ['발급 거절 카드(fake TEST_CARDS reject)', '승인 카드']},
        'expected': {'rejectedView': [200, 'ISSUE_REJECTED', 'DECLINED'], 'setups': ['ISSUE_REJECTED', 'ISSUED'],
                     'issueHttp': 2, 'fakeBillingKeys': 1, 'approvals': 1, 'subscription': 'ACTIVE'},
        'actual': {'rejectedView': view, 'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('거절 제출의 뷰', [status, view['data']['setupStatus'], view['data']['status']],
                         [200, 'ISSUE_REJECTED', 'DECLINED']),
                   check('등록', [s['status'] for s in db['setups']], ['ISSUE_REJECTED', 'ISSUED']),
                   check('발급 HTTP', led['httpRequests']['issue'], 2),
                   check('fake 빌링키', led['effects']['billingKeys'], 1),
                   check('시도(거절 등록은 시도를 만들지 않음)', [a['status'] for a in db['attempts']], ['SUCCEEDED']),
                   check('approvals', led['effects']['approvals'], 1),
                   check('구독', db['subscription'][0]['status'], 'ACTIVE')],
        'limits': ['거절은 fake 의 시험 카드번호로 만든다(실제 카드사 거절 코드 분류는 어댑터 시험 몫)'],
    }


def parallel(n, fn):
    gate, results = threading.Barrier(n), [None] * n

    def work(i):
        gate.wait()
        results[i] = fn()
    threads = [threading.Thread(target=work, args=(i,)) for i in range(n)]
    for t in threads:
        t.start()
    for t in threads:
        t.join(60)
    return results


def reconciliation_rows(run):
    return {
        'staged': [dict(zip(['remoteStatus', 'status', 'reason', 'applyCode', 'claims'], r)) for r in run.sql(
            "SELECT remote_status, status, coalesce(reason, ''), coalesce(apply_code, ''), claim_generation "
            "FROM billing_remote_transactions ORDER BY occurred_at, remote_record_key")],
        'days': [dict(zip(['day', 'read'], r)) for r in run.sql(
            "SELECT day, read_at IS NOT NULL FROM billing_transaction_collection_days ORDER BY day")],
    }


# 수집은 닫힌 날(어제부터, KST)만 읽는다. 하루를 기다릴 수 없어 그 주문의 목록 거래를 어제 정오(KST)로 옮긴다(fake /_admin/backdate).
# fake 시계(A4 방식)를 옮기지 않는 까닭: 승인 시각이 어제가 되면 결제일자도 어제가 되어, 단건 조회가 전송 날짜(앱 시계 = 오늘)·다음 날을
# 지나 전날에서야 찾는다(APP-1600 부터 전날도 본다) — 대사가 보려는 것과 무관한 날짜 경계가 섞인다. backdate 는 목록 날짜만 옮기고
# 결제일자(조회·취소의 열쇠)는 그대로 둔다
def yesterday_noon_kst():
    day = (datetime.now(KST) - timedelta(days=1)).date()
    return datetime(day.year, day.month, day.day, 12, tzinfo=KST), day.isoformat()


def backdate_order_to_yesterday(run, order_id):
    at, day = yesterday_noon_kst()
    status, _, resp = run.fake_admin('POST', '/_admin/backdate',
                                     {'merchantId': FAKE_MID, 'orderId': order_id, 'transactionAt': at.isoformat()})
    assert status == 200, resp
    run.mark('transactions_backdated', day=day)
    return day


def listed_dates(run):
    """fake 가 받은 거래 목록 요청의 날짜(YYYYMMDD) 집합."""
    dates = set()
    for line in (run.tmp / 'fake-pg.log').read_text(errors='replace').splitlines():
        try:
            rec = json.loads(line)
        except ValueError:
            continue
        if rec.get('op') == 'transactions' and rec.get('date'):
            dates.add(rec['date'])
    return dates


def today_kst():
    return datetime.now(KST).strftime('%Y%m%d')


# 승인 조회는 결과 불명 직후 곧바로 한 번, 그 뒤 PG 에 물어보지 못한 결과 불명이라 빠른 조회 없이 unknown-recheck × 3·6·10(12s·24s·40s) 이고
# (APP-1687) 경계(unknown-alert-after = 14s)를 건너뛰지 않으므로 12s 다음
# 조회는 14s 다. 수동 확인도 14s 에 감시가 세운다. 그다음 조회는 24s — 표시와 그 조회 사이 약 10s 가 대사가 확정할 틈이다.
# 조회 장애 수 = 수동 확인까지의 실패 조회 수(곧바로·12s·14s) × 조회 한 번의 날짜 수(전송일·다음 날·전날)
FIND_FAULTS = 3 * 3
R1_RECHECK = 'PT4S'
R1_ALERT_AFTER = 'PT14S'


def r1(run):
    # 조회 세 번(결과 불명 직후·12s·경계 14s)이 500 으로 실패하고 14s 에 감시가 수동 확인을 세운다(APP-1600 — 집은 횟수가 아니라 첫 전송 뒤
    # 시간). 다음 조회는 24s 다. 그 틈에 대사가 확정해야 한다.
    # 조회 한 번은 전송 날짜 → 다음 날 → 전날을 본다(APP-1600). FakePgBillingProvider.findCharge 는 승인·거절일 때만 일찍 끝나고 500(불명)이면
    # 다음 날짜로 넘어가므로 복구 한 번에 find HTTP 3 이다 — 조회 장애는 3 × 3 = 9 번 넣는다.
    # 승인 결과 불명 뒤 승인 전송 보류(recheckAfter = 3s)는 승인이 한 건뿐이라 이 시나리오에 닿지 않는다
    run.app_args = ['--billing.lease=PT8S', f'--billing.unknown-recheck={R1_RECHECK}',
                    '--billing.charge-fast-lookup-interval=PT1S', '--billing.net-cancel-after=PT10S',
                    f'--billing.unknown-alert-after={R1_ALERT_AFTER}', '--billing.tick.execute-interval=PT1S',
                    '--billing.tick.recover-interval=PT1S', '--billing.tick.charge-recover-interval=PT1S',
                    '--billing.tick.watch-interval=PT1S',
                    '--billing.collection.apply-retry-after=PT1S'] + COLLECT_ARGS
    run.start_app()
    run.seed()
    # 앱이 1초마다 스스로 수집한다(어제부터 사흘). 복구가 멈추기(수동 확인) 전에 대사가 먼저 확정하면 이 시나리오가 보려는 「복구가 못 한 것을
    # 대사가 한다」가 아니게 되므로, 그때까지 fake 의 거래 목록을 500 으로 막는다. 수집은 날마다 「덜 읽음」을 내고 다음 회차에 다시 읽는다
    run.fault(op='transactions', mode='FAIL_BEFORE_EFFECT_500', match={}, times=100000)
    run.fault(op='charge', mode='DROP_RESPONSE_AFTER_EFFECT', match={}, times=1)
    run.fault(op='find', mode='FAIL_BEFORE_EFFECT_500', match={}, times=FIND_FAULTS)
    run.purchase()
    # 감시의 표시(14s)와 경계 조회(14s)는 어느 쪽이 먼저일지 모른다. 둘 다 끝나 주입한 장애를 다 쓴 때를 「복구가 멈춘 상태」로 본다
    # 경계 조회의 결과 TX 가 끝나 UNKNOWN 으로 돌아온 뒤를 찍는다(조회 중이면 PROCESSING)
    run.wait(lambda: (lambda a: bool(a) and a[-1]['manualReview'] == 't' and a[-1]['status'] == 'UNKNOWN')(run.attempt_rows())
             and run.ledger()['httpRequests']['find'] >= FIND_FAULTS, 60, '수동 확인과 조회 장애 소진')
    stalled = run.attempt_rows()[-1]
    finds_at_stall = run.ledger()['httpRequests']['find']
    run.mark('recovery_stalled', status=stalled['status'], claimGeneration=stalled['claimGeneration'], findHttp=finds_at_stall)
    incomplete_at_stall = run.app_log_count('거래 수집 덜 읽음')
    day = backdate_order_to_yesterday(run, run.scalar('SELECT order_id FROM billing_payment_attempts'))
    # 주입한 조회 장애 아홉 번(조회 세 번 × 세 날짜)은 복구가 다 썼다. 남은 것은 거래 목록 장애뿐이라 모두 풀면 다음 수집 회차가 읽는다
    status, _, _ = run.fake_admin('DELETE', '/_admin/faults')
    assert status == 200, status
    run.mark('transactions_fault_cleared')
    seen = run.wait_attempt('SUCCEEDED', seconds=30)
    time.sleep(2)  # 늦은 중복 반영이 없는지 tick 몇 번을 더 본다
    led, db, recon = run.ledger(), run.db_summary(), reconciliation_rows(run)
    approval_rows = [s for s in recon['staged'] if s['reason'] == 'UNKNOWN_APPROVAL']
    by_recon = [s['status'] for s in approval_rows] == ['APPLIED'] and approval_rows[0]['applyCode'] == 'EFFECT_APPLIED'
    reached = stalled['status'] == 'UNKNOWN' and finds_at_stall == FIND_FAULTS and by_recon
    return {
        'reachedTarget': reached,
        'inputs': {'faults': [{'op': 'charge', 'mode': 'DROP_RESPONSE_AFTER_EFFECT', 'times': 1},
                              {'op': 'find', 'mode': 'FAIL_BEFORE_EFFECT_500', 'times': FIND_FAULTS}],
                   'config': {'billing.unknown-recheck': R1_RECHECK, 'billing.unknown-alert-after': R1_ALERT_AFTER,
                              'billing.tick.watch-interval': 'PT1S'},
                   'reconciliation': '앱이 스스로 매초 수집(billing.collection.cron=* * * * * *, 어제부터 사흘). 수동 확인까지 거래 목록을 '
                                     '500 으로 막았다가 풂. 승인 거래의 목록 날짜를 어제로 옮김(/_admin/backdate)'},
        'expected': {'chargeHttp': 1, 'approvals': 1, 'paidGrants': 1, 'final': 'SUCCEEDED',
                     'findHttpAtStall': FIND_FAULTS, 'confirmedBy': 'reconciliation(APPLIED/EFFECT_APPLIED)', 'yesterday': '덜 읽음 → 다 읽음',
                     'todayListed': False},
        'actual': {'atStall': stalled, 'findHttpAtStall': finds_at_stall, 'incompleteLogsAtStall': incomplete_at_stall,
                   'attemptStatusSeen': seen, 'listedDates': sorted(listed_dates(run)),
                   'fakePg': http_and_effects(led), 'db': db, 'reconciliation': recon},
        'checks': [check('chargeHttp(승인 재전송 0)', led['httpRequests']['charge'], 1),
                   check('approvals', led['effects']['approvals'], 1),
                   check('paidGrants', sum(g['sourceKind'] == 'PAID' for g in db['grants']), 1),
                   check('final', db['attempts'][-1]['status'], 'SUCCEEDED'),
                   check('attemptCount', len(db['attempts']), 1),
                   check('목록 장애 동안 덜 읽음 로그', incomplete_at_stall > 0, True),
                   check('어제 다 읽음', [d['read'] for d in recon['days'] if d['day'] == day], ['t']),
                   check('오늘 목록 요청 0', today_kst() in listed_dates(run), False)],
        'limits': ['일반 복구는 수동 확인을 세운 뒤에도 첫 전송 기준 일정(unknown-recheck × 3·6·10)으로 조회를 계속한다. 「복구가 멈춘 상태」는 '
                   '수동 확인 표시·경계 조회(14s)와 다음 조회(24s) 사이의 틈(약 10s)으로 근사했다. 대사가 확정하지 못하고 복구가 먼저 확정하면 '
                   'applyCode=ALREADY_SETTLED 가 되고 verdict=inconclusive 다',
                   '수동 확인 전까지 거래 목록을 막은 것은 하네스의 장애 주입이다. 운영에서는 수집이 매일 04:00 한 번이라 그 틈이 저절로 생긴다',
                   '하루를 기다리지 않으려고 목록 거래의 날짜만 어제로 옮겼다(결제일자는 오늘 그대로). 실제 PG 에서 목록 날짜와 결제일자가 '
                   '같은 날이라는 것을 이 시나리오는 보지 않는다',
                   '한국 자정을 걸쳐 돌리면 하네스의 「어제」와 앱의 「어제」가 갈려 verdict 가 흔들린다'],
    }


def r2(run):
    run.app_args = COMMON_ARGS + COLLECT_ARGS
    # 그날 거래가 승인·취소 둘이라 한 쪽에 하나씩이면 날짜 하나가 두 쪽이다(최신순, hasMore·lastKey)
    run.fake_args = ['--list-page-size', '1']
    run.stop_fake()
    run.start_fake()
    run.start_app()
    run.seed()
    run.purchase()
    run.wait_attempt('SUCCEEDED')
    payment_key, order_id = run.sql('SELECT payment_key, order_id FROM billing_payment_attempts')[0]
    status, _, _ = run.fake_admin('POST', '/_admin/external-cancel',
                                  {'merchantId': FAKE_MID, 'paymentKey': payment_key, 'reason': 'merchant-console'})
    assert status == 200, status
    run.mark('external_cancel')
    day = backdate_order_to_yesterday(run, order_id)
    run.wait(lambda: run.scalar('SELECT status FROM billing_subscriptions') == 'ENDED', 30, '구독 종료')
    run.mark('subscription_ended')
    time.sleep(2)
    led, db, recon = run.ledger(), run.db_summary(), reconciliation_rows(run)
    cancel_rows = [s for s in recon['staged'] if s['remoteStatus'] == 'CANCELED']
    two_pages = run.app_log_count('result=Complete, pageCount=2, count=2')
    return {
        'inputs': {'action': 'fake PG /_admin/external-cancel 로 우리 서버를 거치지 않은 전액 취소',
                   'reconciliation': '앱이 스스로 매초 수집(billing.collection.cron=* * * * * *, 어제부터 사흘). 승인·취소 거래의 목록 날짜를 '
                                     '어제로 옮김(/_admin/backdate), fake 목록 한 쪽 1건(--list-page-size 1)'},
        'expected': {'cancelHttpFromServer': 0, 'cancels': 1, 'activePaidGrants': 0, 'subscription': ['ENDED', 'REFUNDED'],
                     'refunds': [['RECONCILIATION', 'SUCCEEDED']], 'yesterdayPages': 2, 'todayListed': False},
        'actual': {'fakePg': http_and_effects(led), 'db': db, 'reconciliation': recon,
                   'twoPageReads': two_pages, 'listedDates': sorted(listed_dates(run))},
        'checks': [check('cancelHttp(우리 서버가 보낸 취소)', led['httpRequests']['cancel'], 0),
                   check('chargeHttp(시도당 1)', led['httpRequests']['charge'], 1),
                   check('cancels', led['effects']['cancels'], 1),
                   check('activePaidGrants', sum(g['sourceKind'] == 'PAID' and g['status'] == 'ACTIVE' for g in db['grants']), 0),
                   check('subscription', [db['subscription'][0]['status'], db['subscription'][0]['closedReason']],
                         ['ENDED', 'REFUNDED']),
                   check('refunds', [[r['origin'], r['status']] for r in db['refunds']], [['RECONCILIATION', 'SUCCEEDED']]),
                   check('취소 행 적용', [[s['status'], s['applyCode']] for s in cancel_rows], [['APPLIED', 'EFFECT_APPLIED']]),
                   check('어제를 두 쪽으로 다 읽음', two_pages > 0 and [d['read'] for d in recon['days'] if d['day'] == day] == ['t'], True),
                   check('오늘 목록 요청 0', today_kst() in listed_dates(run), False)],
        'limits': ['외부 취소는 fake 관리 경로가 만든다(실제 PG 상점 화면 취소를 증명하지 않는다)',
                   '하루를 기다리지 않으려고 목록 거래의 날짜만 어제로 옮겼다(결제일자는 오늘 그대로)'],
    }


# 갱신 때가 되게 한다. 첫 구매가 정한 기간 [T, T+1달) 을 한 달 앞으로 옮겨 [T-1달, T) 로 만든다(T 는 방금이라 끝이 지났다).
# 갱신 예정 기간 = anchor.periodAfter(옮긴 기간) = 원래 첫 기간이라 결과 TX 의 「바로 앞 기간」 검사와 맞는다. 첫 PAID 지급·구매 cycle 의
# 기간도 같이 옮겨야 갱신을 기다리는 동안 옛 PAID 가 Pro 를 주지 않는다. 달 계산이 anchor 와 같도록 서울 시간대에서 뺀다.
# shortcut: anchor 일이 29~31 이면 앞 달에서 말일로 당겨져 periodAfter 와 어긋날 수 있다 — 그런 날 돌리면 결과가 period_moved 로 갈린다
SHIFT_PERIOD_SQL = (
    "SET TIME ZONE 'Asia/Seoul'; "
    "UPDATE billing_subscriptions SET current_period_start = current_period_start - interval '1 month', "
    "current_period_end = current_period_end - interval '1 month' WHERE status = 'ACTIVE'; "
    "UPDATE billing_cycles SET period_start = period_start - interval '1 month', period_end = period_end - interval '1 month' "
    "WHERE kind = 'PURCHASE' AND status = 'PAID'; "
    "UPDATE billing_entitlement_grants SET starts_at = starts_at - interval '1 month', ends_at = ends_at - interval '1 month' "
    "WHERE source_kind = 'PAID' AND status = 'ACTIVE'")
RENEW_ARGS = ['--billing.tick.renew-interval=PT1S']


def billing_view(run):
    status, _, body = run.api('GET', f'/v1/workspaces/{run.workspace_id}/billing')
    d = (body or {}).get('data') or {}
    ent = d.get('entitlement') or {}
    return {'http': status, 'status': d.get('status'), 'closedReason': d.get('closedReason'),
            'currentPeriod': d.get('currentPeriod'), 'entitlementKind': ent.get('kind'), 'planCode': ent.get('planCode')}


def epoch(iso):
    return datetime.fromisoformat(iso).timestamp() if iso else None


def renewal_rows(run):
    return [dict(zip(['cycleId', 'kind', 'status', 'scheduledStart', 'scheduledEnd', 'attempts'], r)) for r in run.sql(
        "SELECT c.id, c.kind, c.status, extract(epoch FROM c.scheduled_period_start), extract(epoch FROM c.scheduled_period_end), "
        "count(a.id) FROM billing_cycles c LEFT JOIN billing_payment_attempts a ON a.cycle_id = c.id "
        "WHERE c.kind = 'RENEWAL' GROUP BY c.id ORDER BY c.created_at")]


def unpaid_notifications(run):
    return [r[0] for r in run.sql("SELECT user_id FROM notifications WHERE type = 'SUBSCRIPTION_ENDED_UNPAID' ORDER BY user_id")]


def renewal_setup(run):
    """정상 첫 구매 → 승인 확정 → 기간을 옮겨 갱신 때로. 첫 구매의 orderId 를 돌려준다."""
    run.app_args = COMMON_ARGS + RENEW_ARGS
    run.start_app()
    run.seed()
    run.purchase()
    run.wait_attempt('SUCCEEDED')
    # 갱신 거절은 빌링키를 지운다. 지워진 뒤에는 장부에서 못 읽으니 로그 비밀값 검사용으로 미리 담는다
    run.secrets.update(run.fake_billing_keys())
    first_order = run.attempt_rows()[0]['orderId']
    run.mark('first_purchase_succeeded')
    return first_order


def order_ledger(run, order_id):
    return run.fake_admin('GET', f'/_admin/ledger/orders/{urllib.parse.quote(order_id)}?merchantId={FAKE_MID}')[2]


def g1(run):
    first_order = renewal_setup(run)
    run.fault(op='charge', mode='DROP_RESPONSE_AFTER_EFFECT', match={}, times=1)
    run.sql(SHIFT_PERIOD_SQL)
    run.mark('period_shifted')
    seen = run.wait_attempt('UNKNOWN', seconds=30)
    during = billing_view(run)
    status_after_read = run.attempt_rows()[-1]['status']
    run.mark('billing_read_while_unknown', entitlementKind=during['entitlementKind'], attemptAfterRead=status_after_read)
    seen += run.wait_attempt('SUCCEEDED')
    time.sleep(2)  # 늦은 중복 승인·종료가 없는지 tick 몇 번을 더 본다
    after = billing_view(run)
    led, db, renewals = run.ledger(), run.db_summary(), renewal_rows(run)
    renewal_order = run.attempt_rows()[-1]['orderId']
    rled = order_ledger(run, renewal_order)
    sched = renewals[0] if renewals else {}
    period_ok = bool(after['currentPeriod']) and bool(sched) and (
        round(epoch(after['currentPeriod']['start'])) == round(float(sched['scheduledStart']))
        and round(epoch(after['currentPeriod']['end'])) == round(float(sched['scheduledEnd'])))
    # 찍은 조회가 불명 구간 안이었는지: 읽은 뒤에도 시도가 아직 확정 전이어야 한다
    reached = status_after_read in ('UNKNOWN', 'PROCESSING')
    return {
        'reachedTarget': reached,
        'inputs': {'periodShift': SHIFT_PERIOD_SQL, 'faults': [{'op': 'charge', 'mode': 'DROP_RESPONSE_AFTER_EFFECT', 'times': 1,
                                                                'note': '첫 구매 확정 뒤에 주입해 갱신 승인에만 걸림'}],
                   'config': {'billing.tick.renew-interval': 'PT1S'}},
        'expected': {'renewalChargeHttp': 1, 'renewalFindHttp': '>=1', 'renewalApprovals': 1, 'totalApprovals': 2,
                     'renewalCycles': 1, 'renewalAttempts': 1, 'whileUnknown': ['ACTIVE', 'RENEWAL_PENDING'],
                     'afterConfirm': ['ACTIVE', 'PAID', 'scheduledPeriod'], 'unpaidNotifications': 0},
        'actual': {'firstOrderId': first_order, 'renewalOrderId': renewal_order, 'attemptStatusSeen': seen,
                   'billingWhileUnknown': during, 'attemptStatusAfterRead': status_after_read, 'billingAfterConfirm': after,
                   'renewals': renewals, 'renewalLedger': rled, 'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('갱신 승인 HTTP', rled['httpRequests']['charge'], 1),
                   check('갱신 조회 HTTP 1 이상', rled['httpRequests']['find'] >= 1, True),
                   check('갱신 승인 효과', rled['effects']['approvals'], 1),
                   check('첫 구매 승인 효과', order_ledger(run, first_order)['effects']['approvals'], 1),
                   check('승인 효과 합계', led['effects']['approvals'], 2),
                   check('UNKNOWN 을 거쳤다', 'UNKNOWN' in seen, True),
                   check('갱신 회차·시도', [(r['status'], r['attempts']) for r in renewals], [('PAID', '1')]),
                   check('불명 구간 요금제', [during['status'], during['entitlementKind']], ['ACTIVE', 'RENEWAL_PENDING']),
                   check('확정 뒤 요금제', [after['status'], after['entitlementKind']], ['ACTIVE', 'PAID']),
                   check('확정 뒤 기간 = 갱신 예정 기간', period_ok, True),
                   check('구독', [(s['status'], s['closedReason']) for s in db['subscription']], [('ACTIVE', '')]),
                   check('PAID 지급', sum(g['sourceKind'] == 'PAID' for g in db['grants']), 2),
                   check('종료 알림', len(unpaid_notifications(run)), 0)],
        'limits': ['갱신 때는 DB 의 기간 열을 한 달 앞으로 옮겨 만든다(앱 시계를 돌리지 않는다). 옮긴 열은 inputs.periodShift',
                   '불명 구간 요금제는 DB 폴링(200ms)으로 UNKNOWN 을 본 직후 한 번 읽는다. 읽은 뒤 시도가 이미 SUCCEEDED 면 '
                   'verdict=inconclusive 다'],
    }


def g2(run):
    first_order = renewal_setup(run)
    # fake 는 카드 종류를 빌링키 행에 둔다. 첫 승인 뒤 그 키를 「거절되는 카드」로 바꿔 갱신 승인만 403 REJECT_CARD_PAYMENT 가 된다
    with sqlite3.connect(run.tmp / 'fake.sqlite3', timeout=5) as c:
        flipped = c.execute("UPDATE billing_keys SET kind = 'decline'").rowcount
    run.mark('card_flipped_to_decline', rows=flipped)
    run.sql(SHIFT_PERIOD_SQL)
    run.mark('period_shifted')
    seen = run.wait_attempt('FAILED', seconds=30)
    run.wait(lambda: run.scalar('SELECT status FROM billing_subscriptions') == 'ENDED', 30, '구독 종료')
    run.mark('subscription_ended')
    run.wait(lambda: run.ledger()['httpRequests'].get('delete_key', 0) >= 1, 30, '빌링키 삭제 요청')
    run.mark('billing_key_delete_requested')
    time.sleep(2)
    view = billing_view(run)
    led, db, renewals = run.ledger(), run.db_summary(), renewal_rows(run)
    renewal_order = run.attempt_rows()[-1]['orderId']
    rled = order_ledger(run, renewal_order)
    notified = unpaid_notifications(run)
    methods = [r[0] for r in run.sql('SELECT status FROM billing_payment_methods ORDER BY created_at')]
    return {
        'inputs': {'periodShift': SHIFT_PERIOD_SQL,
                   'cardFlip': "fake sqlite: UPDATE billing_keys SET kind = 'decline' (첫 승인 뒤)",
                   'config': {'billing.tick.renew-interval': 'PT1S'}},
        'expected': {'renewalChargeHttp': 1, 'renewalApprovals': 0, 'totalApprovals': 1, 'renewal': ['ABANDONED', 1],
                     'subscription': ['ENDED', 'UNPAID'], 'billing': ['ENDED', 'UNPAID', 'FREE'],
                     'unpaidNotificationsPerAdmin': 1, 'deleteKeyHttp': 1},
        'actual': {'firstOrderId': first_order, 'renewalOrderId': renewal_order, 'attemptStatusSeen': seen, 'billing': view,
                   'renewals': renewals, 'renewalLedger': rled, 'notifiedUsers': len(notified), 'methods': methods,
                   'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('갱신 승인 HTTP', rled['httpRequests']['charge'], 1),
                   check('갱신 승인 효과', rled['effects']['approvals'], 0),
                   check('승인 효과 합계', led['effects']['approvals'], 1),
                   check('갱신 회차·시도', [(r['status'], r['attempts']) for r in renewals], [('ABANDONED', '1')]),
                   check('구독', [(s['status'], s['closedReason']) for s in db['subscription']], [('ENDED', 'UNPAID')]),
                   check('요금제 조회', [view['status'], view['closedReason'], view['entitlementKind']], ['ENDED', 'UNPAID', 'FREE']),
                   check('RENEWAL_PENDING 지급 회수', [g['status'] for g in db['grants'] if g['sourceKind'] == 'RENEWAL_PENDING'], ['REVOKED']),
                   check('종료 알림(ADMIN 마다 한 건)', notified, sorted(run.users.values())),
                   check('빌링키 삭제 HTTP', led['httpRequests'].get('delete_key', 0), 1)],
        'limits': ['거절은 fake 장부의 카드 종류를 바꿔 만든다(실제 카드사 거절 코드 분류는 어댑터 시험 몫)',
                   '빌링키 삭제는 복구 tick 이 이어서 한다. 삭제 HTTP 가 나간 것까지만 본다'],
    }


NOT_SENT_LOG = '결제 승인 미전송 되돌림 완료'


def c1(run):
    """PG 가 연결을 받지 않다가 살아난다. 갱신 승인이 「보내지 못했음」으로 PENDING 에 되돌아가고, fake 를 다시 띄우면 같은 시도가 한 번만
    승인된다. 첫 구매는 정상으로 끝낸 뒤 fake 프로세스를 죽여 갱신 승인만 연결 거부를 겪게 한다."""
    first_order = renewal_setup(run)
    run.stop_fake()
    run.sql(SHIFT_PERIOD_SQL)
    run.mark('period_shifted')
    run.wait(lambda: run.app_log_count(NOT_SENT_LOG) >= 2, 30, '보내지 못했음 두 번')
    during = run.attempt_rows()[-1]
    not_sent_while_down = run.app_log_count(NOT_SENT_LOG)
    run.mark('not_sent_observed', count=not_sent_while_down, status=during['status'], firstDispatched=during['firstDispatched'])
    run.start_fake()
    seen = run.wait_attempt('SUCCEEDED')
    time.sleep(2)  # 늦은 중복 승인이 없는지 tick 몇 번을 더 본다
    led, db, renewals = run.ledger(), run.db_summary(), renewal_rows(run)
    renewal_order = run.attempt_rows()[-1]['orderId']
    rled = order_ledger(run, renewal_order)
    reached = not_sent_while_down >= 2 and during['orderId'] == renewal_order and 'UNKNOWN' not in seen
    return {
        'reachedTarget': reached,
        'inputs': {'periodShift': SHIFT_PERIOD_SQL, 'outage': 'fake PG 프로세스 SIGKILL(포트에 듣는 이 없음) → 「보내지 못했음」 두 번 '
                                                           '관측 → 같은 포트·같은 sqlite 로 다시 띄움',
                   'config': {'billing.tick.renew-interval': 'PT1S'}},
        'expected': {'notSentWhileDown': '>=2', 'renewalChargeHttp': 1, 'renewalApprovals': 1, 'totalApprovals': 2,
                     'renewal': [('PAID', '1')], 'unknownSeen': False},
        'actual': {'firstOrderId': first_order, 'renewalOrderId': renewal_order, 'notSentWhileDown': not_sent_while_down,
                   'attemptWhileDown': during, 'attemptStatusSeen': seen, 'renewals': renewals, 'renewalLedger': rled,
                   'fakePg': http_and_effects(led), 'db': db},
        'checks': [check('갱신 승인 HTTP(PG 가 받은 것)', rled['httpRequests']['charge'], 1),
                   check('갱신 승인 효과', rled['effects']['approvals'], 1),
                   check('승인 효과 합계', led['effects']['approvals'], 2),
                   check('갱신 회차·시도', [(r['status'], r['attempts']) for r in renewals], [('PAID', '1')]),
                   check('PAID 지급', sum(g['sourceKind'] == 'PAID' for g in db['grants']), 2),
                   check('연결 거부 동안 전송 기록 없음', [during['status'] in ('PENDING', 'PROCESSING'),
                                                    during['status'] != 'PENDING' or during['firstDispatched'] == 'f'],
                         [True, True]),
                   check('UNKNOWN 을 거치지 않음', 'UNKNOWN' in seen, False)],
        'limits': ['연결 거부는 fake 프로세스를 죽여 만든다(포트가 닫힘). 연결 시간 초과는 가르지 못해 결과 불명으로 간다(시험 안 함)',
                   '보내지 못했음 횟수는 앱 로그 문구로 센다. 실행 tick(1s)마다 한 번이다'],
    }


WAKE_INTERVAL_S = 60


def w1(run):
    """실행 tick 간격을 60초로 두고 첫 구매한다. 카드 제출의 결과 TX 커밋 뒤 깨우기가 들으면 간격을 기다리지 않고 몇 초 안에 승인된다."""
    run.app_args = [a for a in COMMON_ARGS if not a.startswith('--billing.tick.execute-interval=')] + [
        f'--billing.tick.execute-interval=PT{WAKE_INTERVAL_S}S']
    run.start_app()
    started = time.monotonic()  # 정해진 tick 의 첫 회는 기동 때 돈다. 다음 회는 그 뒤 60초다
    run.seed()
    run.purchase()
    submitted = time.monotonic()
    run.wait_attempt('SUCCEEDED', seconds=WAKE_INTERVAL_S + 30)
    approved = time.monotonic()
    led, db = run.ledger(), run.db_summary()
    wait_ms = int((approved - submitted) * 1000)
    since_start_ms = int((approved - started) * 1000)
    return {
        'inputs': {'config': {'billing.tick.execute-interval': f'PT{WAKE_INTERVAL_S}S'}},
        'expected': {'submitToApprovedMs': '< 10000', 'attempts': 1, 'approvals': 1, 'chargeHttp': 1, 'paidGrants': 1},
        'actual': {'submitToApprovedMs': wait_ms, 'appStartToApprovedMs': since_start_ms, 'fakePg': http_and_effects(led),
                   'db': db},
        'checks': [check('제출 뒤 10초 안에 승인(간격 60초를 기다리지 않음)', wait_ms < 10_000, True),
                   check('attempts', len(db['attempts']), 1), check('approvals', led['effects']['approvals'], 1),
                   check('chargeHttp(깨우기와 tick 이 겹쳐도 시도당 1)', led['httpRequests']['charge'], 1),
                   check('paidGrants', sum(g['sourceKind'] == 'PAID' for g in db['grants']), 1)],
        # 기동 뒤 첫 정해진 tick 다음 회(60초) 전에 승인됐으면 깨우기가 보낸 것이다
        'reachedTarget': since_start_ms < (WAKE_INTERVAL_S - 5) * 1000,
        'limits': ['깨우기와 정해진 tick 은 같은 풀·같은 로그 줄이라 로그로 가르지 않고 시각으로 가른다(기동 → 승인이 다음 정해진 tick 전)',
                   '승인 확정은 DB 폴링(200ms)으로 관측했다'],
    }


N1_FAST = 'PT2S'
N1_NET_CANCEL_AFTER = 'PT4S'


def n1(run):
    """첫 구매 승인이 PG 에 닿지 않은 채 응답을 잃었다(fake 는 승인하지 않는다). 조회 세 번이 못 찾음이고, 셋째 조회 뒤 망취소가 「없음」이라
    거절로 닫고, 새 구매가 승인된다(APP-1600). 조회는 결과 불명 직후(1초 안), 첫 전송 뒤 2·4초이고 망취소는 4초 이상부터 — 둘째 조회(2초대)는
    망취소 전이고 셋째(4초대)가 처음 망취소에 닿는다(APP-1687). 승인 복구 tick 을 1초로 두어 조회가 제 구간을 넘지 않게 한다."""
    run.app_args = [a for a in COMMON_ARGS if not a.startswith((
        '--billing.tick.charge-recover-interval=', '--billing.charge-fast-lookup-interval=', '--billing.net-cancel-after='))] + [
        '--billing.tick.charge-recover-interval=PT1S', f'--billing.charge-fast-lookup-interval={N1_FAST}',
        f'--billing.net-cancel-after={N1_NET_CANCEL_AFTER}']
    run.start_app()
    run.seed()
    run.fault(op='charge', mode='TIMEOUT_BEFORE_EFFECT', match={}, times=1)
    run.purchase()
    seen = run.wait_attempt('FAILED', seconds=60)
    led_closed = run.ledger()
    closed = run.attempt_rows()[-1]
    not_approved_mails = int(run.scalar("SELECT count(*) FROM outbox_events WHERE event_type = 'PAYMENT_NOT_APPROVED_MAIL_REQUESTED'"))
    run.mark('closed', errorCode=closed['errorCode'], findHttp=led_closed['httpRequests']['find'],
             netcancelHttp=led_closed['httpRequests']['netcancel'])
    run.purchase()
    run.wait(lambda: (lambda a: len(a) == 2 and a[-1]['status'] == 'SUCCEEDED')(run.attempt_rows()), 60, '새 구매 승인')
    time.sleep(3)  # 늦은 망취소·재전송이 없는지 tick 몇 번을 더 본다
    led, db = run.ledger(), run.db_summary()
    return {
        'inputs': {'faults': [{'op': 'charge', 'mode': 'TIMEOUT_BEFORE_EFFECT', 'times': 1}],
                   'config': {'billing.charge-fast-lookup-interval': N1_FAST, 'billing.net-cancel-after': N1_NET_CANCEL_AFTER,
                              'billing.tick.charge-recover-interval': 'PT1S'}},
        'expected': {'closedAttempt': ['FAILED', 'NET_CANCEL_NOT_FOUND'], 'findHttpAtClose': 9, 'netcancelHttp': 1,
                     'notApprovedMails': 1, 'chargeHttp': 2, 'approvals': 1, 'cancels': 0, 'subscription': 'ACTIVE'},
        'actual': {'attemptStatusSeen': seen, 'fakePgAtClose': http_and_effects(led_closed), 'fakePg': http_and_effects(led),
                   'notApprovedMails': not_approved_mails, 'db': db},
        'checks': [check('닫힌 시도', [closed['status'], closed['errorCode']], ['FAILED', 'NET_CANCEL_NOT_FOUND']),
                   check('UNKNOWN 을 거쳤다', 'UNKNOWN' in seen, True),
                   # 조회 한 번은 전송 날짜·다음 날·전날 세 요청이다 — 조회 세 번
                   check('닫을 때까지 find HTTP(조회 세 번)', led_closed['httpRequests']['find'], 9),
                   check('netcancel HTTP', led['httpRequests']['netcancel'], 1),
                   check('미승인 메일 의도', not_approved_mails, 1),
                   check('chargeHttp(시도마다 1)', led['httpRequests']['charge'], 2),
                   check('approvals', led['effects']['approvals'], 1), check('cancels', led['effects']['cancels'], 0),
                   check('시도', [a['status'] for a in db['attempts']], ['FAILED', 'SUCCEEDED']),
                   check('구독', db['subscription'][0]['status'], 'ACTIVE')],
        'limits': ['fake 의 「응답 없음」은 효과 전에 연결을 끊어 만든다(읽기 시간 초과 30초가 아니다). 시각은 운영값(5초 간격 조회, 60초 망취소)을 줄인 것이다',
                   '망취소 「없음」 뒤에 PG 에 승인이 나타나는 경우(잔여 위험)는 이 시나리오가 보지 않는다 — 대사가 단건 조회로 확인하면 시도는 FAILED 그대로 자동 환불한다(APPROVED_AFTER_DECLINE, APP-1688)'],
    }


RUNNERS = {'A1': a1, 'A2': a2, 'A3': a3, 'A4': a4, 'A5': a5, 'B1': b1, 'S1': s1, 'S2': s2, 'R1': r1, 'R2': r2,
           'G1': g1, 'G2': g2, 'C1': c1, 'W1': w1, 'N1': n1}


def run_one(name, args, jar, provenance):
    run = Run(name, args)
    run.jar = jar
    run.provenance = provenance
    run.app_cmd = []
    result, error = None, None
    try:
        run.start_infra()
        result = RUNNERS[name](run)
    except Exception as e:  # 실패도 증거로 남긴다
        error = f'{type(e).__name__}: {e}'
        traceback.print_exc()
    try:
        r = result or {'inputs': {}, 'expected': {}, 'actual': {}, 'checks': [], 'limits': []}
        if error and not result:
            try:
                r['actual'] = {'db': run.db_summary(), 'fakePg': http_and_effects(run.ledger())}
            except Exception:
                pass
        manifest = run.write_evidence(r['inputs'], r['expected'], r['actual'], r['checks'], args.first_run,
                                      r['limits'], error, r.get('reachedTarget', True))
        print(json.dumps({'runId': run.run_id, 'verdict': manifest['verdict'], 'elapsedMs': manifest['elapsedMs']},
                         ensure_ascii=False), flush=True)
        return manifest['verdict']
    finally:
        run.close()
        if not args.keep_tmp:
            shutil.rmtree(run.tmp, ignore_errors=True)


def main():
    ap = argparse.ArgumentParser(description='PRO-75 결제 결과 불명 복구 하네스')
    ap.add_argument('scenarios', nargs='+', help=f"{', '.join(SCENARIOS)} 또는 all")
    ap.add_argument('--skip-build', action='store_true', help='./gradlew bootJar 를 건너뛴다(이미 만든 jar)')
    ap.add_argument('--keep-tmp', action='store_true', help='원본 로그·sqlite 를 남긴다(커밋하지 않는 임시 폴더)')
    ap.add_argument('--tmp', default=None, help='임시 폴더 위치(기본 시스템 임시 폴더)')
    ap.add_argument('--first-run', default=None, choices=['yes', 'no'],
                    help='이 시나리오가 처음부터 통과했는지 manifest 에 적는다(사람이 판정)')
    args = ap.parse_args()
    names = SCENARIOS if args.scenarios == ['all'] else args.scenarios
    git = lambda *a: subprocess.run(['git', *a], cwd=REPO, capture_output=True, text=True).stdout.strip()
    # 빌드 전에 고정한다. --skip-build 면 jar 가 이 SHA 에서 만들어졌다는 보장이 없어 skipBuild 로 남긴다
    provenance = {
        'codeSha': git('rev-parse', 'HEAD'),
        'workingTreeDirty': bool(git('status', '--porcelain')),
        'argv': [Path(sys.executable).name, *sys.orig_argv[1:]] if hasattr(sys, 'orig_argv') else sys.argv,
        'skipBuild': args.skip_build,
    }
    if not args.skip_build:
        subprocess.run(['./gradlew', 'bootJar', '-q'], cwd=REPO, check=True)
    # 실행 중 다른 빌드가 jar 를 바꾸지 않게 복사본으로 돈다
    jar_dir = Path(tempfile.mkdtemp(prefix='pro75-jar-', dir=args.tmp))
    jar = jar_dir / JAR.name
    shutil.copy2(JAR, jar)
    provenance['jarSha256'] = hashlib.sha256(jar.read_bytes()).hexdigest()
    try:
        verdicts = {n: run_one(n, args, jar, provenance) for n in names}
    finally:
        shutil.rmtree(jar_dir, ignore_errors=True)
    print(json.dumps(verdicts), flush=True)
    sys.exit(0 if all(v == 'pass' for v in verdicts.values()) else 1)


if __name__ == '__main__':
    main()
