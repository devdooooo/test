import test from "node:test";
import assert from "node:assert/strict";
import { UndeadRate, undead_glow } from "../src/core/undead_rate.ts";
import { read_undead, report_summary } from "../src/core/report.ts";

const point = { x: 100, y: 100 };
const frame = (glow: number, pct = 10) => ({ glow, exp: { level: 40, pct } });

test("대상 주변 150×160 안에서 앱과 같은 노란빛만 센다", () => {
    const data = new Uint8Array(200 * 200 * 4);
    for (const [x, y, blue] of [[25, 20, 99], [174, 179, 99], [175, 179, 99], [50, 50, 101]] as const) {
        data.set([151, 160, blue, 255], (y * 200 + x) * 4);
    }
    assert.equal(undead_glow({ data, channels: 4, width: 200, height: 200 }, point), 2);
});

test("빛과 경험치를 따로 세고 MP 감소가 확인된 경우만 실패로 센다", () => {
    const r = new UndeadRate();
    r.tap(0, point, 80, frame(149));
    r.look(250, 80, frame(150, 10.2));
    r.tap(1000, point, 80, frame(0));
    r.look(1600, 78, frame(149));
    r.tap(2000, point, 78, frame(0));
    r.look(2600, 77, frame(0));
    r.tap(3000, point, 77, frame(150));
    r.look(4200, 75, frame(160, 11));
    assert.deepEqual(r.total(4800, 5000), { end: 5000, tries: 4, hit: 1, miss: 1, up: 2, same: 1 });
});

test("순간이동, 미판독, 관찰 시간 초과, 경험치 급변 제외", () => {
    const r = new UndeadRate();
    r.tap(0, point, 80, null);
    r.look(700, 76, frame(200));
    r.tap(1000, point, 76, frame(0));
    r.close(1100);
    r.look(1300, 72, frame(200));
    r.tap(2000, point, 72, frame(0));
    r.look(3701, 68, frame(200));
    r.tap(4000, point, 68, frame(0));
    r.look(4500, 64, frame(150, 16));
    r.look(5201, 64, frame(150, 11));
    assert.deepEqual(r.total(6000, 7000), { end: 7000, tries: 4, hit: 1, miss: 0, up: 0, same: 0 });
});

test("경험치 기록이 없어도 오늘 및 최근 7일의 판정 가능한 시도만 합산한다", () => {
    const now = new Date(2026, 11, 27, 12).getTime();
    const one = { end: now, tries: 4, hit: 1, miss: 1, up: 0, same: 0 };
    const rows = read_undead([one, { ...one, hit: 5 }, null,
        { ...one, end: now - 6 * 86400000, hit: 2, miss: 0 },
        { ...one, end: now - 7 * 86400000 }]);
    assert.equal(rows.length, 3);
    const text = report_summary([], now, rows);
    assert.match(text, /일간 .*\n  턴성공률 : 50%/);
    assert.match(text, /7일\)\n  턴성공률 : 75%/);
    assert.match(report_summary([], now, [{ ...one, hit: 0, miss: 0 }]), /판정 자료 없음/);
    assert.doesNotMatch(report_summary([], now, []), /턴 언데드/);
});

test("최근 회차, 60분, 오늘, 7일의 성공률을 각 구역에 표시한다", () => {
    const now = new Date(2026, 11, 27, 12).getTime();
    const list = [{ end: now, turn_ms: 60000, hunt_ms: 30000, gain: 1 }];
    const rows = [0, 30, 120, 1440].map((minutes, i) => ({
        end: now - minutes * 60000, tries: 2, hit: i ? 0 : 1, miss: i ? 1 : 0, up: 0, same: 0
    }));
    const text = report_summary(list, now, rows);
    assert.deepEqual([...text.matchAll(/턴성공률 : (\d+)%/g)].map(m => m[1]), ["100", "50", "33", "25"]);
    assert.equal(report_summary(list, now).split("턴성공률 : 판정 자료 없음").length, 5);
});
