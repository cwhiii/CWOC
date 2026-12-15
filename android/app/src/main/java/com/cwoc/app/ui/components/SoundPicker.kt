package com.cwoc.app.ui.components

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.IntentCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.cwoc.app.data.remote.dto.SoundDto
import com.cwoc.app.sound.previewKey
import com.cwoc.app.ui.theme.CwocDialogDefaults
import com.cwoc.app.ui.theme.CwocInputDefaults

private const val UPLOAD_OPTION = "__upload__"
private const val RINGTONE_OPTION = "__ringtone__"

/**
 * The one sound picker used everywhere a sound is chosen: chit alarm/timer/notification
 * alerts, independent alarm and timer cards, the quick alert sheet, the email account
 * editor, and the category defaults in Settings → Sounds.
 *
 * Options, in order: "Default (<resolved default name>)" (stored as null/empty),
 * every library sound (ringtones marked 📱), "Upload new…", "Add phone ringtone…".
 * A ▶ button previews the current choice with the category's (or the given) volume and ramp.
 *
 * @param category sound category used for the default name and for previews
 *   (see [com.cwoc.app.sound.SoundCategory])
 * @param soundId the chosen sound id; null/blank means "Default"
 * @param onSoundChange called with the new id, or null for "Default"
 * @param showDefaultOption false for the category defaults themselves (they must be a concrete sound)
 * @param previewVolume volume (0–100) for the preview; null = the category's saved volume
 * @param previewRampSeconds ramp-up for the preview; null = the category's saved ramp
 * @param label field label; null for none (per-alert pickers opened from [SoundToggleButton])
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SoundPicker(
    category: String,
    soundId: String?,
    onSoundChange: (String?) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = "Sound",
    showDefaultOption: Boolean = true,
    previewVolume: Int? = null,
    previewRampSeconds: Int? = null,
    viewModel: SoundLibraryViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val sounds by viewModel.sounds.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val playingKey by viewModel.playingKey.collectAsState()

    var expanded by remember { mutableStateOf(false) }
    // Name dialog state for an upload: the picked file's uri and the editable name
    var pendingUploadUri by remember { mutableStateOf<Uri?>(null) }
    var pendingUploadName by remember { mutableStateOf("") }
    var uploading by remember { mutableStateOf(false) }

    val selected: SoundDto? = soundId?.takeIf { it.isNotBlank() && it != "default" }
        ?.let { id -> sounds.firstOrNull { it.id == id } }
    // An id that isn't in the library (deleted) resolves to the default, so show it as the default
    val usesDefault = selected == null
    val displayText = when {
        selected != null -> soundLabel(selected)
        showDefaultOption -> "Default (${viewModel.defaultName(category)})"
        else -> viewModel.defaultName(category)
    }
    // settings is read so the "Default (<name>)" text recomposes when the defaults change
    @Suppress("UNUSED_VARIABLE") val defaultsVersion = settings

    val uploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        viewModel.suggestName(uri) { suggested ->
            pendingUploadName = suggested
            pendingUploadUri = uri
        }
    }

    val ringtonePicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val data = result.data ?: return@rememberLauncherForActivityResult
        val picked = IntentCompat.getParcelableExtra(data, RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        if (picked == null) {
            Toast.makeText(context, "No ringtone selected", Toast.LENGTH_SHORT).show()
            return@rememberLauncherForActivityResult
        }
        val name = ringtoneTitle(context, picked)
        viewModel.addRingtone(name, picked.toString()) { result2 ->
            result2.onSuccess { created -> onSoundChange(created.id) }
            result2.onFailure { e ->
                android.util.Log.e("CWOC_SOUND_PICKER", "addRingtone failed for $picked: ${e.message}", e)
                Toast.makeText(context, "Could not add ringtone: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { expanded = it },
            modifier = Modifier.weight(1f)
        ) {
            OutlinedTextField(
                value = displayText,
                onValueChange = {},
                readOnly = true,
                label = label?.let { text -> { Text(text) } },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .menuAnchor()
                    .fillMaxWidth(),
                colors = CwocInputDefaults.outlinedColors()
            )
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier.background(CwocDialogDefaults.containerColor)
            ) {
                if (showDefaultOption) {
                    DropdownMenuItem(
                        text = { Text("Default (${viewModel.defaultName(category)})", fontSize = 15.sp) },
                        onClick = { expanded = false; onSoundChange(null) }
                    )
                }
                sounds.forEach { sound ->
                    DropdownMenuItem(
                        text = { Text(soundLabel(sound), fontSize = 15.sp) },
                        onClick = { expanded = false; onSoundChange(sound.id) }
                    )
                }
                DropdownMenuItem(
                    text = { Text("Upload new…", fontSize = 15.sp) },
                    onClick = {
                        expanded = false
                        uploadPicker.launch(arrayOf("audio/*"))
                    }
                )
                DropdownMenuItem(
                    text = { Text("Add phone ringtone…", fontSize = 15.sp) },
                    onClick = {
                        expanded = false
                        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALL)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Choose a phone ringtone")
                        }
                        try {
                            ringtonePicker.launch(intent)
                        } catch (e: Exception) {
                            android.util.Log.e("CWOC_SOUND_PICKER", "Could not open the ringtone picker: ${e.message}", e)
                            Toast.makeText(context, "Could not open the ringtone picker", Toast.LENGTH_LONG).show()
                        }
                    }
                )
            }
        }
        // ▶ / ■ preview of the current choice (the default when nothing is chosen)
        val previewId = if (usesDefault) null else selected?.id
        val isPreviewing = playingKey == previewKey(previewId, category)
        IconButton(
            onClick = { viewModel.preview(category, previewId, previewVolume, previewRampSeconds) },
            modifier = Modifier.size(48.dp)
        ) {
            Text(
                text = if (isPreviewing) "■" else "▶",
                fontSize = 20.sp,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }

    // Name the sound, then upload it into the library and select it
    pendingUploadUri?.let { uri ->
        AlertDialog(
            onDismissRequest = { if (!uploading) pendingUploadUri = null },
            modifier = CwocDialogDefaults.borderModifier,
            containerColor = CwocDialogDefaults.containerColor,
            title = { Text("Upload sound", style = CwocDialogDefaults.titleStyle) },
            text = {
                OutlinedTextField(
                    value = pendingUploadName,
                    onValueChange = { pendingUploadName = it.take(100) },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = CwocInputDefaults.outlinedColors()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !uploading && pendingUploadName.isNotBlank(),
                    onClick = {
                        uploading = true
                        viewModel.upload(uri, pendingUploadName) { result ->
                            uploading = false
                            result.onSuccess { created ->
                                pendingUploadUri = null
                                onSoundChange(created.id)
                            }
                            result.onFailure { e ->
                                android.util.Log.e("CWOC_SOUND_PICKER", "Upload failed for $uri: ${e.message}", e)
                                Toast.makeText(context, e.message ?: "Upload failed", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    colors = CwocDialogDefaults.confirmButtonColors()
                ) { Text(if (uploading) "Uploading…" else "Upload") }
            },
            dismissButton = {
                TextButton(enabled = !uploading, onClick = { pendingUploadUri = null }) { Text("Cancel") }
            }
        )
    }
}

/**
 * The per-alert 🔊 button (alarm, timer, and notification alerts; chit and independent).
 * Greyed out while the alert uses its default sound, colored once it has its own;
 * the caller shows its [SoundPicker] (label = null) only while [open] is true.
 * A sound id that's no longer in the library counts as the default.
 */
@Composable
fun SoundToggleButton(
    soundId: String?,
    open: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SoundLibraryViewModel = hiltViewModel()
) {
    val sounds by viewModel.sounds.collectAsState()
    val custom = soundId?.takeIf { it.isNotBlank() && it != "default" }
        ?.let { id -> sounds.any { it.id == id } } == true
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(6.dp)
    androidx.compose.foundation.layout.Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(width = 40.dp, height = AlertCardControls.ControlHeight)
            .clip(shape)
            .background(if (custom) SoundCustomColor else SoundDefaultColor)
            .border(if (open) 2.dp else 1.dp, if (custom || open) SoundBorderColor else SoundDefaultBorder, shape)
            .clickable(onClick = onToggle)
            .semantics { contentDescription = if (custom) "Sound: custom (tap to change)" else "Sound: default (tap to change)" }
    ) {
        Text(
            text = "🔊",
            fontSize = 17.sp,
            // Emoji are colored glyphs; a saturation-0 color filter greys it out
            modifier = if (custom) Modifier else Modifier
                .graphicsLayer {
                    alpha = 0.75f
                    compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        color = androidx.compose.ui.graphics.Color.Gray,
                        blendMode = androidx.compose.ui.graphics.BlendMode.Saturation
                    )
                }
        )
    }
}

private val SoundCustomColor = androidx.compose.ui.graphics.Color(0xFFF3C66B)
private val SoundDefaultColor = androidx.compose.ui.graphics.Color(0xFFE4E1DC)
private val SoundBorderColor = androidx.compose.ui.graphics.Color(0xFF8B5A2B)
private val SoundDefaultBorder = androidx.compose.ui.graphics.Color(0xFFB8B2A8)

/** Dropdown/list label for a library sound; phone ringtones are marked 📱. */
fun soundLabel(sound: SoundDto): String =
    if (sound.kind == "ringtone") "📱 ${sound.name}" else sound.name

/** Title of a ringtone uri from the system picker ("Phone default tone" for the default entries). */
internal fun ringtoneTitle(context: android.content.Context, uri: Uri): String {
    if (uri.toString().startsWith("content://settings/system")) return "Phone default tone"
    return try {
        RingtoneManager.getRingtone(context, uri)?.getTitle(context)?.takeIf { it.isNotBlank() } ?: "Phone ringtone"
    } catch (e: Exception) {
        android.util.Log.e("CWOC_SOUND_PICKER", "Could not read the title of ringtone $uri: ${e.message}", e)
        "Phone ringtone"
    }
}
