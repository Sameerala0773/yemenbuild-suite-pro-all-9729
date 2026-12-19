package com.aistudio.mobile.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.aistudio.mobile.ui.screens.ChatScreen
import com.aistudio.mobile.ui.screens.HistoryScreen
import com.aistudio.mobile.ui.screens.MediaStudioScreen
import com.aistudio.mobile.ui.screens.RunSettingsSheet
import com.aistudio.mobile.ui.screens.SettingsScreen
import com.aistudio.mobile.ui.screens.SuperToolsScreen
import com.aistudio.mobile.ui.screens.WebSessionScreen
import com.aistudio.mobile.ui.viewmodel.MainViewModel

sealed class AppTab(val route: String, val label: String, val icon: ImageVector) {
    data object Chat : AppTab("chat", "المحادثة", Icons.Default.Chat)
    data object Tools : AppTab("tools", "الأدوات", Icons.Default.Build)
    data object Media : AppTab("media", "الوسائط", Icons.Default.AutoAwesome)
    data object WebSession : AppTab("web_session", "الجلسة", Icons.Default.Language)
    data object History : AppTab("history", "السجل", Icons.Default.History)
    data object Settings : AppTab("settings", "الإعدادات", Icons.Default.Settings)
}

@Composable
fun AppNavHost(viewModel: MainViewModel) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val bannerMessage by viewModel.bannerMessage.collectAsState()
    val models by viewModel.models.collectAsState()
    val runSettings by viewModel.runSettings.collectAsState()
    var showRunSettings by remember { mutableStateOf(false) }

    val tabs = listOf(AppTab.Chat, AppTab.Tools, AppTab.WebSession, AppTab.Media, AppTab.Settings)
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    LaunchedEffect(bannerMessage) {
        val msg = bannerMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearBanner()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = currentRoute == tab.route,
                        onClick = {
                            navController.navigate(tab.route) {
                                popUpTo(AppTab.Chat.route) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = AppTab.Chat.route,
            modifier = Modifier.padding(padding)
        ) {
            composable(AppTab.Chat.route) {
                ChatScreen(
                    viewModel = viewModel,
                    onOpenRunSettings = { showRunSettings = true },
                    onGoToSettings = { navController.navigate(AppTab.Settings.route) },
                    onOpenWebSession = { navController.navigate(AppTab.WebSession.route) }
                )
            }
            composable(AppTab.Tools.route) {
                SuperToolsScreen(
                    viewModel = viewModel,
                    onRunPromptInChat = { prompt ->
                        viewModel.runHeliumFullTask(prompt)
                        navController.navigate(AppTab.Chat.route) {
                            popUpTo(AppTab.Chat.route) { inclusive = true }
                        }
                    }
                )
            }
            composable(AppTab.WebSession.route) {
                WebSessionScreen()
            }
            composable(AppTab.Media.route) {
                MediaStudioScreen(viewModel = viewModel)
            }
            composable(AppTab.History.route) {
                HistoryScreen(
                    viewModel = viewModel,
                    onOpenSession = { session ->
                        viewModel.openSession(session)
                        navController.navigate(AppTab.Chat.route) {
                            popUpTo(AppTab.Chat.route) { inclusive = true }
                        }
                    }
                )
            }
            composable(AppTab.Settings.route) {
                SettingsScreen(viewModel = viewModel)
            }
        }
    }

    if (showRunSettings) {
        RunSettingsSheet(
            models = models,
            initialSettings = runSettings,
            onSave = { viewModel.updateRunSettings(it) },
            onDismiss = { showRunSettings = false }
        )
    }
}
