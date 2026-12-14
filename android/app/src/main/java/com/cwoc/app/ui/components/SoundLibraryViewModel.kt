package com.cwoc.app.ui.components

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cwoc.app.data.remote.dto.SoundDto
import com.cwoc.app.sound.SoundLibraryRepository
import com.cwoc.app.sound.SoundPlayer
import com.cwoc.app.sound.SoundSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Shared by [SoundPicker] and the Settings → Sounds section: exposes the sound library
 * and the actions on it (preview, upload, add ringtone, rename, delete, save defaults).
 */
@HiltViewModel
class SoundLibraryViewModel @Inject constructor(
    private val library: SoundLibraryRepository,
    private val player: SoundPlayer
) : ViewModel() {

    val sounds: StateFlow<List<SoundDto>> = library.sounds
    val settings: StateFlow<SoundSettings> = library.settings
    val playingKey: StateFlow<String?> = player.playingKey
    val maxBytes: StateFlow<Long> = library.maxBytes

    /** Name shown in "Default (<name>)" for a category. */
    fun defaultName(category: String): String = library.defaultNameFor(category)

    /** Play or (if already previewing the same sound) stop a preview. */
    fun preview(category: String, soundId: String?, volumePercent: Int? = null, rampSeconds: Int? = null) {
        player.preview(category, soundId, volumePercent, rampSeconds)
    }

    /** Stop a preview that is playing (never touches a real alarm). */
    fun stopPreview() {
        val key = player.playingKey.value
        if (key != null && key.startsWith("preview:")) player.stop(key)
    }

    /** Re-fetch the library from the server. */
    fun refresh(reason: String) {
        viewModelScope.launch { library.refresh(reason) }
    }

    fun suggestName(uri: Uri, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val name = withContext(Dispatchers.IO) { library.suggestNameFor(uri) }
            onResult(name)
        }
    }

    fun upload(uri: Uri, name: String, onResult: (Result<SoundDto>) -> Unit) {
        viewModelScope.launch { onResult(library.uploadSound(uri, name)) }
    }

    fun addRingtone(name: String, uri: String, onResult: (Result<SoundDto>) -> Unit) {
        viewModelScope.launch { onResult(library.addRingtone(name, uri)) }
    }

    fun rename(id: String, name: String, onResult: (Result<Unit>) -> Unit) {
        viewModelScope.launch { onResult(library.renameSound(id, name)) }
    }

    fun delete(id: String, onResult: (Result<Unit>) -> Unit) {
        viewModelScope.launch { onResult(library.deleteSound(id)) }
    }

    fun saveSettings(newSettings: SoundSettings, onResult: (Result<Unit>) -> Unit) {
        viewModelScope.launch { onResult(library.saveSettings(newSettings)) }
    }

    override fun onCleared() {
        stopPreview()
        super.onCleared()
    }
}
