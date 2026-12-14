package com.cwoc.app.sound

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Lets plain objects/receivers reach the Hilt-provided sound classes. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface SoundEntryPoint {
    fun soundPlayer(): SoundPlayer
    fun soundLibrary(): SoundLibraryRepository
    fun soundLogger(): SoundLogger
    fun emailSoundCoordinator(): EmailSoundCoordinator
}
