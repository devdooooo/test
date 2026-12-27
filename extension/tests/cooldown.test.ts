import test from "node:test";
import assert from "node:assert/strict";
import { CooldownRate, cooldown } from "../src/core/cooldown.ts";
import { report_summary } from "../src/core/report.ts";
import { UndeadHunt } from "../src/core/undead_hunt.ts";
import type { Look } from "../src/core/eyes.ts";

test("시작부터 돌아가는 쿨타임과 중복 프레임은 제외하고 경험치 상승은 한 번만 센다", () => {
    const r = new CooldownRate();
    const xp = (pct: number) => ({ level: 40, pct });
    r.observe(0, true, xp(9));
    r.observe(200, false, xp(10));
    assert.equal(r.total(200), null);
    r.observe(400, true, xp(10));
    r.observe(600, true, xp(10.1));
    r.observe(800, true, xp(10.2));
    r.observe(1000, false, xp(10.2));
    r.observe(1200, true, xp(10.2));
    r.observe(1400, false, xp(10.2));
    r.observe(1600, true, null);
    r.observe(1800, false, null);
    const row = r.total(Date.now())!;
    assert.deepEqual([row.tries, row.hit, row.miss], [3,1,1]);
    const summary = report_summary([], row.end, [row, {...row, cooldown: false, hit: 3, miss: 0}]);
    assert.equal(summary.split("턴성공률 : 50%").length, 5);
});

test("아이콘을 잃은 뒤 이어진 경험치 상승은 제외하고 레벨업은 성공 처리", () => {
    const r = new CooldownRate();
    r.observe(0, false, { level: 40, pct: 99.9 });
    r.observe(200, true, { level: 41, pct: 0.1 });
    r.observe(500, false, { level: 41, pct: 0.1 });
    r.observe(2000, true, { level: 41, pct: 0.2 });
    assert.equal(r.total(2000)?.tries, 1);
    assert.equal(r.total(2000)?.hit, 1);
    assert.equal(cooldown({width:1440,height:1080,channels:4,data:new Uint8ClampedArray(1440*1080*4)}),null);
});

test("ATS 자동 시전은 MP가 그대로여도 쿨타임으로만 집계", async () => {
    let t=0, active=false, pct=10;
    const no = async (): Promise<never> => { throw Error("입력 금지"); };
    const hunt = new UndeadHunt({
        useCooldown:true, now:()=>t, gap:()=>1000, enabled:()=>false, due:()=>false,
        passive:async()=>({cooldown:active, exp:{level:40,pct}, light:[]}),
        read:no, prepare:no, pause:no, find:no, press:no, click:no
    });
    for (const running of [false,false,true,true,false]) {
        active=running;
        if (t===600) pct+=0.01;
        await hunt.observe_ats({ hp:100, mp:t===0?100:95, zone:"COMBAT", ats:true } as Look);
        t+=200;
    }
    const result=hunt.finish(t)!;
    assert.equal(result.tries,1);
    assert.equal(result.hit,1);
});
