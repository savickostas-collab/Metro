package com.kosta.clamshell

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Original background music, synthesised on the phone the first time it's needed and
 * cached. Each track is a short seamless loop (rendered twice, second pass kept, so
 * reverb tails wrap around the loop point).
 */
object MusicSynth {
    const val RATE = 32000
    const val HOME = 0
    const val AQUA = 1
    const val SUNSET = 2
    const val STARRY = 3
    const val SAKURA = 4
    const val CHIP = 5
    const val PLAZA_DAY = 6
    const val PLAZA_NIGHT = 7
    const val PLAZA_SNOW = 8
    const val COUNT = 9

    private enum class Inst { EPIANO, VIBES, BELL, MUSICBOX, PLUCK, SQUARE, SQUARE50, TRI, SUB, SAWBASS, PAD, LEAD, KICK, SNARE, HAT, SHAKER, RIM, WOOD, SOFTKICK }

    private class Note(val step: Float, val len: Float, val midi: Int, val vel: Float, val inst: Inst, val pan: Float)

    private class Song(val bpm: Float, val stepsPerBar: Int, val bars: Int) {
        val notes = ArrayList<Note>()
        var reverb = 0.22f
        fun add(step: Float, len: Float, midi: Int, vel: Float, inst: Inst, pan: Float = 0f) {
            notes.add(Note(step, len, midi, vel, inst, pan))
        }
        /** Melody notation: "A5/4 C6/2 ./2" — note name + octave, "/" length in 16th steps, "." = rest. */
        fun melody(startBar: Int, text: String, inst: Inst, vel: Float, pan: Float = 0f) {
            var s = (startBar * stepsPerBar).toFloat()
            for (tok in text.trim().split(Regex("\\s+"))) {
                if (tok.isEmpty()) continue
                val parts = tok.split('/')
                val len = parts.getOrNull(1)?.toFloat() ?: 2f
                if (parts[0] != ".") add(s, len, midiOf(parts[0]), vel, inst, pan)
                s += len
            }
        }
    }

    private fun midiOf(n: String): Int {
        val names = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11)
        var i = 0
        var v = names[n[i++]] ?: 0
        while (i < n.length && (n[i] == '#' || n[i] == 'b')) { v += if (n[i] == '#') 1 else -1; i++ }
        val oct = n.substring(i).toInt()
        return 12 * (oct + 1) + v
    }

    private fun chord(root: String, vararg intervals: Int): IntArray {
        val r = midiOf(root)
        return IntArray(intervals.size) { r + intervals[it] }
    }

    private val MAJ7 = intArrayOf(0, 4, 7, 11)
    private val MIN7 = intArrayOf(0, 3, 7, 10)
    private val DOM7 = intArrayOf(0, 4, 7, 10)
    private val MAJ = intArrayOf(0, 4, 7)
    private val MIN = intArrayOf(0, 3, 7)

    // ------------------------------------------------------------------ songs

    private fun song(id: Int): Song = when (id) {
        AQUA -> aqua()
        SUNSET -> sunset()
        STARRY -> starry()
        SAKURA -> sakura()
        CHIP -> chip()
        PLAZA_DAY -> plazaDay()
        PLAZA_NIGHT -> plazaNight()
        PLAZA_SNOW -> plazaSnow()
        else -> home()
    }

    private fun home(): Song {
        val s = Song(104f, 16, 8)
        val chords = listOf(
            listOf("F3" to MAJ7), listOf("D3" to MIN7), listOf("G3" to MIN7), listOf("C3" to DOM7),
            listOf("F3" to MAJ7), listOf("A3" to MIN7, "D3" to DOM7), listOf("G3" to MIN7, "C3" to DOM7), listOf("F3" to MAJ7),
        )
        for ((bar, cs) in chords.withIndex()) {
            val half = if (cs.size == 2) 8 else 16
            for ((k, ch) in cs.withIndex()) {
                val root = midiOf(ch.first)
                val st = bar * 16 + k * 8
                val voicing = ch.second.map { root + 12 + it }.map { if (it > 72) it - 12 else it }
                val hits = if (half == 16) listOf(0f to 3f, 3f to 3f, 6f to 4f, 10f to 2f, 12f to 4f) else listOf(0f to 3f, 3f to 3f, 6f to 2f)
                for ((h, l) in hits) for (n in voicing) s.add(st + h, l, n, 0.20f, Inst.EPIANO, -0.15f)
                // bossa bass: root, fifth
                val bassRoot = root - 12 + (if (root - 12 < 36) 12 else 0)
                if (half == 16) {
                    s.add(st + 0f, 6f, bassRoot, 0.55f, Inst.SUB); s.add(st + 6f, 2f, bassRoot + 7, 0.45f, Inst.SUB)
                    s.add(st + 8f, 6f, bassRoot, 0.5f, Inst.SUB); s.add(st + 14f, 2f, bassRoot + 7, 0.45f, Inst.SUB)
                } else {
                    s.add(st + 0f, 6f, bassRoot, 0.55f, Inst.SUB); s.add(st + 6f, 2f, bassRoot + 7, 0.45f, Inst.SUB)
                }
            }
            for (i in 0 until 16) s.add(bar * 16f + i, 1f, 0, if (i % 4 == 0) 0.22f else 0.13f, Inst.SHAKER, 0.3f)
            for (i in listOf(3, 6, 10, 13)) s.add(bar * 16f + i, 1f, 0, 0.25f, Inst.RIM, -0.2f)
            s.add(bar * 16f, 2f, 0, 0.35f, Inst.SOFTKICK); s.add(bar * 16f + 8, 2f, 0, 0.28f, Inst.SOFTKICK)
        }
        val mel = listOf(
            "A5/4 C6/2 A5/2 G5/4 F5/4", "E5/6 F5/2 A5/8", "Bb5/4 A5/2 G5/2 F5/4 D5/4", "E5/6 G5/2 C6/6 ./2",
            "A5/4 C6/2 E6/2 D6/4 C6/4", "C6/6 A5/2 F#5/8", "G5/4 Bb5/2 A5/2 G5/4 E5/4", "F5/12 ./4",
        )
        mel.forEachIndexed { i, m -> s.melody(i, m, Inst.VIBES, 0.42f, 0.15f) }
        return s
    }

    private fun aqua(): Song {
        val s = Song(92f, 16, 8)
        s.reverb = 0.34f
        val prog = listOf(chord("C4", 0, 4, 7, 11, 14), chord("F3", 0, 4, 7, 11, 18), chord("A3", 0, 3, 7, 10, 14), chord("G3", 0, 4, 7, 9, 14),
            chord("C4", 0, 4, 7, 11, 14), chord("F3", 0, 4, 7, 11, 18), chord("D4", 0, 3, 7, 10), chord("G3", 0, 4, 7, 11, 14))
        val rnd = Random(11)
        for ((bar, c) in prog.withIndex()) {
            val st = bar * 16f
            for (n in c) s.add(st, 16f, n, 0.12f, Inst.PAD)
            s.add(st, 8f, c[0] - 12, 0.4f, Inst.SUB); s.add(st + 10, 6f, c[0] - 12, 0.35f, Inst.SUB)
            val arp = c.map { it + 24 }.let { if (it.size > 4) it.take(5) else it }
            for (i in 0 until 8) {
                val n = arp[(i * 2 + bar) % arp.size]
                s.add(st + i * 2, 3f, if (n > 96) n - 12 else n, 0.16f, Inst.BELL, if (i % 2 == 0) -0.4f else 0.4f)
            }
            repeat(3) {
                val step = st + 1 + rnd.nextInt(14)
                s.add(step, 2f, c[rnd.nextInt(c.size)] + 36 - (if (rnd.nextBoolean()) 12 else 0), 0.14f, Inst.PLUCK, rnd.nextFloat() * 1.4f - 0.7f)
            }
            s.add(st, 2f, 0, 0.3f, Inst.SOFTKICK); s.add(st + 10, 2f, 0, 0.22f, Inst.SOFTKICK)
            for (i in 0 until 8) s.add(st + i * 2 + 1, 1f, 0, 0.1f, Inst.SHAKER, 0.35f)
        }
        val mel = listOf("E6/8 D6/4 G5/4", "A5/12 ./4", "C6/8 B5/4 A5/4", "G5/16", "E6/4 G6/4 B6/8", "A6/12 ./4", "F6/4 D6/4 A5/8", "B5/8 D6/8")
        mel.forEachIndexed { i, m -> s.melody(i, m, Inst.LEAD, 0.24f, 0.1f) }
        return s
    }

    private fun sunset(): Song {
        val s = Song(100f, 16, 8)
        s.reverb = 0.26f
        val prog = listOf("A2" to MIN, "F2" to MAJ, "C3" to MAJ, "G2" to MAJ, "A2" to MIN, "F2" to MAJ, "C3" to MAJ, "G2" to MAJ)
        for ((bar, ch) in prog.withIndex()) {
            val st = bar * 16f
            val root = midiOf(ch.first)
            for (i in 0 until 8) s.add(st + i * 2, 1.6f, root + if (i % 2 == 1) 12 else 0, 0.42f, Inst.SAWBASS)
            val tones = ch.second.map { root + 24 + it } + (root + 36)
            val up = tones + tones.reversed().drop(1).dropLast(1)
            for (i in 0 until 16) s.add(st + i, 1f, up[i % up.size] + 12, 0.08f, Inst.SQUARE, if (i % 2 == 0) -0.5f else 0.5f)
            for (n in ch.second) s.add(st, 16f, root + 24 + n, 0.11f, Inst.PAD)
            s.add(st, 2f, 0, 0.7f, Inst.KICK); s.add(st + 8, 2f, 0, 0.7f, Inst.KICK)
            s.add(st + 4, 2f, 0, 0.45f, Inst.SNARE); s.add(st + 12, 2f, 0, 0.45f, Inst.SNARE)
            for (i in 0 until 8) s.add(st + i * 2 + 1, 1f, 0, 0.18f, Inst.HAT, 0.25f)
        }
        val mel = listOf("E5/6 D5/2 C5/4 A4/4", "C5/6 A4/2 F4/8", "G4/4 C5/4 E5/4 G5/4", "F5/6 E5/2 D5/8",
            "E5/6 D5/2 C5/4 E5/4", "A5/8 G5/4 F5/4", "E5/4 G5/4 C6/8", "B5/6 A5/2 G5/8")
        mel.forEachIndexed { i, m -> s.melody(i, m, Inst.LEAD, 0.3f) }
        return s
    }

    private fun starry(): Song {
        val s = Song(76f, 12, 8)
        s.reverb = 0.38f
        val prog = listOf("D3" to MAJ, "B2" to MIN, "G2" to MAJ, "A2" to MAJ, "D3" to MAJ, "B2" to MIN, "G2" to MAJ, "D3" to MAJ)
        for ((bar, ch) in prog.withIndex()) {
            val st = bar * 12f
            val r = midiOf(ch.first) + 12
            val third = r + ch.second[1]; val fifth = r + 7
            val pat = listOf(r, fifth, third + 12, fifth, r + 12, fifth)
            pat.forEachIndexed { i, n -> s.add(st + i * 2, 4f, n, 0.2f, Inst.MUSICBOX, -0.2f) }
            for (n in ch.second) s.add(st, 12f, midiOf(ch.first) + 12 + n, 0.07f, Inst.PAD)
        }
        val mel = listOf("F#5/4 A5/4 D6/4", "C#6/4 B5/4 F#5/4", "G5/4 B5/4 D6/4", "E6/8 C#6/4",
            "D6/4 F#6/4 A6/4", "F#6/6 E6/2 D6/4", "B5/4 D6/2 C#6/6", "D6/12")
        mel.forEachIndexed { i, m -> s.melody(i, m, Inst.MUSICBOX, 0.36f, 0.2f) }
        return s
    }

    private fun sakura(): Song {
        val s = Song(84f, 16, 8)
        s.reverb = 0.32f
        val prog = listOf("E2" to MIN, "C2" to MAJ, "D2" to MAJ, "B1" to MIN, "E2" to MIN, "C2" to MAJ, "D2" to MAJ, "E2" to MIN)
        for ((bar, ch) in prog.withIndex()) {
            val st = bar * 16f
            val r = midiOf(ch.first) + 12
            val arp = listOf(r, r + 7, r + 12, r + 12 + ch.second[1], r + 19, r + 12 + ch.second[1], r + 12, r + 7)
            arp.forEachIndexed { i, n -> s.add(st + i * 2, 3f, n, 0.2f, Inst.PLUCK, -0.3f) }
            for (n in ch.second) s.add(st, 16f, r + 12 + n, 0.07f, Inst.PAD)
            s.add(st, 1f, 0, 0.25f, Inst.WOOD, 0.3f); s.add(st + 6, 1f, 0, 0.18f, Inst.WOOD, 0.3f); s.add(st + 10, 1f, 0, 0.2f, Inst.WOOD, 0.3f)
        }
        val mel = listOf("E5/2 G5/2 A5/4 B5/8", "D6/4 B5/4 A5/8", "G5/2 A5/2 B5/4 D6/4 E6/4", "D6/8 B5/8",
            "E6/4 D6/2 B5/2 A5/8", "G5/4 A5/4 E5/8", "D5/2 E5/2 G5/4 A5/4 B5/4", "E5/16")
        mel.forEachIndexed { i, m -> s.melody(i, m, Inst.PLUCK, 0.5f, 0.15f) }
        return s
    }

    private fun chip(): Song {
        val s = Song(130f, 16, 8)
        s.reverb = 0.12f
        val prog = listOf("C3" to MAJ, "A2" to MIN, "F2" to MAJ, "G2" to MAJ, "C3" to MAJ, "A2" to MIN, "F2" to MAJ, "G2" to MAJ)
        for ((bar, ch) in prog.withIndex()) {
            val st = bar * 16f
            val r = midiOf(ch.first)
            for (i in 0 until 8) s.add(st + i * 2, 1.7f, r + if (i % 2 == 1) 12 else 0, 0.5f, Inst.TRI)
            val tones = ch.second.map { r + 24 + it }
            for (i in 0 until 16) s.add(st + i, 0.9f, tones[i % tones.size] + if (i % 6 >= 3) 12 else 0, 0.07f, Inst.SQUARE50, 0.35f)
            s.add(st, 1f, 0, 0.5f, Inst.KICK); s.add(st + 8, 1f, 0, 0.5f, Inst.KICK)
            s.add(st + 4, 1f, 0, 0.35f, Inst.SNARE); s.add(st + 12, 1f, 0, 0.35f, Inst.SNARE)
            for (i in 0 until 8) s.add(st + i * 2, 1f, 0, 0.14f, Inst.HAT, -0.2f)
        }
        val mel = listOf("E5/2 G5/2 C6/4 G5/2 E5/2 C5/4", "A4/2 C5/2 E5/4 A5/4 G5/4", "F5/2 A5/2 C6/4 A5/2 F5/2 A4/4", "G5/4 B5/4 D6/4 B5/4",
            "E5/2 G5/2 C6/4 G5/2 E5/2 C5/4", "A5/2 G5/2 E5/4 C5/4 E5/4", "F5/2 G5/2 A5/4 C6/4 A5/4", "G5/4 D6/4 C6/8")
        mel.forEachIndexed { i, m -> s.melody(i, m, Inst.SQUARE, 0.3f, -0.1f) }
        return s
    }

    // ------------------------------------------------------------------ Plaza tracks

    /** Walking bass: root, third, fifth, then a half-step lead into the next bar's root. */
    private fun walk(s: Song, st: Float, root: Int, third: Int, next: Int, vel: Float) {
        s.add(st, 3.6f, root, vel, Inst.SUB); s.add(st + 4, 3.6f, root + third, vel * 0.85f, Inst.SUB)
        s.add(st + 8, 3.6f, root + 7, vel * 0.9f, Inst.SUB)
        s.add(st + 12, 3.6f, if (next > root) next - 1 else next + 1, vel * 0.8f, Inst.SUB)
    }

    /** "Plaza Stroll": a lazy, sunny walk round the square. */
    private fun plazaDay(): Song {
        val s = Song(112f, 16, 8)
        s.reverb = 0.24f
        val prog = listOf("C3" to MAJ7, "A2" to MIN7, "D3" to MIN7, "G2" to DOM7, "E3" to MIN7, "A2" to DOM7, "D3" to MIN7, "C3" to MAJ7)
        for ((bar, ch) in prog.withIndex()) {
            val st = bar * 16f
            val root = midiOf(ch.first)
            val next = midiOf(prog[(bar + 1) % prog.size].first)
            walk(s, st, root, ch.second[1], next, 0.5f)
            // e-piano on the "and"s, like someone tapping along
            val voicing = ch.second.map { root + 12 + it }.map { if (it > 67) it - 12 else it }
            for ((h, l) in listOf(2f to 2f, 6f to 3f, 10f to 2f, 14f to 2f)) for (n in voicing) s.add(st + h, l, n, 0.17f, Inst.EPIANO, -0.2f)
            for (i in 0 until 8) s.add(st + i * 2 + 1, 1f, 0, if (i % 2 == 0) 0.16f else 0.11f, Inst.SHAKER, 0.35f)
            s.add(st, 2f, 0, 0.3f, Inst.SOFTKICK); s.add(st + 10, 2f, 0, 0.22f, Inst.SOFTKICK)
            s.add(st + 4, 1f, 0, 0.2f, Inst.RIM, -0.25f); s.add(st + 12, 1f, 0, 0.2f, Inst.RIM, -0.25f)
        }
        val mel = listOf("E5/3 G5/3 C6/2 B5/4 G5/4", "A5/6 C6/2 E6/8", "F5/3 A5/3 D6/2 C6/4 A5/4", "B5/6 G5/2 F5/4 D5/4",
            "E5/4 G5/4 B5/4 D6/4", "C#6/6 A5/2 E5/8", "F5/2 E5/2 D5/4 B4/2 C5/2 D5/4", "C5/12 ./4")
        mel.forEachIndexed { i, m -> s.melody(i, m, Inst.VIBES, 0.4f, 0.15f) }
        // a little whistle answering in the second half
        s.melody(4, "./8 G6/2 A6/2 B6/4", Inst.BELL, 0.1f, 0.5f)
        s.melody(7, "./8 E6/2 D6/2 C6/4", Inst.BELL, 0.1f, 0.5f)
        return s
    }

    /** "Plaza Lullaby": the square after dark, lamps on. */
    private fun plazaNight(): Song {
        val s = Song(70f, 12, 8)
        s.reverb = 0.4f
        val prog = listOf("F2" to MAJ7, "D2" to MIN7, "Bb2" to MAJ7, "C3" to DOM7, "A2" to MIN7, "D2" to MIN7, "G2" to MIN7, "F2" to MAJ7)
        for ((bar, ch) in prog.withIndex()) {
            val st = bar * 12f
            val r = midiOf(ch.first) + 12
            for (n in ch.second) s.add(st, 12f, r + 12 + n, 0.07f, Inst.PAD)
            s.add(st, 6f, r - 12, 0.32f, Inst.SUB); s.add(st + 6, 6f, r - 5, 0.24f, Inst.SUB)
            val pat = listOf(r, r + 7, r + 12 + ch.second[1], r + 12 + ch.second[3] - 12, r + 7, r + 12)
            pat.forEachIndexed { i, n -> s.add(st + i * 2, 4f, n, 0.15f, Inst.VIBES, if (i % 2 == 0) -0.3f else 0.3f) }
        }
        val mel = listOf("A5/4 C6/4 E6/4", "F6/6 D6/2 A5/4", "D6/4 F6/4 A6/4", "G6/8 E6/4",
            "E6/4 C6/4 A5/4", "F5/6 A5/2 D6/4", "Bb5/4 D6/2 E6/6", "F6/12")
        mel.forEachIndexed { i, m -> s.melody(i, m, Inst.MUSICBOX, 0.34f, 0.15f) }
        return s
    }

    /** "Plaza Snowfall": bells, a bouncy bass and soft snow underfoot. */
    private fun plazaSnow(): Song {
        val s = Song(96f, 16, 8)
        s.reverb = 0.32f
        val prog = listOf("G2" to MAJ7, "E2" to MIN7, "C3" to MAJ7, "D3" to MAJ, "B2" to MIN7, "E2" to MIN7, "A2" to MIN7, "G2" to MAJ)
        for ((bar, ch) in prog.withIndex()) {
            val st = bar * 16f
            val r = midiOf(ch.first)
            for (i in 0 until 4) s.add(st + i * 4, 2.5f, r + if (i % 2 == 1) 7 else 0, 0.42f, Inst.PLUCK, -0.1f)
            val tones = ch.second.map { r + 24 + it }
            for (i in 0 until 8) s.add(st + i * 2, 3f, tones[(i * 3) % tones.size] + if (i >= 4) 12 else 0, 0.12f, Inst.BELL, if (i % 2 == 0) -0.45f else 0.45f)
            for (n in ch.second) s.add(st, 16f, r + 24 + n, 0.07f, Inst.PAD)
            for (i in 0 until 16) s.add(st + i, 1f, 0, if (i % 4 == 2) 0.2f else 0.09f, Inst.SHAKER, 0.3f)
            s.add(st, 2f, 0, 0.28f, Inst.SOFTKICK); s.add(st + 8, 2f, 0, 0.24f, Inst.SOFTKICK)
        }
        val mel = listOf("B5/4 D6/4 F#6/8", "E6/6 D6/2 B5/8", "C6/4 E6/4 G6/4 E6/4", "F#6/8 A5/8",
            "D6/4 B5/4 F#5/8", "G5/4 B5/4 E6/8", "C6/4 A5/4 F#5/4 A5/4", "G5/16")
        mel.forEachIndexed { i, m -> s.melody(i, m, Inst.VIBES, 0.38f, 0.1f) }
        return s
    }

    // ------------------------------------------------------------------ rendering

    private fun hz(midi: Int) = 440.0 * 2.0.pow((midi - 69) / 12.0)

    fun render(id: Int): Pcm {
        val song = song(id)
        val stepSec = 60.0 / song.bpm / 4.0
        val loopFrames = (song.bars * song.stepsPerBar * stepSec * RATE).toInt()
        val total = loopFrames * 3
        val l = FloatArray(total)
        val r = FloatArray(total)
        val send = FloatArray(total)
        for (pass in 0..1) {
            val off = pass * loopFrames
            for ((ni, n) in song.notes.withIndex()) {
                val start = off + (n.step * stepSec * RATE).toInt()
                val dur = n.len * stepSec
                // same noise on both passes so the loop point is seamless
                renderNote(n, dur, start, l, r, send, song.reverb, Random(ni * 7919 + id * 131 + 1))
            }
        }
        reverb(send, l, r)
        // keep the second pass, normalise
        var peak = 1e-6f
        for (i in loopFrames until 2 * loopFrames) peak = max(peak, max(abs(l[i]), abs(r[i])))
        val g = 0.78f / peak
        val out = ShortArray(loopFrames * 2)
        for (i in 0 until loopFrames) {
            out[i * 2] = (soft(l[loopFrames + i] * g) * 32767).toInt().toShort()
            out[i * 2 + 1] = (soft(r[loopFrames + i] * g) * 32767).toInt().toShort()
        }
        return Pcm(out, 2, RATE, 0, loopFrames)
    }

    private fun soft(x: Float): Float = if (x > 0.95f) 0.95f + (x - 0.95f) * 0.2f else if (x < -0.95f) -0.95f + (x + 0.95f) * 0.2f else x

    private fun renderNote(n: Note, durSec: Double, start: Int, l: FloatArray, r: FloatArray, send: FloatArray, rev: Float, rnd: Random) {
        val f = hz(n.midi)
        val tail = when (n.inst) {
            Inst.PAD -> 0.6; Inst.EPIANO, Inst.VIBES -> 0.5; Inst.BELL, Inst.MUSICBOX -> 1.4; Inst.PLUCK -> 1.2
            Inst.SUB, Inst.SAWBASS, Inst.TRI -> 0.08; Inst.LEAD -> 0.25; Inst.SQUARE, Inst.SQUARE50 -> 0.05
            else -> 0.0
        }
        val fixed = when (n.inst) {
            Inst.KICK -> 0.32; Inst.SOFTKICK -> 0.25; Inst.SNARE -> 0.22; Inst.HAT -> 0.05; Inst.SHAKER -> 0.07
            Inst.RIM -> 0.04; Inst.WOOD -> 0.08; else -> -1.0
        }
        val len = if (fixed > 0) fixed else durSec + tail
        val frames = (len * RATE).toInt()
        val pl = (1f - n.pan) * 0.5f; val pr = (1f + n.pan) * 0.5f
        val wet = when (n.inst) { Inst.KICK, Inst.SOFTKICK, Inst.SUB, Inst.SAWBASS, Inst.TRI -> rev * 0.15f; Inst.HAT, Inst.SHAKER -> rev * 0.5f; else -> rev }
        // per-note state
        var ph = 0.0; var ph2 = 0.0; var lp = 0.0; var lp2 = 0.0
        val ks: FloatArray? = if (n.inst == Inst.PLUCK) FloatArray(max(2, (RATE / f).toInt())) { rnd.nextFloat() * 2f - 1f } else null
        var ksi = 0
        val noteOff = durSec
        val detune = doubleArrayOf(1.0, 1.0059, 0.9942)
        val padPh = DoubleArray(3)
        for (i in 0 until frames) {
            val idx = start + i
            if (idx >= l.size) break
            val t = i.toDouble() / RATE
            val rel = if (t > noteOff) exp(-(t - noteOff) * 18.0) else 1.0
            var v: Double
            when (n.inst) {
                Inst.EPIANO -> {
                    val idxm = 1.8 * exp(-t * 3.5)
                    ph += 2 * PI * f / RATE
                    v = sin(ph + idxm * sin(ph)) * exp(-t * 1.6) * min(1.0, t / 0.004) * rel
                    v += 0.15 * sin(ph * 14) * exp(-t * 40)
                }
                Inst.VIBES -> {
                    ph += 2 * PI * f / RATE
                    val trem = 1.0 + 0.12 * sin(2 * PI * 5.5 * t)
                    v = (sin(ph) + 0.25 * sin(ph * 4) * exp(-t * 6)) * exp(-t * 1.4) * min(1.0, t / 0.003) * rel * trem
                }
                Inst.BELL -> {
                    ph += 2 * PI * f / RATE
                    v = sin(ph + 2.4 * exp(-t * 5) * sin(ph * 3.5)) * exp(-t * 2.6) * min(1.0, t / 0.002)
                }
                Inst.MUSICBOX -> {
                    ph += 2 * PI * f / RATE
                    v = (sin(ph) + 0.35 * sin(ph * 3.0) * exp(-t * 8) + 0.12 * sin(ph * 5.4) * exp(-t * 14)) * exp(-t * 2.2) * min(1.0, t / 0.002)
                }
                Inst.PLUCK -> {
                    val b = ks!!
                    val nx = (ksi + 1) % b.size
                    val outv = b[ksi]
                    b[ksi] = (0.4985f * (b[ksi] + b[nx]))
                    ksi = nx
                    lp += (outv - lp) * 0.55
                    v = lp * min(1.0, t / 0.002) * (if (t > noteOff + 0.8) exp(-(t - noteOff - 0.8) * 10.0) else 1.0)
                }
                Inst.SQUARE, Inst.SQUARE50 -> {
                    ph += f / RATE
                    val duty = if (n.inst == Inst.SQUARE) 0.25 else 0.5
                    val raw = if ((ph % 1.0) < duty) 1.0 else -1.0
                    lp += (raw - lp) * 0.35
                    v = lp * 0.55 * min(1.0, t / 0.003) * (0.75 + 0.25 * exp(-t * 6)) * rel
                }
                Inst.TRI -> {
                    ph += f / RATE
                    val p = ph % 1.0
                    v = (if (p < 0.5) 4 * p - 1 else 3 - 4 * p) * min(1.0, t / 0.003) * rel
                }
                Inst.SUB -> {
                    ph += 2 * PI * f / RATE
                    v = (sin(ph) + 0.18 * sin(ph * 2)) * min(1.0, t / 0.006) * exp(-t * 1.2) * rel
                }
                Inst.SAWBASS -> {
                    ph += f / RATE
                    val raw = 2 * (ph % 1.0) - 1
                    val cut = 0.08 + 0.25 * exp(-t * 14)
                    lp += (raw - lp) * cut; lp2 += (lp - lp2) * cut
                    v = lp2 * 1.6 * min(1.0, t / 0.003) * rel
                }
                Inst.PAD -> {
                    var acc = 0.0
                    for (k in 0..2) { padPh[k] += f * detune[k] / RATE; acc += 2 * (padPh[k] % 1.0) - 1 }
                    lp += (acc / 3 - lp) * 0.06; lp2 += (lp - lp2) * 0.06
                    v = lp2 * 1.8 * min(1.0, t / 0.35) * (if (t > noteOff) exp(-(t - noteOff) * 5.0) else 1.0)
                }
                Inst.LEAD -> {
                    val vib = 1 + 0.006 * sin(2 * PI * 5.2 * t) * min(1.0, t / 0.3)
                    ph += f * vib / RATE; ph2 += f * vib * 1.004 / RATE
                    val raw = (2 * (ph % 1.0) - 1) * 0.5 + (2 * (ph2 % 1.0) - 1) * 0.5
                    lp += (raw - lp) * 0.18; lp2 += (lp - lp2) * 0.22
                    v = lp2 * min(1.0, t / 0.02) * (if (t > noteOff) exp(-(t - noteOff) * 14.0) else 1.0)
                }
                Inst.KICK, Inst.SOFTKICK -> {
                    val soft = n.inst == Inst.SOFTKICK
                    val fr = (if (soft) 40.0 else 45.0) + (if (soft) 70.0 else 110.0) * exp(-t * 28)
                    ph += 2 * PI * fr / RATE
                    v = sin(ph) * exp(-t * (if (soft) 14.0 else 9.0)) * 1.4
                }
                Inst.SNARE -> {
                    ph += 2 * PI * 190 / RATE
                    val noise = rnd.nextFloat() * 2 - 1.0
                    lp += (noise - lp) * 0.6
                    v = ((noise - lp) * 0.9 * exp(-t * 18) + sin(ph) * 0.5 * exp(-t * 30))
                }
                Inst.HAT -> {
                    val noise = rnd.nextFloat() * 2 - 1.0
                    lp += (noise - lp) * 0.5
                    v = (noise - lp) * exp(-t * 70)
                }
                Inst.SHAKER -> {
                    val noise = rnd.nextFloat() * 2 - 1.0
                    lp += (noise - lp) * 0.4
                    v = (noise - lp) * min(1.0, t / 0.01) * exp(-t * 45)
                }
                Inst.RIM -> {
                    ph += 2 * PI * 1700 / RATE
                    v = sin(ph) * exp(-t * 90) + (rnd.nextFloat() * 2 - 1) * 0.3 * exp(-t * 200)
                }
                Inst.WOOD -> {
                    ph += 2 * PI * 760 / RATE
                    v = sin(ph) * exp(-t * 45)
                }
            }
            val s = (v * n.vel).toFloat()
            l[idx] += s * pl
            r[idx] += s * pr
            send[idx] += s * wet
        }
    }

    /** Small Schroeder reverb added onto l/r. */
    private fun reverb(input: FloatArray, l: FloatArray, r: FloatArray) {
        val combL = intArrayOf(1116, 1188, 1277, 1356).map { it * RATE / 44100 }
        val combR = intArrayOf(1139, 1211, 1300, 1379).map { it * RATE / 44100 }
        fun run(combs: List<Int>, out: FloatArray) {
            val bufs = combs.map { FloatArray(it) }
            val pos = IntArray(combs.size)
            val damp = FloatArray(combs.size)
            val ap1 = FloatArray(556 * RATE / 44100); var p1 = 0
            val ap2 = FloatArray(441 * RATE / 44100); var p2 = 0
            for (i in input.indices) {
                val x = input[i] * 0.3f
                var acc = 0f
                for (k in combs.indices) {
                    val b = bufs[k]
                    val y = b[pos[k]]
                    damp[k] = y * 0.6f + damp[k] * 0.4f
                    b[pos[k]] = x + damp[k] * 0.84f
                    pos[k] = (pos[k] + 1) % b.size
                    acc += y
                }
                var y1 = ap1[p1]; ap1[p1] = acc + y1 * 0.5f; var o = y1 - acc * 0.5f; p1 = (p1 + 1) % ap1.size
                y1 = ap2[p2]; ap2[p2] = o + y1 * 0.5f; o = y1 - o * 0.5f; p2 = (p2 + 1) % ap2.size
                out[i] += o
            }
        }
        run(combL, l)
        run(combR, r)
    }
}

/** Caches rendered tracks in app storage. */
object MusicLibrary {
    fun load(ctx: Context, id: Int): Pcm {
        val f = File(File(ctx.filesDir, "bgm2").apply { mkdirs() }, "track$id.pcm")
        if (f.exists()) runCatching { return readPcm(f) }
        val pcm = MusicSynth.render(id)
        runCatching { writePcm(f, pcm) }
        return pcm
    }

    fun writePcm(f: File, p: Pcm) {
        DataOutputStream(f.outputStream().buffered()).use { o ->
            o.writeInt(p.channels); o.writeInt(p.rate); o.writeInt(p.loopStart); o.writeInt(p.loopEnd); o.writeInt(p.data.size)
            val bytes = ByteArray(p.data.size * 2)
            for (i in p.data.indices) { val s = p.data[i].toInt(); bytes[i * 2] = s.toByte(); bytes[i * 2 + 1] = (s shr 8).toByte() }
            o.write(bytes)
        }
    }

    fun readPcm(f: File): Pcm {
        DataInputStream(f.inputStream().buffered()).use { i ->
            val ch = i.readInt(); val rate = i.readInt(); val ls = i.readInt(); val le = i.readInt(); val n = i.readInt()
            val bytes = ByteArray(n * 2); i.readFully(bytes)
            val data = ShortArray(n) { ((bytes[it * 2].toInt() and 0xFF) or (bytes[it * 2 + 1].toInt() shl 8)).toShort() }
            return Pcm(data, ch, rate, ls, le)
        }
    }
}

/** Gapless looping streamer with fades. Each track runs in its own session, so switching
 *  tracks can never leave the old one playing. */
class BgmPlayer {
    private inner class Session(val key: String, val pcm: Pcm) : Runnable {
        @Volatile var stopped = false
        @Volatile var want = true
        val lock = Object()
        fun wake() = synchronized(lock) { lock.notifyAll() }
        override fun run() = loop(this)
    }

    private var session: Session? = null
    @Volatile private var volume = 0.6f

    val currentKey: String? @Synchronized get() = session?.key

    /** Meant to be audible right now (not paused or stopped). */
    val wanted: Boolean @Synchronized get() = session?.let { it.want && !it.stopped } == true

    fun setVolume(v: Float) { volume = v.coerceIn(0f, 1f) }

    @Synchronized fun play(key: String, p: Pcm) {
        val s = session
        if (s != null && s.key == key && !s.stopped) { s.want = true; s.wake(); return }
        s?.let { it.stopped = true; it.wake() }
        val n = Session(key, p)
        session = n
        Thread(n, "clamshell-bgm").apply { isDaemon = true; start() }
    }

    @Synchronized fun pause() { session?.want = false }

    @Synchronized fun resume() { session?.let { it.want = true; it.wake() } }

    @Synchronized fun stop() { session?.let { it.stopped = true; it.wake() }; session = null }

    private fun loop(s: Session) {
        val p = s.pcm
        val chMask = if (p.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val ch = if (p.channels >= 2) 2 else 1
        val minBuf = AudioTrack.getMinBufferSize(p.rate, chMask, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(p.rate).setChannelMask(chMask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return
        val chunkFrames = 1024
        val buf = ShortArray(chunkFrames * ch)
        var pos = 0
        var gain = 0f
        var playing = false
        val loopStart = p.loopStart.coerceIn(0, p.frames - 1)
        val loopEnd = p.loopEnd.coerceIn(loopStart + 1, p.frames)
        try {
            while (!s.stopped) {
                val target = if (s.want) volume else 0f
                if (!s.want && gain <= 0.001f) {
                    if (playing) { track.pause(); playing = false }
                    synchronized(s.lock) { while (!s.want && !s.stopped) s.lock.wait(1000) }
                    continue
                }
                if (!playing) { track.play(); playing = true }
                for (i in 0 until chunkFrames) {
                    if (pos >= loopEnd) pos = loopStart
                    val base = pos * p.channels
                    if (ch == 2) {
                        buf[i * 2] = p.data[base]
                        buf[i * 2 + 1] = if (p.channels >= 2) p.data[base + 1] else p.data[base]
                    } else buf[i] = p.data[base]
                    pos++
                }
                val step = 1f / (p.rate * 0.6f / chunkFrames)
                gain = if (gain < target) min(target, gain + step) else max(target, gain - step * 1.5f)
                track.setVolume(gain)
                track.write(buf, 0, buf.size)
            }
        } catch (_: Throwable) {
        } finally {
            runCatching { track.pause(); track.flush(); track.release() }
        }
    }
}

/** Plays a normal audio file (MP3, OGG, M4A...) on a loop, with fades. */
class FilePlayer(private val ctx: Context) {
    private var mp: android.media.MediaPlayer? = null
    private val h = android.os.Handler(android.os.Looper.getMainLooper())
    private var gain = 0f
    private var target = 0f
    private var volume = 0.6f
    var currentKey: String? = null
        private set

    private val fader = object : Runnable {
        override fun run() {
            val m = mp ?: return
            gain = if (gain < target) min(target, gain + 0.06f) else max(target, gain - 0.09f)
            runCatching { m.setVolume(gain, gain) }
            if (gain <= 0.001f && target == 0f) { runCatching { if (m.isPlaying) m.pause() }; return }
            if (gain != target) h.postDelayed(this, 40)
        }
    }

    fun setVolume(v: Float) { volume = v.coerceIn(0f, 1f); if (target > 0f) { target = volume; h.post(fader) } }

    fun play(key: String, file: File) {
        if (key == currentKey && mp != null) { resume(); return }
        stop()
        val m = runCatching {
            android.media.MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                setDataSource(file.path)
                isLooping = true
                prepare()
                setVolume(0f, 0f)
                start()
            }
        }.getOrNull() ?: return
        mp = m; currentKey = key; gain = 0f; target = volume
        h.post(fader)
    }

    fun pause() { if (mp == null) return; target = 0f; h.removeCallbacks(fader); h.post(fader) }

    val wanted: Boolean get() = mp != null && target > 0f

    fun resume() {
        val m = mp ?: return
        runCatching { if (!m.isPlaying) m.start() }
        target = volume; h.removeCallbacks(fader); h.post(fader)
    }

    fun stop() {
        h.removeCallbacks(fader)
        mp?.let { runCatching { it.stop() }; runCatching { it.release() } }
        mp = null; currentKey = null; gain = 0f
    }
}

/** Which background music plays: the theme's, a built-in track, another theme's, or your own song. */
object MusicChoice {
    val TRACK_NAMES = listOf("HOME Menu", "Aqua Bubbles", "Sunset Drive", "Starry Night", "Sakura", "Pixel Party",
        "Plaza Stroll", "Plaza Lullaby", "Plaza Snowfall")

    class Option(val key: String, val label: String, val sub: String)

    /** What to play: either PCM (built-in/3DS) or a plain audio file. */
    class Source(val key: String, val loadPcm: (() -> Pcm?)?, val file: File?)

    fun userDir(ctx: Context) = File(ctx.filesDir, "bgm_user").apply { mkdirs() }
    fun userFile(ctx: Context): File? = userDir(ctx).listFiles()?.firstOrNull { it.isFile }

    fun options(ctx: Context, theme: HomeTheme, forLock: Boolean = false): List<Option> {
        val out = ArrayList<Option>()
        if (forLock) out.add(Option("same", "Same as HOME", "Plays whatever the HOME Menu plays"))
        val themeSub = when {
            theme is ImportedTheme -> if (theme.hasBgm) "${theme.name}'s own music" else "${theme.name} has no music"
            theme.music >= 0 -> TRACK_NAMES[theme.music]
            else -> "None"
        }
        out.add(Option("theme", "Theme's music", "Follows your theme: $themeSub"))
        TRACK_NAMES.forEachIndexed { i, n -> out.add(Option("track:$i", n, "Built-in track")) }
        for (t in ThemeStore.list(ctx)) if (t.hasBgm) out.add(Option("themebgm:${t.dir.name}", t.name, "Music from an imported 3DS theme"))
        userFile(ctx)?.let { out.add(Option("file", it.name.substringAfter('_'), "Your song")) }
        return out
    }

    fun label(ctx: Context, choice: String, theme: HomeTheme): String =
        options(ctx, theme).firstOrNull { it.key == choice }?.label ?: "Theme's music"

    fun resolve(ctx: Context, choice: String, theme: HomeTheme): Source? {
        fun themeSource(t: HomeTheme): Source? = when {
            t is ImportedTheme -> if (t.hasBgm) Source("theme:" + t.id, { ThemeStore.loadBgm(t) }, null) else null
            t.music >= 0 -> Source("track:" + t.music, { MusicLibrary.load(ctx, t.music) }, null)
            else -> null
        }
        return when {
            choice.startsWith("track:") -> choice.removePrefix("track:").toIntOrNull()?.takeIf { it in TRACK_NAMES.indices }
                ?.let { n -> Source(choice, { MusicLibrary.load(ctx, n) }, null) } ?: themeSource(theme)
            choice.startsWith("themebgm:") -> ThemeStore.get(ctx, choice.removePrefix("themebgm:"))?.takeIf { it.hasBgm }
                ?.let { t -> Source(choice, { ThemeStore.loadBgm(t) }, null) } ?: themeSource(theme)
            choice == "file" -> userFile(ctx)?.let { f ->
                val key = "file:" + f.name + ":" + f.lastModified()
                if (f.extension.lowercase() == "bcstm") Source(key, { runCatching { ThemeFormat.decodeBcstm(f.readBytes()) }.getOrNull() }, null)
                else Source(key, null, f)
            } ?: themeSource(theme)
            else -> themeSource(theme)
        }
    }

    /** Saves a picked song (checks it's really audio). */
    fun setUserFile(ctx: Context, name: String, bytes: ByteArray): Boolean {
        val dir = userDir(ctx)
        val safe = name.replace(Regex("[^A-Za-z0-9._ -]"), "_").take(60).ifEmpty { "song" }
        val tmp = File(dir, "tmp_$safe")
        tmp.writeBytes(bytes)
        val ok = if (safe.lowercase().endsWith(".bcstm")) runCatching { ThemeFormat.decodeBcstm(bytes) }.isSuccess
        else runCatching {
            val ex = android.media.MediaExtractor()
            try { ex.setDataSource(tmp.path); (0 until ex.trackCount).any { ex.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true } }
            finally { ex.release() }
        }.getOrDefault(false)
        if (!ok) { tmp.delete(); return false }
        for (f in dir.listFiles() ?: emptyArray()) if (f != tmp) f.delete()
        return tmp.renameTo(File(dir, "${System.currentTimeMillis()}_$safe"))
    }
}

/** Plays whatever [MusicChoice] resolves to with the right engine. */
class MusicDeck(private val ctx: Context) {
    private val bgm = BgmPlayer()
    private val file = FilePlayer(ctx)
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val loader = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var loadingKey: String? = null
    private var wantKey: String? = null

    fun setVolume(v: Float) { bgm.setVolume(v); file.setVolume(v) }

    /** Starts [src] (or keeps it going). [stillWanted] is checked after loading. */
    fun play(src: Source?, stillWanted: () -> Boolean = { true }) {
        if (src == null) { stop(); return }
        wantKey = src.key
        if (src.file != null) {
            bgm.stop()
            if (file.currentKey == src.key) file.resume() else file.play(src.key, src.file)
            return
        }
        file.stop()
        if (bgm.currentKey == src.key) { bgm.resume(); return }
        if (loadingKey == src.key) return
        loadingKey = src.key
        loader.execute {
            val pcm = runCatching { src.loadPcm?.invoke() }.getOrNull()
            main.post {
                if (loadingKey == src.key) loadingKey = null
                if (wantKey != src.key) return@post
                if (pcm == null) { bgm.stop(); return@post }
                bgm.play(src.key, pcm)
                if (!stillWanted()) bgm.pause()
            }
        }
    }

    fun pause() { bgm.pause(); file.pause() }
    fun stop() { wantKey = null; bgm.stop(); file.stop() }
    val isPlaying: Boolean get() = bgm.wanted || file.wanted
    fun release() { stop(); loader.shutdown() }
}

private typealias Source = MusicChoice.Source
