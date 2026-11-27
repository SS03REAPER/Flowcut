package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.RocketLaunch
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.audio.StudioAudioManager
import com.example.data.AiStudioAssistantRepository
import com.example.data.SessionRepository
import com.example.data.StudioPreferencesStore
import com.example.security.configureAppCheck
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.attemptAutoSignIn
import kotlinx.coroutines.launch
import com.example.ui.auth.authStateFlow
import com.example.ui.auth.signOut
import com.example.ui.screens.DistributeScreen
import com.example.ui.screens.SessionsMixScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StudioCaptureScreen
import com.example.ui.theme.FlowCutTheme
import com.example.ui.theme.RecordCoral
import com.example.ui.theme.SignalCyan
import com.example.viewmodel.StudioViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

const val ROUTE_CAPTURE = "capture"
const val ROUTE_MIX = "mix"
const val ROUTE_DISTRIBUTE = "distribute"
const val ROUTE_SETTINGS = "settings"

private data class StudioNavTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private val studioTabs = listOf(
    StudioNavTab(ROUTE_CAPTURE, "Studio", Icons.Rounded.Mic, Icons.Outlined.Mic),
    StudioNavTab(ROUTE_MIX, "Mix & AI", Icons.Rounded.GraphicEq, Icons.Outlined.GraphicEq),
    StudioNavTab(ROUTE_DISTRIBUTE, "Distribute", Icons.Rounded.RocketLaunch, Icons.Outlined.RocketLaunch),
    StudioNavTab(ROUTE_SETTINGS, "Settings", Icons.Rounded.Settings, Icons.Outlined.Settings)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent BEFORE UI or ViewModels
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            FlowCutTheme {
                AppNavigation()
            }
        }
    }
}

@Composable
fun AppNavigation() {
    val auth = Firebase.auth
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)

    LaunchedEffect(Unit) {
        if (auth.currentUser == null) {
            attemptAutoSignIn(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = {},
                onUnauthenticated = {},
                scope = scope
            )
        }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = {})
    } else {
        val uid = user.uid
        key(uid) {
            FlowCutStudioRoot(
                currentUserId = uid,
                userDisplayName = user.displayName ?: "Studio Artist",
                userEmail = user.email,
                onSignOut = {
                    signOut(credentialManager, scope)
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlowCutStudioRoot(
    currentUserId: String,
    userDisplayName: String,
    userEmail: String?,
    onSignOut: () -> Unit
) {
    val viewModel: StudioViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                StudioViewModel(
                    sessionRepository = SessionRepository(app),
                    aiRepository = AiStudioAssistantRepository(),
                    preferencesStore = StudioPreferencesStore(app),
                    audioManager = StudioAudioManager(app),
                    currentUserId = currentUserId,
                    defaultDisplayName = userDisplayName
                )
            }
        }
    )

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: ROUTE_CAPTURE
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()

    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val meterState by viewModel.meterState.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val profile by viewModel.profileState.collectAsStateWithLifecycle()
    val sessionsState by viewModel.sessionsState.collectAsStateWithLifecycle()
    val releasesState by viewModel.releasesState.collectAsStateWithLifecycle()
    val recoveredRecordings by viewModel.recoveredRecordings.collectAsStateWithLifecycle()
    val editableSession by viewModel.editableSession.collectAsStateWithLifecycle()
    val selectedTelemetry by viewModel.selectedTelemetry.collectAsStateWithLifecycle()
    val aiTaskState by viewModel.aiTaskState.collectAsStateWithLifecycle()
    val exportTaskState by viewModel.exportTaskState.collectAsStateWithLifecycle()
    val bypassDsp by viewModel.bypassDsp.collectAsStateWithLifecycle()
    val isImportingBeat by viewModel.isImportingBeat.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.uiMessages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.openMixTabTrigger.collect {
            navController.navigate(ROUTE_MIX) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    val navigateToTab: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 700.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Row {
                            Text(
                                text = "FlowCut",
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                color = if (meterState.isRecording) RecordCoral.copy(alpha = 0.18f) else SignalCyan.copy(alpha = 0.14f),
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text(
                                    text = if (meterState.isRecording) "REC LIVE" else "STUDIO",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (meterState.isRecording) RecordCoral else SignalCyan,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            },
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp
                    ) {
                        studioTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = SignalCyan,
                                    selectedTextColor = SignalCyan,
                                    indicatorColor = SignalCyan.copy(alpha = 0.15f)
                                ),
                                modifier = Modifier.testTag("nav_${tab.route}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        studioTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateToTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag("rail_${tab.route}")
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = ROUTE_CAPTURE,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(ROUTE_CAPTURE) {
                        StudioCaptureScreen(
                            preferences = preferences,
                            activeBeat = viewModel.activeBeat(preferences),
                            meterState = meterState,
                            recoveredRecordings = recoveredRecordings,
                            isImportingBeat = isImportingBeat,
                            onSelectBeat = viewModel::selectBeat,
                            onToggleAudition = viewModel::toggleBeatAudition,
                            onImportBeatUri = viewModel::importLocalBeat,
                            onSetRoutingMode = viewModel::setRoutingMode,
                            onSetBufferMode = viewModel::setBufferMode,
                            onToggleHardwareProcessing = viewModel::setHardwareProcessing,
                            onStartRecording = viewModel::startRecording,
                            onTogglePauseRecording = viewModel::togglePauseRecording,
                            onStopRecording = viewModel::stopRecording,
                            onRecoverRecording = viewModel::recoverInterruptedRecording,
                            onDiscardRecovered = viewModel::discardRecoveredRecording
                        )
                    }

                    composable(ROUTE_MIX) {
                        SessionsMixScreen(
                            sessionsState = sessionsState,
                            selectedSession = editableSession,
                            selectedTelemetry = selectedTelemetry,
                            playbackState = playbackState,
                            bypassDsp = bypassDsp,
                            aiTaskState = aiTaskState,
                            exportTaskState = exportTaskState,
                            hasLocalAudio = viewModel::hasLocalAudioForSession,
                            onSelectSession = viewModel::selectSession,
                            onUpdateSession = viewModel::updateEditableSession,
                            onTogglePlayback = viewModel::togglePlayback,
                            onSeekPlayback = viewModel::seekPlayback,
                            onToggleBypassDsp = viewModel::toggleBypassDsp,
                            onSaveMix = viewModel::saveMixSettings,
                            onRunAiCleanup = viewModel::runAiCleanupAndMastering,
                            onExportMaster = viewModel::exportMaster,
                            onDeleteSession = viewModel::deleteSession,
                            onGoToRecord = { navigateToTab(ROUTE_CAPTURE) }
                        )
                    }

                    composable(ROUTE_DISTRIBUTE) {
                        DistributeScreen(
                            sessionsState = sessionsState,
                            releasesState = releasesState,
                            selectedSession = editableSession,
                            defaultArtistName = profile?.artistAlias ?: userDisplayName,
                            aiTaskState = aiTaskState,
                            exportTaskState = exportTaskState,
                            onSelectSession = viewModel::selectSession,
                            onExportAndShare = viewModel::exportMaster,
                            onSaveReleaseDraft = viewModel::saveDistributionRelease,
                            onNotifyMessage = { msg ->
                                uiScope.launch { snackbarHostState.showSnackbar(msg) }
                            }
                        )
                    }

                    composable(ROUTE_SETTINGS) {
                        SettingsScreen(
                            userEmail = userEmail,
                            profile = profile,
                            preferences = preferences,
                            onSaveProfile = viewModel::updateArtistProfile,
                            onToggleHardwareProcessing = viewModel::setHardwareProcessing,
                            onSignOut = {
                                viewModel.stopRecording()
                                onSignOut()
                            }
                        )
                    }
                }
            }
        }
    }
}
