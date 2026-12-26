import type { Eyes } from "../src/core/eyes.ts";

export const extra_eyes: Pick<Eyes,
    "shop_qty" | "unit_price" | "buy_total" | "exp" | "weight"
    | "shop_list" | "blue_potion" | "exp_recover" | "undead"
    | "crop_template"
> = {
    shop_qty: async () => null,
    unit_price: async () => null,
    buy_total: async () => null,
    exp: async () => null,
    weight: async () => null,
    shop_list: async () => null,
    blue_potion: async () => "UNKNOWN",
    exp_recover: async () => false,
    undead: async () => [],
    crop_template: async () => null
};
