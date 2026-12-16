package my.tukanggo.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableIntStateOf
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
import io.github.jan.supabase.compose.auth.composable.NativeSignInResult
import io.github.jan.supabase.compose.auth.composable.rememberSignInWithGoogle
import io.github.jan.supabase.compose.auth.composeAuth
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import my.tukanggo.core.data.Api
import my.tukanggo.core.data.Backend
import my.tukanggo.core.data.Category
import my.tukanggo.core.data.Profile
import my.tukanggo.core.data.friendly

/**
 * Shows the sign-in screen until the user is signed in with the right kind of account
 * and has verified their phone number by SMS, then shows [content].
 * A worker account can't sign in to the customer app and vice versa.
 *
 * Order after sign-in (email or Google):
 *   1. worker app + Google sign-up (no skills yet) -> pick the work you do
 *   2. phone not verified yet               -> SMS code screen
 *   3. the app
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
    var needsWorkerSetup by remember { mutableStateOf(false) }
    var gateError by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val signedIn = status is SessionStatus.Authenticated || status is SessionStatus.RefreshFailure
    val uid = if (signedIn) Api.uid() else null

    LaunchedEffect(uid, reload) {
        if (uid == null) {
            profile = null
            needsWorkerSetup = false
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
            // Each app signs in to its own project, so roles can't mix. Only admin accounts
            // (which live in the customer project) are turned away from the customer app.
            p.role != requiredRole -> {
                gateError = "This account can't be used in this app."
                runCatching { Api.signOut() }
            }
            else -> {
                gateError = null
                // Worker signed up with Google: no skills chosen yet.
                needsWorkerSetup = requiredRole == "worker" &&
                    runCatching { Api.myWorkerRow()?.categories.isNullOrEmpty() }.getOrDefault(false)
                profile = p
            }
        }
    }

    when {
        status is SessionStatus.Initializing -> LoadingBox()
        signedIn -> {
            val p = profile
            when {
                p == null -> LoadingBox()
                needsWorkerSetup -> WorkerSetupScreen(p, onDone = { reload++ })
                !p.phoneVerified -> PhoneVerifyScreen(p, onVerified = { reload++ })
                else -> content(p)
            }
        }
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

        if (Backend.googleEnabled) {
            GoogleButton(onError = { error = it })
            OrDivider()
        }

        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(selected = !signUp, onClick = { signUp = false; error = null }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("Sign in") }
            SegmentedButton(selected = signUp, onClick = { signUp = true; error = null }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("Create account") }
        }
        if (signUp) {
            OutlinedTextField(fullName, { fullName = it }, label = { Text("Full name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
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
            CategoryPicker(categories, picked)
        }
        if (signUp) {
            Text(
                "Next, we'll text a code to your mobile number to verify it.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        error?.let { Banner(it, BannerKind.Error) }
        info?.let { Banner(it, BannerKind.Success) }
        PrimaryButton(
            text = if (signUp) "Create account" else "Sign in",
            loading = busy,
            enabled = email.isNotBlank() && password.length >= 6 &&
                (!signUp || (fullName.isNotBlank() && (role != "worker" || picked.isNotEmpty()))),
            onClick = {
                busy = true; error = null; info = null
                scope.launch {
                    runCatching {
                        if (signUp) {
                            val signedIn = Api.signUp(email, password, role, fullName, "", picked.toList())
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

/** "Continue with Google" using Android's Credential Manager; Supabase creates the account on first use. */
@Composable
private fun GoogleButton(onError: (String?) -> Unit) {
    var busy by remember { mutableStateOf(false) }
    val google = Backend.client.composeAuth.rememberSignInWithGoogle(
        onResult = { result ->
            busy = false
            when (result) {
                is NativeSignInResult.Success -> onError(null)
                is NativeSignInResult.ClosedByUser -> Unit
                is NativeSignInResult.Error -> onError("Google sign-in failed: ${result.message}")
                is NativeSignInResult.NetworkError -> onError("No connection. Check your internet and try again.")
            }
        },
    )
    SecondaryButton(
        text = if (busy) "Opening Google…" else "Continue with Google",
        enabled = !busy,
        onClick = { busy = true; onError(null); google.startFlow() },
    )
}

@Composable
private fun OrDivider() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        HorizontalDivider(Modifier.weight(1f))
        Text("or use email", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider(Modifier.weight(1f))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryPicker(categories: List<Category>, picked: MutableList<String>) {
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

/** Worker app, first Google sign-in: choose the work you do (saved in the worker project). */
@Composable
private fun WorkerSetupScreen(profile: Profile, onDone: () -> Unit) {
    val picked = remember { mutableStateListOf<String>() }
    var categories by remember { mutableStateOf<List<Category>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { categories = runCatching { Api.categories() }.getOrDefault(emptyList()) }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Text("Welcome${profile.fullName.takeIf { it.isNotBlank() }?.let { ", ${it.substringBefore(' ')}" } ?: ""}",
            fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
        Text("Set up your worker account. What work do you do?", color = MaterialTheme.colorScheme.onSurfaceVariant)
        CategoryPicker(categories, picked)
        error?.let { Banner(it, BannerKind.Error) }
        PrimaryButton(
            text = "Continue",
            loading = busy,
            enabled = picked.isNotEmpty(),
            onClick = {
                busy = true; error = null
                scope.launch {
                    runCatching { Api.setMyCategories(picked.toList()) }
                        .onSuccess { onDone() }
                        .onFailure { error = it.friendly() }
                    busy = false
                }
            },
        )
        SignOutLink()
    }
}

/** Everyone must verify a mobile number by SMS code before using the app. */
@Composable
private fun PhoneVerifyScreen(profile: Profile, onVerified: () -> Unit) {
    // Pre-fill with the number typed at sign-up, shown in local format (0123456789).
    var phone by remember { mutableStateOf(profile.phone?.let { if (it.startsWith("+60")) "0" + it.drop(3) else it } ?: "") }
    var sentTo by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var cooldown by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(cooldown) { if (cooldown > 0) { delay(1000); cooldown-- } }

    fun send() {
        val e164 = toMalaysianE164(phone)
        if (e164 == null) { error = "Enter a valid Malaysian mobile number, e.g. 012-345 6789"; return }
        busy = true; error = null
        scope.launch {
            runCatching { Api.sendPhoneCode(e164) }
                .onSuccess { sentTo = e164; code = ""; cooldown = 60 }
                .onFailure { error = it.friendly() }
            busy = false
        }
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Text("Verify your phone", fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
        Text(
            "TukangGo needs a verified mobile number so workers and customers can reach each other safely.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val target = sentTo
        if (target == null) {
            OutlinedTextField(
                phone, { phone = it.filter { c -> c.isDigit() || c in "+- " } },
                label = { Text("Mobile number") }, placeholder = { Text("012-345 6789") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth(),
            )
            error?.let { Banner(it, BannerKind.Error) }
            PrimaryButton(text = "Send code", loading = busy, enabled = phone.isNotBlank(), onClick = { send() })
        } else {
            Text("We sent a 6-digit code to $target.")
            OutlinedTextField(
                code, { code = it.filter(Char::isDigit).take(6) },
                label = { Text("6-digit code") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth(),
            )
            error?.let { Banner(it, BannerKind.Error) }
            PrimaryButton(
                text = "Verify",
                loading = busy,
                enabled = code.length == 6,
                onClick = {
                    busy = true; error = null
                    scope.launch {
                        runCatching { Api.verifyPhoneCode(target, code) }
                            .onSuccess { onVerified() }
                            .onFailure { error = if (it.friendly().contains("expired", true) || it.friendly().contains("invalid", true))
                                "That code is wrong or has expired. Check it, or send a new one." else it.friendly() }
                        busy = false
                    }
                },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { sentTo = null; error = null }) { Text("Change number") }
                TextButton(onClick = { send() }, enabled = cooldown == 0 && !busy) {
                    Text(if (cooldown > 0) "Resend in ${cooldown}s" else "Resend code")
                }
            }
        }
        SignOutLink()
    }
}

/** "012-345 6789" / "60123456789" / "+60123456789" -> "+60123456789"; null if it isn't a Malaysian mobile. */
fun toMalaysianE164(input: String): String? {
    val digits = input.filter(Char::isDigit)
    val local = when {
        digits.startsWith("60") -> digits.drop(2)
        digits.startsWith("0") -> digits.drop(1)
        else -> digits
    }
    // Malaysian mobiles: 1x followed by 7–8 digits (e.g. 12-345 6789, 11-2345 6789).
    return if (local.startsWith("1") && local.length in 9..10) "+60$local" else null
}

@Composable
private fun SignOutLink() {
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        TextButton(onClick = { scope.launch { runCatching { Api.signOut() } } }) { Text("Sign out") }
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
