# 두두 요정사냥 (ElfATS)

리니지 클래식 + 폰 퍼플(가로)용 **요정 ATS 완전 자동** 안드로이드 앱. 두두 턴사냥(turnhunt 브랜치)을 바탕으로 만듦.

사이클: 축순(##버땅12시) 또는 PC방 오라클 → 공간의 일그러짐 입장 → ATS 사냥 → 귀환(MP 부족·HP 위험·사냥 시간) → 여관열쇠 → 마을 정리(판매·구매) → 반복

- 사냥 중: 소울·힐 MP 관리(주기 힐 포함), 맞으면 텔레포트, 몬스터 회피(학습 모델 — 준비 중), 디버프 해결(아이콘 — 준비 중)
- 키맵: 퍼플 F1~F12·Alt+G·ATS·ESC 버튼을 이미지로 자동 서치 ([키찾기])
- 활동 기록(EventLog): 회피·구매·판매·입장·귀환·실패를 시간순으로, 플로팅 바 [기록]
- 리포트: 1회당·시간당·오늘·주간·월간 경험치 + 활동 횟수
- 몬스터 학습: 플로팅 바 [학습]으로 구울·에틴·다이어울프·해골 돌격병 × 공격·이동·정지 사진 수집 → zip 공유. 영상은 `tools/learn/extract_frames.py`
- 인증: 턴사냥과 같은 구글 시트 서버·차단 명단·서명 키 (기기코드는 앱마다 다름, 서버 요청에 `app=elfats`)
- 빌드: `elfats` 브랜치 push → GitHub Actions. 커밋 메시지에 `[release]`가 있을 때만 `elfats-latest` 릴리즈 (ElfATS.apk)
- 다운로드: https://github.com/devdooooo/test/releases/download/elfats-latest/ElfATS.apk
