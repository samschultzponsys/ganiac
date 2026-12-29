package com.spazcat.gainiac.tone

import android.app.Activity
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.audiofx.Visualizer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

class ToneActivity : Activity() {
    // Fields, or garbage collection stops the tone.
    private lateinit var track: AudioTrack
    private lateinit var meter: Visualizer
    private var count = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val rate = 48000
        val amplitude = 32767 * 10.0.pow(BuildConfig.LEVEL_DB / 20.0)
        val samples = ShortArray(rate * 2) { i -> (amplitude * sin(2 * PI * 440 * (i / 2) / rate)).toInt().toShort() }
        track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setBufferSizeInBytes(samples.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track.write(samples, 0, samples.size)
        track.setLoopPoints(0, rate, -1)
        track.play()
        Log.i(TAG, "session ${track.audioSessionId}")

        // The fixture may look at the whole output mix. Gainiac itself never touches session 0.
        meter = Visualizer(0)
        meter.measurementMode = Visualizer.MEASUREMENT_MODE_PEAK_RMS
        meter.scalingMode = Visualizer.SCALING_MODE_AS_PLAYED
        meter.enabled = true
        val handler = Handler(Looper.getMainLooper())
        val m = Visualizer.MeasurementPeakRms()
        handler.post(object : Runnable {
            override fun run() {
                meter.getMeasurementPeakRms(m)
                // Numbered, because Android 10 and 11 merge identical log lines.
                Log.i(TAG, "rms ${m.mRms} #${count++}")
                handler.postDelayed(this, 200)
            }
        })
    }

    private companion object { const val TAG = "ToneFixture" }
}
