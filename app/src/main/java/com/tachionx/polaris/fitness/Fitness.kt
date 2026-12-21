package com.tachionx.polaris.fitness

import com.tachionx.polaris.data.Prefs
import com.tachionx.polaris.track.Activity
import com.tachionx.polaris.track.TrackStats

/**
 * Stime fitness dai dati del profilo (facoltativi; senza dati si usano valori medi):
 * metabolismo basale (Mifflin-St Jeor), lunghezza del passo dall'altezza, calorie attive da passi e sessioni (MET).
 */
object Fitness {
    fun weight(p: Prefs) = (if (p.weightKg in 25..300) p.weightKg else 70).toDouble()
    fun height(p: Prefs) = (if (p.heightCm in 100..250) p.heightCm else 170).toDouble()
    val profileSet: (Prefs) -> Boolean = { it.weightKg in 25..300 && it.heightCm in 100..250 }

    /** Metabolismo basale (kcal/giorno); null se mancano età/peso/altezza. */
    fun bmr(p: Prefs): Double? {
        if (!profileSet(p) || p.age !in 10..110) return null
        val base = 10 * weight(p) + 6.25 * height(p) - 5 * p.age
        return base + when (p.sex) { "M" -> 5.0; "F" -> -161.0; else -> -78.0 }
    }

    /** Passo (m) camminando e correndo. */
    fun strideWalk(p: Prefs) = height(p) / 100 * (if (p.sex == "F") 0.413 else 0.415)
    fun strideRun(p: Prefs) = height(p) / 100 * 0.65

    fun kmFromSteps(p: Prefs, walkSteps: Long, runSteps: Long) = (walkSteps * strideWalk(p) + runSteps * strideRun(p)) / 1000

    /** Calorie attive (nette) da passi: ~0,5 kcal/kg/km camminando, ~1 kcal/kg/km correndo. */
    fun kcalFromSteps(p: Prefs, walkSteps: Long, runSteps: Long): Double =
        weight(p) * (walkSteps * strideWalk(p) / 1000 * 0.5 + runSteps * strideRun(p) / 1000 * 1.0)

    /** Equivalente metabolico di una sessione registrata, secondo sport e velocità media in movimento. */
    fun met(a: Activity, kmh: Double): Double = when (a) {
        Activity.WALK -> when { kmh < 3.5 -> 2.8; kmh < 4.5 -> 3.0; kmh < 5.3 -> 3.5; kmh < 6.0 -> 4.3; else -> 5.0 }
        Activity.NORDIC -> 4.8 + (kmh - 5).coerceIn(0.0, 2.0) * 0.5
        Activity.HIKE -> 6.0
        Activity.JOG, Activity.RUN -> (kmh * 1.02).coerceIn(6.0, 19.0)
        Activity.SKI_XC -> 9.0; Activity.SKI -> 5.3
        Activity.BIKE -> when { kmh < 16 -> 4.0; kmh < 19 -> 6.8; kmh < 22 -> 8.0; kmh < 25 -> 10.0; else -> 12.0 }
        Activity.MTB -> 8.5
        Activity.MOTOCROSS -> 5.5; Activity.MOTO -> 2.5; Activity.CAR -> 1.3; Activity.BOAT -> 2.5
        Activity.PADDLE -> 5.0; Activity.HORSE -> 5.5; Activity.CLIMB -> 8.0
        Activity.AUTO -> when { kmh < 7 -> 3.5; kmh < 16 -> kmh; kmh < 35 -> 7.0; else -> 1.5 }
    }

    /** Calorie (lorde) di una sessione: MET × peso × ore in movimento + lavoro in salita a piedi. */
    fun kcalSession(p: Prefs, a: Activity, st: TrackStats): Double {
        if (!st.hasTime || st.movingS <= 0) return 0.0
        var k = met(a, st.avgMovingKmh) * weight(p) * st.movingS / 3600
        if (a in listOf(Activity.WALK, Activity.NORDIC, Activity.HIKE, Activity.RUN, Activity.JOG, Activity.SKI_XC)) k += weight(p) * st.ascent * 0.0117
        return k
    }

    /** Passi stimati di una sessione a piedi (se il contapassi non era attivo). */
    fun stepsEstimate(p: Prefs, a: Activity, distanceM: Double, kmh: Double): Long? = when {
        a in listOf(Activity.WALK, Activity.NORDIC, Activity.HIKE) -> (distanceM / strideWalk(p)).toLong()
        a in listOf(Activity.JOG, Activity.RUN) || (a == Activity.AUTO && kmh in 7.0..16.0) -> (distanceM / strideRun(p)).toLong()
        a == Activity.AUTO && kmh < 7 -> (distanceM / strideWalk(p)).toLong()
        else -> null
    }
}
