package com.revel.obdgauge.app.van.di

import com.revel.obdgauge.app.van.HttpUrlVanApi
import com.revel.obdgauge.app.van.NetworkVanStatusRepository
import com.revel.obdgauge.app.van.VanCacheStore
import com.revel.obdgauge.app.van.VanStatusRepository
import com.revel.obdgauge.app.van.VanTokenStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

/** OBD-97 `prod` wiring: the real HTTP-backed [VanStatusRepository]. Counterpart of `src/demo`'s fake binding. */
@Module
@InstallIn(SingletonComponent::class)
object VanRepositoryModule {
    @Provides
    @Singleton
    fun provideVanStatusRepository(
        tokenStore: VanTokenStore,
        cacheStore: VanCacheStore,
        @VanClock clock: Clock,
    ): VanStatusRepository = NetworkVanStatusRepository(HttpUrlVanApi(), tokenStore, cacheStore, clock)
}
