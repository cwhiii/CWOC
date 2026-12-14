package com.cwoc.app.data.remote.dto

import com.google.gson.annotations.SerializedName

/**
 * One sound in the CWOC sound library (GET /api/sounds → "sounds").
 *
 * kind: "builtin" (shipped file, id "builtin:*"), "upload" (file on the server),
 * "ringtone" (a phone ringtone, [uri] is a content:// uri — plays on the app only).
 */
data class SoundDto(
    val id: String,
    val name: String = "",
    val kind: String = "upload",
    val mime: String? = null,
    @SerializedName("size_bytes") val sizeBytes: Long? = null,
    val uri: String? = null,
    /** Relative url of the audio file; present for builtin and upload kinds. */
    val url: String? = null,
    @SerializedName("created_datetime") val createdDatetime: String? = null,
    @SerializedName("modified_datetime") val modifiedDatetime: String? = null
)

/** Per-category sound settings. [rampSeconds] is only used for alarm and timer. */
data class SoundCategorySettingsDto(
    val sound: String? = null,
    val volume: Int? = null,
    @SerializedName("ramp_seconds") val rampSeconds: Int? = null
)

/** settings.sound_settings — one entry per category. */
data class SoundSettingsDto(
    val alarm: SoundCategorySettingsDto? = null,
    val timer: SoundCategorySettingsDto? = null,
    val notification: SoundCategorySettingsDto? = null,
    val email: SoundCategorySettingsDto? = null
)

/** Response of GET /api/sounds. */
data class SoundsResponseDto(
    val sounds: List<SoundDto> = emptyList(),
    val settings: SoundSettingsDto? = null,
    @SerializedName("max_bytes") val maxBytes: Long? = null,
    @SerializedName("allowed_extensions") val allowedExtensions: List<String>? = null
)

/** Body of POST /api/sounds/ringtone. */
data class RingtoneRequestDto(
    val name: String,
    val uri: String
)

/** Body of PUT /api/sounds/{id}. */
data class RenameSoundRequestDto(
    val name: String
)
