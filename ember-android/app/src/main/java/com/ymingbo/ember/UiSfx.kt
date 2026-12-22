package com.ymingbo.ember

/*
 * ------------------------------------------------------------------------
 * 名称：UiSfx.kt
 * 说明：界面音效。按钮、开关、档位切换时发出的机械声（安卓版）。
 *
 *   移植自 Web 版 `audio/uiSfx.ts`，**同一套音色定义**：
 *     key()    普通按键：220Hz 方波 35ms              ← 所有按钮按下
 *     toggle() 拨杆：330/240Hz 方波 + 噪声 45ms       ← 开关（开/关音高不同）
 *     pick()   档位/下拉：420Hz 三角波 40ms           ← 选了某个选项
 *     relay()  继电器：噪声 45ms + 140Hz 方波         ← 开机/复位这类重动作
 *     paper()  纸张：连响四下噪声                     ← 打印、软盘弹出
 *     deny()   拒绝：180→90Hz 锯齿波 160ms            ← 操作不可用
 *
 *   为什么单独一个类、**整套播放都自己管**（2026-12-22 v136 先生指示「ui 音效就应该独立出来」）：
 *     · 音色定义独立：Web 版 uiSfx 是**合成音**（Oscillator + 滤波噪声），
 *       而 PeripheralSound 播的是 mechanical.wav 区间剪辑，素材不同。
 *     · **播放也独立**：自己一个 SoundPool —— 不引用 PeripheralSound 的任何字段。
 *       之前借用 PeripheralSound.playPcm 时，按钮音效要跟软驱/打印机/磁带挤同一个
 *       executor 单线程排队（外设 write 还可能阻塞几百 ms），声音就迟到几百毫秒，
 *       听感是「时有时无 / 跟点击不同步」。独立之后谁改外设音效都不会波及按钮音。
 *     · 界面音效必须与「模拟器输出音频」彻底隔离 —— 同 Web 版 uiSfx.ts 头注释。
 *
 *   ⚠️ 2026-12-22 v141 起改用系统 SoundPool 播放。
 *      根因：原来的 AudioAttributes 通道选错了 —— `USAGE_GAME` 在这台手机上不出声，
 *      换成 SoundPool 的 `USAGE_ASSISTANCE_SONIFICATION`（系统提示音通道）就正常
 *      且完全同步。v132–v140 的参数/数据/状态/时序日志其实全对（peak=9956、
 *      write 满、playState=3），只是声音没路由到扬声器。
 *      ⇒ 教训：日志全正常但听不到，先查 usage 通道，别先怀疑数据或时序。
 *      合成 PCM 写成 16-bit 单声道 WAV 存 cacheDir，SoundPool.load → play(id)。
 *
 *   什么时候响：只在用户主动操作控件时（按下即响）。
 * ------------------------------------------------------------------------
 */

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * 界面音效合成播放器。
 *
 * 线程模型：合成在调用线程（几十微秒），播放交给系统 SoundPool 混音。
 */
class UiSfx(context: Context) {

    private val TAG = "UiSfx"

    /** 应用 Context（持有 cacheDir 用于写 WAV）。 */
    private val appContext: Context = context.applicationContext

    /** 采样率取 24000，与 PeripheralSound 一致，少一套参数。 */
    private val sampleRate = 24000

    /**
     * 播放音量（左右声道）。
     * 2026-12-22 先生反馈按键音太大：1f → 0.3f（v143）→ 0.14f（v146，仍偏大，再调小）。
     */
    private val PLAY_VOLUME = 0.14f

    /* ---------------- 播放（系统 SoundPool 通路，完全不碰 PeripheralSound） ---------------- */

    /*
     * 2026-12-22 v141 起改用系统 SoundPool。
     *
     * 背景：v132–v140 自建 AudioTrack 的日志一切正常（state=1 play=3 n=1080
     * minBuf=3856、write 2160/2160、peak=9956、尾巴 45+500ms play=2）却完全无声
     * —— 根因是 usage 通道选错（USAGE_GAME 在这台手机上不出声），换成系统提示音
     * 通道 USAGE_ASSISTANCE_SONIFICATION 后正常且与点击完全同步。
     * 现在的做法：音效合成一次 → 写 16-bit 单声道 WAV 到 cacheDir → load → play(id)。
     */
    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()

    /** 音效名 → SoundPool sampleId。 */
    private val ids = ConcurrentHashMap<String, Int>()

    /** 音效名 → 是否 load 完成。 */
    private val ready = ConcurrentHashMap<String, Boolean>()

    /** 加载完成前点到的音效名，load 完成后立刻补播一次。 */
    @Volatile
    private var pendingPlay: String? = null

    init {
        soundPool.setOnLoadCompleteListener { _, sampleId, status ->
            val name = ids.entries.firstOrNull { it.value == sampleId }?.key
            if (status != 0) {
                log("load FAILED status=$status id=$sampleId")
            } else if (name != null) {
                ready[name] = true
                log("loaded $name id=$sampleId")
                if (pendingPlay == name) {
                    pendingPlay = null
                    playNow(name)
                }
            }
        }

        /* 构造时就预加载全部音效。
           SoundPool.load 是异步的：之前是第一次点击才加载，加载完成前那次点击
           只 load 不播（第一次没声，第二次才有）。提前加载后第一次点击就 ready。 */
        loadSound("key") { build { tone(220.0, 0.035, Wave.SQUARE, 0.35) } }
        loadSound("toggle:true") { build {
            tone(330.0, 0.045, Wave.SQUARE, 0.35)
            noise(0.018, 0.20, 4000.0)
        } }
        loadSound("toggle:false") { build {
            tone(240.0, 0.045, Wave.SQUARE, 0.35)
            noise(0.018, 0.20, 4000.0)
        } }
        loadSound("pick") { build { tone(420.0, 0.04, Wave.TRIANGLE, 0.35) } }
        loadSound("relay") { build {
            noise(0.045, 0.45, 900.0)
            tone(140.0, 0.045, Wave.SQUARE, 0.35)
        } }
        loadSound("paper") { build {
            /* Web 版用 setTimeout 每隔 105ms 响一下，共 4 下。
               这里直接合成：在 PCM 里按 105ms 偏移叠 4 段噪声。 */
            for (i in 0 until 4) noise(0.055, 0.30, 3200.0, offsetSec = i * 0.105)
        } }
        loadSound("deny") { build { tone(180.0, 0.16, Wave.SAW, 0.35, slideTo = 90.0) } }
    }

    /** 把一段 PCM 写成 16-bit 单声道 WAV 文件。 */
    private fun writeWav(file: File, pcm: ShortArray) {
        val dataBytes = pcm.size * 2
        val totalBytes = 44 + dataBytes
        val buf = ByteBuffer.allocate(totalBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray())
        buf.putInt(totalBytes - 8)
        buf.put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray())
        buf.putInt(16)                     // subchunk1 size
        buf.putShort(1)                    // PCM
        buf.putShort(1)                    // mono
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * 2)         // byte rate
        buf.putShort(2)                    // block align
        buf.putShort(16)                   // bits per sample
        buf.put("data".toByteArray())
        buf.putInt(dataBytes)
        for (v in pcm) buf.putShort(v)
        file.writeBytes(buf.array())
    }

    /** 合成一条音效并准备播放：写 WAV → SoundPool.load（异步）→ 回调里置 ready。 */
    private fun loadSound(name: String, block: () -> ShortArray) {
        val pcm = block()
        if (pcm.isEmpty()) { log("empty pcm $name"); return }
        val safeName = name.replace(':', '_')
        val f = File(appContext.cacheDir, "uisxf_$safeName.wav")
        writeWav(f, pcm)
        val id = soundPool.load(f.absolutePath, 1)
        if (id <= 0) {
            log("load FAILED id=$id $name")
            return
        }
        ids[name] = id
        log("load $name id=$id pcm=${pcm.size}")
    }

    private fun playNow(name: String) {
        val id = ids[name] ?: return
        if (id <= 0) return
        val stream = soundPool.play(id, PLAY_VOLUME, PLAY_VOLUME, 1, 0, 1f)
        if (stream == 0) {
            log("play FAILED stream=0 $name")
        } else {
            log("play $name id=$id stream=$stream")
        }
    }

    /* ---------------- 音色定义（逐条对齐 Web 版 uiSfx.ts） ---------------- */

    /** 普通按键：短促方波，像键帽触底。 */
    fun key() = play("key")

    /** 开关拨动：加一点噪声，像拨杆滑过卡位。 */
    fun toggle(on: Boolean) = play(if (on) "toggle:true" else "toggle:false")

    /** 档位切换 / 下拉选择：比 key 高一档，区分「选了」和「按了」。 */
    fun pick() = play("pick")

    /** 继电器吸合：模拟器开机第一步的声音，也用于截图这类重动作。 */
    fun relay() = play("relay")

    /** 纸张：连响四下，用于打印、软盘弹出。 */
    fun paper() = play("paper")

    /** 拒绝：操作不可用时的一声低哑提示。 */
    fun deny() = play("deny")

    /* ---------------- 合成（对应 Web 版 tone() / noise()） ---------------- */

    private enum class Wave { SQUARE, TRIANGLE, SAW }

    /**
     * 合成器：把若干音叠到一条 PCM 缓冲上。
     *
     * Web 版是 OscillatorNode 连 GainNode 再 exponentialRampToValueAtTime 到 0.0001，
     * 这里手工做同样的包络：线性起音 + 指数衰减。
     */
    private class Builder(private val sampleRate: Int) {
        private val events = ArrayList<Event>()

        fun tone(
            freq: Double,
            dur: Double,
            wave: Wave,
            gain: Double,
            slideTo: Double? = null,
            offsetSec: Double = 0.0,
        ) {
            events.add(Event.Tone(offsetSec, freq, dur, wave, gain, slideTo))
        }

        fun noise(dur: Double, gain: Double, lowpass: Double, offsetSec: Double = 0.0) {
            events.add(Event.Noise(offsetSec, dur, gain, lowpass))
        }

        fun finish(): ShortArray {
            val totalSec = events.maxOfOrNull { it.offset + it.dur } ?: 0.0
            val n = max(1, (totalSec * sampleRate).toInt() + sampleRate / 100)
            val out = DoubleArray(n)

            for (e in events) {
                when (e) {
                    is Event.Tone -> synthTone(out, e)
                    is Event.Noise -> synthNoise(out, e)
                }
            }

            /* 归一化到 16 位。单个音增益本身很小（0.03~0.14），
               不放大就能听见；这里直接按 32767 换算，超出则钳位。 */
            return ShortArray(n) { i ->
                (out[i].coerceIn(-1.0, 1.0) * 32767.0).roundToInt().toShort()
            }
        }

        private fun synthTone(out: DoubleArray, e: Event.Tone) {
            val start = (e.offset * sampleRate).toInt()
            val len = max(1, (e.dur * sampleRate).toInt())
            val end = min(out.size, start + len)

            for (i in start until end) {
                val t = (i - start).toDouble() / sampleRate
                val p = t / e.dur                      // 0..1
                // 频率从 freq 指数滑到 slideTo（对应 exponentialRampToValueAtTime）
                val f = if (e.slideTo != null) {
                    e.freq * (max(20.0, e.slideTo) / e.freq).pow(p)
                } else e.freq
                val phase = 2.0 * PI * f * t
                val v = when (e.wave) {
                    Wave.SQUARE -> if (sin(phase) >= 0) 1.0 else -1.0
                    Wave.TRIANGLE -> 2.0 / PI * kotlin.math.asin(sin(phase))
                    Wave.SAW -> 2.0 * (t * f - kotlin.math.floor(0.5 + t * f))
                }
                // 包络：起音 2ms 线性升到 gain，之后指数衰减到 ~0（Web 版指数 ramp 到 0.0001）
                /* 包络：起音 1.5ms 线性升到满幅，之后指数衰减。
                   原来写的 exp(-5.0*p) 在 p=1 时只剩 0.0067（-43dB），
                   再乘 gain 就小到听不见 —— 2026-12-22 先生反馈「完全没有音效」，
                   这是其中一个原因。改成 exp(-3.2*p)：收尾仍有 -28dB，
                   既听得到「哒」的一声，又不是硬切断。 */
                val attack = min(1.0, t / 0.0015)
                val decay = exp(-3.2 * p) * (1.0 - p * 0.10)
                out[i] += v * e.gain * attack * decay
            }
        }

        private fun synthNoise(out: DoubleArray, e: Event.Noise) {
            val start = (e.offset * sampleRate).toInt()
            val len = max(1, (e.dur * sampleRate).toInt())
            val end = min(out.size, start + len)

            /* 一阶低通滤波（对应 BiquadFilter lowpass）：
               y[n] = y[n-1] + a * (x[n] - y[n-1])，a 由截止频率换算。 */
            val rc = 1.0 / (2.0 * PI * e.lowpass)
            val dt = 1.0 / sampleRate
            val a = dt / (rc + dt)
            var y = 0.0

            for (i in 0 until len) {
                if (start + i >= out.size) break
                val p = i.toDouble() / len
                val x = Random.nextDouble(-1.0, 1.0)
                y += a * (x - y)
                val attack = min(1.0, i.toDouble() / (0.001 * sampleRate))
                val decay = exp(-3.2 * p)
                out[start + i] += y * e.gain * attack * decay
            }
        }
    }

    private sealed class Event {
        abstract val offset: Double
        abstract val dur: Double

        class Tone(
            override val offset: Double,
            val freq: Double,
            override val dur: Double,
            val wave: Wave,
            val gain: Double,
            val slideTo: Double?,
        ) : Event()

        class Noise(
            override val offset: Double,
            override val dur: Double,
            val gain: Double,
            val lowpass: Double,
        ) : Event()
    }

    private inline fun build(block: Builder.() -> Unit): ShortArray =
        Builder(sampleRate).apply(block).finish()

    /** 调试日志（只在 logcat 里看）。 */
    private fun log(msg: String) {
        try {
            android.util.Log.d(TAG, msg)
        } catch (_: Throwable) {}
    }

    /**
     * 播一个音效（音效已在构造时预加载）。
     * 万一还没 load 完：记下名字，OnLoadCompleteListener 里补播一次。
     */
    private fun play(name: String) {
        if (ready[name] == true) {
            playNow(name)
        } else {
            pendingPlay = name
        }
    }

    /** 释放。Activity 销毁时调用。 */
    fun release() {
        pendingPlay = null
        runCatching { soundPool.release() }
        ids.clear()
        ready.clear()
    }

    companion object {
        /** 全应用共享单例（懒创建）。 */
        @Volatile
        private var instance: UiSfx? = null

        fun get(context: Context): UiSfx {
            return instance ?: synchronized(this) {
                instance ?: UiSfx(context.applicationContext).also { instance = it }
            }
        }

        /**
         * 便捷入口：按钮按下响一声 `key()`。
         *
         * Web 版用事件委托自动给所有 <button> 发声；Compose 没有这种
         * 全局委托，所以这里提供一个静态函数，各按钮组件在 onClick 里调一次。
         */
        fun click(context: Context) {
            runCatching { get(context).key() }
        }
    }

    /** 便捷实例方法：按钮按下响一声。 */
    fun click() = key()
}
