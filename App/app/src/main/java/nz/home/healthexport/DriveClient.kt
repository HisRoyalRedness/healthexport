package nz.home.healthexport

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class DriveException(message: String, val code: Int = 0) : Exception(message)

/**
 * The few Drive REST v3 calls the app needs. With the drive.file scope Drive only shows the app
 * the files and folders it created itself.
 */
class DriveClient(private val accessToken: String) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val api = "https://www.googleapis.com/drive/v3/files"
    private val upload = "https://www.googleapis.com/upload/drive/v3/files"
    private val json = "application/json; charset=utf-8".toMediaType()

    /** True if [id] exists, is visible to the app and isn't in the trash. */
    suspend fun exists(id: String): Boolean {
        val url = "$api/$id".toHttpUrl().newBuilder().addQueryParameter("fields", "id,trashed").build()
        val (code, body) = call(Request.Builder().url(url).get(), allow404 = true)
        if (code == 404) return false
        return !JSONObject(body).optBoolean("trashed", false)
    }

    /** First non-trashed file the app can see with this name (and parent, if given). */
    suspend fun find(name: String, parentId: String?, folder: Boolean = false): String? {
        val q = buildString {
            append("name = '${name.replace("'", "\\'")}' and trashed = false")
            if (folder) append(" and mimeType = 'application/vnd.google-apps.folder'")
            if (parentId != null) append(" and '$parentId' in parents")
        }
        val url = api.toHttpUrl().newBuilder()
            .addQueryParameter("q", q)
            .addQueryParameter("fields", "files(id)")
            .addQueryParameter("spaces", "drive")
            .build()
        val (_, body) = call(Request.Builder().url(url).get())
        val files = JSONObject(body).getJSONArray("files")
        return if (files.length() > 0) files.getJSONObject(0).getString("id") else null
    }

    suspend fun createFolder(name: String): String {
        val meta = JSONObject().put("name", name).put("mimeType", "application/vnd.google-apps.folder")
        val url = api.toHttpUrl().newBuilder().addQueryParameter("fields", "id").build()
        val (_, body) = call(Request.Builder().url(url).post(meta.toString().toRequestBody(json)))
        return JSONObject(body).getString("id")
    }

    suspend fun download(id: String): String? {
        val url = "$api/$id".toHttpUrl().newBuilder().addQueryParameter("alt", "media").build()
        val (code, body) = call(Request.Builder().url(url).get(), allow404 = true)
        return if (code == 404) null else body
    }

    /** Creates a file in [parentId]. Returns its ID. */
    suspend fun create(name: String, parentId: String, mimeType: String, content: String): String {
        val meta = JSONObject()
            .put("name", name)
            .put("mimeType", mimeType)
            .put("parents", JSONArray().put(parentId))
        val multipart = MultipartBody.Builder()
            .setType("multipart/related".toMediaType())
            .addPart(meta.toString().toRequestBody(json))
            .addPart(content.toRequestBody(mimeType.toMediaType()))
            .build()
        val url = upload.toHttpUrl().newBuilder()
            .addQueryParameter("uploadType", "multipart")
            .addQueryParameter("fields", "id")
            .build()
        val (_, body) = call(Request.Builder().url(url).post(multipart))
        return JSONObject(body).getString("id")
    }

    /** Replaces the content of an existing file, keeping its ID. */
    suspend fun update(id: String, mimeType: String, content: String) {
        val url = "$upload/$id".toHttpUrl().newBuilder()
            .addQueryParameter("uploadType", "media")
            .addQueryParameter("fields", "id")
            .build()
        call(Request.Builder().url(url).patch(content.toRequestBody(mimeType.toMediaType())))
    }

    private suspend fun call(builder: Request.Builder, allow404: Boolean = false): Pair<Int, String> =
        withContext(Dispatchers.IO) {
            val req = builder.header("Authorization", "Bearer $accessToken").build()
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string() ?: ""
                if (resp.isSuccessful || (allow404 && resp.code == 404)) {
                    resp.code to body
                } else {
                    throw DriveException("Drive ${req.method} failed: HTTP ${resp.code} ${body.take(300)}", resp.code)
                }
            }
        }
}
