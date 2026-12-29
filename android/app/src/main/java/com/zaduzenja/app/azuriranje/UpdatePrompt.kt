package com.zaduzenja.app.azuriranje

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val UPDATE_PROMPT_LATER = "Kasnije"
internal const val UPDATE_PROMPT_CONFIRM = "Preuzmi"
internal const val UPDATE_CHECK_LABEL = "Proveri ažuriranje"
internal const val UPDATE_DOWNLOAD_TEXT =
    "Preuzimanje je u pregledaču. Kad se završi, otvori fajl i dodirni „Ažuriraj“. " +
        "Ako Play Protect ponudi skeniranje, prihvati ga."
internal const val UPDATE_NO_BROWSER_TEXT = "Na telefonu nema pregledača koji može da preuzme fajl."
internal const val UPDATE_CHECK_FAILED_TEXT =
    "Provera nije uspela: nema interneta ili GitHub ne odgovara. Probaj ponovo."
private const val UPDATE_CHECK_INTERVAL_MS = 12 * 60 * 60 * 1000L

internal fun updatePromptTitle(update: AvailableUpdate): String = "Stigla je verzija ${update.version}"

/** Čuva nađenu verziju kroz okretanje ekrana, da prozor ne nestane. */
internal val AvailableUpdateSaver: Saver<AvailableUpdate?, Any> = listSaver(
    save = { update ->
        if (update == null) emptyList() else listOf(update.version, update.notes, update.apkUrl, update.apkSize)
    },
    restore = { saved ->
        if (saved.size != 4) {
            null
        } else {
            AvailableUpdate(
                version = saved[0] as String,
                notes = saved[1] as String,
                apkUrl = saved[2] as String,
                apkSize = saved[3] as Long
            )
        }
    }
)

/**
 * Pri pokretanju, i pri povratku u aplikaciju posle [UPDATE_CHECK_INTERVAL_MS], pita GitHub za novu
 * verziju; ako je ima, nudi ažuriranje. Aplikacija ostaje u memoriji danima, pa samo pokretanje nije
 * dovoljno. Neuspela provera (nema interneta) ponavlja se već pri sledećem povratku. Ne prikazuje se
 * pri prvom pokretanju ni preko drugog prozora; posle „Kasnije“ ćuti do sledeće provere.
 */
@Composable
internal fun UpdatePromptHost(firstLaunch: Boolean = false, otherDialogOpen: Boolean = false) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var lastCheck by rememberSaveable { mutableStateOf(0L) }
    var checking by remember { mutableStateOf(false) }
    var update by rememberSaveable(stateSaver = AvailableUpdateSaver) { mutableStateOf(null) }
    var dismissed by rememberSaveable { mutableStateOf(false) }
    val checkIfDue by rememberUpdatedState {
        val now = System.currentTimeMillis()
        if (!firstLaunch && !checking && now - lastCheck !in 0 until UPDATE_CHECK_INTERVAL_MS) {
            checking = true
            scope.launch {
                val result = withContext(Dispatchers.IO) { checkForAvailableUpdate(installedVersionName(context)) }
                checking = false
                if (result is UpdateCheckResult.UpdateAvailable || result is UpdateCheckResult.UpToDate) lastCheck = now
                // Prozor koji je već otvoren (možda usred preuzimanja) ostaje kakav jeste.
                if (result is UpdateCheckResult.UpdateAvailable && (update == null || dismissed)) {
                    update = result.update
                    dismissed = false
                }
            }
        }
    }
    DisposableEffect(lifecycleOwner, firstLaunch) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) checkIfDue() }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val available = update
    if (available == null || dismissed || otherDialogOpen) return
    // Zapamćena ponuda može da preživi samu instalaciju te verzije.
    if (!isNewerVersion(available.version, remember { installedVersionName(context) })) return
    UpdatePromptDialog(update = available, onDismiss = { dismissed = true })
}

/** „Stigla je verzija X“: izmene iz release-a, pa preuzimanje u pregledaču. */
@Composable
internal fun UpdatePromptDialog(update: AvailableUpdate, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var opened by remember { mutableStateOf<Boolean?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(updatePromptTitle(update)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Sada imaš ${installedVersionName(context)}. Podaci ostaju, ažuriranje samo menja aplikaciju.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                if (update.notes.isNotBlank()) {
                    Text(text = update.notes, style = MaterialTheme.typography.bodyMedium)
                }
                opened?.let { ok ->
                    Text(
                        text = if (ok) UPDATE_DOWNLOAD_TEXT else UPDATE_NO_BROWSER_TEXT,
                        color = if (ok) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { opened = openUpdateDownload(context, update) }) { Text(UPDATE_PROMPT_CONFIRM) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(UPDATE_PROMPT_LATER) } }
    )
}

/**
 * Ručna provera nove verzije (dugme u podešavanjima): [check] pita GitHub, a ako nađe novu
 * verziju, [rememberUpdateCheck] sam otvara isti prozor kao pri pokretanju. Verzija se ne piše na
 * dugmetu nego u [status] posle provere.
 */
@Stable
internal class UpdateCheck(private val context: Context, private val scope: CoroutineScope) {
    var checking by mutableStateOf(false)
        private set
    var status by mutableStateOf<String?>(null)
        private set
    var update by mutableStateOf<AvailableUpdate?>(null)

    val label: String get() = if (checking) "Proveravam..." else UPDATE_CHECK_LABEL

    fun check() {
        if (checking) return
        checking = true
        status = null
        scope.launch {
            val current = installedVersionName(context)
            val result = withContext(Dispatchers.IO) { checkForAvailableUpdate(current) }
            checking = false
            when (result) {
                is UpdateCheckResult.UpdateAvailable -> update = result.update
                is UpdateCheckResult.UpToDate -> status = "Imaš najnoviju verziju ($current)."
                is UpdateCheckResult.Failed -> status = UPDATE_CHECK_FAILED_TEXT
            }
        }
    }
}

@Composable
internal fun rememberUpdateCheck(): UpdateCheck {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updateCheck = remember { UpdateCheck(context.applicationContext, scope) }
    updateCheck.update?.let { UpdatePromptDialog(update = it, onDismiss = { updateCheck.update = null }) }
    return updateCheck
}

/** Dugme „Proveri ažuriranje“ sa porukom ispod posle provere. */
@Composable
internal fun UpdateCheckButton(modifier: Modifier = Modifier) {
    val updateCheck = rememberUpdateCheck()
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedButton(onClick = updateCheck::check, modifier = Modifier.fillMaxWidth()) {
            Text(updateCheck.label)
        }
        updateCheck.status?.let {
            Text(text = it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}
