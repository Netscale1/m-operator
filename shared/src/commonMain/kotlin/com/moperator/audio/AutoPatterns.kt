package com.moperator.audio

import com.moperator.media.Category
import com.moperator.media.Clip
import com.moperator.media.SoundKind
import kotlin.random.Random

/** Four-bar phrases for the sequencer. */
internal class AutoPatterns(private val random: Random = PhraseRandom()) {
    private val accentRandom: Random = PhraseRandom()
    private enum class Role { HAT, PERCUSSION, SNARE, KICK, MELODY }
    private val used = Array(Role.entries.size) { mutableSetOf<Int>() }

    fun reset() = used.forEach { it.clear() }

    fun generate(song: Song, track: Int, clip: Clip, melodic: Boolean) = generateMode(song, track, clip, melodic, false)

    fun generateExtended(song: Song, track: Int, clip: Clip, melodic: Boolean) = generateMode(song, track, clip, melodic, true)

    private fun generateMode(song: Song, track: Int, clip: Clip, melodic: Boolean, extended: Boolean) {
        require(track in 0 until TRACKS)
        val pads = clip.slices.indices.filter { (clip.slices[it]?.length ?: 0) > 0 }
        for (bar in 0..3) {
            song.steps[bar][track].fill(0)
        }
        if (pads.isEmpty()) return
        if (melodic) {
            val phrase = phrase(Role.MELODY)
            // The melody bank counts rows from the bottom. The keypad starts at the top.
            phrase.forEachIndexed { step, note ->
                if (note >= 0) {
                    val pad = (3 - note / 4) * 4 + note % 4
                    song.steps[step / 16][track][step % 16] = 1 shl pad
                }
            }
        } else {
            var added = false
            val primaryRoles = if (extended) mutableSetOf<Role>() else null
            for ((role, sounds) in drumRoles) for (sound in sounds) for (pad in pads) {
                val slice = clip.slices[pad]!!
                val kind = slice.resolvedSound ?: when (slice.category) {
                    Category.HIGH -> SoundKind.HIHAT
                    Category.LOW -> SoundKind.KICK
                    Category.HIT, Category.NOISE -> SoundKind.SNARE
                    else -> null
                }
                // Generic percussion plays, and is ordered, as a tom.
                if (kind == sound || (kind == SoundKind.PERCUSSION && sound == SoundKind.TOM)) {
                    write(song, track, pad, phrase(role))
                    added = true
                    primaryRoles?.add(role)
                }
            }
            // AUTO 2 fills the gaps of the same varied groove that AUTO 1 writes.
            if (added) vary(song, track)
            val primary = added
            if (extended) added = addAccents(song, track, clip, pads, primaryRoles!!.size) || added
            if (!added) write(song, track, pads.last(), phrase(Role.KICK))
            // Some accompaniments repeat one bar too; without a groove under them they need the same turns.
            if (!primary && (1..3).all { song.steps[it][track].contentEquals(song.steps[0][track]) }) vary(song, track)
        }
        for (bar in 0..3) {
            song.fxSteps[bar].fill(0)
            for (step in track * 4 until track * 4 + 4) song.videoSteps[bar][step] = track
        }
    }

    // Secondary parts fill gaps, never overwrite a primary hit. The established
    // AUTO bank and its random state are unchanged by this separate selection.
    private fun addAccents(song: Song, track: Int, clip: Clip, pads: List<Int>, roles: Int): Boolean {
        val primary = song.steps.take(4).sumOf { bar -> bar[track].count { it != 0 } }
        val hasPrimary = primary > 0
        // Dense grooves get occasional embellishments; sparse ones get support.
        val probability = when {
            !hasPrimary || roles < 2 -> 100
            primary < 16 -> 100
            primary < 32 -> 65
            else -> 25
        }
        var added = false
        for ((kind, variants) in accents) {
            val eligible = pads.filter { clip.slices[it]?.resolvedSound == kind }
            if (eligible.isEmpty() || accentRandom.nextInt(100) >= probability) continue
            val pad = eligible[accentRandom.nextInt(eligible.size)]
            val phrase = variants[accentRandom.nextInt(variants.size)]
            phrase.forEachIndexed { index, c ->
                if (c == 'x') {
                    val steps = song.steps[index / 16][track]
                    if (steps[index % 16] == 0) {
                        steps[index % 16] = 1 shl pad
                        added = true
                    }
                }
            }
        }
        return added
    }

    private val accents = listOf(
        // Sparse start/transition hits and accents at phrase boundaries.
        SoundKind.CYMBAL to listOf(
            "x...............|................|x...............|................",
            "x...............|................|................|............x...",
            "x...............|............x...|x...............|................",
            "................|..............x.|x...............|............x..."),
        // Offbeat and rolling subdivisions, not kick phrases.
        SoundKind.SHAKER to listOf(
            "..x...x...x...x.|..x...x...x...x.|..x...x...x...x.|..x...x...x...x.",
            "x.x.x.x.x.x.x.x.|x.x.x.x.x.x.x.x.|x.x.x.x.x.x.x.x.|x.x.x.x.x.x.x.x.",
            "..xx..xx..xx..xx|..xx..xx..xx..xx|..xx..xx..xx..xx|..xx..xx..xx..xx",
            "..x...x...x...xx|..x...x...x...x.|..x...x...x...xx|..x...x...x.xxx."),
        // Backbeats and syncopated responses.
        SoundKind.TAMBOURINE to listOf(
            "....x.......x...|....x.......x...|....x.......x...|....x.......x...",
            "....x..x....x...|....x.......x...|....x..x....x...|....x......xx...",
            "..x.....x.....x.|....x.......x...|..x.....x.....x.|....x.......x...",
            "....x.....x.....|....x.......x...|....x.....x.....|....x......xx..."),
        // Quiet-style short counter-rhythms, placed between structural hits.
        SoundKind.SWITCH to listOf(
            "...x.......x....|...x.......x....|...x.......x....|...x.......x....",
            "......x.......x.|..x........x....|......x.......x.|..x........x....",
            "..x....x.....x..|......x.........|..x....x.....x..|......x...x.....",
            ".......x......x.|...x.......x....|.......x......x.|...x.......x.x.."),
    ).map { (kind, variants) -> kind to variants.map { pattern ->
        pattern.replace("|", "").also { check(it.length == 64) }
    } }

    private fun write(song: Song, track: Int, pad: Int, phrase: IntArray) {
        phrase.forEachIndexed { step, on -> if (on >= 0) song.steps[step / 16][track][step % 16] = 1 shl pad }
    }

    /**
     * Drum phrases repeat one bar. Keep the first as written and give the others a turn of their own: two weak
     * steps change late in the second bar, two early in the third, and the fourth ends in a fill. The beats never
     * move. The choice follows from the bar itself, so the order of the phrases is unaffected.
     */
    private fun vary(song: Song, track: Int) {
        val bars = List(4) { song.steps[it][track] }
        val sounds = bars[0].filter { it != 0 }.distinct()
        val choice = Random(bars[0].contentHashCode())
        fun change(bar: IntArray, step: Int) {
            val others = sounds - bar[step]
            bar[step] = when {
                // A new hit repeats the sound heard just before it.
                bar[step] == 0 -> (1..15).map { bar[(step - it + 16) % 16] }.firstOrNull { it != 0 } ?: 0
                // A busy bar turns to another of its sounds; with only one, it leaves a rest.
                others.isEmpty() -> 0
                else -> others.random(choice)
            }
        }
        fun pairs(steps: List<Int>) = steps.flatMapIndexed { i, a -> steps.drop(i + 1).map { listOf(a, it) } }
        val edits = listOf(pairs(listOf(9, 10, 11, 13, 14, 15)), pairs(listOf(1, 2, 3, 5, 6, 7)),
            listOf(listOf(13, 14, 15), listOf(11, 14, 15), listOf(10, 13, 15)))
        for (i in 1..3) {
            val original = bars[i].copyOf()
            for (steps in edits[i - 1].shuffled(choice)) {
                original.copyInto(bars[i])
                steps.forEach { change(bars[i], it) }
                if ((0 until i).none { bars[it].contentEquals(bars[i]) }) break
            }
        }
    }

    // Cymbals, shakers, tambourines and switches stay available on their pads but get no phrase of their own.
    // Every phrase also advances the shared choice, so an extra role changes all the following ones.
    private val drumRoles = listOf(
        Role.HAT to listOf(SoundKind.HIHAT, SoundKind.VEHICLE, SoundKind.BEEP, SoundKind.SAW),
        Role.PERCUSSION to listOf(SoundKind.EXPLOSION, SoundKind.CLAP, SoundKind.TOM, SoundKind.ANIMAL, SoundKind.PING),
        Role.SNARE to listOf(SoundKind.POP, SoundKind.SNARE, SoundKind.BUZZ, SoundKind.UNKNOWN),
        Role.KICK to listOf(SoundKind.TRAFFIC, SoundKind.HAMMER, SoundKind.KICK),
    )

    private fun phrase(role: Role): IntArray {
        val seen = used[role.ordinal]
        // A project can import more clips than a role has variants. Start a new
        // cycle only for this role so a matching pad never falls through to another.
        val variants = bank[role.ordinal]
        if (seen.size == variants.size) seen.clear()
        val available = variants.indices.filter { it !in seen }
        val variant = available[random.nextBits(31) % available.size]
        seen += variant
        return variants[variant]
    }

    private companion object {
        // Order and duplicate phrases matter: selection excludes entries already used, not equal notes.
        val bank = listOf(
            // HH
            listOf(
                "..0...0...0...0. ..0...0...0...0. ..0...0...0...0. ..0...0...0...0.",
                "..00..00..00..00 ..00..00..00..00 ..00..00..00..00 ..00..00..00..00",
                "..00..00..00.000 ..00..00..00.000 ..00..00..00.000 ..00..00..00.000",
                "0.0...0.000..0.0 0.0...0.000..0.0 0.0...0.000..0.0 0.0...0.000..0.0",
                "0..0..00..00.0.0 0..0..00..00.0.0 0..0..00..00.0.0 0..0..00..00.0.0",
                "0000..000000..00 0000..000000..00 0000..000000..00 0000..000000..00",
                "0000..000000..00 0000..000000..00 0000..000000..00 0000..000000..00",
                "00.0..0000.0..00 00.0..0000.0..00 00.0..0000.0..00 00.0..0000.0..00",
                "0000000000000000 0000000000000000 0000000000000000 0000000000000000",
                "000..0.00000.000 000..0.00000.000 000..0.00000.000 000..0.00000.000",
                "0.0.0.0.000.0.00 0.0.0.0.000.0.00 0.0.0.0.000.0.00 0.0.0.0.000.0.00",
                "0.0.0.0000..0.0. 0.0.0.0000..0.0. 0.0.0.0000..0.0. 0.0.0.0000..0.0.",
                ".00.0.0.000.00.0 .00.0.0.000.00.0 .00.0.0.000.00.0 .00.0.0.000.00.0",
                "..00..00..00.000 ..00..00..00.000 ..00..00..00.000 ..00..00..00.000",
                "0.0.0.0.000.0.0. 0.0.0.0.000.0.0. 0.0.0.0.000.0.0. 0.0.0.0.000.0.0.",
                "0.0.0000..0.000. 0.0.0000..0.000. 0.0.0000..0.000. 0.0.0000..0.000.",
            ),
            // PERC
            listOf(
                "00.0....00.0..0. 00.0....00.0..0. 00.0....00.0..0. 00.0....00.0..0.",
                ".......0..0.00.. .......0..0.00.. .......0..0.00.. .......0..0.00..",
                "...0..0....0..0. ...0..0....0..0. ...0..0....0..0. ...0..0....0..0.",
                "..0...00........ ..0...00........ ..0...00........ ..0...00........",
                "..0....0..0...0. ..0....0..0...0. ..0....0..0...0. ..0....0..0...0.",
                "..0...0...00..00 ..0...0...00..00 ..0...0...00..00 ..0...0...00..00",
                "0.0....0..0..... 0.0....0..0..... 0.0....0..0..... 0.0....0..0.....",
                "..00..00..00..0. ..00..00..00..0. ..00..00..00..0. ..00..00..00..0.",
                "...0..0.0..0.... ...0..0.0..0.... ...0..0.0..0.... ...0..0.0..0....",
                "0...0...0..0..0. 0...0...0..0..0. 0...0...0..0..0. 0...0...0..0..0.",
                "..0.0000......00 ..0.0000......00 ..0.0000......00 ..0.0000......00",
                "..0...........00 ..0...........00 ..0...........00 ..0...........00",
                "..0..0..0..0..0. ..0..0..0..0..0. ..0..0..0..0..0. ..0..0..0..0..0.",
                "..00.........000 ..00.........000 ..00.........000 ..00.........000",
                "........0.0.0.0. ........0.0.0.0. ........0.0.0.0. ........0.0.0.0.",
                ".0..0..0....000. .0..0..0....000. .0..0..0....000. .0..0..0....000.",
            ),
            // SNARE
            listOf(
                "....0.......0... ....0.......0... ....0.......0... ....0.......0...",
                "....0....0..0... ....0....0..0... ....0....0..0... ....0....0..0...",
                ".0..0..0....0... .0..0..0....0... .0..0..0....0... .0..0..0....0.0.",
                "....0.......0..0 ....0.......0..0 ....0.......0..0 ....0.......0..0",
                "....0....0..0..0 ....0....0..0..0 ....0....0..0..0 ....0....0..0..0",
                "....0.......0..0 ....0.......0..0 ....0.......0..0 ....0.......0..0",
                "....0..0....0... ....0..0....0... ....0..0....0... ....0..0....0...",
                "....0.......0... ....0.......0... ....0.......0... ....0.......0...",
                "........0....... ........0....... ........0....... ........0.......",
                "........0...0000 ........0...0000 ........0...0000 ........0...0000",
                "........0.....00 ........0.....00 ........0.....00 ........0.....00",
                "....0....0..0... ....0....0..0... ....0....0..0... ....0....0..0...",
                "....0.......0.0. ....0.......0.0. ....0.......0.0. ....0.......0.0.",
                "...0..0....0..0. ...0..0....0..0. ...0..0....0..0. ...0..0....0..0.",
                "..0...0...0...0. ..0...0...0...0. ..0...0...0...0. ..0...0...0...0.",
                "..0...0...0...00 ..0...0...0...00 ..0...0...0...00 ..0...0...0...00",
            ),
            // KIK
            listOf(
                "0...0...0...0... 0...0...0...0... 0...0...0...0... 0...0...0...0...",
                "0...0...0...0..0 0...0...0...0..0 0...0...0...0..0 0...0...0...0..0",
                "0...0..00...0... 0...0..00...0... 0...0..00...0... 0...0..00...0...",
                "0.0....00.0..... 0.0....00.0..... 0.0....00.0..... 0.0....00.0.....",
                "0.0....00.0..... 0.0....00.0..... 0.0....00.0..... 0.0....00.0.....",
                "0.......0.0..... 0.......0.0..... 0.......0.0..... 0.......0.0.....",
                "0.......000....0 0.......000....0 0.......000....0 0.......000....0",
                "0.....0..00....0 0......0.00....0 0.....0..00....0 0......0.00....0",
                "0.............0. 0.............0. 0.............0. 0.............0.",
                "0..........0.... 0..........0.... 0..........0.... 0..........0....",
                "0..00.0......... 0..00.0......... 0..00.0......... 0..00.0.........",
                "0.........0..... 0.........0..... 0.........0..... 0.........0.....",
                "000.....000..... 000.....000..... 000.....000..... 000.....000.....",
                "0...0...00..0... 0...0...00..0... 0...0...00..0... 0...0...00..0...",
                "0..0.0...0.0.0.. 0..0.0...0.0.0.. 0..0.0...0.0.0.. 0..0.0...0.0.0..",
                "0..0....0..0.0.. 0..0....0..0.0.. 0..0....0..0.0.. 0..0....0..0.0..",
            ),
            // MELODY
            listOf(
                "........8.6.4.34 ................ ....8...8.6.4.34 ........2.2.21..",
                "8...9...a...b..c ................ 8...9...a...b.ac .c..............",
                "..c..b..a.9..a.. .b...4.6.8.e.c.. .c..b..a..9..8.. .......6.4.6.4..",
                "c.8............. ......c.b.a.b.a. c.8.........c.d. e...d...c...8...",
                "e..d..c...8...8. e.ed..c.......cd e..d..c...8...8. a..b..8.........",
                "a.9.a.9.a.9.a.9. a.9.a.b.c.b.a.9. a.9.a.9.a.9.a.9. a.9.a.b.a.b.a.9.",
                "e.c...8b.bc..... ..e.c.8b.ba..... e.c...8b.bc..... ..a.a.98........",
                "........a.9.8.9. a.b.e.c......... ........a.9.8.9. a.b.9.8.........",
                "..8.a.b.c.b.a.b. .......e.ec.e.c. ..8.a.b.c.b.a.9. .......8998.6.8.",
                "........4.0.4.0. ........8.8.6.6. ........4.0.4.0. ........888.6.4.",
                "8.8.6........... ......2.3.2.3.4. 8.8.6........... ......a.9.8.6.4.",
                "c..8............ .......a.a9.a.b. c..8............ .....89a.a9.6.4.",
                "8...8.6...4...3. ......a.b.c..... 8...8.6...4...3. ..a.b.a.b.c.8...",
                "a9a98.86.68..... ..a.aba98....... a9a98.86.68..... cbababa98.......",
                "....8.64........ ........886.8.6. 8.8.8.64........ ........886.a986",
                "c.a8............ ........a.9.a.b. a.98............ ........aa9.a.b.",
            ),
        ).map { phrases ->
            check(phrases.size == 16)
            phrases.map { text ->
                text.filterNot { it == ' ' }.map { if (it == '.') -1 else it.digitToInt(16) }
                    .toIntArray().also { check(it.size == 64) }
            }
        }
    }
}

/** The sequence of AUTO choices continues across projects, independent of UI randomness. */
private class PhraseRandom : Random() {
    private val words = IntArray(31)
    private var cursor = 0

    init {
        words[0] = 1
        for (i in 1 until words.size) {
            words[i] = (words[i - 1] * 16807L % Int.MAX_VALUE).toInt()
        }
        cursor = 3
        repeat(10 * words.size) { nextWord() }
    }

    private fun nextWord(): Int {
        val lag = if (cursor < 3) cursor + words.size - 3 else cursor - 3
        val sum = words[cursor] + words[lag]
        words[cursor] = sum
        cursor = (cursor + 1) % words.size
        return sum
    }

    override fun nextBits(bitCount: Int): Int {
        require(bitCount in 0..32)
        return if (bitCount == 0) 0 else nextWord() ushr (32 - bitCount)
    }
}
