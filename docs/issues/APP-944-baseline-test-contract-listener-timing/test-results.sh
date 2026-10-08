#!/usr/bin/env bash
# 테스트 케이스 이름별 결과 목록. `./gradlew spotlessCheck build` 뒤의 build/test-results/test/*.xml 과 */build/test-results/test/*.xml 을 읽는다.
#   test-results.sh gen [출력파일] [xml폴더]   `클래스<TAB>이름<TAB>PASSED|FAILED|SKIPPED` 를 정렬해 쓴다
#   test-results.sh compare [기준파일] [xml폴더]  기준과 맞댄다. 같으면 0, 다르면 다른 케이스를 출력하고 1
# flaky.txt(`클래스<TAB>이름`)에 적힌 기존 불안정 테스트는 결과가 달라도 차이로 세지 않고 따로 출력한다.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="${ROOT:-$(cd "$HERE/../../.." && pwd)}"

gen() {
  # xml 폴더를 안 주면 조립 모듈(루트)과 하위 모듈(`*/build/test-results/test`)의 결과를 함께 읽는다 — 테스트가 모듈로 흩어졌다(APP-960)
  local files=()
  if [ -n "${1:-}" ]; then files=("$1"/*.xml); else files=("$ROOT"/build/test-results/test/*.xml "$ROOT"/*/build/test-results/test/*.xml); fi
  ls "${files[@]}" >/dev/null 2>&1 || { echo "테스트 결과 XML 이 없습니다: ${1:-$ROOT}" >&2; exit 2; }
  perl -e '
    use strict; use warnings; use utf8; binmode(STDOUT, ":utf8");
    sub dec { my $s = shift; $s =~ s/&lt;/</g; $s =~ s/&gt;/>/g; $s =~ s/&quot;/"/g; $s =~ s/&apos;/\x27/g; $s =~ s/&#(\d+);/chr($1)/ge; $s =~ s/&amp;/&/g; $s }
    my @out;
    for my $f (@ARGV) {
      local $/; open(my $h, "<:utf8", $f) or die; my $x = <$h>; close $h;
      while ($x =~ m{<testcase\s([^>]*?)(/>|>(.*?)</testcase>)}sg) {
        my ($attr, $body) = ($1, $3 // "");
        my ($n) = $attr =~ /\bname="([^"]*)"/; my ($c) = $attr =~ /\bclassname="([^"]*)"/;
        my $st = $body =~ /<(failure|error)\b/ ? "FAILED" : $body =~ /<skipped\b/ ? "SKIPPED" : "PASSED";
        push @out, dec($c) . "\t" . dec($n) . "\t" . $st;
      }
    }
    print "$_\n" for sort @out;
  ' "${files[@]}"
}

tolerated() { local f="$HERE/baseline/flaky.txt"; [ -f "$f" ] && grep -v '^#' "$f" | grep -v '^$' || true; }
strip_flaky() { # stdin 의 `클래스\t이름\t상태` 에서 flaky 케이스를 뺀다
  local t; t="$(mktemp)"; tolerated > "$t"
  if [ -s "$t" ]; then awk -F"\t" 'NR==FNR{k[$1"\t"$2]=1;next} !((($1"\t"$2) in k) || (($1"\t*") in k))' "$t" -; else cat; fi
  rm -f "$t"
}

case "${1:-}" in
  gen)
    if [ -n "${2:-}" ]; then gen "${3:-}" > "$2"; echo "작성: $2 ($(wc -l < "$2") 건, 실패 $(grep -c 'FAILED$' "$2" || true))"; else gen "${3:-}"; fi ;;
  compare)
    base="${2:-$HERE/baseline/test-results.txt}"
    [ -s "$base" ] || { echo "기준 파일이 없거나 비었습니다: $base" >&2; exit 2; }
    a="$(mktemp)"; b="$(mktemp)"; trap 'rm -f "$a" "$b"' EXIT
    strip_flaky < "$base" > "$a"; gen "${3:-}" | strip_flaky > "$b"
    [ -s "$b" ] || { echo "현재 결과가 비었습니다" >&2; exit 2; }
    echo "(기존 불안정 테스트 $(tolerated | wc -l | tr -d ' ')건은 비교에서 뺐습니다)"
    if diff "$a" "$b" > /tmp/.t-res-diff.$$; then rm -f /tmp/.t-res-diff.$$; echo "테스트 결과: 차이 없음 ($(wc -l < "$b" | tr -d ' ')건)"
    else echo "테스트 결과: 차이 있음 (< 기준, > 현재)" >&2; cat /tmp/.t-res-diff.$$; rm -f /tmp/.t-res-diff.$$; exit 1; fi ;;
  *) echo "사용: $0 gen [출력파일] [xml폴더] | compare [기준파일] [xml폴더]" >&2; exit 2 ;;
esac
