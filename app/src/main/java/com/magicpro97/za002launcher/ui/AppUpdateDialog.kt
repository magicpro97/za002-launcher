package com.magicpro97.za002launcher.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicpro97.za002launcher.BuildConfig
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.update.UpdaterStatus

/** Approved settings-only setup/status; unsupported trust/installer remains visibly unavailable. */
@Composable
internal fun AppUpdateDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val owner = remember(context) { context.appEntryPoints().updaterOwner() }
    val state by owner.ui.collectAsStateWithLifecycle()
    val allowed by remember(owner) { owner.configurationAllowed() }.collectAsStateWithLifecycle(false)
    LaunchedEffect(allowed) { if (allowed) owner.recoverKnownHandoff() }
    val palette = LocalLauncherPalette.current
    DisposableEffect(owner) { onDispose { owner.cancelSelection() } }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) owner.acceptSelection(result.data?.data, result.data?.flags ?: 0)
        else owner.cancelSelection()
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.width(1140.dp).heightIn(max = 684.dp), shape = RoundedCornerShape(20.dp),
            color = palette.background, contentColor = palette.ink) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.update_heading), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 64.dp)) {
                        Text(stringResource(R.string.action_close), fontSize = 18.sp)
                    }
                }
                androidx.compose.material3.HorizontalDivider(color = palette.seam)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.update_automatic), fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.update_park_only), color = palette.inkDim)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Surface(Modifier.weight(1f).heightIn(min = 350.dp), shape = RoundedCornerShape(14.dp), color = palette.panel) {
                        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(stringResource(R.string.update_current_heading), color = palette.ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            Text(stringResource(R.string.update_current_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                                color = palette.ink, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                            Text(stringResource(R.string.update_private_source), color = palette.inkDim, fontSize = 17.sp)
                            androidx.compose.material3.HorizontalDivider(color = palette.seam)
                            Text(stringResource(R.string.update_check_download), color = palette.ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            Text(stringResource(when {
                                state.recoverable && state.status == UpdaterStatus.PAUSED || state.status == UpdaterStatus.LOCAL_DISABLED_UNKNOWN || state.status == UpdaterStatus.INSTALLED_IDENTITY_UNVERIFIED -> R.string.update_paused
                                state.enabled -> R.string.update_on
                                else -> R.string.update_off
                            }), color = palette.ink, fontSize = 20.sp)
                            Text(stringResource(if (state.enabled) R.string.update_data_charges else R.string.update_no_work), color = palette.inkDim, fontSize = 18.sp)
                            if (state.enabled || state.recoverable) Button(onClick = { owner.disable() }, enabled = allowed,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 70.dp)) {
                                Text(stringResource(R.string.update_disable), fontSize = 18.sp)
                            }
                        }
                    }
                    Surface(Modifier.weight(1f).heightIn(min = 350.dp), shape = RoundedCornerShape(14.dp), color = palette.panel) {
                        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(stringResource(if (state.status == UpdaterStatus.READY) R.string.update_candidate_ready else R.string.update_status),
                                color = palette.ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            Text(stringResource(when (state.status) {
                                UpdaterStatus.UNAVAILABLE -> R.string.update_unavailable
                                UpdaterStatus.LOCAL_DISABLED_UNKNOWN -> R.string.update_local_disabled_unknown
                                UpdaterStatus.INSTALLED_IDENTITY_UNVERIFIED -> R.string.update_installed_bytes_unverified
                                UpdaterStatus.OFF -> R.string.update_source_unselected
                                UpdaterStatus.WAITING -> R.string.update_waiting
                                UpdaterStatus.CHECKING -> R.string.update_checking
                                UpdaterStatus.VERIFYING -> R.string.update_verifying
                                UpdaterStatus.READY -> if (state.installerAvailable) R.string.update_ready_home else R.string.update_installer_denied
                                UpdaterStatus.PAUSED -> if (state.recoverable) R.string.update_source_unverified else R.string.update_paused
                            }), fontSize = 18.sp, color = palette.ink)
                            val candidateVersion = state.candidateVersion
                            val candidateCode = state.candidateCode
                            if (candidateVersion != null && candidateCode != null) Text(
                                stringResource(R.string.update_candidate_version, candidateVersion, candidateCode), color = palette.ink,
                                fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            state.percent?.let { Text(stringResource(R.string.update_progress, it), color = palette.ink, fontSize = 18.sp) }
                            if (state.status == UpdaterStatus.OFF || state.status == UpdaterStatus.UNAVAILABLE) {
                                Button(
                                    onClick = {
                                        if (owner.beginSelection()) {
                                            try { chooser.launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)) }
                                            catch (_: RuntimeException) { owner.cancelSelection() }
                                        }
                                    }, enabled = allowed && state.canChoose,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 70.dp),
                                ) { Text(stringResource(R.string.update_enable), fontSize = 18.sp) }
                                Text(stringResource(R.string.update_daily), color = palette.inkDim, fontSize = 16.sp)
                            }
                        }
                    }
                }
                Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = palette.panel) {
                    Column(Modifier.padding(18.dp)) {
                        Text(stringResource(R.string.update_safety_footer), color = palette.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.update_no_silent_install), color = palette.inkDim, fontSize = 17.sp)
                    }
                }
            }
        }
    }
}
