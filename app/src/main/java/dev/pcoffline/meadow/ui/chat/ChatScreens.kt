package dev.pcoffline.meadow.ui.chat

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LocalFlorist
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButton
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.decode.BitmapFactoryDecoder
import coil3.request.ImageRequest
import dev.pcoffline.meadow.data.ChatPicture
import dev.pcoffline.meadow.data.ChatRepository
import dev.pcoffline.meadow.data.ChatSeal
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.pcoffline.meadow.notifications.Notifier
import dev.pcoffline.meadow.data.runCatchingCancellable
import dev.pcoffline.meadow.ui.components.rememberReducedMotion
import java.io.File
import androidx.compose.material3.AssistChip
import androidx.compose.foundation.horizontalScroll
import android.content.ClipData
import android.os.Build
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.onLongClick
import dev.pcoffline.meadow.ui.LocalSnackbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.maxTextLength
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pcoffline.meadow.AppGraph
import dev.pcoffline.meadow.R
import dev.pcoffline.meadow.data.Chat
import dev.pcoffline.meadow.data.ChatMessage
import dev.pcoffline.meadow.ui.limits.LimitCardMessage
import dev.pcoffline.meadow.data.AppLimit
import dev.pcoffline.meadow.data.LimitRequest
import dev.pcoffline.meadow.data.MessageKind
import dev.pcoffline.meadow.data.UserProfile
import dev.pcoffline.meadow.ui.components.EmptyState
import dev.pcoffline.meadow.ui.components.ErrorNote
import dev.pcoffline.meadow.ui.limits.BackTopBar
import dev.pcoffline.meadow.ui.friendlyMessage
import dev.pcoffline.meadow.ui.relativeTime
import dev.pcoffline.meadow.ui.rememberAction
import dev.pcoffline.meadow.ui.requests.RequestCard
import dev.pcoffline.meadow.ui.stateWhileVisible
import dev.pcoffline.meadow.ui.theme.Garden
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** A chat once loaded; [chat] is null when it's closed (the friendship ended). */
data class LoadedChat(val chat: Chat?)

class ChatViewModel(
    private val chatId: String,
    private val myUid: String,
    private val chats: ChatRepository = AppGraph.chats,
) : ViewModel() {
    /** Null until the chat has loaded, so loading isn't mistaken for a closed chat. */
    val chat: StateFlow<LoadedChat?> = chats.chat(chatId).map { LoadedChat(it) }.stateWhileVisible(this, null)
    val messages: StateFlow<List<ChatMessage>> = chats.messages(chatId).stateWhileVisible(this, emptyList())

    /** Whom I've invited, or offered to look after, and not heard back from yet. */
    val invited: StateFlow<Set<String>> = AppGraph.social.outgoingInvites(myUid).map { list -> list.map { it.toUid }.toSet() }
        .stateWhileVisible(this, emptySet())

    suspend fun askBee(uid: String, offer: Boolean) = AppGraph.social.inviteFromChat(uid, offer)

    suspend fun send(text: String) = chats.send(chatId, text, chat.value?.chat)

    /** Words that failed to send after I left the chat. */
    val unsent = chats.unsent(myUid, chatId)

    fun keepUnsent(text: String) = chats.keepUnsent(myUid, chatId, text)

    fun takeUnsent() = chats.takeUnsent(myUid, chatId)

    init {
        // Puts my chat key on the chat if it has none of mine yet (#256).
        viewModelScope.launch {
            val chat = combine(chats.chat(chatId), AppGraph.chatKeys.identity) { chat, mine -> chat.takeIf { mine != null } }
                .filterNotNull().first()
            chats.publishKey(chat)
        }
    }

    private val _uploading = MutableStateFlow(0)

    /** How many pictures are still on their way, so the chat can say so. */
    val uploading: StateFlow<Int> = _uploading.asStateFlow()

    /** Sends [uris] one after another, in the order they came. */
    suspend fun sendPictures(uris: List<Uri>) {
        _uploading.value = uris.size
        try {
            for (uri in uris) {
                sendPicture(uri)
                _uploading.update { it - 1 }
            }
        } finally {
            _uploading.value = 0
        }
    }

    /** Shrinks [uri] (a GIF goes as it is), uploads it to this chat's folder, then sends it. */
    private suspend fun sendPicture(uri: Uri) {
        val media = AppGraph.chatMedia
        val picture = media.prepare(uri)
        val chat = chat.value?.chat
        // In a chat that encrypts, each picture gets its own key (#256).
        val key = if (chats.encrypts(chat)) ChatSeal.newPictureKey() else null
        val path = media.upload(myUid, chatId, picture, key)
        chats.sendPicture(chatId, ChatPicture(path, picture.width, picture.height, picture.gif, key?.let(ChatSeal::encode)), chat)
    }

    fun markRead() {
        viewModelScope.launch { chats.markRead(chatId) }
    }
}

@Composable
fun ChatScreen(
    profile: UserProfile,
    chatId: String,
    onBack: () -> Unit,
    onOpenGarden: (uid: String) -> Unit = {},
    onCopyLimit: (AppLimit) -> Unit = {},
    viewModel: ChatViewModel = viewModel(key = "chat-$chatId") { ChatViewModel(chatId, profile.uid) },
) {
    val loaded by viewModel.chat.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val invited by viewModel.invited.collectAsStateWithLifecycle()
    val uploading by viewModel.uploading.collectAsStateWithLifecycle()
    val sending = rememberAction()
    val context = LocalContext.current
    var textError by remember { mutableStateOf<String?>(null) }
    val unsent by viewModel.unsent.collectAsStateWithLifecycle(null)
    val notSent = stringResource(R.string.chat_not_sent, loaded?.chat?.otherName(profile.uid).orEmpty())
    ChatOnScreen(chatId)
    ChatContent(
        profile, loaded?.chat, messages, loading = loaded == null,
        sending = sending.busy,
        error = sending.error ?: textError,
        // Each text goes at once, in the order sent, even while another is on its way. It runs in
        // the app's scope, so leaving the chat doesn't cancel it.
        onSend = { text, failed ->
            textError = null
            AppGraph.scope.launch(Dispatchers.Main.immediate) {
                try {
                    viewModel.send(text)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("Meadow", "Message failed", e)
                    if (sending.attached) {
                        textError = e.friendlyMessage(context)
                        failed()
                    } else {
                        // They left the chat: the words wait for them there.
                        viewModel.keepUnsent(text)
                        sending.toast(notSent)
                    }
                }
            }
        },
        onSendPicture = { uris -> sending.run { viewModel.sendPictures(uris) } },
        uploading = uploading,
        unsent = unsent,
        onUnsentBack = viewModel::takeUnsent,
        onSeen = viewModel::markRead,
        onBack = onBack,
        invited = loaded?.chat?.otherId(profile.uid) in invited,
        onAskBee = { offer -> loaded?.chat?.let { viewModel.askBee(it.otherId(profile.uid), offer) } },
        onOpenGarden = onOpenGarden,
        onCopyLimit = onCopyLimit,
    )
}

/**
 * Tells [notifier] that [chatId] is on the screen while this screen is resumed, so that its
 * messages don't notify. Meadow in the background or the screen off pauses it.
 */
@Composable
internal fun ChatOnScreen(chatId: String, notifier: Notifier = AppGraph.notifier) {
    LifecycleResumeEffect(chatId, notifier) {
        notifier.chatShown(chatId)
        onPauseOrDispose { notifier.chatHidden(chatId) }
    }
}

/** The line above the first message that's new since I last read the chat. */
@Composable
private fun NewLine(modifier: Modifier) {
    val spoken = stringResource(R.string.chat_new_line_spoken)
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clearAndSetSemantics { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
        Text(
            stringResource(R.string.chat_new_line),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
    }
}

/** Where end-to-end encryption starts in a chat (#256). */
@Composable
private fun EncryptedLine(modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
        Text(
            stringResource(R.string.chat_encrypted_line),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}

/**
 * A conversation, drawn from plain state (also used for previews and screenshots).
 * [onSend] gets the draft, which clears at once, and a callback to run if it fails to send (shown
 * as [error]): that puts the text back. Pictures can't be sent while [sending].
 * [onSeen] runs when it opens and whenever a new message arrives. [requestCard] shows a request
 * message (with whether you asked it); by default it follows the live request. Whichever way
 * round the two aren't yet each other's Bumblebee, [onAskBee] asks (or offers, when true) unless
 * that's already [invited]. [onSendPicture] gets photos or GIFs, picked or from the keyboard, and
 * [uploading] says how many are still on their way;
 * [unsent] are words that failed to send after I left the chat: they go back to the box, and
 * [onUnsentBack] says so.
 * [pictureFile] fetches one to show (null once it's gone). Up top, [onOpenGarden] opens the garden
 * of someone I look after, and a Bumblebee of mine can be removed with [removeBee] (or kept with
 * [keepBee], while leaving).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatContent(
    profile: UserProfile,
    chat: Chat?,
    messages: List<ChatMessage>,
    loading: Boolean = false,
    sending: Boolean = false,
    error: String? = null,
    onSend: (text: String, failed: () -> Unit) -> Unit = { _, _ -> },
    onSeen: () -> Unit = {},
    onBack: () -> Unit = {},
    invited: Boolean = false,
    onAskBee: suspend (offer: Boolean) -> Unit = {},
    onSendPicture: (List<Uri>) -> Unit = {},
    uploading: Int = 0,
    unsent: String? = null,
    onUnsentBack: () -> Unit = {},
    onOpenGarden: (uid: String) -> Unit = {},
    // A limit card's Copy, or Change on a suggested one: opens my limit editor from it.
    onCopyLimit: (AppLimit) -> Unit = {},
    pictureFile: suspend (picture: ChatPicture) -> File? = { AppGraph.chatMedia.file(it.path, it.key) },
    removeBee: suspend (uid: String) -> Unit = { AppGraph.social.removeApprover(it) },
    keepBee: suspend (uid: String) -> Unit = { AppGraph.social.cancelRemoval(it) },
    requestCard: @Composable (requestId: String, mine: Boolean) -> Unit = { id, mine -> RequestMessage(id, profile.uid, mine) },
    // A preset card's Save this preset (#255).
    savePreset: suspend (name: String, limit: AppLimit) -> Unit = { n, l -> AppGraph.presets.saveCopy(n, l) },
) {
    val draft = rememberTextFieldState()
    // Words that failed come back, before anything typed since.
    fun putBack(text: String) {
        val typed = draft.text.toString()
        draft.setTextAndPlaceCursorAtEnd(if (typed.isBlank()) text else "$text\n$typed")
    }
    LaunchedEffect(unsent) {
        if (unsent == null) return@LaunchedEffect
        putBack(unsent)
        onUnsentBack()
    }
    val canSend = chat != null && !sending
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { onSendPicture(listOf(it)) } }
    var viewing by rememberSaveable(stateSaver = ViewedPicture.Saver) { mutableStateOf(null) }
    val listState = rememberLazyListState()

    // Keyed on the newest message, not the count: only the latest 300 are loaded, so once a
    // chat has that many a new message leaves the count as it was.
    val latestId = messages.lastOrNull()?.id
    // When I last read the chat, as it opened: taken before this visit marks it read. The messages
    // from the other person after it are new to me.
    val readAt = remember(chat != null) { chat?.lastReadMillis?.get(profile.uid) ?: chat?.let { 0L } }
    LaunchedEffect(latestId, readAt != null) { if (readAt != null) onSeen() }
    // The first of them, fixed once the messages load, so later messages don't move the line.
    val firstNewId = remember(readAt, messages.isNotEmpty()) {
        readAt?.let { read -> messages.firstOrNull { it.senderId != profile.uid && it.createdAtMillis > read }?.id }
    }
    val reversed = messages.asReversed()
    // The encryption line (#256) shows above the first encrypted words. With none yet in a chat
    // that encrypts, it shows below the last message, where the next words will go.
    val firstSealed = reversed.indexOfLast { it.sealed != null }.takeIf { it >= 0 }
    val lineAtEnd = firstSealed == null && chat?.encrypted == true
    // In the list, the "New" line comes right after its message, so it shows just above it.
    // The encryption line goes before it when it is lower down.
    val newLineIndex = firstNewId?.let { id -> reversed.indexOfFirst { it.id == id }.takeIf { it >= 0 } }?.let { at ->
        at + 1 + (if (lineAtEnd) 1 else 0) + (if (firstSealed != null && firstSealed < at) 1 else 0)
    }

    // The list is held at its bottom, the latest message (item 0). With new messages, it opens at
    // the "New" line, near the top, instead. Pictures and cards that grow as they load push older
    // messages up, not the ones in view away.
    var opened by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    LaunchedEffect(messages.isNotEmpty() && readAt != null) {
        if (opened || messages.isEmpty() || readAt == null) return@LaunchedEffect
        opened = true
        val line = newLineIndex ?: return@LaunchedEffect
        listState.scrollToItem(line)
        // The line now sits at the bottom, unless the chat's start stopped it higher: with few
        // older messages above it, it's already at the top. Moved by what's left, it ends 16dp
        // below the top, with the new messages under it, and no further.
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == line } ?: return@LaunchedEffect
        val top = info.viewportSize.height - item.size - with(density) { 16.dp.toPx() }
        val left = top - item.offset
        if (left > 0) listState.scrollBy(-left)
    }
    // A new message comes into view only if you're at the bottom already or sent it yourself, so
    // reading back isn't interrupted. Then a button offers the way down to it.
    var newBelow by remember { mutableStateOf(false) }
    val atBottom by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 } }
    LaunchedEffect(atBottom) { if (atBottom) newBelow = false }
    // The latest message seen before, to tell how many came after it. The list keeps that message
    // where it was, so with several at once (the saved ones, then the server's) it's further up.
    var shownLatestId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(latestId) {
        if (latestId == null) return@LaunchedEffect
        val before = shownLatestId
        shownLatestId = latestId
        if (before == null) return@LaunchedEffect
        val newer = reversed.indexOfFirst { it.id == before }.takeIf { it >= 0 } ?: reversed.size
        if (listState.firstVisibleItemIndex <= newer + 2 || messages.last().senderId == profile.uid) {
            listState.animateScrollToItem(0)
        } else {
            newBelow = true
        }
    }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().imePadding()) {
        val title = chat?.otherName(profile.uid).orEmpty()
        // With a photo, the emoji follows the name, so it still shows.
        BackTopBar(chat?.otherAvatar(profile.uid)?.nameWithEmoji(title) ?: title, onBack = onBack) {
            if (chat != null) PersonActions(chat.otherId(profile.uid), title, profile, onOpenGarden, removeBee, keepBee)
        }
        if (chat != null) BeeAsks(chat, profile, invited, onAskBee)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = listState,
                reverseLayout = true,
                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom),
            ) {
                // Its key differs from the line's below: the list follows its first item by key. The chat
                // often loads before its messages, and this line is then that first item. With one
                // key, the list would follow the line up to the first encrypted words.
                if (lineAtEnd) item(key = "encrypted-line-at-end") { EncryptedLine(Modifier.animateItem()) }
                // Newest first, drawn from the bottom up.
                reversed.forEachIndexed { index, message ->
                    item(key = message.id) {
                        Box(Modifier.animateItem()) {
                            when (message.kind) {
                                MessageKind.REQUEST -> message.requestId?.let { requestCard(it, message.senderId == profile.uid) }
                                MessageKind.SYSTEM -> SystemMessage(message)
                                MessageKind.TEXT -> Bubble(message, mine = message.senderId == profile.uid, title)
                                MessageKind.IMAGE -> if (message.unreadable) {
                                    UnreadableBubble(message, mine = message.senderId == profile.uid, title)
                                } else {
                                    PictureBubble(message, mine = message.senderId == profile.uid, title, pictureFile) { viewing = it }
                                }
                                MessageKind.LIMIT -> chat?.let {
                                    LimitCardMessage(
                                        it.id, message, mine = message.senderId == profile.uid,
                                        fromBumblebee = message.senderId in profile.approverIds, senderName = title, onCopy = onCopyLimit,
                                        savePreset = savePreset,
                                    )
                                }
                            }
                        }
                    }
                    if (message.id == firstNewId) item(key = "new-line") { NewLine(Modifier.animateItem()) }
                    if (index == firstSealed) item(key = "encrypted-line") { EncryptedLine(Modifier.animateItem()) }
                }
                // The last item, so it shows above the messages, as the chat's top.
                if (chat == null && !loading) {
                    item { EmptyState("🕊️", stringResource(R.string.chat_closed_title)) }
                }
            }
            if (newBelow) {
                val label = stringResource(R.string.chat_new_message_spoken)
                FilledTonalButton(
                    onClick = { newBelow = false; scope.launch { listState.animateScrollToItem(0) } },
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).semantics { contentDescription = label },
                ) {
                    Text(stringResource(R.string.chat_new_message))
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Outlined.ArrowDownward, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
        }
        if (uploading > 0) {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    pluralStringResource(R.plurals.chat_sending_pictures, uploading, uploading),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        ErrorNote(error, Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp))
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = canSend) {
                Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = stringResource(R.string.chat_add_picture))
            }
            OutlinedTextField(
                state = draft,
                placeholder = { Text(stringResource(R.string.chat_placeholder)) },
                // GIFs and stickers from the keyboard, and pasted pictures, are sent as pictures.
                modifier = Modifier.weight(1f).contentReceiver { content ->
                    if (!canSend || !content.hasMediaType(MediaType.Image)) return@contentReceiver content
                    // Several at once (pasted together) all go, in order.
                    val uris = ArrayList<Uri>()
                    val rest = content.consume { item -> item.uri?.also { uris += it } != null }
                    if (uris.isNotEmpty()) onSendPicture(uris)
                    rest
                },
                shape = RoundedCornerShape(24.dp),
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
                inputTransformation = CutAt(MESSAGE_MAX),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                enabled = chat != null || loading,
            )
            Spacer(Modifier.width(8.dp))
            FilledIconButton(
                onClick = {
                    val text = draft.text.toString()
                    draft.clearText()
                    onSend(text) { putBack(text) }
                },
                enabled = draft.text.isNotBlank() && chat != null,
            ) { Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = stringResource(R.string.action_send)) }
        }
    }
    viewing?.let { PictureViewer(it, onDismiss = { viewing = null }) }
}

/** A picture opened full screen: its file, and what it is for a screen reader. */
private class ViewedPicture(val file: File, val description: String) {
    companion object {
        /** Keeps the picture open when the phone turns. */
        val Saver = listSaver<ViewedPicture?, String>(
            save = { if (it == null) emptyList() else listOf(it.file.path, it.description) },
            restore = { (path, description) -> ViewedPicture(File(path), description) },
        )
    }
}

/** [words] with who wrote them, for a screen reader: only the bubble's side and colour show it. */
@Composable
private fun spoken(words: String, mine: Boolean, name: String): String = when {
    mine -> stringResource(R.string.chat_message_mine, words)
    // A closed chat no longer has the other person's name.
    name.isEmpty() -> words
    else -> stringResource(R.string.chat_message_theirs, name, words)
}

/** What a picture bubble shows while its file is fetched. */
private sealed interface PictureLoad {
    data object Loading : PictureLoad
    data class Ready(val file: File) : PictureLoad
    data object Gone : PictureLoad
    data object Failed : PictureLoad
}

/**
 * A photo or GIF, laid out at its own shape before it loads so the chat doesn't jump. Tapping
 * opens it full screen; if it couldn't load, tapping tries again. Once its chat has closed it's
 * deleted, and says so.
 */
@Composable
private fun PictureBubble(
    message: ChatMessage,
    mine: Boolean,
    name: String,
    file: suspend (ChatPicture) -> File?,
    onOpen: (ViewedPicture) -> Unit,
) {
    val picture = message.picture ?: return
    var attempt by remember { mutableIntStateOf(0) }
    val load by produceState<PictureLoad>(PictureLoad.Loading, picture.path, attempt) {
        value = PictureLoad.Loading
        value = runCatchingCancellable { file(picture) }
            .fold({ found -> found?.let { PictureLoad.Ready(it) } ?: PictureLoad.Gone }, { PictureLoad.Failed })
    }
    val description = stringResource(if (picture.gif) R.string.chat_gif else R.string.chat_picture_photo)
    val openLabel = stringResource(R.string.chat_picture_open)
    val retryLabel = stringResource(R.string.action_try_again)
    val shape = RoundedCornerShape(
        topStart = 20.dp, topEnd = 20.dp,
        bottomStart = if (mine) 20.dp else 6.dp,
        bottomEnd = if (mine) 6.dp else 20.dp,
    )
    val reduced = rememberReducedMotion()
    val context = LocalContext.current
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            Box(
                Modifier.width(240.dp)
                    // Very tall or wide pictures are cropped to a shape that still fits a phone.
                    .aspectRatio((picture.width.toFloat() / picture.height).coerceIn(0.6f, 1.8f))
                    .clip(shape)
                    .background(if (mine) MaterialTheme.colorScheme.primaryContainer else Garden.colors.cardTint)
                    .then(
                        when (val now = load) {
                            is PictureLoad.Ready -> Modifier.clickable(onClickLabel = openLabel) { onOpen(ViewedPicture(now.file, description)) }
                            PictureLoad.Failed -> Modifier.clickable(onClickLabel = retryLabel) { attempt++ }
                            else -> Modifier
                        },
                    )
                    .alpha(if (message.pending) 0.6f else 1f),
                contentAlignment = Alignment.Center,
            ) {
                when (val now = load) {
                    PictureLoad.Loading -> CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                    is PictureLoad.Ready -> AsyncImage(
                        model = pictureRequest(context, now.file, still = reduced),
                        contentDescription = spoken(description, mine, name),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    PictureLoad.Gone, PictureLoad.Failed -> {
                        val words = stringResource(if (now == PictureLoad.Gone) R.string.chat_picture_gone else R.string.chat_picture_failed)
                        val said = spoken(words, mine, name)
                        Text(
                            words,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(16.dp).semantics { contentDescription = said },
                        )
                    }
                }
            }
            Text(
                if (message.pending) stringResource(R.string.chat_sending) else relativeTime(message.createdAtMillis),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

/** Loads [file]; with animations off a GIF shows its first frame and stays still. */
private fun pictureRequest(context: Context, file: File, still: Boolean): ImageRequest =
    ImageRequest.Builder(context).data(file).apply { if (still) decoderFactory(BitmapFactoryDecoder.Factory()) }.build()

/** A picture on its own, as big as the screen allows: pinch to zoom, double-tap to zoom back out. */
@Composable
private fun PictureViewer(picture: ViewedPicture, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val reduced = rememberReducedMotion()
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val zoom = rememberTransformableState { change, pan, _ ->
        scale = (scale * change).coerceIn(1f, 5f)
        // Panned only as far as the zoomed picture reaches, so it can't be lost off screen.
        val reach = Offset(size.width * (scale - 1f) / 2f, size.height * (scale - 1f) / 2f)
        val moved = offset + pan
        offset = Offset(moved.x.coerceIn(-reach.x, reach.x), moved.y.coerceIn(-reach.y, reach.y))
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AsyncImage(
                model = pictureRequest(context, picture.file, still = reduced),
                contentDescription = picture.description,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
                    .onSizeChanged { size = it }
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = {
                            scale = 1f
                            offset = Offset.Zero
                        })
                    }
                    .transformable(zoom)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            )
            FilledTonalIconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp)) {
                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_close))
            }
        }
    }
}

/** The longest message that the backend takes (textMessage in firestore.rules). */
private const val MESSAGE_MAX = 2000

/**
 * Holds a text to [max] letters: of a paste that is too long, the start goes in. With
 * `InputTransformation.maxLength` nothing goes in, and the person sees nothing happen.
 */
internal class CutAt(private val max: Int) : InputTransformation {
    override fun SemanticsPropertyReceiver.applySemantics() {
        maxTextLength = max
    }

    override fun TextFieldBuffer.transformInput() {
        val over = length - max
        if (over <= 0) return
        // What was just put in is what differs between the old text and the new: only that is cut.
        val before = originalText
        val shorter = minOf(before.length, length)
        var start = 0
        while (start < shorter && before[start] == charAt(start)) start++
        var same = 0
        while (same < shorter - start && before[before.length - 1 - same] == charAt(length - 1 - same)) same++
        val end = length - same
        var cut = (end - over).coerceAtLeast(start)
        // Never half an emoji.
        if (cut > start && charAt(cut - 1).isHighSurrogate()) cut--
        replace(cut, end, "")
    }
}

@Composable
private fun Bubble(message: ChatMessage, mine: Boolean, name: String) {
    if (message.unreadable) return UnreadableBubble(message, mine, name)
    val said = spoken(message.text, mine, name)
    val copy = rememberCopyMessage(message.text)
    val copyLabel = stringResource(R.string.chat_copy_message)
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier.widthIn(max = 300.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 20.dp, topEnd = 20.dp,
                        bottomStart = if (mine) 20.dp else 6.dp,
                        bottomEnd = if (mine) 6.dp else 20.dp,
                    ),
                )
                .background(if (mine) MaterialTheme.colorScheme.primaryContainer else Garden.colors.cardTint)
                // A long-press, or a screen reader's long-press action, copies the whole message.
                .pointerInput(Unit) { detectTapGestures(onLongPress = { copy() }) }
                .semantics {
                    onLongClick(copyLabel) {
                        copy()
                        true
                    }
                }
                .padding(horizontal = 14.dp, vertical = 9.dp)
                .alpha(if (message.pending) 0.6f else 1f),
        ) {
            Text(message.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.semantics { contentDescription = said })
            Text(
                if (message.pending) stringResource(R.string.chat_sending) else relativeTime(message.createdAtMillis),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.End),
            )
        }
    }
}

/** Encrypted words sealed to a key that this phone doesn't have (#256). */
@Composable
private fun UnreadableBubble(message: ChatMessage, mine: Boolean, name: String) {
    val said = spoken(stringResource(R.string.chat_cant_open), mine, name)
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier.widthIn(max = 300.dp)
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant,
                    RoundedCornerShape(
                        topStart = 20.dp, topEnd = 20.dp,
                        bottomStart = if (mine) 20.dp else 6.dp,
                        bottomEnd = if (mine) 6.dp else 20.dp,
                    ),
                )
                .padding(horizontal = 14.dp, vertical = 9.dp),
        ) {
            Text(
                stringResource(R.string.chat_cant_open),
                style = MaterialTheme.typography.bodyLarge,
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { contentDescription = said },
            )
            Text(
                relativeTime(message.createdAtMillis),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.End),
            )
        }
    }
}

/**
 * Two people who chat look after at least one garden between them; this offers the other way
 * round: asking them to be my Bumblebee, or offering to be theirs. Each is confirmed first, as
 * it reaches the other person.
 */
@Composable
private fun BeeAsks(chat: Chat, profile: UserProfile, invited: Boolean, onAsk: suspend (offer: Boolean) -> Unit) {
    val other = chat.otherId(profile.uid)
    val name = chat.otherName(profile.uid)
    val canAsk = other !in profile.approverIds
    val canOffer = other !in profile.approveeIds
    if (!canAsk && !canOffer) return
    var confirming by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val action = rememberAction()
    val asked = stringResource(R.string.chat_ask_sent, name)
    val offered = stringResource(R.string.chat_offer_sent, name)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (invited) {
            Text(
                stringResource(R.string.chat_ask_waiting, name),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp),
            )
        } else {
            if (canAsk) {
                AssistChip(
                    onClick = { confirming = false },
                    label = { Text(stringResource(R.string.chat_ask_bee, name)) },
                    leadingIcon = { Text("🐝") },
                    enabled = !action.busy,
                )
            }
            if (canOffer) {
                AssistChip(
                    onClick = { confirming = true },
                    label = { Text(stringResource(R.string.chat_offer_bee, name)) },
                    leadingIcon = { Text("🌼") },
                    enabled = !action.busy,
                )
            }
        }
    }
    ErrorNote(action.error, Modifier.padding(horizontal = 12.dp))
    confirming?.let { offer ->
        AlertDialog(
            onDismissRequest = { confirming = null },
            title = { Text(stringResource(if (offer) R.string.chat_offer_title else R.string.chat_ask_title, name)) },
            text = { Text(stringResource(if (offer) R.string.chat_offer_body else R.string.chat_ask_body, name)) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = null
                    action.run(successMessage = if (offer) offered else asked) { onAsk(offer) }
                }) { Text(stringResource(if (offer) R.string.chat_offer_confirm else R.string.chat_ask_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirming = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/**
 * What I can do about [uid] from our chat: see their garden if I look after it, and remove them
 * as my Bumblebee (it takes a day, so until then, keep them). Both wait while one of them runs:
 * sync can show the removal, and offer Keep, before the removal answers.
 */
@Composable
private fun PersonActions(
    uid: String,
    name: String,
    profile: UserProfile,
    onOpenGarden: (String) -> Unit,
    removeBee: suspend (uid: String) -> Unit,
    keepBee: suspend (uid: String) -> Unit,
) {
    if (uid in profile.approveeIds) {
        IconButton(onClick = { onOpenGarden(uid) }) {
            Icon(Icons.Outlined.LocalFlorist, contentDescription = stringResource(R.string.chat_see_garden, name))
        }
    }
    if (uid !in profile.approverIds) return
    var menu by remember { mutableStateOf(false) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    val action = rememberAction()
    val removing = stringResource(R.string.circle_bee_removing, name)
    val kept = stringResource(R.string.circle_bee_kept, name)
    val leaving = uid in profile.pendingRemovals
    Box {
        IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.action_more)) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (leaving) {
                DropdownMenuItem(text = { Text(stringResource(R.string.chat_keep_bee)) }, enabled = !action.busy, onClick = {
                    menu = false
                    action.run(successMessage = kept) { keepBee(uid) }
                })
            } else {
                DropdownMenuItem(text = { Text(stringResource(R.string.chat_remove_bee)) }, enabled = !action.busy, onClick = {
                    menu = false
                    confirm = true
                })
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.circle_remove_title, name)) },
            text = { Text(stringResource(R.string.circle_remove_body_delayed, name)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    action.run(successMessage = removing) { removeBee(uid) }
                }) { Text(stringResource(R.string.action_remove)) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.action_keep)) } },
        )
    }
}

/** Copies [text] to the clipboard, and says so where Android doesn't. */
@Composable
private fun rememberCopyMessage(text: String): () -> Unit {
    val clipboard = LocalClipboard.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val copied = stringResource(R.string.chat_copied)
    return {
        scope.launch {
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(copied, text)))
            // Android 13 and later confirm a copy themselves.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) snackbar.showSnackbar(copied)
        }
    }
}

@Composable
private fun SystemMessage(message: ChatMessage) {
    Text(
        message.text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 4.dp),
    )
}

class RequestMessageViewModel(requestId: String, myUid: String, mine: Boolean) : ViewModel() {
    val request: StateFlow<LimitRequest?> =
        (if (mine) AppGraph.requests.observe(requestId) else AppGraph.requests.observeInbox(myUid, requestId))
            .stateWhileVisible(this, null)
}

@Composable
private fun RequestMessage(requestId: String, myUid: String, mine: Boolean) {
    val viewModel = viewModel(key = "request-$requestId") { RequestMessageViewModel(requestId, myUid, mine) }
    val request by viewModel.request.collectAsStateWithLifecycle()
    request?.let { RequestCard(it, myUid, modifier = Modifier.padding(horizontal = 12.dp), compact = true) }
}
