import {
    is_user_template_name, USER_TEMPLATE_NAMES
} from "./eyes.ts";
import type {
    UserTemplate, UserTemplateName, UserTemplates
} from "./eyes.ts";
import type { Gray } from "./pixels.ts";

function record(value: unknown): value is Record<string, unknown> {
    if (typeof value !== "object" || value === null || Array.isArray(value)) {
        return false;
    }

    const proto = Object.getPrototypeOf(value);
    return proto === Object.prototype || proto === null;
}

export function valid_template(
    value: unknown,
    size?: Pick<Gray, "w" | "h">
): value is UserTemplate {
    if (!record(value)
        || Object.keys(value).length !== 3
        || !Object.hasOwn(value, "w")
        || !Object.hasOwn(value, "h")
        || !Object.hasOwn(value, "v")
        || typeof value.w !== "number"
        || typeof value.h !== "number"
        || !Number.isSafeInteger(value.w)
        || !Number.isSafeInteger(value.h)
        || value.w < 1 || value.w > 1440
        || value.h < 1 || value.h > 1080
        || (size && (size.w !== value.w || size.h !== value.h))
        || !Array.isArray(value.v)
        || value.v.length !== value.w * value.h
        || Object.keys(value.v).length !== value.v.length) {
        return false;
    }

    for (let i = 0; i < value.v.length; i++) {
        const v: unknown = value.v[i];

        if (!Object.hasOwn(value.v, i)
            || typeof v !== "number" || !Number.isInteger(v)
            || v < 0 || v > 255) {
            return false;
        }
    }

    return true;
}

export function valid_templates(
    items: unknown,
    size_of: (name: UserTemplateName) => Pick<Gray, "w" | "h"> | undefined
): items is UserTemplates {
    if (!record(items)) {
        return false;
    }

    const names = Object.keys(items);

    if (names.length > USER_TEMPLATE_NAMES.length) {
        return false;
    }

    for (const name of names) {
        if (!is_user_template_name(name)) {
            return false;
        }

        const size = size_of(name);

        if (!size || !valid_template(items[name], size)) {
            return false;
        }
    }

    return true;
}

export function copy_templates(items: UserTemplates): UserTemplates {
    const result: UserTemplates = {};

    for (const name of USER_TEMPLATE_NAMES) {
        const item = items[name];

        if (item) {
            result[name] = { w: item.w, h: item.h, v: item.v.slice() };
        }
    }

    return result;
}
