// 합성 화면에서 실제 확장 입력과 판독을 연결한다. 게임 원본 이미지를 사용하지 않는다.
export function install_ats(patterns) {
    const result = window.ats_result = { saves: [], clears: 0, drags: 0, history: [] };
    const video = document.querySelector("video");
    let tab = "home", book = false, high = false, menu = false, time = false, editing = false, one = false;
    let down;
    const buff = ["slot"], combat = ["slot"];
    window.draw_ats = ctx => {
        function draw(key, x, y) {
            const [left, top, w, step, data] = patterns[key];
            for (let i = 0; i < data.length; i++) {
                ctx.fillStyle = "#" + data[i].repeat(3);
                ctx.fillRect((x ?? left) + i % w * step, (y ?? top) + Math.floor(i / w) * step, step, step);
            }
        }
        ctx.fillStyle = "#161616";
        ctx.fillRect(0,0,460,650);
        ctx.fillRect(1040,0,400,650);
        draw("action");
        draw("magic");
        if (tab === "action") { draw("settings"); draw("off"); }
        if (tab === "buff" || tab === "combat") {
            draw("save");
            draw("tab");
            if (tab === "buff") {
                draw("buff");
                draw("items");
                buff.forEach((k,i) => draw(k,27+i*70,400));
            } else {
                draw("combat");
                draw("condition");
                combat.forEach((k,i) => draw(k, i === 8 ? 27 : 100+i%4*70, i === 8 ? 302 : 107+Math.floor(i/4)*70));
                if (menu) draw("menu");
                if (time) draw("time");
                if (one) draw("one");
            }
        }
        if (book) {
            draw("book");
            if (high) draw("haste");
            else ["first","shield","armor","turn"].forEach(k => draw(k));
        }
    };
    function handle(e) {
        if (!window.draw_ats) return;
        e.stopImmediatePropagation();
        if (e.type === "keydown") {
            if (editing && e.code === "Digit1") one = true;
            return;
        }
        const r = video.getBoundingClientRect();
        const x = Math.round((e.clientX-r.left)*1440/r.width);
        const y = Math.round((e.clientY-r.top)*1080/r.height);
        const near = (a,b) => Math.abs(x-a)<15 && Math.abs(y-b)<15;
        if (e.type === "mousedown") { down = [x,y]; return; }
        result.history.push([x,y,e.detail]);
        if (!down) return;
        if (down[0] > 1100 && down[1] < 500 && x < 450) {
            const n = buff.length;
            if (tab === "buff" && near(53+n*70,426)) buff.push(["sShield","sArmor","sHaste"][n]);
            if (tab === "combat") combat.push("slot");
            result.drags++;
        } else if (near(1399,1051)) tab = "action";
        else if (near(1200,355) && e.detail === 2) tab = "combat";
        else if (near(54,27)) tab = "buff";
        else if (near(160,27)) tab = "combat";
        else if (e.detail === 2 && (near(53,426) || near(126,133))) {
            (tab === "buff" ? buff : combat).pop();
            result.clears++;
        } else if (near(1225,1051)) book = true;
        else if (near(1065,89)) high = false;
        else if (near(1065,225)) high = true;
        else if (near(418,625)) result.saves.push(tab);
        else if (near(203,315)) menu = true;
        else if (near(115,449)) { menu = false; time = true; }
        else if (near(134,348)) editing = true;
        down = null;
    }
    const names = ["mousedown","mouseup","keydown"];
    names.forEach(name => window.addEventListener(name,handle,true));
    window.end_ats = () => {
        delete window.draw_ats;
        names.forEach(name => window.removeEventListener(name,handle,true));
    };
}
