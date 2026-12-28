package com.devdooooo.hunt

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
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
            val target = file(ctx)
            val rows = readRows(target).takeLast(LIMIT - 1) + row
            // 같은 폴더에서 쓰기를 마친 뒤 교체한다. 실패하면 기존 기록을 유지한다.
            val dest = target.baseFile
            val pending = File(dest.parentFile, dest.name + ".tmp")
            try {
                FileOutputStream(pending).use { out ->
                    val writer = out.bufferedWriter(Charsets.UTF_8)
                    for (item in rows) {
                        writer.write(item.toString())
                        writer.write("\n")
                    }
                    writer.flush()
                    out.fd.sync()
                }
                Files.move(pending.toPath(), dest.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                if (pending.isFile) pending.delete()
            }
        }.onFailure {
            DLog.i("  [점검] 결과 저장 실패 · ${it.message.orEmpty()}")
        }
    }

    // 이전 버전의 AtomicFile 백업도 복구한다. 읽기 오류가 나면 새 기록으로 덮어쓰지 않는다.
    private fun readRows(target: AtomicFile): List<JSONObject> {
        val base = target.baseFile
        if (!base.exists() && !File(base.path + ".bak").exists()) return emptyList()
        return target.openRead().bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.mapNotNull { line ->
                runCatching { JSONObject(line) }.getOrNull()
            }.toList().takeLast(LIMIT)
        }
    }

    @Synchronized
    fun all(ctx: Context): List<JSONObject> =
        runCatching { readRows(file(ctx)) }.getOrDefault(emptyList())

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
