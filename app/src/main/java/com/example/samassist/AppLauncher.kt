package com.example.samassist

import android.content.Context
import android.content.Intent
import java.util.Locale

/** Finds an installed app by the name you spoke, e.g. "youtube" or "you tube". */
object AppLauncher {

    data class Match(val label: String, val intent: Intent)

    private data class Candidate(val score: Int, val label: String, val packageName: String)

    @Suppress("DEPRECATION")
    fun find(context: Context, spoken: String): Match? {
        val pm = context.packageManager
        val target = normalise(spoken)
        if (target.isEmpty()) return null

        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)

        val candidates = pm.queryIntentActivities(launcherIntent, 0).mapNotNull { info ->
            val label = info.loadLabel(pm).toString()
            val name = normalise(label)
            val score = when {
                name == target -> 0
                name.startsWith(target) -> 1
                name.contains(target) -> 2
                name.length >= 3 && target.contains(name) -> 3
                else -> return@mapNotNull null
            }
            Candidate(score, label, info.activityInfo.packageName)
        }

        val best = candidates.minWithOrNull(
            compareBy<Candidate>({ it.score }, { it.label.length })
        ) ?: return null

        val launch = pm.getLaunchIntentForPackage(best.packageName) ?: return null
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return Match(best.label, launch)
    }

    private fun normalise(s: String): String =
        s.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
}
