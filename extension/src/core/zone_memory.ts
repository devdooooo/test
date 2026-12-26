import type { Look, Zone } from "./eyes.ts";
import { TOWNS } from "./place.ts";
import type { Found, Place } from "./place.ts";

const HOLD = 2000;

export class ZoneMemory {
    private last: Zone = "UNKNOWN";
    private last_at = -Infinity;
    private town_at = -Infinity;
    private town_combat = false;
    private place: Place | null = null;
    private other_place = false;

    finish(
        look: Look,
        name: Found | null | undefined,
        other = false
    ): Look {
        const at = look.at;

        // 읽지 않은 화면에서는 직전 이름만 이어 쓴다.
        if (name !== undefined) {
            this.place = name?.place ?? null;
            this.other_place = other;
        }

        if (name) {
            this.town_at = TOWNS.has(name.place) ? at : -Infinity;
        }

        const town = at - this.town_at < HOLD;
        let observed = look.zone;

        if (name && (observed === "UNKNOWN"
            || (observed === "NORMAL" && name.zone !== "NORMAL"))) {
            observed = name.zone;
        }

        const zone_seen = observed !== "UNKNOWN";

        if (zone_seen) {
            if (observed === "COMBAT" && town) {
                this.last = "SAFE";
                this.town_combat = name?.zone !== "SAFE";
            } else {
                this.last = observed;
                this.town_combat = false;
            }

            this.last_at = at;
        }

        const held = at - this.last_at < HOLD;

        return {
            ...look,
            zone: held ? this.last : "UNKNOWN",
            zone_seen,
            town_combat: held && this.town_combat,
            place: this.place,
            other_place: this.other_place
        };
    }
}
