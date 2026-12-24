package com.devdooooo.keytest

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.flyfishxu.kadb.Kadb
import com.flyfishxu.kadb.cert.KadbCert
import com.flyfishxu.kadb.cert.OkioFilePrivateKeyStore
import com.flyfishxu.kadb.shell.AdbShellPacket
import com.flyfishxu.kadb.shell.AdbShellStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okio.Path.Companion.toPath
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/** 이 기기의 [무선 디버깅]에 연결해 [KeyServer] 를 띄우고 키를 보냄. 늘 127.0.0.1 로만 연결함 */
class KeyLink(private val ctx: Context, private val onLost: () -> Unit) {
    private class Session(val adb: Kadb, val shell: AdbShellStream) { val lines = Channel<String>(Channel.UNLIMITED) }

    @Volatile private var session: Session? = null
    private val lock = Mutex()
    val connected get() = session != null

    init {
        // 비밀 키는 이 앱만 읽을 수 있는 폴더에 둠
        KadbCert.configure(OkioFilePrivateKeyStore(File(ctx.noBackupFilesDir, "adbkey.pem").absolutePath.toPath()))
    }

    suspend fun pair(port: Int, code: String) = withContext(Dispatchers.IO) { withTimeout(15_000) { Kadb.pair(HOST, port, code, "dudu-keytest") } }

    suspend fun connect(port: Int) = lock.withLock {
        closeNow()
        withContext(Dispatchers.IO) {
            val adb = Kadb.create(HOST, port, connectTimeout = 5000)
            try {
                val shell = withTimeout(10_000) {
                    runInterruptible { adb.openShell("CLASSPATH='${ctx.applicationInfo.sourceDir}' exec app_process /system/bin ${KeyServer::class.java.name}") }
                }
                val s = Session(adb, shell)
                thread(name = "key-read", isDaemon = true) { readLoop(s) }
                val first = withTimeout(10_000) { s.lines.receive() }
                if (first != "READY") throw IOException(first)
                session = s
            } catch (e: Throwable) { runCatching { adb.close() }; throw e }
        }
    }

    private fun readLoop(s: Session) {
        val buf = StringBuilder()
        try {
            while (true) {
                val p = s.shell.read()
                if (p is AdbShellPacket.Exit) break
                buf.append(String(p.payload))
                while (true) {
                    val i = buf.indexOf("\n"); if (i < 0) break
                    val line = buf.substring(0, i).trim(); buf.delete(0, i + 1)
                    if (line.isNotEmpty()) { Log.i(TAG, line); if (LINE.containsMatchIn(line)) s.lines.trySend(line) }
                }
            }
        } catch (e: Exception) { Log.i(TAG, "읽기 끝: $e") }
        s.lines.close(IOException("연결이 끊김"))
        runCatching { s.adb.close() }
        if (session === s) { session = null; onLost() }
    }

    /** 키를 보내고 답이 올 때까지 걸린 시간(ms). 못 보내면 예외 */
    suspend fun send(k: Keys): Long = lock.withLock {
        val s = session ?: throw IOException("연결 안 됨")
        withContext(Dispatchers.IO) {
            val t = SystemClock.elapsedRealtime()
            try {
                val answer = withTimeout(3000) {
                    runInterruptible { s.shell.write("${k.name}\n") }
                    s.lines.receive()
                }
                if (!answer.startsWith("OK ${k.name} ")) throw IOException(answer)
            } catch (e: TimeoutCancellationException) {
                closeNow()   // 늦게 온 답이 다음 키의 답으로 섞이지 않게 끊음
                throw IOException("3초 안에 답이 없음")
            }
            SystemClock.elapsedRealtime() - t
        }
    }

    /** 끊으면 KeyServer 도 입력이 닫혀 스스로 끝남 */
    fun closeNow() { val s = session ?: return; session = null; thread { runCatching { s.shell.close() }; runCatching { s.adb.close() } } }

    companion object {
        const val TAG = "DuduKey"
        private const val HOST = "127.0.0.1"
        /** KeyServer 의 답만 골라냄 (시스템 경고 줄은 넘김) */
        private val LINE = Regex("^(READY|OK |ERR |FATAL )")
    }
}
