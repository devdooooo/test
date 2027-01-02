import {
    is_device_code,
    is_record,
    is_server_url,
    valid_integer
} from "./license.ts";
import type { AppId } from "./license.ts";

import { is_profile_json } from "../core/profile_share.ts";
import type { ProfileJson } from "../core/profile_share.ts";
import { post_json } from "./license_client.ts";
import type { ClientFetch } from "./license_client.ts";

export interface ProfileLicense {
    load(): Promise<{ code: string }>;
    check(force: boolean): Promise<boolean>;
    server_url(): string;
}

export interface ProfileOptions {
    license: ProfileLicense;
    fetch: ClientFetch;
    version: string;
    app?: AppId;
}

export interface ProfileItem {
    id: number;
    name: string;
    savedAt: number;
    share: string;
}

export interface ProfileRequests {
    profileSave: {
        id: number;
        name: string;
        shared: ProfileJson;
        buttons: ProfileJson;
    };
    profileList: Record<string, never>;
    profileGet: { id: number };
    profileShare: { id: number; on: boolean };
    profileDelete: { id: number };
    profileRead: { share: string };
}

export interface ProfileResponses {
    profileSave: { id: number; share: string };
    profileList: { items: ProfileItem[] };
    profileGet: {
        name: string;
        shared: ProfileJson;
        buttons: ProfileJson;
    };
    profileShare: { share: string };
    profileDelete: Record<never, never>;
    profileRead: { name: string; shared: ProfileJson };
}

export type ProfileOperation = keyof ProfileRequests;

export type ProfileResult<K extends ProfileOperation> =
    | ({ ok: true } & ProfileResponses[K])
    | { ok: false; msg: string };

const NETWORK = "인터넷 연결을 확인해 주세요";
const NOT_READY = "프로필 서버가 아직 준비되지 않았어요";
const INVALID = "요청 형식이 올바르지 않아요";
const BAD_SLOT = "프로필 번호를 확인해 주세요";
const BAD_DATA = "설정이나 버튼 형식을 확인해 주세요";
const NO_SHARE = "공유 프로필을 찾을 수 없어요";

function valid_share(value: unknown): value is string {
    return typeof value === "string"
        && (value === "" || /^[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}$/.test(value));
}

function valid_name(value: unknown): value is string {
    return typeof value === "string"
        && value.trim().length > 0
        && Array.from(value).length <= 20;
}

function read_item(value: unknown): ProfileItem | null {
    if (!is_record(value)
        || !valid_integer(value.id, 1, 3)
        || !valid_name(value.name)
        || !valid_integer(value.savedAt, 0, 8640000000000000)
        || !valid_share(value.share)) {
        return null;
    }

    return {
        id: value.id,
        name: value.name,
        savedAt: value.savedAt,
        share: value.share
    };
}

function request_error(
    op: ProfileOperation,
    fields: Record<string, unknown>
): string | null {
    if (op === "profileList") {
        return null;
    }

    if (op === "profileRead") {
        const share = typeof fields.share === "string"
            ? fields.share.toUpperCase().replace(/[^A-Z0-9]/g, "")
            : "";

        return /^[A-HJ-NP-Z2-9]{8}$/.test(share) ? null : NO_SHARE;
    }

    if (!valid_integer(fields.id, op === "profileSave" ? 0 : 1, 3)) {
        return BAD_SLOT;
    }

    if (op === "profileShare" && typeof fields.on !== "boolean") {
        return INVALID;
    }

    if (op === "profileSave") {
        if (typeof fields.name !== "string") {
            return INVALID;
        }

        if (!is_profile_json(fields.shared)
            || !is_profile_json(fields.buttons)) {
            return BAD_DATA;
        }
    }

    return null;
}

function read_success(
    op: ProfileOperation,
    raw: Record<string, unknown>,
    fields: Record<string, unknown>
): ProfileResponses[ProfileOperation] | null {
    switch (op) {
        case "profileSave":
            if (!valid_integer(raw.id, 1, 3)
                || (fields.id !== 0 && fields.id !== raw.id)
                || !valid_share(raw.share)) {
                return null;
            }

            return { id: raw.id, share: raw.share };

        case "profileList": {
            if (!Array.isArray(raw.items) || raw.items.length > 3) {
                return null;
            }

            const items: ProfileItem[] = [];
            const ids = new Set<number>();

            for (const value of raw.items) {
                const item = read_item(value);

                if (!item || ids.has(item.id)) {
                    return null;
                }

                ids.add(item.id);
                items.push(item);
            }

            return { items: items.sort((a, b) => a.id - b.id) };
        }

        case "profileGet":
            if (!valid_name(raw.name)
                || !is_profile_json(raw.shared)
                || !is_profile_json(raw.buttons)) {
                return null;
            }

            return {
                name: raw.name,
                shared: raw.shared,
                buttons: raw.buttons
            };

        case "profileRead":
            if (!valid_name(raw.name) || !is_profile_json(raw.shared)) {
                return null;
            }

            // 공유코드로 읽을 때는 응답에 버튼이 섞여 있어도 버린다.
            return {
                name: raw.name,
                shared: raw.shared
            };

        case "profileShare":
            if (!valid_share(raw.share)
                || (fields.on === true) !== (raw.share !== "")) {
                return null;
            }

            return { share: raw.share };

        case "profileDelete":
            return {};
    }
}

export class ProfileClient {
    private readonly options: ProfileOptions;

    constructor(options: ProfileOptions) {
        this.options = options;
    }

    async call<K extends ProfileOperation>(
        op: K,
        fields: ProfileRequests[K]
    ): Promise<ProfileResult<K>> {
        if (!is_record(fields)) {
            return { ok: false, msg: INVALID };
        }

        const error = request_error(op, fields);

        if (error) {
            return { ok: false, msg: error };
        }

        try {
            const { license, fetch, version } = this.options;
            const { code } = await license.load();
            let url = license.server_url();

            if (!is_server_url(url)) {
                await license.check(true);
                url = license.server_url();
            }

            if (!is_server_url(url)) {
                return { ok: false, msg: NETWORK };
            }

            if (!is_device_code(code)) {
                return { ok: false, msg: "기기코드를 확인해 주세요" };
            }

            const raw = await post_json(fetch, url, {
                ...fields,
                op,
                code,
                app: this.options.app ?? "turnhunt",
                v: version
            });

            if (!is_record(raw) || typeof raw.ok !== "boolean") {
                return { ok: false, msg: NOT_READY };
            }

            if (typeof raw.msg === "string"
                && raw.msg.startsWith("서버 오류")) {
                return { ok: false, msg: NOT_READY };
            }

            if (!raw.ok) {
                return {
                    ok: false,
                    msg: typeof raw.msg === "string" && raw.msg.trim()
                        ? raw.msg : NOT_READY
                };
            }

            const result = read_success(op, raw, fields);

            if (!result) {
                return { ok: false, msg: NOT_READY };
            }

            // 위에서 요청 종류별로 필드를 검사한 결과만 돌려준다.
            return { ok: true, ...result } as ProfileResult<K>;
        } catch {
            return { ok: false, msg: NETWORK };
        }
    }

    save(fields: ProfileRequests["profileSave"]) {
        return this.call("profileSave", fields);
    }

    list() {
        return this.call("profileList", {});
    }

    get(id: number) {
        return this.call("profileGet", { id });
    }

    share(id: number, on: boolean) {
        return this.call("profileShare", { id, on });
    }

    delete(id: number) {
        return this.call("profileDelete", { id });
    }

    read(share: string) {
        return this.call("profileRead", { share });
    }
}
