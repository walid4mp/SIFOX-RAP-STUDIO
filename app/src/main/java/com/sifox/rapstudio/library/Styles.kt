package com.sifox.rapstudio.library

import com.sifox.rapstudio.model.Hit
import com.sifox.rapstudio.model.Note
import com.sifox.rapstudio.model.Pattern

/**
 * Built-in beats. Everything is original pattern data played by the app's own synthesisers.
 *
 * Drum rows: 32 steps (two bars), `X` accent, `x` normal, `o` ghost, `2 3 4 6` rolls, `.` rest.
 * Melodic rows: `step:length:semitones-from-root` with an optional `*` for a softer note.
 */
class Beat(val name: String, private val drums: Map<Int, String>, private val bass: String, private val lead: String) {
    fun pattern(key: Int) = Pattern(
        hits = drums.flatMap { (pad, row) ->
            require(row.length == 32) { "$name pad $pad has ${row.length} steps" }
            row.mapIndexedNotNull { i, c ->
                when (c) {
                    'X' -> Hit(i, pad, 122); 'x' -> Hit(i, pad, 96); 'o' -> Hit(i, pad, 52)
                    '2', '3', '4', '6' -> Hit(i, pad, 88, c - '0'); '.' -> null
                    else -> error("$name: '$c'")
                }
            }
        },
        bass = notes(bass, 24 + key + if (key < 5) 12 else 0), lead = notes(lead, 60 + key - if (key > 5) 12 else 0),
    )
    private fun notes(s: String, root: Int) = s.split(' ').filter { it.isNotBlank() }.map {
        val (a, b, c) = it.removeSuffix("*").split(':').map(String::toInt)
        Note(a * 24, b * 24, root + c, if (it.endsWith('*')) 70 else 102)
    }
}

class Style(val name: String, val bpm: Float, val swing: Float, val scale: Int, val kit: Int, val bassInst: Int, val leadInst: Int, val beats: List<Beat>)

private const val KICK = 0; private const val SNARE = 1; private const val CLAP = 2; private const val HAT = 3; private const val OHAT = 4; private const val RIM = 5
private const val TOM = 6; private const val PERC = 7; private const val DOUM = 8; private const val TEK = 9; private const val KARK = 10; private const val CRASH = 11

val STYLES = listOf(
    Style("Algerian Trap", 140f, 0f, 7, 0, 0, 6, listOf(
        Beat("Casbah Nights", mapOf(
            KICK to "X.....x...X.....X..x......X..x..", CLAP to "........X...............X.......",
            HAT to "x.x.x.x.x.x.x.3.x.x.x.x.x.4.x.6.", OHAT to "..............x...............x.",
            DOUM to "..........x...........x.........", TEK to "...o..x....o..x....o..x....o..xo"),
            "0:6:0 6:4:0 10:6:1 16:6:0 26:3:-2 29:3:1", "0:3:12 3:1:13* 4:4:12 8:2:8 10:2:7 12:4:5 16:3:7 19:1:8* 20:4:7 24:2:5 26:2:4 28:4:1"),
        Beat("Bab El Oued", mapOf(
            KICK to "X..x......X...x.X.....x...X.....", SNARE to "........X...............X.....o.",
            HAT to "x.xxx.x.x.3.x.x.x.xxx.x.x.x.4.4.", KARK to "x..x..x.x..x..x.x..x..x.x..x..x.",
            RIM to "......x...............x........."),
            "0:3:0 3:7:0 10:4:-4 14:2:-2 16:6:0 22:4:1 26:6:-2", "0:2:0 2:2:1 4:4:4 8:2:5 10:2:4 12:4:1 16:2:4 18:2:5 20:4:7 24:2:8 26:2:7 28:4:5"),
        Beat("Sahara 808", mapOf(
            KICK to "X.......x.....X.X.......x..x....", CLAP to "........X...............X......x",
            HAT to "x.x.x.6.x.x.x.x.x.x.3.3.x.x.x.6.", OHAT to "......................x.........",
            DOUM to "X.....x.....x...X.....x.....x...", TEK to "..x.x...x.x...x...x.x...x.x...xx", CRASH to "x..............................."),
            "0:8:0 8:6:5 14:2:4 16:8:1 24:3:0 27:5:-2", "0:8:12 8:4:13 12:4:16 16:6:17 22:2:16 24:8:13"))),
    Style("Drill DZ", 142f, 0f, 1, 1, 0, 7, listOf(
        Beat("Bloc 16", mapOf(
            KICK to "X.....x....x....X..x......x.....", SNARE to "......X.......X.......X......X..",
            HAT to "x..x..x..x..x.x.x..x..3..x..x.2.", RIM to "...o.......o.......o.......o....", OHAT to "..............................x."),
            "0:6:0 6:5:0 11:5:8 16:3:7 19:7:7 26:6:3", "0:6:12 6:6:15 12:4:14 16:6:12 22:6:10 28:4:7"),
        Beat("Cité Froide", mapOf(
            KICK to "X..x......x.....X.....x....x....", SNARE to "......X.......X.......X.......X.",
            HAT to "x..x..x..x..3...x..x..x..x..4.3.", PERC to "..........x...............x.....", CLAP to "..............................x."),
            "0:3:0 3:7:12 10:6:-2 16:6:-4 22:5:-4 27:5:-5", "0:4:0 4:4:3 8:4:7 12:4:8 16:4:7 20:4:3 24:8:2"),
        Beat("Zone Rouge", mapOf(
            KICK to "X.......x..x....X..x....x.......", SNARE to "......X......X........X.......X.",
            HAT to "x.xx..x.xx..x.3.x.xx..x.xx..6.x.", TEK to "....x......x........x......x....", CRASH to "x..............................."),
            "0:8:0 8:3:3 11:5:2 16:8:-2 24:8:1", "0:3:19 3:3:18 6:2:15 8:8:12 16:3:19 19:3:20 22:2:19 24:8:14"))),
    Style("Rai Rap", 98f, 0.12f, 7, 2, 3, 10, listOf(
        Beat("Wahran", mapOf(
            KICK to "X.....x.X.......X.....x.X...x...", CLAP to "....X.......X.......X.......X...",
            HAT to "x.xxx.xxx.xxx.xxx.xxx.xxx.xxx.xx", DOUM to "X.....x...x.....X.....x...x.....",
            TEK to "..x.x...x...x.x...x.x...x...x.xx", KARK to "x..x..x...x.x...x..x..x...x.x..."),
            "0:3:0 3:3:0 6:2:7 8:3:5 11:3:5 14:2:4 16:3:1 19:3:1 22:2:5 24:3:0 27:3:0 30:2:-2", "0:2:7 2:1:8* 3:3:7 6:2:5 8:2:4 10:2:5 12:4:4 16:2:5 18:1:7* 19:3:5 22:2:4 24:2:1 26:6:0"),
        Beat("Cheb Flow", mapOf(
            KICK to "X...x...X...x...X...x...X...x...", SNARE to "....X..o....X.o.....X..o....X.oo",
            HAT to "..x...x...x...x...x...x...x...x.", PERC to "x..x..x.x..x..x.x..x..x.x..x..x.", TEK to "...x..x....x..x....x..x....x..xx"),
            "2:2:0 6:2:0 10:2:0 14:2:4 18:2:5 22:2:5 26:2:1 30:2:1", "0:3:12 3:3:13 6:4:12 10:2:10 12:4:8 16:3:10 19:3:8 22:4:7 26:2:5 28:4:4"),
        Beat("Sidi Bel Abbes", mapOf(
            KICK to "X.....x.....x...X.....x.....x...", RIM to "....x.......x.......x.......x...", DOUM to "X..x....X.......X..x....X.....x.",
            TEK to "....x.x...x.x.x.....x.x...x.x.xx", KARK to "xoxxoxxoxxoxxoxxxoxxoxxoxxoxxoxx", CLAP to "............X...............X..."),
            "0:6:0 6:6:-2 12:4:-4 16:6:-5 22:6:-4 28:4:-2", "0:4:0 4:2:1 6:2:4 8:6:5 14:2:4 16:4:7 20:2:8 22:2:7 24:4:5 28:4:4"))),
    Style("Boom Bap", 90f, 0.3f, 1, 3, 1, 4, listOf(
        Beat("Cassette 94", mapOf(
            KICK to "X......x..X.....X.x....x..X.....", SNARE to "....X.......X..o....X.......X...",
            HAT to "x.x.x.x.x.x.x.x.x.x.x.x.x.x.x.x.", OHAT to "..............x................."),
            "0:3:0 7:1:0 10:3:-2 16:2:-4 18:2:-4 23:1:-5 26:4:-5", "0:4:0 0:4:3 0:4:7 6:4:0* 6:4:3* 16:4:-4 16:4:0 16:4:3 22:4:-5* 22:4:-1* 26:4:2"),
        Beat("Vinyl Dust", mapOf(
            KICK to "X..x......x..x..X..x......x.....", SNARE to "....X..o....X.......X..o.o..X..o",
            HAT to "x.xox.x.x.xox.x.x.xox.x.x.xox.xx", RIM to "..........o...............o....."),
            "0:3:0 3:2:0 10:3:3 13:3:5 16:3:7 19:3:7 26:4:5", "0:2:12 3:2:10 6:2:7 8:6:3 16:2:5 19:2:7 22:2:10 24:6:7"),
        Beat("Cypher", mapOf(
            KICK to "X.x.....X.x.....X.x......xx.....", SNARE to "....X.......X.......X.......X.o.",
            HAT to "xoxoxoxoxoxoxoxoxoxoxoxoxoxoxoxo", CLAP to "............x...............x...", CRASH to "x..............................."),
            "0:2:0 2:4:0 8:2:0 10:4:-5 16:2:-4 18:4:-4 25:3:-2", "4:2:12 4:2:15 4:2:19 12:2:12 12:2:15 12:2:19 20:2:8 20:2:12 20:2:15 28:2:10 28:2:14 28:2:17"))),
    Style("Lo-Fi", 78f, 0.36f, 4, 4, 1, 4, listOf(
        Beat("Rainy Algiers", mapOf(
            KICK to "x......x..x.....x.....x...x.....", SNARE to "....x.......x.......x.......x..o",
            HAT to "o.x.o.x.o.x.o.x.o.x.o.x.o.x.o.xx", RIM to "...............o................"),
            "0:6:0 7:2:0 10:5:-2 16:6:-4 22:3:-4 26:5:-5", "0:8:0* 0:8:3* 0:8:7* 0:8:10* 10:5:14* 16:8:-4* 16:8:0* 16:8:3* 16:8:7* 26:4:10*"),
        Beat("3 AM", mapOf(
            KICK to "x.........x.....x..x......x.....", RIM to "....x.......x.......x.......x...",
            HAT to "x.o.x.o.x.o.x.o.x.o.x.o.x.o.x.o.", PERC to "..........o..........o.........."),
            "0:8:0 10:5:5 16:8:3 26:5:-2", "0:4:12* 4:4:10* 8:7:7* 16:4:9* 20:4:7* 24:7:3*"),
        Beat("Café Maure", mapOf(
            KICK to "x.....x...x.....x.....x.........", SNARE to "....x.......x.......x.......x...",
            HAT to "..x...x...x...x...x...x...x...xo", DOUM to "........o...............o.......", TEK to "......o.......o.......o.....o.o."),
            "0:5:0 6:3:0 10:5:3 16:5:-2 22:8:-4", "0:3:7* 3:3:9* 6:6:10* 16:3:7* 19:3:5* 22:8:3*"))),
    Style("Melodic Rap", 128f, 0f, 1, 5, 0, 5, listOf(
        Beat("Blue Hour", mapOf(
            KICK to "X.........x.....X.....x...x.....", CLAP to "........X...............X.......",
            HAT to "x.x.x.x.x.x.x.x.x.x.x.x.x.x.3.x.", OHAT to "....................x..........."),
            "0:10:-4 10:6:-4 16:6:-2 22:4:-2 26:6:0", "0:2:12 2:2:15 4:4:19 8:2:17 10:2:15 12:4:12 16:2:14 18:2:17 20:4:22 24:2:19 26:2:17 28:4:15"),
        Beat("Lettre à Yemma", mapOf(
            KICK to "X.......x.......X..x....x.......", SNARE to "........X...............X.......",
            HAT to "x...x.x.x...x.x.x...x.x.x...4.x.", RIM to "......o.......o.......o.......o.", CRASH to "x..............................."),
            "0:8:0 8:8:0 16:8:-4 24:8:-2", "0:6:7 6:2:8 8:8:7 16:6:3 22:2:5 24:4:2 28:4:3"),
        Beat("Sans Toi", mapOf(
            KICK to "X.....x...x.....X.....x......x..", CLAP to "........X...............X....x..",
            HAT to "x.x.x.3.x.x.x.x.x.x.x.x.x.3.x.4.", OHAT to "..............x................."),
            "0:6:3 6:10:3 16:6:-2 22:4:-2 26:6:0", "0:3:15 3:3:14 6:4:12 10:6:7 16:3:14 19:3:12 22:4:10 26:6:12"))),
)

enum class LoopPart { DRUMS, BASS, LEAD }
