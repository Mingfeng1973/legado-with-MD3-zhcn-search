package io.legado.app.feature.reader.platform

import android.os.SystemClock
import splitties.init.appCtx
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * v117 诊断版专用：记录手指、fling、帧绘制、页窗口提交等时序。
 *
 * 日志写入放在独立守护线程，避免录制诊查时把文件 I/O 施加到主线程、反过来制造丢帧。
 * 正常发布版本应移除本对象及诊断开关。
 */
internal object ReaderScrollTrace {
    private const val PRIMARY_PATH = "/sdcard/Download/DSH-Go/scroll-trace.log"
    private const val SESSION_END = "\u0000END"

    private class Session {
        val queue = LinkedBlockingQueue<String>()
    }

    @Volatile
    private var session: Session? = null

    @Synchronized
    fun beginSession(header: String) {
        session?.let { old -> old.queue.offer(SESSION_END) }
        val current = Session()
        session = current
        Thread({ writeLoop(current, header) }, "reader-scroll-trace").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun endSession() {
        session?.let { old ->
            old.queue.offer(SESSION_END)
            session = null
        }
    }

    fun event(tag: String, data: String) {
        val active = session ?: return
        val elapsedMs = SystemClock.elapsedRealtimeNanos() / 1_000_000.0
        val wallMs = System.currentTimeMillis()
        active.queue.offer(
            String.format(Locale.US, "%.3f\t%d\t%s\t%s", elapsedMs, wallMs, tag, data)
        )
    }

    private fun writeLoop(current: Session, header: String) {
        val candidates = buildList {
            add(File(PRIMARY_PATH))
            appCtx.getExternalFilesDir(null)?.let { add(File(it, "scroll-trace.log")) }
            add(File(appCtx.filesDir, "scroll-trace.log"))
        }
        var writer: BufferedWriter? = null
        for (file in candidates) {
            try {
                file.parentFile?.mkdirs()
                val opened = BufferedWriter(FileWriter(file, false))
                opened.write(
                    String.format(
                        Locale.US,
                        "%.3f\t%d\tSESSION\tpath=%s | %s",
                        SystemClock.elapsedRealtimeNanos() / 1_000_000.0,
                        System.currentTimeMillis(),
                        file.absolutePath,
                        header,
                    )
                )
                opened.newLine()
                writer = opened
                break
            } catch (_: Throwable) {
                writer = null
            }
        }
        val output = writer ?: return
        var pending = 1
        try {
            while (true) {
                val line = current.queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                if (line == SESSION_END) break
                output.write(line)
                output.newLine()
                pending++
                if (pending >= 16) {
                    output.flush()
                    pending = 0
                }
            }
        } catch (_: Throwable) {
            // 诊断日志失败不应影响阅读。
        } finally {
            try {
                output.flush()
                output.close()
            } catch (_: Throwable) {
            }
        }
    }
}
