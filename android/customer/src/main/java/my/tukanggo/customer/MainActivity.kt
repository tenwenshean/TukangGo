package my.tukanggo.customer

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import my.tukanggo.core.data.CUSTOMER_REPORT_CATEGORIES
import my.tukanggo.core.data.AppKind
import my.tukanggo.core.data.Backend
import my.tukanggo.core.data.Profile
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
import my.tukanggo.customer.screens.AccountScreen
import my.tukanggo.customer.screens.FavouritesScreen
import my.tukanggo.customer.screens.HomeScreen
import my.tukanggo.customer.screens.JobScreen
import my.tukanggo.customer.screens.NewJobScreen
import my.tukanggo.customer.screens.OrdersScreen

class CustomerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Backend.init(AppKind.CUSTOMER) // talk to the right Supabase project(s)
        Notifier.createChannels(this)
    }
}

class MainActivity : ComponentActivity() {
    /** Job to open when the user taps a notification. */
    private val openJob = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        openJob.value = intent?.getStringExtra(EXTRA_JOB_ID)
        setContent {
            TukangTheme {
                SessionGate(requiredRole = "customer", appName = "TukangGo") { profile ->
                    CustomerRoot(profile, openJob)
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
    Tab("home", "Home", Icons.Filled.Home),
    Tab("orders", "Orders", Icons.AutoMirrored.Filled.ReceiptLong),
    Tab("favourites", "Favourites", Icons.Filled.Favorite),
    Tab("account", "Account", Icons.Filled.Person),
)

@Composable
private fun CustomerRoot(profile: Profile, openJob: MutableState<String?>) {
    val ctx = LocalContext.current
    val nav = rememberNavController()

    AskStartupPermissions()
    DisposableEffect(profile.id) {
        NotificationCenter.start(ctx) { c: Context -> Intent(c, MainActivity::class.java) }
        onDispose { NotificationCenter.stop() }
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
            HomeScreen(
                profile = profile,
                bottomBar = bottomBar,
                onCategory = { nav.navigate("new/$it") },
                onOpenJob = { nav.navigate("job/$it") },
                onBookAgain = { workerId, category -> nav.navigate("new/$category?worker=$workerId") },
            )
        }
        composable("orders") { OrdersScreen(bottomBar = bottomBar, onOpen = { nav.navigate("job/$it") }) }
        composable("favourites") {
            FavouritesScreen(bottomBar = bottomBar, onBookAgain = { workerId, category -> nav.navigate("new/$category?worker=$workerId") })
        }
        composable("account") {
            AccountScreen(profile = profile, bottomBar = bottomBar, onReports = { nav.navigate("reports") })
        }
        composable(
            "new/{category}?worker={worker}",
            arguments = listOf(
                navArgument("category") { type = NavType.StringType },
                navArgument("worker") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { e ->
            NewJobScreen(
                categoryId = e.arguments?.getString("category").orEmpty(),
                preferredWorkerId = e.arguments?.getString("worker"),
                onBack = { nav.popBackStack() },
                onBooked = { jobId -> nav.navigate("job/$jobId") { popUpTo("home") } },
            )
        }
        composable("job/{id}") { e ->
            val id = e.arguments?.getString("id").orEmpty()
            JobScreen(
                jobId = id,
                onBack = { if (!nav.popBackStack()) nav.navigate("home") },
                onChat = { nav.navigate("chat/$id") },
                onReport = { nav.navigate("newreport?job=$id") },
                onRebook = { cat, worker -> nav.navigate("new/$cat" + (worker?.let { "?worker=$it" } ?: "")) },
            )
        }
        composable("chat/{id}") { e ->
            ChatScreen(jobId = e.arguments?.getString("id").orEmpty(), title = "Chat with your worker", onBack = { nav.popBackStack() })
        }
        composable(
            "newreport?job={job}",
            arguments = listOf(navArgument("job") { type = NavType.StringType; nullable = true; defaultValue = null }),
        ) { e ->
            NewReportScreen(
                jobId = e.arguments?.getString("job"),
                categories = CUSTOMER_REPORT_CATEGORIES,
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
