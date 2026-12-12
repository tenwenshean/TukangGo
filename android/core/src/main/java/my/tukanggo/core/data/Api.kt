package my.tukanggo.core.data

import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.storage.storage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.util.UUID
import kotlin.time.Duration.Companion.hours

/**
 * Every call the apps make to the backend. Anything that changes a job goes through a
 * database function (rpc), so the rules live on the server, not in the app.
 */
object Api {
    private val client get() = Backend.client
    private val db get() = Backend.client.postgrest

    fun uid(): String? = client.auth.currentUserOrNull()?.id

    private suspend fun call(fn: String, params: JsonObject = buildJsonObject { }) = db.rpc(fn, params)

    // ---------- auth & profile ----------

    suspend fun signIn(email: String, password: String) {
        client.auth.signInWith(Email) {
            this.email = email.trim()
            this.password = password
        }
    }

    /** Returns true if signed in straight away, false if Supabase wants the email confirmed first. */
    suspend fun signUp(
        email: String, password: String, role: String, fullName: String, phone: String, categories: List<String>,
    ): Boolean {
        client.auth.signUpWith(Email) {
            this.email = email.trim()
            this.password = password
            data = buildJsonObject {
                put("role", role)
                put("full_name", fullName.trim())
                put("phone", phone.trim())
                putJsonArray("categories") { categories.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
            }
        }
        return client.auth.currentSessionOrNull() != null
    }

    suspend fun signOut() = client.auth.signOut()

    suspend fun myProfile(): Profile? {
        val id = uid() ?: return null
        return profile(id)
    }

    suspend fun profile(id: String): Profile? =
        client.from("profiles").select { filter { eq("id", id) } }.decodeSingleOrNull()

    suspend fun updateProfile(fullName: String, phone: String) {
        call("update_my_profile", buildJsonObject { put("p_full_name", fullName); put("p_phone", phone) })
    }

    // ---------- catalogue ----------

    suspend fun categories(): List<Category> =
        client.from("service_categories").select { order("sort", Order.ASCENDING) }.decodeList()

    suspend fun jobTypes(categoryId: String): List<JobType> =
        client.from("job_types").select {
            filter { eq("category_id", categoryId); eq("active", true) }
            order("min_price", Order.ASCENDING)
        }.decodeList()

    // ---------- jobs (customer) ----------

    suspend fun requestJob(
        jobTypeId: Int, price: Double, note: String, addressFull: String, areaLabel: String,
        lat: Double, lng: Double, preferredWorkerId: String?,
    ): Job = call("request_job", buildJsonObject {
        put("p_job_type_id", jobTypeId)
        put("p_offer_price", price)
        put("p_note", note)
        put("p_address_full", addressFull)
        put("p_area_label", areaLabel)
        put("p_lat", lat)
        put("p_lng", lng)
        put("p_preferred_worker_id", preferredWorkerId)
    }).decodeAs()

    suspend fun job(id: String): Job? =
        client.from("jobs").select { filter { eq("id", id) } }.decodeSingleOrNull()

    suspend fun myJobsAsCustomer(): List<Job> {
        val me = uid() ?: return emptyList()
        return client.from("jobs").select {
            filter { eq("customer_id", me) }
            order("created_at", Order.DESCENDING)
            limit(50)
        }.decodeList()
    }

    suspend fun myJobsAsWorker(): List<Job> {
        val me = uid() ?: return emptyList()
        return client.from("jobs").select {
            filter { eq("worker_id", me) }
            order("created_at", Order.DESCENDING)
            limit(50)
        }.decodeList()
    }

    suspend fun cancelJob(id: String): Job =
        call("cancel_job", buildJsonObject { put("p_job", id) }).decodeAs()

    suspend fun raiseOffer(id: String, price: Double): Job =
        call("raise_offer", buildJsonObject { put("p_job", id); put("p_new_price", price) }).decodeAs()

    suspend fun tracking(jobId: String): Tracking? =
        client.from("job_tracking").select { filter { eq("job_id", jobId) } }.decodeSingleOrNull()

    suspend fun updateCustomerLocation(jobId: String, lat: Double, lng: Double) {
        call("update_customer_location", buildJsonObject { put("p_job", jobId); put("p_lat", lat); put("p_lng", lng) })
    }

    suspend fun workerInfo(id: String): WorkerInfo? =
        client.from("workers").select { filter { eq("id", id) } }.decodeSingleOrNull()

    // ---------- jobs (worker) ----------

    suspend fun setOnline(online: Boolean) {
        call("set_online", buildJsonObject { put("p_online", online) })
    }

    suspend fun updateMyLocation(lat: Double, lng: Double) {
        call("update_my_location", buildJsonObject { put("p_lat", lat); put("p_lng", lng) })
    }

    suspend fun myOffers(): List<Offer> = call("my_offers").decodeList()

    suspend fun acceptOffer(offerId: Long): String =
        call("accept_offer", buildJsonObject { put("p_offer_id", offerId) }).decodeAs()

    suspend fun declineOffer(offerId: Long) {
        call("decline_offer", buildJsonObject { put("p_offer_id", offerId) })
    }

    suspend fun updateStatus(jobId: String, status: String): Job =
        call("worker_update_status", buildJsonObject { put("p_job", jobId); put("p_status", status) }).decodeAs()

    suspend fun completeJob(jobId: String, proofPath: String): Job =
        call("complete_job", buildJsonObject { put("p_job", jobId); put("p_proof_path", proofPath) }).decodeAs()

    suspend fun activeWorkerJob(): Job? = myJobsAsWorker().firstOrNull { it.isActive }

    /** Uploads the proof photo to proofs/<job id>/<time>.jpg and returns the path. */
    suspend fun uploadProof(jobId: String, jpeg: ByteArray): String {
        val path = "$jobId/${System.currentTimeMillis()}.jpg"
        client.storage.from("proofs").upload(path, jpeg)
        return path
    }

    suspend fun signedUrl(bucket: String, path: String): String =
        client.storage.from(bucket).createSignedUrl(path, 1.hours)

    // ---------- chat ----------

    suspend fun messages(jobId: String): List<ChatMessage> =
        client.from("messages").select {
            filter { eq("job_id", jobId) }
            order("id", Order.ASCENDING)
        }.decodeList()

    suspend fun sendMessage(jobId: String, body: String) {
        val me = uid() ?: return
        client.from("messages").insert(buildJsonObject {
            put("job_id", jobId)
            put("sender_id", me)
            put("body", body.trim())
        })
    }

    // ---------- reviews & favourites ----------

    suspend fun review(jobId: String): Review? =
        client.from("reviews").select { filter { eq("job_id", jobId) } }.decodeSingleOrNull()

    suspend fun submitReview(jobId: String, rating: Int, endorsements: List<String>, comment: String, favourite: Boolean) {
        call("submit_review", buildJsonObject {
            put("p_job", jobId)
            put("p_rating", rating)
            putJsonArray("p_endorsements") { endorsements.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
            put("p_comment", comment)
            put("p_favourite", favourite)
        })
    }

    suspend fun setFavourite(workerId: String, on: Boolean) {
        call("set_favourite", buildJsonObject { put("p_worker", workerId); put("p_on", on) })
    }

    suspend fun myFavourites(): List<Favourite> = call("my_favourites").decodeList()

    suspend fun whoFavouritedMe(): List<FavouritedBy> = call("who_favourited_me").decodeList()

    // ---------- wallet ----------

    suspend fun walletSummary(): WalletSummary =
        call("wallet_summary").decodeList<WalletSummary>().firstOrNull() ?: WalletSummary()

    suspend fun walletEntries(): List<WalletEntry> {
        val me = uid() ?: return emptyList()
        return client.from("wallet_entries").select {
            filter { eq("worker_id", me) }
            order("id", Order.DESCENDING)
            limit(100)
        }.decodeList()
    }

    // ---------- reports ----------

    suspend fun uploadReportPhoto(jpeg: ByteArray): String {
        val me = uid() ?: error("Please sign in")
        val path = "$me/${UUID.randomUUID()}.jpg"
        client.storage.from("reports").upload(path, jpeg)
        return path
    }

    suspend fun createReport(jobId: String?, category: String, description: String, photos: List<String>): String =
        call("create_report", buildJsonObject {
            put("p_job", jobId)
            put("p_category", category)
            put("p_description", description)
            putJsonArray("p_photo_paths") { photos.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
        }).decodeAs()

    suspend fun myReports(): List<Report> {
        val me = uid() ?: return emptyList()
        return client.from("reports").select {
            filter { eq("reporter_id", me) }
            order("created_at", Order.DESCENDING)
        }.decodeList()
    }

    suspend fun report(id: String): Report? =
        client.from("reports").select { filter { eq("id", id) } }.decodeSingleOrNull()

    suspend fun reportMessages(reportId: String): List<ReportMessage> =
        client.from("report_messages").select {
            filter { eq("report_id", reportId) }
            order("id", Order.ASCENDING)
        }.decodeList()

    suspend fun sendReportMessage(reportId: String, body: String) {
        val me = uid() ?: return
        client.from("report_messages").insert(buildJsonObject {
            put("report_id", reportId)
            put("sender_id", me)
            put("body", body.trim())
        })
    }

    // ---------- notifications ----------

    suspend fun latestNotificationId(): Long {
        val me = uid() ?: return 0
        return client.from("notifications").select {
            filter { eq("user_id", me) }
            order("id", Order.DESCENDING)
            limit(1)
        }.decodeList<AppNotification>().firstOrNull()?.id ?: 0
    }

    suspend fun notificationsAfter(id: Long): List<AppNotification> {
        val me = uid() ?: return emptyList()
        return client.from("notifications").select {
            filter { eq("user_id", me); gt("id", id) }
            order("id", Order.ASCENDING)
            limit(20)
        }.decodeList()
    }
}

/** Turns a Supabase / Postgres error into one readable sentence for the screen. */
fun Throwable.friendly(): String {
    val raw = message ?: return "Something went wrong. Please try again."
    // Postgres "raise exception" text comes back inside the error message.
    Regex("\"message\"\\s*:\\s*\"([^\"]+)\"").find(raw)?.let { return it.groupValues[1] }
    val firstLine = raw.lineSequence().first().trim()
    return when {
        firstLine.contains("Invalid login credentials", true) -> "Wrong email or password."
        firstLine.contains("Unable to resolve host", true) || firstLine.contains("timeout", true) ->
            "No connection. Check your internet and try again."
        firstLine.length > 160 -> firstLine.take(160) + "…"
        else -> firstLine
    }
}
