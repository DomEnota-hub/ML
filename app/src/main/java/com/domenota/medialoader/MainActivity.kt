package com.domenota.medialoader

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.domenota.medialoader.core.logging.AppLog
import com.domenota.medialoader.core.logging.ProcessExitDiagnostics
import com.domenota.medialoader.data.instagramprofile.InstagramProfileController
import com.domenota.medialoader.ui.MediaLoaderApp
import com.domenota.medialoader.data.playback.AudioWaveformPrecompute
import com.domenota.medialoader.ui.theme.MediaLoaderTheme
import com.domenota.medialoader.data.share.InstagramShareActivity
import com.domenota.medialoader.data.share.InstagramShareRouting

class MainActivity : ComponentActivity() {
    private var currentPlayerRequests by mutableStateOf(com.domenota.medialoader.data.playback.CurrentPlayerRequestState())
    private fun acceptCurrentPlayer(incoming:Intent?) {
        val next=currentPlayerRequests.accept(incoming?.action)
        if(next!=currentPlayerRequests) {
            currentPlayerRequests=next
            // Consume the incoming action before any recreation; pending state is saved separately.
            setIntent(Intent(this,MainActivity::class.java).setAction(Intent.ACTION_MAIN))
        }
    }
    private var floatingVideoRequest by mutableStateOf<String?>(null)
    private fun acceptFloatingVideo(incoming: Intent?): Boolean {
        val service = com.domenota.medialoader.data.playback.FloatingVideoService
        if (incoming?.action != service.ACTION_EXPAND) return false
        floatingVideoRequest = incoming.getStringExtra(service.EXTRA_HANDOFF_TOKEN)
            ?.takeIf { service.pendingHandoff(it) != null }
        setIntent(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
        return true
    }
    private fun acceptTaskNotification(incoming:Intent?) {
        if(com.domenota.medialoader.data.tasks.TaskNotificationNavigation.accept(incoming))
            setIntent(Intent(this,MainActivity::class.java).setAction(Intent.ACTION_MAIN))
    }
    private var sharedText by mutableStateOf<String?>(null)
    private var sharedTextGeneration by mutableIntStateOf(0)
    private var wasForeground = false
    private var shortcutMode by mutableStateOf<com.domenota.medialoader.data.library.AppMode?>(null)
    private var shortcutGeneration by mutableIntStateOf(0)
    private var openDuplicates by mutableStateOf(false)
    private fun acceptModeShortcut(incoming: Intent?) {
        com.domenota.medialoader.data.library.ModeShortcuts.mode(incoming?.action)?.let {
            openDuplicates = incoming?.action == com.domenota.medialoader.data.library.DuplicateBackgroundScan.OPEN_ACTION || incoming?.action == com.domenota.medialoader.data.library.VisualDuplicateBackgroundScan.OPEN_ACTION
            shortcutMode = it; shortcutGeneration++
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val startupAt = android.os.SystemClock.uptimeMillis()
        AppLog.init(applicationContext)
        AppLog.d("App","ACTIVITY_CREATE restored=${savedInstanceState!=null} effectiveTheme=${if(com.domenota.medialoader.ui.theme.appThemeIsDark(this))"dark" else "light"}")
        com.domenota.medialoader.core.logging.PerformanceLog.begin("activity_create")
        super.onCreate(savedInstanceState)
        // Start loading the saved library selection off main while the rest of
        // the Activity is initialized. Never paint a guessed mode or source.
        val launchSettings = lifecycleScope.async(Dispatchers.IO) {
            val started=android.os.SystemClock.elapsedRealtime()
            com.domenota.medialoader.data.library.LibraryPreferences(applicationContext).launchSettings().also {
                AppLog.i("App","Library launch settings · result=READY · ms=${android.os.SystemClock.elapsedRealtime()-started}")
            }
        }
        lifecycleScope.launch(Dispatchers.IO) {
            val settings=launchSettings.await()
            if(settings.mode==com.domenota.medialoader.data.library.AppMode.GALLERY)
                com.domenota.medialoader.data.library.GalleryStartupCatalog.warmExisting(applicationContext)
        }
        // Deny at startup; the public-frame policy grants Recents only after a safe rendered frame.
        if(android.os.Build.VERSION.SDK_INT>=33)setRecentsScreenshotEnabled(false)
        currentPlayerRequests=com.domenota.medialoader.data.playback.CurrentPlayerRequestState.restore(savedInstanceState)
        acceptTaskNotification(intent)
        acceptCurrentPlayer(intent)
        floatingVideoRequest = savedInstanceState?.getString("floating_video_handoff")
            ?.takeIf { com.domenota.medialoader.data.playback.FloatingVideoService.pendingHandoff(it) != null }
        acceptFloatingVideo(intent)
        lifecycleScope.launch(Dispatchers.IO) { ProcessExitDiagnostics.recordPreviousExits(applicationContext) }
        lifecycleScope.launch(Dispatchers.IO) {
            // Remove only the retired 1.7.182 derived index, never original media.
            com.domenota.medialoader.data.library.RetiredAlbumCleanup.run(applicationContext)
        }
        if (savedInstanceState == null && forwardAutomaticShare(intent, false)) {
            finish()
            return
        }
        com.domenota.medialoader.core.logging.PerformanceLog.start()
        com.domenota.medialoader.ui.theme.edgeToEdgeWindow(window, dark = com.domenota.medialoader.ui.theme.appThemeIsDark(this))
        val archivePrefs = getSharedPreferences("module_archive", MODE_PRIVATE)
        if (!archivePrefs.getBoolean("instagram_profile_disabled", false)) {
            val controller = InstagramProfileController(applicationContext)
            controller.store.jobs().forEach { controller.cancel(it.id) }
            archivePrefs.edit().putBoolean("instagram_profile_disabled", true).apply()
        }
        // A recreated activity (rotation) must not re-import the link the user already saw.
        if (savedInstanceState == null) {
            acceptModeShortcut(intent)
            textFrom(intent)?.let {
                sharedText = it
                sharedTextGeneration++
            }
        }
        lifecycleScope.launch {
            val initialLibrarySettings=launchSettings.await()
            if(isFinishing||isDestroyed)return@launch
            // Start the same activity-owned models before Compose constructs
            // navigation, archive UI, themes and the root library collectors.
            // Their eager durable metadata flows can run during first layout.
            // Do not guess a restored route or start another mode's provider.
            val appMode=com.domenota.medialoader.data.library.AppMode.GALLERY
            if(savedInstanceState==null&&initialLibrarySettings.mode==appMode&&
                (shortcutMode==null||shortcutMode==appMode)&&!openDuplicates&&
                sharedText==null&&floatingVideoRequest==null&&currentPlayerRequests.pending==0) {
                val started=android.os.SystemClock.elapsedRealtime()
                val models=ViewModelProvider(this@MainActivity)
                val library=models[com.domenota.medialoader.ui.LibraryViewModel::class.java]
                library.setForegroundLibraryMode(appMode)
                models[com.domenota.medialoader.ui.MediaLoaderViewModel::class.java]
                if(initialLibrarySettings.gallery==com.domenota.medialoader.data.library.LibrarySource.PHONE&&
                    listOf(com.domenota.medialoader.core.model.MediaType.PHOTO,
                        com.domenota.medialoader.core.model.MediaType.VIDEO).all { kind ->
                        com.domenota.medialoader.data.library.PhoneMediaLibrary.canReadMissingMetadata(
                            kind,android.os.Build.VERSION.SDK_INT) {
                            androidx.core.content.ContextCompat.checkSelfPermission(this@MainActivity,it)==
                                android.content.pm.PackageManager.PERMISSION_GRANTED
                        }
                    })library.refresh(appMode)
                AppLog.d("Library","Gallery early models · ms=${android.os.SystemClock.elapsedRealtime()-started}")
            }
            setContent {
                com.domenota.medialoader.ui.model.FileNameDisplayProvider {
                    MediaLoaderTheme {
                        MediaLoaderApp(
                            initialLibrarySettings = initialLibrarySettings,
                            floatingVideoRequest = floatingVideoRequest,
                            onFloatingVideoRequestConsumed = { token -> if (floatingVideoRequest == token) floatingVideoRequest = null },
                            currentPlayerRequest = currentPlayerRequests.pending,
                            onCurrentPlayerRequestConsumed = { request -> currentPlayerRequests=currentPlayerRequests.consume(request) },
                            shortcutMode = shortcutMode,
                            shortcutGeneration = shortcutGeneration,
                            shortcutDuplicates = openDuplicates,
                            onShortcutConsumed = { shortcutMode = null },
                            sharedText = sharedText,
                            sharedTextGeneration = sharedTextGeneration,
                            onSharedTextConsumed = { sharedText = null },
                        )
                    }
                }
            }
            window.decorView.doOnPreDraw {
                com.domenota.medialoader.core.logging.PerformanceLog.end("activity_first_pre_draw", startupAt)
                com.domenota.medialoader.core.logging.GalleryStartupTrace.report(
                    com.domenota.medialoader.core.logging.GalleryStartupTrace.Stage.FIRST_FRAME, once = true)
                lifecycleScope.launch(Dispatchers.IO) {
                    runCatching { AudioWaveformPrecompute.schedule(applicationContext) }
                        .onFailure { AppLog.w("AudioWaveform", "Background scan deferred: ${it.javaClass.simpleName}") }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (acceptFloatingVideo(intent)) return
        acceptTaskNotification(intent)
        acceptCurrentPlayer(intent)
        if (forwardAutomaticShare(intent, !wasForeground)) return
        acceptModeShortcut(intent)
        textFrom(intent)?.let {
            sharedText = it
            sharedTextGeneration++
            AppLog.i("App", "Received shared text intent · generation=$sharedTextGeneration")
        }
    }

    override fun onSaveInstanceState(outState:Bundle) {
        currentPlayerRequests.save(outState)
        outState.putString("floating_video_handoff", floatingVideoRequest)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        com.domenota.medialoader.ui.components.SharedMediaThumbnailBudget.foreground()
        com.domenota.medialoader.core.logging.PerformanceLog.start()
    }
    override fun onPause() {
        com.domenota.medialoader.ui.components.PrivateWindowProtection.pause(this)
        super.onPause()
    }
    override fun onWindowFocusChanged(hasFocus:Boolean) {
        com.domenota.medialoader.ui.components.PrivateWindowProtection.focus(this,hasFocus)
        super.onWindowFocusChanged(hasFocus)
    }
    override fun onDestroy() {
        if(isFinishing&&!isChangingConfigurations)
            com.domenota.medialoader.data.privatevault.privateDiagnosticSession.deactivate()
        super.onDestroy()
    }
    override fun onStop() {
        com.domenota.medialoader.core.logging.PerformanceLog.stop()
        wasForeground = false
        if(!isChangingConfigurations)com.domenota.medialoader.ui.components.SharedMediaThumbnailBudget.background()
        super.onStop()
    }
    override fun onTrimMemory(level:Int) {
        super.onTrimMemory(level)
        com.domenota.medialoader.ui.components.SharedMediaThumbnailBudget.trim(level)
    }

    override fun onResume() { super.onResume(); wasForeground = true }

    private fun forwardAutomaticShare(incoming: Intent?, returnToSource: Boolean): Boolean {
        if (InstagramShareRouting.automaticUrl(this, incoming) == null) return false
        AppLog.i("Share", "Automatic route · entry=MainActivity · returnToSource=$returnToSource")
        startActivity(Intent(this, InstagramShareActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, incoming?.getStringExtra(Intent.EXTRA_TEXT))
            putExtra(InstagramShareRouting.RETURN_TO_SOURCE, returnToSource)
        })
        // Recreating the existing main window must not import or schedule this intent again.
        setIntent(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
        return true
    }

    private fun textFrom(intent: Intent?): String? =
        intent?.takeIf { it.action == Intent.ACTION_SEND && it.type == "text/plain" }
            ?.getStringExtra(Intent.EXTRA_TEXT)
}
