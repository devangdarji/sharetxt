package com.sharenote.app

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.Executors

data class NoteItem(
    val id: String,
    val title: String,
    val text: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long? = null,
    val order: Long? = null,
    val isPending: Boolean = false,
) {
    fun sortKey(): Long = order ?: createdAtMillis
}

object WorkspaceConfig {
    private const val PREFS_NAME = "sharenote_prefs"
    private const val KEY_WORKSPACE_ID = "workspace_id"
    private const val KEY_WAS_CLEARED = "workspace_cleared"
    private const val KEY_CACHED_NOTES = "cached_notes_json"

    fun get(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_WORKSPACE_ID, "")?.trim().orEmpty()
        if (saved.isNotEmpty()) return saved
        if (prefs.getBoolean(KEY_WAS_CLEARED, false)) return ""
        return BuildConfig.WORKSPACE_ID.trim()
    }

    fun set(context: Context, workspaceId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_WORKSPACE_ID, workspaceId.trim())
            .putBoolean(KEY_WAS_CLEARED, false)
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_WORKSPACE_ID)
            .remove(KEY_CACHED_NOTES)
            .putBoolean(KEY_WAS_CLEARED, true)
            .apply()
    }

    fun saveCachedNotes(context: Context, workspaceId: String, notes: List<NoteItem>) {
        val array = JSONArray()
        notes.forEach { n ->
            val obj = JSONObject()
                .put("id", n.id)
                .put("title", n.title)
                .put("text", n.text)
                .put("createdAtMillis", n.createdAtMillis)
            if (n.updatedAtMillis != null) {
                obj.put("updatedAtMillis", n.updatedAtMillis)
            }
            if (n.order != null) {
                obj.put("order", n.order)
            }
            array.put(obj)
        }
        val wrapper = JSONObject()
            .put("workspaceId", workspaceId)
            .put("items", array)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CACHED_NOTES, wrapper.toString())
            .apply()
    }

    fun loadCachedNotes(context: Context, workspaceId: String): List<NoteItem> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CACHED_NOTES, null) ?: return emptyList()
        return try {
            val wrapper = JSONObject(raw)
            if (wrapper.optString("workspaceId") != workspaceId) return emptyList()
            val array = wrapper.optJSONArray("items") ?: return emptyList()
            val list = ArrayList<NoteItem>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val updated = if (obj.has("updatedAtMillis")) obj.optLong("updatedAtMillis") else null
                val order = if (obj.has("order")) obj.optLong("order") else null
                list.add(
                    NoteItem(
                        id = obj.optString("id"),
                        title = obj.optString("title"),
                        text = obj.optString("text"),
                        createdAtMillis = obj.optLong("createdAtMillis"),
                        updatedAtMillis = updated,
                        order = order,
                        isPending = false,
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }
}

object PendingNotesStore {
    private const val PREFS_NAME = "sharenote_pending"
    private const val KEY_QUEUE = "pending_queue_json"

    @Synchronized
    fun enqueue(context: Context, workspaceId: String, title: String, text: String): NoteItem {
        val item = NoteItem(
            id = "pending_" + UUID.randomUUID().toString().replace("-", ""),
            title = title,
            text = text,
            createdAtMillis = System.currentTimeMillis(),
            updatedAtMillis = null,
            isPending = true,
        )
        val all = readAllRaw(context).toMutableList()
        all.add(0, PendingEntry(item.id, workspaceId, title, text, item.createdAtMillis))
        writeAllRaw(context, all)
        return item
    }

    @Synchronized
    fun getForWorkspace(context: Context, workspaceId: String): List<NoteItem> {
        return readAllRaw(context)
            .filter { it.workspaceId == workspaceId }
            .map {
                NoteItem(
                    id = it.id,
                    title = it.title,
                    text = it.text,
                    createdAtMillis = it.createdAtMillis,
                    updatedAtMillis = null,
                    isPending = true,
                )
            }
    }

    @Synchronized
    fun updatePending(context: Context, id: String, title: String, text: String) {
        val updated = readAllRaw(context).map {
            if (it.id == id) it.copy(title = title, text = text) else it
        }
        writeAllRaw(context, updated)
    }

    @Synchronized
    fun removeById(context: Context, id: String) {
        val remaining = readAllRaw(context).filterNot { it.id == id }
        writeAllRaw(context, remaining)
    }

    @Synchronized
    fun peekOldestFirst(context: Context): List<PendingEntry> = readAllRaw(context).reversed()

    private fun readAllRaw(context: Context): List<PendingEntry> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_QUEUE, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            val list = ArrayList<PendingEntry>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                list.add(
                    PendingEntry(
                        id = obj.optString("id"),
                        workspaceId = obj.optString("workspaceId"),
                        title = obj.optString("title"),
                        text = obj.optString("text"),
                        createdAtMillis = obj.optLong("createdAtMillis"),
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeAllRaw(context: Context, list: List<PendingEntry>) {
        val array = JSONArray()
        list.forEach { entry ->
            array.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("workspaceId", entry.workspaceId)
                    .put("title", entry.title)
                    .put("text", entry.text)
                    .put("createdAtMillis", entry.createdAtMillis)
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_QUEUE, array.toString())
            .apply()
    }

    data class PendingEntry(
        val id: String,
        val workspaceId: String,
        val title: String,
        val text: String,
        val createdAtMillis: Long,
    )
}

object NoteRepository {
    private const val PROJECT_ID = "sharenotedevapp"
    private const val API_KEY = "AIzaSyDxJjg3zvwSaoSJ9Z-N9Q-R-MZ5HOi66t8"
    private const val BASE_DOCS =
        "https://firestore.googleapis.com/v1/projects/$PROJECT_ID/databases/(default)/documents"
    private const val SYNC_JOB_ID = 4107

    private val executor = Executors.newCachedThreadPool()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val syncLock = Any()

    fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun queueOfflineNote(
        context: Context,
        workspaceId: String,
        title: String,
        text: String,
    ) {
        PendingNotesStore.enqueue(context.applicationContext, workspaceId, title, text)
        scheduleSyncJob(context.applicationContext)
    }

    fun scheduleSyncJob(context: Context) {
        val appCtx = context.applicationContext
        val scheduler = appCtx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        val info = JobInfo.Builder(
            SYNC_JOB_ID,
            ComponentName(appCtx, SaveNoteJobService::class.java)
        )
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setBackoffCriteria(10_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .build()
        scheduler.schedule(info)
    }

    fun flushPendingSync(context: Context): Boolean {
        synchronized(syncLock) {
            val entries = PendingNotesStore.peekOldestFirst(context)
            for (entry in entries) {
                try {
                    addNoteSync(entry.workspaceId, entry.title, entry.text, entry.createdAtMillis)
                    PendingNotesStore.removeById(context, entry.id)
                } catch (_: Exception) {
                    return false
                }
            }
            return true
        }
    }

    fun flushAndFetchAsync(
        context: Context,
        workspaceId: String,
        onSuccess: (List<NoteItem>) -> Unit,
        onError: (String) -> Unit,
    ) {
        val appCtx = context.applicationContext
        executor.execute {
            try {
                flushPendingSync(appCtx)
                val remote = fetchNotesSync(workspaceId)
                WorkspaceConfig.saveCachedNotes(appCtx, workspaceId, remote)
                mainHandler.post { onSuccess(remote) }
            } catch (e: Exception) {
                mainHandler.post { onError(e.message ?: "Sync failed") }
            }
        }
    }

    fun addNoteAsync(
        context: Context,
        workspaceId: String,
        title: String,
        text: String,
        order: Long,
        onQueuedOffline: () -> Unit,
        onSynced: () -> Unit,
    ) {
        val appCtx = context.applicationContext
        if (!isOnline(appCtx)) {
            queueOfflineNote(appCtx, workspaceId, title, text)
            mainHandler.post(onQueuedOffline)
            return
        }

        executor.execute {
            try {
                addNoteSync(workspaceId, title, text, order)
                mainHandler.post(onSynced)
            } catch (_: Exception) {
                queueOfflineNote(appCtx, workspaceId, title, text)
                mainHandler.post(onQueuedOffline)
            }
        }
    }

    fun swapOrderAsync(
        workspaceId: String,
        idA: String,
        orderA: Long,
        idB: String,
        orderB: Long,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        executor.execute {
            try {
                updateOrderSync(workspaceId, idA, orderA)
                updateOrderSync(workspaceId, idB, orderB)
                mainHandler.post(onSuccess)
            } catch (e: Exception) {
                mainHandler.post { onError(e.message ?: "Reorder failed") }
            }
        }
    }

    fun updateSingleOrderAsync(
        workspaceId: String,
        noteId: String,
        order: Long,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        executor.execute {
            try {
                updateOrderSync(workspaceId, noteId, order)
                mainHandler.post(onSuccess)
            } catch (e: Exception) {
                mainHandler.post { onError(e.message ?: "Reorder failed") }
            }
        }
    }

    fun updateNoteAsync(
        context: Context,
        workspaceId: String,
        noteId: String,
        isPending: Boolean,
        title: String,
        text: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        val appCtx = context.applicationContext
        if (isPending) {
            PendingNotesStore.updatePending(appCtx, noteId, title, text)
            mainHandler.post(onSuccess)
            return
        }

        executor.execute {
            try {
                updateNoteSync(workspaceId, noteId, title, text)
                mainHandler.post(onSuccess)
            } catch (e: Exception) {
                mainHandler.post { onError(e.message ?: "Update failed") }
            }
        }
    }

    fun deleteNoteAsync(
        context: Context,
        workspaceId: String,
        noteId: String,
        isPending: Boolean,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        val appCtx = context.applicationContext
        if (isPending) {
            PendingNotesStore.removeById(appCtx, noteId)
            mainHandler.post(onSuccess)
            return
        }

        executor.execute {
            try {
                deleteNoteSync(workspaceId, noteId)
                mainHandler.post(onSuccess)
            } catch (e: Exception) {
                mainHandler.post { onError(e.message ?: "Delete failed") }
            }
        }
    }

    private fun addNoteSync(workspaceId: String, title: String, text: String, order: Long) {
        val docId = UUID.randomUUID().toString().replace("-", "")
        val docPath =
            "projects/$PROJECT_ID/databases/(default)/documents/workspaces/$workspaceId/notes/$docId"

        val fields = JSONObject()
            .put("title", JSONObject().put("stringValue", title))
            .put("text", JSONObject().put("stringValue", text))
            .put("order", JSONObject().put("integerValue", order.toString()))

        val body = JSONObject().put(
            "writes",
            JSONArray().put(
                JSONObject()
                    .put(
                        "update",
                        JSONObject()
                            .put("name", docPath)
                            .put("fields", fields)
                    )
                    .put(
                        "updateTransforms",
                        JSONArray().put(
                            JSONObject()
                                .put("fieldPath", "createdAt")
                                .put("setToServerValue", "REQUEST_TIME")
                        )
                    )
            )
        )

        request("$BASE_DOCS:commit?key=$API_KEY", "POST", body.toString())
    }

    private fun updateNoteSync(workspaceId: String, noteId: String, title: String, text: String) {
        val encodedWorkspace = Uri.encode(workspaceId)
        val encodedNote = Uri.encode(noteId)
        val nowIso = formatIsoUtc(System.currentTimeMillis())
        val body = JSONObject().put(
            "fields",
            JSONObject()
                .put("title", JSONObject().put("stringValue", title))
                .put("text", JSONObject().put("stringValue", text))
                .put("updatedAt", JSONObject().put("timestampValue", nowIso))
        )
        val url =
            "$BASE_DOCS/workspaces/$encodedWorkspace/notes/$encodedNote?updateMask.fieldPaths=title&updateMask.fieldPaths=text&updateMask.fieldPaths=updatedAt&key=$API_KEY"
        request(url, "PATCH", body.toString())
    }

    private fun updateOrderSync(workspaceId: String, noteId: String, order: Long) {
        val encodedWorkspace = Uri.encode(workspaceId)
        val encodedNote = Uri.encode(noteId)
        val body = JSONObject().put(
            "fields",
            JSONObject().put("order", JSONObject().put("integerValue", order.toString()))
        )
        val url =
            "$BASE_DOCS/workspaces/$encodedWorkspace/notes/$encodedNote?updateMask.fieldPaths=order&key=$API_KEY"
        request(url, "PATCH", body.toString())
    }

    private fun fetchNotesSync(workspaceId: String): List<NoteItem> {
        val encodedWorkspace = Uri.encode(workspaceId)
        val body = JSONObject().put(
            "structuredQuery",
            JSONObject()
                .put("from", JSONArray().put(JSONObject().put("collectionId", "notes")))
                .put(
                    "orderBy",
                    JSONArray().put(
                        JSONObject()
                            .put("field", JSONObject().put("fieldPath", "createdAt"))
                            .put("direction", "DESCENDING")
                    )
                )
                .put("limit", 200)
        )

        val response = request(
            "$BASE_DOCS/workspaces/$encodedWorkspace:runQuery?key=$API_KEY",
            "POST",
            body.toString()
        )
        val array = JSONArray(response)
        val items = ArrayList<NoteItem>(array.length())

        for (i in 0 until array.length()) {
            val entry = array.optJSONObject(i) ?: continue
            val doc = entry.optJSONObject("document") ?: continue
            val name = doc.optString("name", "")
            val id = name.substringAfterLast("/", "")
            if (id.isEmpty()) continue

            val fields = doc.optJSONObject("fields") ?: continue
            val title = fields.optJSONObject("title")?.optString("stringValue", "").orEmpty()
            val text = fields.optJSONObject("text")?.optString("stringValue", "").orEmpty()
            val tsStr = fields.optJSONObject("createdAt")?.optString("timestampValue", "").orEmpty()
            val updStr = fields.optJSONObject("updatedAt")?.optString("timestampValue", "").orEmpty()
            val orderStr = fields.optJSONObject("order")?.optString("integerValue", "").orEmpty()
            items.add(
                NoteItem(
                    id = id,
                    title = title,
                    text = text,
                    createdAtMillis = parseIsoUtc(tsStr),
                    updatedAtMillis = if (updStr.isNotEmpty()) parseIsoUtc(updStr) else null,
                    order = orderStr.toLongOrNull(),
                    isPending = false,
                )
            )
        }

        return items.sortedByDescending { it.sortKey() }
    }

    private fun deleteNoteSync(workspaceId: String, noteId: String) {
        val encodedWorkspace = Uri.encode(workspaceId)
        val encodedNote = Uri.encode(noteId)
        request("$BASE_DOCS/workspaces/$encodedWorkspace/notes/$encodedNote?key=$API_KEY", "DELETE", null)
    }

    private fun request(urlStr: String, method: String, jsonBody: String?): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/json")
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
        }

        try {
            if (jsonBody != null) {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(jsonBody)
                }
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseText = if (stream != null) {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }

            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code: $responseText")
            }
            return responseText
        } finally {
            conn.disconnect()
        }
    }

    private fun formatIsoUtc(millis: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return fmt.format(Date(millis))
    }

    private fun parseIsoUtc(raw: String): Long {
        if (raw.isEmpty()) return System.currentTimeMillis()
        return try {
            val clean = if (raw.contains(".")) {
                raw.substringBefore(".") + "Z"
            } else {
                raw
            }
            val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            parser.parse(clean)?.time ?: System.currentTimeMillis()
        } catch (_: Exception) {
            System.currentTimeMillis()
        }
    }
}
