package my.tukanggo.core.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Profile(
    val id: String,
    val role: String,
    @SerialName("full_name") val fullName: String = "",
    val phone: String? = null,
    @SerialName("phone_verified") val phoneVerified: Boolean = false,
    val suspended: Boolean = false,
)

@Serializable
data class Category(
    val id: String,
    val name: String,
    val icon: String,
    val sort: Int = 0,
)

@Serializable
data class JobType(
    val id: Int,
    @SerialName("category_id") val categoryId: String,
    val name: String,
    @SerialName("min_price") val minPrice: Double,
    @SerialName("max_price") val maxPrice: Double,
    @SerialName("requires_licence") val requiresLicence: String? = null,
)

/** Row of `worker_stats` in the marketplace (customer project). */
@Serializable
data class WorkerStats(
    @SerialName("worker_id") val workerId: String,
    val rating: Double = 0.0,
    @SerialName("rating_count") val ratingCount: Int = 0,
    @SerialName("jobs_done") val jobsDone: Int = 0,
)

/** Row of `workers` in the worker project (the signed-in worker's own skills). */
@Serializable
data class WorkerRow(
    val id: String,
    val categories: List<String> = emptyList(),
    val licences: List<String> = emptyList(),
    val online: Boolean = false,
)

/** What the apps show about a worker: skills (own only) + marketplace reputation. */
@Serializable
data class WorkerInfo(
    val id: String,
    val categories: List<String> = emptyList(),
    val licences: List<String> = emptyList(),
    val online: Boolean = false,
    val rating: Double = 0.0,
    @SerialName("rating_count") val ratingCount: Int = 0,
    @SerialName("jobs_done") val jobsDone: Int = 0,
)

@Serializable
data class Job(
    val id: String,
    @SerialName("customer_id") val customerId: String,
    // Copied onto the job so each side can see the other without reading the other project:
    @SerialName("customer_name") val customerName: String = "",
    @SerialName("customer_phone") val customerPhone: String? = null,
    @SerialName("worker_id") val workerId: String? = null,
    @SerialName("worker_name") val workerName: String? = null,   // set when a worker accepts
    @SerialName("worker_phone") val workerPhone: String? = null,
    @SerialName("job_type_id") val jobTypeId: Int,
    @SerialName("job_name") val jobName: String,
    @SerialName("category_id") val categoryId: String,
    @SerialName("min_price") val minPrice: Double,
    @SerialName("max_price") val maxPrice: Double,
    @SerialName("offer_price") val offerPrice: Double,
    val note: String? = null,
    @SerialName("address_full") val addressFull: String,
    @SerialName("area_label") val areaLabel: String,
    val lat: Double,
    val lng: Double,
    @SerialName("preferred_worker_id") val preferredWorkerId: String? = null,
    val status: String,
    @SerialName("proof_path") val proofPath: String? = null,
    @SerialName("payout_held") val payoutHeld: Boolean = false,
    @SerialName("created_at") val createdAt: String,
    @SerialName("accepted_at") val acceptedAt: String? = null,
    @SerialName("en_route_at") val enRouteAt: String? = null,
    @SerialName("arrived_at") val arrivedAt: String? = null,
    @SerialName("started_at") val startedAt: String? = null,
    @SerialName("completed_at") val completedAt: String? = null,
    @SerialName("cancelled_at") val cancelledAt: String? = null,
) {
    val isActive: Boolean get() = status in JobStatus.ACTIVE
}

/** What a worker sees before accepting: area only, never the exact address. */
@Serializable
data class Offer(
    @SerialName("offer_id") val offerId: Long,
    @SerialName("job_id") val jobId: String,
    val priority: Boolean = false,
    @SerialName("returning_customer") val returningCustomer: Boolean = false,
    @SerialName("job_name") val jobName: String,
    @SerialName("category_id") val categoryId: String,
    @SerialName("area_label") val areaLabel: String,
    @SerialName("approx_lat") val approxLat: Double,
    @SerialName("approx_lng") val approxLng: Double,
    @SerialName("distance_km") val distanceKm: Double,
    @SerialName("offer_price") val offerPrice: Double,
    @SerialName("min_price") val minPrice: Double,
    @SerialName("max_price") val maxPrice: Double,
    val note: String? = null,
    /** Seconds left to accept (10 s; cut to at most 5 s once 2+ workers have opened the job). */
    @SerialName("seconds_left") val secondsLeft: Int = 0,
    /** How many workers have opened this job's offer. */
    val viewers: Int = 0,
    /** Whether I have opened (tapped into) this offer. */
    val opened: Boolean = false,
)

@Serializable
data class Tracking(
    @SerialName("job_id") val jobId: String,
    @SerialName("worker_lat") val workerLat: Double? = null,
    @SerialName("worker_lng") val workerLng: Double? = null,
    @SerialName("worker_at") val workerAt: String? = null,
    @SerialName("customer_lat") val customerLat: Double? = null,
    @SerialName("customer_lng") val customerLng: Double? = null,
    @SerialName("customer_at") val customerAt: String? = null,
)

@Serializable
data class ChatMessage(
    val id: Long,
    @SerialName("job_id") val jobId: String,
    @SerialName("sender_id") val senderId: String,
    val body: String,
    @SerialName("created_at") val createdAt: String,
)

@Serializable
data class Review(
    @SerialName("job_id") val jobId: String,
    val rating: Int,
    val endorsements: List<String> = emptyList(),
    val comment: String? = null,
)

@Serializable
data class AppNotification(
    val id: Long,
    @SerialName("user_id") val userId: String,
    val kind: String,
    val title: String,
    val body: String = "",
    @SerialName("job_id") val jobId: String? = null,
    val read: Boolean = false,
    @SerialName("created_at") val createdAt: String,
)

@Serializable
data class WalletEntry(
    val id: Long,
    @SerialName("job_id") val jobId: String? = null,
    val kind: String,
    val amount: Double,
    val status: String,
    @SerialName("available_at") val availableAt: String,
    val note: String? = null,
    @SerialName("created_at") val createdAt: String,
)

@Serializable
data class WalletSummary(
    val pending: Double = 0.0,
    val available: Double = 0.0,
    val held: Double = 0.0,
    val paid: Double = 0.0,
)

@Serializable
data class Favourite(
    @SerialName("worker_id") val workerId: String,
    @SerialName("full_name") val fullName: String,
    val rating: Double = 0.0,
    @SerialName("rating_count") val ratingCount: Int = 0,
    @SerialName("jobs_done") val jobsDone: Int = 0,
    val categories: List<String> = emptyList(),
    val online: Boolean = false,
    val since: String,
)

@Serializable
data class FavouritedBy(
    @SerialName("customer_name") val customerName: String,
    val since: String,
)

@Serializable
data class Report(
    val id: String,
    @SerialName("reporter_id") val reporterId: String,
    @SerialName("reporter_role") val reporterRole: String,
    @SerialName("job_id") val jobId: String? = null,
    val category: String,
    val description: String,
    @SerialName("photo_paths") val photoPaths: List<String> = emptyList(),
    val status: String,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
)

@Serializable
data class ReportMessage(
    val id: Long,
    @SerialName("report_id") val reportId: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("from_admin") val fromAdmin: Boolean = false,
    val body: String,
    @SerialName("created_at") val createdAt: String,
)

object JobStatus {
    const val SEARCHING = "searching"
    const val NO_MATCH = "no_match"
    const val ACCEPTED = "accepted"
    const val EN_ROUTE = "en_route"
    const val ARRIVED = "arrived"
    const val WORKING = "working"
    const val COMPLETED = "completed"
    const val CANCELLED = "cancelled"

    val ACTIVE = setOf(ACCEPTED, EN_ROUTE, ARRIVED, WORKING)
    val TIMELINE = listOf(ACCEPTED, EN_ROUTE, ARRIVED, WORKING, COMPLETED)

    fun label(status: String): String = when (status) {
        SEARCHING -> "Finding a worker"
        NO_MATCH -> "No worker yet"
        ACCEPTED -> "Worker assigned"
        EN_ROUTE -> "On the way"
        ARRIVED -> "Arrived"
        WORKING -> "Working"
        COMPLETED -> "Completed"
        CANCELLED -> "Cancelled"
        else -> status
    }
}

val ENDORSEMENTS = listOf("On time", "Tidy work", "Friendly", "Fair price", "Expert", "Would book again")

val CUSTOMER_REPORT_CATEGORIES = listOf(
    "Worker didn't show up", "Poor workmanship", "Asked for more money", "Rude or unsafe behaviour",
    "Damage to property", "Payment issue", "App problem", "Other",
)

val WORKER_REPORT_CATEGORIES = listOf(
    "Customer didn't show up", "Wrong address or job details", "Unsafe location", "Abusive customer",
    "Payment issue", "App problem", "Other",
)
