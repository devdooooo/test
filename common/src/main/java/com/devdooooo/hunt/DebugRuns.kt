package com.devdooooo.hunt

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DebugRuns {
    private const val LIMIT = 50

    private fun file(ctx: Context) =
        AtomicFile(File(ctx.filesDir, "debug_rounds.jsonl"))

    private fun version(ctx: Context): String = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()
    }.getOrDefault("확인 못 함")

    @Synchronized
    fun add(
        ctx: Context,
        round: RoundCheck.Round,
        huntMs: Long,
        recording: String = "",
        detail: String = ""
    ) {
        runCatching {
            val functions = JSONObject()
            for ((func, item) in round.items) {
                functions.put(func.name, JSONObject().apply {
                    put("label", func.label)
                    put("mark", item.mark.name)
                    put("display", item.label)
                    put("ok", item.ok)
                    put("fail", item.fail)
                    put("unsure", item.unsure)
                    put("disabled", item.disabled)
                    put("details", org.json.JSONArray(item.details))
                    put("line", item.line())
                })
            }
            val row = JSONObject().apply {
                put("time", System.currentTimeMillis())
                put("turn", round.turn)
                put("huntMs", huntMs.coerceAtLeast(0L))
                put("version", version(ctx))
                put("recording", recording)
                put("detail", detail)
                put("functions", functions)
            }
            val rows = all(ctx).takeLast(LIMIT - 1) + row
            val target = file(ctx)
            val out = target.startWrite()
            try {
                for (item in rows) {
                    out.write((item.toString() + "\n").toByteArray(Charsets.UTF_8))
                }
                target.finishWrite(out)
            } catch (e: Exception) {
                target.failWrite(out)
                throw e
            }
        }.onFailure {
            DLog.i("  [점검] 결과 저장 실패 · ${it.message.orEmpty()}")
        }
    }

    @Synchronized
    fun all(ctx: Context): List<JSONObject> = runCatching {
        file(ctx).openRead().bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.mapNotNull { line ->
                runCatching { JSONObject(line) }.getOrNull()
            }.toList().takeLast(LIMIT)
        }
    }.getOrDefault(emptyList())

    @Synchronized
    fun clear(ctx: Context): Boolean = runCatching {
        val target = file(ctx)
        target.delete()
        !target.baseFile.exists()
    }.getOrDefault(false)

    fun text(ctx: Context): String {
        val rows = all(ctx)
        if (rows.isEmpty()) return "아직 점검 결과가 없어요."
        val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.KOREA)
        return rows.asReversed().joinToString("\n\n") { row ->
            buildString {
                val time = fmt.format(Date(row.optLong("time")))
                val seconds = row.optLong("huntMs") / 1000
                append("${row.optInt("turn")}판 · $time\n")
                append("사냥 ${seconds / 60}분 ${seconds % 60}초")
                append(" · v${row.optString("version")}")
                val detail = row.optString("detail")
                if (detail.isNotBlank()) append("\n$detail")
                val functions = row.optJSONObject("functions")
                for (func in Func.values()) {
                    val item = functions?.optJSONObject(func.name) ?: continue
                    append("\n${func.label}  ${item.optString("line")}")
                    val details = item.optJSONArray("details") ?: continue
                    for (i in 0 until details.length()) {
                        append("\n  · ${details.optString(i)}")
                    }
                }
                val recording = row.optString("recording")
                if (recording.isNotBlank()) append("\n녹화  $recording")
            }
        }
    }
}
