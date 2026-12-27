import type { Raster } from "./pixels.ts";
import type { Exp, UndeadTotal } from "./report.ts";
import { exp_gain } from "./report.ts";

// 중앙 숫자와 무관하게 턴 언데드의 바깥 화살표부터 확인한다.
const ring = Array.from("4221113456332322232357f422244268beefc0244bb110afe5034d301ad11014ba612115c2223ed12224812233eb3231d2c2356a4b364553558c0219dfe47ad601238ff89851122221c6011222322322022223332", c => parseInt(c, 16));

export function cooldown(image: Raster): boolean | null {
    if (image.width !== 1440 || image.height !== 1080) return null;
    function gray(x: number, y: number) {
        const k = (y*1440 + x)*image.channels;
        return (image.data[k]!*77 + image.data[k+1]!*150 + image.data[k+2]!*29) >> 8;
    }
    let best = 0.68, cx = 0, cy = 0;
    for (let slot = 0; slot < 8; slot++) {
        for (let dy = -5; dy <= 5; dy++) for (let dx = -5; dx <= 5; dx++) {
            const x = 1167 + slot%4*76 + dx, y = 902 + (slot < 4 ? 0 : 74) + dy;
            let n=0, a=0, b=0, aa=0, bb=0, ab=0;
            for (let i=0; i<169; i++) {
                const u = i%13*4-24, v = Math.floor(i/13)*4-24;
                if (Math.abs(u)<=8 && Math.abs(v)<=8) continue;
                const t=ring[i]!, p=x+u, q=y+v;
                const g=gray(p,q)+gray(p+1,q)+gray(p,q+1)+gray(p+1,q+1);
                n++; a+=t; b+=g; aa+=t*t; bb+=g*g; ab+=t*g;
            }
            const score=(ab-a*b/n)/Math.sqrt((aa-a*a/n)*(bb-b*b/n));
            if (score>best) { best=score; cx=x; cy=y; }
        }
    }
    if (!cx) return null;
    let ink = 0;
    for (let y=cy-6; y<cy+6; y++) for (let x=cx-6; x<cx+6; x++) {
        if (gray(x,y)>120) ink++;
    }
    return ink >= 18 ? true : ink <= 5 ? false : null;
}

export class CooldownRate {
    private prior: boolean | null = null;
    private previous: Exp | null = null;
    private base: Exp | null = null;
    private at = -Infinity;
    private tries = 0;
    private hit = 0;
    private miss = 0;

    observe(at: number, active: boolean | null, exp: Exp | null): void {
        if (at - this.at > 1000) this.resetEdge();
        if (active === null) return;
        this.at = at;
        if (active && this.prior === false) {
            this.tries++;
            this.base = this.previous;
        }
        if (this.base && exp) {
            const gain = exp_gain(this.base, exp);
            if (gain !== null && gain > 0) {
                this.hit++;
                this.base = null;
            } else if (!active && gain === 0) this.miss++;
        }
        if (!active) this.base = null;
        this.previous = exp;
        this.prior = active;
    }

    resetEdge(): void {
        this.prior = null;
        this.previous = this.base = null;
    }

    total(end: number): UndeadTotal | null {
        const { tries, hit, miss } = this;
        return tries ? { end, tries, hit, miss, up: hit, same: miss, cooldown: true } : null;
    }
}
