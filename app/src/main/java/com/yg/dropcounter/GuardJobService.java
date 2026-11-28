package com.yg.dropcounter;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/**
 * 第二道守护：JobScheduler 周期任务（15 分钟，持久化）。
 * 和 AlarmManager 看门狗互为备份——闹钟可能被厂商省电策略延迟，
 * 而 JobScheduler 由系统统一调度，进程被清掉后依然会被唤起。
 */
public class GuardJobService extends JobService {

    public static final int JOB_ID = 9001;

    public static void schedule(Context c) {
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(c, GuardJobService.class))
                    .setPeriodic(15L * 60 * 1000)
                    .setPersisted(true)              // 重启后仍然有效，依赖 RECEIVE_BOOT_COMPLETED
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
                    .build();
            js.schedule(job);
        } catch (Exception ignore) {
        }
    }

    public static void cancel(Context c) {
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js != null) js.cancel(JOB_ID);
        } catch (Exception ignore) {
        }
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        try {
            if (AppState.monitoring(this) && !DetectService.isRunning()) {
                if (DetectService.start(this)) {
                    AppState.noteRestart(this, "job");
                }
            }
        } catch (Exception ignore) {
        }
        jobFinished(params, false);
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;   // 被中断就排回队列
    }
}
