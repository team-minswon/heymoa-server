#!/usr/bin/env bash
# 이벤트 리스너 처리 시점 목록을 src/main/kotlin 소스에서 만든다.
#   listeners.sh gen [출력파일]      목록을 만든다(기본: 표준출력)
#   listeners.sh compare [기준파일]  지금 소스에서 만든 목록을 기준과 맞댄다. 같으면 0, 다르면 다른 줄을 출력하고 1
# 경로·줄 번호는 넣지 않는다 -- 모듈로 옮겨도 같아야 하므로 `클래스#함수` 가 키다.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="${ROOT:-$(cd "$HERE/../../.." && pwd)}"
# 소스는 조립 모듈(루트)과 하위 모듈(`<모듈>/src/main/kotlin`) 전부다(APP-973: 파일이 core 로 가도 같은 목록이 나온다). 공백으로 여러 폴더를 준다
SRC="${SRC:-$ROOT/src/main/kotlin $(ls -d "$ROOT"/*/src/main/kotlin 2>/dev/null | tr '\n' ' ')}"

gen() {
  find $SRC -name '*.kt' -print0 | xargs -0 perl -e '
    use strict; use warnings; use utf8; binmode(STDOUT, ":utf8");
    my @out;
    for my $f (@ARGV) {
      open(my $h, "<:utf8", $f) or die "$f: $!"; my @l = <$h>; close $h;
      (my $base = $f) =~ s{.*/}{}; $base =~ s/\.kt$//;
      my ($owner, $fun, @pend) = ($base, "-");
      my $n = scalar @l;
      for (my $i = 0; $i < $n; $i++) {
        my $line = $l[$i];
        next if $line =~ m{^\s*(\*|//|/\*)};
        if ($line =~ /^(?:\w+\s+)*(?:class|object|interface)\s+(\w+)/ && $line !~ /companion/) { $owner = $1; }
        if ($line =~ /^\s*@(EventListener|TransactionalEventListener|Async|Order|Transactional)\b/) {
          my $t = $line; my $j = $i;
          my $bal = () = $t =~ /\(/g; my $cl = () = $t =~ /\)/g;
          while ($bal > $cl && $j + 1 < $n) { $j++; $t .= $l[$j]; $bal = () = $t =~ /\(/g; $cl = () = $t =~ /\)/g; }
          $t =~ s/\s+/ /g; $t =~ s/^\s+|\s+$//g; $t =~ s/,\s*\)/)/g;
          push @pend, $t; $i = $j; next;
        }
        if ($line =~ /\bfun\s+(?:<[^>]*>\s*)?(?:\w+\.)?(\w+)\s*\(/) {
          my $name = $1; my $sig = $line; my $j = $i;
          while ($sig !~ /\)/ && $j + 1 < $n) { $j++; $sig .= $l[$j]; }
          $fun = $name;
          if (@pend && grep { /^\@(EventListener|TransactionalEventListener)/ } @pend) {
            my ($ptype) = $sig =~ /\(\s*\w+\s*:\s*([\w.]+)/; $ptype //= "-";
            my ($lis) = grep { /^\@(EventListener|TransactionalEventListener)/ } @pend;
            my $async = (grep { /^\@Async/ } @pend) ? ((grep { /^\@Async/ } @pend)[0]) : "";
            my $ord = (grep { /^\@Order/ } @pend) ? ((grep { /^\@Order/ } @pend)[0]) : "";
            my $tx = (grep { /^\@Transactional\b/ } @pend) ? ((grep { /^\@Transactional\b/ } @pend)[0]) : "";
            my ($ev) = $lis =~ /classes\s*=\s*\[\s*([\w.]+)::class/; ($ev) = $lis =~ /\(\s*([\w.]+)::class/ unless $ev;
            $ev //= $ptype;
            my $kind;
            if ($lis =~ /^\@TransactionalEventListener/) {
              my ($ph) = $lis =~ /phase\s*=\s*TransactionPhase\.(\w+)/; $ph //= "AFTER_COMMIT";
              my $fb = $lis =~ /fallbackExecution\s*=\s*true/ ? 1 : 0;
              $kind = "커밋 뒤($ph)" . ($fb ? "; 트랜잭션 없으면 발행 스레드에서 즉시(fallbackExecution)" : "; 트랜잭션 없으면 안 돈다");
              $kind = "비동기; $kind" if $async;
            } else {
              $kind = $async ? "비동기" : "동기(발행 스레드, 발행 트랜잭션 안)";
            }
            push @out, "[listener] $owner#$fun($ptype) event=$ev kind=$kind" . ($async ? " async=$async" : "") . ($ord ? " order=$ord" : "") . ($tx ? " tx=$tx" : "") . " decl=$lis";
          }
          @pend = (); next;
        }
        next if $line =~ /^\s*(?:private |internal |override |public |protected )*(?:fun|val|var|class)\b.*\bafterCommit\b/ && $line =~ /fun\s+afterCommit/;
        if ($line =~ /\bpublishEvent\b/) {
          my $arg;
          if ($line =~ /publishEvent\(\s*([\w.]+)/) { $arg = $1; }
          elsif ($line =~ /publishEvent\(\s*$/) { my $nx = $l[$i+1] // ""; ($arg) = $nx =~ /^\s*([\w.]+)/; }
          elsif ($line =~ /::publishEvent/) { $arg = "(메서드 참조)"; }
          $arg //= "?";
          push @out, "[publish] $owner#$fun event=$arg";
        }
        push @out, "[afterCommit] $owner#$fun" if $line =~ /\bafterCommit\s*\{/;
        push @out, "[sync] $owner#$fun registerSynchronization" if $line =~ /\bregisterSynchronization\(/;
        push @out, "[async-enable] $owner" if $line =~ /^\s*\@EnableAsync\b/;
      }
    }
    my %c; $c{$_}++ for @out;
    for my $k (sort keys %c) { print $k, ($c{$k} > 1 ? " x$c{$k}" : ""), "\n"; }
  '
}

case "${1:-}" in
  gen) if [ -n "${2:-}" ]; then gen > "$2"; echo "작성: $2 ($(wc -l < "$2") 줄)"; else gen; fi ;;
  compare)
    base="${2:-$HERE/baseline/listeners.txt}"
    [ -s "$base" ] || { echo "기준 파일이 없거나 비었습니다: $base" >&2; exit 2; }
    cur="$(mktemp)"; trap 'rm -f "$cur"' EXIT
    gen > "$cur"
    [ -s "$cur" ] || { echo "목록이 비었습니다 -- 소스를 못 읽은 것입니다: $SRC" >&2; exit 2; }
    if diff -u "$base" "$cur"; then echo "리스너 처리 시점 목록: 차이 없음"; else echo "리스너 처리 시점 목록: 차이 있음" >&2; exit 1; fi ;;
  *) echo "사용: $0 gen [출력파일] | compare [기준파일]" >&2; exit 2 ;;
esac
