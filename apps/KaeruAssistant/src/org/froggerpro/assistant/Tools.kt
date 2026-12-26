// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.content.*
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Base64
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill
import java.io.ByteArrayOutputStream

internal data class Attachment(val text: String = "", val image: String? = null)

internal fun loadAttachment(ctx: Context, uri: Uri): Attachment {
    require(uri.scheme == "content")
    val resolver = ctx.contentResolver
    val mime = resolver.getType(uri).orEmpty()
    if (mime in listOf("image/jpeg", "image/png", "image/webp")) {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            val max = maxOf(info.size.width, info.size.height)
            require(max <= 16000)
            decoder.setTargetSampleSize((max + 1279) / 1280)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val bytes = ByteArrayOutputStream()
        try {
            require(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, bytes))
        } finally {
            bitmap.recycle()
        }
        require(bytes.size() <= 2_000_000)
        return Attachment(image = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP))
    }
    require(mime.startsWith("text/") || mime == "application/json")
    val text = requireNotNull(resolver.openInputStream(uri)).bufferedReader().use { input ->
        val buf = CharArray(12001)
        var count = 0
        while (count < buf.size) {
            val n = input.read(buf, count, buf.size - count)
            if (n <= 0) break
            count += n
        }
        require(count in 1..12000)
        String(buf, 0, count)
    }
    return Attachment(text)
}

@Composable internal fun RichReply(text: String) {
    val blocks = remember(text) { text.split("```", limit = 33) }
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEachIndexed { index, block ->
            if (index % 2 == 0) {
                if (block.isNotBlank()) RenderBlock(block.trim())
            } else {
                val first = block.substringBefore('\n')
                val tagged = first.matches(Regex("[A-Za-z0-9+#.-]{0,18}")) && '\n' in block
                val code = if (tagged) block.substringAfter('\n') else block
                val codeShape = RoundedCornerShape(14.dp)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(codeShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                        .border(1.dp, KaeruTokens.BorderSubtle, codeShape),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusPill(
                            if (tagged && first.isNotBlank()) first.uppercase() else "CODE",
                            KaeruTokens.Cyan,
                        )
                        TextButton(
                            onClick = { org.froggerpro.common.copyText(context, "Code", code) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp), tint = KaeruTokens.Emerald)
                            Spacer(Modifier.width(4.dp))
                            Text("Copy", fontSize = 11.5.sp, color = KaeruTokens.Emerald)
                        }
                    }
                    Box(Modifier.horizontalScroll(rememberScrollState()).padding(12.dp)) {
                        RenderBlock("```\n" + code)
                    }
                }
            }
        }
    }
}

@Composable private fun RenderBlock(text: String) {
    val colors = MaterialTheme.colorScheme
    val tokens = remember { Regex("""\b(fun|class|val|var|return|if|else|for|in|import|def|true|false|null|const|let|function)\b|".*?"|\b\d+\b""") }
    val rendered = remember(text, colors) {
        buildAnnotatedString {
            var code = false
            for (line in text.lineSequence()) {
                if (line.startsWith("```")) {
                    code = !code
                    continue
                }
                when {
                    code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = colors.onSurface)) {
                        var pos = 0
                        for (match in tokens.findAll(line)) {
                            append(line.substring(pos, match.range.first))
                            val tokColor = when {
                                match.value.startsWith('"') -> KaeruTokens.Amber
                                match.value.first().isDigit() -> KaeruTokens.Violet
                                else -> KaeruTokens.Emerald
                            }
                            withStyle(SpanStyle(color = tokColor)) {
                                append(match.value)
                            }
                            pos = match.range.last + 1
                        }
                        append(line.substring(pos))
                    }
                    line.startsWith("#") -> withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = KaeruTokens.Emerald)) {
                        append(line.trimStart('#', ' '))
                    }
                    else -> line.replaceFirst(Regex("^[-*] "), "• ").split("**").forEachIndexed { i, token ->
                        withStyle(SpanStyle(fontWeight = if (i % 2 == 1) FontWeight.Bold else FontWeight.Normal)) {
                            token.split('`').forEachIndexed { j, part ->
                                if (j % 2 == 1) withStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = KaeruTokens.Cyan, background = colors.surfaceContainerHigh)) { append(part) }
                                else append(part)
                            }
                        }
                    }
                }
                append('\n')
            }
        }
    }
    Text(rendered)
}
