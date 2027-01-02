package com.example.player.localai

import com.example.data.Track
import com.example.player.PlaybackSelection
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID
import music.ai.v4.AndroidRLMusic
import music.ai.v4.RLRecommender as RL

internal data class Choice(override val track: Track, val action: RL.Track, val state: RL.State) : PlaybackSelection

private data class Pending(
    val uuid: String,
    val id: String,
    val track: RL.Track?,
    val original: RL.State,
    val result: RL.Played? = null,
    val next: RL.State? = null,
    val bootstrap: RL.Track? = null
)

internal class PlaybackFeedbackTracker(private val store: AndroidRLMusic) {
    private var history: List<RL.Played> = emptyList()
    private var pending: Pending? = null
    private var source: Map<String, IndexedTrack>? = null
    private var catalog = RL.Catalog(emptyList())
    private var tracks = emptyMap<String, Track>()
    private var initialized = false

    private fun id(uri: String) = UUID.nameUUIDFromBytes(uri.toByteArray()).toString()

    fun prepare(entries: Map<String, IndexedTrack>) {
        if (entries !== source) {
            val candidates = entries.values.filter { it.track.duration > 0 }
                .associateBy { id(it.track.uriString) }
            tracks = candidates.mapValues { it.value.track }
            catalog = RL.Catalog(candidates.map { (key, entry) ->
                val track = entry.track
                if (source?.get(track.uriString) === entry) {
                    catalog.get(key)?.let { return@map it }
                }
                RL.Track(key, MusicnnEncoder.VERSION, entry.embedding, track.duration, mapOf(
                    "title" to track.title.take(512), "album" to track.album.take(512),
                    "artist" to track.artist.take(512)
                ))
            })
            source = entries
        }
        if (!initialized) {
            store.readJournal()?.let { restore(it) }
            pending?.let { episode ->
                store.started(episode.uuid, episode.id)
                if (episode.result != null) commitResult(episode)
            }
            initialized = true
        }
    }

    private fun state(current: RL.Track?, time: RL.TimeFeatures) =
        store.model().capturePlaybackState(RL.Context(history, current, time))

    fun started(uuid: String, track: Track, chosen: Choice?, time: RL.TimeFeatures) {
        if (pending?.uuid == uuid) return
        val key = id(track.uriString)
        val choice = chosen?.takeIf { it.track == track }
        val original = choice?.state ?: state(null, time)
        pending = Pending(uuid, key, choice?.action ?: catalog.get(key), original)
        save()
        store.started(uuid, key)
    }

    fun advance(uuid: String?, current: Track?, outcome: RL.Outcome?, position: Long,
                recommend: Boolean, time: RL.TimeFeatures = RL.TimeFeatures.now()): Choice? {
        val episode = pending?.takeIf { it.uuid == uuid && current != null && it.id == id(current.uriString) }
        val playedTrack = episode?.track ?: current?.let { catalog.get(id(it.uriString)) }
        val next = state(playedTrack, time)
        if (episode != null && outcome != null && playedTrack != null) {
            val end = if (outcome == RL.Outcome.COMPLETED) playedTrack.durationMs
                else position.coerceIn(0L, playedTrack.durationMs)
            val bootstrap = store.model().bootstrapAction(catalog, next)
            val finished = episode.copy(result = RL.Played(playedTrack, end, outcome), next = next, bootstrap = bootstrap)
            pending = finished
            save()
            commitResult(finished)
        }
        if (!recommend) return null
        val model = store.model()
        val pick = model.nextId(catalog, next) ?: return null
        // Штраф модели за повтор не гарантирует пропуск. Собираем сокращённый
        // каталог только если модель снова предложила только что пропущенный трек.
        val selected = if (outcome == RL.Outcome.SKIPPED && pick == playedTrack?.id && catalog.size() > 1) {
            val others = tracks.keys.mapNotNull { if (it == pick) null else catalog.get(it) }
            model.nextId(RL.Catalog(others), next) ?: return null
        } else pick
        return Choice(tracks.getValue(selected), requireNotNull(catalog.get(selected)), next)
    }

    private fun commitResult(episode: Pending) {
        val result = checkNotNull(episode.result)
        store.feedback(episode.uuid, episode.original, result, episode.next, RL.Catalog(listOfNotNull(episode.bootstrap)))
        history = (history + result).takeLast(RL.HISTORY)
        pending = null
        save()
    }

    private fun save() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeUTF("sessions-v2/${MusicnnEncoder.VERSION}")
            output.writeHistory(history)
            output.writeBoolean(pending != null)
            pending?.let { episode ->
                output.writeUTF(episode.uuid)
                output.writeUTF(episode.id)
                output.writeTrack(episode.track)
                output.writeState(episode.original)
                output.writeBoolean(episode.result != null)
                episode.result?.let {
                    output.writePlayed(it)
                    output.writeState(checkNotNull(episode.next))
                    output.writeTrack(episode.bootstrap)
                }
            }
        }
        store.writeJournal(bytes.toByteArray())
    }

    private fun restore(bytes: ByteArray) {
        DataInputStream(bytes.inputStream()).use { input ->
            require(input.readUTF() == "sessions-v2/${MusicnnEncoder.VERSION}")
            history = input.readHistory()
            if (input.readBoolean()) {
                val episode = Pending(input.readUTF(), input.readUTF(), input.readTrack(), input.readState())
                pending = if (input.readBoolean()) episode.copy(
                    result = input.readPlayed(),
                    next = input.readState(),
                    bootstrap = input.readTrack()
                )
                    else episode
            }
            require(input.available() == 0)
        }
    }

    private fun DataOutputStream.writeState(state: RL.State) {
        writeHistory(state.context.history)
        writeTrack(state.context.current)
        writeInt(state.context.time.dayOfWeek)
        writeInt(state.context.time.secondOfDay)
        writeInt(state.savedRepeatCounts().size)
        state.savedRepeatCounts().forEach { (key, count) -> writeUTF(key); writeInt(count) }
    }

    private fun DataInputStream.readState(): RL.State {
        val past = readHistory()
        val current = readTrack()
        val day = readInt()
        val seconds = readInt()
        val time = RL.TimeFeatures.of(day, seconds / 3600, seconds / 60 % 60, seconds % 60)
        val counts = buildMap {
            repeat(readInt().also { require(it in 0..RL.REPEAT_WINDOW + RL.HISTORY + 1) }) {
                put(readUTF(), readInt())
            }
        }
        return store.model().restoreState(RL.Context(past, current, time), counts)
    }

    private fun DataOutputStream.writeHistory(past: List<RL.Played>) {
        writeInt(past.size)
        past.forEach { writePlayed(it) }
    }

    private fun DataInputStream.readHistory() = List(readInt().also { require(it in 0..RL.HISTORY) }) { readPlayed() }

    private fun DataOutputStream.writePlayed(played: RL.Played) {
        writeTrack(played.track)
        writeLong(played.positionMs)
        writeUTF(played.outcome.name)
    }

    private fun DataInputStream.readPlayed() = RL.Played(requireNotNull(readTrack()), readLong(), RL.Outcome.valueOf(readUTF()))

    private fun DataOutputStream.writeTrack(track: RL.Track?) {
        writeBoolean(track != null)
        if (track == null) return
        writeUTF(track.id)
        writeLong(track.durationMs)
        track.embedding().forEach { writeFloat(it) }
        writeInt(track.metadata.size)
        track.metadata.forEach { (key, value) -> writeUTF(key); writeUTF(value) }
    }

    private fun DataInputStream.readTrack(): RL.Track? {
        if (!readBoolean()) return null
        val key = readUTF()
        val duration = readLong()
        val vector = FloatArray(MusicnnEncoder.DIMENSION) { readFloat() }
        val metadata = buildMap {
            repeat(readInt().also { require(it in 0..3) }) { put(readUTF(), readUTF()) }
        }
        return RL.Track(key, MusicnnEncoder.VERSION, vector, duration, metadata)
    }
}
