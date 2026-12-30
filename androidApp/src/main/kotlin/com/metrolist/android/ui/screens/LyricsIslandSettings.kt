package com.metrolist.android.ui.screens

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import com.metrolist.android.playback.LyricsIsland

@Composable
fun LyricsIslandSettings(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(LyricsIsland.PREFS, Context.MODE_PRIVATE) }
    var open by remember { mutableStateOf(false) }

    ExtendedFloatingActionButton(onClick = { open = true }, modifier = modifier) { Text("Dynamic Island") }
    if (!open) return

    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Dynamic Island") },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Fatto") } },
        dismissButton = {
            TextButton(onClick = { prefs.edit().remove(LyricsIsland.X).remove(LyricsIsland.Y).apply() }) {
                Text("Ripristina posizione")
            }
        },
        text = {
            Column {
                Option("Mostra i testi nell'isola", LyricsIsland.ENABLED, false) { on ->
                    if (on && !Settings.canDrawOverlays(context)) {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri())
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
                Option("Permetti di spostarla", LyricsIsland.MOVABLE, false)
                Option("Nascondi quando Metrolist è aperto", LyricsIsland.HIDE_IN_APP, true)
            }
        },
    )
}

@Composable
private fun Option(label: String, key: String, default: Boolean, onChange: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(LyricsIsland.PREFS, Context.MODE_PRIVATE) }
    var checked by remember { mutableStateOf(prefs.getBoolean(key, default)) }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = {
            checked = it
            prefs.edit().putBoolean(key, it).apply()
            onChange(it)
        })
    }
}
