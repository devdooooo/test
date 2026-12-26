import model from "../../static/reader/undead.f16";

import type { UndeadSpot } from "../core/eyes.ts";
import type { Raster } from "../core/pixels.ts";
import { spots } from "../core/undead_net.ts";
import { UndeadGl } from "./undead_gl.ts";

// 폰과 같은 학습 모델로 언데드를 찾는다. GPU를 못 쓰면 null을 돌려준다.
export class UndeadModel {
    private net: UndeadGl | null | undefined;

    async read(image: Raster): Promise<UndeadSpot[] | null> {
        if (this.net === undefined) {
            try {
                this.net = UndeadGl.create(model);
            } catch {
                this.net = null;
            }
        }

        if (!this.net) {
            return null;
        }

        let map: Awaited<ReturnType<UndeadGl["run"]>>;

        try {
            map = await this.net.run(image);
        } catch {
            this.close();
            return null;
        }

        if (!map) {
            // GPU가 실패하면 모델이 스스로 닫혀 그 뒤에는 그림 비교로 계속한다.
            return null;
        }

        return spots(map.p, map.cols).map((spot) => ({
            x: spot.x, y: spot.y, score: spot.prob
        }));
    }

    close(): void {
        this.net?.dispose();
        this.net = null;
    }
}
