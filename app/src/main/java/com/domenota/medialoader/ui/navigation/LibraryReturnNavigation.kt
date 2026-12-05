package com.domenota.medialoader.ui.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination

/** Pop the existing Home entry: restoring a saved Home stack can reopen Settings. */
internal fun returnToLibrary(nav: NavController) {
    if (nav.currentDestination?.route == AppDestination.Home.route) return
    if (!nav.popBackStack(AppDestination.Home.route, false)) nav.navigate(AppDestination.Home.route) {
        launchSingleTop = true
    }
}

/** Drawer transitions are limited to the two existing top-level route entries.
 * Save Downloads when leaving, and restore only Downloads when returning. */
internal fun returnDrawerHome(nav:NavController){
    if(nav.currentDestination?.route==AppDestination.Home.route)return
    if(!nav.popBackStack(AppDestination.Home.route,false,saveState=true))
        nav.navigate(AppDestination.Home.route){launchSingleTop=true}
}
internal fun openDrawerDownloads(nav:NavController){
    if(nav.currentDestination?.route==AppDestination.Downloads.route)return
    nav.navigate(AppDestination.Downloads.route){launchSingleTop=true;restoreState=true}
}

/** Bottom navigation must address the existing Home entry, not restore a saved child stack. */
internal fun navigateBottomTab(
    nav: NavController,
    destination: AppDestination,
    libraryMode: Boolean,
    onDownloadsTop: () -> Unit,
) {
    val current = nav.currentDestination?.route
    when {
        BottomTabPolicy.shouldScrollDownloadsToTop(current, destination) -> onDownloadsTop()
        current == destination.route -> Unit
        destination == AppDestination.Home -> {
            if (libraryMode) returnToLibrary(nav) else returnDrawerHome(nav)
        }
        else -> {
            nav.navigate(destination.route) {
                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
            // A saved top-level stack may also contain a Settings/child entry.
            // A tab click must reach the requested tab, not the restored child.
            if (nav.currentDestination?.route != destination.route) {
                if (!nav.popBackStack(destination.route, false)) {
                    nav.navigate(destination.route) { launchSingleTop = true }
                }
            }
        }
    }
}
