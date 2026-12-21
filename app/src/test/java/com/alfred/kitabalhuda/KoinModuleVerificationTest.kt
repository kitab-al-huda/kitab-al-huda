package com.alfred.kitabalhuda

import android.app.Application
import android.content.Context
import com.alfred.kitabalhuda.di.appModule
import kotlinx.coroutines.CoroutineScope
import org.junit.Test
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.test.verify.verify
import java.io.File

class KoinModuleVerificationTest {

    @OptIn(KoinExperimentalAPI::class)
    @Test
    fun verifyAppModuleGraph() {
        appModule.verify(
            extraTypes = listOf(
                Context::class,
                Application::class,
                Function0::class,
                Function1::class,
                CoroutineScope::class,
                File::class,
                String::class
            )
        )
    }
}
