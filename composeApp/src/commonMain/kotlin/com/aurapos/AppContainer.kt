package com.aurapos

import androidx.compose.runtime.staticCompositionLocalOf
import com.aurapos.data.*
import com.aurapos.export.XLSX_MIME
import com.aurapos.model.MediaFile
import com.aurapos.model.Role
import com.aurapos.model.StaffMember
import com.aurapos.platform.FileSaver
import com.aurapos.platform.ReceiptPrinter
import com.aurapos.util.formatDate
import com.aurapos.util.nowMillis
import dev.gitlive.firebase.Firebase
import dev.gitlive.firebase.auth.auth
import dev.gitlive.firebase.firestore.FirebaseFirestore
import dev.gitlive.firebase.firestore.firestore
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow

/** Manual dependency container. Each platform entry point creates one with its own FileSaver/ReceiptPrinter. */
class AppContainer(
    val fileSaver: FileSaver,
    val printer: ReceiptPrinter,
    /** The web app passes its configured instance; settings and the emulator apply per instance. */
    firestore: FirebaseFirestore? = null,
) {
    private val _syncErrors = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val syncErrors: SharedFlow<String> = _syncErrors

    private val writes = Writes { e -> _syncErrors.tryEmit("Couldn't save to the cloud: ${e.message ?: "unknown error"}") }
    private val db by lazy { firestore ?: Firebase.firestore }

    val auth by lazy { AuthRepository(Firebase.auth) }
    val catalog by lazy { CatalogRepository(db, writes) }
    val sales by lazy { SalesRepository(db, writes) }
    val returns by lazy { ReturnRepository(db, writes) }
    val customers by lazy { CustomerRepository(db, writes) }
    val purchases by lazy { PurchaseRepository(db, writes) }
    val money by lazy { MoneyRepository(db, writes) }
    val alterations by lazy { AlterationRepository(db, writes) }
    val settings by lazy { SettingsRepository(db, writes) }
    val staff by lazy { StaffRepository(db, writes, StaffAccounts()) }
    val cloud by lazy { CloudStorage(Firebase.auth) }
    val media by lazy { MediaRepository(db, writes) }

    /** The signed-in staff member; their email is stamped on every record they create. */
    var me = StaffMember()
    val userEmail: String get() = me.email
    val role: Role get() = me.role
    /** Name typed on the sign-up form, used when the staff profile is created. */
    var pendingName: String = ""

    /** Invoice to open on the Returns screen. */
    val returnRequest = MutableStateFlow("")
    /** Credit note to apply on the next sale (exchange). */
    val creditRequest = MutableStateFlow("")

    /** Saves an Excel file on this device and keeps a copy in Firebase Storage. */
    suspend fun export(fileName: String, bytes: ByteArray): String {
        fileSaver.save(fileName, bytes, XLSX_MIME)
        if (!role.canTakePayment) return "Exported $fileName"
        return try {
            val path = "exports/${nowMillis().formatDate()}/$fileName"
            val url = cloud.upload(path, bytes, XLSX_MIME)
            media.record(MediaFile(path = path, url = url, contentType = XLSX_MIME, sizeBytes = bytes.size.toLong(), kind = "export", uploadedAt = nowMillis(), uploadedBy = userEmail))
            "Exported $fileName and backed it up to the cloud"
        } catch (e: Throwable) {
            "Exported $fileName (cloud backup failed: ${e.message})"
        }
    }
}

val LocalAppContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer not provided") }
