// app/src/main/java/com/dailyscore/app/ui/QuickAddBar.kt
// 随手记：想到一件事就写一行、回车加进这一天（今天锁定后也能加）。
// 「15:30 去邮局」排在 15:30；不写时间就放进「随时」。加进来后和其他项目一样能编辑、滑动删除。
package com.dailyscore.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
fun QuickAddBar(onAdd: (String) -> Unit, modifier: Modifier = Modifier) {
    var text by remember { mutableStateOf("") }
    var added by remember { mutableStateOf<String?>(null) }

    fun submit() {
        val line = text.trim()
        if (line.isEmpty()) return
        onAdd(line)
        added = line
        text = ""
    }

    LaunchedEffect(added) {
        if (added != null) {
            delay(3000)
            added = null
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        DsCard(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("想到什么就写下来，例如「15:30 去邮局」") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                )
                if (text.isNotBlank()) {
                    TextButton(onClick = { submit() }) { Text("添加") }
                }
            }
        }
        added?.let {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "已添加「$it」，左滑可以删除，右滑可以编辑",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
