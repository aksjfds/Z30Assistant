package local.z30.assistant.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.*
import local.z30.assistant.R
import local.z30.assistant.camera.SessionState
import local.z30.assistant.ui.album.AlbumScreen
import local.z30.assistant.ui.camera.*
import local.z30.assistant.ui.edit.*
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import local.z30.assistant.ui.theme.Dimensions
import local.z30.assistant.ui.transfer.TransferScreen

private enum class Tab(val route: String, val label: Int, val icon: Int) {
    Camera("camera", R.string.camera, R.drawable.ic_camera),
    Album("album", R.string.album, R.drawable.ic_album),
    Transfer("transfer", R.string.transfer, R.drawable.ic_transfer),
    Edit("edit", R.string.edit, R.drawable.ic_edit)
}

private fun NavHostController.select(tab: Tab) {
    if (currentDestination?.route == tab.route) return
    navigate(tab.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
fun Z30Navigation(container: AppContainer) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val current = Tab.entries.find { it.route == entry?.destination?.route }
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val editor: EditModel = androidx.lifecycle.viewmodel.compose.viewModel(factory = viewModelFactory {
        initializer { EditModel(container,context) }
    })
    val fullEdit = entry?.destination?.route?.startsWith("edit/") == true
    fun openEditor() = nav.navigate("edit/session/current") { launchSingleTop = true }
    fun export() = nav.navigate("edit/export/current") { launchSingleTop = true }
    val requested by container.openTransfer.collectAsStateWithLifecycle()
    LaunchedEffect(requested) {
        if (requested) {
            nav.select(Tab.Transfer)
            container.openTransfer.value = false
        }
    }
    val mock = container.sessions.simulated
    val vm: CameraViewModel = androidx.lifecycle.viewmodel.compose.viewModel(
        factory = CameraViewModel.factory(container.sessions)
    )
    val session by container.sessions.state.collectAsStateWithLifecycle()
    val status = when (session) {
        is SessionState.Opening, is SessionState.Retrying -> R.string.connecting
        is SessionState.Ready -> R.string.connected
        else -> R.string.not_connected
    }

    Scaffold(
        topBar = {
            if (fullEdit && mock) Text(stringResource(R.string.device_label),
                Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(horizontal = Dimensions.edge),color = MaterialTheme.colorScheme.primary)
            if (!fullEdit) Row(
                Modifier.fillMaxWidth().windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                ).heightIn(min = Dimensions.toolbar).padding(horizontal = Dimensions.edge),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.device_label), color = MaterialTheme.colorScheme.primary)
                val retry = session as? SessionState.Retrying
                if (retry == null) Text(stringResource(status), color = MaterialTheme.colorScheme.secondary)
                else TextButton(onClick = vm::disconnect) { Text("正在重连 ${retry.attempt}/3 · 停止") }
            }
        },
        bottomBar = {
            if (current != null) NavigationBar(
                modifier = Modifier.heightIn(min = Dimensions.navigation),
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = current == tab,
                        onClick = { nav.select(tab) },
                        icon = { Icon(painterResource(tab.icon), null) },
                        label = { Text(stringResource(tab.label)) },
                        modifier = Modifier.testTag("tab." + tab.route),
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    )
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = Tab.Camera.route,
            modifier = Modifier.padding(padding).consumeWindowInsets(padding)
        ) {
            composable(Tab.Camera.route) {
                val latest by container.remoteSummary.collectAsStateWithLifecycle()
                val running by container.transfers.running.collectAsStateWithLifecycle()
                var disconnect by remember { mutableStateOf(false) }
                if (disconnect) AlertDialog(onDismissRequest = { disconnect = false },
                    title = { Text("断开连接？") }, text = { Text("当前文件需重新下载") },
                    confirmButton = { TextButton({ disconnect = false; vm.disconnect() }) { Text("断开连接") } },
                    dismissButton = { TextButton({ disconnect = false }) { Text("继续传输") } })
                CameraScreen(
                    summary = latest?.takeIf { it.first == (session as? SessionState.Ready)?.device?.epoch }
                        ?.second?.mapNotNull { p ->
                            local.z30.assistant.camera.Dial.entries.find { it.id == p.id }?.let { it.label + " " + it.display(p.current) }
                        }?.joinToString("  ").orEmpty(),
                    mock = mock, session = session, last = container.sessions.lastMethod,
                    onGuide = { nav.navigate("camera/connect/" + it.name) { launchSingleTop = true } },
                    onConnect = vm::connectSample, onDisconnect = { if (running) disconnect = true else vm.disconnect() }, onBrowse = { nav.select(Tab.Album) },
                    onTools = { nav.navigate("advanced/home") { launchSingleTop = true } },
                    onRemote = { nav.navigate("camera/remote") { launchSingleTop = true } }
                )
            }
            composable("camera/connect/{method}") { page ->
                val method = page.arguments?.getString("method")
                val guide = Guide.entries.firstOrNull { it.name == method }
                if (guide != null && !mock) {
                    GuideScreen(guide, session, vm) { nav.popBackStack() }
                } else {
                    LaunchedEffect(page) { nav.popBackStack() }
                }
            }
            composable("camera/remote") {
                RemoteScreen(container, { nav.navigate("advanced/remote") { launchSingleTop = true } }) { nav.popBackStack() }
            }
            composable("advanced/{source}") { page ->
                local.z30.assistant.ui.shoot.AdvancedScreen(container, page.arguments?.getString("source") == "remote") {
                    nav.popBackStack()
                }
            }
            composable(Tab.Album.route) { AlbumScreen(container, { nav.select(Tab.Transfer) }) { nav.select(Tab.Camera) } }
            composable(Tab.Transfer.route) {
                TransferScreen(container, { task ->
                    if (!editor.busy && !editor.running) {
                        editor.clear()
                        openEditor()
                        editor.select(listOf(task.pick()),auto = {})
                    }
                }) { nav.select(Tab.Album) }
            }
            composable(Tab.Edit.route) { EditScreen(editor,{ if (nav.currentDestination?.route == Tab.Edit.route) openEditor() },::export) }
            composable("edit/session/{draftId}") {
                if (editor.base == null) EditScreen(editor,{},::export) { nav.popBackStack() }
                else Editor(editor,::export) { nav.popBackStack() }
            }
            composable("edit/export/{batchId}") {
                ExportScreen(editor,{ nav.popBackStack() }) {
                    val session = nav.previousBackStackEntry?.destination?.route == "edit/session/{draftId}"
                    nav.popBackStack()
                    if (session) nav.popBackStack()
                }
            }
        }
    }
}
