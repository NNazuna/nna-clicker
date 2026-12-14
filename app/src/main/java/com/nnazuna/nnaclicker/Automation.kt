package com.nnazuna.nnaclicker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Lets other apps (Tasker, MacroDroid, adb) start or stop playback with a broadcast.
 * Off by default: it only works after "Allow other apps" is turned on in Settings.
 *
 * Actions (send to package com.nnazuna.nnaclicker):
 * - [ACTION_PLAY] with extra "name" (recording name) or "id"; neither = the selected recording.
 * - [ACTION_STOP] stops playback.
 */
object Automation {
    const val ACTION_PLAY = "com.nnazuna.nnaclicker.action.PLAY"
    const val ACTION_STOP = "com.nnazuna.nnaclicker.action.STOP"
    const val EXTRA_NAME = "name"
    const val EXTRA_ID = "id"

    /** The recording to play: exact id first, then name ignoring case and outer spaces, else null. */
    fun resolve(recs: List<Recording>, id: String?, name: String?): Recording? {
        id?.takeIf { it.isNotBlank() }?.let { want -> return recs.firstOrNull { it.id == want } }
        name?.trim()?.takeIf { it.isNotEmpty() }?.let { want ->
            return recs.firstOrNull { it.name.trim().equals(want, ignoreCase = true) }
        }
        return null
    }

    /** Help text shown in Settings. */
    const val HELP =
        "Send a broadcast intent to package com.nnazuna.nnaclicker.\n\n" +
        "Play:\nAction: $ACTION_PLAY\nExtra: name:<recording name>  (or id:<id>; leave out to play the selected one)\n\n" +
        "Stop:\nAction: $ACTION_STOP\n\n" +
        "In Tasker: System → Send Intent, set Package to com.nnazuna.nnaclicker and Target to Broadcast Receiver.\n\n" +
        "The accessibility service must be on. Playback uses the recording's own settings.\n\n" +
        "While this is on, any installed app can start your recordings. Turn it off when you don't use it."
}

class AutomationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val storage = Storage(context)
        if (!storage.allowAutomation) return
        val svc = RecorderService.instance ?: return
        L.load(context)
        when (intent.action) {
            Automation.ACTION_STOP -> svc.stopFromAutomation()
            Automation.ACTION_PLAY -> {
                val id = intent.getStringExtra(Automation.EXTRA_ID)
                val name = intent.getStringExtra(Automation.EXTRA_NAME)
                val rec = if (id == null && name == null) storage.selected()
                else Automation.resolve(storage.list(), id, name)
                if (rec == null) {
                    svc.toast("Automation: no recording named \"${name ?: id}\"")
                    return
                }
                svc.playFromAutomation(rec.id)
            }
        }
    }
}
