package com.devdooooo.hunt

internal fun wareProfileButtons(): Map<String, IntRange?> = buildMap {
    for (s in WareSlot.values()) {
        put("ware_tab_${s.name}", 1..3)
        put("ware_slot_${s.name}", 5..12)
    }
}

internal fun wareProfileItems(): List<ProfItem> = buildList {
    for (s in WareSlot.values()) {
        add(profSwitch("ware_on_${s.name}", "${s.label} 꺼내기",
            { it.wareOn(s) }, { p, v -> p.setWareOn(s, v) }))
        add(profNum("ware_item_${s.name}", "${s.label} 물건", s.items.indices, "",
            { it.wareItem(s) }, { p, v -> p.setWareItem(s, v) })
            .copy(show = { s.items.getOrNull(it)?.label ?: "$it" }))
        add(profNum("ware_less_${s.name}", "${s.label} 꺼내기 기준", 1..9999, "개 미만",
            { it.wareLess(s) }, { p, v -> p.setWareLess(s, v) }))
        add(profNum("ware_keep_${s.name}", "${s.label} 채울 개수", 1..9999, "개",
            { it.wareKeep(s) }, { p, v -> p.setWareKeep(s, v) }))
    }
    add(profSwitch(Prefs::teleWare, "축순 창고에서 꺼내기"))
}
