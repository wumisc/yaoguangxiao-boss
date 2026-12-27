package com.wumisc.skipper.learn

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Process

/**
 * L2 后台深度补扫的调度器（JobScheduler，不常驻、不轮询）。
 *
 * 只在「充电 + 熄屏空闲 + 电量不低 + 无网络」时由系统拉起 :learner 进程扫一个包；
 * 扫完即结束，进程随系统回收，不会把主进程的 FileObserver / 心跳一直挂住。
 */
object LearnJobScheduler {
    const val JOB_ID = 0x59474244 // "YGBD"

    fun schedule(context: Context, delayMs: Long = 0L): Boolean = runCatching {
        val js = context.getSystemService(JobScheduler::class.java) ?: return false
        if (delayMs <= 0L && js.getPendingJob(JOB_ID) != null) return true
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, LearnJobService::class.java))
            .setRequiresCharging(true)
            .setRequiresDeviceIdle(true)
            .setRequiresBatteryNotLow(true)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
            .setPersisted(true)
            .setMinimumLatency(delayMs.coerceAtLeast(0L))
            .build()
        js.schedule(job) == JobScheduler.RESULT_SUCCESS
    }.getOrDefault(false)

    fun cancel(context: Context) {
        runCatching { context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID) }
    }

    fun isPending(context: Context): Boolean = runCatching {
        context.getSystemService(JobScheduler::class.java)?.getPendingJob(JOB_ID) != null
    }.getOrDefault(false)
}

class LearnJobService : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        val ctx = applicationContext
        DeepLearnRunner.resetStop()
        Thread({
            // 最低优先级：就算系统允许跑，也不跟前台抢 CPU
            Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST)
            val next = runCatching { DeepLearnRunner.run(ctx) }.getOrNull()
            jobFinished(params, false)
            if (next != null) LearnJobScheduler.schedule(ctx, next)
        }, "ygb-deep-learn").start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        // 系统提前收回（温度/调度变更/灭屏策略）：标记停止，让 JobScheduler 稍后重试。
        DeepLearnRunner.requestStop()
        return true
    }
}