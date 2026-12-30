package com.example.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.FIREBASE_NOT_CONFIGURED_MESSAGE
import com.example.data.GeminiDoomClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FirebaseOptionalConfigTests {

    @Test
    fun configureAppCheckHandlesCurrentBuildConfigWithoutCrashing() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        configureAppCheck(context, null)
    }

    @Test
    fun geminiClientFailsGracefullyWhenFirebaseNotConfigured() = runBlocking {
        val client = GeminiDoomClient(firebaseConfigured = false)
        assertFalse(client.isConfigured())

        val planResult = client.requestStructuredPlan("open youtube", emptyList())
        assertTrue(planResult.isFailure)
        assertEquals(FIREBASE_NOT_CONFIGURED_MESSAGE, planResult.exceptionOrNull()?.message)

        var taskError: Throwable? = null
        try {
            client.streamTaskExecution("Title", "researcher", "Prompt") {}
        } catch (e: IllegalStateException) {
            taskError = e
        }
        assertEquals(FIREBASE_NOT_CONFIGURED_MESSAGE, taskError?.message)
    }
}
