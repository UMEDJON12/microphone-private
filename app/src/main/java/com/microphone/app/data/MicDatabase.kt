package com.microphone.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import com.microphone.app.audio.dsp.DspConfig
import com.microphone.app.audio.dsp.EchoPreset
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject

@Entity(tableName = "projects")
data class RecordingProject(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val voicePath: String,
    val durationMs: Long,
    val createdAt: Long,
    val backingPcmPath: String = "",
    val backingName: String = "",
    val customAmbientPcmPath: String = "",
    val customAmbientName: String = "",
    val dspJson: String = "",
    val lastExportPath: String = "",
) {
    fun dspConfig(): DspConfig {
        if (dspJson.isBlank()) return DspConfig()
        return runCatching {
            val j = JSONObject(dspJson)
            val preset = EchoPreset.fromId(j.optString("presetId", EchoPreset.POETRY_HALL.id))
            DspConfig(
                presetId = preset.id,
                voiceGain = j.optDouble("voiceGain", 1.0).toFloat(),
                reverbMix = j.optDouble("reverbMix", preset.reverbMix.toDouble()).toFloat(),
                reverbSize = j.optDouble("reverbSize", preset.reverbSize.toDouble()).toFloat(),
                reverbDamping = j.optDouble("reverbDamping", preset.reverbDamping.toDouble()).toFloat(),
                preDelayMs = j.optDouble("preDelayMs", preset.preDelayMs.toDouble()).toFloat(),
                echoMix = j.optDouble("echoMix", preset.echoMix.toDouble()).toFloat(),
                echoDelayMs = j.optDouble("echoDelayMs", preset.echoDelayMs.toDouble()).toFloat(),
                echoFeedback = j.optDouble("echoFeedback", preset.echoFeedback.toDouble()).toFloat(),
                warmthDb = j.optDouble("warmthDb", preset.warmthDb.toDouble()).toFloat(),
                presenceDb = j.optDouble("presenceDb", preset.presenceDb.toDouble()).toFloat(),
                compressorAmount = j.optDouble("compressorAmount", preset.compressorAmount.toDouble()).toFloat(),
                noiseGateDb = j.optDouble("noiseGateDb", preset.noiseGateDb.toDouble()).toFloat(),
                backingVolume = j.optDouble("backingVolume", 0.35).toFloat(),
                backingLoop = j.optBoolean("backingLoop", true),
                backingDucking = j.optDouble("backingDucking", 0.45).toFloat(),
                ambientId = j.optString("ambientId", "none"),
                ambientVolume = j.optDouble("ambientVolume", 0.30).toFloat(),
                ambientLoop = j.optBoolean("ambientLoop", true),
                ambientDucking = j.optDouble("ambientDucking", 0.20).toFloat(),
                fadeInSec = j.optDouble("fadeInSec", 1.0).toFloat(),
                fadeOutSec = j.optDouble("fadeOutSec", 2.0).toFloat(),
            ).sanitized()
        }.getOrDefault(DspConfig())
    }

    companion object {
        fun encodeDsp(c: DspConfig): String = JSONObject().apply {
            put("presetId", c.presetId)
            put("voiceGain", c.voiceGain.toDouble())
            put("reverbMix", c.reverbMix.toDouble())
            put("reverbSize", c.reverbSize.toDouble())
            put("reverbDamping", c.reverbDamping.toDouble())
            put("preDelayMs", c.preDelayMs.toDouble())
            put("echoMix", c.echoMix.toDouble())
            put("echoDelayMs", c.echoDelayMs.toDouble())
            put("echoFeedback", c.echoFeedback.toDouble())
            put("warmthDb", c.warmthDb.toDouble())
            put("presenceDb", c.presenceDb.toDouble())
            put("compressorAmount", c.compressorAmount.toDouble())
            put("noiseGateDb", c.noiseGateDb.toDouble())
            put("backingVolume", c.backingVolume.toDouble())
            put("backingLoop", c.backingLoop)
            put("backingDucking", c.backingDucking.toDouble())
            put("ambientId", c.ambientId)
            put("ambientVolume", c.ambientVolume.toDouble())
            put("ambientLoop", c.ambientLoop)
            put("ambientDucking", c.ambientDucking.toDouble())
            put("fadeInSec", c.fadeInSec.toDouble())
            put("fadeOutSec", c.fadeOutSec.toDouble())
        }.toString()
    }
}

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<RecordingProject>>

    @Query("SELECT * FROM projects WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): RecordingProject?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(project: RecordingProject): Long

    @Update
    suspend fun update(project: RecordingProject)

    @Delete
    suspend fun delete(project: RecordingProject)
}

@Database(entities = [RecordingProject::class], version = 1, exportSchema = false)
abstract class MicDatabase : RoomDatabase() {
    abstract fun projects(): ProjectDao

    companion object {
        @Volatile
        private var instance: MicDatabase? = null

        fun get(context: Context): MicDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    MicDatabase::class.java,
                    "microphone.db",
                ).build().also { instance = it }
            }
    }
}
