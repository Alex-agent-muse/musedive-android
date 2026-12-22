// Copyright 2026 notef
// SPDX-License-Identifier: Apache-2.0

package gg.neighbor.musedive.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.rememberLauncherForActivityResult
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import gg.neighbor.musedive.R
import gg.neighbor.musedive.museDive
import gg.neighbor.musedive.pairing.PairingImport
import gg.neighbor.musedive.ui.theme.*
import kotlinx.coroutines.launch

private const val SDK_PAGE = "https://gadgets.muse.ai/settings/sdk-tokens"

@Composable
fun PairingScreen(onBack: () -> Unit) {
    var platform by rememberSaveable { mutableStateOf("") }
    var step by rememberSaveable { mutableIntStateOf(0) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    fun back() {
        if (busy) return
        when {
            step > 0 -> step--
            platform.isNotEmpty() -> platform = ""
            else -> onBack()
        }
    }
    BackHandler { back() }
    if (platform == "manual") {
        ManualPairing(::back)
        return
    }
    PageColumn {
        PageTop(stringResource(R.string.pair_title), ::back)
        if (platform.isEmpty()) {
            Text(stringResource(R.string.qr_choose))
            for (name in listOf("Mac", "Windows")) {
                PairKey(name, { platform = name }, fill = Signal.hero)
            }
            PairKey(stringResource(R.string.qr_other), { platform = "manual" })
            PairKey(stringResource(R.string.no_mac_title), { expanded = !expanded })
            if (expanded) Text(stringResource(R.string.no_mac_body), Modifier.padding(top = Space.l))
            return@PageColumn
        }
        SectionHeading("0${step + 1}", "$platform · ${step + 1} / 3")
        when (step) {
            0 -> {
                val suffix = if (platform == "Windows") "-windows" else ""
                Text(stringResource(R.string.qr_download, platform))
                Text("https://museearth.ai/download/muse-pair$suffix", Modifier.padding(top = Space.l))
            }
            1 -> {
                val context = LocalContext.current
                var fallback by remember { mutableStateOf(false) }
                Text(stringResource(R.string.qr_link))
                PairKey(stringResource(R.string.pair_sdk_open), {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SDK_PAGE))) }
                        .onFailure { fallback = true }
                })
                if (fallback) Text(SDK_PAGE)
            }
            2 -> ScanPairing(busy, { busy = it }, onBack)
        }
        if (step < 2) PairKey(stringResource(R.string.next), { step++ }, fill = Signal.hero)
    }
}

@Composable
private fun ScanPairing(busy: Boolean, setBusy: (Boolean) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val paired by context.museDive.pairing.paired.collectAsState()
    var message by remember { mutableStateOf<String?>(null) }
    val failure = stringResource(R.string.qr_error)
    // ZXing (bundled) instead of the Play services code scanner, so QR pairing
    // also works on phones without Google Play services. A null result means
    // the user backed out of the scanner: stay silent, as before.
    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        scope.launch {
            try {
                val raw = result.contents ?: return@launch
                val imported = PairingImport.importBytes(context, raw.toByteArray(), newOnly = true)
                message = context.getString(importText(imported), (imported as? PairingImport.Result.Paired)?.vmName ?: "")
            } catch (_: Exception) {
                message = failure
            } finally {
                setBusy(false)
            }
        }
    }
    Text(stringResource(R.string.qr_private))
    message?.let { Text(it) }
    if (paired && !busy) {
        if (message == null) Text(stringResource(R.string.mac_existing))
        PairKey(stringResource(R.string.next), onBack, fill = Signal.hero)
        return
    }
    PairKey(stringResource(R.string.qr_scan), {
        setBusy(true)
        message = null
        try {
            scanLauncher.launch(
                ScanOptions()
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setBeepEnabled(false)
                    .setOrientationLocked(false)
                    .setPrompt("")
            )
        } catch (_: Exception) {
            message = failure
            setBusy(false)
        }
    }, enabled = !busy, fill = Signal.hero)
}

@Composable
private fun PairKey(text: String, onClick: () -> Unit, fill: Color? = null, enabled: Boolean = true) {
    Key(text, onClick, Modifier.fillMaxWidth().padding(top = Space.l), fill, enabled)
}
