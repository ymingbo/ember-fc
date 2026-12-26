package com.ymingbo.ember

import android.content.Context
import java.io.File

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/** 文件读写和导出按提交顺序执行，避免阻塞动画及重复拼接内存副本。 */
internal object DiagLog {
    private const val LIMIT = 512 * 1024
    private val io = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val clock = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private var file: File? = null
    private val recent = ArrayDeque<String>()
    private var failed = false

    fun init(context: Context) {
        if (!BuildConfig.DIAGNOSTICS || file != null) return
        file = File(context.filesDir, "diag.log")
        i("Ember", "v${BuildConfig.VERSION_CODE}")
    }

    fun i(tag: String, msg: String) {
        if (!BuildConfig.DIAGNOSTICS) return
        val f = file ?: return
        val now = Date()
        io.executor.execute {
            val line = "${clock.format(now)} $tag: ${msg.take(4096)}\n"
            recent.addLast(line)
            if (recent.size > 800) recent.removeFirst()
            runCatching {
                val bytes = line.toByteArray()
                if (f.length() + bytes.size > LIMIT) {
                    val data = f.readBytes()
                    val start = data.size - LIMIT / 2
                    val cut = (start until data.size).firstOrNull { data[it] == 10.toByte() }
                    f.writeBytes(data.copyOfRange((cut ?: (data.size - 1)) + 1, data.size))
                }
                f.appendBytes(bytes)
            }.onFailure { failed = true }
        }
    }

    suspend fun dump(): String = withContext(io) {
        val f = file ?: return@withContext ""
        if (!failed) runCatching { f.readText() }.getOrNull()?.let { return@withContext it }
        recent.joinToString("")
    }

    suspend fun clear(): Boolean = withContext(io) {
        val f = file ?: return@withContext false
        runCatching {
            f.writeText("")
            recent.clear()
            failed = false
        }.isSuccess
    }
}
