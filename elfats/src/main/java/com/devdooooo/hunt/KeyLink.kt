package com.devdooooo.hunt

import android.content.Context
import com.flyfishxu.kadb.Kadb
import com.flyfishxu.kadb.cert.KadbCert
import com.flyfishxu.kadb.cert.OkioFilePrivateKeyStore
import com.flyfishxu.kadb.shell.AdbShellPacket
import com.flyfishxu.kadb.shell.AdbShellStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okio.Path.Companion.toPath
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/** 키 하나를 보낸 결과. MAYBE = 보냈는데 답을 못 받아 눌렸는지 모름 */
enum class Sent { OK, NO, MAYBE }

/** 키를 보내는 길 (시험에서 바꿔 끼움) */
interface KeySender {
    val connected: Boolean
    suspend fun send(k: Key): Sent
    fun close()
}

/** 이 기기의 [무선 디버깅]에 연결해 [KeyServer] 를 띄우고 키를 보냄. 늘 127.0.0.1 로만 연결함 */
class KeyLink(private val ctx: Context, private val onLost: () -> Unit) : KeySender {
    private class Session(val adb: Kadb, val shell: AdbShellStream) { val lines = Channel<String>(Channel.UNLIMITED) }

    @Volatile private var session: Session? = null
    private val lock = Mutex()
    private var lastId = 0
    /** 쓰는 도중 사냥이 멈춰도 글자가 반만 나가지 않게, 보내기는 부른 쪽과 따로 돌림 */
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    override val connected get() = session != null

    init {
        // 비밀 키는 이 앱만 읽을 수 있고 백업되지 않는 폴더에 둠
        KadbCert.configure(OkioFilePrivateKeyStore(File(ctx.noBackupFilesDir, "adbkey.pem").absolutePath.toPath()))
    }

    suspend fun pair(port: Int, code: String) = withTimeout(15_000) { io.async { Kadb.pair(HOST, port, code, App.id) }.await() }

    suspend fun connect(port: Int) = lock.withLock {
        if (connected) return@withLock
        val adb = Kadb.create(HOST, port, connectTimeout = 5000)
        try {
            withTimeout(12_000) {
                val cmd = "CLASSPATH='${ctx.applicationInfo.sourceDir}' exec app_process /system/bin ${KeyServer::class.java.name}"
                val s = Session(adb, io.async { adb.openShell(cmd) }.await())
                thread(name = "key-read", isDaemon = true) { readLoop(s) }
                val first = s.lines.receive()
                if (first != "READY") throw IOException(first)
                session = s
            }
        } catch (e: Throwable) { thread { runCatching { adb.close() } }; throw e }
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
                    if (LINE.containsMatchIn(line)) s.lines.trySend(line)
                }
            }
        } catch (_: Exception) {}   // 연결이 끊기면 여기로 옴
        s.lines.close(IOException("연결이 끊김"))
        runCatching { s.adb.close() }
        if (session === s) { session = null; onLost() }
    }

    override suspend fun send(k: Key): Sent = lock.withLock {
        val s = session ?: return@withLock Sent.NO
        val id = ++lastId
        val answer = try {
            withTimeoutOrNull(2000) {
                io.async { s.shell.write("$id ${k.name}\n") }.await()
                // 사냥을 멈춰 못 받은 예전 답은 넘김
                var a: String
                do a = s.lines.receive() while (a.split(' ').getOrNull(1) != "$id")
                a
            }
        } catch (e: IOException) { DLog.i("  키보드: 보내다 끊김 ${e.message}"); drop(s); return@withLock Sent.MAYBE }
        when {
            answer == null -> { DLog.i("  키보드: 2초 안에 답이 없음"); drop(s); Sent.MAYBE }
            answer.startsWith("OK ") -> Sent.OK
            else -> { DLog.i("  키보드: $answer"); Sent.NO }
        }
    }

    /** 답이 없는 연결은 버리고 다시 연결하게 함 */
    private fun drop(s: Session) { if (session === s) { session = null; shut(s); onLost() } }

    /** 끊으면 KeyServer 도 입력이 닫혀 스스로 끝남 */
    override fun close() { val s = session ?: return; session = null; shut(s) }

    private fun shut(s: Session) { thread { runCatching { s.shell.close() }; runCatching { s.adb.close() } } }

    companion object {
        private const val HOST = "127.0.0.1"
        /** KeyServer 의 답만 골라냄 (시스템 경고 줄은 넘김) */
        private val LINE = Regex("^(READY$|OK |ERR |FATAL )")
    }
}
