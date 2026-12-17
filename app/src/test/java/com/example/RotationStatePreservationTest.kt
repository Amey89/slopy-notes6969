package com.example

import android.content.pm.ActivityInfo
import androidx.activity.viewModels
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.example.ui.model.Screen
import com.example.ui.viewmodel.NotesTasksViewModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RotationStatePreservationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun mainActivity_declares_rotation_configChanges() {
        val activity = composeRule.activity
        val info = activity.packageManager.getActivityInfo(activity.componentName, 0)
        assertTrue((info.configChanges and ActivityInfo.CONFIG_ORIENTATION) != 0)
        assertTrue((info.configChanges and ActivityInfo.CONFIG_SCREEN_SIZE) != 0)
        assertTrue((info.configChanges and ActivityInfo.CONFIG_SCREEN_LAYOUT) != 0)
    }

    @Test
    fun noteEditScreen_preserves_route_and_unsaved_text_across_activity_recreation() {
        composeRule.runOnUiThread {
            val vm: NotesTasksViewModel by composeRule.activity.viewModels()
            vm.navigateTo(Screen.NoteEdit(null))
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("New Note").assertIsDisplayed()
        composeRule.onNodeWithText("Note Title...").performTextInput("Landscape Draft Title")
        composeRule.onNodeWithText("Start writing your note... Markdown is supported (# heading, **bold**, • bullet, - [ ] checkbox)")
            .performTextInput("Unsaved body line 1")
        composeRule.waitForIdle()

        // Force full Activity destruction & recreation (simulates worst-case rotation/config change)
        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()

        // Must stay on NoteEditScreen (NOT jump back to Home) and keep typed text
        composeRule.onNodeWithText("New Note").assertIsDisplayed()
        composeRule.onNodeWithText("Landscape Draft Title").assertIsDisplayed()
        composeRule.onNodeWithText("Unsaved body line 1").assertIsDisplayed()
    }

    @Test
    fun taskEditScreen_preserves_route_reminder_and_subtasks_across_activity_recreation() {
        composeRule.runOnUiThread {
            val vm: NotesTasksViewModel by composeRule.activity.viewModels()
            vm.navigateTo(Screen.TaskEdit(null))
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("New Task").assertIsDisplayed()
        composeRule.onNodeWithText("What needs to be done?").performTextInput("Call Dentist")
        composeRule.onNodeWithText("Add details or notes for this task...").performTextInput("Confirm 4pm slot")

        // Enable reminder switch
        composeRule.onNodeWithTag("task_reminder_switch").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Pick Date").performScrollTo().assertIsDisplayed()

        // Add a subtask and also leave a draft typed in the new-subtask box
        composeRule.onNodeWithText("Add sub-task...").performScrollTo().performTextInput("Bring ID")
        composeRule.onNodeWithTag("add_subtask_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Add sub-task...").performScrollTo().performTextInput("Insurance card")
        composeRule.waitForIdle()

        // Force full Activity destruction & recreation
        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()

        // Must remain on TaskEditScreen with all typed fields, reminder controls, and subtasks preserved
        composeRule.onNodeWithText("New Task").assertIsDisplayed()
        composeRule.onNodeWithText("Call Dentist").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Confirm 4pm slot").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Pick Date").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Bring ID").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Insurance card").performScrollTo().assertIsDisplayed()
    }
}
