@file:OptIn(ExperimentalCoroutinesApi::class)

package dev.pcoffline.meadow.ui.requests

import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.data.LimitRequest
import dev.pcoffline.meadow.data.ProfileState
import dev.pcoffline.meadow.data.RequestStatus
import dev.pcoffline.meadow.data.RequestType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * My unanswered question about [packageName], of any kind, or null. The backend takes one per
 * app at a time, so screens that ask say so up front instead of failing after sending. One for a
 * time to come counts on its own: [later] asks for that one.
 */
fun pendingRequestFor(packageName: String, later: Boolean = false): Flow<LimitRequest?> =
    // Listened to again only when the account changes, not on every change to the profile.
    AppGraph.sync.profile.map { (it as? ProfileState.Ready)?.profile?.uid }.distinctUntilChanged().flatMapLatest { uid ->
        if (uid == null) return@flatMapLatest flowOf(null)
        AppGraph.requests.outgoing(uid, fresh = true).map { requests -> requests.firstOrNull { it.waitsAbout(packageName, later = later) } }
    }

/** Still waiting for an answer about [packageName]; past its time it has expired, settled or not. */
internal fun LimitRequest.waitsAbout(packageName: String, now: Long = System.currentTimeMillis(), later: Boolean = false): Boolean =
    this.packageName == packageName && (type == RequestType.OPEN_LATER) == later &&
        RequestStatus.effective(status, createdAtMillis, now, startsAtMillis) == RequestStatus.PENDING
