package studio.audio

import kotlin.math.*

const val SAMPLE_RATE = 48000

object Param {
    const val SPEED = 0
    const val PITCH = 1
    const val INDEPENDENT = 2
    const val ALGORITHM = 3
    const val VOLUME = 4
    const val REVERB = 5
    const val DECAY = 6
    const val PRE_DELAY = 7
    const val DAMPING = 8
    const val REVERB_WIDTH = 9
    const val REVERB_CUT = 10
    const val BASS = 11
    const val BASS_FREQ = 12
    const val BASS_Q = 13
    const val BASS_TYPE = 14
    const val SATURATION = 15
    const val ORBIT = 16
    const val RPM = 17
    const val DEPTH = 18
    const val PHASE = 19
    const val DIRECTION = 20
    const val X = 21
    const val Y = 22
    const val Z = 23
    const val X_ON = 24
    const val Y_ON = 25
    const val Z_ON = 26
    const val ECHO = 27
    const val DELAY = 28
    const val FEEDBACK = 29
    const val ECHO_MIX = 30
    const val PING = 31
    const val WIDTH = 32
    const val PAN = 33
    const val FILTERS = 34
    const val HIGH_PASS = 35
    const val LOW_PASS = 36
    const val COMPRESSOR = 37
    const val THRESHOLD = 38
    const val RATIO = 39
    const val ATTACK = 40
    const val RELEASE = 41
    const val MAKEUP = 42
    const val LIMITER = 43
    const val CEILING = 44
    const val FADE_IN = 45
    const val FADE_OUT = 46
    const val EQ = 47
    const val EQ_END = 78
    const val REVERSE = 78
    const val SWAP_CHANNELS = 79
    const val DRIVE = 80
    const val BITCRUSH = 81
    const val SWEEP = 82
    const val SWEEP_FROM = 83
    const val SWEEP_TO = 84
    const val SWEEP_PERIOD = 85
    const val SWEEP_HOLD = 86
    const val PATH_ENABLED = 87
    const val PATH_COUNT = 88
    const val PATH_FIRST = 89
    const val PATH_MAX = 16
    const val PATH_END = PATH_FIRST + PATH_MAX
    const val ORBIT_MODE = PATH_END
    const val ORBIT_ARC = ORBIT_MODE + 1
    const val ORBIT_HOLD = ORBIT_MODE + 2
    const val COUNT = ORBIT_MODE + 3

    fun frequency(i: Int) = 48 + i * 3
    fun gain(i: Int) = 49 + i * 3
    fun q(i: Int) = 50 + i * 3
}

// The ordinal is part of the preset format and matches OrbitMotion in Orbit.hpp.
internal enum class OrbitMode(private val caption: StudioLabel) {
    CLASSIC(StudioLabel("Классика", "Classic", "Класика")), CIRCLE(StudioLabel("Круг 360°", "360° circle", "Коло 360°")), STOPS(StudioLabel("С паузами", "With pauses", "З паузами")), PENDULUM(StudioLabel("Маятник", "Pendulum", "Маятник"));

    val title: String get() = caption.text
}

internal fun validOrbit(p: DoubleArray): Boolean =
    OrbitMode.entries.any { p[Param.ORBIT_MODE] == it.ordinal.toDouble() } &&
        p[Param.ORBIT_ARC] in Controls.orbitArc.min..Controls.orbitArc.max &&
        p[Param.ORBIT_HOLD] in Controls.orbitHold.min..Controls.orbitHold.max

// Keep the sound of existing edits. Inactive 8D can use the new default
// when first switched on, including after an upgrade.
internal fun restoredParams(count: Int, read: (Int) -> Double): DoubleArray {
    require(count == Param.EQ_END || count == Param.SWEEP || count == Param.PATH_ENABLED ||
        count == Param.PATH_END || count == Param.COUNT)
    return defaultParams().apply {
        for (i in 0 until count) this[i] = read(i)
        if (count <= Param.PATH_END && this[Param.ORBIT] > .5) {
            this[Param.ORBIT_MODE] = OrbitMode.CLASSIC.ordinal.toDouble()
        }
        require(all { it.isFinite() } && validPath(this) && validOrbit(this))
        require(this[Param.SPEED] in .25..2.0)
        require(this[Param.SWEEP_FROM] in .25..2.0 && this[Param.SWEEP_TO] in .25..2.0)
        require(this[Param.SWEEP_PERIOD] in .5..60.0)
    }
}

val frequencies = intArrayOf(
    31, 63, 125, 250, 500,
    1000, 2000, 4000, 8000, 16000
)

data class Control(
    val id: Int,
    private val caption: StudioLabel,
    val min: Double,
    val max: Double,
    val step: Double,
    private val measure: StudioLabel = StudioLabel("")
) {
    val title: String get() = caption.text
    val unit: String get() = measure.text

    constructor(id: Int, title: String, min: Double, max: Double, step: Double, unit: String = "") :
        this(id, StudioLabel(title), min, max, step, StudioLabel(unit))
}

fun defaultParams(): DoubleArray = DoubleArray(Param.COUNT).apply {
    this[Param.SPEED] = 1.0
    this[Param.SWEEP_FROM] = .8
    this[Param.SWEEP_TO] = 1.2
    this[Param.SWEEP_PERIOD] = 8.0
    fill(1.0, Param.PATH_FIRST, Param.PATH_END)
    this[Param.VOLUME] = 100.0
    this[Param.DECAY] = 3.2
    this[Param.PRE_DELAY] = 25.0
    this[Param.DAMPING] = 50.0
    this[Param.REVERB_WIDTH] = 100.0
    this[Param.REVERB_CUT] = 160.0
    this[Param.BASS_FREQ] = 90.0
    this[Param.BASS_Q] = 0.707
    this[Param.RPM] = 5.0
    this[Param.ORBIT_MODE] = OrbitMode.CIRCLE.ordinal.toDouble()
    this[Param.ORBIT_ARC] = 270.0
    this[Param.ORBIT_HOLD] = .5
    this[Param.DEPTH] = 85.0
    this[Param.DIRECTION] = 1.0
    this[Param.X] = 90.0
    this[Param.Y] = 40.0
    this[Param.Z] = 70.0
    this[Param.X_ON] = 1.0
    this[Param.Y_ON] = 1.0
    this[Param.Z_ON] = 1.0
    this[Param.DELAY] = 350.0
    this[Param.FEEDBACK] = 35.0
    this[Param.ECHO_MIX] = 25.0
    this[Param.PING] = 1.0
    this[Param.WIDTH] = 100.0
    this[Param.HIGH_PASS] = 20.0
    this[Param.LOW_PASS] = 20000.0
    this[Param.THRESHOLD] = -18.0
    this[Param.RATIO] = 4.0
    this[Param.ATTACK] = 10.0
    this[Param.RELEASE] = 150.0
    this[Param.CEILING] = -0.3

    for (i in 0 until 10) {
        this[Param.frequency(i)] = frequencies[i].toDouble()
        this[Param.gain(i)] = 0.0
        this[Param.q(i)] = 1.4
    }
}

fun speedToPitch(speed: Double) = 12.0 * log2(speed)

fun pitchToSpeed(pitch: Double) = 2.0.pow(pitch / 12.0)

fun effectTail(p: DoubleArray): Long {
    var seconds = 0.0

    if (p[Param.REVERB] > 0.0) {
        seconds += p[Param.DECAY] * 1.25
        seconds += p[Param.PRE_DELAY] / 1000.0
        seconds += 0.1
    }

    if (p[Param.ECHO] > 0.5 && p[Param.ECHO_MIX] > 0.0) {
        val feedback = p[Param.FEEDBACK] / 100.0
        val repeats = if (feedback > 0.0) {
            ceil(ln(0.0001) / ln(feedback))
        } else {
            1.0
        }
        seconds += p[Param.DELAY] / 1000.0 * repeats
    }

    return ceil(min(seconds, 40.0) * SAMPLE_RATE).toLong()
}

object Controls {
    val speed = Control(Param.SPEED, StudioLabel("Скорость", "Speed", "Швидкість"), 0.25, 2.0, 0.001, StudioLabel("×"))
    val sweepFrom = Control(Param.SWEEP_FROM, StudioLabel("Начальная скорость", "Starting speed", "Початкова швидкість"), .25, 2.0, .001, StudioLabel("×"))
    val sweepTo = Control(Param.SWEEP_TO, StudioLabel("Вторая точка", "Second point", "Друга точка"), .25, 2.0, .001, StudioLabel("×"))
    val sweepPeriod = Control(Param.SWEEP_PERIOD, StudioLabel("Полный цикл", "Cycle length", "Повний цикл"), .5, 60.0, .01, StudioLabel("с", "s", "с"))
    val pitch = Control(Param.PITCH, StudioLabel("Тон", "Pitch", "Висота тону"), -24.0, 12.0, 0.001, StudioLabel("st"))

    val main = listOf(
        Control(Param.REVERB, StudioLabel("Реверберация", "Reverb", "Реверберація"), 0.0, 100.0, 0.01, StudioLabel("%")),
        Control(Param.BASS, StudioLabel("Усиление баса", "Bass boost", "Підсилення басів"), -24.0, 24.0, 0.01, StudioLabel("дБ", "dB", "дБ")),
        Control(Param.VOLUME, StudioLabel("Громкость", "Volume", "Гучність"), 0.0, 300.0, 0.01, StudioLabel("%"))
    )

    val reverb = listOf(
        Control(Param.DECAY, StudioLabel("Затухание", "Decay", "Спад"), 0.1, 20.0, 0.01, StudioLabel("с", "s", "с")),
        Control(Param.PRE_DELAY, StudioLabel("Предзадержка", "Pre-delay", "Попередня затримка"), 0.0, 500.0, 0.1, StudioLabel("мс", "ms", "мс")),
        Control(Param.DAMPING, StudioLabel("Поглощение", "Damping", "Поглинання"), 0.0, 100.0, 0.01, StudioLabel("%")),
        Control(Param.REVERB_WIDTH, StudioLabel("Ширина", "Width", "Ширина"), 0.0, 200.0, 0.1, StudioLabel("%")),
        Control(Param.REVERB_CUT, StudioLabel("Срез низких", "Low cut", "Зріз низьких"), 20.0, 2000.0, 1.0, StudioLabel("Гц", "Hz", "Гц"))
    )

    val bass = listOf(
        Control(Param.BASS_FREQ, StudioLabel("Частота", "Frequency", "Частота"), 20.0, 400.0, 0.1, StudioLabel("Гц", "Hz", "Гц")),
        Control(Param.BASS_Q, StudioLabel("Резонанс", "Resonance", "Резонанс"), 0.1, 6.0, 0.001, StudioLabel("Q")),
        Control(Param.SATURATION, StudioLabel("Насыщение", "Saturation", "Насичення"), 0.0, 100.0, 0.1, StudioLabel("%"))
    )

    val orbitArc = Control(Param.ORBIT_ARC, StudioLabel("Дуга до разворота", "Swing arc", "Дуга коливань"), 15.0, 360.0, 1.0, StudioLabel("°"))
    val orbitHold = Control(Param.ORBIT_HOLD, StudioLabel("Пауза в точке", "Pause at each stop", "Пауза на зупинках"), 0.0, 5.0, .01, StudioLabel("с", "s", "с"))
    val orbit = listOf(
        Control(Param.RPM, StudioLabel("Скорость", "Speed", "Швидкість"), 0.0, 60.0, 0.01, StudioLabel("об/мин", "rpm", "об/хв")),
        Control(Param.DEPTH, StudioLabel("Глубина", "Depth", "Глибина"), 0.0, 100.0, 0.01, StudioLabel("%")),
        Control(Param.PHASE, StudioLabel("Начальный угол", "Starting angle", "Початковий кут"), -180.0, 180.0, 0.1, StudioLabel("°")),
        Control(Param.X, StudioLabel("Ось X", "X axis", "Вісь X"), -100.0, 100.0, 0.01, StudioLabel("%")),
        Control(Param.Y, StudioLabel("Ось Y", "Y axis", "Вісь Y"), -100.0, 100.0, 0.01, StudioLabel("%")),
        Control(Param.Z, StudioLabel("Ось Z", "Z axis", "Вісь Z"), -100.0, 100.0, 0.01, StudioLabel("%"))
    )

    val echo = listOf(
        Control(Param.DELAY, StudioLabel("Задержка", "Delay", "Затримка"), 1.0, 2000.0, 0.1, StudioLabel("мс", "ms", "мс")),
        Control(Param.FEEDBACK, StudioLabel("Обратная связь", "Feedback", "Зворотний зв’язок"), 0.0, 90.0, 0.1, StudioLabel("%")),
        Control(Param.ECHO_MIX, StudioLabel("Смешивание", "Mix", "Мікс"), 0.0, 100.0, 0.01, StudioLabel("%"))
    )

    val stereo = listOf(
        Control(Param.WIDTH, StudioLabel("Ширина стерео", "Stereo width", "Ширина стерео"), 0.0, 300.0, 0.01, StudioLabel("%")),
        Control(Param.PAN, StudioLabel("Баланс", "Balance", "Баланс"), -100.0, 100.0, 0.01, StudioLabel("%"))
    )

    val color = listOf(
        Control(Param.DRIVE, StudioLabel("Saturation"), 0.0, 100.0, 1.0, StudioLabel("%")),
        Control(Param.BITCRUSH, StudioLabel("Bitcrusher"), 0.0, 100.0, 1.0, StudioLabel("%"))
    )

    val filters = listOf(
        Control(Param.HIGH_PASS, StudioLabel("Срез низких", "Low cut", "Зріз низьких"), 20.0, 8000.0, 1.0, StudioLabel("Гц", "Hz", "Гц")),
        Control(Param.LOW_PASS, StudioLabel("Срез высоких", "High cut", "Зріз високих"), 100.0, 22000.0, 1.0, StudioLabel("Гц", "Hz", "Гц"))
    )

    val compressor = listOf(
        Control(Param.THRESHOLD, StudioLabel("Порог", "Threshold", "Поріг"), -60.0, 0.0, 0.1, StudioLabel("дБ", "dB", "дБ")),
        Control(Param.RATIO, StudioLabel("Соотношение", "Ratio", "Співвідношення"), 1.0, 30.0, 0.1, StudioLabel(":1")),
        Control(Param.ATTACK, StudioLabel("Атака", "Attack", "Атака"), 0.1, 200.0, 0.1, StudioLabel("мс", "ms", "мс")),
        Control(Param.RELEASE, StudioLabel("Восстановление", "Release", "Відновлення"), 5.0, 2000.0, 1.0, StudioLabel("мс", "ms", "мс")),
        Control(Param.MAKEUP, StudioLabel("Компенсация", "Makeup gain", "Компенсація"), -24.0, 24.0, 0.1, StudioLabel("дБ", "dB", "дБ"))
    )

    val limiter = Control(Param.CEILING, StudioLabel("Потолок", "Ceiling", "Стеля"), -12.0, 0.0, 0.01, StudioLabel("дБ", "dB", "дБ"))

    val fades = listOf(
        Control(Param.FADE_IN, StudioLabel("Плавное начало", "Fade in", "Плавний початок"), 0.0, 60.0, 0.001, StudioLabel("с", "s", "с")),
        Control(Param.FADE_OUT, StudioLabel("Плавный конец", "Fade out", "Плавне завершення"), 0.0, 60.0, 0.001, StudioLabel("с", "s", "с"))
    )
}

val presets = linkedMapOf(
    "Slowed + Reverb" to defaultParams().apply {
        this[Param.SPEED] = 0.825
        this[Param.REVERB] = 23.0
        this[Param.DECAY] = 4.0
        this[Param.VOLUME] = 92.0
    },
    "Super Slowed" to defaultParams().apply {
        this[Param.SPEED] = 0.65
        this[Param.REVERB] = 36.0
        this[Param.DECAY] = 5.5
        this[Param.VOLUME] = 88.0
    },
    "Sped Up" to defaultParams().apply {
        this[Param.SPEED] = 1.35
        this[Param.REVERB] = 5.0
    },
    "Deep Bass" to defaultParams().apply {
        this[Param.BASS] = 7.0
        this[Param.BASS_FREQ] = 65.0
        this[Param.BASS_Q] = 0.8
        this[Param.SATURATION] = 8.0
        this[Param.VOLUME] = 80.0
    },
    "8D Space" to defaultParams().apply {
        this[Param.ORBIT] = 1.0
        this[Param.RPM] = 4.5
        this[Param.DEPTH] = 90.0
        this[Param.X] = 95.0
        this[Param.Y] = 50.0
        this[Param.Z] = 75.0
        this[Param.REVERB] = 20.0
        this[Param.VOLUME] = 85.0
    },
    "Old Radio" to defaultParams().apply {
        this[Param.FILTERS] = 1.0
        this[Param.HIGH_PASS] = 350.0
        this[Param.LOW_PASS] = 3500.0
        this[Param.WIDTH] = 0.0
        this[Param.COMPRESSOR] = 1.0
        this[Param.MAKEUP] = 3.0
    }
)

val roomPresets = linkedMapOf(
    "Hall" to doubleArrayOf(3.2, 25.0, 50.0, 100.0, 160.0),
    "Small Room" to doubleArrayOf(0.5, 5.0, 70.0, 55.0, 100.0),
    "Studio" to doubleArrayOf(0.85, 12.0, 65.0, 80.0, 150.0),
    "Cathedral" to doubleArrayOf(8.5, 55.0, 45.0, 135.0, 220.0),
    "Plate" to doubleArrayOf(2.4, 8.0, 20.0, 120.0, 250.0),
    "Cave" to doubleArrayOf(12.0, 120.0, 75.0, 160.0, 100.0),
    "Dream" to doubleArrayOf(6.5, 45.0, 35.0, 180.0, 350.0)
)

val bassPresets = linkedMapOf(
    "Normal" to doubleArrayOf(0.0, 90.0, 0.707, 0.0, 0.0),
    "Sub Bass" to doubleArrayOf(1.0, 42.0, 1.1, 6.0, 0.0),
    "Deep Bass" to doubleArrayOf(0.0, 75.0, 0.8, 7.0, 4.0),
    "Punch" to doubleArrayOf(1.0, 95.0, 1.4, 5.0, 10.0),
    "Warm" to doubleArrayOf(1.0, 145.0, 0.8, 3.0, 15.0),
    "Bass Reduction" to doubleArrayOf(0.0, 150.0, 0.707, -12.0, 0.0)
)

val eqPresets = linkedMapOf(
    "Flat" to intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
    "Bass" to intArrayOf(6, 5, 4, 1, 0, 0, 0, 0, 0, 0),
    "Vocal" to intArrayOf(-6, -4, -2, -1, 0, 2, 3, 2, 1, 0),
    "Bright" to intArrayOf(0, 0, 0, -1, 0, 1, 2, 3, 4, 3),
    "Soft" to intArrayOf(1, 1, 1, 0, 0, 0, -1, -2, -4, -6),
    "Rock" to intArrayOf(4, 3, 2, 0, -2, -1, 1, 3, 4, 3)
)
