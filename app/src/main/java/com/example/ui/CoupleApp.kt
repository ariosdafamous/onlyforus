package com.example.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.R
import com.example.data.CoupleAiRepository
import com.example.data.CoupleDataInventory
import com.example.data.CoupleNotificationHelper
import com.example.data.GameDoc
import com.example.data.GameStatus
import com.example.data.MoodType
import com.example.data.Partner
import com.example.ui.components.LocalPartnerAvatarKeys
import com.example.data.SyncStatus
import com.example.data.WishlistItemDoc
import com.example.data.gigachat.GigaChatKeyStore
import com.example.data.yandex.YandexSessionStore
import com.example.ui.auth.CoupleSetupScreen
import com.example.ui.auth.OnboardingPairDiscoveryLoadingScreen
import com.example.ui.auth.OnboardingPairDiscoveryScreen
import com.example.ui.components.AddGameSheet
import com.example.ui.components.AddIdeaSheet
import com.example.ui.components.AddMemorySheet
import com.example.ui.components.AddNoteSheet
import com.example.ui.components.AddSpecialDateSheet
import com.example.ui.components.AddWishlistItemSheet
import com.example.ui.components.AiGamesSheet
import com.example.ui.components.AiIdeasSheet
import com.example.ui.components.AppSettingsSheet
import com.example.ui.components.AuthorSwitchSheet
import com.example.ui.components.CompleteGameDialog
import com.example.ui.components.HelpPingSheet
import com.example.ui.components.InvitePartnerSheet
import com.example.ui.components.MoodPickerSheet
import com.example.ui.components.PairSettingsSheet
import com.example.ui.components.SimpleDatePickerDialog
import com.example.ui.components.TransferOldDataSheet
import com.example.ui.screens.DatesMemoriesScreen
import com.example.ui.screens.GamesScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.IdeasScreen
import com.example.ui.screens.NotesScreen
import com.example.ui.theme.ThemeStyle

private enum class ProfileSheetPage {
    AUTHOR,
    PAIR,
    INVITE,
    TRANSFER,
    APP,
}

private data class NavDestination(
    val tab: AppTab,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
)

private val Destinations = listOf(
    NavDestination(AppTab.HOME, R.string.nav_home, Icons.Rounded.Favorite, Icons.Outlined.FavoriteBorder, "nav_home"),
    NavDestination(AppTab.NOTES, R.string.nav_notes, Icons.Rounded.EditNote, Icons.Outlined.EditNote, "nav_notes"),
    NavDestination(AppTab.IDEAS, R.string.nav_ideas, Icons.Rounded.AutoAwesome, Icons.Outlined.AutoAwesome, "nav_ideas"),
    NavDestination(AppTab.GAMES, R.string.nav_games, Icons.Rounded.SportsEsports, Icons.Outlined.SportsEsports, "nav_games"),
    NavDestination(AppTab.DATES, R.string.nav_dates, Icons.Rounded.CalendarMonth, Icons.Outlined.CalendarMonth, "nav_dates"),
)

@Composable
fun CoupleApp(
    viewModel: CoupleViewModel,
    sessionStore: YandexSessionStore,
    themeStyle: ThemeStyle,
    onThemeStyleChange: (ThemeStyle) -> Unit,
    onSignOut: () -> Unit,
    onCheckUpdates: () -> Unit,
) {
    val screenState by viewModel.screenState.collectAsStateWithLifecycle()
    val syncStatus by viewModel.syncStatus.collectAsStateWithLifecycle()
    val localDataInventory by viewModel.localDataInventory.collectAsStateWithLifecycle()
    val onboardingDiscovery by viewModel.onboardingPairDiscoveryState.collectAsStateWithLifecycle()
    val needsSetup = screenState is CoupleScreenState.NeedsSetup
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(viewModel, needsSetup) {
        if (needsSetup) {
            viewModel.startOnboardingPairDiscovery()
        }
    }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onAppForegrounded()
                Lifecycle.Event.ON_STOP -> viewModel.onAppBackgrounded()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onAppBackgrounded()
        }
    }
    val cancelAndSignOut = {
        viewModel.cancelBackgroundSync()
        onSignOut()
    }

    when (val state = screenState) {
        is CoupleScreenState.Loading -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Загружаем вашу пару…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        is CoupleScreenState.NeedsSetup -> {
            when {
                onboardingDiscovery.isInitialSearchPending -> {
                    OnboardingPairDiscoveryLoadingScreen()
                }

                onboardingDiscovery.shouldShowPrompt -> {
                    OnboardingPairDiscoveryScreen(
                        pairs = onboardingDiscovery.availablePairs,
                        isBusy = state.isBusy,
                        errorMessage = state.errorMessage,
                        onJoin = { pair, role ->
                            viewModel.joinCoupleSpace(pair.code, role, pair.folderPath)
                        },
                        onNotNow = viewModel::dismissOnboardingPairPrompt,
                        warningMessage = onboardingDiscovery.warningMessage,
                        onRetry = viewModel::retryOnboardingPairDiscovery,
                    )
                }

                else -> {
                    CoupleSetupScreen(
                        isBusy = state.isBusy,
                        defaultFolderPath = viewModel.defaultFolderPath,
                        errorMessage = state.errorMessage,
                        onCreateCouple = viewModel::createCoupleSpace,
                        onConfirmCreateCouple = viewModel::confirmCreateCoupleSpace,
                        onJoinCouple = viewModel::joinCoupleSpace,
                        onSignOut = cancelAndSignOut,
                        discoveryErrorMessage = onboardingDiscovery.errorMessage,
                        discoveryWarningMessage = onboardingDiscovery.warningMessage,
                        onRetryDiscovery = viewModel::retryOnboardingPairDiscovery,
                        hasDiscoveredPairs = onboardingDiscovery.availablePairs.isNotEmpty(),
                    )
                }
            }
        }

        is CoupleScreenState.Error -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Не удалось загрузить данные",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = cancelAndSignOut) {
                        Text("Выйти и попробовать снова")
                    }
                }
            }
        }

        is CoupleScreenState.Ready -> {
            CompositionLocalProvider(
                LocalPartnerAvatarKeys provides mapOf(
                    Partner.LYOVA to state.data.couple.lyovaAvatarKey,
                    Partner.ULYASHA to state.data.couple.ulyashaAvatarKey,
                ),
            ) {
                CoupleReadyScaffold(
                    uiState = state.data,
                    localDataInventory = localDataInventory,
                    syncStatus = syncStatus,
                    viewModel = viewModel,
                    sessionStore = sessionStore,
                    themeStyle = themeStyle,
                    onThemeStyleChange = onThemeStyleChange,
                    onSignOut = cancelAndSignOut,
                    onCheckUpdates = onCheckUpdates,
                )
            }
        }
    }
}

@Composable
private fun CoupleReadyScaffold(
    uiState: CoupleUiState,
    localDataInventory: CoupleDataInventory?,
    syncStatus: SyncStatus,
    viewModel: CoupleViewModel,
    sessionStore: YandexSessionStore,
    themeStyle: ThemeStyle,
    onThemeStyleChange: (ThemeStyle) -> Unit,
    onSignOut: () -> Unit,
    onCheckUpdates: () -> Unit,
) {
    var currentTab by remember { mutableStateOf(AppTab.HOME) }
    var activeProfileSheet by remember { mutableStateOf<ProfileSheetPage?>(null) }
    var showStartDatePicker by remember { mutableStateOf(false) }
    var moodEditingPartner by remember { mutableStateOf<Partner?>(null) }
    var showAddNoteSheet by remember { mutableStateOf(false) }
    var showAddIdeaSheet by remember { mutableStateOf(false) }
    var showAddWishlistSheet by remember { mutableStateOf(false) }
    var wishlistToEdit by remember { mutableStateOf<WishlistItemDoc?>(null) }
    var showAiIdeasSheet by remember { mutableStateOf(false) }
    var showAddGameSheet by remember { mutableStateOf(false) }
    var showAiGamesSheet by remember { mutableStateOf(false) }
    var gameToCompleteOrEdit by remember { mutableStateOf<GameDoc?>(null) }
    var showAddDateSheet by remember { mutableStateOf(false) }
    var showAddMemorySheet by remember { mutableStateOf(false) }
    var showHelpPingSheet by remember { mutableStateOf(false) }
    val transferOldDataState by viewModel.transferOldDataState.collectAsStateWithLifecycle()
    val pairConnectionState by viewModel.pairConnectionState.collectAsStateWithLifecycle()
    val joinPairState by viewModel.joinPairState.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val homePhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
        onResult = { uri -> if (uri != null) viewModel.setHomePhoto(uri) },
    )
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { },
    )
    var askedNotifOnce by remember { mutableStateOf(false) }
    LaunchedEffect(uiState.activePartner) {
        if (uiState.activePartner == Partner.LYOVA &&
            !askedNotifOnce &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !CoupleNotificationHelper.hasNotificationPermission(context)
        ) {
            askedNotifOnce = true
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    LaunchedEffect(uiState.activePartner, uiState.couple.helpPingAt, uiState.couple.helpPingSeenAt) {
        if (uiState.activePartner == Partner.LYOVA &&
            uiState.couple.helpPingAt > 0L &&
            uiState.couple.helpPingAt > uiState.couple.helpPingSeenAt
        ) {
            CoupleNotificationHelper.maybeShowHelpPingNotification(
                context = context,
                pingAt = uiState.couple.helpPingAt,
                message = uiState.couple.helpPingMessage,
                errorDetails = uiState.couple.helpPingError,
            )
        }
    }
    LaunchedEffect(activeProfileSheet, uiState.coupleId) {
        if (activeProfileSheet == ProfileSheetPage.PAIR && uiState.coupleId.isNotBlank()) {
            viewModel.checkPairConnection()
        }
    }

    val gigaChatKeyStore = remember(context) { GigaChatKeyStore(context.applicationContext) }
    val aiViewModel: CoupleAiViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                CoupleAiViewModel(
                    aiRepository = CoupleAiRepository(
                        authKeyProvider = { gigaChatKeyStore.getAuthKey() },
                    ),
                    gigaChatKeyStore = gigaChatKeyStore,
                )
            }
        },
    )
    val noteDraftState by aiViewModel.noteDraftState.collectAsStateWithLifecycle()
    val dailyQuestionState by aiViewModel.dailyQuestionState.collectAsStateWithLifecycle()
    val aiIdeasState by aiViewModel.ideasState.collectAsStateWithLifecycle()
    val aiGamesState by aiViewModel.gamesState.collectAsStateWithLifecycle()
    val gigaChatConfigState by aiViewModel.gigaChatConfigState.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(viewModel) {
        viewModel.toastEvents.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    BackHandler(enabled = currentTab != AppTab.HOME) {
        currentTab = AppTab.HOME
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        tonalElevation = 2.dp,
                    ) {
                        Destinations.forEach { dest ->
                            val selected = currentTab == dest.tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = dest.tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes),
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.testTag),
                            )
                        }
                    }
                }
            },
            floatingActionButton = {
                if (currentTab != AppTab.HOME) {
                    FloatingActionButton(
                        onClick = {
                            when (currentTab) {
                                AppTab.NOTES -> showAddNoteSheet = true
                                AppTab.IDEAS -> {
                                    if (uiState.ideasSubTab == IdeasSubTab.WISHLIST) {
                                        showAddWishlistSheet = true
                                    } else {
                                        showAddIdeaSheet = true
                                    }
                                }
                                AppTab.GAMES -> showAddGameSheet = true
                                AppTab.DATES -> {
                                    if (uiState.datesSubTab == DatesSubTab.EVENTS) {
                                        showAddDateSheet = true
                                    } else {
                                        showAddMemorySheet = true
                                    }
                                }
                                AppTab.HOME -> Unit
                            }
                        },
                        shape = CircleShape,
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.testTag("main_fab"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.cd_add),
                        )
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxHeight(),
                    ) {
                        Destinations.forEach { dest ->
                            val selected = currentTab == dest.tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = dest.tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes),
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.testTag),
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    AnimatedContent(
                        targetState = currentTab,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "tab_content",
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 680.dp),
                    ) { tab ->
                        when (tab) {
                            AppTab.HOME -> HomeScreen(
                                uiState = uiState,
                                dailyQuestionState = dailyQuestionState,
                                syncStatus = syncStatus,
                                onSyncClick = viewModel::syncNow,
                                onAskDailyQuestion = {
                                    aiViewModel.loadDailyQuestion(
                                        lyovaMood = MoodType.fromStored(uiState.couple.lyovaMood),
                                        ulyashaMood = MoodType.fromStored(uiState.couple.ulyashaMood),
                                    )
                                },
                                onSwitchProfileClick = { activeProfileSheet = ProfileSheetPage.AUTHOR },
                                onPickStartDateClick = { showStartDatePicker = true },
                                onMoodClick = { moodEditingPartner = it },
                                onSendHugClick = { viewModel.sendHug() },
                                onOpenNotes = { currentTab = AppTab.NOTES },
                                onWriteNoteClick = {
                                    currentTab = AppTab.NOTES
                                    showAddNoteSheet = true
                                },
                                onOpenWishlist = {
                                    viewModel.setIdeasSubTab(IdeasSubTab.WISHLIST)
                                    currentTab = AppTab.IDEAS
                                },
                                onOpenGames = { currentTab = AppTab.GAMES },
                                onOpenDates = { currentTab = AppTab.DATES },
                                onAddDateClick = {
                                    currentTab = AppTab.DATES
                                    viewModel.setDatesSubTab(DatesSubTab.EVENTS)
                                    showAddDateSheet = true
                                },
                                onHelpPingClick = { showHelpPingSheet = true },
                                onDismissHelpPing = viewModel::dismissHelpPing,
                                onPickHomePhoto = { homePhotoPicker.launch("image/*") },
                                onDeleteHomePhoto = { viewModel.setHomePhoto(null) },
                            )

                            AppTab.NOTES -> NotesScreen(
                                uiState = uiState,
                                onSwitchProfileClick = { activeProfileSheet = ProfileSheetPage.AUTHOR },
                                onSelectFilter = viewModel::setNoteFilter,
                                onAddNoteClick = { showAddNoteSheet = true },
                                onToggleFavorite = viewModel::toggleNoteFavorite,
                                onDeleteNote = viewModel::deleteNote,
                            )

                            AppTab.IDEAS -> IdeasScreen(
                                uiState = uiState,
                                onSwitchProfileClick = { activeProfileSheet = ProfileSheetPage.AUTHOR },
                                onSelectSubTab = viewModel::setIdeasSubTab,
                                onSelectWishlistOwner = viewModel::setWishlistOwner,
                                onAddWishlistClick = { showAddWishlistSheet = true },
                                onEditWishlistItem = {
                                    wishlistToEdit = it
                                    showAddWishlistSheet = true
                                },
                                onToggleWishlistPurchased = viewModel::toggleWishlistPurchased,
                                onDeleteWishlistItem = viewModel::deleteWishlistItem,
                                onSelectCategory = viewModel::setIdeaFilter,
                                onAddIdeaClick = { showAddIdeaSheet = true },
                                onOpenAiIdeas = { showAiIdeasSheet = true },
                                onLoadStarterPack = viewModel::loadStarterIdeas,
                                onLoadIntimatePack = viewModel::loadIntimateIdeas,
                                onPickRandomIdea = viewModel::pickRandomIdea,
                                onDismissSpotlight = viewModel::clearSpotlightIdea,
                                onToggleDone = viewModel::toggleIdeaDone,
                                onToggleFavorite = viewModel::toggleIdeaFavorite,
                                onDeleteIdea = viewModel::deleteIdea,
                            )

                            AppTab.GAMES -> GamesScreen(
                                uiState = uiState,
                                onSwitchProfileClick = { activeProfileSheet = ProfileSheetPage.AUTHOR },
                                onSelectStatus = viewModel::setGamesStatusFilter,
                                onToggleCoopOnly = viewModel::toggleGamesCoopOnly,
                                onAddGameClick = { showAddGameSheet = true },
                                onOpenAiGames = { showAiGamesSheet = true },
                                onPickRandomGame = viewModel::pickRandomGame,
                                onDismissSpotlight = viewModel::clearSpotlightGame,
                                onCompleteOrEditGame = { gameToCompleteOrEdit = it },
                                onMoveBackToWishlist = { game ->
                                    viewModel.markGameStatus(game.id, GameStatus.WANT_TO_PLAY, 0, game.review)
                                },
                                onDeleteGame = viewModel::deleteGame,
                            )

                            AppTab.DATES -> DatesMemoriesScreen(
                                uiState = uiState,
                                onSwitchProfileClick = { activeProfileSheet = ProfileSheetPage.AUTHOR },
                                onSelectSubTab = viewModel::setDatesSubTab,
                                onAddDateClick = { showAddDateSheet = true },
                                onDeleteDate = viewModel::deleteSpecialDate,
                                onAddMemoryClick = { showAddMemorySheet = true },
                                onDeleteMemory = viewModel::deleteMemory,
                            )
                        }
                    }
                }
            }
        }
    }

    when (activeProfileSheet) {
        ProfileSheetPage.AUTHOR -> AuthorSwitchSheet(
            activePartner = uiState.activePartner,
            onSelectPartner = {
                viewModel.setActivePartner(it)
                activeProfileSheet = null
            },
            onOpenPairSettings = { activeProfileSheet = ProfileSheetPage.PAIR },
            onOpenAppSettings = { activeProfileSheet = ProfileSheetPage.APP },
            onDismiss = {
                aiViewModel.dismissGigaChatMessage()
                activeProfileSheet = null
            },
        )

        ProfileSheetPage.PAIR -> PairSettingsSheet(
            coupleId = uiState.coupleId,
            localDataInventory = localDataInventory,
            memberCount = uiState.memberCount,
            memberUids = uiState.memberUids,
            activePartner = uiState.activePartner,
            lyovaAvatarKey = uiState.couple.lyovaAvatarKey,
            ulyashaAvatarKey = uiState.couple.ulyashaAvatarKey,
            startDateEpochDay = uiState.couple.startDateEpochDay,
            syncStatus = syncStatus,
            pairConnectionState = pairConnectionState,
            joinState = joinPairState,
            onCheckConnection = viewModel::checkPairConnection,
            onClearJoinResult = viewModel::clearJoinPairResult,
            onConfirmJoinReplacement = viewModel::confirmJoinCoupleReplacement,
            onCancelJoinReplacement = viewModel::cancelJoinCoupleReplacement,
            onSyncNow = viewModel::syncNow,
            onExportBackup = viewModel::exportBackup,
            onImportBackup = viewModel::restoreBackup,
            onUpdateFolderPath = viewModel::updateSharedFolderPath,
            onAvatarChange = viewModel::setPartnerAvatar,
            onPickStartDate = { showStartDatePicker = true },
            onOpenInvite = { activeProfileSheet = ProfileSheetPage.INVITE },
            onOpenTransfer = {
                viewModel.resetTransferOldDataState()
                activeProfileSheet = ProfileSheetPage.TRANSFER
            },
            onCreatePair = { role, folderPath ->
                aiViewModel.dismissGigaChatMessage()
                activeProfileSheet = null
                viewModel.createCoupleSpace(role, folderPath)
            },
            onJoinPair = { code, role, folderPath ->
                aiViewModel.dismissGigaChatMessage()
                viewModel.joinCoupleSpace(code, role, folderPath)
            },
            onInspectLocalData = viewModel::inspectLocalData,
            onBack = {
                viewModel.clearJoinPairResult()
                activeProfileSheet = ProfileSheetPage.AUTHOR
            },
            onDismiss = {
                viewModel.clearJoinPairResult()
                aiViewModel.dismissGigaChatMessage()
                activeProfileSheet = null
            },
        )

        ProfileSheetPage.INVITE -> InvitePartnerSheet(
            coupleId = uiState.coupleId,
            sharedFolderPath = syncStatus.sharedFolderPath,
            onCodeCopied = {
                viewModel.notifyCodeCopied()
            },
            onBack = { activeProfileSheet = ProfileSheetPage.PAIR },
            onDismiss = {
                aiViewModel.dismissGigaChatMessage()
                activeProfileSheet = null
            },
        )

        ProfileSheetPage.TRANSFER -> TransferOldDataSheet(
            sourceCoupleId = uiState.coupleId,
            state = transferOldDataState,
            onConfirmTransfer = { targetCode ->
                viewModel.startTransferOldData(
                    sourceCoupleId = uiState.coupleId,
                    targetCoupleId = targetCode,
                    role = uiState.activePartner,
                    folderPath = syncStatus.sharedFolderPath,
                    confirmed = true,
                )
            },
            onBack = { activeProfileSheet = ProfileSheetPage.PAIR },
            onDismiss = {
                aiViewModel.dismissGigaChatMessage()
                activeProfileSheet = null
            },
        )

        ProfileSheetPage.APP -> AppSettingsSheet(
            gigaChatConfigState = gigaChatConfigState,
            themeStyle = themeStyle,
            onThemeStyleChange = onThemeStyleChange,
            onSaveGigaChatKey = aiViewModel::saveGigaChatKey,
            onClearGigaChatKey = aiViewModel::clearGigaChatKey,
            onSignOut = onSignOut,
            onCheckUpdates = onCheckUpdates,
            onBack = { activeProfileSheet = ProfileSheetPage.AUTHOR },
            onDismiss = {
                aiViewModel.dismissGigaChatMessage()
                activeProfileSheet = null
            },
        )

        null -> Unit
    }

    if (showStartDatePicker) {
        SimpleDatePickerDialog(
            initialEpochDay = uiState.couple.startDateEpochDay,
            onDateSelected = {
                viewModel.setStartDate(it)
                showStartDatePicker = false
            },
            onDismiss = { showStartDatePicker = false },
        )
    }

    moodEditingPartner?.let { partner ->
        val currentMood = when (partner) {
            Partner.LYOVA -> MoodType.fromStored(uiState.couple.lyovaMood)
            Partner.ULYASHA -> MoodType.fromStored(uiState.couple.ulyashaMood)
        }
        val currentStatus = when (partner) {
            Partner.LYOVA -> uiState.couple.lyovaStatus
            Partner.ULYASHA -> uiState.couple.ulyashaStatus
        }
        MoodPickerSheet(
            partner = partner,
            currentMood = currentMood,
            currentStatus = currentStatus,
            onSave = { mood, status -> viewModel.updateMood(partner, mood, status) },
            onDismiss = { moodEditingPartner = null },
        )
    }

    if (showAddNoteSheet) {
        AddNoteSheet(
            author = uiState.activePartner,
            aiDraftState = noteDraftState,
            onDraftWithAi = { category, hint, onTextUpdated ->
                aiViewModel.draftLoveNote(
                    author = uiState.activePartner,
                    category = category,
                    hint = hint,
                    onTextUpdated = onTextUpdated,
                )
            },
            onStopAiDraft = aiViewModel::resetNoteDraftState,
            onSave = viewModel::addNote,
            onDismiss = {
                aiViewModel.resetNoteDraftState()
                showAddNoteSheet = false
            },
        )
    }

    if (showAddIdeaSheet) {
        AddIdeaSheet(
            author = uiState.activePartner,
            onSave = viewModel::addIdea,
            onDismiss = { showAddIdeaSheet = false },
        )
    }

    if (showAiIdeasSheet) {
        AiIdeasSheet(
            state = aiIdeasState,
            onGenerate = { wishHint, preferredCategory ->
                aiViewModel.generateDateIdeas(
                    wishHint = wishHint,
                    preferredCategory = preferredCategory,
                    existingTitles = uiState.ideas.map { it.title },
                )
            },
            onSaveIdea = { generated ->
                viewModel.addIdea(generated.title, generated.details, generated.category)
            },
            onDismiss = {
                aiViewModel.resetIdeasState()
                showAiIdeasSheet = false
            },
        )
    }

    if (showAddDateSheet) {
        AddSpecialDateSheet(
            onSave = viewModel::addSpecialDate,
            onDismiss = { showAddDateSheet = false },
        )
    }

    if (showAddMemorySheet) {
        AddMemorySheet(
            author = uiState.activePartner,
            onSave = viewModel::addMemory,
            onDismiss = { showAddMemorySheet = false },
        )
    }

    if (showAddWishlistSheet) {
        AddWishlistItemSheet(
            defaultOwner = uiState.wishlistOwner,
            initialItem = wishlistToEdit,
            onSave = { owner, title, notes, link, priceHint, priority, initialItem ->
                if (initialItem == null) {
                    viewModel.addWishlistItem(owner, title, notes, link, priceHint, priority)
                } else {
                    viewModel.updateWishlistItem(
                        initialItem.copy(
                            ownerPartner = owner.name,
                            title = title,
                            notes = notes,
                            link = link,
                            priceHint = priceHint,
                            priority = priority.name,
                        ),
                    )
                }
            },
            onDismiss = {
                showAddWishlistSheet = false
                wishlistToEdit = null
            },
        )
    }

    if (showAddGameSheet) {
        AddGameSheet(
            defaultStatus = uiState.gamesStatusFilter,
            onSave = viewModel::addGame,
            onDismiss = { showAddGameSheet = false },
        )
    }

    gameToCompleteOrEdit?.let { game ->
        CompleteGameDialog(
            game = game,
            onConfirm = { rating, review ->
                viewModel.markGameStatus(game.id, GameStatus.COMPLETED, rating, review)
            },
            onDismiss = { gameToCompleteOrEdit = null },
        )
    }

    if (showAiGamesSheet) {
        AiGamesSheet(
            state = aiGamesState,
            onGenerate = { moodHint, preferredPlatform, coopOnly ->
                aiViewModel.generateGameRecommendations(
                    moodHint = moodHint,
                    preferredPlatform = preferredPlatform,
                    coopOnly = coopOnly,
                    completedGames = uiState.completedGames,
                    wishlistGames = uiState.wishlistGames,
                )
            },
            onSaveGame = { suggestion ->
                viewModel.addGame(
                    title = suggestion.title,
                    platform = suggestion.platform,
                    genre = suggestion.genre,
                    coop = suggestion.coop,
                    status = GameStatus.WANT_TO_PLAY,
                )
            },
            onDismiss = {
                aiViewModel.resetGameSuggestionsState()
                showAiGamesSheet = false
            },
        )
    }

    if (showHelpPingSheet) {
        HelpPingSheet(
            lastErrorText = syncStatus.lastError,
            onSendPing = viewModel::sendHelpPing,
            onDismiss = { showHelpPingSheet = false },
        )
    }
}
