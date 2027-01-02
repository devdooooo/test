package com.devdooooo.hunt

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.util.Calendar
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
class ProfileWindowTest {
    private val page by lazy { SettingsPage() }
    private val activity get() = page.a
    private val code = "ABCD-2345"
    private val date = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.DECEMBER, 25, 12, 0, 0)
    }.timeInMillis

    private val shared = SettingsActivity.SavedProfile(1, "평소 사냥", date, code)
    private val privateItem = SettingsActivity.SavedProfile(3, "위험 지역", date, "")
    private val items = listOf(shared, privateItem)

    private val changes = listOf(
        Profile.Change("귀환 HP", "36%", "45%"),
        Profile.Change("자동 구매", "꺼짐", "켜짐"),
        Profile.Change("물약 구매 개수", "100개", "250개"),
        Profile.Change("위험 감지", "켜짐", "꺼짐"),
        Profile.Change("사냥 대기 시간", "3초", "5초")
    )

    private fun idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun dialog(): ThemeWindow {
        idle()
        val current = ShadowDialog.getLatestDialog()
        check(current is ThemeWindow && current.isShowing) {
            "ThemeWindow가 열리지 않았어요"
        }
        return current
    }

    private fun root() = dialog().window!!.decorView

    private fun texts() = page.texts(root())

    private fun tap(label: String) {
        page.tap(root(), label)
    }

    private fun tapRow(prefix: String) {
        val row = page.all(root()).first {
            it.hasOnClickListeners() &&
                it.contentDescription?.toString()?.startsWith(prefix) == true
        }
        check(row.performClick())
        idle()
    }

    private fun input() = page.all(root()).filterIsInstance<EditText>().single()

    private fun openKeys(save: (Key) -> Unit = {}) {
        val method = SettingsActivity::class.java.getDeclaredMethod(
            "pickKeyFrom", Spot::class.java, Function1::class.java
        )
        method.isAccessible = true
        method.invoke(activity, Spot.values().first(), save)
    }

    private fun openInstall(reason: String? = "업데이트 설치를 완료하지 못했어요") {
        val method = SettingsActivity::class.java.getDeclaredMethod(
            "installHelp", String::class.java
        )
        method.isAccessible = true
        method.invoke(activity, reason)
    }

    private fun redError(message: String) {
        val error = page.all(root()).filterIsInstance<TextView>().single {
            it.text.toString() == message
        }
        check(error.visibility == View.VISIBLE)
        check(error.currentTextColor == 0xFFD93636.toInt())
        check(input().error == null)
    }

    @After
    fun closeWindow() {
        (ShadowDialog.getLatestDialog() as? ThemeWindow)?.dismiss()
        idle()
    }

    @Test
    fun confirmRunsOnceAndCancelDoesNothing() {
        var count = 0
        activity.profileConfirmWindow("프로필 지우기", "지울까요?", "지우기", true) {
            count++
        }
        val first = dialog()
        tap("취소")
        check(!first.isShowing && count == 0)

        activity.profileConfirmWindow("프로필 지우기", "지울까요?", "지우기", true) {
            count++
        }
        val second = dialog()
        tap("지우기")
        check(!second.isShowing && count == 1)

        activity.profileConfirmWindow("되돌리기", "돌아갈까요?", "되돌리기", false) {
            count++
        }
        val third = dialog()
        third.onBackPressed()
        idle()
        check(!third.isShowing && count == 1)
    }

    @Test
    fun nameValidation() {
        var result: String? = null
        activity.profileInputWindow("새 프로필", "이름을 입력해 주세요 (최대 20자)", "저장") {
            result = it
        }
        val current = dialog()
        input().setText("   ")
        tap("저장")
        check(current.isShowing && result == null)
        redError("이름을 입력해 주세요")

        input().setText("123456789012345678901")
        check(input().text.length == 20)
        check("이름을 입력해 주세요" !in texts())

        input().setText("  평소 사냥  ")
        tap("저장")
        check(result == "평소 사냥")
        check(!current.isShowing)
    }

    @Test
    fun codeValidation() {
        var result: String? = null
        activity.profileInputWindow("공유 코드로 불러오기", "XXXX-XXXX", "불러오기", true) {
            result = it
        }
        val current = dialog()
        val field = input()
        check(field.imeOptions and android.view.inputmethod.EditorInfo.IME_FLAG_FORCE_ASCII != 0)

        for (value in listOf("", "ABCD", "ABCD-0123", "가나다라-2345", "IIII-OOOO")) {
            field.setText(value)
            tap("불러오기")
            check(current.isShowing && result == null)
            redError("공유 코드 8자리를 확인해 주세요")
        }

        field.setText("  abcd2345  ")
        tap("불러오기")
        check(result == code)
        check(!current.isShowing)
    }

    @Test
    fun saveSlotsAndOverwrite() {
        activity.profileSaveWindow(items)
        check("2/3 사용 중" in texts())
        check(texts().count { it == "빈 자리" } == 1)
        check("2026.12.25 · 누르면 덮어써요" in texts())

        val save = dialog()
        tapRow("2번 빈 자리")
        check(!save.isShowing)
        check("새 프로필" in texts())
        check(input().hint.toString() == "이름을 입력해 주세요 (최대 20자)")
        tap("취소")

        activity.profileSaveWindow(items)
        tapRow("1번 평소 사냥")
        check("프로필 덮어쓰기" in texts())
        check(texts().any { it.contains("공유 코드는 그대로 유지돼요.") })
        tap("취소")

        activity.profileSaveWindow(emptyList())
        check(texts().count { it == "빈 자리" } == 3)
        tap("닫기")

        activity.profileSaveWindow(items + SettingsActivity.SavedProfile(2, "두 번째", date, ""))
        check("3/3 사용 중" in texts())
        check("빈 자리" !in texts())
        tap("닫기")
    }

    @Test
    fun listMenuAndShareCode() {
        activity.profileListWindow(items)
        check("내 프로필" in texts())
        check("빈 자리" !in texts())
        check(texts().count { it == "공유 중" } == 1)

        tapRow("1번 평소 사냥")
        check(code in texts())
        check("공유 코드 보기" in texts())
        check("공유 끄기" in texts())
        val menu = dialog()

        tap("공유 코드 보기")
        check(!menu.isShowing)
        check("공유 코드" in texts())
        check(code in texts())
        val codeWindow = dialog()
        tap("복사")
        val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        check(clipboard.primaryClip?.getItemAt(0)?.text?.toString() == code)
        check(!codeWindow.isShowing)

        activity.profileMenuWindow(shared)
        tap("공유 끄기")
        check(texts().any { it.contains("지금 코드는 더 이상 쓸 수 없어요.") })
        tap("취소")

        activity.profileMenuWindow(privateItem)
        check("공유 코드 만들기" in texts())
        check("공유 끄기" !in texts())
        tap("지우기")
        check("프로필 지우기" in texts())
        tap("취소")
    }

    @Test
    fun savedWindowOpensCode() {
        activity.profileSavedWindow(1, shared.name, code)
        check("저장했어요" in texts())
        check(shared.name in texts())
        check(code in texts())
        val saved = dialog()
        tap("공유 코드 보기")
        check(!saved.isShowing)
        check("공유 코드" in texts())
        tap("닫기")

        activity.profileSavedWindow(3, privateItem.name, "")
        check("공유 코드 만들기" in texts())
        check(code !in texts())
        tap("닫기")
    }

    @Test
    fun previewRules() {
        var applied = 0
        activity.profilePreviewWindow(shared.name, changes, true) { applied++ }
        check("바뀌는 설정 5개" in texts())
        check("36% → 45%" in texts())
        check(texts().any { it.contains("버튼 위치와 키설정도 저장할 때로 돌아가요.") })
        val preview = dialog()
        tap("적용")
        check(applied == 1 && !preview.isShowing)

        activity.profilePreviewWindow(shared.name, emptyList(), true) { applied++ }
        check("사냥·구매·위험 설정은 지금과 같아요." in texts())
        tap("적용")
        check(applied == 2)

        activity.profilePreviewWindow(shared.name, changes, false) { applied++ }
        check("버튼 위치와 키설정은 바뀌지 않아요." in texts())
        tap("취소")
        check(applied == 2)

        activity.profilePreviewWindow(shared.name, emptyList(), false) { applied++ }
        check("바뀌는 설정이 없어요." in texts())
        check("적용" !in texts())
        check("취소" !in texts())
        tap("확인")
        check(applied == 2)
    }

    @Test
    fun keyWindowSelectAndCancel() {
        val saved = mutableListOf<Key>()
        val key = Key.values().first { it != Key.POS }

        openKeys { saved.add(it) }
        val first = dialog()
        val buttons = page.all(root()).filterIsInstance<TextView>().filter {
            it.hasOnClickListeners() && it.text.toString() != "닫기"
        }
        check(buttons.map { it.text.toString() } == Key.values().map { it.label })

        val method = SettingsActivity::class.java.getDeclaredMethod(
            "keyText", Spot::class.java
        )
        method.isAccessible = true
        val selected = method.invoke(activity, Spot.values().first()) as String
        buttons.forEach {
            check(it.isSelected == (it.text.toString() == selected))
        }

        tapRow(key.label)
        check(!first.isShowing && saved == listOf(key))

        openKeys { saved.add(it) }
        val second = dialog()
        tap("닫기")
        check(!second.isShowing && saved == listOf(key))

        openKeys { saved.add(it) }
        val third = dialog()
        third.onBackPressed()
        idle()
        check(!third.isShowing && saved == listOf(key))
    }

    @Test
    fun installWindowOpensSettingsAndCloses() {
        val reason = "설치 권한을 확인해 주세요"
        openInstall(reason)
        val first = dialog()
        check("설치가 안 될 때" in texts())
        check(reason in texts())
        listOf("①", "②", "③", "④", "⑤").forEach { number ->
            check(texts().count { it.startsWith(number) } == 1)
        }

        tapRow("②")
        check(!first.isShowing)
        val intent = Shadows.shadowOf(activity).nextStartedActivity
        check(intent?.action == android.provider.Settings.ACTION_SECURITY_SETTINGS)

        openInstall(null)
        val second = dialog()
        check(reason !in texts())
        tap("닫기")
        check(!second.isShowing)
        check(Shadows.shadowOf(activity).nextStartedActivity == null)
    }

    @Test
    fun reportWindowClosesBeforeThrow() {
        var closed = false
        lateinit var window: android.app.Dialog
        activity.reportWindow("보내기") {
            closed = !window.isShowing
            error("전송 실패")
        }
        window = dialog()
        tap("보내기")
        check(closed && !window.isShowing)
    }

    @Test
    fun reportWindowSendsOriginalTextOnlyOnConfirm() {
        val sent = mutableListOf<String>()
        val message = "  첫 줄\n두 번째 줄  "

        activity.reportWindow("보내기") { sent.add(it) }
        val first = dialog()
        check("문제 신고" in texts())
        check(input().hint.toString() == "어떤 문제였나요? (선택)")
        check(input().inputType and android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0)
        input().setText(message)
        tap("취소")
        check(!first.isShowing && sent.isEmpty())

        activity.reportWindow("보내기") { sent.add(it) }
        val second = dialog()
        input().setText(message)
        second.onBackPressed()
        idle()
        check(!second.isShowing && sent.isEmpty())

        activity.reportWindow("보내기") { sent.add(it) }
        val third = dialog()
        input().setText(message)
        tap("보내기")
        check(!third.isShowing && sent == listOf(message))

        activity.reportWindow("신고") { sent.add(it) }
        val fourth = dialog()
        tap("신고")
        check(!fourth.isShowing && sent == listOf(message, ""))
    }

    @Test
    fun settingsWindowsReplacePreviousWindow() {
        openKeys()
        val keys = dialog()
        openInstall()
        val install = dialog()
        check(!keys.isShowing && install.isShowing)

        activity.reportWindow("보내기") {}
        val report = dialog()
        check(!install.isShowing && report.isShowing)

        activity.profileListWindow(items)
        check(dialog().isShowing && !report.isShowing)
    }

    @Test
    fun replacingWindowClosesPrevious() {
        activity.profileListWindow(items)
        val first = dialog()
        activity.profileSaveWindow(items)
        val second = dialog()
        check(!first.isShowing && second.isShowing)
        second.cancel()
        idle()
        check(!second.isShowing)
    }

    @Test
    fun finishingActivityDoesNotOpenWindow() {
        activity.finish()
        activity.profileCodeWindow(code)
        idle()
        val current = ShadowDialog.getLatestDialog()
        check(current !is ThemeWindow || !current.isShowing)
    }

    private fun picture(
        name: String,
        device: String,
        vararg buttons: String,
        availableHeight: Int? = null
    ) {
        val current = dialog()
        val decor = current.window!!.decorView
        val metrics = activity.resources.displayMetrics
        val density = metrics.density
        fun px(value: Int) = (value * density).roundToInt()
        val config = activity.resources.configuration
        val screenWidth = px(config.screenWidthDp)
        val screenHeight = availableHeight ?: px(config.screenHeightDp)
        val expectedWidth = minOf(screenWidth - px(32), px(440))

        check(current.window!!.attributes.width == expectedWidth)
        check(current.window!!.attributes.softInputMode and
            android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST ==
            android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        decor.measure(
            View.MeasureSpec.makeMeasureSpec(expectedWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(screenHeight, View.MeasureSpec.AT_MOST)
        )
        decor.layout(0, 0, decor.measuredWidth, decor.measuredHeight)

        val content = decor.findViewById<ViewGroup>(android.R.id.content)
        val card = content.getChildAt(0) as ViewGroup
        check(card.width == expectedWidth) {
            "$name/$device 창 너비 ${card.width} / $expectedWidth"
        }
        check(card.height in 1..(screenHeight * 0.9f).toInt() + 1) {
            "$name/$device 창 높이 ${card.height} / $screenHeight"
        }

        val all = page.all(card)
        val scroll = all.filterIsInstance<ScrollView>().single()
        val bounds = Rect(0, 0, card.width, card.height)
        val footer = card.getChildAt(2) as ViewGroup

        check(footer.visibility == View.VISIBLE)
        check(footer.childCount == buttons.size)
        check(scroll.bottom <= footer.top)
        check(footer.bottom <= card.height)
        check(scroll.height > 0)

        val left = (screenWidth - decor.width) / 2
        val top = (screenHeight - decor.height) / 2
        check(left >= 0 && top >= 0)

        for (label in buttons) {
            val button = page.all(footer).filterIsInstance<TextView>().single {
                it.contentDescription?.toString() == label && it.hasOnClickListeners()
            }
            val rect = Rect(0, 0, button.width, button.height)
            card.offsetDescendantRectToMyCoords(button, rect)
            check(bounds.contains(rect)) { "$name/$device $label 버튼이 창 밖에 있어요. $rect" }
            check(rect.height() >= px(48)) { "$name/$device $label 버튼 높이가 작아요." }
            check(button.layout != null)
            check(button.layout.height <= button.height - button.paddingTop - button.paddingBottom + 1) {
                "$name/$device $label 글자가 잘려요."
            }

            val screenRect = Rect(0, 0, button.width, button.height)
            (decor as ViewGroup).offsetDescendantRectToMyCoords(button, screenRect)
            screenRect.offset(left, top)
            check(Rect(0, 0, screenWidth, screenHeight).contains(screenRect)) {
                "$name/$device $label 버튼이 화면 밖에 있어요. $screenRect"
            }
        }

        if (buttons.size == 2) {
            val first = footer.getChildAt(0)
            val second = footer.getChildAt(1)
            check(kotlin.math.abs(first.width - second.width) <= 1)
            check(first.height == second.height)
        }

        for (view in all) {
            if (view.hasOnClickListeners() || view is EditText) {
                check(!view.contentDescription.isNullOrBlank()) {
                    "$name/$device 접근성 설명이 없어요."
                }
            }
        }

        if (name == "keys" || name == "install") {
            val options = page.all(scroll).filterIsInstance<TextView>().filter {
                it.hasOnClickListeners()
            }
            check(options.size == if (name == "keys") Key.values().size else 5)
            for (option in options) {
                check(option.height >= px(48)) {
                    "$name/$device ${option.text} 항목 높이가 작아요."
                }
                val layout = checkNotNull(option.layout)
                check(layout.height <= option.height - option.paddingTop - option.paddingBottom + 1) {
                    "$name/$device ${option.text} 글자가 잘려요."
                }
                check(layout.getLineEnd(layout.lineCount - 1) == option.text.length)
                for (line in 0 until layout.lineCount) {
                    check(layout.getEllipsisCount(line) == 0)
                    check(layout.getLineWidth(line) <=
                        option.width - option.paddingLeft - option.paddingRight + 1) {
                        "$name/$device ${option.text} 글자가 칸을 벗어나요."
                    }
                }
            }
            if (name == "keys") {
                options.chunked(3).forEach { row ->
                    check(row.all { it.parent === row.first().parent })
                    check((row.first().parent as ViewGroup).childCount == row.size)
                }
            }
        }

        if (name == "preview_long") {
            check(scroll.getChildAt(0).height > scroll.height)
            val before = footer.top
            scroll.scrollTo(0, 99999)
            check(scroll.scrollY > 0 && footer.top == before)
            scroll.scrollTo(0, 0)
        }

        if (name == "code") {
            val codeView = all.filterIsInstance<TextView>().single { it.text.toString() == code }
            check(codeView.lineCount == 1)
            check(codeView.layout.getLineEnd(0) == code.length)
            check(codeView.layout.getLineWidth(0) <=
                codeView.width - codeView.paddingLeft - codeView.paddingRight + 1)
        }

        val bitmap = Bitmap.createBitmap(screenWidth, screenHeight, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(App.theme.bg)
            canvas.drawColor(0x75000000)
            canvas.save()
            canvas.translate(left.toFloat(), top.toFloat())
            decor.draw(canvas)
            canvas.restore()
            val directory = File("build/live").apply { mkdirs() }
            directory.resolve("${App.id}_profile_${name}_${device}.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun cardPicture(device: String) {
        val card = page.card("설정 프로필")
        if ("프로필 저장" !in page.texts(card)) {
            page.fold(card, "설정 프로필")
        }
        val density = activity.resources.displayMetrics.density
        val width = (activity.resources.configuration.screenWidthDp * density).roundToInt()
        val inset = (18 * density).roundToInt()
        card.measure(
            View.MeasureSpec.makeMeasureSpec(width - inset * 2, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        card.layout(0, 0, card.measuredWidth, card.measuredHeight)

        val buttons = page.all(card).filterIsInstance<TextView>().filter {
            it.contentDescription == "내 프로필 불러오기" ||
                it.contentDescription == "공유 코드로 불러오기"
        }
        check(buttons.size == 2)
        check(buttons[0].height == buttons[1].height)
        check(kotlin.math.abs(buttons[0].width - buttons[1].width) <= 1)
        for (button in buttons) {
            check(button.height >= (48 * density).toInt())
            check(button.layout.height <= button.height - button.paddingTop - button.paddingBottom + 1)
        }

        val bitmap = Bitmap.createBitmap(
            width, card.height + inset * 2, Bitmap.Config.ARGB_8888
        )
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(App.theme.bg)
            canvas.translate(inset.toFloat(), inset.toFloat())
            card.draw(canvas)
            File("build/live").apply { mkdirs() }
                .resolve("${App.id}_profile_card_${device}.png").outputStream().use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
        } finally {
            bitmap.recycle()
        }
    }

    private fun pictures(device: String) {
        cardPicture(device)

        openKeys()
        picture("keys", device, "닫기")

        openInstall()
        picture("install", device, "닫기")

        activity.reportWindow("보내기") {}
        picture("report", device, "취소", "보내기")

        activity.profileSaveWindow(items)
        picture("save", device, "닫기")

        activity.profileSaveWindow(emptyList())
        picture("save_empty", device, "닫기")

        activity.profileListWindow(items)
        picture("list", device, "닫기")

        activity.profileMenuWindow(shared)
        picture("menu", device, "닫기")

        activity.profileMenuWindow(privateItem)
        picture("menu_private", device, "닫기")

        activity.profileCodeWindow(code)
        picture("code", device, "닫기", "복사")

        activity.profileSavedWindow(1, shared.name, code)
        picture("saved", device, "닫기", "공유 코드 보기")

        activity.profileSavedWindow(3, privateItem.name, "")
        picture("saved_private", device, "닫기", "공유 코드 만들기")

        activity.profileInputWindow("새 프로필", "이름을 입력해 주세요 (최대 20자)", "저장") {}
        picture("input", device, "취소", "저장")
        tap("저장")
        redError("이름을 입력해 주세요")
        picture("input_error", device, "취소", "저장")

        activity.profileInputWindow("공유 코드로 불러오기", "XXXX-XXXX", "불러오기", true) {}
        input().setText("ABCD")
        tap("불러오기")
        redError("공유 코드 8자리를 확인해 주세요")
        picture("code_error", device, "취소", "불러오기")

        // 자판이 올라와 창에 배정된 높이가 줄어든 경우
        val density = activity.resources.displayMetrics.density
        val reducedHeight = ((if (device == "land") 210 else 360) * density).roundToInt()
        picture("input_resize", device, "취소", "불러오기", availableHeight = reducedHeight)

        activity.profilePreviewWindow(shared.name, changes, true) {}
        picture("preview", device, "취소", "적용")

        activity.profilePreviewWindow(privateItem.name, changes, false) {}
        picture("preview_shared", device, "취소", "적용")

        activity.profilePreviewWindow(shared.name, emptyList(), true) {}
        picture("preview_same", device, "취소", "적용")

        activity.profilePreviewWindow(shared.name, emptyList(), false) {}
        picture("preview_empty", device, "확인")

        val many = List(40) { index ->
            Profile.Change("설정 ${index + 1}", "${index + 10}초", "${index + 20}초")
        }
        activity.profilePreviewWindow("이름이 아주 긴 프로필의 바뀌는 설정 확인", many, true) {}
        picture("preview_long", device, "취소", "적용")

        activity.profileConfirmWindow(
            "프로필 덮어쓰기",
            "‘평소 사냥’에 지금 설정을 덮어쓸까요?\n공유 코드는 그대로 유지돼요.",
            "덮어쓰기", false
        ) {}
        picture("confirm", device, "취소", "덮어쓰기")

        activity.profileConfirmWindow(
            "프로필 지우기",
            "‘평소 사냥’ 프로필을 지울까요? 지우면 되돌릴 수 없어요.",
            "지우기", true, R.drawable.win_delete
        ) {}
        picture("delete", device, "취소", "지우기")

        activity.profileConfirmWindow(
            "공유 끄기",
            "공유를 끄면 지금 코드는 더 이상 쓸 수 없어요. 공유를 끌까요?",
            "공유 끄기", true, R.drawable.win_link_off
        ) {}
        picture("share_off", device, "취소", "공유 끄기")
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h780dp-port-xxhdpi")
    fun drawPhone() = pictures("phone")

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
    fun drawLandscape() = pictures("land")

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w1280dp-h800dp-land-hdpi")
    fun drawTablet() = pictures("tablet")
}
