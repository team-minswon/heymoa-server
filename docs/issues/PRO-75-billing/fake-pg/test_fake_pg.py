"""fake_pg.py 검증: 서버를 임시 포트·임시 DB 의 별도 프로세스로 띄워 실제 HTTP 로 확인합니다."""
import base64
import json
import os
import re
import socket
import sqlite3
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

    CARDS = {'approve': '4111111111111111', 'decline': '4000000000000069', 'noresponse': '4000000000000077',
             'reject': '4000000000000002'}

    def issue(self, kind='approve', sk=SK_A, order=None):
        """빌키 발급. (상태, 본문)."""
        return self.srv.call('POST', '/v1/billing/issue', {
            'orderId': order or 's-' + uid(), 'cardNo': self.CARDS[kind], 'expYear': '30', 'expMonth': '12',
            'idNo': '800101', 'cardPw': '12'}, sk=sk)

    def card(self, kind='approve', sk=SK_A):
        st, body = self.issue(kind, sk)
        self.assertEqual(st, 200)
        return body['billingKey']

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
        self.assertEqual(self.issue('reject')[1]['code'], 'REJECT_CARD_PAYMENT')  # 발급 거절은 빌링키를 만들지 않는다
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

    def test_14_issue_new_key_each_time_and_keeps_no_card_number(self):
        a, b = self.card(), self.card()
        self.assertNotEqual(a, b)  # 한 카드로 빌키를 여러 개 만들 수 있다
        st, body = self.issue('reject')
        self.assertEqual((st, body['code']), (403, 'REJECT_CARD_PAYMENT'))
        self.assertEqual(self.ledger()['effects']['billingKeys'], 2)
        self.assertEqual(self.ledger()['httpRequests']['issue'], 3)
        self.assertEqual(self.issue(order=None, sk='sk_unknown')[0], 401)
        st, body = self.srv.call('POST', '/v1/billing/issue', {'orderId': 'x', 'cardNo': '4111'}, sk=SK_A)
        self.assertEqual((st, body['code']), (400, 'INVALID_REQUEST'))
        # 발급 응답 유실: 키는 생기고 응답을 잃는다
        self.fault(op='issue', mode='DROP_RESPONSE_AFTER_EFFECT', match={'orderId': 's-lost'})
        with self.assertRaises(Exception):
            self.issue(order='s-lost')
        self.assertEqual(self.ledger()['effects']['billingKeys'], 3)
        with sqlite3.connect(self.srv.db) as c:
            rows = c.execute('SELECT * FROM billing_keys').fetchall()
        self.assertFalse(any(self.CARDS['approve'] in str(r) for r in rows))
        # 멱등키 헤더는 무시한다
        self.assertEqual(self.charge(a, 'o-' + uid(), idem='k-' + uid())[0], 200)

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
        time.sleep(0.01)  # 취소가 마지막 승인과 같은 밀리초에 찍히면 최신순이 거래 키 순으로 갈린다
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

    def netcancel(self, order, sk=SK_A):
        return self.srv.call('POST', '/v1/payments/netcancel', {'orderId': order}, sk=sk)

    def test_16_netcancel_cancels_approved_then_already_canceled(self):
        bk, order = self.card(), 'o-' + uid()
        st, pay = self.charge(bk, order)
        self.assertEqual(st, 200)
        # 날짜 없이 주문번호만으로 찾아 전액 취소한다
        st, c = self.netcancel(order)
        self.assertEqual((st, c['status'], c['orderId'], len(c['cancels'])), (200, 'CANCELED', order, 1))
        st, again = self.netcancel(order)
        self.assertEqual((st, again['code']), (409, 'ALREADY_CANCELED_PAYMENT'))
        # 망취소 뒤 조회는 취소된 승인을 보이고, 일반 취소는 나이스페이처럼 거절이라 어댑터가 조회로 확정한다
        day = kst_date(pay['approvedAt'])
        st, found = self.find(order, day)
        self.assertEqual((st, found['status'], found['cancels'][0]['cancelAmount']), (200, 'CANCELED', 1000))
        self.assertEqual(self.cancel(order, day)[1]['code'], 'CANCEL_UNAVAILABLE')
        led = self.ledger()
        self.assertEqual((led['effects']['approvals'], led['effects']['cancels'], led['httpRequests']['netcancel']),
                         (1, 1, 2))

    def test_17_netcancel_not_found_for_declined_or_unknown_order(self):
        bk = self.card('decline')
        order = 'o-' + uid()
        self.assertEqual(self.charge(bk, order)[0], 403)
        for o in (order, 'nope'):
            st, b = self.netcancel(o)
            self.assertEqual((st, b['code']), (404, 'NOT_FOUND_PAYMENT'))
        # 응답 없이 효과도 없던 승인도 없음이고, 없음 뒤의 승인은 막지 않는다
        bk2, lost = self.card(), 'o-' + uid()
        self.fault(op='charge', match={'orderId': lost}, mode='TIMEOUT_BEFORE_EFFECT')
        with self.assertRaises(OSError):
            self.charge(bk2, lost)
        self.assertEqual(self.netcancel(lost)[0], 404)
        self.assertEqual(self.charge(bk2, lost)[0], 200)
        self.assertEqual(self.netcancel('o-' + uid(), sk=SK_B)[0], 404)
        self.assertEqual(self.srv.call('POST', '/v1/payments/netcancel', {}, sk=SK_A)[0], 400)

    def test_18_netcancel_fault_injection(self):
        bk, order = self.card(), 'o-' + uid()
        self.assertEqual(self.charge(bk, order)[0], 200)
        self.fault(op='netcancel', match={'orderId': order}, mode='DROP_RESPONSE_AFTER_EFFECT')
        with self.assertRaises(OSError):
            self.netcancel(order)
        self.assertEqual(self.netcancel(order)[1]['code'], 'ALREADY_CANCELED_PAYMENT')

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


if __name__ == '__main__':
    unittest.main()
