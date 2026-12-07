package app.aibrowser.model

import android.os.Parcel
import android.os.Parcelable

enum class RouteMode { FULL, RULES }

enum class ProfileState { ACTIVE, DELETING }

data class AccountProfile(
    val id: String,
    val name: String,
    val storageKey: String,
    val state: ProfileState = ProfileState.ACTIVE,
    val pinnedNodeId: String? = null,
)

data class AppEntry(
    val id: String,
    val title: String,
    val url: String,
    val profileId: String,
    val mode: RouteMode = RouteMode.FULL,
    val sortOrder: Long,
) {
    override fun toString() = "AppEntry(id=$id, profileId=$profileId, mode=$mode, sortOrder=$sortOrder)"
}

data class EntryWithProfile(val entry: AppEntry, val profile: AccountProfile)

data class Settings(val selectedNodeId: String? = null, val seedVersion: Int = 0)

data class NodeSummary(
    val id: String,
    val sourceId: String?,
    val label: String,
    val upstreamType: Int,
    val fullOutboundTag: String?,
    val contentVersion: String = "",
)

data class ProxyNode(
    val id: String,
    val sourceId: String?,
    val label: String,
    val upstreamType: Int,
    val payload: ByteArray,
    val fullOutboundTag: String?,
    val fingerprint: ByteArray,
) {
    override fun toString() = "ProxyNode(id=$id, sourceId=$sourceId, upstreamType=$upstreamType)"
}

data class NodeDraft(
    val label: String,
    val upstreamType: Int,
    val payload: ByteArray,
    val fingerprintInput: ByteArray = payload,
    val fullOutboundTag: String? = null,
) {
    override fun toString() = "NodeDraft(upstreamType=$upstreamType)"
}

data class NodeMaterial(
    val id: String,
    val sourceId: String?,
    val label: String,
    val upstreamType: Int,
    val payload: ByteArray,
    val fullOutboundTag: String?,
) {
    override fun toString() = "NodeMaterial(id=$id, sourceId=$sourceId, upstreamType=$upstreamType)"
}

data class Subscription(
    val id: String,
    val label: String,
    val source: ByteArray,
    val lastSuccessMs: Long?,
    val rev: Long,
) {
    override fun toString() = "Subscription(id=$id, lastSuccessMs=$lastSuccessMs, rev=$rev)"
}

data class SubscriptionSummary(
    val id: String,
    val label: String,
    val lastSuccessMs: Long?,
    val rev: Long,
)

data class SubscriptionMaterial(
    val id: String,
    val label: String,
    val url: String,
    val lastSuccessMs: Long?,
    val rev: Long,
) {
    override fun toString() = "SubscriptionMaterial(id=$id, lastSuccessMs=$lastSuccessMs, rev=$rev)"
}

data class ImportReport(
    val inserted: Int,
    val unchanged: Int,
    val issues: List<ImportIssue> = emptyList(),
)

data class ImportIssue(val row: Int?, val code: String)

data class SubscriptionRefreshResult(
    val report: ImportReport,
    val keptSelectedSnapshot: Boolean,
    val changedNodeId: String? = null,
)

data class SubscriptionDeleteResult(val deleted: Boolean, val keptSelectedSnapshot: Boolean)

sealed interface ModeState {
    data object Idle : ModeState
    data object Starting : ModeState
    data object Paused : ModeState
    data class Ready(val epoch: String, val port: Int) : ModeState
    data class Blocked(val code: String) : ModeState
}

data class ProxyState(
    val targetNodeId: String?,
    val selectionId: String,
    val full: ModeState,
    val rules: ModeState,
)

data class BrowserLease(
    val nonce: String,
    val entryId: String,
    val profileId: String,
    val mode: RouteMode,
) : Parcelable {
    override fun describeContents() = 0

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeString(nonce)
        parcel.writeString(entryId)
        parcel.writeString(profileId)
        parcel.writeString(mode.name)
    }

    companion object CREATOR : Parcelable.Creator<BrowserLease> {
        override fun createFromParcel(parcel: Parcel) = BrowserLease(
            requireNotNull(parcel.readString()),
            requireNotNull(parcel.readString()),
            requireNotNull(parcel.readString()),
            RouteMode.valueOf(requireNotNull(parcel.readString())),
        )

        override fun newArray(size: Int): Array<BrowserLease?> = arrayOfNulls(size)
    }
}

data class BrowserLaunch(
    val lease: BrowserLease,
    val socketPath: String,
    val storageKey: String,
    val startUrl: String,
    val nodeLabel: String = "",
) : Parcelable {
    override fun toString() = "BrowserLaunch(lease=$lease)"

    override fun describeContents() = 0

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        lease.writeToParcel(parcel, flags)
        parcel.writeString(socketPath)
        parcel.writeString(storageKey)
        parcel.writeString(startUrl)
        parcel.writeString(nodeLabel)
    }

    companion object CREATOR : Parcelable.Creator<BrowserLaunch> {
        override fun createFromParcel(parcel: Parcel) = BrowserLaunch(
            BrowserLease.createFromParcel(parcel),
            requireNotNull(parcel.readString()),
            requireNotNull(parcel.readString()),
            requireNotNull(parcel.readString()),
            parcel.readString().orEmpty(),
        )

        override fun newArray(size: Int): Array<BrowserLaunch?> = arrayOfNulls(size)
    }
}
