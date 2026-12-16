package no.nordicsemi.android.toolbox.profile.view.dfu

import android.text.format.Formatter
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Cached
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import no.nordicsemi.android.analytics.OTANotSetUpAction
import no.nordicsemi.android.common.ui.view.SectionTitle
import no.nordicsemi.android.toolbox.profile.R
import no.nordicsemi.android.toolbox.profile.data.DFUsAvailable
import no.nordicsemi.android.toolbox.profile.data.FirmwareRelease
import no.nordicsemi.android.toolbox.profile.data.FirmwareUpdateError
import no.nordicsemi.android.toolbox.profile.data.FirmwareUpdateState
import no.nordicsemi.android.toolbox.profile.manager.SMPManager
import no.nordicsemi.android.toolbox.profile.viewmodel.ConnectionEvent
import no.nordicsemi.android.toolbox.profile.viewmodel.SMPViewModel
import no.nordicsemi.android.ui.view.KeyValueColumn
import java.util.Locale

@Composable
internal fun SMPScreen(manager: SMPManager, address: String, onRedirection: (ConnectionEvent.DisconnectEvent) -> Unit) {
    val viewModel = hiltViewModel<SMPViewModel, SMPViewModel.Factory>(
        key = manager.instanceId,
        creationCallback = { factory -> factory.create(manager) }
    )
    val data by viewModel.state.collectAsStateWithLifecycle()
    val ready by manager.isReady.collectAsStateWithLifecycle()

    var notSetUp by rememberSaveable { mutableStateOf(false) }

    FirmwareCard(
        ready = ready,
        currentVersion = data.currentVersion,
        // The device could not be read, or it is not set up with nRF Cloud OTA.
        versionUnknown = data.updatesSupported == false,
        previousVersion = data.previousVersion,
        state = data.state,
        onCheck = if (data.updatesSupported == false) {
            {
                viewModel.onNotSupported()
                notSetUp = true
            }
        } else {
            viewModel::checkForUpdate
        },
        onUpdate = viewModel::update,
        onRestore = viewModel::restore,
        onCancel = viewModel::cancel,
    )

    if (notSetUp) {
        NotSetUpDialog(
            address = address,
            onDismiss = { notSetUp = false },
            onAction = viewModel::onNotSetUpAction,
            onRedirection = onRedirection,
        )
    }
}

/**
 * Explains that the device is not set up with nRF Cloud OTA, which the updates are delivered by,
 * and suggests nRF Connect Device Manager.
 */
@Composable
private fun NotSetUpDialog(
    address: String,
    onDismiss: () -> Unit,
    onAction: (OTANotSetUpAction) -> Unit,
    onRedirection: (ConnectionEvent.DisconnectEvent) -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val link = stringResource(R.string.smp_not_set_up_link)
    val template = stringResource(R.string.smp_not_set_up_text, "\u0000")
    val color = MaterialTheme.colorScheme.primary
    val text = buildAnnotatedString {
        val index = template.indexOf('\u0000')
        append(template.substring(0, index))
        withLink(
            LinkAnnotation.Url(
                url = NRF_CLOUD_OTA_URL,
                styles = TextLinkStyles(SpanStyle(color = color, textDecoration = TextDecoration.Underline)),
            )
        ) { append(link) }
        append(template.substring(index + 1))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.smp_not_set_up_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(text)
                DFUAppButton(
                    dfuApp = DFUsAvailable.SMP_SERVICE,
                    address = address,
                    onClick = {
                        onAction(OTANotSetUpAction.DEVICE_MANAGER)
                        onDismiss()
                    },
                    onRedirection = onRedirection,
                )
            }
        },
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = {
                    onAction(OTANotSetUpAction.READ_MORE)
                    onDismiss()
                    uriHandler.openUri(NRF_CLOUD_OTA_DOCS_URL)
                }) { Text(stringResource(R.string.smp_read_more)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.smp_cancel)) }
            }
        },
    )
}

private const val NRF_CLOUD_OTA_URL = "https://nrfcloud.nordicsemi.com/update/"
private const val NRF_CLOUD_OTA_DOCS_URL = "https://docs.nrfcloud.com/docs/platform/ota"

@Composable
private fun FirmwareCard(
    ready: Boolean,
    currentVersion: String?,
    versionUnknown: Boolean,
    previousVersion: String?,
    state: FirmwareUpdateState,
    onCheck: () -> Unit,
    onUpdate: () -> Unit,
    onRestore: () -> Unit,
    onCancel: () -> Unit,
) {
    OutlinedCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // Before the padding, as it clips the content, and the highlight of the
                // release notes extends outside of their bounds.
                .animateContentSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionTitle(
                icon = Icons.Default.Cached,
                title = stringResource(R.string.smp_title),
            )

            // The version and the main action in one line.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KeyValueColumn(
                    key = stringResource(R.string.smp_current_version),
                    value = currentVersion ?: if (versionUnknown) stringResource(R.string.smp_unknown) else "…",
                    modifier = Modifier.weight(1f),
                )
                // The device is being read, which is a few requests. The button is shown disabled,
                // so the row has the same height as when the version is shown.
                if (!ready) Button(onClick = {}, enabled = false) {
                    Text(stringResource(R.string.smp_check_for_updates))
                } else when (state) {
                    // Another update may be available after this one, as updates may be
                    // released in steps, so the button is shown also when up to date.
                    FirmwareUpdateState.Idle,
                    FirmwareUpdateState.UpToDate,
                    is FirmwareUpdateState.Completed,
                    is FirmwareUpdateState.Restored,
                    is FirmwareUpdateState.Failed -> Button(onClick = onCheck) {
                        Text(stringResource(R.string.smp_check_for_updates))
                    }
                    FirmwareUpdateState.Checking -> Button(onClick = {}, enabled = false) {
                        Spinner()
                        Text(stringResource(R.string.smp_checking))
                    }
                    else -> {}
                }
            }

            if (!ready) {
                Progress(stringResource(R.string.smp_reading))
            } else when (state) {
                FirmwareUpdateState.Idle, FirmwareUpdateState.Checking -> {}

                FirmwareUpdateState.UpToDate -> StatusLine(
                    icon = Icons.Default.CheckCircle,
                    text = stringResource(R.string.smp_up_to_date),
                )

                is FirmwareUpdateState.UpdateAvailable ->
                    UpdateAvailable(currentVersion, state.release, onUpdate)

                is FirmwareUpdateState.Downloading -> Progress(
                    text = stringResource(R.string.smp_downloading, state.release.version),
                    onCancel = onCancel,
                )

                is FirmwareUpdateState.Uploading -> Uploading(state, onCancel)

                is FirmwareUpdateState.Installing ->
                    Progress(stringResource(R.string.smp_installing, state.release.version))

                is FirmwareUpdateState.Restoring ->
                    Progress(stringResource(R.string.smp_restoring, state.version))

                is FirmwareUpdateState.Restored -> StatusLine(
                    icon = Icons.Default.CheckCircle,
                    text = stringResource(R.string.smp_restored, state.version),
                )

                is FirmwareUpdateState.Completed -> StatusLine(
                    icon = Icons.Default.CheckCircle,
                    text = stringResource(R.string.smp_completed, state.release.version),
                )

                is FirmwareUpdateState.Failed -> Failure(
                    state = state,
                    onRetry = when {
                        // The same attempt would fail again.
                        state.error == FirmwareUpdateError.DOWNGRADE_PREVENTED -> null
                        state.release != null -> onUpdate
                        else -> onCheck
                    },
                )
            }

            // Restoring is not possible while something else is in progress.
            val idle = when (state) {
                FirmwareUpdateState.Idle,
                FirmwareUpdateState.UpToDate,
                is FirmwareUpdateState.UpdateAvailable,
                is FirmwareUpdateState.Completed,
                is FirmwareUpdateState.Restored,
                is FirmwareUpdateState.Failed -> true
                else -> false
            }
            if (ready && previousVersion != null && idle) {
                Advanced(previousVersion, onRestore)
            }
        }
    }
}

/** A collapsible section with actions, which are rarely needed. */
@Composable
private fun Advanced(previousVersion: String, onRestore: () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var confirm by rememberSaveable { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // The label toggles too, but without a ripple; the icon button has its own.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.smp_advanced),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { expanded = !expanded }) {
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (expanded) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KeyValueColumn(
                    key = stringResource(R.string.smp_previous_version),
                    value = previousVersion,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = { confirm = true },
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text(stringResource(R.string.smp_restore, previousVersion))
                }
            }
        }
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.smp_restore_title, previousVersion)) },
            text = { Text(stringResource(R.string.smp_restore_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirm = false
                        onRestore()
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text(stringResource(R.string.smp_restore_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) {
                    Text(stringResource(R.string.smp_cancel))
                }
            },
        )
    }
}

@Composable
private fun Spinner() {
    CircularProgressIndicator(
        modifier = Modifier
            .padding(end = 8.dp)
            .size(16.dp),
        strokeWidth = 2.dp,
    )
}

/** A highlighted panel with the version change, download size and release notes. */
@Composable
private fun UpdateAvailable(currentVersion: String?, release: FirmwareRelease, onUpdate: () -> Unit) {
    val context = LocalContext.current
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                shape = RoundedCornerShape(12.dp),
            )
            .padding(14.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.smp_new),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
            Text(
                text = stringResource(R.string.smp_update_available),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
        ) {
            // The build metadata (+revision) is dropped to keep the versions short, unless
            // that is the only difference between them.
            val trim = currentVersion == null ||
                currentVersion.substringBefore('+') != release.version.substringBefore('+')
            currentVersion?.let {
                Text(
                    text = if (trim) it.substringBefore('+') else it,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = if (trim) release.version.substringBefore('+') else release.version,
                style = MaterialTheme.typography.headlineMedium,
            )
        }

        if (release.size > 0) {
            KeyValueColumn(
                key = stringResource(R.string.smp_download_size),
                value = Formatter.formatShortFileSize(context, release.size),
            )
        }
        if (release.releaseNotes.isNotBlank()) {
            ReleaseNotes(release.releaseNotes)
        }

        Button(onClick = onUpdate, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.smp_update))
        }
    }
}

@Composable
private fun StatusLine(icon: ImageVector, text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Text(text = text, style = MaterialTheme.typography.bodyMedium)
    }
}

private val HIGHLIGHT_MARGIN = 4.dp

/** The release notes, collapsed to a few lines until clicked. */
@Composable
private fun ReleaseNotes(notes: String) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var overflows by remember { mutableStateOf(false) }

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val highlight by animateFloatAsState(if (pressed) 0.12f else 0f, label = "highlight")
    val highlightColor = MaterialTheme.colorScheme.onSurface

    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .fillMaxWidth()
            // A rounded highlight extending 4 dp outside of the text, instead of the default
            // ripple, which is a rectangle limited to the bounds of the text.
            .drawBehind {
                val margin = HIGHLIGHT_MARGIN.toPx()
                drawRoundRect(
                    color = highlightColor.copy(alpha = highlight),
                    topLeft = Offset(-margin, -margin),
                    size = Size(size.width + 2 * margin, size.height + 2 * margin),
                    cornerRadius = CornerRadius(8.dp.toPx()),
                )
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = overflows || expanded,
            ) { expanded = !expanded },
    ) {
        Text(
            text = stringResource(R.string.smp_release_notes),
            style = MaterialTheme.typography.labelMedium,
        )
        Text(
            text = notes,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = if (expanded) Int.MAX_VALUE else 4,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow },
        )
        if (overflows || expanded) {
            Text(
                text = stringResource(if (expanded) R.string.smp_show_less else R.string.smp_show_more),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun Progress(text: String, onCancel: (() -> Unit)? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = text, style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth(),
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
        )
        onCancel?.let {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OutlinedButton(onClick = it) { Text(stringResource(R.string.smp_cancel)) }
            }
        }
    }
}

@Composable
private fun Uploading(state: FirmwareUpdateState.Uploading, onCancel: () -> Unit) {
    // Until the first part is acknowledged the device is validating the image and erasing
    // the slot, which may take several seconds.
    if (state.bytesSent <= 0) {
        Progress(stringResource(R.string.smp_preparing), onCancel)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.smp_uploading, state.release.version),
            style = MaterialTheme.typography.bodyMedium,
        )
        LinearProgressIndicator(
            progress = { state.progress },
            modifier = Modifier.fillMaxWidth(),
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(
                    R.string.smp_upload_progress,
                    formatSize(state.bytesSent),
                    formatSize(state.totalBytes),
                    (state.progress * 100).toInt(),
                ),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            // The values have a fixed width, so they don't move when the numbers change.
            val seconds = (state.elapsedMillis / 1000).toInt()
            Text(
                text = if (seconds < 60) {
                    stringResource(R.string.smp_seconds, seconds)
                } else {
                    stringResource(R.string.smp_minutes_seconds, seconds / 60, seconds % 60)
                },
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                textAlign = TextAlign.End,
                modifier = Modifier.width(64.dp),
            )
            Text(
                text = stringResource(R.string.smp_speed, formatSize(state.throughput)),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                textAlign = TextAlign.End,
                modifier = Modifier.width(80.dp),
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.smp_cancel)) }
        }
    }
}

@Composable
private fun Failure(state: FirmwareUpdateState.Failed, onRetry: (() -> Unit)?) {
    val offline = state.error == FirmwareUpdateError.NO_INTERNET
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (offline) Icons.Default.WifiOff else Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(24.dp),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(
                        when (state.error) {
                            FirmwareUpdateError.NO_INTERNET -> R.string.smp_failed_offline_title
                            FirmwareUpdateError.DEVICE -> R.string.smp_failed_device_title
                            FirmwareUpdateError.DOWNGRADE_PREVENTED -> R.string.smp_failed_restore_title
                            FirmwareUpdateError.OTHER -> R.string.smp_failed_title
                        }
                    ),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = when (state.error) {
                        FirmwareUpdateError.NO_INTERNET -> stringResource(R.string.smp_failed_offline_message)
                        FirmwareUpdateError.DOWNGRADE_PREVENTED -> stringResource(R.string.smp_failed_downgrade_message)
                        else -> state.message ?: stringResource(R.string.smp_failed_unknown)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        if (onRetry != null) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.smp_retry)) }
            }
        }
    }
}

/** Formats the size with one decimal, so the text has a similar width when the value changes. */
private fun formatSize(bytes: Int): String = when {
    bytes < 1_000_000 -> String.format(Locale.getDefault(), "%.1f kB", bytes / 1000f)
    else -> String.format(Locale.getDefault(), "%.1f MB", bytes / 1_000_000f)
}
