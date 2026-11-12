#!/usr/bin/env python3
"""결제 장애 실험용 독립 fake PG 서버 (표준 라이브러리만 사용).

실제 PG 가 아닙니다. 장부(sqlite)는 앱 DB 와 완전히 별개이며 서버 재시작 뒤에도 유지됩니다.
페이플처럼 굽니다(D04): 멱등키가 없고, 같은 주문번호의 두 번째 승인은 거절 코드로 답하며 원 결과를 주지 않고,
조회·취소는 주문번호 + 결제일자(KST)가 맞아야 찾습니다. 카드 등록은 브라우저가 결제창에서 카드를 고르면 빌링키를 싣고 복귀 주소로
POST 하고(서버 교환 단계 없음), 서버는 그 키를 조회(GET /v1/billing/{billingKey})로 확인만 합니다. 같은 카드는 같은 키입니다.
거래 목록은 날짜(KST) 하나씩, 최신순으로, hasMore·lastKey 로 페이지를 넘깁니다(페이플 거래내역 조회 자리).
"""
import argparse
import base64
import hashlib
import html
import json
import re
import socket
import sqlite3
import sys
import threading
import time
import traceback
import uuid
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone

KST = timezone(timedelta(hours=9))
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qsl, unquote, urlencode, urlsplit, urlunsplit

# 결제창에서 고르는 카드 종류. regfail 은 등록 자체가 실패해 실패 주소로 돌아간다(빌링키가 생기지 않는다)
CARD_KINDS = {'approve': '승인되는 카드', 'decline': '거절되는 카드', 'noresponse': '응답 없는 카드',
              'regfail': '등록 실패 카드'}
OPS = {'verify', 'charge', 'cancel', 'find', 'transactions'}
MODES = {'DROP_RESPONSE_AFTER_EFFECT', 'FAIL_BEFORE_EFFECT_500', 'TIMEOUT_BEFORE_EFFECT',
         'DELAY_AFTER_EFFECT', 'HOLD_AFTER_EFFECT'}
HOLD_TIMEOUT_SECONDS = 60

SCHEMA = """
CREATE TABLE IF NOT EXISTS billing_keys(
  merchant_id TEXT, billing_key TEXT, card TEXT, kind TEXT, issuer TEXT,
  PRIMARY KEY(merchant_id, billing_key));
CREATE TABLE IF NOT EXISTS payments(
  merchant_id TEXT, payment_key TEXT, order_id TEXT, order_name TEXT, billing_key TEXT,
  amount INTEGER, status TEXT, approved_at TEXT,
  PRIMARY KEY(merchant_id, payment_key));
CREATE UNIQUE INDEX IF NOT EXISTS ux_order ON payments(merchant_id, order_id);
CREATE TABLE IF NOT EXISTS transactions(
  transaction_key TEXT PRIMARY KEY, merchant_id TEXT, payment_key TEXT, order_id TEXT,
  status TEXT, amount INTEGER, transaction_at TEXT, cancel_reason TEXT);
CREATE INDEX IF NOT EXISTS ix_tx ON transactions(merchant_id, transaction_at, transaction_key);
CREATE TABLE IF NOT EXISTS http_log(
  id INTEGER PRIMARY KEY AUTOINCREMENT, merchant_id TEXT, op TEXT, order_id TEXT);
"""


def h8(s):
    return hashlib.sha256(s.encode()).hexdigest()[:8] if s else None


def fmt(dt):
    return dt.astimezone(timezone.utc).strftime('%Y-%m-%dT%H:%M:%S.') + '%03dZ' % (dt.microsecond // 1000)


def norm_ts(s):
    """ISO 문자열을 UTC 'Z' 밀리초 형식으로 통일합니다(쿼리의 '+' 가 공백이 된 경우도 복원)."""
    dt = datetime.fromisoformat(str(s).strip().replace(' ', '+').replace('Z', '+00:00'))
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return fmt(dt)


class Dropped(Exception):
    """응답 없이 연결을 닫습니다."""


class Pg:
    def __init__(self, db_path, merchants, allowed, list_page_size=100):
        self.conn = sqlite3.connect(db_path, check_same_thread=False, isolation_level=None)
        self.conn.row_factory = sqlite3.Row
        self.conn.executescript(SCHEMA)
        self.merchants = merchants  # secret -> merchantId
        self.allowed = allowed
        self.list_page_size = list_page_size
        self.lock = threading.RLock()  # DB 직렬화(효과를 한 트랜잭션으로)
        self.mem = threading.Lock()  # 장애·barrier·시계 등 메모리 상태
        self.faults, self.barriers = [], {}
        self.offset, self.fault_seq = 0.0, 0

    # ---- DB 보조 ----
    @contextmanager
    def tx(self):
        with self.lock:
            self.conn.execute('BEGIN IMMEDIATE')
            try:
                yield self.conn
            except BaseException:
                self.conn.execute('ROLLBACK')
                raise
            self.conn.execute('COMMIT')

    def q(self, sql, args=()):
        with self.lock:
            return self.conn.execute(sql, args).fetchall()

    def now(self):
        with self.mem:
            return fmt(datetime.now(timezone.utc) + timedelta(seconds=self.offset))

    def auth(self, header):
        try:
            scheme, tok = (header or '').split(' ', 1)
            secret = base64.b64decode(tok).decode().split(':', 1)[0]
            return self.merchants.get(secret) if scheme.lower() == 'basic' else None
        except Exception:
            return None

    def log_request(self, m, op, order_id):
        with self.lock:
            return self.conn.execute('INSERT INTO http_log(merchant_id, op, order_id) VALUES(?,?,?)',
                                     (m, op, order_id)).lastrowid

    # ---- 장애 ----
    def take_fault(self, op, ctx):
        with self.mem:
            for f in self.faults:
                if f['op'] == op and all(str(ctx.get(k)) == str(v) for k, v in f['match'].items()):
                    f['times'] -= 1
                    taken = dict(f)
                    if f['times'] <= 0:
                        self.faults.remove(f)
                    return taken
        return None

    def barrier(self, name):
        with self.mem:
            return self.barriers.setdefault(name, {'event': threading.Event(), 'waiting': 0})

    def hold(self, name):
        b = self.barrier(name)
        with self.mem:
            b['waiting'] += 1
        try:
            b['event'].wait(HOLD_TIMEOUT_SECONDS)
        finally:
            with self.mem:
                b['waiting'] -= 1

    # ---- 실행(멱등키 없음) ----
    def execute(self, m, fn, ctx, body):
        """(status, body, drop) 반환. 효과는 한 트랜잭션."""
        with self.tx() as c:
            return fn(c, m, ctx, body, self.now(), self)

    def register_card(self, m, card, kind):
        """결제창에서 카드를 등록한다. 같은 상점·같은 카드는 같은 빌링키다(페이플). 지웠던 키도 같은 카드로 다시 등록하면 살아난다.
        카드 종류는 이번 등록의 것으로 바뀐다(한도를 올린 카드처럼 같은 키가 다음엔 승인될 수 있다)."""
        bk = 'bk_' + hashlib.sha256(('%s:%s' % (m, card)).encode()).hexdigest()[:24]
        with self.tx() as c:
            c.execute('INSERT OR REPLACE INTO billing_keys VALUES(?,?,?,?,?)', (m, bk, card, kind, '11'))
        return bk

    def reset(self):
        with self.tx() as c:
            for t in ('billing_keys', 'payments', 'transactions', 'http_log'):
                c.execute('DELETE FROM ' + t)
        with self.mem:
            self.faults.clear()
            self.offset = 0.0
            for b in self.barriers.values():
                b['event'].set()
            self.barriers.clear()


# ---- PG 연산 (트랜잭션 안에서 실행, (status, body, drop) 반환) ----
def err(status, code, msg):
    return status, {'code': code, 'message': msg}, False


def payment_view(c, m, p):
    cancels = [{'transactionKey': t['transaction_key'], 'canceledAt': t['transaction_at'],
                'cancelAmount': t['amount'], 'cancelReason': t['cancel_reason']}
               for t in c.execute("SELECT * FROM transactions WHERE merchant_id=? AND payment_key=? AND status='CANCELED' "
                                  'ORDER BY transaction_at, transaction_key', (m, p['payment_key']))]
    return {'paymentKey': p['payment_key'], 'orderId': p['order_id'], 'orderName': p['order_name'],
            'status': p['status'], 'totalAmount': p['amount'], 'approvedAt': p['approved_at'],
            'currency': 'KRW', 'cancels': cancels}


def add_tx(c, m, p, status, amount, at, reason=None):
    c.execute('INSERT INTO transactions VALUES(?,?,?,?,?,?,?,?)',
              ('txn_' + uuid.uuid4().hex, m, p['payment_key'], p['order_id'], status, amount, at, reason))


def op_verify(c, m, ctx, body, now, pg):
    """등록 확인(페이플 PUSERINFO 자리, 읽기). 아는 키면 그 키와 카드 표시값, 모르면 404."""
    b = c.execute('SELECT * FROM billing_keys WHERE merchant_id=? AND billing_key=?', (m, ctx['billingKey'])).fetchone()
    if not b:
        return err(404, 'NOT_FOUND_BILLING_KEY', '없는 빌링키입니다.')
    return 200, {'billingKey': b['billing_key'], 'card': {'number': '1234****' + b['card'][-4:].rjust(4, '0'),
                                                          'issuerCode': b['issuer']}}, False


def op_charge(c, m, ctx, body, now, pg):
    b = c.execute('SELECT * FROM billing_keys WHERE merchant_id=? AND billing_key=?', (m, ctx['billingKey'])).fetchone()
    if not b:
        return err(404, 'NOT_FOUND_BILLING_KEY', '없는 빌링키입니다.')
    amount, order_id, order_name = body.get('amount'), body.get('orderId'), body.get('orderName')
    if (not isinstance(amount, int) or isinstance(amount, bool) or amount <= 0
            or not isinstance(order_id, str) or not order_id or not isinstance(order_name, str)):
        return err(400, 'INVALID_REQUEST', 'amount(양의 정수), orderId, orderName 이 필요합니다.')
    # 페이플 빌링키는 카드 단위라 고객 번호가 결제의 조건이 아니다(R13 4번 3) — customerKey 를 대조하지 않는다
    if c.execute('SELECT 1 FROM payments WHERE merchant_id=? AND order_id=?', (m, order_id)).fetchone():
        return err(409, 'DUPLICATED_ORDER_ID', '이미 사용된 orderId 입니다.')
    if b['kind'] == 'decline':
        return err(403, 'REJECT_CARD_PAYMENT', '카드 승인이 거절되었습니다.')
    p = {'payment_key': 'pay_' + uuid.uuid4().hex, 'order_id': order_id, 'order_name': order_name,
         'amount': amount, 'status': 'DONE', 'approved_at': now}
    c.execute('INSERT INTO payments VALUES(?,?,?,?,?,?,?,?)',
              (m, p['payment_key'], order_id, order_name, ctx['billingKey'], amount, 'DONE', now))
    add_tx(c, m, p, 'DONE', amount, now)
    return 200, {'paymentKey': p['payment_key'], 'orderId': order_id, 'status': 'DONE', 'totalAmount': amount,
                 'approvedAt': now, 'currency': 'KRW'}, b['kind'] == 'noresponse'


def op_delete_key(c, m, ctx, body, now, pg):
    """빌링키 삭제(페이플 PUSERDEL 자리, APP-1559). 성공은 빈 본문 200, 이미 없으면 404. 거래 기록(payments·transactions)은 지우지 않는다."""
    n = c.execute('DELETE FROM billing_keys WHERE merchant_id=? AND billing_key=?', (m, ctx['billingKey'])).rowcount
    if not n:
        return err(404, 'NOT_FOUND_BILLING_KEY', '없는 빌링키입니다.')
    return 200, {}, False


def pay_date(ts):
    """결제일자 = 승인 시각의 한국 날짜(YYYYMMDD)."""
    return datetime.fromisoformat(ts.replace('Z', '+00:00')).astimezone(KST).strftime('%Y%m%d')


def payment_on(c, m, order_id, date):
    """주문번호 + 결제일자로 찾습니다. 날짜가 다르면 없는 것과 같습니다(페이플 PCHK0002)."""
    p = c.execute('SELECT * FROM payments WHERE merchant_id=? AND order_id=?', (m, order_id)).fetchone()
    return p if p and pay_date(p['approved_at']) == date else None


def valid_date(v):
    return isinstance(v, str) and re.fullmatch(r'\d{8}', v) is not None


def op_find(c, m, ctx, body, now, pg):
    date = ctx['query'].get('payDate')
    if not valid_date(date):
        return err(400, 'INVALID_REQUEST', 'payDate(YYYYMMDD) 가 필요합니다.')
    p = payment_on(c, m, ctx['orderId'], date)
    if not p:
        return err(404, 'NOT_FOUND_PAYMENT', '결제를 찾을 수 없습니다.')
    return 200, payment_view(c, m, p), False


def do_cancel(c, m, payment_key, reason, now):
    p = c.execute('SELECT * FROM payments WHERE merchant_id=? AND payment_key=?', (m, payment_key)).fetchone()
    if not p:
        return err(404, 'NOT_FOUND_PAYMENT', '결제를 찾을 수 없습니다.')
    if p['status'] == 'CANCELED':
        return err(409, 'ALREADY_CANCELED_PAYMENT', '이미 취소된 결제입니다.')
    c.execute("UPDATE payments SET status='CANCELED' WHERE merchant_id=? AND payment_key=?", (m, payment_key))
    add_tx(c, m, p, 'CANCELED', p['amount'], now, reason)
    p = c.execute('SELECT * FROM payments WHERE merchant_id=? AND payment_key=?', (m, payment_key)).fetchone()
    return 200, payment_view(c, m, p), False


def op_cancel(c, m, ctx, body, now, pg):
    """주문번호 + 결제일자 + 금액으로 전액 취소합니다. 멱등키는 없습니다.
    이미 취소된 주문과 없는 주문은 같은 코드(409 CANCEL_UNAVAILABLE)입니다 — 페이플 PAYC0007 처럼 응답만으로는 둘을 가르지 못합니다."""
    date, amount = body.get('payDate'), body.get('cancelAmount')
    if not valid_date(date) or not isinstance(amount, int) or isinstance(amount, bool) or amount <= 0:
        return err(400, 'INVALID_REQUEST', 'payDate(YYYYMMDD), cancelAmount(양의 정수) 가 필요합니다.')
    p = payment_on(c, m, ctx['orderId'], date)
    if not p or p['status'] == 'CANCELED':
        return err(409, 'CANCEL_UNAVAILABLE', '이미 취소됐거나 찾을 수 없는 결제입니다.')
    if amount != p['amount']:
        return err(400, 'INVALID_REQUEST', '전액 취소만 됩니다.')
    return do_cancel(c, m, p['payment_key'], body.get('cancelReason') or 'cancel', now)


def op_transactions(c, m, ctx, body, now, pg):
    """한 날짜(KST, YYYYMMDD)의 거래(승인·취소 각각 한 건)를 최신순으로 한 페이지. 다음 페이지는 lastKey 뒤부터이고 hasMore 가 끝을 알린다.
    페이플 거래내역 조회(날짜 단위·PCD_LASTKEY·PCD_HAS_MORE)의 모양이다. 경로·필드 이름은 이 fake 의 것이다."""
    q = ctx['query']
    date = q.get('date')
    if not valid_date(date):
        return err(400, 'INVALID_REQUEST', 'date(YYYYMMDD) 가 필요합니다.')
    rows = [r for r in c.execute('SELECT * FROM transactions WHERE merchant_id=? ORDER BY transaction_at DESC, '
                                 'transaction_key DESC', (m,)).fetchall() if pay_date(r['transaction_at']) == date]
    if q.get('lastKey'):
        keys = [r['transaction_key'] for r in rows]
        if q['lastKey'] not in keys:
            return err(400, 'INVALID_LAST_KEY', '없는 lastKey 입니다.')
        rows = rows[keys.index(q['lastKey']) + 1:]
    page = rows[:pg.list_page_size]
    return 200, {'transactions': [{'transactionKey': r['transaction_key'], 'paymentKey': r['payment_key'],
                                   'orderId': r['order_id'], 'status': r['status'], 'amount': r['amount'],
                                   'currency': 'KRW', 'transactionAt': r['transaction_at']} for r in page],
                 'hasMore': len(rows) > len(page), 'lastKey': page[-1]['transaction_key'] if page else None}, False


ROUTES = [
    ('GET', re.compile(r'^/v1/billing/([^/]+)$'), 'verify', op_verify),
    ('POST', re.compile(r'^/v1/billing/([^/]+)$'), 'charge', op_charge),
    ('DELETE', re.compile(r'^/v1/billing/([^/]+)$'), 'delete_key', op_delete_key),
    ('GET', re.compile(r'^/v1/payments/orders/([^/]+)$'), 'find', op_find),
    ('POST', re.compile(r'^/v1/payments/orders/([^/]+)/cancel$'), 'cancel', op_cancel),
    ('GET', re.compile(r'^/v1/transactions$'), 'transactions', op_transactions),
]


class Handler(BaseHTTPRequestHandler):
    pg = None  # 서버 기동 때 주입
    server_version = 'FakePG/1.0'

    def log_message(self, *a):
        pass

    def do_GET(self):
        self.dispatch('GET')

    def do_POST(self):
        self.dispatch('POST')

    def do_DELETE(self):
        self.dispatch('DELETE')

    # ---- 응답 ----
    def send(self, status, obj):
        data = json.dumps(obj, ensure_ascii=False).encode()
        self.rec['result'] = status
        self.send_response(status)
        self.send_header('Content-Type', 'application/json; charset=utf-8')
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def redirect(self, url):
        self.rec['result'] = 302
        self.send_response(302)
        self.send_header('Location', url)
        self.send_header('Content-Length', '0')
        self.end_headers()

    def read_body(self):
        n = int(self.headers.get('Content-Length') or 0)
        raw = self.rfile.read(n) if n else b''
        if not raw:
            return {}
        try:
            body = json.loads(raw)
        except ValueError:
            return None
        return body if isinstance(body, dict) else None

    def dispatch(self, method):
        self.rec = {'ts': fmt(datetime.now(timezone.utc)), 'method': method}
        try:
            u = urlsplit(self.path)
            query = dict(parse_qsl(u.query))
            if u.path.startswith('/_admin/'):
                self.admin(method, u.path, query)
            elif u.path.startswith('/authorize'):
                self.authorize(u.path, query)
            else:
                self.api(method, u.path, query)
        except Dropped:
            self.rec['result'] = 'dropped'
            try:
                self.connection.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
        except (BrokenPipeError, ConnectionResetError):
            self.rec['result'] = 'client_gone'
        except Exception:
            traceback.print_exc(file=sys.stderr)
            try:
                self.send(500, {'code': 'FAKE_PG_INTERNAL', 'message': '내부 오류'})
            except OSError:
                pass
        finally:
            self.close_connection = True
            print(json.dumps({k: v for k, v in self.rec.items() if v is not None}, ensure_ascii=False), flush=True)

    # ---- PG API ----
    def api(self, method, path, query):
        pg = self.pg
        route = next(((op, fn, rx.match(path)) for mt, rx, op, fn in ROUTES if mt == method and rx.match(path)), None)
        if not route:
            return self.send(404, {'code': 'NOT_FOUND', 'message': '없는 경로입니다.'})
        op, fn, mt = route
        m = pg.auth(self.headers.get('Authorization'))
        self.rec['op'] = op
        if not m:
            return self.send(401, {'code': 'UNAUTHORIZED_KEY', 'message': '인증되지 않은 시크릿 키입니다.'})
        self.rec['merchantId'] = m
        body = self.read_body() if method == 'POST' else {}
        if body is None:
            return self.send(400, {'code': 'INVALID_REQUEST', 'message': '본문이 JSON 객체가 아닙니다.'})
        # 멱등키를 받지 않는다(헤더가 와도 무시한다)
        ctx = {'query': query}
        g = unquote(mt.group(1)) if mt.groups() else None
        if op == 'charge':
            ctx.update(billingKey=g, orderId=body.get('orderId'))
        elif op in ('delete_key', 'verify'):
            ctx['billingKey'] = g
        elif path.startswith('/v1/payments/orders/'):
            ctx['orderId'] = g
        elif op == 'transactions':
            # 장애를 날짜·「이어 읽는 페이지인가」로 고를 수 있다(목록을 읽는 도중 실패)
            ctx.update(date=query.get('date'), continued='true' if query.get('lastKey') else 'false')
            self.rec['date'] = query.get('date')
        self.rec.update(orderId=ctx.get('orderId'), paymentKey=ctx.get('paymentKey'),
                        billingKey=h8(ctx.get('billingKey')))
        pg.log_request(m, op, ctx.get('orderId') if isinstance(ctx.get('orderId'), str) else None)
        fault = pg.take_fault(op, ctx)
        mode = fault['mode'] if fault else None
        self.rec['fault'] = mode
        delay = (fault or {}).get('delayMs', 0) / 1000
        if mode == 'FAIL_BEFORE_EFFECT_500':
            return self.send(500, {'code': 'FAKE_PG_FAULT', 'message': '주입된 장애(효과 없음)'})
        if mode == 'TIMEOUT_BEFORE_EFFECT':
            time.sleep(delay)
            raise Dropped
        status, resp, drop = pg.execute(m, fn, ctx, body)
        if mode == 'DROP_RESPONSE_AFTER_EFFECT' or drop:
            raise Dropped
        if mode == 'DELAY_AFTER_EFFECT':
            time.sleep(delay)
        elif mode == 'HOLD_AFTER_EFFECT':
            pg.hold(fault['barrier'])
        self.send(status, resp)

    # ---- 카드 인증 페이지 ----
    def redirect_ok(self, url):
        return any(url.startswith(p) and (len(url) == len(p) or url[len(p)] in ':/?#') for p in self.pg.allowed)

    @staticmethod
    def append_query(url, params):
        u = urlsplit(url)
        return urlunsplit((u.scheme, u.netloc, u.path, u.query + ('&' if u.query else '') + urlencode(params), u.fragment))

    def post_form(self, url, fields, title):
        """복귀 주소로 POST 하는 폼을 돌려준다(페이플은 결과를 PCD_RST_URL 로 POST 한다). 브라우저는 스크립트로 바로 보낸다."""
        self.rec['result'] = 200
        inputs = ''.join('<input type="hidden" name="%s" value="%s">' % (html.escape(k), html.escape(v))
                         for k, v in fields.items())
        page = ('<!doctype html><meta charset="utf-8"><title>%s</title>'
                '<form id="r" method="post" action="%s">%s<button>계속</button></form>'
                '<script>document.getElementById("r").submit()</script>' % (title, html.escape(url), inputs)).encode()
        self.send_response(200)
        self.send_header('Content-Type', 'text/html; charset=utf-8')
        self.send_header('Content-Length', str(len(page)))
        self.end_headers()
        self.wfile.write(page)

    def authorize(self, path, q):
        self.rec['op'] = 'authorize'
        ok, fail = q.get('successUrl', ''), q.get('failUrl', '')
        if not self.redirect_ok(ok) or not self.redirect_ok(fail) or not q.get('customerKey'):
            return self.send(400, {'code': 'INVALID_REDIRECT_URL', 'message': '허용되지 않은 URL 이거나 customerKey 가 없습니다.'})
        if path == '/authorize/choose':
            kind = q.get('kind')
            if kind == 'cancel':
                return self.post_form(fail, {'code': 'PAY_PROCESS_CANCELED', 'message': '사용자가 취소했습니다.'}, '취소')
            if kind == 'regfail':
                return self.post_form(fail, {'code': 'INVALID_CARD_COMPANY', 'message': '카드 등록이 거절되었습니다.'}, '실패')
            if kind not in CARD_KINDS:
                return self.send(400, {'code': 'INVALID_REQUEST', 'message': '알 수 없는 kind 입니다.'})
            # 결제창은 인증 헤더 없이 열린다. 상점은 merchant 로 고르고, 상점이 하나면 그 상점이다
            m = q.get('merchant') or (next(iter(self.pg.merchants.values())) if len(self.pg.merchants) == 1 else None)
            if m not in self.pg.merchants.values():
                return self.send(400, {'code': 'INVALID_REQUEST', 'message': 'merchant 를 확인하세요.'})
            # 같은 카드(card)는 같은 빌링키다. 주지 않으면 처음 보는 카드다
            bk = self.pg.register_card(m, q.get('card') or 'card-' + uuid.uuid4().hex, kind)
            self.rec['billingKey'] = h8(bk)
            return self.post_form(ok, {'billingKey': bk, 'customerKey': q['customerKey']}, '등록 완료')
        if path != '/authorize':
            return self.send(404, {'code': 'NOT_FOUND', 'message': '없는 경로입니다.'})
        base = {k: q[k] for k in ('customerKey', 'successUrl', 'failUrl')}
        labels = list(CARD_KINDS.items()) + [('cancel', '취소')]
        links = ''.join('<p><a href="/authorize/choose?%s">%s</a></p>' % (html.escape(urlencode(dict(base, kind=k))), t)
                        for k, t in labels)
        page = ('<!doctype html><meta charset="utf-8"><title>fake PG 카드 등록</title>'
                '<h1>fake PG 카드 등록 (실험용)</h1>' + links).encode()
        self.rec['result'] = 200
        self.send_response(200)
        self.send_header('Content-Type', 'text/html; charset=utf-8')
        self.send_header('Content-Length', str(len(page)))
        self.end_headers()
        self.wfile.write(page)

    # ---- 장애 주입·관측 ----
    def admin(self, method, path, q):
        pg = self.pg
        self.rec['op'] = 'admin'
        self.rec['path'] = path
        body = self.read_body() if method == 'POST' else {}
        if body is None:
            return self.send(400, {'code': 'INVALID_REQUEST', 'message': '본문이 JSON 객체가 아닙니다.'})
        s = self.send
        if (method, path) == ('GET', '/_admin/health'):
            return s(200, {'status': 'ok'})
        if (method, path) == ('POST', '/_admin/reset'):
            pg.reset()
            return s(200, {'status': 'reset'})
        if path == '/_admin/faults':
            if method == 'GET':
                with pg.mem:
                    return s(200, list(pg.faults))
            if method == 'DELETE':
                with pg.mem:
                    pg.faults.clear()
                return s(200, {'status': 'cleared'})
            return self.add_fault(body)
        mt = re.match(r'^/_admin/barriers/([^/]+)/release$', path)
        if method == 'POST' and mt:
            pg.barrier(unquote(mt.group(1)))['event'].set()
            return s(200, {'status': 'released'})
        if (method, path) == ('GET', '/_admin/barriers'):
            with pg.mem:
                return s(200, {n: {'waiting': b['waiting'], 'released': b['event'].is_set()} for n, b in pg.barriers.items()})
        if (method, path) == ('GET', '/_admin/ledger'):
            return s(200, self.ledger(q.get('merchantId')))
        mt = re.match(r'^/_admin/ledger/orders/([^/]+)$', path)
        if method == 'GET' and mt:
            return s(200, self.ledger(q.get('merchantId'), unquote(mt.group(1))))
        if (method, path) == ('POST', '/_admin/external-cancel'):
            with pg.tx() as c:
                status, resp, _ = do_cancel(c, body.get('merchantId'), body.get('paymentKey'),
                                            body.get('reason') or 'external', pg.now())
            return s(status, resp)
        if (method, path) == ('POST', '/_admin/clock'):
            try:
                pg.offset = float(body['offsetSeconds'])
            except (KeyError, TypeError, ValueError):
                return s(400, {'code': 'INVALID_REQUEST', 'message': 'offsetSeconds 가 필요합니다.'})
            return s(200, {'offsetSeconds': pg.offset})
        if (method, path) == ('POST', '/_admin/backdate'):
            # 한 주문의 목록 거래(승인·취소)를 다른 시각으로 옮긴다. 결제의 결제일자(조회·취소의 열쇠)는 그대로다
            try:
                at = norm_ts(body['transactionAt'])
            except (KeyError, ValueError):
                return s(400, {'code': 'INVALID_REQUEST', 'message': 'transactionAt(ISO) 이 필요합니다.'})
            with pg.tx() as c:
                n = c.execute('UPDATE transactions SET transaction_at=? WHERE merchant_id=? AND order_id=?',
                              (at, body.get('merchantId'), body.get('orderId'))).rowcount
            return s(200, {'transactionAt': at}) if n else s(404, {'code': 'NOT_FOUND', 'message': '없는 거래입니다.'})
        return s(404, {'code': 'NOT_FOUND', 'message': '없는 경로입니다.'})

    def add_fault(self, b):
        pg = self.pg
        match = b.get('match') or {}
        try:
            times, delay = int(b.get('times', 1)), int(b.get('delayMs', 0))
            ok = (b.get('op') in OPS and b.get('mode') in MODES and isinstance(match, dict) and times >= 1 and delay >= 0
                  and set(match) <= {'orderId', 'paymentKey', 'billingKey', 'date', 'continued'}
                  and (b['mode'] != 'HOLD_AFTER_EFFECT' or b.get('barrier')))
        except (TypeError, ValueError):
            ok = False
        if not ok:
            return self.send(400, {'code': 'INVALID_REQUEST', 'message': 'op/mode/match/times/delayMs/barrier 를 확인하세요.'})
        with pg.mem:
            pg.fault_seq += 1
            f = {'id': pg.fault_seq, 'op': b['op'], 'match': match, 'mode': b['mode'], 'times': times,
                 'delayMs': delay, 'barrier': b.get('barrier')}
            pg.faults.append(f)
        if f['barrier']:
            pg.barrier(f['barrier'])
        self.send(200, f)

    def ledger(self, mid, order_id=None):
        pg = self.pg
        mw, ma = ('merchant_id=?', [mid]) if mid else ('1=1', [])
        ow, oa = ('AND order_id=?', [order_id]) if order_id else ('', [])
        http = {op: 0 for op in ('verify', 'charge', 'cancel', 'find', 'transactions')}
        for r in pg.q('SELECT op, COUNT(*) FROM http_log WHERE %s %s GROUP BY op' % (mw, ow), ma + oa):
            http[r[0]] = r[1]
        count = lambda t, st: pg.q('SELECT COUNT(*) FROM transactions WHERE %s %s AND status=?' % (mw, ow), ma + oa + [st])[0][0]
        effects = {'approvals': count('t', 'DONE'), 'cancels': count('t', 'CANCELED')}
        if order_id:
            p = pg.q('SELECT status FROM payments WHERE %s AND order_id=?' % mw, ma + [order_id])
            return {'orderId': order_id, 'httpRequests': http, 'effects': effects, 'status': p[0][0] if p else None}
        effects = {'billingKeys': pg.q('SELECT COUNT(*) FROM billing_keys WHERE ' + mw, ma)[0][0], **effects}
        payments = [{'orderId': r['order_id'], 'paymentKey': r['payment_key'], 'status': r['status'],
                     'amount': r['amount'], 'approvedAt': r['approved_at']}
                    for r in pg.q('SELECT * FROM payments WHERE %s ORDER BY approved_at, payment_key' % mw, ma)]
        return {'httpRequests': http, 'effects': effects, 'payments': payments}


class Server(ThreadingHTTPServer):
    daemon_threads = True
    request_queue_size = 128


def main():
    ap = argparse.ArgumentParser(description='결제 장애 실험용 fake PG')
    ap.add_argument('--host', default='127.0.0.1')
    ap.add_argument('--port', type=int, default=18080)
    ap.add_argument('--db', default='./fake-pg.sqlite3')
    ap.add_argument('--merchant', action='append', help='SECRET=MERCHANT_ID (반복 가능)')
    ap.add_argument('--allowed-redirect-prefix', action='append', dest='allowed')
    ap.add_argument('--list-page-size', type=int, default=100, help='거래 목록 한 페이지의 건수')
    a = ap.parse_args()
    merchants = dict(x.split('=', 1) for x in (a.merchant or ['test_sk_fake_a=FAKE_MID_A']))
    Handler.pg = Pg(a.db, merchants, a.allowed or ['http://localhost'], max(1, a.list_page_size))
    srv = Server((a.host, a.port), Handler)
    print(json.dumps({'event': 'listening', 'host': a.host, 'port': a.port, 'merchants': sorted(merchants.values())}), flush=True)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == '__main__':
    main()
