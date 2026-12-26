// 시험이 PC 스피커로 소리를 내지 않게 한다. 알림음은 만들되 크기 0으로 보낸다.
// 브라우저의 음소거 옵션만으로는 소리가 새어 나왔다 (2026-12-26 확인).
const SOURCE = `(() => {
    if (window.__silent_audio) {
        return true;
    }

    const connect = AudioNode.prototype.connect;
    const mutes = new WeakMap();

    AudioNode.prototype.connect = function (target, ...rest) {
        if (!(target instanceof AudioDestinationNode)) {
            return connect.call(this, target, ...rest);
        }

        let mute = mutes.get(this.context);

        if (!mute) {
            mute = new GainNode(this.context, { gain: 0 });
            connect.call(mute, target);
            mutes.set(this.context, mute);
        }

        connect.call(this, mute);
        return target;
    };

    window.__silent_audio = true;
    return true;
})()`;

export async function silence(connection) {
    await connection.send("Page.enable");
    await connection.send("Page.addScriptToEvaluateOnNewDocument", {
        source: SOURCE
    });

    const { result } = await connection.send("Runtime.evaluate", {
        expression: SOURCE,
        returnByValue: true
    });

    if (result?.value !== true) {
        throw new Error("시험 소리를 끄지 못했습니다.");
    }
}

// 멈출 때 뜨는 윈도우 알림도 소리 없이 띄운다. 실제로 새어 나온 소리는 이 알림음이었다.
export async function silence_notifications(worker) {
    let why = "";

    // 서비스 워커가 막 떴을 때는 알림 기능이 아직 없을 수 있다.
    for (let attempt = 0; attempt < 40; attempt++) {
        const { result, exceptionDetails } = await worker.send("Runtime.evaluate", {
            expression: `(() => {
                const api = chrome.notifications;

                if (!globalThis.__silent_notifications) {
                    const create = api.create.bind(api);
                    const quiet = (options) => create({ ...options, silent: true });

                    api.create = quiet;

                    if (api.create !== quiet) {
                        throw new Error("알림 기능을 바꾸지 못함");
                    }

                    globalThis.__silent_notifications = true;
                }

                return true;
            })()`,
            returnByValue: true
        });

        if (result?.value === true) {
            return;
        }

        why = exceptionDetails?.exception?.description ?? "";
        await new Promise((done) => setTimeout(done, 50));
    }

    throw new Error(`시험 알림 소리를 끄지 못했습니다. ${why}`);
}
