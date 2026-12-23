package com.sifox.rapstudio.audio

/** Raw JNI surface of the C++ engine (`app/src/main/cpp/jni.cpp`). Positions are frames at 48 kHz. */
object Native {
    init { System.loadLibrary("sifox") }

    external fun create(realtime: Boolean): Long
    external fun destroy(h: Long)
    external fun startDevice(h: Long, input: Boolean): Boolean
    external fun stopDevice(h: Long)
    external fun deviceRunning(h: Long): Boolean
    external fun deviceHasInput(h: Long): Boolean
    external fun roundTrip(h: Long): Int
    external fun xruns(h: Long): Int

    external fun paramNames(master: Boolean): Array<String>
    external fun paramRanges(master: Boolean): FloatArray
    external fun scaleNames(): Array<String>
    external fun snap(midi: Float, key: Int, scale: Int): Float

    external fun setTrackParam(h: Long, track: Int, param: Int, value: Float)
    external fun setMasterParam(h: Long, param: Int, value: Float)
    external fun removeTrack(h: Long, track: Int)

    external fun songBegin(h: Long, bpm: Float, swing: Float, patternBars: Int, bassInst: Int, leadInst: Int, loop: Boolean)
    external fun songChannels(h: Long, gains: FloatArray, mutes: Int, solos: Int)
    external fun songPad(h: Long, pad: Int, kit: Int, path: String?, gain: Float, semis: Float, pan: Float)
    external fun songPattern(h: Long, hits: IntArray, bass: IntArray, lead: IntArray)
    external fun songArrangement(h: Long, slots: IntArray)
    external fun songTrack(h: Long, id: Int, mute: Boolean, solo: Boolean, paths: Array<String>, geometry: LongArray, gains: FloatArray)
    external fun songCommit(h: Long)

    external fun play(h: Long, from: Long, record: Boolean, countInBars: Int)
    external fun stop(h: Long)
    external fun seek(h: Long, pos: Long)
    external fun setLoop(h: Long, on: Boolean, a: Long, b: Long)
    external fun setMetronome(h: Long, on: Boolean)
    external fun setInputGain(h: Long, db: Float)
    external fun setMonitor(h: Long, track: Int, on: Boolean, fx: Boolean)
    external fun position(h: Long): Long
    external fun recordedFrames(h: Long): Int
    external fun droppedFrames(h: Long): Int
    external fun startRecordFile(h: Long, path: String): Boolean
    external fun finishRecordFile(h: Long): Long
    external fun triggerPad(h: Long, pad: Int, velocity: Float)
    external fun previewNote(h: Long, channel: Int, note: Int, velocity: Float, on: Boolean)
    external fun previewSample(h: Long, kit: Int, pad: Int)
    external fun previewFile(h: Long, path: String): Boolean
    external fun stopPreview(h: Long)
    external fun startCalibration(h: Long)
    external fun calibrationResult(h: Long): Int
    external fun meters(h: Long, trackIds: IntArray, out: FloatArray)

    external fun peaks(path: String, samplesPerPeak: Int): FloatArray?
    external fun fileInfo(path: String): LongArray?
    external fun analyseVocal(path: String, offset: Long, len: Long): FloatArray?
    external fun analysePitch(path: String, offset: Long, len: Long): FloatArray?
    external fun renderPitch(path: String, offset: Long, len: Long, edits: FloatArray, out: String): Boolean
    external fun renderClips(paths: Array<String>, geometry: LongArray, gains: FloatArray, from: Long, to: Long, out: String): Boolean
    external fun detectBpm(path: String, offset: Long, len: Long): Float
    external fun alignToGrid(path: String, offset: Long, len: Long, start: Long, bpm: Float): Long
    external fun timeStretch(path: String, offset: Long, len: Long, speed: Double, out: String): Boolean
    external fun convertPcm(raw: String, rate: Int, channels: Int, isFloat: Boolean, out: String): Boolean
    /** Synthesises the drums of [kit] so that later calls find them ready. Slow the first time. */
    external fun prepareKit(kit: Int)
    external fun renderDrumFile(kit: Int, pad: Int, out: String): Boolean
    external fun renderMix(h: Long, from: Long, to: Long, path: String?, format: Int, kbps: Int, title: String, artist: String): FloatArray?
    external fun renderProgress(h: Long): Float
    external fun cancelRender(h: Long)
}
