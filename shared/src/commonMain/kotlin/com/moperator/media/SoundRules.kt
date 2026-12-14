package com.moperator.media

/** Interprets all 521 public AudioSet outputs, including contextual classes without a pad family. */
internal class SoundRules(private val names: List<String>) {
    init {
        require(names.size == EVENT_COUNT && names.distinct().size == EVENT_COUNT)
    }

    private val kinds = names.map { name -> groups.entries.firstOrNull { name in it.value }?.key }

    private val hat = names.indexOf("Hi-hat")
    private val percussionEvent = names.indexOf("Percussion")
    private val drum = names.indexOf("Drum")
    private val percussion = names.indices.filter { kinds[it] == SoundKind.PERCUSSION }
    private val details = names.indices.filter { kinds[it] != null && names[it] !in parents && it !in percussion }

    fun classify(scores: FloatArray): SoundKind {
        require(scores.size == names.size && scores.all { it in 0f..1f })
        val top = scores.indices.maxBy { scores[it] }
        if (names[top] == "Silence" || scores[top] < FLOOR) return SoundKind.UNKNOWN
        // Parent events often dominate their children. Prefer a supported specific
        // class when its score is substantial relative to the strongest event.
        val threshold = maxOf(FLOOR, scores[top] * RELATIVE_FLOOR)
        val detail = details.maxByOrNull { scores[it] }
        if (detail != null && scores[detail] >= threshold) {
            if (kinds[detail] == SoundKind.CYMBAL && supportsHat(scores, scores[detail])) {
                return SoundKind.HIHAT
            }
            return kinds[detail]!!
        }
        if (percussion.any { scores[it] >= threshold }) return SoundKind.PERCUSSION
        return when (names[top]) {
            "Music", "Musical instrument" -> SoundKind.INSTRUMENT
            else -> kinds[top] ?: SoundKind.UNKNOWN
        }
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
        val rhythm = setOf(SoundKind.PERCUSSION, SoundKind.KICK, SoundKind.SNARE,
            SoundKind.HIHAT, SoundKind.CYMBAL, SoundKind.CLAP, SoundKind.SHAKER, SoundKind.TAMBOURINE)
        private const val FLOOR = 0.05f
        private const val RELATIVE_FLOOR = 0.2f
        private val parents = setOf("Musical instrument", "Animal", "Vehicle", "Silence")
        private val spokenLeads = setOf("Speech", "Child speech, kid speaking", "Conversation", "Narration, monologue", "Babbling", "Speech synthesizer", "Shout", "Bellow", "Whoop", "Yell", "Children shouting")
        private val musicLeads = setOf("Plucked string instrument", "Guitar", "Electric guitar", "Bass guitar", "Acoustic guitar", "Steel guitar, slide guitar", "Tapping (guitar technique)", "Strum", "Banjo", "Sitar", "Mandolin", "Zither", "Ukulele", "Keyboard (musical)", "Piano", "Electric piano", "Organ", "Electronic organ", "Hammond organ")
        private val groups = mapOf(
            SoundKind.UNKNOWN to setOf("Silence"),
            SoundKind.PERCUSSION to setOf("Percussion", "Drum kit", "Drum machine", "Drum",
                "Drum roll", "Timpani", "Tabla", "Wood block"),
            SoundKind.CLAP to setOf("Clapping", "Finger snapping"),
            SoundKind.CYMBAL to setOf("Cymbal"),
            SoundKind.HIHAT to setOf("Hi-hat"),
            SoundKind.KICK to setOf("Bass drum"),
            SoundKind.SNARE to setOf("Snare drum", "Rimshot"),
            SoundKind.EXPLOSION to setOf("Thunderstorm", "Thunder", "Fire", "Crackle", "Drill", "Explosion", "Gunshot, gunfire", "Machine gun", "Fusillade", "Artillery fire", "Fireworks", "Firecracker", "Eruption", "Boom"),
            SoundKind.WHISTLE to setOf("Whistling", "Train whistle", "Whistle", "Steam whistle"),
            SoundKind.HORN to setOf("Brass instrument", "French horn", "Vehicle horn, car horn, honking", "Toot", "Air brake", "Air horn, truck horn", "Police car (siren)", "Ambulance (siren)", "Fire engine, fire truck (siren)", "Train horn", "Siren", "Civil defense siren", "Foghorn"),
            SoundKind.SINGING to setOf("Screaming", "Laughter", "Baby laughter", "Giggle", "Snicker", "Belly laugh", "Chuckle, chortle", "Crying, sobbing", "Baby cry, infant cry", "Sigh", "Singing", "Yodeling", "Mantra", "Child singing", "Rapping", "Humming", "Growling", "Beatboxing", "Gurgling"),
            SoundKind.ANIMAL to setOf("Snake", "Animal", "Domestic animals, pets", "Dog", "Bark", "Cat", "Meow", "Moo", "Pig", "Oink", "Goat", "Bleat", "Sheep", "Fowl", "Chicken, rooster", "Cluck", "Crowing, cock-a-doodle-doo", "Turkey", "Gobble", "Duck", "Quack", "Goose", "Honk", "Wild animals", "Roaring cats (lions, tigers)", "Roar", "Bird", "Bird vocalization, bird call, bird song", "Chirp, tweet", "Squawk", "Pigeon, dove", "Coo", "Crow", "Caw", "Owl", "Hoot", "Bird flight, flapping wings", "Canidae, dogs, wolves", "Frog", "Croak", "Rattle", "Whale vocalization"),
            SoundKind.INSTRUMENT to musicLeads + setOf("Musical instrument", "Synthesizer", "Sampler", "Harpsichord", "Glockenspiel", "Vibraphone", "Steelpan", "Orchestra", "Bowed string instrument", "String section", "Violin, fiddle", "Pizzicato", "Cello", "Double bass", "Wind instrument, woodwind instrument", "Flute", "Saxophone", "Clarinet", "Harp", "Harmonica", "Accordion", "Bagpipes", "Didgeridoo", "Shofar", "Theremin", "Singing bowl", "Sine wave"),
            SoundKind.BELL to setOf("Cowbell", "Gong", "Tubular bells", "Mallet percussion", "Marimba, xylophone", "Bell", "Church bell", "Jingle bell", "Bicycle bell", "Tuning fork", "Chime", "Wind chime", "Change ringing (campanology)", "Telephone", "Telephone bell ringing", "Ringtone", "Busy signal", "Alarm clock", "Smoke detector, smoke alarm", "Fire alarm"),
            SoundKind.SCRATCH to setOf("Scratching (performance technique)"),
            SoundKind.VEHICLE to setOf("Vehicle", "Boat, Water vehicle", "Sailboat, sailing ship", "Motorboat, speedboat", "Motor vehicle (road)", "Car", "Tire squeal", "Race car, auto racing", "Truck", "Bus", "Emergency vehicle", "Motorcycle", "Engine", "Medium engine (mid frequency)", "Heavy engine (low frequency)", "Engine knocking", "Engine starting", "Accelerating, revving, vroom"),
            SoundKind.SPEECH to (spokenLeads - "Children shouting") + setOf("Whispering", "Chatter", "Hubbub, speech noise, speech babble"),
            SoundKind.CHOIR to setOf("Choir", "Chant", "Crowd"),
            SoundKind.TRUMPET to setOf("Trumpet", "Trombone"),
            SoundKind.SHAKER to setOf("Maraca", "Rattle (instrument)"),
            SoundKind.TAMBOURINE to setOf("Tambourine"),
            SoundKind.SAW to setOf("Sawing", "Filing (rasp)", "Sanding", "Power tool"),
            SoundKind.HAMMER to setOf("Knock", "Hammer"),
            SoundKind.TRAFFIC to setOf("Car passing by", "Traffic noise, roadway noise"),
            SoundKind.PING to setOf("Ping"),
            SoundKind.BUZZ to setOf("Buzzer"),
            SoundKind.BEEP to setOf("Reversing beeps", "Beep, bleep"),
            SoundKind.POP to setOf("Tick", "Plop"),
        )
    }
}
