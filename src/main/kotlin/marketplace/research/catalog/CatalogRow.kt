package marketplace.research.catalog

import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** One row of the catalog CSV: a single app version, with its app's details repeated. */
data class CatalogRow(
    val productId: UUID,
    val appKey: String,
    val name: String,
    val vendorName: String,
    val summary: String?,
    val tagLine: String?,
    val categories: List<String>,
    val publiclyVisible: Boolean,
    val installCount: Long,
    val downloadCount: Long,
    val reviewCount: Int,
    val averageStars: BigDecimal,
    val reviewScore: BigDecimal,
    val versionNumber: String,
    val hosting: String,
    val parentSoftware: List<String>,
    val paymentModel: String,
    val versionStatus: String,
    val releasedAt: LocalDate?,
    val isBeta: Boolean,
    val isSupported: Boolean,
    val isConnect: Boolean,
    val isAutoUpdate: Boolean,
)
