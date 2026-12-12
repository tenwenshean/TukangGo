package my.tukanggo.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.launch
import my.tukanggo.core.data.Api
import my.tukanggo.core.data.Backend
import my.tukanggo.core.data.Category
import my.tukanggo.core.data.Profile
import my.tukanggo.core.data.friendly

/**
 * Shows the sign-in screen until the user is signed in with the right kind of account,
 * then shows [content]. A worker account can't sign in to the customer app and vice versa.
 */
@Composable
fun SessionGate(
    requiredRole: String,
    appName: String,
    content: @Composable (Profile) -> Unit,
) {
    if (!Backend.isConfigured) {
        SetupNeeded()
        return
    }
    val status by Backend.client.auth.sessionStatus.collectAsState()
    var profile by remember { mutableStateOf<Profile?>(null) }
    var gateError by remember { mutableStateOf<String?>(null) }
    val signedIn = status is SessionStatus.Authenticated || status is SessionStatus.RefreshFailure
    val uid = if (signedIn) Api.uid() else null

    LaunchedEffect(uid) {
        if (uid == null) {
            profile = null
            return@LaunchedEffect
        }
        val p = runCatching { Api.myProfile() }.getOrNull()
        when {
            p == null -> {
                gateError = "Could not load your account. Check your connection and sign in again."
                runCatching { Api.signOut() }
            }
            p.suspended -> {
                gateError = "This account is suspended. Please contact TukangGo support."
                runCatching { Api.signOut() }
            }
            p.role != requiredRole -> {
                gateError = if (requiredRole == "worker")
                    "This is a customer account. Workers sign up separately in this app."
                else
                    "This is a worker account. Please use the TukangGo Worker app, or create a customer account."
                runCatching { Api.signOut() }
            }
            else -> {
                gateError = null
                profile = p
            }
        }
    }

    when {
        status is SessionStatus.Initializing -> LoadingBox()
        signedIn -> profile?.let { content(it) } ?: LoadingBox()
        else -> AuthScreen(requiredRole, appName, gateError)
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AuthScreen(role: String, appName: String, initialError: String?) {
    var signUp by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var fullName by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    val picked = remember { mutableStateListOf<String>() }
    var categories by remember { mutableStateOf<List<Category>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember(initialError) { mutableStateOf(initialError) }
    var info by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(role, signUp) {
        if (role == "worker" && signUp && categories.isEmpty()) {
            categories = runCatching { Api.categories() }.getOrDefault(emptyList())
        }
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Text(appName, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
        Text(
            if (role == "worker") "Get jobs near you. Get paid into your wallet."
            else "Book a plumber, electrician, cleaner or mover in minutes.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(selected = !signUp, onClick = { signUp = false; error = null }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("Sign in") }
            SegmentedButton(selected = signUp, onClick = { signUp = true; error = null }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("Create account") }
        }
        if (signUp) {
            OutlinedTextField(fullName, { fullName = it }, label = { Text("Full name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                phone, { phone = it }, label = { Text("Mobile number") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth(),
            )
        }
        OutlinedTextField(
            email, { email = it }, label = { Text("Email") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            password, { password = it }, label = { Text("Password (min 6 characters)") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(),
        )
        if (signUp && role == "worker") {
            Text("What work do you do?", fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                categories.forEach { c ->
                    val on = c.id in picked
                    FilterChip(
                        selected = on,
                        onClick = { if (on) picked.remove(c.id) else picked.add(c.id) },
                        label = { Text(c.name) },
                        leadingIcon = { Icon(categoryIcon(c.icon), null) },
                    )
                }
            }
            Text(
                "Jobs that need a licence unlock after TukangGo checks your documents.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        error?.let { Banner(it, BannerKind.Error) }
        info?.let { Banner(it, BannerKind.Success) }
        PrimaryButton(
            text = if (signUp) "Create account" else "Sign in",
            loading = busy,
            enabled = email.isNotBlank() && password.length >= 6 &&
                (!signUp || (fullName.isNotBlank() && phone.isNotBlank() && (role != "worker" || picked.isNotEmpty()))),
            onClick = {
                busy = true; error = null; info = null
                scope.launch {
                    runCatching {
                        if (signUp) {
                            val signedIn = Api.signUp(email, password, role, fullName, phone, picked.toList())
                            if (!signedIn) {
                                info = "Account created. Confirm your email, then sign in."
                                signUp = false
                            }
                        } else {
                            Api.signIn(email, password)
                        }
                    }.onFailure { error = it.friendly() }
                    busy = false
                }
            },
        )
        if (!signUp) {
            TextButton(onClick = { signUp = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("New here? Create an account")
            }
        }
    }
}

@Composable
private fun SetupNeeded() {
    Box(Modifier.fillMaxSize().statusBarsPadding().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Almost ready", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text("This build has no Supabase keys yet.")
            Text("1. Copy android/local.properties.example to android/local.properties")
            Text("2. Fill in SUPABASE_URL and SUPABASE_ANON_KEY")
            Text("3. Run the app again from Android Studio")
        }
    }
}
