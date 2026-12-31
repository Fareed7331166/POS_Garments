package com.aurapos

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.aurapos.model.AppUser
import com.aurapos.model.Role
import com.aurapos.model.StaffMember
import com.aurapos.model.StoreSettings
import com.aurapos.ui.alterations.AlterationsScreen
import com.aurapos.ui.auth.LoginScreen
import com.aurapos.ui.components.LocalSnackbar
import com.aurapos.ui.components.Pill
import com.aurapos.ui.components.PosCard
import com.aurapos.ui.components.PrimaryButton
import com.aurapos.ui.customers.CustomersScreen
import com.aurapos.ui.dashboard.DashboardScreen
import com.aurapos.ui.help.HelpScreen
import com.aurapos.ui.pos.PosScreen
import com.aurapos.ui.products.ProductsScreen
import com.aurapos.ui.purchases.PurchasesScreen
import com.aurapos.ui.register.RegisterScreen
import com.aurapos.ui.reports.ReportsScreen
import com.aurapos.ui.returns.ReturnsScreen
import com.aurapos.ui.sales.SalesScreen
import com.aurapos.ui.settings.SettingsScreen
import com.aurapos.ui.staff.StaffScreen
import com.aurapos.ui.stock.StockScreen
import com.aurapos.ui.theme.PosColors
import com.aurapos.ui.theme.PosTheme
import com.aurapos.util.CurrencyConfig
import kotlinx.coroutines.launch

enum class Screen(val label: String) {
    DASHBOARD("Home"), SELL("Sell"), SALES("Sales"), RETURNS("Returns"), ALTERATIONS("Alterations"), CUSTOMERS("Customers"),
    PRODUCTS("Products"), STOCK("Stock"), PURCHASES("Purchases"), REGISTER("Register"), REPORTS("Reports"),
    STAFF("Staff"), SETTINGS("Settings"), HELP("Help"),
}

/** Which screens each role sees. Firestore rules enforce the same limits on the server. */
fun Role.screens(): List<Screen> = when (this) {
    Role.ADMIN -> Screen.entries
    Role.MANAGER -> Screen.entries - Screen.STAFF - Screen.SETTINGS
    Role.CASHIER -> listOf(Screen.SELL, Screen.SALES, Screen.RETURNS, Screen.ALTERATIONS, Screen.CUSTOMERS, Screen.REGISTER, Screen.HELP)
    Role.SALESMAN -> listOf(Screen.SELL, Screen.ALTERATIONS, Screen.CUSTOMERS, Screen.HELP)
    Role.TAILOR -> listOf(Screen.ALTERATIONS, Screen.HELP)
    Role.PENDING -> emptyList()
}

private sealed interface AuthState {
    data object Loading : AuthState
    data object SignedOut : AuthState
    data class SignedIn(val user: AppUser) : AuthState
}

@Composable
fun App(container: AppContainer) {
    setSingletonImageLoaderFactory { context ->
        ImageLoader.Builder(context).components { add(KtorNetworkFetcherFactory()) }.build()
    }
    CompositionLocalProvider(LocalAppContainer provides container) {
        PosTheme {
            var auth by remember { mutableStateOf<AuthState>(AuthState.Loading) }
            LaunchedEffect(Unit) {
                container.auth.currentUser.collect { user ->
                    auth = if (user == null) AuthState.SignedOut else AuthState.SignedIn(user)
                }
            }
            Surface(Modifier.fillMaxSize(), color = PosColors.Canvas) {
                Box(Modifier.safeDrawingPadding()) {
                    when (val a = auth) {
                        AuthState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = PosColors.Orange)
                        }
                        AuthState.SignedOut -> LoginScreen()
                        is AuthState.SignedIn -> key(a.user.uid) { StaffGate(a.user) }
                    }
                }
            }
        }
    }
}

/** Loads (or creates) the staff profile and shows the app only to approved, active staff. */
@Composable
private fun StaffGate(user: AppUser) {
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val member by remember { container.staff.member(user.uid) }.collectAsState(initial = null)
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        try {
            container.staff.ensureProfile(user.uid, user.email, container.pendingName)
        } catch (e: Throwable) {
            error = e.message
        }
    }
    val m = member
    when {
        m == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = PosColors.Orange)
                error?.let { Text("Couldn't load your profile: $it", Modifier.padding(16.dp), color = PosColors.Danger) }
            }
        }
        m.role == Role.PENDING || !m.active -> Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
            PosCard(Modifier.widthIn(max = 440.dp), padding = 24.dp) {
                Text(if (m.active) "Waiting for approval" else "Account deactivated", style = MaterialTheme.typography.titleLarge)
                Text(
                    if (m.active) "Ask the shop admin to open Staff and give ${m.email} a role. This screen updates by itself."
                    else "An admin has turned off sign-in for ${m.email}.",
                    color = PosColors.Muted, modifier = Modifier.padding(vertical = 12.dp),
                )
                PrimaryButton("Sign out", { scope.launch { container.auth.signOut() } }, Modifier.fillMaxWidth())
            }
        }
        else -> {
            LaunchedEffect(Unit) { container.staff.touchLogin(user.uid) }
            container.me = m
            // Screen state (cart, filters...) belongs to this person and role, and is dropped when either changes.
            key(m.role) {
                val owner = remember {
                    object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
                }
                DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
                CompositionLocalProvider(LocalViewModelStoreOwner provides owner) { MainShell(m) }
            }
        }
    }
}

@Composable
private fun MainShell(member: StaffMember) {
    val container = LocalAppContainer.current
    val snackbar = remember { SnackbarHostState() }
    val allowed = member.role.screens()
    val home = if (member.role == Role.TAILOR) Screen.ALTERATIONS else Screen.SELL
    var selected by rememberSaveable { mutableStateOf(home) }
    val screen = if (selected in allowed) selected else home
    val settings by remember { container.settings.settings() }.collectAsState(initial = StoreSettings())

    LaunchedEffect(settings.currencySymbol) { CurrencyConfig.symbol = settings.currencySymbol }
    LaunchedEffect(Unit) { container.syncErrors.collect { snackbar.showSnackbar(it) } }

    CompositionLocalProvider(LocalSnackbar provides snackbar) {
        Scaffold(
            containerColor = PosColors.Canvas,
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = { TopNav(settings.storeName, screen, allowed, { selected = it }, member) },
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                when (screen) {
                    Screen.DASHBOARD -> DashboardScreen()
                    Screen.SELL -> PosScreen()
                    Screen.SALES -> SalesScreen(onReturn = { container.returnRequest.value = it; selected = Screen.RETURNS })
                    Screen.RETURNS -> ReturnsScreen(onUseCredit = { container.creditRequest.value = it; selected = Screen.SELL })
                    Screen.ALTERATIONS -> AlterationsScreen()
                    Screen.CUSTOMERS -> CustomersScreen()
                    Screen.PRODUCTS -> ProductsScreen()
                    Screen.STOCK -> StockScreen()
                    Screen.PURCHASES -> PurchasesScreen()
                    Screen.REGISTER -> RegisterScreen()
                    Screen.REPORTS -> ReportsScreen()
                    Screen.STAFF -> StaffScreen()
                    Screen.SETTINGS -> SettingsScreen()
                    Screen.HELP -> HelpScreen(member.role)
                }
            }
        }
    }
}

@Composable
private fun TopNav(storeName: String, current: Screen, allowed: List<Screen>, onSelect: (Screen) -> Unit, member: StaffMember) {
    Surface(color = Color.White) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val words = storeName.trim().ifBlank { "AURA GARMENTS" }.split(" ")
                Text(
                    buildAnnotatedString {
                        append(words.dropLast(1).joinToString(" "))
                        if (words.size > 1) append(" ")
                        withStyle(SpanStyle(color = PosColors.Orange)) { append(words.last()) }
                    },
                    fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                UserMenu(member)
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) { allowed.forEach { s -> Pill(s.label, s == current, { onSelect(s) }) } }
            HorizontalDivider(color = PosColors.Border)
        }
    }
}

@Composable
private fun UserMenu(member: StaffMember) {
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    Box {
        Surface(onClick = { open = true }, shape = CircleShape, color = PosColors.Ink) {
            Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                Text(member.displayName.firstOrNull()?.uppercase() ?: "U", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.background(Color.White)) {
            Text("${member.displayName}  |  ${member.role.label}", Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.titleSmall)
            Text(member.email, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = PosColors.Muted)
            DropdownMenuItem(text = { Text("Sign out") }, onClick = { open = false; scope.launch { container.auth.signOut() } })
        }
    }
}
