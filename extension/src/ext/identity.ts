import slotSheet from "../../static/reader/slot_icons.ppm";
import slotGlow from "../../static/reader/slot_glow.pgm";
import { SlotIdentity } from "../core/slot_identity.ts";
export const identity = new SlotIdentity(slotSheet, slotGlow);
