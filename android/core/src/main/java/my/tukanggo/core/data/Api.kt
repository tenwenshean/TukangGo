package my.tukanggo.core.data

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.storage.storage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.util.UUID
import kotlin.time.Duration.Companion.hours

/**
 * Every call the apps make to the backend. Anything that changes a job goes through a
 * database function (rpc), so the rules live on the server, not in the app.
 *
 * Two projects (see [Backend]):
 *  - account: sign-in, own profile, phone, notifications, reports (+ wallet/online/GPS in the worker app)
 *  - market:  catalogue, jobs, offers, tracking, chat, reviews, favourites, proof photos
 */
object Api {
    private val account: SupabaseClient get() = Backend.account
    private val market: SupabaseClient get() = Backend.market

    fun uid(): String? = account.auth.currentUserOrNull()?.id

    private suspend fun accountCall(fn: String, params: JsonObject = buildJsonObject { }) = account.postgrest.rpc(fn, params)
    private suspend fun marketCall(fn: String, params: JsonObject = buildJsonObject { }) = market.postgrest.rpc(fn, params)

    // ---------- auth & profile (account project) ----------

    suspend fun signIn(email: String, password: String) {
        account.auth.signInWith(Email) {
            this.email = email.trim()
            this.password = password
        }
    }

    /**
     * Creates an account in this app's own project. The same email can have a separate
     * customer account and worker account, because they live in different projects.
     * Returns true if signed in straight away, false if Supabase wants the email confirmed first.
     */
    suspend fun signUp(
        email: String, password: String, role: String, fullName: String, phone: String, categories: List<String>,
    ): Boolean {
        account.auth.signUpWith(Email) {
            this.email = email.trim()
            this.password = password
            data = buildJsonObject {
                put("full_name", fullName.trim())
                if (phone.isNotBlank()) put("phone", phone.trim())
                if (role == "worker") putJsonArray("categories") { categories.forEach { add(JsonPrimitive(it)) } }
            }
        }
        return account.auth.currentSessionOrNull() != null
    }

    suspend fun signOut() = account.auth.signOut()

    suspend fun myProfile(): Profile? {
        val id = uid() ?: return null
        return account.from("profiles").select { filter { eq("id", id) } }.decodeSingleOrNull()
    }

    /** Saves the name. The phone number only changes through SMS verification ([sendPhoneCode]). */
    suspend fun updateProfile(fullName: String, phone: String) {
        accountCall("update_my_profile", buildJsonObject { put("p_full_name", fullName); put("p_phone", phone) })
    }

    // ---------- phone verification (SMS OTP, account project) ----------

    /** Sends a 6-digit SMS code to [phone] (E.164, e.g. +60123456789). Also used to resend. */
    suspend fun sendPhoneCode(phone: String) {
        account.auth.updateUser { this.phone = phone }
    }

    /** Confirms the SMS code. On success the server marks the profile's phone as verified. */
    suspend fun verifyPhoneCode(phone: String, code: String) {
        account.auth.verifyPhoneOtp(type = OtpType.Phone.PHONE_CHANGE, phone = phone, token = code.trim())
    }

    // ---------- worker skills (worker project) ----------

    /** The signed-in worker's skills, licences and online flag (worker app only). */
    suspend fun myWorkerRow(): WorkerRow? {
        val me = uid() ?: return null
        return account.from("workers").select { filter { eq("id", me) } }.decodeSingleOrNull()
    }

    /** Sets the worker's skills, e.g. right after the first Google sign-in. */
    suspend fun setMyCategories(categories: List<String>) {
        accountCall("set_my_categories", buildJsonObject {
            putJsonArray("p_categories") { categories.forEach { add(JsonPrimitive(it)) } }
        })
    }

    // ---------- catalogue (market) ----------

    suspend fun categories(): List<Category> =
        market.from("service_categories").select { order("sort", Order.ASCENDING) }.decodeList()

    suspend fun jobTypes(categoryId: String): List<JobType> =
        market.from("job_types").select {
            filter { eq("category_id", categoryId); eq("active", true) }
            order("min_price", Order.ASCENDING)
        }.decodeList()

    // ---------- jobs (customer, market) ----------

    suspend fun requestJob(
        jobTypeId: Int, price: Double, note: String, addressFull: String, areaLabel: String,
        lat: Double, lng: Double, preferredWorkerId: String?,
    ): Job = marketCall("request_job", buildJsonObject {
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
        market.from("jobs").select { filter { eq("id", id) } }.decodeSingleOrNull()

    suspend fun myJobsAsCustomer(): List<Job> {
        val me = uid() ?: return emptyList()
        return market.from("jobs").select {
            filter { eq("customer_id", me) }
            order("created_at", Order.DESCENDING)
            limit(50)
        }.decodeList()
    }

    suspend fun myJobsAsWorker(): List<Job> {
        val me = uid() ?: return emptyList()
        return market.from("jobs").select {
            filter { eq("worker_id", me) }
            order("created_at", Order.DESCENDING)
            limit(50)
        }.decodeList()
    }

    suspend fun cancelJob(id: String): Job =
        marketCall("cancel_job", buildJsonObject { put("p_job", id) }).decodeAs()

    suspend fun raiseOffer(id: String, price: Double): Job =
        marketCall("raise_offer", buildJsonObject { put("p_job", id); put("p_new_price", price) }).decodeAs()

    suspend fun tracking(jobId: String): Tracking? =
        market.from("job_tracking").select { filter { eq("job_id", jobId) } }.decodeSingleOrNull()

    suspend fun updateCustomerLocation(jobId: String, lat: Double, lng: Double) {
        marketCall("update_customer_location", buildJsonObject { put("p_job", jobId); put("p_lat", lat); put("p_lng", lng) })
    }

    /**
     * A worker's marketplace reputation (rating, jobs done) from the customer project.
     * In the worker app, for the signed-in worker, it also includes skills/licences/online
     * from the worker project. The worker's name and phone come from the job itself
     * ([Job.workerName], [Job.workerPhone]) once they accept.
     */
    suspend fun workerInfo(id: String): WorkerInfo {
        val stats = runCatching {
            market.from("worker_stats").select { filter { eq("worker_id", id) } }.decodeSingleOrNull<WorkerStats>()
        }.getOrNull()
        val own = if (Backend.isWorkerApp && id == uid()) runCatching { myWorkerRow() }.getOrNull() else null
        return WorkerInfo(
            id = id,
            categories = own?.categories.orEmpty(),
            licences = own?.licences.orEmpty(),
            online = own?.online ?: false,
            rating = stats?.rating ?: 0.0,
            ratingCount = stats?.ratingCount ?: 0,
            jobsDone = stats?.jobsDone ?: 0,
        )
    }

    // ---------- jobs (worker) ----------

    /** Go online/offline (worker project). */
    suspend fun setOnline(online: Boolean) {
        accountCall("set_online", buildJsonObject { put("p_online", online) })
    }

    /**
     * Worker GPS: saved in the worker project (to find nearby workers) and, while the
     * worker has an active job, shared on the job's live tracking in the marketplace.
     */
    suspend fun updateMyLocation(lat: Double, lng: Double) {
        accountCall("update_my_location", buildJsonObject { put("p_lat", lat); put("p_lng", lng) })
        marketCall("update_job_tracking", buildJsonObject { put("p_lat", lat); put("p_lng", lng) })
    }

    suspend fun myOffers(): List<Offer> = marketCall("my_offers").decodeList()

    /**
     * The worker opened the offer to look at it. Returns how many workers have it open;
     * once 2 or more do, the server cuts everyone's remaining time to at most 5 seconds.
     */
    suspend fun viewOffer(offerId: Long): Int =
        marketCall("view_offer", buildJsonObject { put("p_offer_id", offerId) }).decodeAs()

    suspend fun acceptOffer(offerId: Long): String =
        marketCall("accept_offer", buildJsonObject { put("p_offer_id", offerId) }).decodeAs()

    suspend fun declineOffer(offerId: Long) {
        marketCall("decline_offer", buildJsonObject { put("p_offer_id", offerId) })
    }

    suspend fun updateStatus(jobId: String, status: String): Job =
        marketCall("worker_update_status", buildJsonObject { put("p_job", jobId); put("p_status", status) }).decodeAs()

    suspend fun completeJob(jobId: String, proofPath: String): Job =
        marketCall("complete_job", buildJsonObject { put("p_job", jobId); put("p_proof_path", proofPath) }).decodeAs()

    suspend fun activeWorkerJob(): Job? = myJobsAsWorker().firstOrNull { it.isActive }

    /** Uploads the proof photo to proofs/<job id>/<time>.jpg (marketplace) and returns the path. */
    suspend fun uploadProof(jobId: String, jpeg: ByteArray): String {
        val path = "$jobId/${System.currentTimeMillis()}.jpg"
        market.storage.from("proofs").upload(path, jpeg)
        return path
    }

    /** Proof photos live in the marketplace; report photos in the reporter's own project. */
    suspend fun signedUrl(bucket: String, path: String): String {
        val c = if (bucket == "proofs") market else account
        return c.storage.from(bucket).createSignedUrl(path, 1.hours)
    }

    // ---------- chat (market) ----------

    suspend fun messages(jobId: String): List<ChatMessage> =
        market.from("messages").select {
            filter { eq("job_id", jobId) }
            order("id", Order.ASCENDING)
        }.decodeList()

    suspend fun sendMessage(jobId: String, body: String) {
        val me = uid() ?: return
        market.from("messages").insert(buildJsonObject {
            put("job_id", jobId)
            put("sender_id", me)
            put("body", body.trim())
        })
    }

    // ---------- reviews & favourites (market) ----------

    suspend fun review(jobId: String): Review? =
        market.from("reviews").select { filter { eq("job_id", jobId) } }.decodeSingleOrNull()

    suspend fun submitReview(jobId: String, rating: Int, endorsements: List<String>, comment: String, favourite: Boolean) {
        marketCall("submit_review", buildJsonObject {
            put("p_job", jobId)
            put("p_rating", rating)
            putJsonArray("p_endorsements") { endorsements.forEach { add(JsonPrimitive(it)) } }
            put("p_comment", comment)
            put("p_favourite", favourite)
        })
    }

    suspend fun setFavourite(workerId: String, on: Boolean) {
        marketCall("set_favourite", buildJsonObject { put("p_worker", workerId); put("p_on", on) })
    }

    suspend fun myFavourites(): List<Favourite> = marketCall("my_favourites").decodeList()

    suspend fun whoFavouritedMe(): List<FavouritedBy> = marketCall("who_favourited_me").decodeList()

    // ---------- wallet (worker project) ----------

    suspend fun walletSummary(): WalletSummary =
        accountCall("wallet_summary").decodeList<WalletSummary>().firstOrNull() ?: WalletSummary()

    suspend fun walletEntries(): List<WalletEntry> {
        val me = uid() ?: return emptyList()
        return account.from("wallet_entries").select {
            filter { eq("worker_id", me) }
            order("id", Order.DESCENDING)
            limit(100)
        }.decodeList()
    }

    // ---------- reports (account project: customer reports / worker reports) ----------

    suspend fun uploadReportPhoto(jpeg: ByteArray): String {
        val me = uid() ?: error("Please sign in")
        val path = "$me/${UUID.randomUUID()}.jpg"
        account.storage.from("reports").upload(path, jpeg)
        return path
    }

    suspend fun createReport(jobId: String?, category: String, description: String, photos: List<String>): String =
        accountCall("create_report", buildJsonObject {
            put("p_job", jobId)
            put("p_category", category)
            put("p_description", description)
            putJsonArray("p_photo_paths") { photos.forEach { add(JsonPrimitive(it)) } }
        }).decodeAs()

    suspend fun myReports(): List<Report> {
        val me = uid() ?: return emptyList()
        return account.from("reports").select {
            filter { eq("reporter_id", me) }
            order("created_at", Order.DESCENDING)
        }.decodeList()
    }

    suspend fun report(id: String): Report? =
        account.from("reports").select { filter { eq("id", id) } }.decodeSingleOrNull()

    suspend fun reportMessages(reportId: String): List<ReportMessage> =
        account.from("report_messages").select {
            filter { eq("report_id", reportId) }
            order("id", Order.ASCENDING)
        }.decodeList()

    suspend fun sendReportMessage(reportId: String, body: String) {
        val me = uid() ?: return
        account.from("report_messages").insert(buildJsonObject {
            put("report_id", reportId)
            put("sender_id", me)
            put("body", body.trim())
        })
    }

    // ---------- notifications (account project) ----------

    suspend fun latestNotificationId(): Long {
        val me = uid() ?: return 0
        return account.from("notifications").select {
            filter { eq("user_id", me) }
            order("id", Order.DESCENDING)
            limit(1)
        }.decodeList<AppNotification>().firstOrNull()?.id ?: 0
    }

    suspend fun notificationsAfter(id: Long): List<AppNotification> {
        val me = uid() ?: return emptyList()
        return account.from("notifications").select {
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
