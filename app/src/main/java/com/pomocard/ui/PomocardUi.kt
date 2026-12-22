package com.pomocard.ui

import androidx.activity.SystemBarStyle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.pomocard.PomocardApp
import com.pomocard.ai.MakeCardsWorker
import com.pomocard.data.AppTheme
import com.pomocard.data.Card
import com.pomocard.data.MadeCard
import com.pomocard.extract.FileReader
import com.pomocard.study.TimerLengths

/** Layout choices come from the window size, never the device model, so split screen works too. */
data class Layout(val width: Dp, val height: Dp) {
    val short = height < 480.dp
    val rail = width >= 600.dp
    val twoPane = width >= 840.dp || (rail && short)
    val sideBySide = rail && width > height

    /** Tablets are held further away, so study text grows. */
    val roomy = rail && !short
}

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    Home("home", "Home", Icons.Home),
    Decks("decks", "Decks", Icons.Decks),
    Create("create", "Create", Icons.Create),
    Stats("stats", "Stats", Icons.Stats),
}

@Composable
fun PomocardUi(app: PomocardApp) {
    val vm = viewModel { LibraryViewModel(app.decks, app.settings) }
    // Kept for the whole app, so switching tabs doesn't lose a chosen file.
    val create = viewModel {
        CreateViewModel(
            app.db.aiDao(), app.jobs, FileReader(app), { MakeCardsWorker.start(app, it) }, { MakeCardsWorker.stop(app) },
        )
    }
    val account = viewModel { AccountViewModel(app.sync, app.timer) }
    val setting by vm.theme.collectAsStateWithLifecycle()
    val loaded = setting ?: return
    val theme = loaded.chosen ?: if (isSystemInDarkTheme()) AppTheme.Dark else AppTheme.White
    SystemBars(theme.palette.isDark)
    PomocardTheme(theme) {
        Surface(Modifier.fillMaxSize()) {
            BoxWithConstraints {
                val layout = Layout(maxWidth, maxHeight)
                if (loaded.welcomed) AppFrame(app, vm, create, account, theme, layout) else WelcomeScreen(layout, account, vm::setWelcomed)
            }
        }
    }
}

@Composable
private fun SystemBars(dark: Boolean) {
    val activity = LocalActivity.current as? ComponentActivity ?: return
    LaunchedEffect(dark) {
        val clear = Color.Transparent.toArgb()
        val style = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
        activity.enableEdgeToEdge(style, style)
    }
}

@Composable
private fun AppFrame(app: PomocardApp, vm: LibraryViewModel, create: CreateViewModel, account: AccountViewModel, theme: AppTheme, layout: Layout) {
    val nav = rememberNavController()
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    val showTabs = Tab.entries.any { it.route == route }
    val bottomBar = showTabs && !layout.rail
    var selectedDeck by rememberSaveable { mutableStateOf<String?>(null) }
    var namingDeck by rememberSaveable { mutableStateOf(false) }
    val openTab: (Tab) -> Unit = {
        if (it == Tab.Decks) selectedDeck = null
        nav.openTab(it)
    }

    Column(Modifier.fillMaxSize()) {
        val sides = WindowInsetsSides.Horizontal + WindowInsetsSides.Top
        val insets = if (bottomBar) WindowInsets.safeDrawing.only(sides) else WindowInsets.safeDrawing
        Row(Modifier.weight(1f).windowInsetsPadding(insets)) {
            if (showTabs && layout.rail) {
                NavigationRail(containerColor = MaterialTheme.colorScheme.surface, windowInsets = WindowInsets(0)) {
                    Tab.entries.forEach { tab ->
                        NavigationRailItem(
                            route == tab.route, { openTab(tab) }, { Icon(tab.icon, null) }, label = { Text(tab.label) },
                        )
                    }
                }
            }
            Screens(
                app, vm, create, account, nav, theme, layout, selectedDeck, { selectedDeck = it }, { namingDeck = true }, Modifier.weight(1f),
            )
        }
        if (bottomBar) {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        route == tab.route, { openTab(tab) }, { Icon(tab.icon, null) }, label = { Text(tab.label) },
                    )
                }
            }
        }
    }
    UpdateDialog(app.updater, allowed = showTabs || route == "settings")
    if (namingDeck) {
        DeckNameDialog("New deck", "Make deck", "", { namingDeck = false }) { name ->
            namingDeck = false
            vm.createDeck(name) { id ->
                selectedDeck = id
                nav.openTab(Tab.Decks)
            }
        }
    }
}

@Composable
private fun Screens(
    app: PomocardApp,
    vm: LibraryViewModel,
    create: CreateViewModel,
    account: AccountViewModel,
    nav: androidx.navigation.NavHostController,
    theme: AppTheme,
    layout: Layout,
    selectedDeck: String?,
    onSelectDeck: (String?) -> Unit,
    onNewDeck: () -> Unit,
    modifier: Modifier,
) {
    val decks by vm.decks.collectAsStateWithLifecycle()
    val stats = viewModel { StatsViewModel(app.db.dao()) }
    // Lives as long as the app is open, so leaving the screen doesn't cut a backup short.
    val settings = viewModel { SettingsViewModel(app) }
    val askToNotify = rememberNoticePermission()
    // A screen that is already leaving must not pop the one behind it on a double tap.
    val back: () -> Unit = {
        if (nav.currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED) nav.popBackStack()
    }
    NavHost(nav, Tab.Home.route, modifier) {
        composable(Tab.Home.route) {
            decks?.let { list ->
                val progress by stats.state.collectAsStateWithLifecycle()
                val saved by app.timer.state.collectAsStateWithLifecycle(null)
                val focus = saved?.takeIf { !it.abandoned(System.currentTimeMillis()) }
                val lengths by app.settings.lengths.collectAsStateWithLifecycle(TimerLengths())
                HomeScreen(
                    list,
                    progress,
                    focus,
                    lengths,
                    layout,
                    onStudy = { nav.go("study"); askToNotify() },
                    onOpenDeck = {
                        onSelectDeck(it)
                        nav.openTab(Tab.Decks)
                    },
                    onNewDeck = onNewDeck,
                    onSettings = { nav.go("settings") },
                )
            }
        }
        composable(Tab.Decks.route) {
            decks?.let { list ->
                DecksScreen(
                    vm,
                    list,
                    selectedDeck,
                    layout,
                    onSelect = onSelectDeck,
                    onNewDeck = onNewDeck,
                    onStudy = { nav.go("study?deck=$it"); askToNotify() },
                    onCram = { nav.go("study?deck=$it&cram=true") },
                    onAddCard = { nav.go("card/$it") },
                    onEditCard = { nav.go("card/${it.deckId}?card=${it.id}") },
                )
            }
        }
        composable(Tab.Create.route) {
            CreateScreen(
                create,
                decks.orEmpty(),
                layout,
                onKeys = { nav.go("keys") },
                onEditCard = { nav.go("made/$it") },
                onSaved = {
                    onSelectDeck(it)
                    nav.openTab(Tab.Decks)
                },
            )
        }
        composable("settings") {
            val keys by create.keys.collectAsStateWithLifecycle()
            SettingsScreen(
                settings,
                account,
                app.updater,
                theme,
                keys.orEmpty(),
                vm::setTheme,
                onKeys = { nav.go("keys") },
                onTimer = { nav.go("timer") },
                onBackup = { nav.go("backup") },
                onBack = back,
            )
        }
        composable("timer") { TimerScreen(settings, back) }
        composable("backup") { BackupScreen(settings, back) }
        composable(Tab.Stats.route) { StatsScreen(stats, layout) }
        composable("keys") {
            create.keys.collectAsStateWithLifecycle().value?.let { keys ->
                KeysScreen(keys, create::reorder, onOpen = { nav.go("key?id=$it") }, onAdd = { nav.go("key") }, onBack = back)
            }
        }
        composable("key?id={id}", listOf(optional("id"))) { entry ->
            val id = entry.arguments?.getString("id")
            KeyEditorScreen(viewModel { KeyEditorViewModel(app.db.aiDao(), app.box, app.ai, id) }, isNew = id == null, back)
        }
        composable("made/{id}") { entry ->
            val id = checkNotNull(entry.arguments?.getString("id"))
            val made by produceState<MadeCard?>(null, id) { value = create.madeCard(id) }
            made?.let { card ->
                CardEditorScreen(
                    remember(card) { card.asCard() },
                    onSave = { draft, done -> create.saveMade(card, draft, done) },
                    onDelete = {
                        create.deleteMade(id)
                        back()
                    },
                    onClose = back,
                    deleteWarning = "It won't be saved to your deck.",
                )
            }
        }
        composable("study?deck={deck}&cram={cram}", listOf(optional("deck"), optional("cram"))) { entry ->
            val study = viewModel {
                StudyViewModel(app.decks, app.timer, entry.arguments?.getString("deck"), entry.arguments?.getString("cram") == "true")
            }
            val state by study.state.collectAsStateWithLifecycle()
            val focus by study.focus.collectAsStateWithLifecycle()
            state?.let { StudyScreen(it, focus, layout, study, back) }
        }
        composable("card/{deck}?card={card}", listOf(optional("card"))) { entry ->
            val deckId = checkNotNull(entry.arguments?.getString("deck"))
            val cardId = entry.arguments?.getString("card")
            val card by produceState<Card?>(null, cardId) { value = cardId?.let { vm.card(it) } }
            if (cardId == null || card != null) {
                CardEditorScreen(
                    card,
                    onSave = { draft, done -> vm.saveCard(deckId, card, draft, done) },
                    onDelete = {
                        cardId?.let(vm::deleteCard)
                        back()
                    },
                    onClose = back,
                )
            }
        }
    }
}

private fun MadeCard.asCard() = Card(id, jobId, type, question, answer, wrongChoices, source, createdAt = 0, updatedAt = 0)

private fun optional(name: String) = navArgument(name) {
    type = NavType.StringType
    nullable = true
}

/** Ignores the second tap of a double tap. */
private fun NavController.go(route: String) = navigate(route) { launchSingleTop = true }

private fun NavController.openTab(tab: Tab) = navigate(tab.route) {
    popUpTo(graph.findStartDestination().id)
    launchSingleTop = true
}
