
package com.example.thermovigil

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.lifecycleScope
import com.example.thermovigil.ui.theme.ThermoVigilTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val Context.dataStore by preferencesDataStore(
    name = "thermovigil_settings"
)

data class AppSettings(
    val location: String = "",
    val locationDetail: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val threshold: Float = 3f,
    val forecastHours: Int = 72,
    val dayAlerts: Boolean = true,
    val nightAlerts: Boolean = true,
    val monitoringEnabled: Boolean = true,
    val openMeteo: Boolean = true,
    val arome: Boolean = false,
    val arpege: Boolean = false,
    val metNorway: Boolean = false
)

class SettingsRepository(context: Context) {

    private val dataStore = context.dataStore

    private object Keys {
        val location = stringPreferencesKey("location")
        val locationDetail = stringPreferencesKey("location_detail")
        val latitude = doublePreferencesKey("latitude")
        val longitude = doublePreferencesKey("longitude")
        val threshold = floatPreferencesKey("threshold")
        val forecastHours = intPreferencesKey("forecast_hours")
        val dayAlerts = booleanPreferencesKey("day_alerts")
        val nightAlerts = booleanPreferencesKey("night_alerts")
        val monitoringEnabled = booleanPreferencesKey("monitoring_enabled")
        val openMeteo = booleanPreferencesKey("open_meteo")
        val arome = booleanPreferencesKey("arome")
        val arpege = booleanPreferencesKey("arpege")
        val metNorway = booleanPreferencesKey("met_norway")
    }

    val settings: Flow<AppSettings> = dataStore.data.map { preferences ->
        AppSettings(
            location = preferences[Keys.location] ?: "",
            locationDetail = preferences[Keys.locationDetail] ?: "",
            latitude = preferences[Keys.latitude],
            longitude = preferences[Keys.longitude],
            threshold = preferences[Keys.threshold] ?: 3f,
            forecastHours = preferences[Keys.forecastHours] ?: 72,
            dayAlerts = preferences[Keys.dayAlerts] ?: true,
            nightAlerts = preferences[Keys.nightAlerts] ?: true,
            monitoringEnabled = preferences[Keys.monitoringEnabled] ?: true,
            openMeteo = preferences[Keys.openMeteo] ?: true,
            arome = preferences[Keys.arome] ?: false,
            arpege = preferences[Keys.arpege] ?: false,
            metNorway = preferences[Keys.metNorway] ?: false
        )
    }

    suspend fun save(settings: AppSettings) {
        dataStore.edit { preferences ->
            preferences[Keys.location] = settings.location
            preferences[Keys.locationDetail] = settings.locationDetail

            settings.latitude?.let {
                preferences[Keys.latitude] = it
            } ?: preferences.remove(Keys.latitude)

            settings.longitude?.let {
                preferences[Keys.longitude] = it
            } ?: preferences.remove(Keys.longitude)

            preferences[Keys.threshold] = settings.threshold
            preferences[Keys.forecastHours] = settings.forecastHours
            preferences[Keys.dayAlerts] = settings.dayAlerts
            preferences[Keys.nightAlerts] = settings.nightAlerts
            preferences[Keys.monitoringEnabled] = settings.monitoringEnabled
            preferences[Keys.openMeteo] = settings.openMeteo
            preferences[Keys.arome] = settings.arome
            preferences[Keys.arpege] = settings.arpege
            preferences[Keys.metNorway] = settings.metNorway
        }
    }
}

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Le canal doit exister avant le premier envoi de notification.
        NotificationHelper.createNotificationChannel(this)

        // Android 13 (API 33) et versions ultérieures exigent
        // une autorisation explicite pour les notifications.
        val notificationPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            // L'application reste utilisable même si l'autorisation est refusée.
        }

        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(
                Manifest.permission.POST_NOTIFICATIONS
            )
        }

        val repository = SettingsRepository(applicationContext)

        lifecycleScope.launch {
            val settings = repository.settings.first()

            Log.i(
                "ThermoVigil",
                "Démarrage : surveillance=${settings.monitoringEnabled}"
            )

            if (settings.monitoringEnabled) {
                WeatherWorkScheduler.enqueuePeriodic(this@MainActivity)
                WeatherWorkScheduler.runNow(this@MainActivity)
            } else {
                WeatherWorkScheduler.cancel(this@MainActivity)
            }
        }

        setContent {
            ThermoVigilTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    SettingsScreen(
                        repository = repository,
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(
    repository: SettingsRepository,
    modifier: Modifier = Modifier
) {
    val storedSettings by repository.settings.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var location by rememberSaveable { mutableStateOf("") }

    var selectedLocation by remember {
        mutableStateOf<LocationResult?>(null)
    }

    var searchResults by remember {
        mutableStateOf<List<LocationResult>>(emptyList())
    }

    var isSearching by remember { mutableStateOf(false) }
    var searchAttempted by remember { mutableStateOf(false) }

    var threshold by rememberSaveable { mutableFloatStateOf(3f) }
    var forecastHours by rememberSaveable { mutableIntStateOf(72) }

    var dayAlerts by rememberSaveable { mutableStateOf(true) }
    var nightAlerts by rememberSaveable { mutableStateOf(true) }
    var monitoringEnabled by rememberSaveable { mutableStateOf(true) }

    var openMeteo by rememberSaveable { mutableStateOf(true) }
    var arome by rememberSaveable { mutableStateOf(false) }
    var arpege by rememberSaveable { mutableStateOf(false) }

    var saveMessage by remember { mutableStateOf("") }

    LaunchedEffect(storedSettings) {
        storedSettings?.let { settings ->
            location = settings.location
            threshold = settings.threshold
            forecastHours = settings.forecastHours
            dayAlerts = settings.dayAlerts
            nightAlerts = settings.nightAlerts
            monitoringEnabled = settings.monitoringEnabled
            openMeteo = settings.openMeteo
            arome = settings.arome
            arpege = settings.arpege

            selectedLocation =
                if (settings.latitude != null && settings.longitude != null) {
                    LocationResult(
                        name = settings.location,
                        detail = settings.locationDetail,
                        latitude = settings.latitude,
                        longitude = settings.longitude
                    )
                } else {
                    null
                }
        }
    }

    // Recherche automatique avec un délai après la saisie.
    LaunchedEffect(location, selectedLocation) {
        val query = location.trim()

        if (selectedLocation != null || query.length < 2) {
            searchResults = emptyList()
            isSearching = false
            return@LaunchedEffect
        }

        delay(400)

        isSearching = true
        searchAttempted = true

        try {
            val results = GeocodingRepository.search(query)

            if (selectedLocation == null && location.trim() == query) {
                searchResults = results
            }
        } finally {
            isSearching = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "ThermoVigil",
            style = MaterialTheme.typography.headlineMedium
        )

        Text(
            text = "Configuration de la surveillance météo",
            style = MaterialTheme.typography.bodyMedium
        )

        // Surveillance et localisation
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    "Surveillance",
                    style = MaterialTheme.typography.titleLarge
                )

                SettingSwitch("Activer la surveillance", monitoringEnabled) {
                    monitoringEnabled = it
                    saveMessage = ""
                }

                OutlinedTextField(
                    value = location,
                    onValueChange = {
                        location = it
                        selectedLocation = null
                        searchResults = emptyList()
                        searchAttempted = false
                        saveMessage = ""
                    },
                    label = { Text("Ville ou commune") },
                    placeholder = { Text("Ex. : Auterive") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                selectedLocation?.let { selected ->
                    Text(
                        text = "Commune sélectionnée : ${selected.name}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = selected.detail,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                if (isSearching) {
                    Text("Recherche en cours…")
                }

                if (searchResults.isNotEmpty()) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column {
                            searchResults.forEach { result ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            location = result.name
                                            selectedLocation = result
                                            searchResults = emptyList()
                                            searchAttempted = false
                                        }
                                        .padding(12.dp)
                                ) {
                                    Text(
                                        result.name,
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                    Text(
                                        result.detail,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }

                if (
                    searchAttempted &&
                    !isSearching &&
                    searchResults.isEmpty() &&
                    selectedLocation == null &&
                    location.trim().length >= 2
                ) {
                    Text(
                        "Aucun résultat trouvé ou services de géocodage indisponibles.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        // Température
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    "Température",
                    style = MaterialTheme.typography.titleLarge
                )

                Text("Seuil d'alerte : ${threshold.toInt()} °C")

                Slider(
                    value = threshold,
                    onValueChange = {
                        threshold = it
                        saveMessage = ""
                    },
                    valueRange = -10f..10f,
                    steps = 19
                )

                Text(
                    "Une notification sera déclenchée si la température minimale prévue passe sous ce seuil.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        // Périodes surveillées
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    "Périodes surveillées",
                    style = MaterialTheme.typography.titleLarge
                )

                SettingSwitch("Alertes de jour", dayAlerts) {
                    dayAlerts = it
                    saveMessage = ""
                }

                SettingSwitch("Alertes de nuit", nightAlerts) {
                    nightAlerts = it
                    saveMessage = ""
                }
            }
        }

        // Horizon des prévisions
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    "Horizon des prévisions",
                    style = MaterialTheme.typography.titleLarge
                )

                listOf(24, 48, 72).forEach { hours ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = forecastHours == hours,
                            onClick = {
                                forecastHours = hours
                                saveMessage = ""
                            }
                        )
                        Text("$hours heures")
                    }
                }
            }
        }

        // Sources météorologiques
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    "Sources météorologiques",
                    style = MaterialTheme.typography.titleLarge
                )

                Text(
                    "Sélection des modèles utilisés pour les prévisions de température.",
                    style = MaterialTheme.typography.bodySmall
                )

                SettingCheck("Open-Meteo", openMeteo) {
                    openMeteo = it
                    saveMessage = ""
                }

                SettingCheck("Météo-France AROME", arome) {
                    arome = it
                    saveMessage = ""
                }

                SettingCheck("Météo-France ARPEGE", arpege) {
                    arpege = it
                    saveMessage = ""
                }
            }
        }

        // Enregistrement
        Button(
            onClick = {
                if (location.isNotBlank() && selectedLocation == null) {
                    saveMessage = "Sélectionne une commune dans les résultats."
                } else if (!openMeteo && !arome && !arpege) {
                    saveMessage = "Sélectionne au moins une source météo."
                } else {
                    val settings = AppSettings(
                        location = selectedLocation?.name ?: "",
                        locationDetail = selectedLocation?.detail ?: "",
                        latitude = selectedLocation?.latitude,
                        longitude = selectedLocation?.longitude,
                        threshold = threshold,
                        forecastHours = forecastHours,
                        dayAlerts = dayAlerts,
                        nightAlerts = nightAlerts,
                        monitoringEnabled = monitoringEnabled,
                        openMeteo = openMeteo,
                        arome = arome,
                        arpege = arpege,
                        metNorway = storedSettings?.metNorway ?: false
                    )

                    scope.launch {
                        try {
                            repository.save(settings)

                            NotificationHelper.resetSentAlerts(context)

                            if (settings.monitoringEnabled) {
                                WeatherWorkScheduler.enqueuePeriodic(context)
                                WeatherWorkScheduler.runNow(context)
                                saveMessage =
                                    "Configuration enregistrée. Vérification météo lancée."
                            } else {
                                WeatherWorkScheduler.cancel(context)
                                saveMessage =
                                    "Configuration enregistrée. Surveillance désactivée."
                            }
                        } catch (e: Exception) {
                            saveMessage = "Erreur lors de l'enregistrement."
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Enregistrer la configuration")
        }

        if (saveMessage.isNotEmpty()) {
            Text(
                text = saveMessage,
                color = if (
                    saveMessage.startsWith("Erreur") ||
                    saveMessage.startsWith("Sélectionne")
                ) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                }
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun SettingSwitch(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun SettingCheck(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
        Text(label)
    }
}
