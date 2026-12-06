package com.memi.debugbridge

import kotlin.test.Test
import kotlin.test.assertTrue
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.qualifier.named
import org.koin.dsl.module

class KoinOverrideTest {

    @Test
    fun `qualified real binding can be wrapped without resolving the default`() {
        startKoin {
            allowOverride(true)
            modules(
                module {
                    single<Service>(qualifier = named("real")) { RealService() }
                    single<Service> { get<Service>(qualifier = named("real")) }
                },
            )
        }
        try {
            val koin = org.koin.core.context.GlobalContext.get()
            val real = koin.get<Service>(qualifier = named("real"))
            koin.loadModules(
                listOf(module { single<Service> { WrapperService(real) } }),
                allowOverride = true,
            )
            assertTrue(koin.get<Service>() is WrapperService)
            assertTrue(koin.get<Service>(qualifier = named("real")) === real)
        } finally {
            stopKoin()
        }
    }

    private interface Service

    private class RealService : Service

    private class WrapperService(val real: Service) : Service
}
