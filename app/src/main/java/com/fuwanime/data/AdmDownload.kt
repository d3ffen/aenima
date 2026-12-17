package com.fuwanime.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Hands downloads over to Advanced Download Manager (ADM), when the user picked it as the download engine.
 *
 * ADM's documented intent API (DVGet/ADM integration notes): `ACTION_MAIN` + component `<pkg>.AEditor`,
 * `EXTRA_TEXT` = link, `com.android.extra.filename` = file name, and the header names as string extras.
 * Batch add uses the extra `com.dv.get.ACTION_LIST_ADD` with one link per line (no editor window opens).
 * ADM offers no status/query API, so a hand-off is fire-and-forget: the app cannot show its progress or play it offline.
 */
object AdmDownload {

    /** Free ADM, ADM Pro, DVGet and DVGet Pro. */
    val PACKAGES = listOf("com.dv.adm", "com.dv.adm.pay", "com.dv.get", "com.dv.get.pro")

    fun installedPackage(context: Context): String? = PACKAGES.firstOrNull { pkg ->
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
    }

    fun isInstalled(context: Context): Boolean = installedPackage(context) != null

    /** Opens ADM's "add download" editor with the link and file name filled in. */
    fun send(context: Context, url: String, fileName: String?, headers: List<Pair<String, String>>): Boolean {
        val pkg = installedPackage(context) ?: return false
        val intent = editorIntent(pkg)
            .putExtra(Intent.EXTRA_TEXT, url)
            .apply {
                if (!fileName.isNullOrBlank()) putExtra("com.android.extra.filename", fileName)
                headers.forEach { (name, value) -> putExtra(name, value) }
            }
        if (launch(context, intent)) return true
        // Some ADM builds moved the editor; the implicit ACTION_VIEW form still opens the same dialog.
        val implicitIntent = Intent(Intent.ACTION_VIEW)
            .setPackage(pkg)
            .setDataAndType(Uri.parse(url), "*/*")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return launch(context, implicitIntent)
    }

    /** Adds several links straight to ADM's download list (no editor window). */
    fun sendBatch(context: Context, urls: List<String>, headers: List<Pair<String, String>>): Boolean {
        if (urls.isEmpty()) return false
        val pkg = installedPackage(context) ?: return false
        val intent = editorIntent(pkg)
            .putExtra("com.dv.get.ACTION_LIST_ADD", urls.joinToString("\n"))
            .putExtra("com.dv.get.ACTION_LIST_OPEN", true)
        if (headers.isNotEmpty()) {
            intent.putExtra("headers", headers.flatMap { listOf(it.first, it.second) }.toTypedArray())
        }
        return launch(context, intent)
    }

    private fun editorIntent(pkg: String): Intent =
        Intent(Intent.ACTION_MAIN)
            .setClassName(pkg, "$pkg.AEditor")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun launch(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
