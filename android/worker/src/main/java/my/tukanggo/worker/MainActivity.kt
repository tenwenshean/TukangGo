package my.tukanggo.worker

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import my.tukanggo.core.data.AppKind
import my.tukanggo.core.data.Backend
import my.tukanggo.core.data.Profile
import my.tukanggo.core.data.WORKER_REPORT_CATEGORIES
import my.tukanggo.core.ui.AskStartupPermissions
import my.tukanggo.core.ui.ChatScreen
import my.tukanggo.core.ui.MyReportsScreen
import my.tukanggo.core.ui.NewReportScreen
import my.tukanggo.core.ui.ReportThreadScreen
import my.tukanggo.core.ui.SessionGate
import my.tukanggo.core.ui.TukangTheme
import my.tukanggo.core.util.EXTRA_JOB_ID
import my.tukanggo.core.util.NotificationCenter
import my.tukanggo.core.util.Notifier
import my.tukanggo.worker.screens.ActiveJobScreen
import my.tukanggo.worker.screens.JobsHomeScreen
import my.tukanggo.worker.screens.ProfileScreen
import my.tukanggo.worker.screens.WalletScreen
import my.tukanggo.worker.screens.pendingProofJob

class WorkerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Backend.init(AppKind.WORKER) // talk to the right Supabase project(s)
        Notifier.createChannels(this)
    }
}

class MainActivity : ComponentActivity() {
    private val openJob = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        openJob.value = intent?.getStringExtra(EXTRA_JOB_ID)
        setContent {
            TukangTheme {
                SessionGate(requiredRole = "worker", appName = "TukangGo Worker") { profile ->
                    WorkerRoot(profile, openJob)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_JOB_ID)?.let { openJob.value = it }
    }
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val TABS = listOf(
    Tab("home", "Jobs", Icons.Filled.Work),
    Tab("wallet", "Wallet", Icons.Filled.AccountBalanceWallet),
    Tab("profile", "Profile", Icons.Filled.Person),
)

@Composable
private fun WorkerRoot(profile: Profile, openJob: MutableState<String?>) {
    val ctx = LocalContext.current
    val nav = rememberNavController()

    AskStartupPermissions()
    LaunchedEffect(profile.id) {
        NotificationCenter.start(ctx) { c: Context -> Intent(c, MainActivity::class.java) }
    }
    // Back from the camera after Android killed the app: return to the job being completed.
    LaunchedEffect(Unit) {
        pendingProofJob(ctx)?.let { nav.navigate("job/$it") }
    }
    LaunchedEffect(openJob.value) {
        openJob.value?.let { nav.navigate("job/$it"); openJob.value = null }
    }

    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val bottomBar: @Composable () -> Unit = {
        if (TABS.any { it.route == route }) {
            NavigationBar {
                TABS.forEach { tab ->
                    NavigationBarItem(
                        selected = route == tab.route,
                        onClick = { nav.switchTab(tab.route) },
                        icon = { Icon(tab.icon, null) },
                        label = { Text(tab.label) },
                    )
                }
            }
        }
    }

    NavHost(nav, startDestination = "home") {
        composable("home") {
            JobsHomeScreen(profile = profile, bottomBar = bottomBar, onOpenJob = { nav.navigate("job/$it") })
        }
        composable("wallet") { WalletScreen(bottomBar = bottomBar) }
        composable("profile") {
            ProfileScreen(profile = profile, bottomBar = bottomBar, onReports = { nav.navigate("reports") })
        }
        composable("job/{id}") { e ->
            val id = e.arguments?.getString("id").orEmpty()
            ActiveJobScreen(
                jobId = id,
                onBack = { if (!nav.popBackStack()) nav.navigate("home") },
                onChat = { nav.navigate("chat/$id") },
                onReport = { nav.navigate("newreport?job=$id") },
            )
        }
        composable("chat/{id}") { e ->
            ChatScreen(jobId = e.arguments?.getString("id").orEmpty(), title = "Chat with customer", onBack = { nav.popBackStack() })
        }
        composable(
            "newreport?job={job}",
            arguments = listOf(navArgument("job") { type = NavType.StringType; nullable = true; defaultValue = null }),
        ) { e ->
            NewReportScreen(
                jobId = e.arguments?.getString("job"),
                categories = WORKER_REPORT_CATEGORIES,
                onBack = { nav.popBackStack() },
                onSent = { id -> nav.navigate("reportthread/$id") { popUpTo("newreport?job={job}") { inclusive = true } } },
            )
        }
        composable("reports") { MyReportsScreen(onBack = { nav.popBackStack() }, onOpen = { nav.navigate("reportthread/$it") }) }
        composable("reportthread/{id}") { e ->
            ReportThreadScreen(reportId = e.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() })
        }
    }
}

private fun NavHostController.switchTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
