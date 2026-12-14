package com.nnazuna.nnaclicker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Debug builds only: opens floating overlays on command so the UI screenshot script can
 * capture them. `adb shell am broadcast -p com.nnazuna.nnaclicker -a com.nnazuna.nnaclicker.DEBUG_UI --es show <what>`
 */
class DebugUiReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val svc = RecorderService.instance ?: return
        when (intent.getStringExtra("show")) {
            "panel" -> svc.showPanel()
            "menu" -> { svc.showPanel(); svc.openMenu() }
            "setups" -> svc.showSavedSetups()
            "multi" -> svc.startMultiTarget()
            "quick" -> svc.quickTap.startQuickTap()
            "pill" -> {
                val rec = AutoTap.quickTap(540f, 1200f, 1500, System.currentTimeMillis())
                svc.showPanel()
                svc.runPillForDebug(rec)
            }
            "hide" -> {
                svc.stopAll()
                svc.quickTap.removePicker(false)
                svc.multiTap.removeMultiPicker(false)
                svc.setupList.closeSetupList()
                svc.closeMenu()
                svc.removeRunPillForDebug()
                svc.hidePanel()
            }
        }
    }
}
