package io.legado.app.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import io.legado.app.constant.AppLog
import io.legado.app.domain.gateway.ReadingProgressGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/** Flushes queued offline reading progress once network connectivity returns. */
class ReadingProgressSyncJobService : JobService() {
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var activeJob: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val gateway = GlobalContext.getOrNull()?.getOrNull<ReadingProgressGateway>()
        if (gateway == null || !gateway.isConfigured) {
            jobFinished(params, false)
            return false
        }
        activeJob?.cancel()
        activeJob = serviceScope.launch {
            var reschedule = false
            try {
                gateway.flush()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppLog.put("后台补传云端阅读进度失败", error)
                reschedule = true
            } finally {
                jobFinished(params, reschedule)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        activeJob?.cancel()
        activeJob = null
        return true
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val JOB_ID = 0x4C505359 // "LPSY"

        fun schedule(context: Context) {
            runCatching {
                val appContext = context.applicationContext
                val scheduler = appContext.getSystemService(JobScheduler::class.java) ?: return
                val info = JobInfo.Builder(
                    JOB_ID,
                    ComponentName(appContext, ReadingProgressSyncJobService::class.java),
                )
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setBackoffCriteria(30_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .build()
                scheduler.schedule(info)
            }
        }
    }
}
