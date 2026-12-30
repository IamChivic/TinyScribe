package com.example.data

import kotlinx.coroutines.flow.Flow
import java.io.File

class TranscriptRepository(
    private val transcriptionDao: TranscriptionDao,
    private val recordingDao: RecordingDao,
) {
    val allTranscriptions: Flow<List<TranscriptionEntity>> = transcriptionDao.observeAll()
    val allRecordings: Flow<List<RecordingEntity>> = recordingDao.observeAll()

    fun observeTranscription(id: Long): Flow<TranscriptionEntity?> = transcriptionDao.observeById(id)

    suspend fun getTranscription(id: Long): TranscriptionEntity? = transcriptionDao.getById(id)

    suspend fun saveTranscription(entity: TranscriptionEntity): Long {
        val normalized = entity.copy(
            wordCount = TranscriptionEntity.countWords(entity.body),
            updatedAt = System.currentTimeMillis(),
        )
        return transcriptionDao.insert(normalized)
    }

    suspend fun updateTranscription(entity: TranscriptionEntity) {
        transcriptionDao.update(
            entity.copy(
                wordCount = TranscriptionEntity.countWords(entity.body),
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    suspend fun toggleFavorite(id: Long, current: Boolean) {
        transcriptionDao.setFavorite(id, !current)
    }

    suspend fun renameTranscription(id: Long, newTitle: String) {
        val clean = newTitle.trim()
        if (clean.isNotEmpty()) {
            transcriptionDao.rename(id, clean)
        }
    }

    suspend fun deleteTranscription(id: Long) {
        transcriptionDao.deleteById(id)
    }

    suspend fun clearAllTranscriptions() {
        transcriptionDao.deleteAll()
    }

    suspend fun saveRecording(entity: RecordingEntity): Long = recordingDao.insert(entity)

    suspend fun renameRecording(id: Long, newTitle: String) {
        val clean = newTitle.trim()
        if (clean.isNotEmpty()) {
            recordingDao.rename(id, clean)
        }
    }

    suspend fun markRecordingTranscribed(recordingId: Long, transcriptionId: Long) {
        recordingDao.markTranscribed(recordingId, transcriptionId)
    }

    suspend fun deleteRecording(recording: RecordingEntity) {
        runCatching { File(recording.filePath).delete() }
        recordingDao.deleteById(recording.id)
    }
}
