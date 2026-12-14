package dev.yashgarg.qbit.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.yashgarg.qbit.common.R as CommonR
import dev.yashgarg.qbit.ui.compose.ModalBottomSheet
import java.math.BigDecimal
import java.math.RoundingMode

internal enum class SizeUnit(val multiplier: Long) {
    B(1),
    KiB(1024),
    MiB(1024 * 1024),
    GiB(1024L * 1024 * 1024),
    TiB(1024L * 1024 * 1024 * 1024),
    PiB(1024L * 1024 * 1024 * 1024 * 1024),
    EiB(1024L * 1024 * 1024 * 1024 * 1024 * 1024),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchFilterSheet(
    filter: SearchResultFilter,
    onApply: (SearchResultFilter) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(filter.text) }
    var namesOnly by rememberSaveable { mutableStateOf(filter.namesOnly) }
    var minSeeds by rememberSaveable { mutableStateOf(filter.minSeeders?.toString().orEmpty()) }
    var maxSeeds by rememberSaveable { mutableStateOf(filter.maxSeeders?.toString().orEmpty()) }
    var minSize by rememberSaveable { mutableStateOf(filter.minSize?.toString().orEmpty()) }
    var maxSize by rememberSaveable { mutableStateOf(filter.maxSize?.toString().orEmpty()) }
    var minUnit by rememberSaveable {
        mutableStateOf(if (filter.minSize == null) SizeUnit.MiB else SizeUnit.B)
    }
    var maxUnit by rememberSaveable {
        mutableStateOf(if (filter.maxSize == null) SizeUnit.GiB else SizeUnit.B)
    }
    var invalid by rememberSaveable { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth()
                .imePadding()
                .heightIn(max = 680.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(CommonR.string.filters_label),
                style = MaterialTheme.typography.headlineSmall,
            )
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(CommonR.string.search_filter_results)) },
                supportingText = { Text(stringResource(CommonR.string.search_filter_text_hint)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Text(stringResource(CommonR.string.search_filter_search_in))
            Text(
                stringResource(CommonR.string.search_filter_mode_description),
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !namesOnly,
                    onClick = { namesOnly = false },
                    label = { Text(stringResource(CommonR.string.search_filter_everywhere)) },
                )
                FilterChip(
                    selected = namesOnly,
                    onClick = { namesOnly = true },
                    label = { Text(stringResource(CommonR.string.search_filter_names_only)) },
                )
            }
            Text(
                stringResource(CommonR.string.search_sort_seeders),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                stringResource(CommonR.string.search_filter_limit_hint),
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(
                    minSeeds,
                    { minSeeds = it },
                    CommonR.string.search_filter_min,
                    Modifier.weight(1f),
                    false,
                )
                NumberField(
                    maxSeeds,
                    { maxSeeds = it },
                    CommonR.string.search_filter_max,
                    Modifier.weight(1f),
                    false,
                )
            }
            Text(
                stringResource(CommonR.string.search_sort_size),
                style = MaterialTheme.typography.titleSmall,
            )
            SizeField(
                minSize,
                { minSize = it },
                minUnit,
                { minUnit = it },
                CommonR.string.search_filter_min,
            )
            SizeField(
                maxSize,
                { maxSize = it },
                maxUnit,
                { maxUnit = it },
                CommonR.string.search_filter_max,
            )
            if (invalid) {
                Text(
                    stringResource(CommonR.string.search_filter_invalid),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { onApply(SearchResultFilter()) }) {
                    Text(stringResource(CommonR.string.search_filter_reset))
                }
                Button(
                    onClick = {
                        val minSeedValue = minSeeds.toIntOrNull()
                        val maxSeedValue = maxSeeds.toIntOrNull()
                        val minSizeValue = sizeInBytes(minSize, minUnit)
                        val maxSizeValue = sizeInBytes(maxSize, maxUnit)
                        invalid =
                            (minSeeds.isNotBlank() && (minSeedValue == null || minSeedValue < 0)) ||
                                (maxSeeds.isNotBlank() &&
                                    (maxSeedValue == null || maxSeedValue < 0)) ||
                                (minSize.isNotBlank() && minSizeValue == null) ||
                                (maxSize.isNotBlank() && maxSizeValue == null) ||
                                (minSeedValue != null &&
                                    maxSeedValue != null &&
                                    maxSeedValue > 0 &&
                                    minSeedValue > maxSeedValue) ||
                                (minSizeValue != null &&
                                    maxSizeValue != null &&
                                    maxSizeValue > 0 &&
                                    minSizeValue > maxSizeValue)
                        if (!invalid) {
                            onApply(
                                SearchResultFilter(
                                    text = text,
                                    namesOnly = namesOnly,
                                    minSeeders = minSeedValue?.takeIf { it > 0 },
                                    maxSeeders = maxSeedValue?.takeIf { it > 0 },
                                    minSize = minSizeValue?.takeIf { it > 0 },
                                    maxSize = maxSizeValue?.takeIf { it > 0 },
                                ),
                            )
                        }
                    },
                ) {
                    Text(stringResource(CommonR.string.filters_done_action))
                }
            }
        }
    }
}

@Composable
private fun NumberField(
    value: String,
    onChange: (String) -> Unit,
    label: Int,
    modifier: Modifier,
    decimal: Boolean,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        modifier = modifier,
        singleLine = true,
        keyboardOptions =
            KeyboardOptions(
                keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number,
            ),
    )
}

@Composable
private fun SizeField(
    value: String,
    onChange: (String) -> Unit,
    unit: SizeUnit,
    onUnit: (SizeUnit) -> Unit,
    label: Int,
) {
    var expanded by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField(value, onChange, label, Modifier.weight(1f), true)
        Column {
            TextButton(onClick = { expanded = true }) { Text(unit.name) }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                SizeUnit.entries.forEach {
                    DropdownMenuItem(
                        text = { Text(it.name) },
                        onClick = {
                            onUnit(it)
                            expanded = false
                        },
                    )
                }
            }
        }
    }
}

internal fun sizeInBytes(value: String, unit: SizeUnit): Long? {
    if (value.isBlank()) return null
    val number = value.replace(',', '.').toBigDecimalOrNull() ?: return null
    if (number < BigDecimal.ZERO) return null
    return try {
        number
            .multiply(BigDecimal.valueOf(unit.multiplier))
            .setScale(0, RoundingMode.DOWN)
            .longValueExact()
    } catch (_: ArithmeticException) {
        null
    }
}
