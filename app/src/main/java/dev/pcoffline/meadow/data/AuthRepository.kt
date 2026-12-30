package dev.pcoffline.meadow.data

import dev.pcoffline.meadow.AppGraph
import com.google.firebase.auth.ActionCodeSettings
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.EmailAuthProvider
import dev.pcoffline.meadow.BuildConfig
import dev.pcoffline.meadow.R
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.installations.FirebaseInstallations
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

class AuthRepository(private val backend: Backend, private val store: LocalStore) {

    private val _anonymous = MutableStateFlow(false)

    /** True while the account has no email attached (started with "no registration"). */
    val anonymous: StateFlow<Boolean> = _anonymous.asStateFlow()

    private val _creatingProfile = MutableStateFlow(false)

    /**
     * True from planting a new garden until its profile has loaded (or after a failed try), so
     * onboarding stays on screen, with any error, instead of flashing other screens.
     */
    val creatingProfile: StateFlow<Boolean> = _creatingProfile.asStateFlow()

    /** Called once the new profile has loaded, or on signing out. */
    fun finishCreatingProfile() {
        _creatingProfile.value = false
    }

    val uid: Flow<String?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener {
            _anonymous.value = it.currentUser?.isAnonymous == true
            trySend(it.currentUser?.uid)
        }
        backend.auth.addAuthStateListener(listener)
        awaitClose { backend.auth.removeAuthStateListener(listener) }
    }.distinctUntilChanged()

    suspend fun signIn(email: String, password: String) {
        withFreshConnection { backend.auth.signInWithEmailAndPassword(email.trim(), password) }
    }

    /** Starts without an email: an anonymous account plus a profile. */
    suspend fun startWithoutEmail(displayName: String, flower: String, termsVersion: Int) {
        if (displayName.isBlank()) throw FriendlyException(R.string.error_name_required)
        _creatingProfile.value = true
        if (backend.auth.currentUser == null) withFreshConnection { backend.auth.signInAnonymously() }
        createProfile(displayName, flower, termsVersion)
    }

    /**
     * Attaches an email and password to an account started without one, keeping all its data.
     * Needed before inviting approvers, so a reinstall can't wipe your commitments.
     */
    suspend fun addEmail(email: String, password: String) {
        val user = backend.auth.currentUser ?: throw FriendlyException(R.string.error_sign_in_first)
        if (password.length < 6) throw FriendlyException(R.string.error_auth_weak_password)
        withFreshConnection { user.linkWithCredential(EmailAuthProvider.getCredential(email.trim(), password)) }
        withFreshConnection { user.reload() }
        _anonymous.value = false
    }

    /**
     * Emails a one-time sign-in link: no password needed. The link goes through the project's
     * firebaseapp.com domain, which opens the app ([BuildConfig.AUTH_LINK_HOST]). Firebase refuses
     * a default Hosting domain as a custom link domain, so none is set.
     */
    suspend fun sendSignInLink(email: String) {
        val address = email.trim()
        if (address.isBlank()) throw FriendlyException(R.string.error_email_required)
        val settings = ActionCodeSettings.newBuilder()
            .setUrl("https://${BuildConfig.LINK_HOST}/signed-in")
            .setHandleCodeInApp(true)
            .setAndroidPackageName(BuildConfig.APPLICATION_ID, false, null)
            .build()
        withFreshConnection { backend.auth.sendSignInLinkToEmail(address, settings) }
        store.pendingLinkEmail = address
    }

    private val _incomingLink = MutableStateFlow<String?>(null)

    /** A sign-in link that opened the app, waiting to be used. */
    val incomingLink: StateFlow<String?> = _incomingLink.asStateFlow()

    /** Returns true if [link] is a sign-in link, which is then kept until it's used or dismissed. */
    fun receiveLink(link: String): Boolean {
        if (!backend.auth.isSignInWithEmailLink(link)) return false
        _incomingLink.value = link
        return true
    }

    fun dismissLink() {
        _incomingLink.value = null
    }

    /** The email a link was sent to from this phone, if any. */
    val linkEmail: String? get() = store.pendingLinkEmail

    private val linking = Mutex()
    private var usedLink: String? = null

    /**
     * Uses a sign-in link. [email] must be the address it was sent to. A garden started without
     * an email keeps everything: the address is attached to it instead of starting a new one.
     * A link works once, so a second try at the same one (after a rotation, say) is ignored.
     */
    suspend fun finishSignInLink(link: String, email: String) = linking.withLock {
        if (link != usedLink) {
            signInOrAttach(email.trim(), EmailAuthProvider.getCredentialWithLink(email.trim(), link))
            usedLink = link
        }
        store.pendingLinkEmail = null
        _incomingLink.value = null
    }

    private suspend fun signInOrAttach(email: String, credential: AuthCredential) {
        val user = backend.auth.currentUser
        if (user == null) {
            withFreshConnection { backend.auth.signInWithCredential(credential) }
            return
        }
        when {
            // An anonymous start without a garden yet has nothing to keep, so the link signs in.
            // Attaching the address first would use up the link's one-time code when the address
            // already has a garden, and the sign-in after it would then fail.
            user.isAnonymous && !hasProfile(user.uid) -> withFreshConnection { backend.auth.signInWithCredential(credential) }
            // A garden started without an email keeps everything: the address is attached to it.
            // If the address already has a garden of its own, this fails rather than lose either.
            user.isAnonymous -> {
                withFreshConnection { user.linkWithCredential(credential) }
                withFreshConnection { user.reload() }
                _anonymous.value = false
            }
            // Already signed in with this address: nothing to do.
            user.email.equals(email, ignoreCase = true) -> Unit
            // Signed in as someone else: sign them out properly (push token included) first.
            else -> {
                signOut()
                withFreshConnection { backend.auth.signInWithCredential(credential) }
            }
        }
    }

    private suspend fun hasProfile(uid: String): Boolean =
        runCatchingCancellable { backend.user(uid).get().await().exists() }.getOrDefault(true)

    suspend fun sendPasswordReset(email: String) {
        if (email.isBlank()) throw FriendlyException(R.string.error_email_required)
        withFreshConnection { backend.auth.sendPasswordResetEmail(email.trim()) }
    }

    /** Creates the Firestore profile and claims a unique friend code. */
    suspend fun createProfile(displayName: String, flower: String, termsVersion: Int) {
        if (displayName.isBlank()) throw FriendlyException(R.string.error_name_required)
        backend.call(
            "createProfile",
            mapOf("displayName" to displayName.trim(), "flower" to flower, "termsVersion" to termsVersion),
        )
    }

    /**
     * Stops this phone getting the account's pushes, then signs out. Each step has its own time
     * limit, so offline the server write can't stop the steps on the phone. The two that wait for
     * a server go together, so offline they take one limit, not two.
     */
    suspend fun signOut() {
        val uid = backend.uid
        if (uid != null) {
            val installations = FirebaseInstallations.getInstance()
            var installationId: String? = null
            runEachBriefly(
                SIGN_OUT_STEP_TIMEOUT_MS,
                { installationId = installations.id.await() },
                {
                    together(
                        // Best effort: offline it may not reach the server. Pushes still sent to this ID
                        // name this account as their recipient, so the app drops them for anyone else.
                        { installationId?.let { backend.account(uid).update("pushIds", FieldValue.arrayRemove(it)).await() } },
                        { FirebaseMessaging.getInstance().unregister().await() },
                    )
                },
                // A fresh ID for whoever signs in next, so pushes still addressed to this one
                // (if removing it above didn't reach the server) can't reach them.
                { installations.delete().await() },
            )
        }
        backend.auth.signOut()
        // Chat pictures are only for whoever was signed in.
        runCatching { ChatMedia.clearCache(AppGraph.app) }
    }

    private companion object {
        const val SIGN_OUT_STEP_TIMEOUT_MS = 4_000L
    }
}

/**
 * Runs [steps] in turn, giving each at most [timeoutMs] and carrying on past one that fails or
 * runs out of time, so a step that can't finish (a server write while offline) never stops the
 * ones after it.
 */
internal suspend fun runEachBriefly(timeoutMs: Long, vararg steps: suspend () -> Unit) {
    for (step in steps) {
        runCatchingCancellable { withTimeoutOrNull(timeoutMs) { step() } }
    }
}

/** Runs [steps] at the same time. One that fails doesn't stop the others. */
internal suspend fun together(vararg steps: suspend () -> Unit) = coroutineScope {
    for (step in steps) launch { runCatchingCancellable { step() } }
}
