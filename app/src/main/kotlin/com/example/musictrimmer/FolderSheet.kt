package com.example.musictrimmer

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Explains the choice before Android's folder screen appears. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderSheet(onPick: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val custom = Store.folder(context) != null
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 24.dp)) {
            Text("Save clips to", Modifier.padding(16.dp, 0.dp, 16.dp, 8.dp), style = MaterialTheme.typography.titleLarge)
            if (Build.VERSION.SDK_INT >= 29) {
                Choice(!custom, Store.DEFAULT_FOLDER, "Recommended. Nothing to set up.") {
                    Store.useDefaultFolder(context)
                    onDismiss()
                }
            }
            Choice(
                custom,
                if (custom) Store.folderName else "Choose a folder",
                (if (custom) "Tap to change. " else "") +
                    "On the next screen, open or create a folder, tap “Use this folder”, then “Allow”.",
                onPick,
            )
            Text(
                "Clips you already saved stay where they are.",
                Modifier.padding(16.dp, 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun Choice(selected: Boolean, title: String, detail: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(detail) },
        leadingContent = { RadioButton(selected, null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}
