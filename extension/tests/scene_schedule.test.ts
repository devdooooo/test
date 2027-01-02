import assert from "node:assert/strict";
import test from "node:test";
import { SceneSchedule } from "../src/ext/scene_schedule.ts";

test("포탈 조각이 연속 대기해도 다른 화면의 look은 200ms 안에 완료", async () => {
    const tasks: (() => void)[] = [];
    let time = 0;
    const schedule = new SceneSchedule(run => tasks.push(run), () => time);
    const portal = { level: 1 as const, expires: 20000, hp: 100, completed: 0 };
    const other = { level: 3 as const, expires: 0, hp: 50, completed: 0 };
    schedule.lanes.add(portal);
    schedule.lanes.add(other);
    assert.ok(schedule.lower(other));
    const work = async () => {
        for (let n = 0; n < 100; n++) {
            await schedule.wait(portal);
            time += 8;
        }
    };
    void work();
    let count = 0;
    const read = async () => {
        for (let i = 0; i < 4; i++) {
            await schedule.wait(other, true);
            time += 8;
        }
        assert.ok(time - other.completed <= 200);
        other.completed = time;
        count++;
    };
    let pending: Promise<void> | undefined;
    while (tasks.length) {
        if (!pending && time >= other.completed + 100) {
            pending = read();
        }
        tasks.shift()!();
        await Promise.resolve();
        if (pending && time === other.completed) {
            await pending;
            pending = undefined;
        }
    }
    await pending;
    assert.ok(count >= 4);
    time = 20000;
    assert.equal(schedule.lower(other), false);
});
