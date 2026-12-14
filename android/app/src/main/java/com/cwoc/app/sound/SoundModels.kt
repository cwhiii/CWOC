package com.cwoc.app.sound

import android.net.Uri
import com.cwoc.app.data.remote.dto.SoundCategorySettingsDto
import com.cwoc.app.data.remote.dto.SoundDto
import com.cwoc.app.data.remote.dto.SoundSettingsDto
import java.io.File

/**
 * Sound categories from the sound-library contract (documents/specs/sound-library.md).
 * Alarm and timer sounds loop until dismissed and have ramp-up; notification and
 * email sounds play once.
 */
object SoundCategory {
    const val ALARM = "alarm"
    const val TIMER = "timer"
    const val NOTIFICATION = "notification"
    const val EMAIL = "email"

    val ALL = listOf(ALARM, TIMER, NOTIFICATION, EMAIL)

    const val BUILTIN_ALARM = "builtin:alarm"
    const val BUILTIN_TIMER = "builtin:timer"
    const val BUILTIN_NOTIFICATION = "builtin:notification"

    /** The shipped sound used when nothing else resolves. */
    fun builtinFor(category: String): String = when (category) {
        ALARM -> BUILTIN_ALARM
        TIMER -> BUILTIN_TIMER
        else -> BUILTIN_NOTIFICATION
    }

    /** Alarm and timer sounds loop until dismissed. */
    fun isLooping(category: String): Boolean = category == ALARM || category == TIMER

    /** Chit/independent alert `_type` → sound category ("alarm"/"timer"/"notification"). */
    fun fromAlertType(type: String?): String = when (type?.lowercase()) {
        "alarm" -> ALARM
        "timer" -> TIMER
        else -> NOTIFICATION
    }

    fun label(category: String): String = when (category) {
        ALARM -> "Alarms"
        TIMER -> "Timers"
        NOTIFICATION -> "Reminders & notifications"
        else -> "Email"
    }
}

/** Defaults for one category. [rampSeconds] is always 0 for non-looping categories. */
data class SoundCategorySettings(
    val sound: String,
    val volume: Int = 100,
    val rampSeconds: Int = 0
)

/** Normalized sound_settings (every category present, values clamped). */
data class SoundSettings(
    val alarm: SoundCategorySettings = SoundCategorySettings(SoundCategory.BUILTIN_ALARM),
    val timer: SoundCategorySettings = SoundCategorySettings(SoundCategory.BUILTIN_TIMER),
    val notification: SoundCategorySettings = SoundCategorySettings(SoundCategory.BUILTIN_NOTIFICATION),
    val email: SoundCategorySettings = SoundCategorySettings(SoundCategory.BUILTIN_NOTIFICATION)
) {
    fun forCategory(category: String): SoundCategorySettings = when (category) {
        SoundCategory.ALARM -> alarm
        SoundCategory.TIMER -> timer
        SoundCategory.EMAIL -> email
        else -> notification
    }

    fun with(category: String, value: SoundCategorySettings): SoundSettings = when (category) {
        SoundCategory.ALARM -> copy(alarm = value)
        SoundCategory.TIMER -> copy(timer = value)
        SoundCategory.EMAIL -> copy(email = value)
        else -> copy(notification = value)
    }

    /** The full object for POST /api/settings {"sound_settings": ...}. */
    fun toPayload(): Map<String, Any?> {
        fun entry(category: String): Map<String, Any?> {
            val c = forCategory(category)
            val m = linkedMapOf<String, Any?>("sound" to c.sound, "volume" to c.volume)
            if (SoundCategory.isLooping(category)) m["ramp_seconds"] = c.rampSeconds
            return m
        }
        return linkedMapOf(
            SoundCategory.ALARM to entry(SoundCategory.ALARM),
            SoundCategory.TIMER to entry(SoundCategory.TIMER),
            SoundCategory.NOTIFICATION to entry(SoundCategory.NOTIFICATION),
            SoundCategory.EMAIL to entry(SoundCategory.EMAIL)
        )
    }

    companion object {
        const val MAX_RAMP_SECONDS = 300

        /** Ramp-up choices shown for alarms and timers: seconds → label. */
        val RAMP_CHOICES = listOf(
            0 to "Off", 5 to "5 s", 10 to "10 s", 30 to "30 s",
            60 to "1 min", 120 to "2 min", 300 to "5 min"
        )

        /** Fill defaults and clamp values, like the server's normalize_sound_settings. */
        fun fromDto(dto: SoundSettingsDto?): SoundSettings {
            fun norm(category: String, d: SoundCategorySettingsDto?): SoundCategorySettings {
                val defaultSound = SoundCategory.builtinFor(category)
                return SoundCategorySettings(
                    sound = d?.sound?.takeIf { it.isNotBlank() } ?: defaultSound,
                    volume = (d?.volume ?: 100).coerceIn(0, 100),
                    rampSeconds = if (SoundCategory.isLooping(category))
                        (d?.rampSeconds ?: 0).coerceIn(0, MAX_RAMP_SECONDS) else 0
                )
            }
            return SoundSettings(
                alarm = norm(SoundCategory.ALARM, dto?.alarm),
                timer = norm(SoundCategory.TIMER, dto?.timer),
                notification = norm(SoundCategory.NOTIFICATION, dto?.notification),
                email = norm(SoundCategory.EMAIL, dto?.email)
            )
        }
    }
}

/** One thing the player can try to play: a cached file or a content/ringtone uri. */
data class PlaySource(
    val label: String,
    val file: File? = null,
    val uri: Uri? = null
)

/**
 * The result of resolving a sound for a category: which library sound won, the
 * category volume/ramp, and the ordered fallback chain the player walks until
 * something plays (resolved sound → category built-in → phone default tone).
 */
data class ResolvedSound(
    val soundId: String,
    val name: String,
    val volume: Int,
    val rampSeconds: Int,
    val sources: List<PlaySource>
)

/** Convenience for lists of library sounds. */
fun SoundDto.isRingtone(): Boolean = kind == "ringtone"
fun SoundDto.isBuiltin(): Boolean = kind == "builtin"
