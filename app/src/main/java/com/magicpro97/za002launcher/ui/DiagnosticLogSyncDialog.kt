package com.magicpro97.za002launcher.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.logsync.DiagnosticSyncUi
import java.text.DateFormat
import java.util.Date

/** Owner-approved settings-only v1 subpanel. Existing parent settings lock remains authoritative. */
@Composable
internal fun DiagnosticLogSyncDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val coordinator = remember(context) { context.appEntryPoints().diagnosticSync() }
    val state by coordinator.ui.collectAsStateWithLifecycle()
    val allowed by remember(coordinator) { coordinator.configurationAllowed() }.collectAsStateWithLifecycle(false)
    val canConfigure = allowed && state.settingsReady && !state.busy && coordinator.canConfigure()
    LaunchedEffect(coordinator) { coordinator.refreshPicker() }
    LaunchedEffect(coordinator, state.localReady, allowed) {
        if (state.localReady && allowed) coordinator.enterSettings()
    }
    LaunchedEffect(allowed) { if (!allowed) coordinator.cancelSelection() }
    DisposableEffect(coordinator) { onDispose { coordinator.leaveSettings() } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            coordinator.acceptSelection(result.data?.data, result.data?.flags ?: 0)
        } else coordinator.cancelSelection()
    }
    fun pick() {
        if (!coordinator.beginSelection()) return
        try {
            picker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
            ))
        } catch (_: RuntimeException) {
            coordinator.cancelSelection()
            coordinator.refreshPicker()
        }
    }

    DiagnosticLogSyncPanel(state, canConfigure, ::pick, coordinator::resumeInterruptedConsent, coordinator::disableAndRevoke, onDismiss)
}

/** Pure rendering: fake fixture can measure actual targets without touching the sync owner/provider. */
@Composable
internal fun DiagnosticLogSyncPanel(
    state: DiagnosticSyncUi,
    canConfigure: Boolean,
    onPick: () -> Unit,
    onResume: () -> Unit,
    onDisable: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLauncherPalette.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.width(1140.dp).heightIn(max = 684.dp)
                .border(1.dp, palette.seam, RoundedCornerShape(20.dp)),
            shape = RoundedCornerShape(20.dp), color = palette.background, contentColor = palette.ink,
        ) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.log_sync_heading), fontSize = 24.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.action_close), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                }
                HorizontalDivider(color = palette.seam)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.log_sync_section), fontWeight = FontWeight.Bold, color = palette.inkDim)
                    Text(stringResource(R.string.log_sync_park_only), color = palette.inkDim)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Surface(Modifier.weight(1f).heightIn(min = 350.dp), shape = RoundedCornerShape(14.dp),
                        color = palette.panel, contentColor = palette.ink) {
                        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text(stringResource(R.string.log_sync_background), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            Text(stringResource(when {
                                state.paused -> R.string.log_sync_paused
                                state.enabled -> R.string.log_sync_on
                                else -> R.string.log_sync_off
                            }), fontSize = 20.sp, fontWeight = FontWeight.Bold,
                                color = if (state.paused) palette.amber else palette.inkDim)
                            Text(stringResource(when {
                                state.resumeAwaitingExit -> R.string.log_sync_resume_exit
                                state.resumeAvailable -> R.string.log_sync_interrupted
                                state.mutationUnconfirmed -> R.string.log_sync_mutation_unconfirmed
                                state.ambiguousPackage -> R.string.log_sync_ambiguous_help
                                state.paused -> R.string.log_sync_paused_help
                                state.enabled -> R.string.log_sync_on_help
                                else -> R.string.log_sync_off_help
                            }), fontSize = 18.sp)
                            if (state.resumeAvailable) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Button(onClick = onResume,
                                        enabled = canConfigure && !state.resumeAwaitingExit,
                                        modifier = Modifier.weight(1f).heightIn(min = 64.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent,
                                            contentColor = palette.onAccent)) {
                                        Text(stringResource(R.string.log_sync_resume), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                    }
                                    Button(onClick = onDisable, enabled = canConfigure,
                                        modifier = Modifier.weight(1f).heightIn(min = 64.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = palette.actionFill,
                                            contentColor = palette.onAccent)) {
                                        Text(stringResource(R.string.log_sync_disable), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            } else {
                            Button(
                                onClick = {
                                    when {
                                        state.resumeAvailable -> onResume()
                                        state.enabled && !state.paused -> onDisable()
                                        else -> onPick()
                                    }
                                },
                                enabled = canConfigure && !state.resumeAwaitingExit && (state.resumeAvailable || (state.enabled && !state.paused) || state.pickerAvailable),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (state.enabled && !state.paused) palette.actionFill else palette.accent,
                                    contentColor = palette.onAccent,
                                ),
                            ) {
                                Text(stringResource(when {
                                    state.resumeAvailable -> R.string.log_sync_resume
                                    state.paused -> R.string.log_sync_reselect
                                    state.enabled -> R.string.log_sync_disable
                                    else -> R.string.log_sync_enable
                                }), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            }
                            if (state.paused && state.hasDestination || state.revokeIncomplete) {
                                TextButton(onClick = onDisable, enabled = canConfigure,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = if (state.resumeAvailable) 64.dp else 48.dp)) {
                                    Text(stringResource(R.string.log_sync_disable))
                                }
                            }
                            }
                            Text(stringResource(if (state.resumeAvailable) R.string.log_sync_resume_no_chooser
                                else if (state.paused) R.string.log_sync_no_auto_permission
                                else if (state.enabled) R.string.log_sync_no_driving_popup
                                else R.string.log_sync_unmetered), color = palette.inkDim, fontSize = 16.sp)
                        }
                    }
                    Surface(Modifier.weight(1f).heightIn(min = 350.dp), shape = RoundedCornerShape(14.dp),
                        color = palette.panel, contentColor = palette.ink) {
                        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text(stringResource(R.string.log_sync_destination), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            Text(stringResource(when {
                                state.resumeAvailable -> R.string.log_sync_previous_grant
                                state.ambiguousPackage && state.hasDestination -> R.string.log_sync_selected_unconfirmed
                                state.paused && state.hasDestination -> R.string.log_sync_destination_paused
                                state.paused -> R.string.log_sync_no_valid_destination
                                state.hasDestination -> R.string.log_sync_granted
                                else -> R.string.log_sync_unselected
                            }), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            if (state.enabled) Text(stringResource(R.string.log_sync_queue, state.pending), fontSize = 18.sp)
                            Text(stringResource(when {
                                state.paused -> R.string.log_sync_local_only
                                state.acceptedAt != null -> R.string.log_sync_provider_accepted
                                else -> R.string.log_sync_not_sent
                            }), fontSize = 18.sp)
                            Text(stringResource(when {
                                state.resumeAvailable -> R.string.log_sync_resume_no_chooser
                                state.paused -> R.string.log_sync_oauth_unconfigured
                                state.acceptedAt != null -> R.string.log_sync_cloud_unconfirmed
                                else -> R.string.log_sync_drive_capability
                            }), color = if (state.acceptedAt != null) palette.amber else palette.inkDim, fontSize = 18.sp)
                            val date = state.acceptedAt?.let { remember(it) { DateFormat.getDateTimeInstance().format(Date(it)) } }
                            Text(if (date == null) stringResource(R.string.log_sync_no_last)
                                else stringResource(R.string.log_sync_last, date), color = palette.inkDim)
                            if (state.gaps > 0) Text(stringResource(R.string.log_sync_gap, state.gaps), color = palette.amber)
                            if (state.revokeIncomplete) Text(stringResource(R.string.log_sync_revoke_incomplete), color = palette.amber)
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().background(palette.panel, RoundedCornerShape(14.dp)).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.log_sync_privacy), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.log_sync_privacy_data), fontSize = 17.sp)
                    Text(stringResource(R.string.log_sync_privacy_files), fontSize = 16.sp, color = palette.inkDim)
                }
            }
        }
    }
}
