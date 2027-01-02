package com.magicpro97.za002launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.magicpro97.za002launcher.R
import com.magicpro97.za002launcher.di.appEntryPoints
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** The settings host removes this subtree on loss of PARKED authorization. */
@Composable
internal fun TailscaleRow() {
    val owner = LocalContext.current.appEntryPoints().tailscale()
    val state by owner.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val palette = LocalLauncherPalette.current
    val fill = if (palette.isNight) Color(0xFF81E0CB) else Color(0xFF096053)
    val onFill = if (palette.isNight) Color(0xFF12332F) else Color.White
    val line = if (palette.isNight) Color(0xFF3B5364) else Color(0xFFC6D3DF)
    val title = stringResource(R.string.tailscale_auto)
    val auto = state.auto
    val link = state.link
    val enabled = link.canConnect && auto != null
    val label = when {
        link.installed == false -> R.string.tailscale_missing
        link.vpn == true -> R.string.tailscale_vpn
        link.internet == false -> R.string.tailscale_offline
        link.canConnect -> R.string.tailscale_down
        else -> R.string.tailscale_unknown
    }

    HorizontalDivider(color = line)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = palette.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(label), color = palette.ink, fontSize = 16.sp)
        }
        Box(
            Modifier.size(68.dp, 64.dp).semantics { contentDescription = title }
                .toggleable(auto == true, enabled = auto != null, role = Role.Switch) {
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { owner.tap(it) }
                },
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier.fillMaxWidth().height(36.dp).background(if (auto == true) fill else line, CircleShape),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceAround,
            ) {
                if (auto == false) Box(Modifier.size(24.dp).background(palette.ink, CircleShape))
                Text(
                    when (auto) {
                        true -> stringResource(R.string.tailscale_on)
                        false -> stringResource(R.string.tailscale_off)
                        null -> "—"
                    },
                    color = if (auto == true) onFill else palette.ink,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                )
                if (auto == true) Box(Modifier.size(24.dp).background(onFill, CircleShape))
            }
        }
        Box(
            Modifier.size(156.dp, 64.dp).clip(CircleShape).background(if (enabled) fill else line)
                .clickable(enabled = enabled, role = Role.Button) {
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { owner.tap() }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(R.string.tailscale_connect),
                color = if (enabled) onFill else palette.ink,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
            )
        }
    }
    HorizontalDivider(color = line)
}
