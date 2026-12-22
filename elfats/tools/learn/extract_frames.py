#!/usr/bin/env python3
"""
몬스터 학습용: 퍼플 화면 녹화 영상(mp4)에서 프레임을 뽑고, 움직이는 덩어리(몬스터 후보)를 잘라 냄.

  python3 extract_frames.py 영상.mp4 [출력폴더] [--every 0.5] [--crop 200]

출력:
  출력폴더/frames/000123.jpg   — every 초마다 한 장 (게임 화면 기준 2340 폭으로 맞춤)
  출력폴더/cands/000123_x_y.png — 앞뒤 프레임과 비교해 움직인 곳 주변을 crop×crop 으로 자른 후보 (160×160 저장)
  출력폴더/cands.csv           — 파일, 프레임, x, y, 움직임 넓이  (라벨 칸은 비워 둠: ghoul/ettin/direwolf/skeleton/none + attack/move/idle)

후보에 라벨을 붙이면 앱의 [학습] 사진과 같은 폴더 구조(<몬스터>/<동작>/*.png)로 합쳐 학습에 씀.
UI(HP·MP바, 채팅, 퍼플 버튼)는 게임 영역(기준 x 450~1890, y 0~850) 밖이라 잘라 낸 뒤 비교.
"""
import argparse
import csv
import os
import sys

import cv2
import numpy as np

BASE_W, BASE_H = 2340, 1080
GAME = (450, 0, 1890, 850)   # 기준 화면에서 게임 영역 (UI 제외)


def canon(frame):
    """실제 화면 → 기준 좌표(높이 1080, 게임 4:3 가운데) 로 맞춤"""
    h, w = frame.shape[:2]
    s = BASE_H / h
    gw = h * 4 / 3
    gx = (w - gw) / 2
    scaled = cv2.resize(frame, (round(w * s), BASE_H), interpolation=cv2.INTER_AREA)
    ox = round(450 - gx * s)
    out = np.zeros((BASE_H, max(BASE_W, ox + scaled.shape[1]), 3), np.uint8)
    x0 = max(0, -ox)
    out[:, max(0, ox):max(0, ox) + scaled.shape[1] - x0] = scaled[:, x0:]
    return out[:, :BASE_W]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("video")
    ap.add_argument("out", nargs="?", default="learn_out")
    ap.add_argument("--every", type=float, default=0.5, help="몇 초마다 한 장")
    ap.add_argument("--crop", type=int, default=200, help="자를 크기 (기준 화면 px)")
    ap.add_argument("--min-area", type=int, default=600, help="움직임 덩어리 최소 넓이")
    a = ap.parse_args()

    cap = cv2.VideoCapture(a.video)
    if not cap.isOpened():
        sys.exit(f"영상을 열 수 없어요: {a.video}")
    fps = cap.get(cv2.CAP_PROP_FPS) or 30
    step = max(1, round(fps * a.every))
    os.makedirs(f"{a.out}/frames", exist_ok=True)
    os.makedirs(f"{a.out}/cands", exist_ok=True)

    gx0, gy0, gx1, gy1 = GAME
    half = a.crop // 2
    prev = None
    rows = []
    idx = 0
    kept = 0
    while True:
        ok, fr = cap.read()
        if not ok:
            break
        if idx % step:
            idx += 1
            continue
        c = canon(fr)
        cv2.imwrite(f"{a.out}/frames/{idx:06d}.jpg", c, [cv2.IMWRITE_JPEG_QUALITY, 88])
        g = cv2.GaussianBlur(cv2.cvtColor(c[gy0:gy1, gx0:gx1], cv2.COLOR_BGR2GRAY), (5, 5), 0)
        if prev is not None:
            # 캐릭터가 화면 가운데에 고정이라 배경도 같이 움직임 → 차이가 큰 작은 덩어리만 (화면 전체가 바뀐 프레임은 건너뜀)
            d = cv2.absdiff(g, prev)
            _, m = cv2.threshold(d, 28, 255, cv2.THRESH_BINARY)
            if m.mean() < 255 * 0.35:
                m = cv2.morphologyEx(m, cv2.MORPH_CLOSE, np.ones((9, 9), np.uint8))
                n, _, stats, cents = cv2.connectedComponentsWithStats(m)
                for i in range(1, n):
                    area = stats[i, cv2.CC_STAT_AREA]
                    if area < a.min_area or area > 40000:
                        continue
                    cx, cy = int(cents[i][0]) + gx0, int(cents[i][1]) + gy0
                    # 화면 가운데(내 캐릭터)는 빼기
                    if abs(cx - 1170) < 60 and abs(cy - 470) < 90:
                        continue
                    x0 = min(max(cx - half, 0), BASE_W - a.crop)
                    y0 = min(max(cy - half, 0), BASE_H - a.crop)
                    crop = cv2.resize(c[y0:y0 + a.crop, x0:x0 + a.crop], (160, 160), interpolation=cv2.INTER_AREA)
                    name = f"{idx:06d}_{cx}_{cy}.png"
                    cv2.imwrite(f"{a.out}/cands/{name}", crop)
                    rows.append([name, idx, cx, cy, area, "", ""])
                    kept += 1
        prev = g
        idx += 1

    with open(f"{a.out}/cands.csv", "w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(["file", "frame", "x", "y", "area", "monster", "motion"])
        w.writerows(rows)
    print(f"프레임 {idx}개 중 {idx // step}장 저장, 후보 {kept}개 → {a.out}")


if __name__ == "__main__":
    main()
