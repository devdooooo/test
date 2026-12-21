# 두두 턴사냥 (TurnHunt)

리니지 클래식 + 폰 퍼플(가로)용 ATS 턴사냥 안드로이드 앱.

턴: MP 가득 → 순간이동(북마크 첫 줄) → 공간의 일그러짐 → 버림받은 자들의 땅 입장 → ATS 사냥 →
MP 부족·HP 위험 → 여관열쇠 → 마나 세트·메디테이션 → 인트 세트·버프 → 반복.
여관열쇠가 없으면 귀환 → 말하는 두루마리(말섬 여관) → 구매 1~5 → 여관열쇠.

- 화면 감지(MediaProjection): MP·HP바, 우하단 존 글자 색(Safety/Normal/Combat), ATS 빨간 아이콘
- 터치(접근성 dispatchGesture): 위치는 화면 비율로 저장, 플로팅 바 [위치]에서 끌어서 지정
- 빌드: `turnhunt` 브랜치 push → GitHub Actions. 커밋 메시지에 `[release]`가 있을 때만 `turnhunt-latest` 릴리즈
- 날빠판매 ON: 날빠·마물의 기운을 오렌 비우스에서 판매

