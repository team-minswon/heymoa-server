"""fake_pg.py 검증: 서버를 임시 포트·임시 DB 의 별도 프로세스로 띄워 실제 HTTP 로 확인합니다."""
import base64
import html
import http.client
import json
import os
import re
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request
import uuid
from datetime import datetime, timedelta, timezone
from urllib.parse import urlencode

HERE = os.path.dirname(os.path.abspath(__file__))
SK_A, SK_B = 'sk_a', 'sk_b'
MID_A, MID_B = 'MID_A', 'MID_B'
KST = timezone(timedelta(hours=9))


def free_port():
    with socket.socket() as s:
        s.bind(('127.0.0.1', 0))
        return s.getsockname()[1]


class Server:
    def __init__(self, db):
        self.db, self.port, self.proc = db, free_port(), None

    def start(self):
        self.proc = subprocess.Popen(
            [sys.executable, os.path.join(HERE, 'fake_pg.py'), '--port', str(self.port), '--db', self.db,
             '--merchant', SK_A + '=' + MID_A, '--merchant', SK_B + '=' + MID_B, '--list-page-size', '2'],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        for _ in range(100):
            try:
                if self.call('GET', '/_admin/health')[0] == 200:
                    return
            except OSError:
                time.sleep(0.05)
        raise RuntimeError('서버가 뜨지 않았습니다')

    def stop(self):
        self.proc.kill()
        self.proc.wait()

    def call(self, method, path, body=None, sk=None, idem=None, timeout=10):
        headers = {'Content-Type': 'application/json'}
        if sk:
            headers['Authorization'] = 'Basic ' + base64.b64encode((sk + ':').encode()).decode()
        if idem:  # fake 는 멱등키를 받지 않는다 — 보내도 무시되는지 보려고 남긴다
            headers['Idempotency-Key'] = idem
        data = json.dumps(body).encode() if body is not None else None
        req = urllib.request.Request('http://127.0.0.1:%d%s' % (self.port, path), data=data, method=method, headers=headers)
        try:
            with urllib.request.urlopen(req, timeout=timeout) as r:
                return r.status, json.loads(r.read())
        except urllib.error.HTTPError as e:
            with e:
                return e.code, json.loads(e.read())


def uid():
    return uuid.uuid4().hex[:10]


class Base(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.srv = Server(os.path.join(cls.tmp.name, 't.sqlite3'))
        cls.srv.start()

    @classmethod
    def tearDownClass(cls):
        cls.srv.stop()
        cls.tmp.cleanup()

    def setUp(self):
        self.srv.call('POST', '/_admin/reset', {})

    def choose(self, kind='approve', card=None, merchant=MID_A, customer='cust1'):
        """결제창에서 카드를 고른다. (상태, 폼 action, 폼 값) — 복귀는 POST 폼이다."""
        q = {'customerKey': customer, 'successUrl': 'http://localhost:3000/ok?setupId=s1&state=x',
             'failUrl': 'http://localhost:3000/fail', 'kind': kind, 'merchant': merchant}
        if card:
            q['card'] = card
        c = http.client.HTTPConnection('127.0.0.1', self.srv.port, timeout=5)
        c.request('GET', '/authorize/choose?' + urlencode(q))
        r = c.getresponse()
        page = r.read().decode()
        action = re.search(r'action="([^"]*)"', page)
        fields = dict(re.findall(r'name="([^"]*)" value="([^"]*)"', page))
        return r.status, html.unescape(action.group(1)) if action else None, fields

    def card(self, kind='approve', sk=SK_A, card=None):
        st, _, fields = self.choose(kind, card, MID_A if sk == SK_A else MID_B)
        self.assertEqual(st, 200)
        return fields['billingKey']

    def charge(self, bk, order, idem=None, amount=1000, customer='cust1', sk=SK_A, timeout=10):
        return self.srv.call('POST', '/v1/billing/' + bk, {'customerKey': customer, 'amount': amount, 'orderId': order,
                                                          'orderName': 'n'}, sk=sk, idem=idem, timeout=timeout)

    def ledger(self, mid=MID_A):
        return self.srv.call('GET', '/_admin/ledger?merchantId=' + mid)[1]

    def fault(self, **kw):
        self.assertEqual(self.srv.call('POST', '/_admin/faults', kw)[0], 200)

    def find(self, order, date, sk=SK_A):
        return self.srv.call('GET', '/v1/payments/orders/%s?payDate=%s' % (order, date), sk=sk)

    def cancel(self, order, date, amount=1000, sk=SK_A):
        return self.srv.call('POST', '/v1/payments/orders/%s/cancel' % order,
                             {'payDate': date, 'cancelAmount': amount, 'cancelReason': 'x'}, sk=sk)


def kst_date(iso, days=0):
    return (datetime.fromisoformat(iso.replace('Z', '+00:00')).astimezone(KST) + timedelta(days=days)).strftime('%Y%m%d')


class PgTest(Base):
    def test_01_normal_flow(self):
        bk, order = self.card(), 'o-' + uid()
        st, pay = self.charge(bk, order)
        self.assertEqual((st, pay['status'], pay['totalAmount']), (200, 'DONE', 1000))
        day = kst_date(pay['approvedAt'])
        st, by_order = self.find(order, day)
        self.assertEqual((st, by_order['status'], by_order['paymentKey']), (200, 'DONE', pay['paymentKey']))
        st, c = self.cancel(order, day)
        self.assertEqual((st, c['status'], len(c['cancels'])), (200, 'CANCELED', 1))
        # 이미 취소된 주문과 없는 주문은 같은 코드다(페이플 PAYC0007)
        self.assertEqual(self.cancel(order, day), self.cancel('nope', day))
        self.assertEqual(self.cancel(order, day)[1]['code'], 'CANCEL_UNAVAILABLE')
        self.assertEqual(self.find('nope', day)[1]['code'], 'NOT_FOUND_PAYMENT')
        st, d = self.charge(bk, order)
        self.assertEqual((st, d['code']), (409, 'DUPLICATED_ORDER_ID'))
        # 빌링키는 카드 단위라 고객 번호가 달라도 결제된다(페이플)
        self.assertEqual(self.charge(bk, 'o-' + uid(), customer='other')[0], 200)
        e = self.ledger()['effects']
        self.assertEqual((e['approvals'], e['cancels'], e['billingKeys']), (2, 1, 1))

    def test_13_delete_billing_key_keeps_payments(self):
        bk, order = self.card(), 'o-' + uid()
        st, pay = self.charge(bk, order)
        self.assertEqual(st, 200)
        st, body = self.srv.call('DELETE', '/v1/billing/' + bk, sk=SK_A)
        self.assertEqual((st, body), (200, {}))
        st, again = self.srv.call('DELETE', '/v1/billing/' + bk, sk=SK_A)
        self.assertEqual((st, again['code']), (404, 'NOT_FOUND_BILLING_KEY'))
        self.assertEqual(self.charge(bk, 'o-' + uid())[1]['code'], 'NOT_FOUND_BILLING_KEY')
        self.assertEqual(self.find(order, kst_date(pay['approvedAt']))[0], 200)

    def test_02_same_order_rejected_without_original_result(self):
        bk, order, k = self.card(), 'o-' + uid(), 'k-' + uid()
        a, b = self.charge(bk, order, k), self.charge(bk, order, k)
        # 멱등키가 없다. 같은 주문번호의 두 번째 승인은 거절 코드이고 원 결과(결제 키)를 돌려주지 않는다
        self.assertEqual((a[0], b[0], b[1]['code']), (200, 409, 'DUPLICATED_ORDER_ID'))
        self.assertNotIn('paymentKey', b[1])
        led = self.ledger()
        self.assertEqual((led['effects']['approvals'], led['httpRequests']['charge']), (1, 2))

    def test_03_drop_response_then_lookup(self):
        bk, order = self.card(), 'o-' + uid()
        self.fault(op='charge', match={'orderId': order}, mode='DROP_RESPONSE_AFTER_EFFECT')
        with self.assertRaises(OSError):
            self.charge(bk, order)
        # 응답을 잃은 승인은 다시 보내서는 확정하지 못하고 조회로만 찾는다
        self.assertEqual(self.charge(bk, order)[1]['code'], 'DUPLICATED_ORDER_ID')
        approved_at = self.ledger()['payments'][0]['approvedAt']
        st, found = self.find(order, kst_date(approved_at))
        self.assertEqual((st, found['status']), (200, 'DONE'))
        self.assertEqual(self.ledger()['effects']['approvals'], 1)

    def test_04_lookup_needs_matching_kst_date(self):
        bk, order = self.card(), 'o-' + uid()
        # 승인 시각을 자정 넘어로 잡는다(전송은 오늘, PG 의 결제일자는 내일)
        now = datetime.now(timezone.utc)
        tomorrow = (now.astimezone(KST) + timedelta(days=1)).replace(hour=0, minute=0, second=1, microsecond=0)
        self.assertEqual(self.srv.call('POST', '/_admin/clock', {'offsetSeconds': (tomorrow - now).total_seconds()})[0], 200)
        st, pay = self.charge(bk, order)
        self.assertEqual(st, 200)
        sent_on = now.astimezone(KST).strftime('%Y%m%d')
        self.assertEqual(kst_date(pay['approvedAt']), kst_date(now.isoformat(), days=1))
        self.assertEqual(self.find(order, sent_on)[0], 404)
        self.assertEqual(self.find(order, kst_date(now.isoformat(), days=1))[0], 200)
        self.assertEqual(self.srv.call('GET', '/v1/payments/orders/' + order, sk=SK_A)[0], 400)
        self.assertEqual(self.cancel(order, sent_on)[1]['code'], 'CANCEL_UNAVAILABLE')
        self.assertEqual(self.cancel(order, kst_date(now.isoformat(), days=1), amount=999)[0], 400)
        self.assertEqual(self.cancel(order, kst_date(now.isoformat(), days=1))[0], 200)

    def test_05_decline_no_effect(self):
        bk = self.card('decline')
        st, b = self.charge(bk, 'o-' + uid())
        self.assertEqual((st, b['code']), (403, 'REJECT_CARD_PAYMENT'))
        self.assertEqual(self.ledger()['effects']['approvals'], 0)
        st, action, fields = self.choose('regfail')
        self.assertEqual((st, action, fields), (200, 'http://localhost:3000/fail',
                                                {'code': 'INVALID_CARD_COMPANY', 'message': '카드 등록이 거절되었습니다.'}))
        self.assertEqual(self.ledger()['effects']['billingKeys'], 1)

    def test_06_noresponse_card(self):
        bk, order = self.card('noresponse'), 'o-' + uid()
        with self.assertRaises(OSError):  # 연결 종료(타임아웃과 같은 클라이언트 관점)
            self.charge(bk, order, timeout=2)
        self.assertEqual(self.ledger()['effects']['approvals'], 1)
        self.assertEqual(self.find(order, kst_date(self.ledger()['payments'][0]['approvedAt']))[1]['status'], 'DONE')

    def test_07_concurrent_same_order(self):
        bk, order = self.card(), 'o-' + uid()
        out = []
        ts = [threading.Thread(target=lambda: out.append(self.charge(bk, order, 'k-' + uid()))) for _ in range(20)]
        [t.start() for t in ts]
        [t.join() for t in ts]
        self.assertEqual(sorted(o[0] for o in out), [200] + [409] * 19)
        self.assertEqual(self.ledger()['effects']['approvals'], 1)

    def test_08_restart_keeps_ledger(self):
        bk, order = self.card(), 'o-' + uid()
        self.assertEqual(self.charge(bk, order)[0], 200)
        self.srv.stop()
        self.srv.start()
        self.assertEqual(self.ledger()['effects']['approvals'], 1)
        self.assertEqual(self.charge(bk, order)[1]['code'], 'DUPLICATED_ORDER_ID')  # 주문번호 장부도 유지
        self.assertEqual(self.ledger()['effects']['approvals'], 1)

    def test_14_same_card_same_key_and_verify(self):
        a = self.card(card='4330-1111')
        b = self.card(card='4330-1111')
        self.assertEqual(a, b)
        self.assertNotEqual(a, self.card(card='4330-2222'))
        self.assertNotEqual(a, self.card(card='4330-1111', sk=SK_B))  # 상점이 다르면 다른 키
        st, v = self.srv.call('GET', '/v1/billing/' + a, sk=SK_A)
        self.assertEqual((st, v['billingKey'], v['card']['number']), (200, a, '1234****1111'))
        self.assertEqual(self.srv.call('GET', '/v1/billing/' + a, sk=SK_B)[1]['code'], 'NOT_FOUND_BILLING_KEY')
        self.assertEqual(self.srv.call('GET', '/v1/billing/bk_nope', sk=SK_A)[0], 404)
        # 지운 키도 같은 카드로 다시 등록하면 같은 키로 살아나고, 카드 종류는 이번 등록의 것이다
        self.assertEqual(self.srv.call('DELETE', '/v1/billing/' + a, sk=SK_A)[0], 200)
        self.assertEqual(self.srv.call('GET', '/v1/billing/' + a, sk=SK_A)[0], 404)
        self.assertEqual(self.card('decline', card='4330-1111'), a)
        self.assertEqual(self.charge(a, 'o-' + uid())[1]['code'], 'REJECT_CARD_PAYMENT')
        self.assertEqual(self.card('approve', card='4330-1111'), a)
        self.assertEqual(self.charge(a, 'o-' + uid())[0], 200)
        # 멱등키 헤더는 무시한다
        self.assertEqual(self.charge(a, 'o-' + uid(), idem='k-' + uid())[0], 200)
        self.assertEqual(self.ledger()['httpRequests']['verify'], 3)  # 상점 B 의 조회는 B 장부에 센다

    def test_09_hold_barrier(self):
        bk, order = self.card(), 'o-' + uid()
        self.fault(op='charge', match={'orderId': order}, mode='HOLD_AFTER_EFFECT', barrier='b1')
        out = []
        t = threading.Thread(target=lambda: out.append(self.charge(bk, order)))
        t.start()
        for _ in range(100):
            if self.srv.call('GET', '/_admin/barriers')[1].get('b1', {}).get('waiting') == 1:
                break
            time.sleep(0.05)
        self.assertEqual(self.srv.call('GET', '/_admin/barriers')[1]['b1']['waiting'], 1)
        self.assertEqual(self.ledger()['effects']['approvals'], 1)  # 응답 보류 중에도 효과는 있음
        self.assertEqual(out, [])
        self.srv.call('POST', '/_admin/barriers/b1/release', {})
        t.join(10)
        self.assertEqual(out[0][0], 200)

    def pages(self, date, sk=SK_A):
        """한 날짜를 hasMore 가 끝날 때까지 넘겨 읽는다. (키 목록, 페이지 수)"""
        keys, last, pages = [], None, 0
        while True:
            st, page = self.srv.call('GET', '/v1/transactions?date=%s%s' % (date, '&lastKey=' + last if last else ''), sk=sk)
            self.assertEqual(st, 200)
            pages += 1
            keys += [r['transactionKey'] for r in page['transactions']]
            if not page['hasMore']:
                return keys, pages
            last = page['lastKey']

    def test_10_transactions_by_date_newest_first(self):
        bk = self.card()
        pays = [self.charge(bk, 'o-' + uid())[1] for _ in range(3)]
        today = kst_date(pays[0]['approvedAt'])
        st, c = self.srv.call('POST', '/_admin/external-cancel',
                              {'merchantId': MID_A, 'paymentKey': pays[0]['paymentKey'], 'reason': 'admin'})
        self.assertEqual((st, c['status']), (200, 'CANCELED'))
        keys, pages = self.pages(today)
        # 승인 셋 + 취소 하나, 쪽 크기 2 라 두 쪽. 최신(취소)이 먼저다
        self.assertEqual((len(keys), pages), (4, 2))
        first = self.srv.call('GET', '/v1/transactions?date=' + today, sk=SK_A)[1]['transactions'][0]
        self.assertEqual(first['status'], 'CANCELED')
        at = [r['transactionAt'] for r in self.srv.call('GET', '/v1/transactions?date=' + today, sk=SK_A)[1]['transactions']]
        self.assertEqual(at, sorted(at, reverse=True))
        self.assertEqual(self.pages(kst_date(pays[0]['approvedAt'], days=-1)), ([], 1))
        self.assertEqual(self.srv.call('GET', '/v1/transactions?date=' + today + '&lastKey=nope', sk=SK_A)[0], 400)
        self.assertEqual(self.srv.call('GET', '/v1/transactions?date=2026-11-01', sk=SK_A)[0], 400)
        # 목록 날짜만 옮긴다 — 결제일자(조회 열쇠)는 그대로다
        yesterday = kst_date(pays[1]['approvedAt'], days=-1)
        st, _ = self.srv.call('POST', '/_admin/backdate', {'merchantId': MID_A, 'orderId': pays[1]['orderId'],
                                                           'transactionAt': yesterday[:4] + '-' + yesterday[4:6] + '-'
                                                           + yesterday[6:] + 'T03:00:00Z'})
        self.assertEqual(st, 200)
        self.assertEqual(len(self.pages(yesterday)[0]), 1)
        self.assertEqual(self.find(pays[1]['orderId'], today)[0], 200)

    def test_15_transactions_fault_mid_read(self):
        bk = self.card()
        pays = [self.charge(bk, 'o-' + uid())[1] for _ in range(3)]
        today = kst_date(pays[0]['approvedAt'])
        self.fault(op='transactions', mode='FAIL_BEFORE_EFFECT_500', match={'date': today, 'continued': 'true'})
        st, page = self.srv.call('GET', '/v1/transactions?date=' + today, sk=SK_A)
        self.assertEqual((st, page['hasMore']), (200, True))
        self.assertEqual(self.srv.call('GET', '/v1/transactions?date=%s&lastKey=%s' % (today, page['lastKey']), sk=SK_A)[0], 500)
        self.assertEqual(len(self.pages(today)[0]), 3)

    def test_11_merchant_isolation(self):
        bk, order = self.card(), 'o-' + uid()
        st, pay = self.charge(bk, order)
        day = kst_date(pay['approvedAt'])
        self.assertEqual(self.find(order, day, sk=SK_B)[0], 404)
        self.assertEqual(self.cancel(order, day, sk=SK_B)[1]['code'], 'CANCEL_UNAVAILABLE')
        self.assertEqual(self.charge(bk, 'o-' + uid(), sk=SK_B)[0], 404)
        self.assertEqual(self.find(order, day, sk='sk_unknown')[0], 401)
        self.assertEqual(self.find(order, day)[1]['status'], 'DONE')
        self.assertEqual(self.pages(day, sk=SK_B), ([], 1))

    def test_12_authorize_page(self):
        ok, fail = 'http://localhost:3000/ok?a=1', 'http://localhost:3000/fail'
        qs = 'customerKey=c1&successUrl=%s&failUrl=%s' % (ok.replace('?', '%3F').replace('=', '%3D'), fail)

        def get(path):
            c = http.client.HTTPConnection('127.0.0.1', self.srv.port, timeout=5)
            c.request('GET', path)
            r = c.getresponse()
            return r.status, r.read().decode()

        st, page = get('/authorize?' + qs)
        self.assertEqual(st, 200)
        self.assertIn('승인되는 카드', page)
        st, page = get('/authorize/choose?kind=approve&merchant=%s&%s' % (MID_A, qs))
        self.assertEqual(st, 200)
        self.assertIn('method="post"', page)
        self.assertIn('action="%s"' % html.escape(ok), page)
        fields = dict(re.findall(r'name="([^"]*)" value="([^"]*)"', page))
        self.assertEqual(set(fields), {'billingKey', 'customerKey'})
        self.assertEqual(fields['customerKey'], 'c1')
        self.assertEqual(self.srv.call('GET', '/v1/billing/' + fields['billingKey'], sk=SK_A)[0], 200)
        st, page = get('/authorize/choose?kind=cancel&' + qs)
        self.assertEqual(st, 200)
        self.assertIn('name="code" value="PAY_PROCESS_CANCELED"', page)
        self.assertIn('action="%s"' % fail, page)
        # 상점이 둘이면 merchant 를 골라야 한다
        self.assertEqual(get('/authorize/choose?kind=approve&' + qs)[0], 400)
        for bad in ('http://evil.example.com/x', 'http://localhost.evil.com/x'):
            self.assertEqual(get('/authorize?customerKey=c1&successUrl=%s&failUrl=%s' % (bad, fail))[0], 400)


if __name__ == '__main__':
    unittest.main()
