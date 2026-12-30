package com.devdooooo.hunt

private val itemWants = mapOf(
    KeyItem.TELE to Want.of("축순")!!,
    KeyItem.TALK to Want(setOf(Icon.TALK)),
    KeyItem.RET to Want.of("귀환 주문서")!!,
    KeyItem.TP to Want.of("순간이동 주문서")!!,
    KeyItem.ARROW to Want.of("화살")!!,
    KeyItem.RED to Want.of("체력 회복제")!!,
    KeyItem.HEAL to Want(setOf(Icon.HEAL, Icon.EXTRA, Icon.GREATER)),
    KeyItem.WHET to Want(setOf(Icon.WHET), runsOut = true),
    KeyItem.PARTY to Want(setOf(Icon.PARTY)),
    KeyItem.SOUL to Want(setOf(Icon.SOUL)),
    KeyItem.GHEAL to Want(setOf(Icon.EXTRA, Icon.GREATER), near = setOf(Icon.HEAL)),
    KeyItem.DEBUFF to Want(setOf(Icon.REMOVE))
)

fun Want.Companion.of(i: KeyItem): Want = itemWants.getValue(i)
