// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Home card for the files Ryu Arch sent through the shared vault. LinuxInbox reads them; nothing shows while the vault is locked.
package org.froggerpro.ryuheart

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill
import java.io.IOException

@Composable
internal fun CrossSlotInboxCard(model: AppModel) {
    var files by remember { mutableStateOf<List<LinuxInbox.Item>>(emptyList()) }
    var nonce by remember { mutableIntStateOf(0) }
    val isRoot = model.rootOk.value == true
    val context = LocalContext.current

    LaunchedEffect(isRoot, nonce) {
        if (!isRoot) {
            files = emptyList()
            return@LaunchedEffect
        }
        files = try {
            LinuxInbox.list()
        } catch (e: IOException) {
            emptyList()     // locked, or no vault yet
        }
    }

    if (!isRoot || files.isEmpty()) return

    val shape = remember { RoundedCornerShape(14.dp) }
    val dotAccent = KaeruTokens.EmeraldGlow
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KaeruTokens.CardSheenBrush)
            .border(1.dp, KaeruTokens.specularBorderBrush(KaeruTokens.Emerald.copy(alpha = 0.45f)), shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotAccent),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "Waiting from Linux",
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            StatusPill("${files.size}", KaeruTokens.Emerald)
        }
        files.take(3).forEach { file ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    file.name,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    Formatter.formatShortFileSize(context, file.size),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistChip(onClick = { model.open(Tab.LINUX) }, label = { Text("Open Inbox", fontSize = 12.sp) })
            AssistChip(onClick = { nonce++ }, label = { Text("Refresh", fontSize = 12.sp) })
        }
    }
}
