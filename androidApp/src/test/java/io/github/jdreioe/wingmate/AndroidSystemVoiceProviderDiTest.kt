package io.github.jdreioe.wingmate

import io.github.jdreioe.wingmate.infrastructure.AndroidSystemVoiceProvider
import io.github.jdreioe.wingmate.infrastructure.SystemVoiceProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koin.core.module.dsl.bind
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.koinApplication
import org.koin.dsl.module

class AndroidSystemVoiceProviderDiTest {
    @Test
    fun singleOfResolvesAndroidSystemVoiceProviderWithoutExtraDependencies() {
        val app = koinApplication {
            modules(
                module {
                    singleOf(::AndroidSystemVoiceProvider) { bind<SystemVoiceProvider>() }
                }
            )
        }
        try {
            val provider = app.koin.get<SystemVoiceProvider>()
            assertTrue(provider is AndroidSystemVoiceProvider)
        } finally {
            app.close()
        }
    }
}
