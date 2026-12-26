import { profile_changes } from "../core/profile.ts";
import { from_shared, to_profile } from "../core/profile_share.ts";
import type { ProfileJson } from "../core/profile_share.ts";
import type {
    ProfileItem,
    ProfileOperation,
    ProfileRequests,
    ProfileResponses
} from "./profile_client.ts";
import type { ProfileAction } from "./protocol.ts";
import {
    settings_idle,
    settings_value,
    load_settings,
    can_undo
} from "./settings_store.ts";
import {
    button,
    card,
    confirm_window,
    copy_text,
    el,
    failed,
    hint,
    modal,
    notice,
    row,
    send
} from "./ui.ts";

export function install_profiles(
    parent: HTMLElement,
    hunting: () => boolean
): void {
    const view = card(parent, "설정 프로필", false, "저장 · 불러오기 · 공유");
    const undo = button("↩ 되돌리기", undo_window);
    let sending = false;

    undo.hidden = true;
    undo.id = "profile-undo";

    view.body.append(
        hint("설정을 3개까지 저장하고 코드로 나눠요."),
        button("프로필 저장", () => list_window(true), "primary"),
        row(
            button("내 프로필 불러오기", () => list_window(false)),
            button("공유 코드로 불러오기", shared_input)
        ),
        undo
    );

    function check_idle(): void {
        if (hunting()) {
            throw new Error("사냥을 멈춘 뒤 불러와 주세요");
        }
    }

    async function update_undo(): Promise<void> {
        undo.hidden = !(await can_undo());
    }

    void update_undo().catch(failed);

    async function call<K extends ProfileOperation>(
        op: K,
        fields: ProfileRequests[K]
    ): Promise<ProfileResponses[K]> {
        if (sending) {
            throw new Error("잠시만 기다려 주세요");
        }

        sending = true;

        try {
            const action = { action: "profile", op, fields } as ProfileAction;
            const reply = await send(action);

            if (!reply.profile) {
                throw new Error("프로필을 처리하지 못했어요");
            }

            return reply.profile as ProfileResponses[K];
        } finally {
            sending = false;
        }
    }

    function input_window(
        title: string,
        placeholder: string,
        label: string,
        code: boolean,
        done: (value: string) => Promise<void>
    ): void {
        const popup = modal(title);
        const input = el("input");
        const error = el("p", "field-error");

        input.type = "text";
        input.placeholder = placeholder;
        input.autocomplete = "off";
        input.maxLength = code ? 9 : 20;
        input.setAttribute("aria-label", placeholder);

        input.addEventListener("input", () => {
            error.textContent = "";
        });

        popup.body.append(input, error);

        const ok = popup.actions("취소", label, async () => {
            let value = input.value.trim();

            if (code) {
                value = value.replaceAll("-", "").toUpperCase();

                if (!/^[A-HJ-NP-Z2-9]{8}$/.test(value)) {
                    error.textContent = "공유 코드 8자리를 확인해 주세요";
                    return;
                }

                value = `${value.slice(0, 4)}-${value.slice(4)}`;
            } else if (!value) {
                error.textContent = "이름을 입력해 주세요";
                return;
            }

            await done(value);
        });

        input.addEventListener("keydown", (event) => {
            if (event.key === "Enter" && !event.isComposing) {
                ok?.click();
            }
        });

        input.focus();
    }

    function code_window(code: string): void {
        const popup = modal("공유 코드");

        popup.body.append(
            el("div", "code-box", code),
            hint("볼 수 있어요: 사냥·구매·위험 설정\n안 보여요: 버튼 위치, 키설정, 기기코드")
        );

        popup.actions("닫기", "복사", () =>
            copy_text(code, "공유 코드를 복사했어요")
        );
    }

    async function share(id: number, on: boolean): Promise<void> {
        const result = await call("profileShare", { id, on });

        if (on) {
            code_window(result.share);
        } else {
            notice("공유를 껐어요");
        }
    }

    async function save(id: number, name: string): Promise<void> {
        await settings_idle();

        const result = await call("profileSave", {
            id,
            name,
            ...to_profile(settings_value())
        });

        const popup = modal("저장했어요");

        popup.body.append(el("h3", "", name));

        if (result.share) {
            popup.body.append(el("div", "code-box", result.share));
        }

        popup.actions("닫기",
            result.share ? "공유 코드 보기" : "공유 코드 만들기",
            () => result.share ? code_window(result.share) : share(result.id, true)
        );
    }

    async function preview(
        name: string,
        shared: ProfileJson,
        buttons?: ProfileJson
    ): Promise<void> {
        check_idle();
        await settings_idle();

        const before = settings_value();
        const imported = from_shared(before, shared, buttons);

        if (imported.error) {
            throw new Error(imported.error);
        }

        const changes = profile_changes(before, imported.settings);
        const popup = modal(name, `바뀌는 설정 ${changes.length}개`);

        for (const change of changes) {
            const line = el("div", "change-line");
            const values = el("span", "", `${change.from} → `);

            values.append(el("strong", "", change.to));
            line.append(el("span", "", change.label), values);
            popup.body.append(line);
        }

        if (!changes.length) {
            popup.body.append(hint("사냥·구매·위험 설정은 지금과 같아요."));
        }

        if (imported.skipped.length) {
            popup.body.append(hint(
                `PC에 없는 항목\n${imported.skipped.join(" · ")}`
            ));
        }

        popup.body.append(hint(buttons
            ? "키설정도 저장할 때로 돌아가요."
            : "버튼 위치와 키설정은 바뀌지 않아요."));

        popup.actions("취소", "적용", async () => {
            check_idle();

            await send({
                action: "profile_apply",
                settings: imported.settings,
                before
            });

            await load_settings();
            await update_undo();
            popup.close();
            notice("설정을 불러왔어요");
        });
    }

    function shared_input(): void {
        check_idle();

        input_window("공유 코드로 불러오기", "XXXX-XXXX", "불러오기", true,
            async (share) => {
                check_idle();

                const result = await call("profileRead", { share });

                await preview(result.name, result.shared);
            }
        );
    }

    function menu(item: ProfileItem): void {
        const popup = modal(item.name);

        popup.body.append(button("불러오기", async () => {
            check_idle();

            const result = await call("profileGet", { id: item.id });

            await preview(result.name, result.shared, result.buttons);
        }, "primary"));

        if (item.share) {
            popup.body.append(
                el("div", "code-box", item.share),
                row(
                    button("공유 코드 보기", () => code_window(item.share)),
                    button("공유 끄기", () => {
                        confirm_window(
                            "공유 끄기",
                            "공유를 끄면 지금 코드는 더 이상 쓸 수 없어요. 공유를 끌까요?",
                            "공유 끄기",
                            () => share(item.id, false),
                            true
                        );
                    })
                )
            );
        } else {
            popup.body.append(button("공유 코드 만들기", () => share(item.id, true)));
        }

        popup.body.append(button("지우기", () => {
            confirm_window(
                "프로필 지우기",
                `‘${item.name}’ 프로필을 지울까요? 지우면 되돌릴 수 없어요.`,
                "지우기",
                async () => {
                    await call("profileDelete", { id: item.id });
                    notice("프로필을 지웠어요");
                },
                true
            );
        }, "stop"));
    }

    async function list_window(saving: boolean): Promise<void> {
        const { items } = await call("profileList", {});

        if (!saving && !items.length) {
            notice("아직 저장한 프로필이 없어요");
            return;
        }

        const popup = modal(
            saving ? "프로필 저장" : "내 프로필",
            saving ? `${items.length}/3 사용 중` : ""
        );

        for (let id = 1; id <= 3; id++) {
            const item = items.find((value) => value.id === id);

            if (!item) {
                if (saving) {
                    const empty = button("+  빈 자리\n누르면 지금 설정을 저장해요", () => {
                        input_window(
                            "새 프로필",
                            "이름을 입력해 주세요 (최대 20자)",
                            "저장",
                            false,
                            (name) => save(0, name)
                        );
                    });

                    empty.setAttribute("aria-label", `${id}번 빈 자리, 지금 설정 저장`);
                    popup.body.append(empty);
                }

                continue;
            }

            const date = new Date(item.savedAt).toLocaleDateString("ko-KR");
            const detail = saving ? "누르면 덮어써요" : "저장";
            const label = `${id}  ${item.name}${item.share ? " · 공유 중" : ""}`;

            const option = button(`${label}\n${date} · ${detail}`, () => {
                if (!saving) {
                    menu(item);
                    return;
                }

                confirm_window(
                    "프로필 덮어쓰기",
                    `‘${item.name}’에 지금 설정을 덮어쓸까요?`
                        + (item.share ? "\n공유 코드는 그대로 유지돼요." : ""),
                    "덮어쓰기",
                    () => save(item.id, item.name)
                );
            });

            option.style.whiteSpace = "pre-line";
            option.style.textAlign = "left";
            option.style.minHeight = "66px";

            popup.body.append(option);
        }
    }

    function undo_window(): void {
        check_idle();

        confirm_window(
            "되돌리기",
            "마지막으로 불러오기 전 설정으로 돌아가요.",
            "되돌리기",
            async () => {
                check_idle();
                await send({ action: "profile_undo" });
                await load_settings();
                await update_undo();
                notice("이전 설정으로 돌아왔어요");
            }
        );
    }
}
