package com.nuvio.tv.core.di

import android.os.Build
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.network.NoDelaySocketFactory
import com.nuvio.tv.core.profile.ProfileScopedCredentialStore
import com.nuvio.tv.core.sync.SyncClientIdentity
import com.nuvio.tv.data.local.ProfileDataStore
import com.nuvio.tv.data.mediaserver.AndroidServerPersistence
import com.nuvio.tv.data.mediaserver.ServerRepository
import com.nuvio.tv.data.mediaserver.emby.EmbyProvider
import com.nuvio.tv.data.mediaserver.jellyfin.JellyfinProvider
import com.nuvio.tv.data.mediaserver.mediabrowser.ServerClientIdentity
import com.nuvio.tv.data.mediaserver.plex.PlexProvider
import com.nuvio.tv.data.mediaserver.silo.SiloProvider
import com.nuvio.tv.data.stash.StashStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

@Module
@InstallIn(SingletonComponent::class)
object MediaServerModule {
    @Provides
    @Singleton
    fun repository(
        persistence: AndroidServerPersistence,
        identity: SyncClientIdentity,
        profileDataStore: ProfileDataStore
    ): ServerRepository {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repository = ServerRepository(
            persistence = persistence,
            scope = scope,
            createProviders = {
                val http = OkHttpClient.Builder()
                    .socketFactory(NoDelaySocketFactory)
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(30, TimeUnit.SECONDS)
                    .callTimeout(45, TimeUnit.SECONDS)
                    .build()
                val device = Build.MODEL.orEmpty().ifBlank { "Android TV" }
                val clientIdentity = ServerClientIdentity(device, BuildConfig.VERSION_NAME, identity::currentClientId)
                val profileClientIdentity = ServerClientIdentity(device, BuildConfig.VERSION_NAME) {
                    profileDeviceId(identity.currentClientId())
                }
                listOf(
                    JellyfinProvider(http, profileClientIdentity),
                    EmbyProvider(http, profileClientIdentity),
                    PlexProvider(http, clientIdentity),
                    SiloProvider(http, clientIdentity)
                )
            }
        )
        scope.launch { profileDataStore.activeProfileId.collect(repository::selectProfile) }
        return repository
    }

    @Provides
    @IntoSet
    fun credentialStore(repository: ServerRepository): ProfileScopedCredentialStore = repository

    @Provides
    @IntoSet
    fun stashCredentials(store: StashStore): ProfileScopedCredentialStore = store
}
