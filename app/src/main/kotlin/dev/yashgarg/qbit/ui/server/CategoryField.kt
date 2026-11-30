package dev.yashgarg.qbit.ui.server

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.yashgarg.qbit.common.R as CommonR
import dev.yashgarg.qbit.ui.compose.SingleChoiceSheet
import dev.yashgarg.qbit.ui.compose.TextInputDialog

private val DotSize = 12.dp

/**
 * A read-only field showing [category] (blank = none). Tapping it opens a searchable sheet with
 * None, the server's [categories] (each with its color dot) and "New…" for a name the server
 * doesn't have yet — qBittorrent creates it when it's used.
 */
@Composable
fun CategoryField(
    category: String,
    categories: List<String>,
    categoryColors: Map<String, Int>,
    onCategoryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showSheet by rememberSaveable { mutableStateOf(false) }
    var showNew by rememberSaveable { mutableStateOf(false) }
    val noneLabel = stringResource(CommonR.string.none_option)

    Box(modifier) {
        OutlinedTextField(
            value = category.ifBlank { noneLabel },
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(CommonR.string.category)) },
            leadingIcon =
                if (category.isNotBlank()) {
                    { CategoryDot(categoryColors[category]) }
                } else {
                    null
                },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        // A read-only text field only takes focus on tap; cover it so a tap opens the picker.
        Box(
            Modifier.matchParentSize().clickable(role = Role.Button) { showSheet = true },
        )
    }

    if (showSheet) {
        val options = buildList {
            add("")
            addAll(categories.filter { it.isNotBlank() })
            // A new name picked via "New…" isn't on the server yet; keep it selectable.
            if (category.isNotBlank() && category !in this) add(category)
        }
        SingleChoiceSheet(
            title = stringResource(CommonR.string.category),
            labels = options.map { it.ifBlank { noneLabel } },
            selectedIndex = options.indexOf(category),
            onSelect = {
                onCategoryChange(options[it])
                showSheet = false
            },
            onDismiss = { showSheet = false },
            newLabel = stringResource(CommonR.string.new_ellipsis),
            onNew = {
                showSheet = false
                showNew = true
            },
            leading = { index ->
                val name = options[index]
                if (name.isBlank()) Spacer(Modifier.size(DotSize))
                else CategoryDot(categoryColors[name])
            },
        )
    }

    if (showNew) {
        TextInputDialog(
            title = stringResource(CommonR.string.new_category_title),
            confirmLabel = stringResource(CommonR.string.ok),
            validate = { null },
            onConfirm = {
                if (it.isNotBlank()) onCategoryChange(it.trim())
                showNew = false
            },
            onDismiss = { showNew = false },
        )
    }
}

@Composable
private fun CategoryDot(seed: Int?) {
    val (container, _) = categoryChipColors(seed)
    Box(Modifier.size(DotSize).clip(CircleShape).background(container))
}
