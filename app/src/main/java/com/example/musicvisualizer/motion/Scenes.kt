package com.example.musicvisualizer.motion

import android.graphics.Color

/**
 * The scenes the Motion lab offers. Each is just a list of reusable clips with timings: to make a new piece,
 * copy one of these builders and change the clips and numbers.
 */
object Scenes {
    class Entry(val title: String, val build: () -> ClipScene)

    val all = listOf(
        Entry("Legendary · red white blue (60 s)") { legendaryRwb() },
        Entry("Legendary · pastel (60 s)") { legendary() },
        Entry("Pastel dawn (20 s)") { pastelDawn() },
    )

    /** Finishes a scene: light rays need to know their scene to ask it for blockers. */
    private fun scene(title: String, dur: Double, songStart: Double?, clips: List<Clip>): ClipScene {
        val s = ClipScene(title, dur, songStart, clips)
        clips.filterIsInstance<LightRaysClip>().forEach { it.scene = s }
        return s
    }

    /**
     * "Legendary": one minute of the user's song, 0:48.9 to 1:48.9 (123 BPM; beat = 0.4876 s).
     * Measured from the file: phrase 1 (0-15.6 s) steady, phrase 2 (15.6-31.2 s) quieter bass then a build,
     * the drop lands at 31.2 s (song 1:20.1), phrase 4 from 46.8 s.
     */
    fun legendary(): ClipScene {
        val b = 60.0 / 123.046875 // one beat
        fun beat(k: Int) = k * b
        val drop = beat(64)
        val p4 = beat(96)
        val end = 60.0
        val sun = SunClip(Track.of(0.0 to 0.62f, end to 0.5f), Track.of(0.0 to 980f, 10.0 to 340f, drop to 300f, end to 360f), 0.0, end)
        val letters = listOf("L", "E", "G", "E", "N", "D", "A", "R", "Y")
        val clips = listOf(
            CameraClip(
                z = Track(Key(0.0, 0f), Key(15.6, 0f), Key(29.0, 420f, Ease::inn), Key(drop - 0.1, 760f, Ease::out),
                    Key(drop + 0.6, 0f), Key(45.0, 180f), Key(end, 0f)),
                yaw = Track.of(15.6 to 0f, 22.0 to -7f, 29.0 to 6f, drop to 0f, 40.0 to -4f, 52.0 to 4f, end to 0f),
                shake = 11f,
            ),
            SkyClip(0xFFB8B5F0.toInt(), 0xFFFFD6CC.toInt(), 0xFFF0B6DA.toInt(), 0xFFFFE6B8.toInt(),
                Track.of(0.0 to 0f, drop to 0.45f, 46.0 to 1f), 0.0, end),
            sun,
            CloudsClip(0.0, end),
            LightRaysClip(sun, Track.of(0.0 to 0.7f, 17.0 to 0.7f, 19.0 to 0.35f, 26.0 to 0.35f, drop - 0.2 to 1.5f, drop + 1.0 to 1.1f, end to 1.0f), 0.0, end),
            ShapesClip(start = 3.9, end = 29.8, morphAt = 15.6, morphBack = 23.4),
            WireframeClip(15.6, drop - 0.2),
            AttractorClip(drop, p4 + 0.4),
            RainClip(drop, p4),
            BallsClip(drop + 0.4, p4 + 1.0, floatAt = p4 - 1.6),
            BeatBurstsClip(drop, p4, name = "Beat bursts (drop)"),
            EmblemClip(p4, end - 0.3, drawFrom = p4, drawTo = p4 + beat(8)),
            ArcBarsClip(p4 + beat(2), end - 0.4),
            LineWaveClip(p4 + beat(4), end - 0.4),
            BeatBurstsClip(p4 + beat(8), end - 0.8, count = 20, name = "Beat bursts (finale)"),
            SparklesClip(0.0, end),
            WordsClip("Title LEGENDARY (intro)", letters, List(9) { beat(4 + it) }, 170f, 84f,
                Color.rgb(70, 60, 95), Color.argb(200, 255, 176, 208), 1.5, 14.6),
            TypewriterClip("now playing — legendary", 90f, Stage.H - 110f, 7.8, 15.4),
            WordsClip("Title LEGENDARY (finale)", letters, List(9) { p4 + beat(12 + it) }, 170f, 84f,
                Color.WHITE, Color.argb(170, 120, 90, 190), p4 + beat(11), end - 0.3),
            WashClip("Drop flash", Color.WHITE, Track(Key(drop - 0.35, 0f, Ease::inn), Key(drop, 0.95f, Ease::out), Key(drop + 1.0, 0f)), drop - 0.4, drop + 1.1),
            WashClip("Fade in / out", Color.WHITE, Track.of(0.0 to 1f, 0.8 to 0f, end - 0.8 to 0f, end to 1f), 0.0, end),
            GradeClip(Grade.DREAMY, Grade.WARM, Track.of(28.0 to 0f, drop + 1.5 to 1f), 0.0, end),
            FilmClip(Track(Key(27.5, 0f), Key(drop - 0.1, 1f, Ease::out), Key(drop + 0.25, 0f), Key(52.0, 0f), Key(53.5, 1f)), 0.0, end),
        )
        return scene("Legendary", end, 48.93, clips)
    }

    /**
     * "Legendary" in red, white and deep blue: same song minute and timing as [legendary], new poster-like look.
     * Deep navy night, a red sun on a scrolling grid horizon seen through blinds (striped light rays), bold white
     * type with red highlight, diamonds, stripe wipes, a red drop, rising embers, a star crest.
     */
    fun legendaryRwb(): ClipScene {
        val b = 60.0 / 123.046875
        fun beat(k: Int) = k * b
        val drop = beat(64)
        val p2 = beat(32)
        val p4 = beat(96)
        val end = 60.0
        val red = Color.rgb(230, 30, 45)
        val white = Color.WHITE
        val navy = Color.rgb(10, 22, 70)
        val blue = Color.rgb(36, 72, 190)
        val deep = Color.rgb(5, 10, 36)
        val rwb = intArrayOf(red, white, blue, white)
        val bold = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
        val sun = SunClip(Track.of(0.0 to 0.5f), Track.of(0.0 to 900f, 9.0 to 600f, drop to 560f, end to 600f), 0.0, end,
            core = red, halo = Color.rgb(255, 80, 90), size = 120f, z = 2400f)
        val letters = listOf("L", "E", "G", "E", "N", "D", "A", "R", "Y")
        val clips = listOf(
            CameraClip(
                z = Track(Key(0.0, 0f), Key(p2, 0f), Key(29.0, 420f, Ease::inn), Key(drop - 0.1, 760f, Ease::out),
                    Key(drop + 0.6, 0f), Key(45.0, 180f), Key(end, 0f)),
                yaw = Track.of(p2 to 0f, 22.0 to -6f, 29.0 to 5f, drop to 0f, 40.0 to -4f, 52.0 to 4f, end to 0f),
                shake = 13f,
            ),
            SkyClip(deep, navy, Color.rgb(8, 10, 40), Color.rgb(70, 14, 40), Track.of(0.0 to 0f, drop - 1.0 to 0.2f, drop to 1f, p4 to 0.6f, end to 0.3f), 0.0, end),
            sun,
            GridFloorClip(0.0, end, beatSec = b, color = Color.rgb(120, 160, 255)),
            BlindsClip(0.0, drop + 0.3, top = 360f, bottom = 780f, count = 9,
                open = Track.of(0.0 to 0.25f, p2 to 0.45f, 29.0 to 0.75f, drop to 0.95f), color = navy, edge = Color.rgb(120, 160, 255)),
            LightRaysClip(sun, Track.of(0.0 to 0.8f, 17.0 to 0.8f, 19.0 to 0.45f, 26.0 to 0.45f, drop - 0.2 to 1.7f, drop + 1.0 to 1.2f, end to 1.0f),
                0.0, end, color = Color.rgb(255, 225, 225), length = 0.7f),
            ShapesClip(start = 3.9, end = 29.8, morphAt = p2, morphBack = 23.4, colorsA = rwb, colorsB = intArrayOf(red, blue, white),
                roundA = 0f, roundB = 0.5f, outline = navy),
            WireframeClip(p2, drop - 0.2, needleColor = white, cubeColor = red),
            AttractorClip(drop, p4 + 0.4, color = Color.rgb(200, 215, 255), opacity = 90),
            BallsClip(drop + 0.4, p4 + 1.0, floatAt = p4 - 1.6, colors = rwb),
            BeatBurstsClip(drop, p4, name = "Beat bursts (drop)", color = white),
            EmitterClip("Rising embers", Emitter(seed = 31, rate = 40f, life = 3.2f, x0 = 0f, x1 = Stage.W, y0 = Stage.H + 20f, y1 = Stage.H + 60f,
                vy = -330f, vSpread = 60f, wind = 160f, size0 = 3f, size1 = 7f, shape = ParticleShape.DOT), red, drop - 0.2, end, glow = 10f),
            EmitterClip("White sparks", Emitter(seed = 37, rate = 10f, life = 2.4f, x0 = 0f, x1 = Stage.W, y0 = 120f, y1 = 900f,
                vy = -20f, vSpread = 18f, size0 = 5f, size1 = 12f, spin = 60f, shape = ParticleShape.SPARKLE), white, 0.0, end, opacity = 0.8f),
            EmblemClip(p4, end - 0.3, drawFrom = p4, drawTo = p4 + beat(8), shape = EmblemShapes.starCrest(),
                name = "Star crest (draw-on)", color = white, glowColor = red),
            ArcBarsClip(p4 + beat(2), end - 0.4, color = red),
            LineWaveClip(p4 + beat(4), end - 0.4, color = Color.rgb(150, 180, 255)),
            BeatBurstsClip(p4 + beat(8), end - 0.8, count = 20, name = "Beat bursts (finale)", color = red),
            WordsClip("Title LEGENDARY (intro)", letters, List(9) { beat(4 + it) }, 180f, 96f,
                white, Color.argb(230, 230, 30, 45), 1.5, 14.6, typeface = bold),
            TypewriterClip("LEGENDARY  —  123 BPM", 90f, Stage.H - 110f, 7.8, 15.4, ink = navy, box = white),
            WordsClip("Title LEGENDARY (finale)", letters, List(9) { p4 + beat(12 + it) }, 180f, 96f,
                white, Color.argb(220, 36, 72, 190), p4 + beat(11), end - 0.3, typeface = bold),
            StripeWipeClip(listOf(p2 - 0.45, drop - 0.45, p4 - 0.45), intArrayOf(red, white, blue), 0.9, 0.0, end),
            WashClip("Drop flash (red)", red, Track(Key(drop - 0.3, 0f, Ease::inn), Key(drop, 0.85f, Ease::out), Key(drop + 0.9, 0f)), drop - 0.4, drop + 1.0),
            WashClip("Fade in / out", deep, Track.of(0.0 to 1f, 0.8 to 0f, end - 0.8 to 0f, end to 1f), 0.0, end),
            GradeClip(Grade.BOLD, Grade.BOLD_HOT, Track.of(28.0 to 0f, drop + 0.5 to 1f, p4 to 0.6f), 0.0, end),
            FilmClip(Track(Key(27.5, 0f), Key(drop - 0.1, 1f, Ease::out), Key(drop + 0.25, 0f), Key(52.0, 0f), Key(53.5, 1f)), 0.0, end,
                grain = 0.12f, vignette = 0.45f, leak = 0.35f, leakColor = Color.rgb(255, 60, 70)),
        )
        return scene("Legendary RWB", end, 48.93, clips)
    }

    /** "Pastel dawn": the first 20-second demo, now as clips. */
    fun pastelDawn(): ClipScene {
        val sun = SunClip(Track.of(0.0 to 0.62f, 20.0 to 0.55f), Track.of(0.0 to 980f, 5.0 to 330f, 12.0 to 300f, 16.0 to 420f, 20.0 to 380f), 0.0, 20.0)
        val clips = listOf(
            CameraClip(Track.of(7.5 to 0f, 13.0 to 420f, 16.0 to 260f, 20.0 to 0f), Track.of(7.5 to 0f, 10.5 to -7f, 13.5 to 6f, 16.0 to 0f)),
            SkyClip(0xFFB8B5F0.toInt(), 0xFFFFD6CC.toInt(), 0xFFE7B6E6.toInt(), 0xFFFFE2B8.toInt(), Track.of(0.0 to 0f, 20.0 to 1f), 0.0, 20.0),
            sun,
            CloudsClip(0.0, 20.0),
            LightRaysClip(sun, Track.of(0.0 to 1f), 0.0, 20.0),
            ShapesClip(4.0, 11.8, morphAt = 6.5),
            WireframeClip(8.0, 13.5),
            AttractorClip(12.0, 16.8),
            RainClip(12.0, 17.0),
            BallsClip(12.5, 19.5, floatAt = 17.0),
            EmblemClip(15.0, 20.0, 15.2, 17.6),
            ArcBarsClip(16.0, 20.0),
            LineWaveClip(16.4, 20.0),
            BeatBurstsClip(16.0, 20.0),
            SparklesClip(0.0, 20.0),
            WordsClip("Lyric line", listOf("every", "light", "finds", "its", "way", "home"), listOf(1.0, 1.6, 2.2, 2.8, 3.4, 4.0), 150f, 58f,
                Color.rgb(70, 60, 95), Color.argb(200, 255, 176, 208), 0.6, 7.5),
            TypewriterClip("now playing — pastel dawn", 90f, Stage.H - 110f, 8.4, 13.2),
            WashClip("Fade in / out", Color.WHITE, Track.of(0.0 to 1f, 0.8 to 0f, 19.2 to 0f, 20.0 to 1f), 0.0, 20.0),
            GradeClip(Grade.DREAMY, Grade.WARM, Track.of(14.0 to 0f, 18.5 to 1f), 0.0, 20.0),
            FilmClip(Track.of(16.5 to 0f, 17.8 to 1f, ease = Ease::out), 0.0, 20.0),
        )
        return scene("Pastel dawn", 20.0, null, clips)
    }
}
