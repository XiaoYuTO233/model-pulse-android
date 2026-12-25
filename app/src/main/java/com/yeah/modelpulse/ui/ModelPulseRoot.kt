package com.yeah.modelpulse.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.yeah.modelpulse.R
import com.yeah.modelpulse.ui.compare.CompareScreen
import com.yeah.modelpulse.ui.settings.SettingsScreen
import com.yeah.modelpulse.ui.timeline.TimelineScreen
import com.yeah.modelpulse.ui.vendors.VendorDetailScreen
import com.yeah.modelpulse.ui.vendors.VendorsScreen
import kotlinx.serialization.Serializable

@Serializable object TimelineRoute
@Serializable object VendorsRoute
@Serializable data class VendorDetailRoute(val vendorId: String)
@Serializable object CompareRoute
@Serializable object SettingsRoute

private data class TopLevelTab(
    val route: Any,
    @param:StringRes val label: Int,
    val icon: ImageVector,
)

@Suppress("DEPRECATION")
private val tabs = listOf(
    TopLevelTab(TimelineRoute, R.string.tab_timeline, Icons.Filled.DateRange),
    TopLevelTab(VendorsRoute, R.string.tab_vendors, Icons.Filled.List),
    TopLevelTab(CompareRoute, R.string.tab_compare, Icons.Filled.Star),
)

@Composable
fun ModelPulseRoot() {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val destination = backStackEntry?.destination
    val showBottomBar = tabs.any { tab -> destination?.hierarchy?.any { it.hasRoute(tab.route::class) } == true }

    val openSettings: () -> Unit = { navController.navigate(SettingsRoute) { launchSingleTop = true } }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    tabs.forEach { tab ->
                        val selected = destination?.hierarchy?.any { it.hasRoute(tab.route::class) } == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(tab.route) {
                                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            label = { Text(stringResource(tab.label)) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = TimelineRoute,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable<TimelineRoute> { TimelineScreen(onOpenSettings = openSettings) }
            composable<VendorsRoute> {
                VendorsScreen(
                    onOpenSettings = openSettings,
                    onVendorClick = { vendorId ->
                        navController.navigate(VendorDetailRoute(vendorId)) { launchSingleTop = true }
                    },
                )
            }
            composable<VendorDetailRoute> { entry ->
                val route = entry.toRoute<VendorDetailRoute>()
                VendorDetailScreen(
                    vendorId = route.vendorId,
                    onBack = { navController.popBackStack() },
                )
            }
            composable<CompareRoute> { CompareScreen(onOpenSettings = openSettings) }
            composable<SettingsRoute> { SettingsScreen(onBack = { navController.popBackStack() }) }
        }
    }
}
