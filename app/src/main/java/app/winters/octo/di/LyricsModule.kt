package app.winters.octo.di

import app.winters.octo.lyrics.OnlineLyrics
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

@Module
@InstallIn(SingletonComponent::class)
object LyricsModule {
    // The online lyrics library lives in shared core, which knows nothing of
    // Hilt, so it is made here: a new one for each user, on the app's client
    // with a shorter read timeout so stalled responses don't leave lyrics blank
    // for half a minute.
    @Provides
    fun onlineLyrics(http: OkHttpClient): OnlineLyrics =
        OnlineLyrics(http.newBuilder().readTimeout(10, TimeUnit.SECONDS).build())
}
