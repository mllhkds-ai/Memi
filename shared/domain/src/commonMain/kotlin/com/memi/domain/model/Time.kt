package com.memi.domain.model

import kotlin.time.Clock
import kotlin.random.Random

fun interface TimeProvider {
    fun nowMillis(): Long
}

object SystemTimeProvider : TimeProvider {
    override fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()
}

object Ids {
    private const val ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyz"

    fun newId(prefix: String): String {
        val time = Clock.System.now().toEpochMilliseconds().toString(36)
        val random = buildString(8) {
            repeat(8) { append(ALPHABET[Random.nextInt(ALPHABET.length)]) }
        }
        return "$prefix-$time-$random"
    }
}
