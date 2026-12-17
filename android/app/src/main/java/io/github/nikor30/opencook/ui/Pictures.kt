package io.github.nikor30.opencook.ui

/**
 * Small coloured pictures for the AI-Cooking programmes, on a 48 × 48 grid as SVG path data.
 * Drawn once into a bitmap like the icons (see [Picture]); the colours are the food's own and stay
 * the same in every day theme.
 */
class Layer(val path: String, val color: Long, val stroke: Float = 0f)

private fun f(path: String, color: Long) = Layer(path, color)
private fun s(path: String, color: Long, width: Float = 1.6f) = Layer(path, color, width)
private fun dot(x: Float, y: Float, r: Float) = "M${x - r} ${y}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0z"
private fun dots(r: Float, vararg xy: Float) = xy.toList().chunked(2).joinToString("") { (x, y) -> dot(x, y, r) }

private const val BOWL = "M7 27h34a17 15 0 0 1-34 0z"
private const val RIM = "M6 25.5h36v3H6z"

val PICTURES: Map<String, List<Layer>> = mapOf(
    "rinse" to listOf(
        f("M8 30h32v5a7 7 0 0 1-7 7H15a7 7 0 0 1-7-7z", 0xFF8FA3B5),
        f("M5 28h38v4H5z", 0xFF6E8396),
        f("M24 4c0 0 9 9.5 9 15.5a9 9 0 0 1-18 0c0-6 9-15.5 9-15.5z", 0xFF5AB0E8),
        f(dot(20.5f, 20f, 2.2f), 0x99FFFFFF),
        f(dots(1.8f, 36f, 9f, 11f, 13f, 38.5f, 18f), 0xFFA8DCF7),
    ),
    "pasta" to listOf(
        f("M10 27c1-8 7-12 14-12s13 4 14 12z", 0xFFF2C14E),
        s("M14 25c2-5 7-7 11-4s7 2 9-1M13 21c4-4 10-5 14-2M20 26c1-3 5-5 8-3s5 1 6 0M16 17.5c3-1.5 7-1.5 10 0", 0xFFD99A2B, 1.4f),
        f(dot(24f, 17f, 3.6f), 0xFFD9483B),
        f("M27 13c2.5-2 5-2 6.5 0-2 1.6-4.4 1.8-6.5 0z", 0xFF5E9E4A),
        f(BOWL, 0xFFF3EDE4),
        f(RIM, 0xFFD9CDBB),
        s("M14 35h20", 0xFFE2D6C3, 1.2f),
    ),
    "rice" to listOf(
        f("M10 27c1-8 7-12 14-12s13 4 14 12z", 0xFFFBF8F1),
        s("M15 22l1.6-.8M20 19l1.6.3M26 18.5l1.4.9M31 21.5l1.3 1M18 24.5l1.5-.6M24 23l1.6.2M29 25l1.4.6", 0xFFD9D0BD, 1.3f),
        f(BOWL, 0xFF3D6E9E),
        f(RIM, 0xFF2F587F),
        s("M13 33c2 1.5 4 1.5 6 0s4-1.5 6 0 4 1.5 6 0 4-1.5 5 0", 0xFF9CC0E0, 1.3f),
    ),
    "quinoa" to listOf(
        f("M10 27c1-8 7-12 14-12s13 4 14 12z", 0xFFE4C99A),
        f(dots(0.9f, 15f, 23f, 19f, 19.5f, 24f, 18f, 29f, 19.5f, 33f, 23f, 21f, 23.5f, 27f, 23f, 24f, 21f), 0xFFB5523B),
        f(dots(0.8f, 17f, 21.5f, 22f, 20.5f, 26f, 20f, 31f, 21.5f, 18f, 25f, 30f, 25f), 0xFFC79F60),
        f(BOWL, 0xFFC9734A),
        f(RIM, 0xFFA85B37),
    ),
    "rice-pudding" to listOf(
        f("M10 27c1-8 7-12 14-12s13 4 14 12z", 0xFFF6EBD3),
        f(dots(0.6f, 16f, 22f, 19f, 19f, 23f, 21f, 27f, 18.5f, 30f, 22f, 25f, 24f, 20f, 24.5f), 0xFFA0612E),
        f(dots(2.8f, 22f, 15f, 28.5f, 16f), 0xFFC8323C),
        s("M22 12.5c1-3 3-5 6-6M28.5 13.5c0-3-.3-5-.5-7", 0xFF5E9E4A, 1.2f),
        f(BOWL, 0xFFFFFFFF),
        f(RIM, 0xFFDCE3EA),
    ),
    "corn" to listOf(
        f("M24 4c6 0 9 8.5 9 19s-3 19-9 19-9-8.5-9-19 3-19 9-19z", 0xFFF5C842),
        s("M17 12h14M15.6 17.5h16.8M15.2 23h17.6M15.5 28.5h17M16.6 34h14.8M21 5.5v35M27 5.5v35", 0xFFD9A21E, 1.2f),
        f("M24 44c-9-1.5-15-9.5-14-23 4 6.5 9 11 14 23z", 0xFF7BB661),
        f("M24 44c9-1.5 15-9.5 14-23-4 6.5-9 11-14 23z", 0xFF5E9E4A),
    ),
    "pizza" to listOf(
        f("M7 13c11-6.5 23-6.5 34 0L24 43z", 0xFFF2B84B),
        f("M7 13c11-6.5 23-6.5 34 0l-1.8 3.4c-10-5.6-20.4-5.6-30.4 0z", 0xFFC9853A),
        f(dots(3f, 19f, 20f, 29f, 21f, 24f, 31f), 0xFFC2412F),
        f(dots(0.8f, 18f, 19f, 28f, 20f, 23f, 30f), 0x66FFFFFF),
        f("M23 23c2-2 4.5-2 6 0-2 1.6-4 1.6-6 0zM14 26.5c1.5-1.5 3.5-1.5 4.5 0-1.5 1.2-3 1.2-4.5 0z", 0xFF5E9E4A),
    ),
    "bread" to listOf(
        f("M5 31c0-10 8.5-17 19-17s19 7 19 17v4a4 4 0 0 1-4 4H9a4 4 0 0 1-4-4z", 0xFFC98A46),
        f("M8 28c1-7.5 7.5-12 16-12s15 4.5 16 12c-5-3-10.5-4-16-4s-11 1-16 4z", 0xFFE0A862),
        s("M14 21.5l3.5 5M21.5 19l3.5 6M29 19.5l3.5 5.5", 0xFF8E5A2A, 2f),
    ),
    "rolls" to listOf(
        f(dot(16f, 27f, 11f), 0xFFC98A46),
        f(dot(16f, 25f, 9f), 0xFFE0A862),
        f(dot(33f, 22f, 10f), 0xFFC98A46),
        f(dot(33f, 20.2f, 8.2f), 0xFFE0A862),
        s("M11 25c3-2 7-2 10 0M28.5 20c3-2 6-2 9 0", 0xFF8E5A2A, 2f),
        f(dots(0.7f, 13f, 21f, 18f, 20.5f, 15.5f, 29f, 31f, 16.5f, 35.5f, 17f, 33f, 24.5f), 0xFFFBF3E4),
    ),
    "rise" to listOf(
        f("M9 28c0-10 6.5-16 15-16s15 6 15 16z", 0xFFF3E2C0),
        f(dot(19f, 19f, 2.6f), 0x88FFFFFF),
        s("M24 3.5v6M20.5 6.5l3.5-3 3.5 3", 0xFFE0A862, 2f),
        f(BOWL, 0xFF8FB3C9),
        f(RIM, 0xFF6E95AE),
    ),
    "yogurt" to listOf(
        f("M13 15h22v23a5 5 0 0 1-5 5H18a5 5 0 0 1-5-5z", 0xFFDCEAF2),
        f("M15 22h18v16a3 3 0 0 1-3 3H18a3 3 0 0 1-3-3z", 0xFFFAF7F2),
        f("M15 22h18v4c-3 2-6-1-9 1s-6-1-9 1z", 0xFFE25A7A),
        f(dots(1.6f, 20f, 19f, 27f, 18.5f), 0xFF8E3B6B),
        f("M12 9h24a1.5 1.5 0 0 1 1.5 1.5v3a1.5 1.5 0 0 1-1.5 1.5H12a1.5 1.5 0 0 1-1.5-1.5v-3A1.5 1.5 0 0 1 12 9z", 0xFF6C9BD2),
        s("M17 30v7", 0x99FFFFFF, 2f),
    ),
    "chocolate" to listOf(
        f("M12 6h22a3 3 0 0 1 3 3v24H9V9a3 3 0 0 1 3-3z", 0xFF7A4A2A),
        s("M9 15h28M9 24h28M18.3 6v27M27.6 6v27", 0xFF5C3519, 1.4f),
        f("M8 29h30v11a3 3 0 0 1-3 3H11a3 3 0 0 1-3-3z", 0xFFC9CED6),
        f("M8 29h30l-3 3-3-3-3 3-3-3-3 3-3-3-3 3-3-3-3 3-3-3z", 0xFFE8EBEF),
        f(dot(14f, 11f, 1.2f), 0x44FFFFFF),
    ),
    "fish" to listOf(
        f("M5 24c6-9 17-12 27-6l9-6.5v25l-9-6.5c-10 6-21 3-27-6z", 0xFFF08A5D),
        s("M10 27c7 4.5 15 5.5 22 1.5", 0xFFF9C1A5, 1.6f),
        s("M19 17.5v13M24 16.5v15", 0xFFE06D42, 1.2f),
        f(dot(11.5f, 22f, 1.7f), 0xFF2B2B2B),
    ),
    "chicken" to listOf(
        s("M19 30l-8.5 8.5", 0xFFF5EFE6, 3.4f),
        f(dots(2.4f, 8f, 37f, 11.5f, 40.5f), 0xFFF5EFE6),
        f("M29 6c7.5 0 13 5.5 13 12.5S36 31 28.5 31c-3 0-5.5 1-7.5 3l-3.5-3.5c2-2 3-4.5 3-7.5C20.5 13 22 6 29 6z", 0xFFD98B3A),
        f("M29 9.5c4.5 0 8.5 3 9.5 7.5-3-3.5-7-4.5-11-4-2 .3-3.5-3.5 1.5-3.5z", 0xFFEDB06A),
    ),
    "steak" to listOf(
        f(dot(24f, 25f, 17f), 0xFF8E3B2E),
        f(dot(24f, 25f, 13.5f), 0xFFE06E6B),
        f(dot(24f, 25f, 8f), 0xFFF29C93),
        s("M16 19c3-2 6-2 8 0M26 31c2.5 1.5 5 1 7-1", 0xFFF7C2BB, 1.2f),
    ),
    "egg" to listOf(
        f("M24 4c-7 0-11.5 10-11.5 17a11.5 11.5 0 0 0 23 0C35.5 14 31 4 24 4z", 0xFFFBF5EA),
        f("M30 9c3 3 5 8 5 12 0 6-5 11-11 11 8-4 9-13 6-23z", 0xFFEDE2CF),
        f("M12 28h24c0 7-5 12-12 12s-12-5-12-12z", 0xFF6C9BD2),
        f("M17 40h14v3a1 1 0 0 1-1 1H18a1 1 0 0 1-1-1z", 0xFF4F7CAC),
        f("M11 27h26v3H11z", 0xFF4F7CAC),
    ),
)
