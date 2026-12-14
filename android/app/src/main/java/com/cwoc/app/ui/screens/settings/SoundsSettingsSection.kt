package com.cwoc.app.ui.screens.settings

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.IntentCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.cwoc.app.data.remote.dto.SoundDto
import com.cwoc.app.sound.SoundCategory
import com.cwoc.app.sound.SoundCategorySettings
import com.cwoc.app.sound.SoundSettings
import com.cwoc.app.sound.previewKey
import com.cwoc.app.ui.components.SoundLibraryViewModel
import com.cwoc.app.ui.components.SoundPicker
import com.cwoc.app.ui.components.soundLabel
import com.cwoc.app.ui.theme.CwocButtonDefaults
import com.cwoc.app.ui.theme.CwocDialogDefaults
import com.cwoc.app.ui.theme.CwocInputDefaults

private const val TAG = "CWOC_SOUNDS_UI"

/**
 * Settings → Sounds: the sound library (preview, rename, delete, upload, add phone
 * ringtone) and the defaults for Alarms, Timers, Reminders & notifications and Email
 * (sound, volume, and ramp-up for alarms/timers).
 *
 * Library actions apply immediately. The defaults are saved with their own button as the
 * full sound_settings object (POST /api/settings), then the library is refreshed.
 */
@Composable
fun SoundsSettingsSection(viewModel: SoundLibraryViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val sounds by viewModel.sounds.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val playingKey by viewModel.playingKey.collectAsState()

    var draft by remember(settings) { mutableStateOf(settings) }
    var saving by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<SoundDto?>(null) }
    var deleting by remember { mutableStateOf<SoundDto?>(null) }
    var pendingUploadUri by remember { mutableStateOf<Uri?>(null) }
    var pendingUploadName by remember { mutableStateOf("") }
    var uploading by remember { mutableStateOf(false) }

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
        val title = if (picked.toString().startsWith("content://settings/system")) "Phone default tone"
        else try {
            RingtoneManager.getRingtone(context, picked)?.getTitle(context)?.takeIf { it.isNotBlank() } ?: "Phone ringtone"
        } catch (e: Exception) {
            android.util.Log.e(TAG, "Could not read ringtone title for $picked: ${e.message}", e)
            "Phone ringtone"
        }
        viewModel.addRingtone(title, picked.toString()) { r ->
            r.onSuccess { Toast.makeText(context, "Added \"${it.name}\"", Toast.LENGTH_SHORT).show() }
            r.onFailure { e ->
                android.util.Log.e(TAG, "addRingtone failed for $picked: ${e.message}", e)
                Toast.makeText(context, "Could not add ringtone: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // ─── Library ────────────────────────────────────────────────────
        Text("Sound library", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        sounds.forEach { sound ->
            LibraryRow(
                sound = sound,
                isPlaying = playingKey == previewKey(sound.id, SoundCategory.NOTIFICATION),
                onPreview = { viewModel.preview(SoundCategory.NOTIFICATION, sound.id, 100, 0) },
                onRename = { renaming = sound },
                onDelete = { deleting = sound }
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { uploadPicker.launch(arrayOf("audio/*")) },
                colors = CwocButtonDefaults.outsetColors(),
                border = CwocButtonDefaults.outsetBorder,
                shape = CwocButtonDefaults.outsetShape
            ) { Text("Upload sound", fontSize = 14.sp) }
            Button(
                onClick = {
                    val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                        putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALL)
                        putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                        putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                        putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Choose a phone ringtone")
                    }
                    try {
                        ringtonePicker.launch(intent)
                    } catch (e: Exception) {
                        android.util.Log.e(TAG, "Could not open the ringtone picker: ${e.message}", e)
                        Toast.makeText(context, "Could not open the ringtone picker", Toast.LENGTH_LONG).show()
                    }
                },
                colors = CwocButtonDefaults.outsetColors(),
                border = CwocButtonDefaults.outsetBorder,
                shape = CwocButtonDefaults.outsetShape
            ) { Text("Add phone ringtone", fontSize = 14.sp) }
        }
        Text(
            "Uploads up to ${viewModel.maxBytes.collectAsState().value / 1_048_576} MB. " +
                "Phone ringtones play on the app only; web plays the default instead.",
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF3B2A14)
        )

        HorizontalDivider(color = Color(0xFF8B5A2B), thickness = 1.dp, modifier = Modifier.padding(vertical = 4.dp))

        // ─── Defaults ───────────────────────────────────────────────────
        Text("Defaults", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        SoundCategory.ALL.forEach { category ->
            val entry = draft.forCategory(category)
            CategoryDefaults(
                category = category,
                entry = entry,
                onChange = { draft = draft.with(category, it) },
                viewModel = viewModel
            )
        }
        Button(
            enabled = !saving && draft != settings,
            onClick = {
                saving = true
                viewModel.saveSettings(draft) { r ->
                    saving = false
                    r.onSuccess { Toast.makeText(context, "Sound defaults saved", Toast.LENGTH_SHORT).show() }
                    r.onFailure { e ->
                        android.util.Log.e(TAG, "Saving sound defaults failed: ${e.message}", e)
                        Toast.makeText(context, "Could not save sound defaults: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            },
            colors = CwocButtonDefaults.outsetColors(),
            border = CwocButtonDefaults.outsetBorder,
            shape = CwocButtonDefaults.outsetShape
        ) { Text(if (saving) "Saving…" else "Save sound defaults", fontSize = 14.sp) }
        Spacer(modifier = Modifier.height(4.dp))
    }

    // ─── Dialogs ────────────────────────────────────────────────────────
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
                        viewModel.upload(uri, pendingUploadName) { r ->
                            uploading = false
                            r.onSuccess {
                                pendingUploadUri = null
                                Toast.makeText(context, "Uploaded \"${it.name}\"", Toast.LENGTH_SHORT).show()
                            }
                            r.onFailure { e ->
                                android.util.Log.e(TAG, "Upload failed for $uri: ${e.message}", e)
                                Toast.makeText(context, e.message ?: "Upload failed", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    colors = CwocDialogDefaults.confirmButtonColors()
                ) { Text(if (uploading) "Uploading…" else "Upload") }
            },
            dismissButton = { TextButton(enabled = !uploading, onClick = { pendingUploadUri = null }) { Text("Cancel") } }
        )
    }

    renaming?.let { sound ->
        var newName by remember(sound.id) { mutableStateOf(sound.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            modifier = CwocDialogDefaults.borderModifier,
            containerColor = CwocDialogDefaults.containerColor,
            title = { Text("Rename sound", style = CwocDialogDefaults.titleStyle) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it.take(100) },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = CwocInputDefaults.outlinedColors()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = newName.isNotBlank(),
                    onClick = {
                        viewModel.rename(sound.id, newName) { r ->
                            r.onFailure { e ->
                                android.util.Log.e(TAG, "Rename failed for ${sound.id}: ${e.message}", e)
                                Toast.makeText(context, e.message ?: "Rename failed", Toast.LENGTH_LONG).show()
                            }
                        }
                        renaming = null
                    },
                    colors = CwocDialogDefaults.confirmButtonColors()
                ) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } }
        )
    }

    deleting?.let { sound ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            modifier = CwocDialogDefaults.borderModifier,
            containerColor = CwocDialogDefaults.containerColor,
            title = { Text("Delete sound", style = CwocDialogDefaults.titleStyle) },
            text = {
                Text(
                    "Delete \"${sound.name}\"? Anything using it will play its default sound instead.",
                    fontSize = 15.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.delete(sound.id) { r ->
                            r.onFailure { e ->
                                android.util.Log.e(TAG, "Delete failed for ${sound.id}: ${e.message}", e)
                                Toast.makeText(context, e.message ?: "Delete failed", Toast.LENGTH_LONG).show()
                            }
                        }
                        deleting = null
                    },
                    colors = CwocDialogDefaults.dangerButtonColors()
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }
        )
    }
}

/** One library row: name, kind badge, size, ▶/■, and Rename/Delete (not for built-ins). */
@Composable
private fun LibraryRow(
    sound: SoundDto,
    isPlaying: Boolean,
    onPreview: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val badge = when (sound.kind) {
        "builtin" -> "Built-in"
        "ringtone" -> "Phone ringtone"
        else -> "Uploaded"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0xFF8B5A2B), RoundedCornerShape(4.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(soundLabel(sound), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color(0xFF1A1208))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    badge,
                    fontSize = 14.sp,
                    color = Color(0xFFFFF8F0),
                    modifier = Modifier
                        .background(Color(0xFF6B4E31), RoundedCornerShape(10.dp))
                        .padding(horizontal = 8.dp, vertical = 1.dp)
                )
                sound.sizeBytes?.let { Text(formatSize(it), fontSize = 14.sp, color = Color(0xFF3B2A14)) }
            }
        }
        IconButton(onClick = onPreview, modifier = Modifier.size(44.dp)) {
            Text(if (isPlaying) "■" else "▶", fontSize = 20.sp, color = Color(0xFF1A1208))
        }
        if (sound.kind != "builtin") {
            TextButton(onClick = onRename) { Text("Rename", fontSize = 14.sp) }
            TextButton(onClick = onDelete, colors = CwocDialogDefaults.dangerButtonColors()) { Text("Delete", fontSize = 14.sp) }
        }
    }
}

/** Sound, volume slider, and (alarms/timers) ramp-up for one category's default. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoryDefaults(
    category: String,
    entry: SoundCategorySettings,
    onChange: (SoundCategorySettings) -> Unit,
    viewModel: SoundLibraryViewModel
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0xFF8B5A2B), RoundedCornerShape(4.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(SoundCategory.label(category), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A1208))
        SoundPicker(
            category = category,
            soundId = entry.sound,
            onSoundChange = { id -> onChange(entry.copy(sound = id ?: SoundCategory.builtinFor(category))) },
            label = "Sound",
            showDefaultOption = false,
            previewVolume = entry.volume,
            previewRampSeconds = if (SoundCategory.isLooping(category)) entry.rampSeconds else 0,
            viewModel = viewModel
        )
        Text("Volume: ${entry.volume}%", fontSize = 14.sp, color = Color(0xFF1A1208))
        Slider(
            value = entry.volume.toFloat(),
            onValueChange = { onChange(entry.copy(volume = it.toInt().coerceIn(0, 100))) },
            valueRange = 0f..100f
        )
        if (SoundCategory.isLooping(category)) {
            var rampExpanded by remember { mutableStateOf(false) }
            val rampLabel = SoundSettings.RAMP_CHOICES.firstOrNull { it.first == entry.rampSeconds }?.second
                ?: "${entry.rampSeconds} s"
            ExposedDropdownMenuBox(expanded = rampExpanded, onExpandedChange = { rampExpanded = it }) {
                OutlinedTextField(
                    value = rampLabel,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Ramp-up") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = rampExpanded) },
                    singleLine = true,
                    modifier = Modifier
                        .menuAnchor()
                        .fillMaxWidth(),
                    colors = CwocInputDefaults.outlinedColors()
                )
                ExposedDropdownMenu(
                    expanded = rampExpanded,
                    onDismissRequest = { rampExpanded = false },
                    modifier = Modifier.background(CwocDialogDefaults.containerColor)
                ) {
                    SoundSettings.RAMP_CHOICES.forEach { (seconds, label) ->
                        DropdownMenuItem(
                            text = { Text(label, fontSize = 15.sp) },
                            onClick = {
                                rampExpanded = false
                                onChange(entry.copy(rampSeconds = seconds))
                            }
                        )
                    }
                }
            }
        }
    }
}

private fun formatSize(bytes: Long): String =
    if (bytes >= 1_048_576) "%.1f MB".format(bytes / 1_048_576.0) else "${(bytes + 1023) / 1024} KB"
