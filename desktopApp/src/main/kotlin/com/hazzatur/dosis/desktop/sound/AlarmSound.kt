package com.hazzatur.dosis.desktop.sound

import com.hazzatur.dosis.desktop.Log
import com.hazzatur.dosis.desktop.PrivateFiles
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin

/** The reminder sound. [start] returns false when no sound could be started (the notification then asks for one). */
interface AlarmSound {
    /** Plays the alarm, looping when [loop], for at most [maxMs]. Replaces a sound that is already playing. */
    fun start(maxMs: Long, loop: Boolean = true): Boolean

    fun stop()

    val playing: Boolean
}

/** No sound (DOSIS_SOUND=off, tests). */
object SilentSound : AlarmSound {
    override fun start(maxMs: Long, loop: Boolean): Boolean = false
    override fun stop() {}
    override val playing: Boolean get() = false
}

/**
 * Plays [AlarmTone] through Java Sound on the ALSA `[default]` mixer ONLY (PipeWire/PulseAudio's default device):
 * any other mixer may be a raw `hw:` device (HDMI) that Java would grab exclusively. Falls back to
 * `pw-play --media-role=Alarm`, then `paplay`, both re-run in a loop. Loops stop after [start]'s maxMs (≤ 3 min) or
 * on [stop]. Never throws.
 */
class SystemAlarmSound(private val runtimeDir: Path?) : AlarmSound {
    private val lock = Any()
    private var generation = 0L
    private var line: SourceDataLine? = null
    private var process: Process? = null

    @Volatile
    override var playing: Boolean = false
        private set

    override fun start(maxMs: Long, loop: Boolean): Boolean {
        stop()
        val gen = synchronized(lock) { ++generation }
        val deadline = System.currentTimeMillis() + maxMs
        val pcm = AlarmTone.pcm()
        val l = openDefaultLine()
        if (l != null) {
            synchronized(lock) { line = l }
            playing = true
            thread(name = "dosis-sound", isDaemon = true) {
                try {
                    l.start()
                    do {
                        var off = 0
                        while (off < pcm.size && current(gen) && System.currentTimeMillis() < deadline) {
                            val n = minOf(CHUNK, pcm.size - off)
                            l.write(pcm, off, n)
                            off += n
                        }
                    } while (loop && current(gen) && System.currentTimeMillis() < deadline)
                    if (current(gen)) l.drain()
                } catch (e: Exception) {
                    Log.w("sound_line_failed", e::class)
                } finally {
                    runCatching { l.stop(); l.close() }
                    synchronized(lock) { if (generation == gen) { line = null; playing = false } }
                }
            }
            return true
        }
        val wav = wavFile() ?: return false
        val cmd = listOf(
            listOf("pw-play", "--media-role=Alarm", wav.toString()),
            listOf("paplay", wav.toString()),
        ).firstOrNull { canRun(it.first()) } ?: return false
        playing = true
        thread(name = "dosis-sound-cmd", isDaemon = true) {
            try {
                do {
                    val p = ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
                    synchronized(lock) { if (generation == gen) process = p else p.destroy() }
                    val left = deadline - System.currentTimeMillis()
                    val finished = left > 0 && p.waitFor(left, java.util.concurrent.TimeUnit.MILLISECONDS)
                    if (!finished) {
                        p.destroy()
                        p.waitFor(1, java.util.concurrent.TimeUnit.SECONDS)
                        break
                    }
                    if (p.exitValue() != 0) break
                } while (loop && current(gen) && System.currentTimeMillis() < deadline)
            } catch (e: Exception) {
                Log.w("sound_cmd_failed", e::class)
            } finally {
                synchronized(lock) { if (generation == gen) { process?.destroy(); process = null; playing = false } }
            }
        }
        return true
    }

    override fun stop() {
        synchronized(lock) {
            generation++
            line?.let { runCatching { it.stop(); it.flush(); it.close() } }
            line = null
            process?.destroy()
            process = null
            playing = false
        }
    }

    private fun current(gen: Long) = synchronized(lock) { generation == gen }

    /** A line on the `[default]` mixer, or null (never another mixer). */
    private fun openDefaultLine(): SourceDataLine? = try {
        val info = DataLine.Info(SourceDataLine::class.java, AlarmTone.FORMAT)
        val mixer = AudioSystem.getMixerInfo().firstOrNull { it.name.contains("[default]") }
        if (mixer == null) {
            null
        } else {
            (AudioSystem.getMixer(mixer).getLine(info) as SourceDataLine).apply { open(AlarmTone.FORMAT, AlarmTone.FORMAT.frameSize * 2048) }
        }
    } catch (e: Throwable) {
        Log.w("sound_no_default_mixer", e::class)
        null
    }

    private fun wavFile(): Path? = runCatching {
        val dir = runtimeDir ?: return null
        PrivateFiles.dir(dir)
        dir.resolve("alarm.wav").also { PrivateFiles.write(it, AlarmTone.wav()) }
    }.onFailure { Log.w("sound_wav_failed", it::class) }.getOrNull()

    private fun canRun(cmd: String): Boolean =
        System.getenv("PATH").orEmpty().split(':').any { it.isNotEmpty() && java.io.File(it, cmd).canExecute() }

    companion object {
        private const val CHUNK = 4096
    }
}

/**
 * Dosis's own alarm tone, synthesized (no third-party sound file; CC0 like any generated waveform): two soft
 * two-note chimes and a pause, 2 s, 16-bit mono 22.05 kHz.
 */
object AlarmTone {
    val FORMAT = AudioFormat(22_050f, 16, 1, true, false)

    @Volatile
    private var cached: ByteArray? = null

    fun pcm(): ByteArray = cached ?: synth().also { cached = it }

    private fun synth(): ByteArray {
        val rate = FORMAT.sampleRate.toInt()
        val total = rate * 2
        val buf = ByteBuffer.allocate(total * 2).order(ByteOrder.LITTLE_ENDIAN)
        // (start s, length s, frequency Hz)
        val notes = listOf(Triple(0.00, 0.22, 880.0), Triple(0.25, 0.30, 1318.5), Triple(0.70, 0.22, 880.0), Triple(0.95, 0.30, 1318.5))
        for (i in 0 until total) {
            val t = i.toDouble() / rate
            var v = 0.0
            for ((s, len, f) in notes) {
                val dt = t - s
                if (dt in 0.0..len) {
                    val env = minOf(1.0, dt / 0.01) * (1.0 - dt / len)
                    v += env * (sin(2 * PI * f * dt) + 0.3 * sin(4 * PI * f * dt))
                }
            }
            buf.putShort((v * 0.35 * Short.MAX_VALUE).coerceIn(-32767.0, 32767.0).toInt().toShort())
        }
        return buf.array()
    }

    /** The tone as a WAV file (for pw-play / paplay). */
    fun wav(): ByteArray {
        val data = pcm()
        val out = ByteArrayOutputStream()
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        val rate = FORMAT.sampleRate.toInt()
        h.put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        h.put("data".toByteArray()).putInt(data.size)
        out.write(h.array())
        out.write(data)
        return out.toByteArray()
    }
}
