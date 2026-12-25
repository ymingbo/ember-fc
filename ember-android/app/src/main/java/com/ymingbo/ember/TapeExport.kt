package com.ymingbo.ember

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.nio.ByteBuffer

/**
 * 磁带录音导出。
 *
 * ================= 与 Web 版的差异（必须说清楚）=================
 * Web 版（`web/src/audio/tapeMp3.ts`）用 lamejs 编 **MP3**，32 kHz / 160 kbps。
 * 安卓平台**没有 MP3 编码器** —— MediaCodec 的 `audio/mpeg` 只解不编，
 * 硬塞一个 lame 源码进 JNI 又等于凭空给核心加第三方 C 依赖。
 *
 * 所以这里用 Android 原生的 **AAC-LC + MediaMuxer**，产物是 `.m4a`（MPEG-4 容器）。
 * 采样率、声道、定位语义（「重新导出」按钮出现条件、失败后录音仍在可重试）全部照 Web，
 * 只有容器/编码格式不同 —— 这是平台能力边界，不是偷懒。
 *
 * 32 kHz 是核心 `TapeSink::SAMPLE_RATE` 的值（`contracts/hardware/tape-deck.hpp:82`），
 * AAC-LC 合法采样率表里含 32000，且 MediaCodec 支持 32 kHz 编码，无需重采样。
 * =============================================================
 */
object TapeExport {

    /** AAC 码率。Web 的 MP3 是 160 kbps，这里取相同的 160 kbps 对齐听感。 */
    private const val BIT_RATE = 160_000

    /** 编码器等待超时（微秒）。 */
    private const val TIMEOUT_US = 10_000L

    /** AAC-LC 单帧固定 1024 采样。 */
    private const val FRAME_SAMPLES = 1024

    /**
     * 把 16 bit 单声道 PCM 编码成 AAC 并写进 [uri]。
     *
     * @param samples 核心给出的录音 PCM（int16 小端，单声道）
     * @param sampleRate 采样率，核心是 32000
     * @param context 用来拿 ContentResolver 打开 uri
     * @return 成功返回 null；失败返回给界面显示的错误文案
     */
    fun encodeToM4a(
        context: Context,
        samples: ShortArray,
        sampleRate: Int,
        uri: Uri,
    ): String? {
        if (samples.isEmpty()) return "这次没有录到音频"

        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1

        try {
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                sampleRate,
                1,
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAME_SAMPLES * 2)
                /* 单声道 + AAC-LC：部分设备默认按立体声开编，显式钉死声道数避免容器头不一致。 */
                setInteger(MediaFormat.KEY_CHANNEL_COUNT, 1)
            }

            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            /* 🔴 2026-12-24 第三方审查 P1-7：ParcelFileDescriptor 以前从不 close，
               每次导出泄漏一个 fd（Android 单进程上限通常 1024，且 StrictMode 会报
               AFileDescriptorLeak）。用 use 包住，muxer 的 stop/release 在 finally 里，
               比 use 块更晚执行 —— 所以 muxer 在 finally 释放时 fd 还开着，顺序安全。 */
            val fd = context.contentResolver.openFileDescriptor(uri, "w")
                ?: return "无法写入文件"
            fd.use { pfd ->
            /* MediaMuxer 的 openFileDescriptor 版本接受 FileDescriptor；直接传 fd.fd(Int) 编不过。 */
            muxer = MediaMuxer(
                pfd.fileDescriptor,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
            )

            val bufferInfo = MediaCodec.BufferInfo()
            var offset = 0
            var inputDone = false
            /* 🔴 2026-12-24 二手审查 P1-7b（上一轮 P1-7 的整改回归）：
               上一轮顺手加的 60 秒上限是**静默截断** —— 核心 ember_tape_get_recording
               返回整段录音且无上限，Web 侧 tapeMp3.ts 也是遍历 samples.length 全量，
               安卓只编前 60 秒、导出成功后还调 markTapeExported 让界面显示「已导出」。
               录 3 分钟只导出 60 秒且没有任何提示 → 已删除该上限，与 Web 口径一致。
               死循环防护不靠截断：终止只由 offset 走完 samples.size 与编码器 EOS 决定。 */

            while (true) {
                /* ---- 喂输入 ---- */
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inBuf = codec.getInputBuffer(inIndex)
                        if (inBuf == null) {
                            /* 🔴 P1-7：getInputBuffer 返回 null 是**瞬态**（编码器还没给 buffer），
                               以前直接落进 else 分支发 EOS —— 录音被截断还没有任何错误提示。
                               空提交一帧，下一轮再取；真正的 EOS 只由 offset 决定。 */
                            codec.queueInputBuffer(inIndex, 0, 0, 0, 0)
                        } else if (offset < samples.size) {
                            inBuf.clear()
                            val count = minOf(FRAME_SAMPLES, samples.size - offset)
                            /* ShortArray → ByteBuffer：AAC 编码器吃 PCM 16bit，按 native 序写即可。 */
                            val sh = inBuf.asShortBuffer()
                            sh.put(samples, offset, count)
                            offset += count
                            codec.queueInputBuffer(
                                inIndex,
                                0,
                                count * 2,
                                /* 时间戳按「已喂入采样数 / 采样率」换算成微秒 */
                                (offset.toLong() * 1_000_000L) / sampleRate,
                                0,
                            )
                        } else {
                            codec.queueInputBuffer(
                                inIndex,
                                0,
                                0,
                                (offset.toLong() * 1_000_000L) / sampleRate,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        }
                    }
                }

                /* ---- 取输出 ---- */
                val outIndex = codec.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                when {
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        /* 输入喂完且编码器没回数据，说明要等到 EOS；继续循环即可。 */
                    }
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        trackIndex = muxer?.addTrack(codec.outputFormat) ?: -1
                        muxer?.start()
                        muxerStarted = trackIndex >= 0
                    }
                    outIndex >= 0 -> {
                        val outBuf: ByteBuffer? = codec.getOutputBuffer(outIndex)
                        if (outBuf != null && bufferInfo.size > 0 && muxerStarted) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            /* 编码器输出的 AAC 帧头不能直接进 MP4，必须去掉。 */
                            val payload = ByteBuffer.allocate(bufferInfo.size)
                            payload.put(outBuf)
                            payload.flip()
                            muxer?.writeSampleData(trackIndex, payload, bufferInfo)
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            return null
                        }
                    }
                }
            }
            }   // fd.use 结束
        } catch (e: Exception) {
            return "导出音频失败，录音仍在，可以重试（${e.message ?: e::class.simpleName}）"
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
        }
    }
}
