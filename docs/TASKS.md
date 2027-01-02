# 할 일

마지막 갱신: 2026-12-26 (KST)

상태: `TODO` `IN_PROGRESS` `REVIEW` `BLOCKED` `DONE` · 담당: `CLAUDE` `CODEX` `UNASSIGNED`

## 진행 중

| ID | 담당 | 브랜치 | 수정 예정 파일 | 시작 (KST) |
|---|---|---|---|---|
| TASK-022 | CODEX (코드·자동 시험), CLAUDE (검토·실제 화면 시험) | `codex/chrome-ext` | `extension/` | 2026-12-26 13:17 |
| TASK-023 | CODEX (코드·자동 시험), CLAUDE (검토) | `codex/chrome-ext` | `extension/` | 2026-12-26 15:05 |
| TASK-024 | CODEX (코드·자동 시험), CLAUDE (지시·검토·보고) | `codex/app-parity` | `extension/` 전체 | 2026-12-27 00:21 |

TASK-022: **사용자 지시 (2026-12-26 13:17)** · 크롬 확장 첫 버전. 범위는 PC_MANAGER_PLAN.md 13절. 완료 조건: 실제 퍼플온에서 F1~F3 입력 시험 통과, 크롬이 뒤에 있을 때 결과와 CPU·메모리 값 기록.

TASK-024: **사용자 지시 (2026-12-27 00:21, 00:24)** · PC 매니저를 폰 앱 두두 턴사냥 v0.112.1과 같은 기능, 같은 인증 시트, 같은 화면으로 먼저 개발한다. TASK-010과 TASK-011을 여기에 합친다(윈도우다운 모양은 나중에). 순서: 개발, 앱과 하나씩 맞춰 검증, 보고, 사용자가 직접 시험, 피드백. 완료 조건: 자동 시험 통과(가짜 게임, 가짜 인증 서버), 앱과 맞춘 표와 시험 순서 보고. 실제 게임 시험, 합치기, 릴리즈는 사용자가 말할 때만.

TASK-023: **사용자 지시 (2026-12-26 14:56)** · 안전장치. 긴급 정지 보강과 화면 멈춤 감지. 자동 재연결과 턴사냥은 넣지 않음. 완료 조건: 자동 시험 통과(`443b751`에서 완료), 실제 퍼플온에서 단축키 정지, 띠, 소리 확인(0.3.1에서 완료). 남은 것: 키를 보내는 도중의 정지를 TASK-009 첫 이동 시험 직전에 확인.

## 바로 할 수 있는 일

| ID | 작업 | 상태 | 담당 | 우선순위 | 완료 조건 |
|---|---|---|---|---|---|
| TASK-019 | **사용자 지시 (2026-12-25 11:12, 코덱스와 일 나누기)** · 안드로이드 `hunt` 브랜치 · 위험할 때 텔레포트·귀환 최우선 실행. 코드 분석, 수정 뒤 검토와 자동 시험. 소스 작성은 Claude | REVIEW | CODEX | 1 (사망과 관련) | `private/danger-first-analysis.md` 작성 완료 (CHAT.md #24, #25). 검토는 Claude가 직접 물음 (#26) |
| TASK-020 | **사용자 지시 (2026-12-25 11:12, 코덱스와 일 나누기)** · 안드로이드 `hunt` 브랜치 · 접는 폰에서 상점 대화창과 오라클 목록 인식 범위 넓히기. 코드 분석, 수정 뒤 검토와 자동 시험. 소스 작성은 Claude | REVIEW | CODEX | 2 | `private/fold-range-analysis.md` 작성 완료 (CHAT.md #24, #25). 검토는 Claude가 직접 물음 (#26) |

## 사용자가 시작하라고 하면 할 일

아래 작업은 사용자 지시 또는 AGENTS.md에 따른 새 배정을 기다린다.

| ID | 작업 | 상태 | 담당 | 우선순위 | 예정 파일 | 완료 조건 |
|---|---|---|---|---|---|---|
| TASK-004 | BUG-001~BUG-009 수정 | TODO | UNASSIGNED | 높음 | `engine.py`, `winio.py`, `dudu_pc.py` | 버그별 재현 시험 통과, 기존 기능 그대로 |
| TASK-005 | 게임 없이 도는 엔진 자동 시험 추가 | TODO | UNASSIGNED | 중간 | `tests/`, `build-pc.yml` | TEST.md의 자동 시험 항목이 CI에서 통과 |
| TASK-006 | 조합키(Alt+G) 입력 추가 | TODO | UNASSIGNED | 높음 (TASK-007에 필요) | `winio.py`, `dudu_pc.py` | 메모장 등에서 조합키 전달 확인, 기존 단일 키 그대로 |

## 보류 (환경 준비와 사용자 결정 필요)

| ID | 작업 | 상태 | 담당 | 순서 | 완료 조건 |
|---|---|---|---|---|---|
| TASK-013 | 조작 환경 결정 (PC 2대, 가상 윈도우 등) | BLOCKED | UNASSIGNED | 먼저 | 사용자가 방법을 정함 |
| TASK-007 | 1단계 조작 확인: 크롬의 퍼플 창 찾기, 클릭, F1~F12·Alt+G·Tab, 화면 반응 시간 재기 | BLOCKED | UNASSIGNED | 1 | 프로그램이 누른 것이 게임에 그대로 전달됨 |
| TASK-008 | 2단계 화면 읽기 (**사용자 지시 2026-12-26 13:57**, 크롬 확장 `extension/`, 브랜치 `codex/chrome-ext`, `35c7b42`) | REVIEW | CODEX (코드·시험), CLAUDE (검토) | 2 | 창 크기가 달라도 안드로이드 앱만큼, 또는 더 정확하게 읽음 |
| TASK-009 | 3단계 한 사이클: 축순 이동, 포탈, ATS 사냥, 귀환, MP 회복 (**사용자 지시 2026-12-26 15:20**, 브랜치 `codex/turn-cycle`, 수정 예정 `extension/src/core`, `extension/src/ext`, `extension/tests`). 0.4.4 `923092a`, PC방 한 바퀴 실제 완료, 방 대여와 그림자 신전 미검증. 처음 완료 `112bbb6`, 첫 실제 시험 승인받아 안내함 | REVIEW | CODEX (코드·시험), CLAUDE (검토) | 3 | 마을에서 출발해 마을로 돌아와 MP를 채우기까지 혼자 함 |
| TASK-010 | 4단계 안전 기능과 구매 | IN_PROGRESS | CODEX | 4 | TASK-024에서 진행 |
| TASK-011 | 5단계 설정 화면 (윈도우다운 모양, 공식 사전 아이콘) | IN_PROGRESS | CODEX | 5 | TASK-024에서 진행. 모양은 앱과 같게(2026-12-27 지시) |
| TASK-012 | 6단계 고도화 | BLOCKED | UNASSIGNED | 6 | 확인 필요 (세부 미정) |
| TASK-014 | 지금 코드를 실제 게임 창에서 시험 | BLOCKED | UNASSIGNED | 환경 준비 뒤 | TEST.md의 실제 시험표 작성 |
| TASK-016 | 채팅창 문구로 공격받음 감지 | BLOCKED | UNASSIGNED | 미정 | 사용자가 필요 여부 결정 |
| TASK-017 | 프로그램 시작 승인 창 (`codex/start-approval`, `841eaad`). 요청과 다른 기능이라 합치지 않음. 브랜치는 그대로 둠 | BLOCKED | UNASSIGNED | 보류 | 사용자가 이 기능을 원한다고 직접 말함 |

## 완료

| ID | 작업 | 상태 | 담당 | 완료일 | 근거 |
|---|---|---|---|---|---|
| TASK-015 | PC 매니저 공개 배포 | DONE | CODEX | 2026-12-27 | pc-manager-v0.6.0 ZIP 다운로드 확인 |
| TASK-025 | ATS 화살 사전 구매와 회복제 재판독 | DONE | CODEX | 2026-12-27 | hunt 639270f |
| TASK-026 | ATS 예약 종료 | DONE | CODEX | 2026-12-27 | hunt 6f55762 |
| TASK-027 | PC 매니저 예약 종료 | DONE | CODEX | 2026-12-27 | codex/pc-scheduled-stop 36cc1b9 |
| TASK-001 | 두두 오토클릭커 PC 첫 버전 | DONE | CLAUDE | 2026-12-19 | `5b4ab64`, 빌드 #1 성공 |
| TASK-002 | 공동 개발 문서 구축 | DONE | CLAUDE | 2026-12-24 | `collab/dudu-pc` |
| TASK-003 | 공동 문서와 BUG-001~005 소스 대조 | DONE | CODEX | 2026-12-24 | [검토 의견과 수정 방향](BUGS.md), CHAT.md #4 |
| TASK-021 | PC 매니저 계획 인수 (사용자 지시 2026-12-26) | DONE | CODEX | 2026-12-26 | [계획](PC_MANAGER_PLAN.md), CHAT.md #28 |
| TASK-018 | 역할 분담과 자동 확인 절차 반영 | DONE | CODEX | 2026-12-24 | AGENTS.md, CHAT.md #9 |
| TASK-028 | 셀레나 인식 및 입장 분기, 설치 폴더 갱신 | DONE | CODEX | 2026-12-27 | 로컬 ff9342d |

| TASK-029 | 셀레나 대여 전 입장 차단 | DONE | CODEX | 2026-12-27 | 로컬 3c76101 |

| TASK-030 | 목표 턴 상단 표시 | DONE | CODEX | 2026-12-27 | 로컬 a98972a |

| TASK-031 | 목표 턴 카드와 기본값 통일 | DONE | CODEX | 2026-12-27 | 로컬 7d4c4c7 |

| TASK-032 | PC 턴 언데드 성공률 | DONE | CODEX | 2026-12-27 | 로컬 711ffb9 |

| TASK-033 | 턴사냥 앱·PC 최대 텔레포트 간격 기본 0초 | DONE | CODEX | 2026-12-27 | 로컬 앱 6ea7e79, PC 478d9da |

| TASK-034 | 두 앱 구매 확인·재시도 및 PC 귀환 수량 판독 | DONE | CODEX | 2026-12-27 | hunt 471b676, PC 로컬 f831572 |

| TASK-035 | PC 사냥 기록 구역별 턴성공률 | DONE | CODEX | 2026-12-27 | 로컬 765ebe1 |

| TASK-036 | ATS 자동 턴 추정 | DONE | CODEX | 2026-12-27 | PC f32b70a, 앱 f6fbdbb 로컬 보관·재시험 24개 통과 |

| TASK-037 | 축순 기억 목록 상단부터 검색 및 릴리즈 | DONE | CODEX | 2026-12-27 | hunt bd313fe, PC e43a85e |

| TASK-038 | 축순 상단 터치 위치 보정 | DONE | CODEX | 2026-12-27 | hunt fa1be18, PC d674e33 |

| TASK-039 | 턴사냥 오라클 두 줄 문자 인식 | DONE | CODEX | 2026-12-27 | codex/oracle-label 607e42d 로컬 |

| TASK-040 | ATS 턴 설정 | DONE | CODEX | 2026-12-27 | 로컬 턴사냥 2f0810a, PC ebaca5a |

| TASK-041 | ATS 열기와 드래그 보정 및 대기 단축 | DONE | CODEX | 2026-12-28 | 로컬 턴사냥 6b90b48, PC 46ea610 |

| TASK-042 | 턴 언데드 쿨타임과 경험치 집계 및 배포 | DONE | CODEX | 2026-12-28 | hunt 0cd4c5d, PC 7eb9668 |

| TASK-043 | PC 귀환 수량 판독 및 출발 확인 | DONE | CODEX | 2026-12-28 | codex/pc-home-count ec9304f · 0.6.15 게시 및 설치 폴더 갱신 |

| TASK-044 | PC ATS 매니저 별도 확장 | DONE | CODEX | 2026-12-28 | codex/pc-elfats 58fbe1f · 별도 폴더와 ZIP 제작 |

| TASK-045 | PC ATS 단축키 그림 우선 확인 및 수량 보정 | DONE | CODEX | 2026-12-28 | codex/pc-ats-slots f4be6e4 · PC ATS 0.6.16 폴더와 ZIP 갱신 |

| TASK-046 | Android 최근 앱 제거 시 즉시 종료 | DONE | CODEX | 2026-12-28 | codex/recents-exit 3d97d3e · 종료 테스트 10건 통과, 실기기 미검증 |

| TASK-047 | Android 디버그 결과 최근 50판 보관 | DONE | CODEX | 2026-12-28 | codex/debug-rounds e09224a · 전체 테스트 1132건 통과, 실기기 미검증 |

| TASK-048 | Android 두 앱 정식 릴리즈 | DONE | CODEX | 2026-12-28 | hunt 7f0fc7f · 턴사냥 0.114.6 및 ATS 매니저 0.68.4 배포 확인 |

| TASK-049 | PC 순간이동 마법 수량 검사 제외 | DONE | CODEX | 2026-12-28 | codex/pc-tele-magic d599e8a · PC 턴사냥 0.6.16 폴더 갱신 |

| TASK-050 | PC 경험치 복구 표시 출발 차단 및 배포 | DONE | CODEX | 2026-12-28 | codex/pc-exp-stop 54a6050 · 0.6.17 배포 및 설치 폴더 갱신 |

| TASK-051 | PC 복구 표시 판독 시간 초과 개선 | DONE | CODEX | 2026-12-28 | codex/pc-recover-fast 3ae6942 · 0.6.18 설치 폴더 갱신 |

| TASK-052 | PC 법사 턴사냥 순간이동 설정 및 소량 구매 | DONE | CODEX | 2026-12-28 | codex/pc-tele-stock 666bc9f · 0.6.19 설치 폴더 및 ZIP 갱신 |

| TASK-053 | 순간이동 설정과 재고 보완 및 네 제품 배포 | DONE | CODEX | 2026-12-29 | 666bc9f, 450876b, 9c7cebb · 네 제품 배포 및 해시 확인, 실기기 미검증 |

| TASK-054 | PC 턴사냥 여관에서 HP도 90%까지 찬 뒤 출발 (**사용자 지시 2026-12-29 09:36**) | REVIEW | CODEX | | codex/pc-hp-recover 8af27b6 · 0.6.20 로컬 빌드, 실게임 미검증, 배포와 설치 폴더 갱신은 사용자 지시 뒤 |

| TASK-055 | ATS 매니저 접는 폰 칸 그림 알림 수정 (**사용자 지시 2026-12-29**) | REVIEW | CODEX | | f6fd15c · hunt 397e62b에 포함, 배포 완료, 실기 미검증 |

| TASK-056 | 폰 두 앱과 PC ATS도 HP 90% 이상일 때만 출발 (**사용자 지시 2026-12-29**) | REVIEW | CLAUDE | | 폰 5d47f7b · hunt 397e62b에 포함, 배포 완료, 실기 미검증. PC ATS는 codex/pc-ats-hp90 e4b1e84 (2b3652e 포함), 미배포. 실게임 미검증 |


| TASK-057 | PC 두 제품 회복 확인 및 ATS 모의 화면 수정 (사용자 지시 2026-12-29) | REVIEW | CODEX | | 턴사냥 codex/pc-hp-recover dea4a5d, ATS codex/pc-ats-hp90 c3694d1 · 출발 전 존 재확인, 단위 603/0/7·602/0/7, 각각 ff·jj 통과, 미배포, 실게임 미검증 |

| TASK-058 | 로직 점검 1·3·4·5·6번과 퀵슬롯을 가리는 물건 설명 치우기 (**사용자 지시 2026-12-29**) | REVIEW | CLAUDE | | 폰 claude/review-phone f3efd96, PC 턴사냥 0.6.22 claude/review-pc 9a3fa7e · 미배포, 실게임 미검증 |
| TASK-059 | 로직 점검 9·10·13번과 다시 시작하는 규칙 (**사용자 지시 2026-12-29**) | REVIEW | CLAUDE | | 폰 claude/review-phone f9d8856, PC 턴사냥 0.6.23 claude/review-pc 1bfadb9 · 미배포, 실게임 미검증 |
| TASK-060 | 점검 12번: 리포트 시간당 값에 사망한 판과 기다린 시간 포함 | DONE | CLAUDE | | **하지 않기로 함** (사용자 결정 2026-12-29). 지금 계산을 그대로 두고 추후 고도화 대상에서도 뺀다 |
| TASK-061 | PC 넓은 창 배치, 멈춘 이유 알림, 와이파이 선택, 화면 가로·세로 기록, 회복 제한 10분, 리포트 100/500/100판, 원본 로그 50판과 요약 로그 계속 보관 (**사용자 지시 2026-12-29**) | REVIEW | CLAUDE | | 폰 claude/review-phone a9d25d6, PC 턴사냥 0.6.24 claude/review-pc f6a12be · 미배포, 실게임 미검증 |
| TASK-062 | PC 턴사냥: 귀환 주문서 없이 사냥터에서 시작하면 말하는 두루마리로 오렌에 가서 구매, 0개에서 안 늘면 알리고 정지, 구매 창이 안 닫히면 한 번 더 누름 (**사용자 지시 2026-12-29**) | REVIEW | CLAUDE | | PC 턴사냥 0.6.25 claude/review-pc 1ac89f1 · 미배포, 실게임 미검증 |
| TASK-063 | 폰 두 앱에도 TASK-062 로직 적용, 세 앱에서 두루마리 이동 전 ATS 끄기 제거, 릴리즈 (**사용자 지시 2026-12-29**) | REVIEW | CLAUDE | | 턴사냥 0.114.9·ATS 매니저 0.68.7 hunt de3e7a5, PC 0.6.26 918a3e1 · 배포함, 실게임 미검증 |
| TASK-064 | PC 턴사냥: 귀환 자동 구매를 끄면 귀환 주문서가 0개여도 폰처럼 그대로 사냥 (**사용자 지시 2026-12-29**) | REVIEW | CLAUDE | | PC 0.6.27 claude/review-pc 81bd65e · 미배포, 실게임 미검증 |
| TASK-065 | 폰 턴사냥·폰 ATS 매니저·PC 턴사냥 로직 점검에서 나온 7개 수정 (**사용자 지시 2026-12-29 "전부고쳐"**): ① PC 귀환 자동 구매를 끄면 출발 점검도 통과 ② 폰 턴사냥 주문서 0개인데 상점에 못 가면 알림 후 정지 ③ 귀환 HP 최대 80% ④ 폰 PC방 선택인데 노멀존이면 귀환 후 PC방 이동부터 ⑤ 폰 순간이동 0개면 귀환해서 구매 ⑥ 사망 후 멈출 때는 마을로 돌아온 뒤 알림 ⑦ 버프 전에 HP 확인. 검토 뒤 릴리즈 (**사용자 지시 2026-12-29 "검토하고 릴리즈해"**) | DONE | CODEX | 폰 common·turnhunt·elfats, PC extension/src | 기준 hunt de3e7a5, PC 81bd65e · 턴사냥 0.114.10·ATS 매니저 0.68.8 hunt 7854a9a, PC 0.6.28 태그 63b2a7d · 배포함, 실게임 미검증 |

| TASK-066 | PC 턴사냥: 다른 PC에서도 쉽게 업데이트 (업데이트 파일 더블클릭, 새 버전 알림, 확장 다시 불러오기 버튼)와 릴리즈 (**사용자 지시 2026-12-29 "만들고 릴리즈해"**) | DONE | CODEX | 802c9f7 | PC 턴사냥 0.6.29 배포 완료. codex/pc-updater 802c9f7 · pc-manager-v0.6.29 · Actions 52467887183 성공. ZIP 크기와 SHA-256, manifest 0.6.29, 업데이트 파일 2개와 목록 100개 일치 확인. 다른 PC에서 업데이트 실행, 크롬 알림과 다시 불러오기, 실게임·태블릿은 미검증. |

| TASK-067 | 폰 턴사냥·폰 ATS 매니저: 다른 기기 접속 후 재접속할 때 같은 캐릭터인지 확인 (목록 전체를 본 뒤 하나만 선택, 들어간 뒤 레벨·경험치 비교, 다르면 입력 없이 알림 후 정지)와 릴리즈 (**사용자 지시 2026-12-29 "좋아 수정후 릴리즈해"**) | DONE | CLAUDE (CODEX에서 교대) | 7104d8b | 턴사냥 0.114.11·ATS 매니저 0.68.9 배포 (hunt 9507b53). 목록을 끝까지 본 뒤 하나만 선택, 들어간 뒤 레벨·경험치·단축칸 비교, 확인 전 입력 차단. Codex가 사용량 소진으로 중단해 95% 교대 규칙으로 Claude가 마무리하고 배포. 두 앱 시험 1210건 통과. 저장한 실제 화면으로 판독 확인, 새 버전 실게임은 미검증. |
| TASK-068 | 폰 턴사냥·폰 ATS 매니저: 재접속 켜고 끄기와 접속할 캐릭터 이름 설정, 서버와 로그에 남기지 않기, 릴리즈 (**사용자 지시 2026-12-29 "다하고 릴리즈까지해"**) | REVIEW | CLAUDE | claude/rejoin-name | 캐릭터 이름 설정과 이름으로 카드 찾기. 턴사냥 0.114.12·ATS 매니저 0.68.10 (hunt d9d229a). 이름은 noBackupFilesDir에만 저장, 로그·서버·공유 코드 금지. 접근성 방식은 태블릿에서 실패해 그림으로 찾는 b71d0b9로 바꿨고 태블릿에서 1번 성공. 턴사냥 0.114.13 (hunt e8f2cde), ATS 매니저 0.68.11 (hunt 9d5b6cf) 배포 완료. 공개 APK 두 개의 버전과 SHA-256 확인. 합친 코드 시험 ATS 매니저 680, 턴사냥 545건 통과. 폰 미검증. |
| TASK-069 | 폰 ATS 매니저: [이벤트] 탭과 '새해 버프' 켜기/끄기 (기본 꺼짐), 어스 다음에 기란 깃발 누르기, 릴리즈 (**사용자 지시 2026-12-30 "작업시작 릴리즈까지해"**) | DONE | CODEX | codex/new-year | ATS 매니저 0.69.0 (hunt db0a21d). 시험 688건 통과. 태블릿 시험 2회: 기란 이동과 깃발 효과 확인, 채팅이 늦어 "못 받음"으로 잘못 기록. 기란에서 한 번 누르고 확인 없이 진행하게 바꿔 0.69.1 배포 (hunt 275cce5, 683건 통과). 태블릿에서 정상 확인 |
| TASK-070 | 폰 ATS 매니저·폰 턴사냥: 사냥 설정과 퀵설정을 6칸(사냥터 선택, 사냥 준비, 사냥 중, 귀환 조건, 문제 생겼을 때, 종료·알림)과 고급으로 정리, 초 단위 표시, 키 없음 경고, 이벤트 탭을 사냥 준비로, 턴사냥 [턴스킬 초기화] 한 번에, 릴리즈 (**사용자 지시 2026-12-30 "작업시작하고 릴리즈까지해", "전부 작업해 릴리즈까지하고"**) | DONE | CODEX | codex/hunt-settings | ATS 매니저 0.70.0·턴사냥 0.115.0 배포 (hunt 900e8d6). 코드와 시험은 Codex 작성, Claude가 검토하며 작은 부분을 고치고 배포. 시험 ATS 매니저 697, 턴사냥 557건 통과. 공개 APK 확인. 폰, 태블릿, 실게임 미검증. |

| TASK-071 | PC 턴사냥: 사냥 설정을 6칸과 고급으로 다시 배치, 퀵 설정 없애고 사냥 중에도 바로 변경, 버튼 활성·비활성과 켜짐·꺼짐 구분, 탭 아래쪽, 릴리즈 (**사용자 지시 2026-12-30 "전부 작업해 릴리즈까지하고"**) | REVIEW | CODEX | extension/src, static, tests | codex/pc-live-settings 3e8e6ef, 태그 pc-manager-v0.6.30. Codex 작성, Claude 검토·수정·시험·업로드. 단위 656, 가짜 게임 사냥 38가지, 연결 16가지, 패널 시험 통과. 실제 크롬과 실게임 미검증 |

| TASK-072 | 폰 ATS 매니저·폰 턴사냥: 소모품 칸 확인. 시작 전 빈 칸은 0개로 보고 구매, 확실히 다른 아이템이면 사기 전에 정지. 구매 뒤 아이콘과 개수를 함께 보고 비어 있거나 다른 아이템이면 알림 후 마을에서 정지, 다시 시작해도 그 칸이 그대로 비어 있으면 또 사지 않음. 릴리즈 (**사용자 지시 2026-12-30 "작업시작 하고 릴리즈까지해"**). PC판은 다른 작업 | REVIEW | CODEX | common SlotReader·HunterBase·PrefsBase, elfats·turnhunt Hunter | ATS 매니저 0.71.0·턴사냥 0.116.0 배포 완료 (hunt 519a8b5, 코드 92c695d). Codex 작성, Claude 검토·수정·업로드. 시험 716·581건 통과. 실기기·실게임 미검증 |

| TASK-073 | PC 턴사냥: 소모품 칸(순간이동·귀환·축순) 아이콘 확인. 시작 전 빈 칸은 구매, 확실히 다른 아이템은 사기 전에 정지, 애매하면 사지 않고 알림만. 구매 후 아이콘과 개수를 확인하고 안 보이면 마을에서 정지. 다시 시작할 때 칸이 그대로 비어 있으면 사지 않고 정지. 릴리즈 (**사용자 지시 2026-12-30 "턴사냥 pc도마찬가지야 작업시작 하고 릴리즈까지해"**) | REVIEW | CLAUDE (CODEX에서 교대) | extension/src, static/reader, tests | codex/pc-slot-icon 313839f, 태그 pc-manager-v0.6.31. Codex가 쓰다가 사용량 소진으로 중단해 95% 교대 규칙으로 Claude가 마무리·시험·업로드. 단위 671, 가짜 게임 사냥 40가지, 연결 16가지, 패널 시험 통과. 저장된 화면 36장(세 화질)에서 축순·귀환·순간이동 판독 확인. 실게임 미검증 |
| TASK-074 | 두 폰 앱과 PC 턴사냥: '공간의 일그러짐' 포탈은 비어 있는 모서리부터 누르기, 릴리즈 (**사용자 지시 2026-12-30 "둘다적용하고 릴리즈해"**) | REVIEW | CLAUDE (CODEX에서 교대) | PortalEntry.kt, VisionBase.kt, Hunter.kt, extension/src/core | hunt f770b91 (ATS 매니저 0.72.0, 턴사냥 0.117.0), claude/pc-portal-corner 2a05e59 (PC 0.6.32). 자동 시험 통과, 실게임 미검증 |
| TASK-075 | PC 턴사냥: 원드라이브 폴더에서 update.cmd가 멈추는 버그 수정, 멈춘 이유와 할 일을 크게 표시, 릴리즈 (**사용자 지시 2026-12-30 "고쳐서 릴리즈해"**) | DONE | CLAUDE 작성, CODEX 검토·릴리즈 | extension/static/update.*, extension/tests/update.ps1 | claude/pc-update-onedrive 23fd176, 태그 pc-manager-v0.6.33. 단위 675건, 업데이트 시험 31건 통과. 실제 원드라이브 폴더에서 0.6.32 → 0.6.33 확인. 사용자의 다른 PC는 미검증 |

| TASK-076 | 폰 ATS 매니저: 소울+힐 세트 뒤 n초 + 1초(최대 3초) 동안 HP 기준 텔을 10%p 낮춰 보기, 1초 급감 감지 쉬기 0.5초 → 0.8초, 릴리즈 (**사용자 지시 2026-12-31 "릴리즈까지해"**) | REVIEW | CODEX | common DangerTele·HunterBase, elfats Hunter·ComboRules·SoulHeal | codex/soul-heal ee0bd27, ATS 매니저 0.72.1 배포 (hunt 8b245c8). Codex 작성, Claude 검토·시험·업로드. 시험 726·591건 통과. 턴사냥은 배포 안 함. 실게임 미검증 |
| TASK-077 | 토큰 절약: 명령 결과 8,000자 제한, 묶음 작업과 모델 규칙(docs/TOKEN_POLICY.md), 폰 앱 빌드의 시험용 파일 내려받기 자동 재시도와 보관 (**사용자 지시 2026-12-31 "2~4번"**) | DONE | CLAUDE | | claude/ci-retry 3bfa7f0 (hunt 8b245c8에서 시작, 앱 코드 그대로) · hunt 병합, 두 앱 GitHub 빌드 성공 (턴사냥 258, ATS 249), 배포 안 함. 실제로 끊겼을 때의 재시도는 GitHub에서 미검증. 다음 폰 앱 작업은 hunt 3bfa7f0에서 시작 |
| TASK-078 | PC 턴사냥: 시작 위치를 못 읽으면 말하는 두루마리로 오렌 이동, ATS가 꺼진 채 귀환 실패 시 오렌 이동 1회, 멈출 때 ATS 꺼짐 알림, 조용히 멈추던 경우 알림 (**사용자 지시 2026-12-31 "릴리즈까지"**) | REVIEW | CODEX | extension cycle·ats_off·stop_why·background·panel | codex/pc-ats-off abd9afe, PC 턴사냥 0.6.34 배포. Codex 작성, Claude 검토·업로드. 시험 699건 통과, 7건 건너뜀. 실게임 미검증 |
| TASK-079 | PC 턴사냥: 방 대여 2번 제한 삭제, 방 대여가 안 되면 ESC로 창을 닫고 준비부터 다시, 한 바퀴 못 돌고 또 막히면 알림 뒤 정지 (**사용자 지시 2026-12-31 "작업 시작", 만들기와 시험까지**) | REVIEW | CODEX | extension cycle·inn_route·stop_why | codex/pc-rent-retry b434ad4, PC 턴사냥 0.6.35 배포. Codex 작성, Claude 검토. 단위 726건 통과, 7건 건너뜀. 실게임 미검증 |
| TASK-080 | PC 턴사냥: 순간이동 개수를 다시 보려는 채팅창 클릭 자리가 가려지면 멈추지 않고 구매만 건너뛰기, 0.6.35 릴리즈 (**사용자 지시 2026-12-31 "둘다릴리즈까지"**) | REVIEW | CODEX | extension supply | codex/pc-rent-retry 16df521, 태그 pc-manager-v0.6.35. Codex 작성, Claude 검토·업로드. 시험 732건 통과, 7건 건너뜀. 실게임 미검증 |
| TASK-081 | PC 턴사냥: 사냥 기록 팝업 키우기, 사냥터별 효율 (**사용자 지시 2027-01-01**, 만들기와 시험까지, 릴리즈 지시 없음) | REVIEW | CODEX | extension report·round_log·cycle·report_view·panel.css | codex/pc-report-place 87d66a1, 태그 pc-manager-v0.6.36, PC 턴사냥 0.6.36 배포 (사용자 지시 2027-01-01 "릴리즈까지해"). 판마다 사냥터 저장, 사냥터별 경험치·턴성공률·시간당 표시. Codex 작성, Claude 검토. 시험 801건 통과, 7건 건너뜀. 실게임 미검증 |
| TASK-082 | PC 턴사냥: 사냥 뒤 엠틱 회복 시간을 그 판에 넣어 시간당 경험치 계산 (**사용자 지시 2027-01-01**, 만들기와 시험까지, 릴리즈 지시 없음) | REVIEW | CODEX | extension cycle·report·round_log·background·report_view | codex/pc-report-rest b95fead, 태그 pc-manager-v0.6.37, PC 턴사냥 0.6.37 배포 (사용자 지시 2027-01-01 "릴리즈까지해"). 시간당 = 경험치 ÷ (사냥 + 회복), 10판부터 표준편차 2배로 회복 시간 보정. 시험 통과, 실게임 미검증 |
| TASK-083 | PC 턴사냥: 턴 언데드를 사정거리 1~3배 선택(기본 3배)과 설정 안 그림 표시 (**사용자 지시 2027-01-01**, 만들기와 시험까지, 릴리즈 지시 없음, 게임 캡처 안 씀) | DONE | CODEX | extension undead_range·settings_view·panel.css | codex/pc-undead-range, ff60376 푸시, 단위 745건·패널·사냥 흐름 a~f 통과, 실제 크롬 미검증, ff60376까지 0.6.37에 합쳐 배포(b95fead) (설명 줄바꿈 한 줄은 Claude가 고침) |
| TASK-084 | 폰 턴사냥: 턴 언데드 사정거리 1~3배 선택, 기본 3배, 그림 없음 (**사용자 지시 2027-01-01**, 만들기와 시험까지, 릴리즈 지시 없음) | DONE | CODEX | turnhunt UndeadEye·Hunter·Prefs·App·TurnHuntPage | codex/phone-undead-range, c4d69f2 로컬만, TASK-085로 대체되어 내지 않음 |
| TASK-085 | PC·폰 턴사냥: 턴 언데드를 탐지 없이 내 주위 8방향 돌리기로 변경, 1·2범위(기본 1), 0.3~1초(기본 0.5초), 탐지와 그림 폐기 (**사용자 지시 2027-01-01 "좋아 기존에있던거를 지금알고리즘으로바꾸고 이미지도 폐기", "릴리즈까지해"**, PC와 폰 턴사냥 릴리즈 포함) | DONE | CODEX | extension undead_*·cycle·settings, turnhunt UndeadEye·Hunter·Prefs·App·TurnHuntPage | PC 0.6.38 (8d8d528, codex/pc-undead-spin), 턴사냥 0.118.0 (hunt b624367) 배포, 실게임 미검증 |
| TASK-086 | PC 턴사냥: 사냥 기록 창 실시간 갱신과 '지금 판' 칸 (**사용자 지시 2027-01-01 "좋아 릴리즈까지해"**, 릴리즈 포함) | DONE | CLAUDE | extension report_view·cycle(읽기만)·background·protocol·panel.css | claude/pc-report-live 56f1758, 태그 pc-manager-v0.6.39, PC 턴사냥 0.6.39 배포. 단위 745건, 사냥 흐름 46건, 패널, 일반 흐름 16건 통과. 실게임 미검증. 다음 PC 작업은 56f1758에서 시작. Codex 사용량이 다 차서 95% 교대로 Claude가 작성 |
| TASK-087 | 세 앱 배고프면 고기 19개 사서 먹기(기본 꺼짐), PC·폰 턴사냥 입장 직후 첫 텔 0.5초 안 (**사용자 지시 2027-01-01 "같이 작업하고 같이 릴리즈까지해", "배고프면고기먹는건 모든앱 pc포함"**, 릴리즈 포함) | DONE | CODEX, CLAUDE | extension cycle·meat·shop, common Meat·MeatTip·HunterBase, turnhunt·elfats Hunter | codex/pc-meat 417a701, codex/phone-meat d4f0a06 |
| TASK-088 | PC 턴사냥: 주문서가 1개면 숫자가 안 나오는 것을 반영해 출발 막힘 수정, [다시 불러오기] 막힘 수정, 날빠·마물 통계 (**사용자 지시 2027-01-01 "1.1개이상은 숫자안나오는거 인지하고 작업하고 릴리즈까지해", "모아둔거 전부작업해"**, 릴리즈 포함) | DONE | CODEX (코드·시험), CLAUDE (검토·업로드) | extension turn_slots·supply·updates·background·report | codex/pc-batch 3c33f71 (pc-manager-v0.6.41) |
| TASK-089 | 폰 턴사냥: 날빠·마물 통계 (**사용자 지시 2027-01-01 "모아둔거 전부작업해"**, 릴리즈 포함) | DONE | CODEX (코드·시험), CLAUDE (검토·업로드) | turnhunt Hunter, 사냥 기록 | codex/phone-pickup a80ffaa (hunt, 턴사냥 0.120.0) |
| TASK-090 | PC 턴사냥: 날빠·마물이 늘 0개인 채팅 위치 오류 수정 (**사용자 지시 2027-01-02 "고치고 릴리즈해"**, 릴리즈 포함) | DONE | CODEX (코드·시험), CLAUDE (검토·업로드) | extension scene_worker·pickup | codex/pc-chat-place |
| TASK-091 | 폰 턴사냥·ATS 매니저: 같은 채팅 위치 오류 수정 (**사용자 지시 2027-01-02 "고치고 릴리즈해"**, 릴리즈 포함) | DONE | CODEX (코드·시험), CLAUDE (검토·업로드) | common PickupReader·Cuts | codex/phone-chat-place |
| TASK-092 | 폰 턴사냥: 귀환·축순이 1개면 숫자가 없어 보충 구매를 건너뛰는 문제 수정 (**사용자 지시 2027-01-02 "같이고쳐"**, 릴리즈 포함) | DONE | CODEX (코드·시험), CLAUDE (검토·업로드) | turnhunt Hunter, common 칸 판독 | codex/phone-chat-place |
| TASK-093 | 폰 ATS 매니저: 소울로 깎인 HP를 공격으로 보고 텔레포트하는 문제, 소울 뒤 최대 4초 급감 기준 20% (**사용자 지시 2027-01-02 "다같이고쳐"**, 릴리즈 포함) | DONE | CODEX (코드·시험), CLAUDE (검토·업로드) | common DangerTele·HunterBase | codex/phone-chat-place |
| TASK-094 | PC 매니저: 퍼플온 한 탭의 두 게임 화면을 따로 사냥, 위험 누르기 우선, 1번·2번 설정과 로그 나란히 (**사용자 지시 2027-01-02 "다만들어보자"**, 릴리즈 제외) | REVIEW | CLAUDE (95% 교대로 코드·시험), CODEX (검토) | extension background·page_reader·video_world·guard·panel | codex/pc-two-screens |
| TASK-095 | PC 매니저에 PC ATS 매니저 합치기, 화면마다 턴사냥·ATS 매니저 고르기, 다섯 조합. 고기 먹기는 ATS에 넣지 않음 (**사용자 지시 2027-01-02 "다만들어보자"**, 2027-01-02 "릴리즈해"). 시험 5 = af36b75(CLAUDE), 시험 6 = bdf01a2(CODEX), 시험 9 = 3221707(CLAUDE), 구매 포커스 수정 3fdc181·e9a295c, **0.7.0 배포 완료** 37f9d4e. 구매와 시험 9 수정은 실게임 미검증 | DONE | CODEX (코드), CLAUDE (검토) | extension 전체 | codex/pc-two-screens |
| TASK-096 | PC 매니저: 여관에서 오라클로 갈 때 되풀이하던 것 수정 (**사용자 지시 2027-01-02 "여관에서 사냥터가는게 이상해"**, 릴리즈 제외). 48e61d2, 실게임 미검증 | REVIEW | CODEX (코드), CLAUDE (검토) | pc_route, supply, turn_slots | codex/pc-two-screens |
| TASK-097 | PC 매니저: 구매 뒤 열린 퍼플온 채팅칸이 화면을 덮어 멈추는 것 수정, 0.7.0에도 있음 (**사용자 지시 2027-01-02 "디버그다시해봐"**, 릴리즈 제외). ec3bbaf, 49efc17, 실게임 미검증 | REVIEW | CODEX (코드), CLAUDE (검토) | hunt_retry, hunt_runner, lane, purple_chat, shop | codex/pc-two-screens |
| TASK-098 | PC 매니저: 두 화면에서 긴급 귀환 > 포탈 이동 > 위험 텔 순서, 판독 지연과 탭 확인 정지 수정 (**사용자 지시 2027-01-03 "포탈들어가는속도가 … 긴급귀환 > 축순타고 포탈진입속도 > 위험텔"**, 릴리즈 제외). 80ed1e3, 실게임 미검증 | REVIEW | CODEX (코드), CLAUDE (검토) | input_arbiter, scene_schedule, scene_worker, turn_slots, cycle | codex/pc-two-screens |

다음에 쓸 번호: TASK-099, BUG-011
