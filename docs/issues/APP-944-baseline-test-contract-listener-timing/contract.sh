#!/usr/bin/env bash
# 계약 산출물(REST openapi3.yml, 루트 asyncapi.yml) 해시.
#   contract.sh build <저장소폴더> <출력.sha256>   그 폴더에서 `./gradlew clean openapi3` 를 돌려 두 파일의 sha256 을 쓴다
#   contract.sh hash  <저장소폴더> <출력.sha256>   빌드 없이 이미 있는 build/api-spec/openapi3.yml 을 읽는다
#   contract.sh compare <A.sha256> <B.sha256>      두 해시 파일을 맞댄다. 같으면 0, 다르면 다른 파일 이름을 출력하고 1
# 이동 전(X 의 워크트리)과 이동 후(X 를 병합한 프로젝트 브랜치)를 각각 build 한 뒤 compare 한다.
set -euo pipefail

hash_files() { # <repo> <out>
  local repo="$1" out="$2" spec="$1/build/api-spec/openapi3.yml" asy="$1/asyncapi.yml"
  [ -s "$spec" ] || { echo "REST 계약이 없거나 비었습니다: $spec" >&2; exit 2; }
  [ -s "$asy" ] || { echo "asyncapi.yml 이 없거나 비었습니다: $asy" >&2; exit 2; }
  { printf '%s  openapi3.yml\n' "$(shasum -a 256 "$spec" | cut -d' ' -f1)"
    printf '%s  asyncapi.yml\n' "$(shasum -a 256 "$asy" | cut -d' ' -f1)"; } > "$out"
  cat "$out"
}

case "${1:-}" in
  build)
    repo="$(cd "${2:?저장소 폴더}" && pwd)"; out="${3:?출력 파일}"
    (cd "$repo" && ./gradlew --no-daemon --console=plain clean openapi3) >&2
    hash_files "$repo" "$out" ;;
  hash) hash_files "$(cd "${2:?저장소 폴더}" && pwd)" "${3:?출력 파일}" ;;
  compare)
    a="${2:?A.sha256}"; b="${3:?B.sha256}"
    [ -s "$a" ] && [ -s "$b" ] || { echo "해시 파일이 없거나 비었습니다: $a $b" >&2; exit 2; }
    diffs=0
    for name in $(cut -d' ' -f3 "$a" "$b" | sort -u); do
      ha="$(awk -v n="$name" '$2==n{print $1}' "$a")"; hb="$(awk -v n="$name" '$2==n{print $1}' "$b")"
      if [ "$ha" != "$hb" ]; then echo "다름: $name  (A=${ha:-없음} B=${hb:-없음})"; diffs=1; fi
    done
    if [ "$diffs" = 0 ]; then echo "계약 산출물: 차이 없음"; else exit 1; fi ;;
  *) echo "사용: $0 build|hash <저장소폴더> <출력.sha256> | compare <A.sha256> <B.sha256>" >&2; exit 2 ;;
esac
