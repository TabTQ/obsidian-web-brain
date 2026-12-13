package dev.brain.core.data

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/** Sends queued captures once the phone is online. WorkManager retries with backoff. */
@HiltWorker
class OutboxWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val captures: CaptureRepository,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = if (captures.flush()) Result.success() else Result.retry()

    companion object { const val NAME = "brain-outbox" }
}
