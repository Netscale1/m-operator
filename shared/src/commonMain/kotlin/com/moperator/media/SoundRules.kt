package com.moperator.media

/** Interprets all 521 public AudioSet outputs, including contextual classes without a pad family. */
internal class SoundRules(private val names: List<String>) {
    init {
        require(names.size == EVENT_COUNT && names.distinct().size == EVENT_COUNT)
    }

    private val kinds = names.map { name -> groups.entries.firstOrNull { name in it.value }?.key }

    private val music = names.indexOf("Music")
    private val kit = names.indices.filter { kinds[it] in kitRoles }
    private val hat = names.indexOf("Hi-hat")
    private val percussionEvent = names.indexOf("Percussion")
    private val drum = names.indexOf("Drum")
    private val percussion = names.indices.filter { kinds[it] == SoundKind.PERCUSSION }
    private val details = names.indices.filter { kinds[it] != null && names[it] !in parents && it !in percussion }

    private val destinations = names.indices.filter {
        kinds[it] != null && kinds[it] != SoundKind.UNKNOWN && it != music && names[it] != "Musical instrument"
    }
    private val instrument = names.indexOf("Musical instrument")
    private val arrangementDetails = destinations.filter { names[it] !in kitParents }
    private val kitContext = names.indices.filter { names[it] in kitParents }
    private val drumDetails = names.indices.filter { kinds[it] in kitRoles || kinds[it] == SoundKind.CLAP }

    // Distinguish sound sources from context. A kit or a sequencer describes
    // a recording, while a playable instrument can represent a pad.
    private val sources = names.indices.filter { kinds[it] != null && names[it] !in kitParents }
    private val sibilant = names.indexOf("Snake")

    fun pad(scores: FloatArray, family: (() -> SoundKind)?): SoundKind {
        if (scores.indices.maxBy { scores[it] } == music) return ranked(scores, family)
        val choice = sources.maxByOrNull { scores[it] } ?: return SoundKind.UNKNOWN
        if (scores[choice] < FLOOR) return SoundKind.UNKNOWN
        // A hissing transient belongs to the metallic noise family on drum pads.
        if (choice == sibilant) return SoundKind.CYMBAL
        return kinds[choice] ?: SoundKind.UNKNOWN
    }

    /** Resolve one shared window using only the public event vocabulary. */
    fun ranked(scores: FloatArray): SoundKind = ranked(scores, null)

    // Preserve the model's calibration. No per-event gain or numeric label IDs.
    fun ranked(scores: FloatArray, family: (() -> SoundKind)?): SoundKind {
        require(scores.size == names.size && scores.all { it in 0f..1f })
        val leader = scores.indices.maxBy { scores[it] }
        if (leader != music) {
            val best = destinations.maxByOrNull { scores[it] } ?: return SoundKind.UNKNOWN
            if (scores[best] < FLOOR) return SoundKind.UNKNOWN
            return if (kinds[best] == SoundKind.PERCUSSION) drumDetail(scores, FLOOR)
            else specificRole(best, scores)
        }

        // A broad music tag supplies context. Look through the other leading events
        // in score order, keeping equal scores in vocabulary order.
        val next = IntArray(4) { -1 }
        for (i in scores.indices) {
            if (i == music) continue
            var pos = 0
            while (pos < next.size && next[pos] >= 0 && scores[next[pos]] >= scores[i]) pos++
            if (pos == next.size) continue
            for (j in next.lastIndex downTo pos + 1) next[j] = next[j - 1]
            next[pos] = i
        }
        for (i in next) {
            if (scores[i] <= 0f) break
            val role = kinds[i] ?: continue
            when (role) {
                SoundKind.INSTRUMENT -> if (names[i] !in broadSources) return role
                SoundKind.SPEECH, SoundKind.CHOIR, SoundKind.SINGING -> return role
                SoundKind.PERCUSSION, SoundKind.CLAP, in kitRoles -> return family?.invoke() ?: drumRole(scores, scores[i])
                else -> Unit
            }
        }
        return SoundKind.INSTRUMENT
    }

    /** A broad kit label describes the context, not necessarily a playable drum.
     * Keep this vote separate from the pad label and its pitch. */
    fun arrangementHint(scores: FloatArray, sound: SoundKind): SoundKind {
        val context = kitContext.maxOfOrNull { scores[it] } ?: return sound
        if (context < FLOOR || scores.indices.maxBy { scores[it] } == music) return sound
        val best = arrangementDetails.maxByOrNull { scores[it] } ?: return sound
        if (scores[best] >= context) return sound
        return when {
            scores[best] >= FLOOR -> kinds[best] ?: sound
            instrument >= 0 && scores[instrument] >= FLOOR -> SoundKind.INSTRUMENT
            else -> sound
        }
    }

    private fun drumRole(scores: FloatArray, evidence: Float): SoundKind {
        val best = drumDetails.maxByOrNull { scores[it] } ?: return SoundKind.PERCUSSION
        // Relative support within a musical window. A broad kit prediction alone
        // cannot establish which individual drum was played.
        if (scores[best] >= evidence * MIN_DRUM_SHARE) return specificRole(best, scores)
        // A drum machine can score highly even when a single hit is faint.
        // Compare that hit with the drum evidence, keeping the same support ratio.
        if (drum < 0 || scores[drum] <= 0f) return SoundKind.PERCUSSION
        return drumDetail(scores, scores[drum] * MIN_DRUM_SHARE)
    }

    private fun drumDetail(scores: FloatArray, minimum: Float): SoundKind {
        // Related events overlap. Count each family once, including rimshots with snares.
        var kick = 0f
        var snare = 0f
        var metal = 0f
        var clap = 0f
        for (i in drumDetails) {
            val score = scores[i]
            when (kinds[i]) {
                SoundKind.KICK -> kick = maxOf(kick, score)
                SoundKind.SNARE -> snare = maxOf(snare, score)
                SoundKind.CYMBAL, SoundKind.HIHAT -> metal = maxOf(metal, score)
                SoundKind.CLAP -> clap = maxOf(clap, score)
                else -> Unit
            }
        }
        val winner = maxOf(kick, snare)
        if (winner < minimum || winner <= minOf(kick, snare) + (metal + clap)) return SoundKind.PERCUSSION
        return if (kick > snare) SoundKind.KICK else SoundKind.SNARE
    }

    // A child event may have a lower score than its parent even for a clear hit.
    private fun specificRole(index: Int, scores: FloatArray): SoundKind {
        val role = kinds[index]!!
        return if (role == SoundKind.CYMBAL && supportsHat(scores, scores[index])) SoundKind.HIHAT else role
    }

    fun classify(scores: FloatArray): SoundKind {
        require(scores.size == names.size && scores.all { it in 0f..1f })
        val top = scores.indices.maxBy { scores[it] }
        if (names[top] == "Silence" || scores[top] < FLOOR) return SoundKind.UNKNOWN
        // Parent events often dominate their children. Prefer a supported specific
        // class when its score is substantial relative to the strongest event.
        val threshold = maxOf(FLOOR, scores[top] * RELATIVE_FLOOR)
        val detail = details.maxByOrNull { scores[it] }
        if (detail != null && scores[detail] >= threshold) {
            return specificRole(detail, scores)
        }
        if (percussion.any { scores[it] >= threshold }) return SoundKind.PERCUSSION
        return when (names[top]) {
            "Music", "Musical instrument" -> SoundKind.INSTRUMENT
            else -> kinds[top] ?: SoundKind.UNKNOWN
        }
    }

    /** Resolve broad musical windows only. A kit event supplies the context for
     * its weaker children, which can be masked by the overall music score. */
    fun refineMusic(primary: SoundKind, scores: FloatArray): SoundKind {
        if (primary != SoundKind.INSTRUMENT && primary != SoundKind.PERCUSSION) return primary
        if (music < 0) return primary
        var next = -1
        var tied = false
        for (i in scores.indices) {
            if (i == music) continue
            if (next < 0 || scores[i] > scores[next]) {
                next = i
                tied = false
            } else if (scores[i] == scores[next]) tied = true
        }
        if (tied || scores[next] < FLOOR || scores[music] <= scores[next]) return primary
        // An instrument that beat an already strong drum event was specific.
        if (primary == SoundKind.INSTRUMENT && scores[next] >= scores[music] * RELATIVE_FLOOR) return primary
        if (next in kit) return kinds[next]!!
        if (names[next] !in kitParents) return primary

        // Two plausible families may belong to different pads. Keep the broad
        // result in that case. Rimshot and snare are votes for the same role.
        val support = scores[next] * RELATIVE_FLOOR
        var winner = -1
        for (i in kit) {
            if (scores[i] < support) continue
            if (winner >= 0 && kinds[winner] != kinds[i]) {
                // A hi-hat can activate both the child and its cymbal parent.
                if (kinds[winner] !in metals || kinds[i] !in metals || scores[i] == scores[winner]) return primary
            }
            if (winner < 0 || scores[i] > scores[winner]) winner = i
        }
        return if (winner >= 0) kinds[winner]!! else primary
    }

    // A hi-hat is also a cymbal. For a weaker child score require rhythmic context
    // before replacing the broader event. Scores are independent, not additive.
    private fun supportsHat(scores: FloatArray, cymbal: Float): Boolean {
        if (hat < 0 || scores[hat] < maxOf(FLOOR, cymbal * 0.5f)) return false
        return scores[hat] >= cymbal * 0.7f ||
            (percussionEvent >= 0 && scores[percussionEvent] >= cymbal * 0.4f) ||
            (drum >= 0 && scores[drum] >= cymbal * 0.05f)
    }

    companion object {
        private val broadSources = setOf("Musical instrument", "Synthesizer", "Sampler")
        private const val MIN_DRUM_SHARE = 0.05f
        val rhythm = setOf(SoundKind.PERCUSSION, SoundKind.KICK, SoundKind.SNARE,
            SoundKind.HIHAT, SoundKind.CYMBAL, SoundKind.CLAP, SoundKind.SHAKER, SoundKind.TAMBOURINE)
        private val metals = setOf(SoundKind.HIHAT, SoundKind.CYMBAL)
        private val kitRoles = metals + setOf(SoundKind.KICK, SoundKind.SNARE)
        private val kitParents = setOf("Percussion", "Drum", "Drum kit", "Drum machine")
        private const val FLOOR = 0.05f
        private const val RELATIVE_FLOOR = 0.2f
        private val parents = setOf("Musical instrument", "Animal", "Vehicle", "Silence")
        private val spokenLeads = setOf("Speech", "Child speech, kid speaking", "Conversation", "Narration, monologue", "Babbling", "Speech synthesizer", "Shout", "Bellow", "Whoop", "Yell", "Children shouting")
        private val musicLeads = setOf("Plucked string instrument", "Guitar", "Electric guitar", "Bass guitar", "Acoustic guitar", "Steel guitar, slide guitar", "Tapping (guitar technique)", "Strum", "Banjo", "Sitar", "Mandolin", "Zither", "Ukulele", "Keyboard (musical)", "Piano", "Electric piano", "Organ", "Electronic organ", "Hammond organ")
        private val groups = mapOf(
            SoundKind.UNKNOWN to setOf("Silence"),
            SoundKind.PERCUSSION to setOf("Percussion", "Drum kit", "Drum machine", "Drum",
                "Drum roll", "Timpani", "Tabla", "Wood block"),
            SoundKind.CLAP to setOf("Clapping", "Finger snapping", "Hands", "Applause", "Slap, smack"),
            SoundKind.CYMBAL to setOf("Cymbal"),
            SoundKind.HIHAT to setOf("Hi-hat"),
            SoundKind.KICK to setOf("Bass drum"),
            SoundKind.SNARE to setOf("Snare drum", "Rimshot"),
            SoundKind.EXPLOSION to setOf("Thunderstorm", "Thunder", "Fire", "Crackle", "Explosion", "Gunshot, gunfire", "Machine gun", "Fusillade", "Artillery fire", "Fireworks", "Firecracker", "Eruption", "Boom", "Bang", "Cap gun", "Smash, crash"),
            SoundKind.WHISTLE to setOf("Whistling", "Train whistle", "Whistle", "Steam whistle"),
            SoundKind.HORN to setOf("Brass instrument", "French horn", "Vehicle horn, car horn, honking", "Toot", "Air brake", "Air horn, truck horn", "Police car (siren)", "Ambulance (siren)", "Fire engine, fire truck (siren)", "Train horn", "Siren", "Civil defense siren", "Foghorn", "Car alarm"),
            SoundKind.SINGING to setOf("Screaming", "Laughter", "Baby laughter", "Giggle", "Snicker", "Belly laugh", "Chuckle, chortle", "Crying, sobbing", "Baby cry, infant cry", "Sigh", "Singing", "Yodeling", "Mantra", "Child singing", "Rapping", "Humming", "Growling", "Beatboxing", "Gurgling", "Whimper", "Wail, moan", "Groan", "Grunt", "Synthetic singing", "Breathing", "Wheeze", "Snoring", "Gasp", "Pant", "Snort", "Cough", "Throat clearing", "Sneeze", "Sniff", "Gargling", "Burping, eructation", "Hiccup"),
            SoundKind.ANIMAL to setOf("Snake", "Animal", "Domestic animals, pets", "Dog", "Bark", "Cat", "Meow", "Moo", "Pig", "Oink", "Goat", "Bleat", "Sheep", "Fowl", "Chicken, rooster", "Cluck", "Crowing, cock-a-doodle-doo", "Turkey", "Gobble", "Duck", "Quack", "Goose", "Honk", "Wild animals", "Roaring cats (lions, tigers)", "Roar", "Bird", "Bird vocalization, bird call, bird song", "Chirp, tweet", "Squawk", "Pigeon, dove", "Coo", "Crow", "Caw", "Owl", "Hoot", "Bird flight, flapping wings", "Canidae, dogs, wolves", "Frog", "Croak", "Whale vocalization", "Yip", "Howl", "Bow-wow", "Whimper (dog)", "Purr", "Caterwaul", "Livestock, farm animals, working animals", "Horse", "Clip-clop", "Neigh, whinny", "Cattle, bovinae", "Rodents, rats, mice", "Mouse", "Insect", "Cricket", "Mosquito", "Fly, housefly", "Buzz", "Bee, wasp, etc."),
            SoundKind.INSTRUMENT to musicLeads + setOf("Musical instrument", "Synthesizer", "Sampler", "Harpsichord", "Glockenspiel", "Vibraphone", "Steelpan", "Orchestra", "Bowed string instrument", "String section", "Violin, fiddle", "Pizzicato", "Cello", "Double bass", "Wind instrument, woodwind instrument", "Flute", "Saxophone", "Clarinet", "Harp", "Harmonica", "Accordion", "Bagpipes", "Didgeridoo", "Shofar", "Theremin", "Singing bowl", "Sine wave"),
            SoundKind.BELL to setOf("Cowbell", "Gong", "Tubular bells", "Mallet percussion", "Marimba, xylophone", "Bell", "Church bell", "Jingle bell", "Bicycle bell", "Tuning fork", "Chime", "Wind chime", "Change ringing (campanology)", "Telephone", "Telephone bell ringing", "Ringtone", "Alarm clock", "Smoke detector, smoke alarm", "Fire alarm", "Doorbell", "Ding-dong", "Alarm"),
            SoundKind.SCRATCH to setOf("Scratching (performance technique)", "Scratch"),
            SoundKind.VEHICLE to setOf("Vehicle", "Boat, Water vehicle", "Sailboat, sailing ship", "Motorboat, speedboat", "Motor vehicle (road)", "Car", "Tire squeal", "Race car, auto racing", "Truck", "Bus", "Emergency vehicle", "Motorcycle", "Engine", "Medium engine (mid frequency)", "Heavy engine (low frequency)", "Engine knocking", "Engine starting", "Accelerating, revving, vroom", "Rowboat, canoe, kayak", "Ship", "Skidding", "Power windows, electric windows", "Rail transport", "Train", "Railroad car, train wagon", "Train wheels squealing", "Subway, metro, underground", "Aircraft", "Aircraft engine", "Jet engine", "Propeller, airscrew", "Helicopter", "Fixed-wing aircraft, airplane", "Bicycle", "Skateboard", "Light engine (high frequency)", "Idling"),
            SoundKind.SPEECH to (spokenLeads - "Children shouting") + setOf("Whispering", "Chatter", "Hubbub, speech noise, speech babble"),
            SoundKind.CHOIR to setOf("Choir", "Chant", "Crowd", "Cheering", "Children playing", "A capella"),
            SoundKind.TRUMPET to setOf("Trumpet", "Trombone"),
            SoundKind.SHAKER to setOf("Maraca", "Rattle (instrument)", "Rattle"),
            SoundKind.TAMBOURINE to setOf("Tambourine", "Jingle, tinkle", "Keys jangling"),
            SoundKind.SAW to setOf("Sawing", "Filing (rasp)", "Sanding", "Power tool", "Drill", "Chainsaw", "Dental drill, dentist's drill"),
            SoundKind.HAMMER to setOf("Knock", "Hammer", "Tap", "Jackhammer", "Thump, thud", "Thunk", "Whack, thwack", "Chop"),
            SoundKind.TRAFFIC to setOf("Car passing by", "Traffic noise, roadway noise"),
            SoundKind.PING to setOf("Ping", "Sonar", "Ding", "Chink, clink"),
            SoundKind.BUZZ to setOf("Buzzer", "Mains hum", "Hum", "Electric shaver, electric razor", "Electric toothbrush", "Vibration"),
            SoundKind.SWITCH to setOf("Clicking", "Computer keyboard", "Typing", "Typewriter", "Camera", "Single-lens reflex camera"),
            SoundKind.BEEP to setOf("Reversing beeps", "Beep, bleep", "Busy signal", "Telephone dialing, DTMF", "Dial tone", "Chirp tone"),
            SoundKind.POP to setOf("Tick", "Plop", "Burst, pop", "Tick-tock", "Drip"),
        )
    }
}
