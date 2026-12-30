package com.revel.obdgauge.app.van.di

import com.revel.obdgauge.app.van.FakeVanStatusRepository
import com.revel.obdgauge.app.van.VanStatusRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

/** OBD-97 `demo` wiring: canned payload, NO network (and no INTERNET use at all). */
@Module
@InstallIn(SingletonComponent::class)
object VanRepositoryModule {
    @Provides
    @Singleton
    fun provideVanStatusRepository(
        @VanClock clock: Clock,
    ): VanStatusRepository = FakeVanStatusRepository(clock)
}
