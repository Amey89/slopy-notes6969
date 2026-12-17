package com.example

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.example.ui.components.QuickShareLinkSheet
import com.example.ui.model.PendingSharePayload
import com.example.ui.model.Screen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.NoteEditScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TaskEditScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.appBackground
import com.example.ui.viewmodel.NotesTasksViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: NotesTasksViewModel by viewModels()
    private val intentState = mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            intentState.value = intent
        }

        setContent {
            val darkModeSetting by viewModel.darkModeSetting.collectAsState()
            val themePreset by viewModel.themePreset.collectAsState()
            val backgroundPattern by viewModel.backgroundPattern.collectAsState()
            val currentIntent by intentState

            val isDark = when (darkModeSetting) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }

            MyApplicationTheme(
                darkTheme = isDark,
                themePreset = themePreset
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .appBackground(themePreset, backgroundPattern)
                    ) {
                        MainAppNav(
                            viewModel = viewModel,
                            currentIntent = currentIntent,
                            referrerHost = referrer?.host ?: callingPackage,
                            onReturnToBrowsing = {
                                moveTaskToBack(true)
                                finish()
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intentState.value = intent
    }
}

@Composable
fun MainAppNav(
    viewModel: NotesTasksViewModel,
    currentIntent: Intent?,
    referrerHost: String? = null,
    onReturnToBrowsing: () -> Unit = {}
) {
    val currentScreen by viewModel.currentScreen.collectAsState()
    val pendingSharePayload by viewModel.pendingSharePayload.collectAsState()
    var savedRoute by rememberSaveable { mutableStateOf("HOME") }
    var savedEditItemId by rememberSaveable { mutableLongStateOf(0L) }

    val navigateToScreen: (Screen) -> Unit = { target ->
        savedRoute = when (target) {
            is Screen.Home -> "HOME"
            is Screen.NoteEdit -> "NOTE_EDIT"
            is Screen.TaskEdit -> "TASK_EDIT"
            is Screen.Settings -> "SETTINGS"
        }
        savedEditItemId = when (target) {
            is Screen.NoteEdit -> target.note?.id ?: 0L
            is Screen.TaskEdit -> target.taskWithSubtasks?.task?.id ?: 0L
            else -> 0L
        }
        viewModel.navigateTo(target)
    }

    // Restore active screen after OS process death (on normal rotation/recreation ViewModel already preserves currentScreen)
    LaunchedEffect(Unit) {
        if (viewModel.currentScreen.value is Screen.Home && savedRoute != "HOME") {
            when (savedRoute) {
                "NOTE_EDIT" -> {
                    val existing = if (savedEditItemId > 0L) viewModel.getNoteDirect(savedEditItemId) else null
                    viewModel.navigateTo(Screen.NoteEdit(existing))
                }
                "TASK_EDIT" -> {
                    val existing = if (savedEditItemId > 0L) viewModel.getTaskDirect(savedEditItemId) else null
                    viewModel.navigateTo(Screen.TaskEdit(existing))
                }
                "SETTINGS" -> viewModel.navigateTo(Screen.Settings)
            }
        }
    }

    val context = LocalContext.current
    val allTags by viewModel.allTags.collectAsState()

    // Show toast for link saving or sync notifications
    LaunchedEffect(Unit) {
        viewModel.shareToastEvent.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    // System Back gesture & back button navigation for Settings
    // (NoteEditScreen and TaskEditScreen manage their own auto-saving BackHandler)
    BackHandler(enabled = currentScreen is Screen.Settings) {
        navigateToScreen(Screen.Home)
    }

    // Check & request notification permissions for Android 13+
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    LaunchedEffect(Unit) {
        if (!viewModel.hasCheckedStartupPermissions) {
            viewModel.hasCheckedStartupPermissions = true
            kotlinx.coroutines.delay(350)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val hasPerm = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!hasPerm) {
                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }

        // Automatic Google Drive sync on app open if user enabled the toggle
        viewModel.checkAndPerformDriveAutoSync()
    }

    // Handle incoming Intents (Quick-add from widget, and ACTION_SEND from external apps)
    LaunchedEffect(currentIntent) {
        val intent = currentIntent ?: return@LaunchedEffect

        // 1. Quick-add from widget
        if (intent.getBooleanExtra("ACTION_QUICK_ADD", false)) {
            intent.removeExtra("ACTION_QUICK_ADD")
            navigateToScreen(Screen.TaskEdit(null))
        }

        // 2. Android Share sheet (Share link/text to our app -> Quick Metadata & 1-Tap Tag Selection)
        if (intent.action == Intent.ACTION_SEND) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                ?: ""
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
            val sourcePkg = intent.getStringExtra(Intent.EXTRA_REFERRER_NAME)
                ?: referrerHost
                ?: (context as? Activity)?.referrer?.host
            // Consume action so configuration changes don't re-trigger
            intent.action = null
            if (sharedText.isNotBlank()) {
                viewModel.setPendingSharePayload(
                    PendingSharePayload(
                        sharedText = sharedText,
                        subject = subject,
                        sourcePackage = sourcePkg
                    )
                )
            }
        }
    }

    // Show Quick Share & 1-Tap Tag Auto-Save Sheet when sharing from another app
    val activeShare = pendingSharePayload
    if (activeShare != null) {
        QuickShareLinkSheet(
            sharedText = activeShare.sharedText,
            subject = activeShare.subject,
            sourcePackage = activeShare.sourcePackage,
            allTags = allTags,
            onSaveAndContinueBrowsing = { resolvedMetadata, customTitle, selectedTags, targetSubfolderId ->
                viewModel.setPendingSharePayload(null)
                viewModel.saveQuickSharedLinkAndContinue(
                    sharedText = activeShare.sharedText,
                    subject = activeShare.subject,
                    sourcePackage = activeShare.sourcePackage,
                    resolvedMetadata = resolvedMetadata,
                    customTitle = customTitle,
                    selectedTags = selectedTags,
                    targetSubfolderId = targetSubfolderId,
                    onSaved = {
                        onReturnToBrowsing()
                    }
                )
            },
            onDismiss = {
                viewModel.setPendingSharePayload(null)
            }
        )
    }

    Crossfade(
        targetState = currentScreen,
        animationSpec = tween(durationMillis = 120),
        label = "ScreenTransition"
    ) { screen ->
        when (screen) {
            is Screen.Home -> {
                HomeScreen(
                    viewModel = viewModel,
                    onOpenNote = { note -> navigateToScreen(Screen.NoteEdit(note)) },
                    onOpenTask = { task -> navigateToScreen(Screen.TaskEdit(task)) },
                    onOpenSettings = { navigateToScreen(Screen.Settings) }
                )
            }

            is Screen.NoteEdit -> {
                val allFolders by viewModel.allFolders.collectAsState()
                val selectedFolder by viewModel.selectedFolder.collectAsState()
                NoteEditScreen(
                    initialNote = screen.note,
                    allFolders = allFolders,
                    defaultFolderId = selectedFolder?.id,
                    viewModel = viewModel,
                    onSave = { title, content, tags, imageUris, colorIndex, isStarred, folderIds ->
                        viewModel.saveNoteWithFolders(
                            id = screen.note?.id ?: 0L,
                            title = title,
                            content = content,
                            tags = tags,
                            imageUris = imageUris,
                            colorIndex = colorIndex,
                            isStarred = isStarred,
                            folderIds = folderIds
                        )
                        navigateToScreen(Screen.Home)
                    },
                    onDismiss = { navigateToScreen(Screen.Home) }
                )
            }

            is Screen.TaskEdit -> {
                val allFolders by viewModel.allFolders.collectAsState()
                val selectedFolder by viewModel.selectedFolder.collectAsState()
                TaskEditScreen(
                    initialTaskWithSubtasks = screen.taskWithSubtasks,
                    allFolders = allFolders,
                    defaultFolderId = selectedFolder?.id,
                    viewModel = viewModel,
                    onSave = { title, desc, priority, dueDate, reminderTime, reminderEnabled, isStarred, subtasks, folderIds ->
                        viewModel.saveTaskWithFolders(
                            id = screen.taskWithSubtasks?.task?.id ?: 0L,
                            title = title,
                            description = desc,
                            priority = priority,
                            dueDate = dueDate,
                            reminderTime = reminderTime,
                            reminderEnabled = reminderEnabled,
                            isStarred = isStarred,
                            subtasks = subtasks,
                            folderIds = folderIds
                        )
                        navigateToScreen(Screen.Home)
                    },
                    onDismiss = { navigateToScreen(Screen.Home) }
                )
            }

            is Screen.Settings -> {
                SettingsScreen(
                    viewModel = viewModel,
                    onBack = { navigateToScreen(Screen.Home) }
                )
            }
        }
    }
}
