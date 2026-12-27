package app.winters.octo.playback

import app.winters.octo.subsonic.SubsonicClient
import app.winters.octo.subsonic.TrackTrim
import app.winters.octo.subsonic.TrackTrims
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** One instance per account. A refresh can never overtake a local write. */
class PersonalTrims(private val file: File?) {
    private val guard = Mutex()
    private var saved = TrackTrims()
    private val current = MutableStateFlow<Map<String, TrackTrim>>(emptyMap())
    val rows = current.asStateFlow()
    operator fun get(id: String) = rows.value[id]

    suspend fun restore() = guard.withLock {
        val cache = file ?: return@withLock
        withContext(Dispatchers.IO) {
            runCatching { Json.decodeFromString(TrackTrims.serializer(), cache.readText()) }.getOrNull()
        }?.let { publish(it) }
    }

    suspend fun refresh(client: SubsonicClient): List<String> = guard.withLock {
        val fresh = client.trackTrims()
        store(TrackTrims(fresh.entry.filter { it.valid && it.active }))
        fresh.reset.keys.toList()
    }

    suspend fun save(client: SubsonicClient, trim: TrackTrim) = guard.withLock {
        val answer = client.saveTrim(trim)
        require(answer.valid && answer.id == trim.id && answer.fileRevision == trim.fileRevision)
        val rows = current.value - trim.id
        store(TrackTrims(rows.values.toList() + listOfNotNull(answer.takeIf { it.active })))
    }

    private fun publish(data: TrackTrims) {
        saved = data
        current.value = data.entry.filter { it.valid && it.active }.associateBy { it.id }
    }

    private suspend fun store(data: TrackTrims) {
        if (saved == data) return
        publish(data)
        val cache = file ?: return
        withContext(Dispatchers.IO) {
            runCatching {
                if (data.entry.isEmpty()) {
                    Files.deleteIfExists(cache.toPath())
                    return@runCatching
                }
                cache.parentFile?.mkdirs()
                val temp = File(cache.path + ".tmp")
                temp.writeText(Json.encodeToString(TrackTrims.serializer(), data))
                Files.move(temp.toPath(), cache.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }
}
