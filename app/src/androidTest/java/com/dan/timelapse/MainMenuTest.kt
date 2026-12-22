package com.dan.timelapse

import android.Manifest
import android.os.Build
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.openActionBarOverflowOrOptionsMenu
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matchers.not
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainMenuTest {
    @Test
    fun mainMenuIsHiddenInSettingsAndRestoredOnReturn() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        if (Build.VERSION.SDK_INT >= 33) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(
                context.packageName,
                Manifest.permission.POST_NOTIFICATIONS
            )
        }

        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withId(R.id.menuSave)).check(matches(not(isEnabled())))
            openActionBarOverflowOrOptionsMenu(context)
            onView(withText("Settings")).perform(click())
            onView(withId(R.id.menuOpenVideo)).check(doesNotExist())

            pressBack()
            onView(withId(R.id.menuOpenVideo)).check(matches(isEnabled()))
            onView(withId(R.id.menuSave)).check(matches(not(isEnabled())))
        }
    }
}
