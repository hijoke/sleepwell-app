package com.sleeppulse.app

import android.app.Application
import com.sleeppulse.app.di.AppContainer
import com.sleeppulse.app.worker.CoachReminderScheduler
import com.sleeppulse.app.worker.WorkScheduler

class SleepPulseApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        WorkScheduler.scheduleAll(
            context = this,
            autoSyncEnabled = container.prefs.isAutoSyncEnabled()
        )
        CoachReminderScheduler.scheduleAll(
            context = this,
            prefs = container.prefs
        )
    }
}
