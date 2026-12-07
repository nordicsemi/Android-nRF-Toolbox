package no.nordicsemi.android.toolbox.profile.view.dfu

import android.text.format.Formatter
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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

@Composable
internal fun SMPScreen(manager: SMPManager, onRedirection: (ConnectionEvent.DisconnectEvent) -> Unit) {
    val viewModel = hiltViewModel<SMPViewModel, SMPViewModel.Factory>(
        key = manager.instanceId,
        creationCallback = { factory -> factory.create(manager) }
    )
    val data by viewModel.state.collectAsStateWithLifecycle()

    when (data.updatesSupported) {
        // The device could not be read, or it does not support updates from the cloud.
        false -> DFUAppRedirection(DFUsAvailable.SMP_SERVICE, onRedirection)
        else -> FirmwareCard(
            currentVersion = data.currentVersion,
            state = data.state,
            onCheck = viewModel::checkForUpdate,
            onUpdate = viewModel::update,
            onCancel = viewModel::cancel,
        )
    }
}

@Composable
private fun FirmwareCard(
    currentVersion: String?,
    state: FirmwareUpdateState,
    onCheck: () -> Unit,
    onUpdate: () -> Unit,
    onCancel: () -> Unit,
) {
    OutlinedCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .animateContentSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionTitle(
                icon = Icons.Default.SystemUpdate,
                title = stringResource(R.string.smp_title),
            )

            // The version and the main action in one line.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KeyValueColumn(
                    key = stringResource(R.string.smp_current_version),
                    value = currentVersion ?: "…",
                    modifier = Modifier.weight(1f),
                )
                when (state) {
                    FirmwareUpdateState.Idle,
                    FirmwareUpdateState.UpToDate,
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

            when (state) {
                FirmwareUpdateState.Idle, FirmwareUpdateState.Checking -> {}

                FirmwareUpdateState.UpToDate -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(R.string.smp_up_to_date),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                is FirmwareUpdateState.UpdateAvailable ->
                    UpdateAvailable(currentVersion, state.release, onUpdate)

                is FirmwareUpdateState.Downloading -> Progress(
                    text = stringResource(R.string.smp_downloading, state.release.version),
                    onCancel = onCancel,
                )

                is FirmwareUpdateState.Uploading -> Uploading(state, onCancel)

                is FirmwareUpdateState.Installing ->
                    Progress(stringResource(R.string.smp_installing, state.release.version))

                is FirmwareUpdateState.Completed -> Text(
                    text = stringResource(R.string.smp_completed, state.release.version),
                    style = MaterialTheme.typography.bodyMedium,
                )

                is FirmwareUpdateState.Failed -> Failure(
                    state = state,
                    onRetry = if (state.release != null) onUpdate else onCheck,
                )
            }
        }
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

/** A highlighted block with the new version, its size and release notes. */
@Composable
private fun UpdateAvailable(
    currentVersion: String?,
    release: FirmwareRelease,
    onUpdate: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.smp_update_available),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = currentVersion ?: "?",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = release.version,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (release.size > 0) {
                    Text(
                        text = Formatter.formatShortFileSize(LocalContext.current, release.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (release.releaseNotes.isNotBlank()) {
                ReleaseNotes(release.releaseNotes)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Button(onClick = onUpdate) { Text(stringResource(R.string.smp_update)) }
            }
        }
    }
}

/** The release notes, collapsed to a few lines until clicked. */
@Composable
private fun ReleaseNotes(notes: String) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var overflows by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = overflows || expanded) { expanded = !expanded }
            .animateContentSize(),
    ) {
        Text(
            text = stringResource(R.string.smp_release_notes),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        onCancel?.let {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OutlinedButton(onClick = it) { Text(stringResource(R.string.smp_cancel)) }
            }
        }
    }
}

@Composable
private fun Uploading(state: FirmwareUpdateState.Uploading, onCancel: () -> Unit) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.smp_uploading, state.release.version),
            style = MaterialTheme.typography.bodyMedium,
        )
        LinearProgressIndicator(
            progress = { state.progress },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "${(state.progress * 100).toInt()}%",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = stringResource(
                    R.string.smp_sent_of_total,
                    Formatter.formatShortFileSize(context, state.bytesSent.toLong()),
                    Formatter.formatShortFileSize(context, state.totalBytes.toLong()),
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(
                    R.string.smp_speed,
                    Formatter.formatShortFileSize(context, state.throughput.toLong()),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            state.remainingSeconds?.let { seconds ->
                Text(
                    text = if (seconds < 60) {
                        pluralStringResource(R.plurals.smp_seconds_left, seconds.coerceAtLeast(1), seconds.coerceAtLeast(1))
                    } else {
                        val minutes = (seconds + 59) / 60
                        pluralStringResource(R.plurals.smp_minutes_left, minutes, minutes)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.smp_cancel)) }
        }
    }
}

@Composable
private fun Failure(state: FirmwareUpdateState.Failed, onRetry: () -> Unit) {
    val offline = state.error == FirmwareUpdateError.NO_INTERNET
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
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
                                FirmwareUpdateError.OTHER -> R.string.smp_failed_title
                            }
                        ),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = when (state.error) {
                            FirmwareUpdateError.NO_INTERNET -> stringResource(R.string.smp_failed_offline_message)
                            else -> state.message ?: stringResource(R.string.smp_failed_unknown)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.smp_retry)) }
            }
        }
    }
}
