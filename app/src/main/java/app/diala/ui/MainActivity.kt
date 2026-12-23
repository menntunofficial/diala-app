package app.diala.ui

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import app.diala.tracking.Notifier
import app.diala.tracking.Work
import app.diala.ui.main.MainScaffold
import app.diala.ui.onboarding.ChangePasswordScreen
import app.diala.ui.onboarding.ConsentScreen
import app.diala.ui.onboarding.DeviceWaitScreen
import app.diala.ui.onboarding.IntroScreen
import app.diala.ui.onboarding.LanguageScreen
import app.diala.ui.onboarding.LoginScreen
import app.diala.ui.onboarding.SetupWizardScreen
import app.diala.ui.onboarding.WorkSimScreen
import app.diala.ui.theme.DialaTheme
import app.diala.ui.update.UpdateScreen
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    private val session: SessionViewModel by viewModels()
    /** Set by a "Log the outcome" notification; the main screen opens the sheet. */
    val openOutcome = MutableStateFlow<String?>(null)
    val openTarget = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handle(intent)
        setContent { DialaTheme { Root(session, this) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        Work.now(this) // sync on app open
    }

    private fun handle(i: Intent?) {
        i?.getStringExtra(Notifier.EXTRA_OUTCOME_CALL)?.let { openOutcome.value = it }
        i?.getStringExtra(Notifier.EXTRA_OPEN)?.let { openTarget.value = it }
    }

    /** Lead phone numbers, AI summaries and recordings are on main screens: block screenshots there. */
    fun secure(on: Boolean) {
        // The dev flavour (fake data only) allows screenshots for QA; prod always blocks them.
        if (on && app.diala.BuildConfig.FLAVOR != "dev") window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

@Composable
private fun Root(session: SessionViewModel, activity: MainActivity) {
    val gate by session.gate.collectAsState()
    LaunchedEffect(gate) { activity.secure(gate == Gate.Main) }
    when (val g = gate) {
        Gate.Loading -> app.diala.ui.components.Skeleton()
        is Gate.Update -> UpdateScreen(g.info, g.blocking, onLater = { session.next() })
        Gate.Language -> LanguageScreen(onDone = session::next)
        Gate.Intro -> IntroScreen(onDone = session::next)
        is Gate.Login -> LoginScreen(g.message, onOk = session::next, onDeviceWait = { session.showDeviceWait() })
        Gate.ChangePassword -> ChangePasswordScreen(onOk = session::next)
        Gate.Consent -> ConsentScreen(onAccepted = session::next, onDecline = { session.logout() })
        Gate.DeviceWait -> DeviceWaitScreen(onRefresh = session::next, onLogout = { session.logout() })
        Gate.WorkSim -> WorkSimScreen(onDone = session::next)
        Gate.Setup -> SetupWizardScreen(onPassed = session::next)
        Gate.Main -> MainScaffold(session, activity, hiltViewModel())
    }
}
