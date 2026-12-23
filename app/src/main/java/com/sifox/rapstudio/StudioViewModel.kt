package com.sifox.rapstudio

import android.app.Application
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sifox.rapstudio.audio.AudioEngine
import com.sifox.rapstudio.audio.AudioImporter
import com.sifox.rapstudio.audio.MP
import com.sifox.rapstudio.audio.MasteringEngine
import com.sifox.rapstudio.audio.Native
import com.sifox.rapstudio.audio.SR
import com.sifox.rapstudio.audio.TP
import com.sifox.rapstudio.audio.VocalEngine
import com.sifox.rapstudio.audio.VocalStats
import com.sifox.rapstudio.library.LoopPart
import com.sifox.rapstudio.library.STYLES
import com.sifox.rapstudio.model.Clip
import com.sifox.rapstudio.model.Edits
import com.sifox.rapstudio.model.Pattern
import com.sifox.rapstudio.model.PendingTake
import com.sifox.rapstudio.model.Project
import com.sifox.rapstudio.model.ProjectStore
import com.sifox.rapstudio.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.max

class PitchNoteUi(val startHop: Int, val endHop: Int, val midi: Float, val shift: Float = 0f) { fun shifted(s: Float) = PitchNoteUi(startHop, endHop, midi, s) }
class PitchSession(val clip: Clip, val contour: FloatArray, val notes: List<PitchNoteUi>, val flatten: Float = 0.7f)
enum class ExportContent { FULL, VOCALS, BEAT }
class Message(@param:StringRes val text: Int, vararg val args: Any)

class StudioViewModel(private val app: Application) : AndroidViewModel(app) {
    val settings = Settings(app)
    val store = ProjectStore(File(app.filesDir, "projects"))
    private val engine = AudioEngine(store, true)
    private val h get() = engine.h
    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    // ---- observable state
    var projects by mutableStateOf(emptyList<ProjectStore.Entry>()); private set
    var project by mutableStateOf<Project?>(null); private set
    var selectedTrack by mutableIntStateOf(0)
    var selectedClip by mutableStateOf<Int?>(null)
    var patternIndex by mutableIntStateOf(0)
    var playing by mutableStateOf(false); private set
    var recording by mutableStateOf(false); private set
    var position by mutableLongStateOf(0L); private set
    var metronome by mutableStateOf(false); private set
    var looping by mutableStateOf(false); private set
    var monitor by mutableStateOf(false); private set
    var monitorFx by mutableStateOf(settings.monitorFx); private set
    var snap by mutableStateOf(settings.snap); private set
    var meters by mutableStateOf(FloatArray(9)); private set
    var busy by mutableStateOf<Int?>(null); private set          // string resource of the running job
    var progress by mutableFloatStateOf(-1f); private set
    var message by mutableStateOf<Message?>(null)
    var pitch by mutableStateOf<PitchSession?>(null); private set
    var exported by mutableStateOf<File?>(null)
    var recordStart by mutableLongStateOf(0L); private set
    var recordedFrames by mutableIntStateOf(0); private set
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set
    val peaks = mutableStateMapOf<String, FloatArray>()
    private val fileFrames = HashMap<String, Long>()

    private val undo = ArrayDeque<Project>(); private val redo = ArrayDeque<Project>()
    private var lastKey: String? = null; private var lastEditAt = 0L
    private var ticker: Job? = null; private var saver: Job? = null
    private val saveLock = Mutex()
    private var take: PendingTake? = null
    private var offlineHandle: Long? = null
    private var foreground = false; private var wantInput = false; private var lastReopen = 0L

    // ------------------------------------------------------------------ projects
    fun refreshProjects() = viewModelScope.launch { projects = withContext(Dispatchers.IO) { store.list() } }

    fun createProject(name: String, style: Int, vocalName: String) {
        val s = STYLES[style]; val now = System.currentTimeMillis()
        var p = Project(UUID.randomUUID().toString(), name.trim().ifEmpty { s.name }, now, now, style = style, bpm = s.bpm, scale = s.scale, swing = s.swing,
            kit = s.kit, bassInst = s.bassInst, leadInst = s.leadInst, patterns = List(Project.PATTERNS) { i -> s.beats.getOrNull(i)?.pattern(9) ?: Pattern() }, arrangement = listOf(0, 0, 1, 1))
        p = Edits.addTrack(p, vocalName)
        viewModelScope.launch {
            try { withContext(Dispatchers.IO) { store.save(p); Native.prepareKit(p.kit) } } catch (_: IOException) { message = Message(R.string.err_save); return@launch }
            enter(p)
        }
    }
    fun openProject(id: String) = viewModelScope.launch {
        val p = withContext(Dispatchers.IO) { runCatching { store.open(id) }.getOrNull()?.also { Native.prepareKit(it.kit) } }
        if (p == null) message = Message(R.string.err_open) else enter(p)
    }
    private fun enter(p: Project) {
        undo.clear(); redo.clear(); canUndo = false; canRedo = false; peaks.clear(); fileFrames.clear()
        project = p; selectedTrack = p.tracks.firstOrNull()?.id ?: 0; selectedClip = null; patternIndex = 0; looping = false; position = 0
        engine.push(p); Native.setLoop(h, false, 0, 0); Native.seek(h, 0); p.audioFiles.forEach(::loadPeaks)
        openDevice(monitor)
        viewModelScope.launch(Dispatchers.Default) { STYLES.forEach { Native.prepareKit(it.kit) } }   // switching style later is instant
    }
    fun closeProject() {
        stop(); setMonitoring(false); stopPreview(); val p = project ?: return
        saver?.cancel(); project = null; pitch = null
        viewModelScope.launch { persist(p); refreshProjects() }
    }
    fun deleteProject(id: String) = viewModelScope.launch { withContext(Dispatchers.IO) { store.delete(id) }; refreshProjects() }
    fun duplicateProject(id: String, name: String) = viewModelScope.launch { withContext(Dispatchers.IO) { runCatching { store.duplicate(id, name) } }; refreshProjects() }
    fun renameProject(id: String, name: String) = viewModelScope.launch {
        if (name.isBlank()) return@launch
        withContext(Dispatchers.IO) { store.load(id)?.let { runCatching { store.save(it.copy(name = name.trim())) } } }; refreshProjects()
    }

    // ------------------------------------------------------------------ editing
    /** Applies an edit, records undo (repeated edits with the same [key] collapse into one step) and schedules a save. */
    fun edit(key: String? = null, f: (Project) -> Project) {
        val old = project ?: return; val new = f(old); if (new === old) return
        val now = SystemClock.elapsedRealtime()
        if (key == null || key != lastKey || now - lastEditAt > 1200) { undo.addLast(old); if (undo.size > 100) undo.removeFirst() }
        lastKey = key; lastEditAt = now; redo.clear(); show(new)
    }
    private fun show(p: Project) {
        project = p; engine.push(p); canUndo = undo.isNotEmpty(); canRedo = redo.isNotEmpty()
        if (p.track(selectedTrack) == null) selectedTrack = p.tracks.firstOrNull()?.id ?: 0
        if (selectedClip?.let(p::clip) == null) selectedClip = null
        if (looping) pushLoop()
        scheduleSave()
    }
    fun undo() { if (recording) return; val p = project ?: return; val u = undo.removeLastOrNull() ?: return; redo.addLast(p); lastKey = null; show(u) }
    fun redo() { if (recording) return; val p = project ?: return; val r = redo.removeLastOrNull() ?: return; undo.addLast(p); lastKey = null; show(r) }

    private fun scheduleSave() { saver?.cancel(); saver = viewModelScope.launch { delay(700); project?.let { persist(it) } } }
    private suspend fun persist(p: Project) = saveLock.withLock {
        try { withContext(Dispatchers.IO) { store.save(p.copy(updated = System.currentTimeMillis(), pending = take)) } } catch (_: IOException) { message = Message(R.string.err_save) }
    }
    fun saveNow() { val p = project ?: return; saver?.cancel(); viewModelScope.launch { persist(p); message = Message(R.string.saved) } }

    fun setTrackParam(id: Int, p: TP, v: Float) = edit("t$id${p.name}") { it.mapTrack(id) { t -> t.with(p, v) } }
    fun setMaster(p: MP, v: Float) = edit("m${p.name}") { it.with(p, v) }
    fun addTrack(name: String) { edit { Edits.addTrack(it, name) }; selectedTrack = project?.tracks?.lastOrNull()?.id ?: 0 }
    fun fileLength(name: String) = fileFrames[name] ?: 0L

    private fun loadPeaks(name: String) {
        val p = project ?: return; if (peaks.containsKey(name)) return
        viewModelScope.launch {
            val path = store.audioFile(p.id, name).path
            val (pk, n) = withContext(Dispatchers.Default) { (Native.peaks(path, PEAK) ?: FloatArray(0)) to (Native.fileInfo(path)?.get(0) ?: 0L) }
            peaks[name] = pk; fileFrames[name] = n
        }
    }

    // ------------------------------------------------------------------ transport
    private val focusListener = AudioManager.OnAudioFocusChangeListener { if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) stop() }
    private val focusRequest by lazy { if (Build.VERSION.SDK_INT >= 26) AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setOnAudioFocusChangeListener(focusListener).build() else null }
    @Suppress("DEPRECATION")
    private fun requestFocus() { if (Build.VERSION.SDK_INT >= 26) audio.requestAudioFocus(focusRequest!!) else audio.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) }

    private fun openDevice(input: Boolean): Boolean {
        wantInput = input
        val ok = Native.startDevice(h, input); if (!ok) message = Message(if (input) R.string.err_mic else R.string.err_audio)
        Native.setInputGain(h, settings.inputGain); return ok
    }
    fun headphones(): Boolean = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in HEADPHONES }

    fun play() {
        val p = project ?: return; if (playing) { stop(); return }
        stopPreview(); if (!Native.deviceRunning(h) && !openDevice(monitor)) return
        if (!looping && position >= p.endFrames) position = 0
        requestFocus(); Native.play(h, position, false, 0); playing = true
    }
    /** Starts a take on the selected track. The caller has obtained the microphone permission. */
    fun record() {
        val p = project ?: return; if (recording) { stop(); return }; if (playing) stop()
        stopPreview()
        val t = p.track(selectedTrack) ?: run { message = Message(R.string.no_track); return }
        if ((!Native.deviceRunning(h) || !Native.deviceHasInput(h)) && !openDevice(true)) { if (!monitor) openDevice(false); return }
        if (store.dir(p.id).usableSpace < 60L shl 20) { message = Message(R.string.err_space); return }
        val name = store.newAudioName("rec")
        if (!Native.startRecordFile(h, store.audioFile(p.id, name).path)) { message = Message(R.string.err_save); return }
        take = PendingTake(name, t.id, position, takeLatency())
        saver?.cancel(); viewModelScope.launch { persist(p) }          // remember the take in case the app is killed
        recordStart = position; recordedFrames = 0
        requestFocus(); Native.play(h, position, true, settings.countIn); playing = true; recording = true
    }
    private fun takeLatency() = max(0, (if (settings.measuredLatency >= 0) settings.measuredLatency else Native.roundTrip(h)) + settings.nudgeMs * SR / 1000)
    fun stop() {
        if (!playing) return
        // the driver only knows its real latency once the streams have been running for a while
        if (recording) take = take?.copy(latency = takeLatency())
        Native.stop(h); playing = false
        if (recording) {
            recording = false; val t = take; take = null
            val frames = Native.finishRecordFile(h)
            if (frames < 0) message = Message(R.string.err_save)
            else if (t != null && frames - t.latency >= SR / 10) {
                val len = frames - t.latency; loadPeaks(t.file)
                edit { Edits.addClip(Edits.clearRange(it, t.trackId, t.start, t.start + len), t.trackId, t.file, t.start, len, t.latency.toLong()) }
                selectedClip = project?.track(t.trackId)?.clips?.firstOrNull { it.file == t.file }?.id
                if (Native.droppedFrames(h) > 0) message = Message(R.string.warn_drops)
            } else scheduleSave()
            position = t?.start ?: 0; Native.seek(h, position)
            if (!monitor && foreground) openDevice(false)
        }
        if (Build.VERSION.SDK_INT >= 26) audio.abandonAudioFocusRequest(focusRequest!!)
    }
    fun seek(frame: Long) { if (recording) return; position = max(0, frame); Native.seek(h, position) }
    fun toggleMetronome() { metronome = !metronome; Native.setMetronome(h, metronome) }
    fun toggleLoop() { looping = !looping; pushLoop() }
    /** Loop region: the selected clip, or else the whole song. */
    private fun pushLoop() {
        val p = project ?: return; val c = selectedClip?.let(p::clip)
        val (a, b) = if (c != null) Edits.snap(p, c.start, 4.0) to max(Edits.snap(p, c.end, 4.0), Edits.snap(p, c.start, 4.0) + p.framesPerBar.toLong()) else 0L to max(p.endFrames, p.slotFrames.toLong())
        Native.setLoop(h, looping, a, b)
    }
    fun selectClip(id: Int?) { selectedClip = id; id?.let { c -> project?.trackOfClip(c)?.let { selectedTrack = it.id } }; if (looping) pushLoop() }
    fun toggleSnap() { snap = !snap; settings.snap = snap }
    fun setMonitoring(on: Boolean) {
        if (on == monitor) return
        if (on && !headphones()) message = Message(R.string.warn_headphones)
        monitor = on; if (!recording && project != null) { if (!openDevice(on) && on) monitor = false }
        applyMonitor()
    }
    fun changeMonitorFx(on: Boolean) { monitorFx = on; settings.monitorFx = on; applyMonitor() }
    private fun applyMonitor() = Native.setMonitor(h, selectedTrack, monitor, monitorFx)
    fun selectTrack(id: Int) { if (recording) return; selectedTrack = id; if (selectedClip?.let { project?.trackOfClip(it)?.id } != id) selectedClip = null; if (monitor) applyMonitor() }
    fun changeInputGain(db: Float) { settings.inputGain = db; Native.setInputGain(h, db) }

    fun onForeground() {
        foreground = true; if (project != null) openDevice(monitor)
        ticker?.cancel(); ticker = viewModelScope.launch { while (isActive) { tick(); delay(33) } }
    }
    /** Android silences the microphone of background apps, so a take is finished and kept here. */
    fun onBackground() {
        foreground = false; stop(); stopPreview(); ticker?.cancel(); Native.stopDevice(h)
        val p = project ?: return; saver?.cancel(); viewModelScope.launch { persist(p) }
    }
    private fun tick() {
        val p = project ?: return
        if (playing) {
            position = Native.position(h)
            if (recording) { recordedFrames = Native.recordedFrames(h) }
            else if (!looping && position > p.endFrames + SR) { stop(); seek(0) }
        }
        val m = FloatArray(9 + p.tracks.size); Native.meters(h, IntArray(p.tracks.size) { p.tracks[it].id }, m); meters = m
        if (!Native.deviceRunning(h) && SystemClock.elapsedRealtime() - lastReopen > 1500) {   // headset plugged or unplugged
            lastReopen = SystemClock.elapsedRealtime(); if (recording) stop(); openDevice(monitor)
        }
    }

    // ------------------------------------------------------------------ background jobs
    private fun job(@StringRes label: Int, block: suspend () -> Unit) {
        if (busy != null) return
        busy = label; progress = -1f
        viewModelScope.launch { try { block() } catch (_: IOException) { message = Message(R.string.err_job) } finally { busy = null; progress = -1f } }
    }
    fun cancelJob() { offlineHandle?.let(Native::cancelRender) }

    private suspend fun <T> offline(steps: Boolean = true, block: (AudioEngine) -> T): T {
        val e = AudioEngine(store, false); offlineHandle = e.h
        val poll = viewModelScope.launch { while (isActive) { if (steps) progress = Native.renderProgress(e.h); delay(80) } }
        // the engine is only released once the worker has really finished with it
        try { return withContext(Dispatchers.Default + kotlinx.coroutines.NonCancellable) { block(e) } } finally { offlineHandle = null; poll.cancel(); e.close() }
    }

    fun splitClip() { val c = selectedClip ?: return; val before = project; edit { Edits.split(it, c, position) }; if (project === before) message = Message(R.string.split_hint) }
    fun deleteClip() { val c = selectedClip ?: return; edit { Edits.delete(it, c) } }
    fun duplicateClip() { val c = selectedClip ?: return; edit { Edits.duplicate(it, c) } }

    /** Joins all clips of the selected track from the first to the last into one new recording. */
    fun mergeTrack() {
        val p = project ?: return; val t = p.track(selectedTrack) ?: return
        if (t.clips.size < 2) { message = Message(R.string.merge_hint); return }
        job(R.string.job_merge) {
            val a = t.clips.minOf { it.start }; val b = t.clips.maxOf { it.end }; val n = store.newAudioName("mix"); val out = store.audioFile(p.id, n).path
            val ok = withContext(Dispatchers.Default) { Native.renderClips(engine.paths(p, t.clips), AudioEngine.geometry(t.clips), AudioEngine.gains(t.clips), a, b, out) }
            if (!ok) throw IOException(); replace(p, t.id, t.clips.map { it.id }.toSet(), n, a, b - a)
        }
    }
    private fun replace(source: Project, track: Int, ids: Set<Int>, file: String, start: Long, len: Long) {
        if (project?.id != source.id) return
        loadPeaks(file); edit { Edits.replaceWith(it, track, ids, file, start, len) }
        selectedClip = project?.track(track)?.clips?.firstOrNull { it.file == file }?.id
    }

    fun alignClip() {
        val p = project ?: return; val c = selectedClip?.let(p::clip) ?: return
        job(R.string.job_align) {
            val d = withContext(Dispatchers.Default) { Native.alignToGrid(store.audioFile(p.id, c.file).path, c.offset, c.len, c.start, p.bpm) }
            edit { Edits.move(it, c.id, c.start + d) }; message = Message(R.string.aligned, d * 1000 / SR)
        }
    }
    /** Time-stretches the clip from [sourceBpm] to the project tempo without changing its pitch. */
    fun stretchClip(sourceBpm: Float) {
        val p = project ?: return; val c = selectedClip?.let(p::clip) ?: return; val t = p.trackOfClip(c.id) ?: return
        job(R.string.job_stretch) {
            val n = store.newAudioName("fit"); val out = store.audioFile(p.id, n).path; val speed = p.bpm.toDouble() / sourceBpm
            if (!withContext(Dispatchers.Default) { Native.timeStretch(store.audioFile(p.id, c.file).path, c.offset, c.len, speed, out) }) throw IOException()
            replace(p, t.id, setOf(c.id), n, c.start, (c.len / speed).toLong())
        }
    }
    fun detectBpm(done: (Float) -> Unit) {
        val p = project ?: return; val c = selectedClip?.let(p::clip) ?: return
        job(R.string.job_bpm) { done(withContext(Dispatchers.Default) { Native.detectBpm(store.audioFile(p.id, c.file).path, c.offset, c.len) }) }
    }

    // ------------------------------------------------------------------ pitch editor
    fun openPitch() {
        val p = project ?: return; val c = selectedClip?.let(p::clip) ?: return; if (playing) stop()
        job(R.string.job_pitch) {
            val a = withContext(Dispatchers.Default) { Native.analysePitch(store.audioFile(p.id, c.file).path, c.offset, c.len) } ?: throw IOException()
            val n = a[0].toInt(); val notes = (1 + n until a.size step 3).map { PitchNoteUi(a[it].toInt(), a[it + 1].toInt(), a[it + 2]) }
            if (notes.isEmpty()) message = Message(R.string.pitch_none) else pitch = PitchSession(c, a.copyOfRange(1, 1 + n), notes)
        }
    }
    fun closePitch() { pitch = null; stopPreview() }
    fun setPitchNote(i: Int, shift: Float) { pitch = pitch?.let { s -> PitchSession(s.clip, s.contour, s.notes.mapIndexed { k, n -> if (k == i) n.shifted(shift.coerceIn(-12f, 12f)) else n }, s.flatten) } }
    fun setFlatten(f: Float) { pitch = pitch?.let { PitchSession(it.clip, it.contour, it.notes, f) } }
    fun snapPitch(key: Int, scale: Int) { pitch = pitch?.let { s -> PitchSession(s.clip, s.contour, s.notes.map { it.shifted(Native.snap(it.midi, key, scale) - it.midi) }, s.flatten) } }
    fun resetPitch() { pitch = pitch?.let { s -> PitchSession(s.clip, s.contour, s.notes.map { it.shifted(0f) }, 0f) } }
    private suspend fun renderPitch(p: Project, s: PitchSession, out: String) = withContext(Dispatchers.Default) {
        val e = s.notes.flatMap { listOf(it.startHop.toFloat(), it.endHop.toFloat(), it.midi, it.shift, s.flatten) }.toFloatArray()
        if (!Native.renderPitch(store.audioFile(p.id, s.clip.file).path, s.clip.offset, s.clip.len, e, out)) throw IOException()
    }
    fun previewPitch() { val p = project ?: return; val s = pitch ?: return
        job(R.string.job_render) { val f = File(app.cacheDir, "preview_pitch.wav"); f.delete(); renderPitch(p, s, f.path); Native.previewFile(h, f.path) } }
    fun applyPitch() { val p = project ?: return; val s = pitch ?: return; val t = p.trackOfClip(s.clip.id) ?: return
        job(R.string.job_render) { val n = store.newAudioName("tune"); renderPitch(p, s, store.audioFile(p.id, n).path); replace(p, t.id, setOf(s.clip.id), n, s.clip.start, s.clip.len); closePitch() } }

    // ------------------------------------------------------------------ engines
    fun runEngine(e: VocalEngine) {
        val p = project ?: return; val t = p.track(selectedTrack) ?: return
        val c = selectedClip?.let(p::clip)?.takeIf { x -> t.clips.any { it.id == x.id } } ?: t.clips.maxByOrNull { it.len }
        if (c == null) { message = Message(R.string.engine_needs_take); return }
        job(R.string.job_analyse) {
            val a = withContext(Dispatchers.Default) { Native.analyseVocal(store.audioFile(p.id, c.file).path, c.offset, c.len) } ?: throw IOException()
            val s = VocalStats.from(a); if (s.voiceDb < -70f) { message = Message(R.string.engine_silent); return@job }
            edit { it.mapTrack(t.id) { x -> e.apply(x, s) } }
            message = Message(R.string.engine_done, s.noiseDb.toInt(), s.voiceDb.toInt(), s.medianHz.toInt())
        }
    }
    fun runMastering(target: Float) {
        val p = project ?: return; if (p.endFrames == 0L) { message = Message(R.string.export_empty); return }; if (playing) stop()
        job(R.string.job_master) {
            val r = offline { e -> MasteringEngine.run(p, target) { q -> e.render(q, q.endFrames, 0, null, 0, 0) } }
            if (r == null) message = Message(R.string.master_failed)
            else { edit { cur -> cur.copy(master = r.project.master) }; message = Message(R.string.master_done, r.before, r.after, r.peakDb) }
        }
    }

    // ------------------------------------------------------------------ library
    fun applyBeat(style: Int, beat: Int) = edit { p ->
        val s = STYLES[style]; val q = Edits.setPatternBars(Edits.setBpm(p, s.bpm), 2)
        q.copy(style = style, swing = s.swing, kit = s.kit, bassInst = s.bassInst, leadInst = s.leadInst,
            patterns = q.patterns.mapIndexed { i, x -> if (i == patternIndex) s.beats[beat].pattern(p.key) else x })
    }
    fun applyLoop(style: Int, beat: Int, part: LoopPart) = edit { p ->
        val s = STYLES[style]; val n = s.beats[beat].pattern(p.key); val q = if (p.patternBars == 2) p else Edits.setPatternBars(p, 2)
        val r = q.copy(patterns = q.patterns.mapIndexed { i, x -> if (i != patternIndex) x else when (part) { LoopPart.DRUMS -> x.copy(hits = n.hits); LoopPart.BASS -> x.copy(bass = n.bass); LoopPart.LEAD -> x.copy(lead = n.lead) } })
        when (part) { LoopPart.DRUMS -> r.copy(kit = s.kit); LoopPart.BASS -> r.copy(bassInst = s.bassInst); LoopPart.LEAD -> r.copy(leadInst = s.leadInst) }
    }
    fun previewLoop(style: Int, beat: Int, part: LoopPart?) { val p = project ?: return; if (playing) stop()
        job(R.string.job_render) { val f = File(app.cacheDir, "preview_loop.wav"); f.delete()
            val n = withContext(Dispatchers.Default) { AudioEngine.renderLoop(store, STYLES[style], beat, part, p.key, STYLES[style].bpm, f.path) }
            if (n == 0L) throw IOException(); Native.previewFile(h, f.path) } }
    /** Renders the loop at the project tempo and puts it on a new audio track at the playhead. */
    fun addLoopAsAudio(style: Int, beat: Int, part: LoopPart?, title: String) { val p = project ?: return
        job(R.string.job_render) { val n = store.newAudioName("loop")
            val len = withContext(Dispatchers.Default) { AudioEngine.renderLoop(store, STYLES[style], beat, part, p.key, p.bpm, store.audioFile(p.id, n).path) }
            if (len == 0L) throw IOException(); placeOnNewTrack(p, title, n, len, Edits.snap(p, position, 4.0)) } }
    fun previewSample(kit: Int, pad: Int) = Native.previewSample(h, kit, pad)
    fun addSampleAsAudio(kit: Int, pad: Int, title: String) { val p = project ?: return
        job(R.string.job_render) { val n = store.newAudioName("smp"); val f = store.audioFile(p.id, n).path
            if (!withContext(Dispatchers.Default) { Native.renderDrumFile(kit, pad, f) }) throw IOException()
            placeOnNewTrack(p, title, n, Native.fileInfo(f)!![0], if (snap) Edits.snap(p, position, 0.25) else position) } }
    /** Puts a library one-shot on the matching pad of the current kit. */
    fun assignSample(kit: Int, pad: Int, targetPad: Int) { val p = project ?: return
        job(R.string.job_render) { val n = store.newAudioName("pad")
            if (!withContext(Dispatchers.Default) { Native.renderDrumFile(kit, pad, store.audioFile(p.id, n).path) }) throw IOException()
            edit { it.copy(pads = it.pads.mapIndexed { i, d -> if (i == targetPad) d.copy(file = n) else d }) }; message = Message(R.string.pad_assigned) } }
    private fun placeOnNewTrack(src: Project, title: String, file: String, len: Long, at: Long) {
        if (project?.id != src.id) return
        loadPeaks(file); edit { q -> val a = Edits.addTrack(q, title); Edits.addClip(a, a.tracks.last().id, file, at, len) }
        selectedTrack = project!!.tracks.last().id; selectedClip = project!!.tracks.last().clips.first().id
        message = Message(R.string.added_track, title)
    }
    fun importAudio(uri: Uri, pad: Int? = null) { val p = project ?: return
        job(R.string.job_import) { val n = store.newAudioName(if (pad == null) "imp" else "pad"); val f = store.audioFile(p.id, n); val title = AudioImporter.displayName(app, uri)
            withContext(Dispatchers.IO) { AudioImporter.import(app, uri, f) }
            if (project?.id != p.id) return@job
            if (pad != null) edit { it.copy(pads = it.pads.mapIndexed { i, d -> if (i == pad) d.copy(file = n) else d }) }
            else placeOnNewTrack(p, title, n, Native.fileInfo(f.path)!![0], position) } }
    fun stopPreview() = Native.stopPreview(h)
    fun hitPad(pad: Int) = Native.triggerPad(h, pad, 0.9f)
    fun note(channel: Int, note: Int, on: Boolean) = Native.previewNote(h, channel, note, 0.85f, on)

    fun tapNote(channel: Int, note: Int) = viewModelScope.launch { note(channel, note, true); delay(220); note(channel, note, false) }

    // ------------------------------------------------------------------ export
    fun export(format: Int, kbps: Int, content: ExportContent) {
        val p = project ?: return; if (playing) stop()
        val q = when (content) {
            ExportContent.FULL -> p
            ExportContent.VOCALS -> p.copy(channels = p.channels.map { it.copy(mute = true) })
            ExportContent.BEAT -> p.copy(tracks = p.tracks.map { it.copy(mute = true) })
        }
        val end = when (content) { ExportContent.FULL -> p.endFrames; ExportContent.VOCALS -> p.clipsEnd; ExportContent.BEAT -> if (p.beatEnd > 0) p.endFrames else 0L }
        if (end == 0L) { message = Message(R.string.export_empty); return }
        job(R.string.job_export) {
            val dir = File(app.cacheDir, "exports").apply { deleteRecursively(); mkdirs() }
            val safe = p.name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim('.', ' ').ifEmpty { "SIFOX" }
            val suffix = when (content) { ExportContent.FULL -> ""; ExportContent.VOCALS -> " - Vocals"; ExportContent.BEAT -> " - Beat" }
            val f = File(dir, "$safe$suffix.${if (format == AudioEngine.MP3) "mp3" else "wav"}")
            val r = offline { it.render(q, end, 2L * SR, f.path, format, kbps) }
            if (r == null) { f.delete(); message = Message(R.string.export_failed) } else exported = f
        }
    }
    fun saveExportTo(uri: Uri) { val f = exported ?: return
        job(R.string.job_export) { withContext(Dispatchers.IO) { (app.contentResolver.openOutputStream(uri, "w") ?: throw IOException()).use { o -> f.inputStream().use { it.copyTo(o) } } }; message = Message(R.string.saved) } }

    // ------------------------------------------------------------------ latency calibration
    fun calibrate(done: (Int) -> Unit) = job(R.string.job_calibrate) {
        if (playing) stop()
        if (!openDevice(true)) return@job
        delay(400); Native.startCalibration(h); var r = -1
        for (i in 0 until 80) { delay(100); r = Native.calibrationResult(h); if (r != -1) break }
        openDevice(monitor && project != null); if (project == null) Native.stopDevice(h)
        if (r >= 0) { settings.measuredLatency = r; message = Message(R.string.calibrated, r * 1000 / SR); done(r) } else message = Message(R.string.calibrate_failed)
    }

    override fun onCleared() { stop(); engine.close() }

    companion object {
        const val PEAK = 512
        private val HEADPHONES = setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET, 26 /* BLE headset */)
    }
}
