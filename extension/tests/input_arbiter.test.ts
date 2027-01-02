import test from "node:test";
import assert from "node:assert/strict";
import { InputArbiter, TURN_LIMIT_MS } from "../src/core/input_arbiter.ts";

const timer = (ms: number, action: () => void) => {
    const id = setTimeout(action, ms);
    return () => clearTimeout(id);
};
const calm = { urgent: () => false, hp: () => null };
const danger = (hp: number | null) => ({ urgent: () => true, hp: () => hp });
const tick = () => new Promise((resolve) => setImmediate(resolve));

function gate() {
    let open!: () => void;
    const wait = new Promise<void>((resolve) => { open = resolve; });
    return { wait, open };
}

test("비어 있으면 기다림 없이 바로 시작한다", async () => {
    const a = new InputArbiter(timer);
    let started = false;
    const task = a.run(1, calm, async () => { started = true; return 7; });
    assert.equal(started, true);
    assert.equal(a.holds(1), true);
    assert.equal(await task, 7);
    assert.equal(a.holds(1), false);
});

test("두 화면의 누르기는 겹치지 않고 급한 것과 HP 낮은 쪽이 먼저다", async () => {
    const a = new InputArbiter(timer);
    const g = gate();
    const order: string[] = [];
    let inside = 0;

    const add = (name: string, owner: number, info: typeof calm) =>
        a.run(owner, info, async () => {
            assert.equal(++inside, 1);
            order.push(name);
            await tick();
            inside--;
        });

    const first = a.run(1, calm, async () => { inside++; await g.wait; inside--; });
    const rest = [
        add("보통1", 1, calm), add("보통2", 2, calm),
        add("위험50", 1, danger(50)), add("위험20", 2, danger(20)),
        add("위험모름", 1, danger(null))
    ];
    g.open();
    await Promise.all([first, ...rest]);
    assert.deepEqual(order, ["위험20", "위험50", "위험모름", "보통2", "보통1"]);
});

test("급하지 않으면 두 화면이 번갈아 누른다", async () => {
    const a = new InputArbiter(timer);
    const g = gate();
    const order: number[] = [];
    const first = a.run(1, calm, () => g.wait);
    const rest = [1, 1, 1, 2, 2].map((n) =>
        a.run(n, calm, async () => { order.push(n); }));
    g.open();
    await Promise.all([first, ...rest]);
    assert.deepEqual(order, [2, 1, 2, 1, 1]);
});

test("기다리는 동안 급해지면 앞으로 온다", async () => {
    const a = new InputArbiter(timer);
    const g = gate();
    const order: number[] = [];
    let urgent = false;
    const first = a.run(1, calm, () => g.wait);
    const rest = [
        a.run(2, calm, async () => { order.push(2); }),
        a.run(1, { urgent: () => urgent, hp: () => 30 }, async () => { order.push(1); })
    ];
    urgent = true;
    g.open();
    await Promise.all([first, ...rest]);
    assert.deepEqual(order, [1, 2]);
});

test("취소하면 기다리던 누르기만 빠지고 다른 화면은 이어진다", async () => {
    const a = new InputArbiter(timer);
    const g = gate();
    let pressed = false;
    const first = a.run(2, calm, () => g.wait);
    const gone = a.run(1, calm, async () => { pressed = true; });
    const stay = a.run(2, calm, async () => 3);
    a.cancel(1);
    await assert.rejects(gone, /취소/);
    g.open();
    await first;
    assert.equal(await stay, 3);
    assert.equal(pressed, false);
});

test("오류와 시간 초과 뒤에도 다음 화면이 누른다", async () => {
    let expire = () => {};
    const a = new InputArbiter((ms, action) => {
        assert.equal(ms, TURN_LIMIT_MS);
        expire = action;
        return () => undefined;
    });
    await assert.rejects(a.run(1, calm, async () => { throw new Error("실패"); }));
    const g = gate();
    const stuck = a.run(1, calm, () => g.wait);
    let second = false;
    const other = a.run(2, calm, async () => { second = true; await g.wait; });
    assert.equal(second, false);
    expire();
    assert.equal(second, true);
    assert.equal(a.holds(1), false);
    g.open();
    await Promise.all([stuck, other]);
});

const level = (n: 0 | 1 | 2 | 3, hp = 90) => ({
    priority: () => n, urgent: () => n === 0 || n === 2, hp: () => hp
});

test("긴급 귀환, 포탈, 위험 텔, 일반 순이며 두 포탈은 번갈아 누른다", async () => {
    const a = new InputArbiter(timer);
    const order: string[] = [];
    const g = gate();
    const add = (id: number, n: 0 | 1 | 2 | 3, hp: number) =>
        a.run(id, level(n, hp), async () => { order.push([id, n, hp].join("/")); });
    const all = [a.run(1, calm, () => g.wait), add(2, 3, 1), add(1, 2, 50),
        add(2, 2, 40), add(1, 1, 60), add(1, 1, 60), add(2, 1, 90),
        add(1, 0, 30), add(2, 0, 20)];
    g.open();
    await Promise.all(all);
    assert.deepEqual(order, ["2/0/20", "1/0/30", "2/1/90", "1/1/60", "1/1/60",
        "2/2/40", "1/2/50", "2/3/1"]);
});

test("포탈 입력 한 번을 기다린 위험 텔은 600ms부터 다음 포탈보다 먼저", async () => {
    for (const ms of [599, 600]) {
        let now = 0;
        const a = new InputArbiter(timer, () => now);
        const order: number[] = [];
        const g = gate();
        const all = [a.run(1, level(1), () => g.wait),
            a.run(2, level(2), async () => order.push(2)),
            a.run(1, level(1), async () => order.push(1))];
        now = ms;
        g.open();
        await Promise.all(all);
        assert.deepEqual(order, ms === 599 ? [1, 2] : [2, 1]);
    }
});
