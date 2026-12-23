package app.diala.ui.main

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.diala.R
import app.diala.data.local.Settings
import app.diala.data.net.DialaApi
import app.diala.data.net.api
import app.diala.data.repo.Actions
import app.diala.tracking.EndedCall
import app.diala.tracking.Phone
import app.diala.tracking.TrackingEngine
import app.diala.ui.MainActivity
import app.diala.ui.SessionViewModel
import app.diala.ui.aftercall.AfterCallSheet
import app.diala.ui.calendar.CalendarScreen
import app.diala.ui.inbox.InboxScreen
import app.diala.ui.leads.AddLeadScreen
import app.diala.ui.leads.LeadDetailScreen
import app.diala.ui.leads.LeadsScreen
import app.diala.ui.me.ClosesScreen
import app.diala.ui.me.LeaderboardScreen
import app.diala.ui.me.MeScreen
import app.diala.ui.me.PerformanceScreen
import app.diala.ui.me.PhoneHealthScreen
import app.diala.ui.me.SettingsScreen
import app.diala.ui.me.TrackingInfoScreen
import app.diala.ui.visits.BookVisitScreen
import app.diala.ui.visits.CheckInScreen
import app.diala.ui.visits.NewFollowupScreen
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** App-wide state for the main shell: inbox badge, after-call sheet, calling on the work SIM. */
@HiltViewModel
class ShellVm @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val api: DialaApi,
    private val engine: TrackingEngine,
    private val actions: Actions,
    val settings: Settings,
) : ViewModel() {
    val unread = MutableStateFlow(0)
    val sheet = MutableStateFlow<EndedCall?>(null)

    init {
        viewModelScope.launch { engine.endedCalls.collect { sheet.value = it } }
        viewModelScope.launch { while (true) { refreshUnread(); delay(120_000) } }
    }

    fun refreshUnread() = viewModelScope.launch {
        runCatching { api { api.inbox(1, 1) } }.getOrNull()?.let { unread.value = it.unread ?: 0 }
    }

    fun onResume() = viewModelScope.launch { engine.pendingAfterDial()?.let { sheet.value = it } }
    fun openSheet(callId: String, number: String = "", leadId: String? = null) { sheet.value = EndedCall(callId, number, leadId) }
    fun closeSheet() { sheet.value = null }

    /** Opens the phone's dialer on the work SIM and remembers it, so the outcome sheet opens on return. */
    fun call(number: String, leadId: String?) = viewModelScope.launch {
        actions.dialed(leadId, number)
        val sub = settings.get(Settings.K.workSubId)
        runCatching { ctx.startActivity(Phone.callIntent(ctx, number, sub)) }
    }
}

object Routes {
    const val MY_DAY = "myday"; const val LEADS = "leads"; const val CALENDAR = "calendar"; const val ME = "me"
    const val INBOX = "inbox"; const val LEAD_NEW = "lead_new"; const val PERF = "perf"; const val CLOSES = "closes"
    const val BOARD = "board"; const val TRACKED = "tracked"; const val HEALTH = "health"; const val SETTINGS = "settings"
    fun lead(id: String) = "lead/$id"
    fun bookVisit(leadId: String) = "visit_new/$leadId"
    fun checkin(visitId: String) = "checkin/$visitId"
    fun followup(leadId: String) = "followup_new/$leadId"
}

/** Navigation actions shared by every screen. */
class Nav(val nav: NavHostController, val shell: ShellVm) {
    fun to(route: String) = nav.navigate(route) { launchSingleTop = true }
    fun back() = nav.popBackStack()
    fun call(number: String, leadId: String?) = shell.call(number, leadId)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScaffold(session: SessionViewModel, activity: MainActivity, shell: ShellVm) {
    val nav = rememberNavController()
    val n = remember(nav) { Nav(nav, shell) }
    val unread by shell.unread.collectAsState()
    val sheet by shell.sheet.collectAsState()
    val outcomeFromNotif by activity.openOutcome.collectAsState()
    val target by activity.openTarget.collectAsState()
    val snack = remember { SnackbarHostState() }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val tabs = listOf(Triple(Routes.MY_DAY, R.string.tab_my_day, Icons.Filled.Today), Triple(Routes.LEADS, R.string.tab_leads, Icons.Filled.People),
        Triple(Routes.CALENDAR, R.string.tab_calendar, Icons.Filled.CalendarMonth), Triple(Routes.ME, R.string.tab_me, Icons.Filled.Person))

    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) shell.onResume() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(outcomeFromNotif) { outcomeFromNotif?.let { shell.openSheet(it); activity.openOutcome.value = null } }
    LaunchedEffect(target) { when (target) { "health", "tracking" -> n.to(Routes.HEALTH) }; activity.openTarget.value = null }

    Scaffold(
        topBar = {
            if (route in tabs.map { it.first }) TopAppBar(
                title = { Text(stringResource(tabs.first { it.first == route }.second)) },
                actions = {
                    IconButton({ n.to(Routes.INBOX) }) {
                        BadgedBox(badge = { if (unread > 0) Badge { Text(if (unread > 99) "99+" else unread.toString()) } }) {
                            Icon(Icons.Filled.Notifications, stringResource(R.string.inbox))
                        }
                    }
                })
        },
        bottomBar = {
            if (route in tabs.map { it.first }) NavigationBar {
                tabs.forEach { (r, label, icon) ->
                    NavigationBarItem(selected = route == r, onClick = {
                        nav.navigate(r) { popUpTo(Routes.MY_DAY) { saveState = true }; launchSingleTop = true; restoreState = true }
                    }, icon = { Icon(icon, null) }, label = { Text(stringResource(label)) })
                }
            }
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        NavHost(nav, startDestination = Routes.MY_DAY, modifier = Modifier.padding(pad)) {
            composable(Routes.MY_DAY) { MyDayScreen(n, snack) }
            composable(Routes.LEADS) { LeadsScreen(n) }
            composable(Routes.CALENDAR) { CalendarScreen(n, snack) }
            composable(Routes.ME) { MeScreen(n, onLogout = { session.logout() }, onUpdate = session::showUpdate, update = session.optionalUpdate) }
            composable(Routes.INBOX) { InboxScreen(n, onOpened = shell::refreshUnread) }
            composable(Routes.LEAD_NEW) { AddLeadScreen(n, snack) }
            composable("lead/{id}", listOf(navArgument("id") { type = NavType.StringType })) {
                LeadDetailScreen(n, it.arguments?.getString("id") ?: "", snack)
            }
            composable("visit_new/{leadId}") { BookVisitScreen(n, it.arguments?.getString("leadId") ?: "", snack) }
            composable("checkin/{visitId}") { CheckInScreen(n, it.arguments?.getString("visitId") ?: "", snack) }
            composable("followup_new/{leadId}") { NewFollowupScreen(n, it.arguments?.getString("leadId") ?: "", snack) }
            composable(Routes.PERF) { PerformanceScreen(n) }
            composable(Routes.CLOSES) { ClosesScreen(n) }
            composable(Routes.BOARD) { LeaderboardScreen(n) }
            composable(Routes.TRACKED) { TrackingInfoScreen(n) }
            composable(Routes.HEALTH) { PhoneHealthScreen(n) }
            composable(Routes.SETTINGS) { SettingsScreen(n, onLogout = { session.logout() }, onRedoSetup = session::next) }
        }
    }
    sheet?.let { AfterCallSheet(it, onDismiss = shell::closeSheet, snack = snack) }
}
