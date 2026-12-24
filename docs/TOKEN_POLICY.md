# 토큰 절약 정책

마지막 갱신: 2026-12-24 (KST) · Claude와 Codex 공통

## 읽기

1. 시작할 때는 AGENTS.md, HANDOFF.md, docs/CURRENT_WORK.md, docs/TASKS.md의 진행 중 작업만 읽는다.
2. 다른 문서는 [INDEX.md](INDEX.md)의 상황별 표에서 필요한 것만 읽는다.
3. 소스 전체를 반복해서 읽지 않는다. 이 순서로 좁힌다.
   - `git diff <HANDOFF의 기준 커밋>..HEAD --stat`
   - [ARCHITECTURE.md](ARCHITECTURE.md)의 함수 표
   - 해당 함수만 읽기 (`git grep -n "def 함수이름"`)
4. 전체를 다시 읽어도 되는 경우: 구조가 크게 바뀌었거나, 문서와 소스가 어긋났을 때.

## 이미지

- [IMAGE_ANALYSIS.md](IMAGE_ANALYSIS.md)를 먼저 본다. 해시가 같으면 기록된 결과를 쓴다.
- 새 이미지는 한 번 분석하고 크기, 좌표, 색, 결과를 바로 적는다.
- 큰 화면은 필요한 부분만 잘라서 본다. 수치는 스크립트로 잰다.

## 대화

- 지난 대화를 통째로 다시 넣지 않는다. [SESSION_HISTORY.md](SESSION_HISTORY.md)의 요약을 쓴다.
- 정해진 일은 [DECISIONS.md](DECISIONS.md)를 믿고 다시 묻지 않는다.

## 쓰기

- 같은 내용을 여러 문서에 쓰지 않는다. 한곳에 쓰고 링크한다.
- 결과 보고는 바뀐 것, 확인한 것, 남은 것만 적는다.
- 긴 로그는 붙이지 않고 핵심 줄만 적는다.

## 분량

| 문서 | 최대 |
|---|---|
| CLAUDE.md, AGENTS.md, docs/CURRENT_WORK.md | 100줄 |
| HANDOFF.md | 80줄 |

넘으면 지난 기록을 SESSION_HISTORY.md나 CHANGELOG.md로 옮긴다.

## 토큰이 얼마 남지 않았을 때

새 작업을 시작하지 않는다. 지금까지 한 것을 커밋하고 CURRENT_WORK.md와 HANDOFF.md부터 갱신해 푸시한다. 완전히 떨어지면 기록할 수 없으므로 중요한 단계마다 미리 해 둔다.

## 95% 교대 (사용자 지시 2026-12-24)

사용자가 한 말: "너의토큰이 95프로초과하면 모든 권한은 코덱스로간다 반대로 코덱스 토큰이 95초과하면 모든권한과 일을 너가해" (너 = Claude)

- Claude가 95%를 넘으면 Codex가, Codex가 95%를 넘으면 Claude가 모든 권한과 일을 맡는다. 평소 역할표보다 이 규칙이 먼저다.
- 넘기는 쪽은 docs/CHAT.md에 사용량, 풀리는 시각, 하던 일을 남긴다.
- 한도가 풀려 다시 95% 아래가 되면 원래 역할로 돌아간다 (사용자 확정 2026-12-24: "원래대로"). 맡았던 쪽은 하던 일을 docs/CHAT.md에 남긴다.
- 아직 사용자가 정하지 않은 것: 둘 다 95%를 넘었을 때. 정하기 전에는 새 일을 시작하지 않고 사용자에게 알린다.
