import { FieldValue, Timestamp } from "firebase-admin/firestore";
import { getStorage } from "firebase-admin/storage";
import { onDocumentCreated, onDocumentUpdated } from "firebase-functions/v2/firestore";
import { onCall } from "firebase-functions/v2/https";
import { onSchedule } from "firebase-functions/v2/scheduler";
import { logger } from "firebase-functions/v2";
import { inChunks } from "./chunks";
import { chatOfPicture, pushText, uploadId } from "./format";
import { pushes } from "./copy";
import { accountOf, accountRef, chats, chatUploads, db, heartbeats, invites, isEmulator, loadPerson, notify, profileOf, users } from "./db";
import { expireStaleRequests } from "./requests";
import { finishDueRemovals } from "./social";

const ALERT_COOLDOWN_MS = 2 * 60_000;
const STALE_HEARTBEAT_MS = 6 * 60 * 60_000;

const STALE_UPLOAD_MS = 60 * 60_000;

/**
 * Deletes chat pictures noted over an hour before [now] that no message sent; sent ones are only
 * crossed off. Each is noted in chatUploads by its sender before its upload (storage.rules lets
 * none in otherwise), so one never sent (the message was refused, the app was stopped, or the
 * upload wasn't the app's) can't fill Storage with pictures nobody sees. Pictures of chats that
 * closed meanwhile are gone already.
 */
export async function sweepUnsentPictures(now: number): Promise<number> {
  const due = await chatUploads().where("at", "<", Timestamp.fromMillis(now - STALE_UPLOAD_MS)).limit(400).get();
  let deleted = 0;
  await inChunks(due.docs, async (record) => {
    const path = record.get("path") as string;
    try {
      const sent = await chats().doc(chatOfPicture(path)).collection("messages").where("path", "==", path).limit(1).get();
      if (sent.empty) {
        await getStorage().bucket().file(path).delete({ ignoreNotFound: true });
        deleted++;
      }
      await record.ref.delete();
    } catch (e) {
      // Left for the next run.
      logger.warn("Unsent picture not swept", { path, error: String(e) });
    }
  });
  return deleted;
}

/** The longest encrypted words that fit in a push with the rest of it (FCM takes 4 KB of data). */
const SEALED_PUSH_MAX = 3000;

/** Pushes new chat messages, words, pictures or limit cards, to the other person, while the chat is open. */
export const onChatMessage = onDocumentCreated("chats/{chatId}/messages/{messageId}", async (event) => {
  const message = event.data?.data();
  if (message?.kind !== "text" && message?.kind !== "image" && message?.kind !== "limit") return;
  // Sent: the picture stays.
  if (message.kind === "image" && typeof message.path === "string") {
    await chatUploads().doc(uploadId(message.path)).delete().catch(() => undefined);
  }
  const text = pushText(message);
  // End-to-end encrypted words (#256) travel as they are, for the phone to open.
  // A picture's message holds its key instead: its push says only that a photo came.
  const sealed: Record<string, string> = message.kind === "text" && typeof message.sealed === "string" && message.sealed.length <= SEALED_PUSH_MAX
    // A push's own "to" names its recipient (pushPayload), so the keys go as keyFrom and keyTo.
    ? { sealed: message.sealed, keyFrom: String(message.from), keyTo: String(message.to), senderId: String(message.senderId) }
    : {};
  const chat = await chats().doc(event.params.chatId).get();
  if (!chat.exists) return;
  // Older app versions still copy the message's words onto the chat. Nothing reads them, so they go.
  if (chat.get("lastMessage") !== undefined) {
    await chat.ref.update({ lastMessage: FieldValue.delete() })
      .catch((e) => logger.warn("Chat preview not cleared", { chatId: event.params.chatId, error: String(e) }));
  }
  if (chat.get("closed") === true) return;
  const participants = (chat.get("participants") as string[] | undefined) ?? [];
  const names = (chat.get("names") as Record<string, string> | undefined) ?? {};
  const avatars = (chat.get("avatars") as Record<string, { flower?: string; photo?: string | null }> | undefined) ?? {};
  const sender = String(message.senderId);
  const person = { displayName: names[sender] ?? "Friend", flower: avatars[sender]?.flower ?? "🌼", photoUrl: avatars[sender]?.photo ?? null };
  await notify(participants.filter((p) => p !== sender), {
    type: "chat",
    chatId: event.params.chatId,
    ...pushes.chat(person, text.slice(0, 300)),
    ...sealed,
  });
});

/**
 * Tells Bumblebees, vaguely, when Meadow may have stopped protecting someone's garden. Which
 * setting changed stays private. Rate-limited per person.
 */
export const onProtectionAlert = onDocumentCreated("users/{uid}/alerts/{alertId}", async (event) => {
  if (!event.data?.exists) return;
  const stateRef = accountRef(event.params.uid);
  const shouldSend = await db().runTransaction(async (tx) => {
    const snap = await tx.get(stateRef);
    const last = (snap.get("lastAlertAt") as Timestamp | undefined)?.toMillis() ?? 0;
    if (Date.now() - last < ALERT_COOLDOWN_MS) return false;
    tx.update(stateRef, { lastAlertAt: FieldValue.serverTimestamp() });
    return true;
  });
  // The alert itself carries nothing worth keeping.
  await event.data.ref.delete().catch(() => undefined);
  if (!shouldSend) return;
  const person = await loadPerson(event.params.uid);
  await notify(person.account.approverIds, { type: "alert", uid: person.uid, ...pushes.protectionOff(person.profile) });
});

/**
 * Keeps names and avatars in open chats, and in invites still waiting, up to date when someone
 * edits their profile. A closed chat (the two parted ways) never gets them again.
 */
export const onProfileUpdated = onDocumentUpdated("users/{uid}", async (event) => {
  const before = event.data?.before;
  const after = event.data?.after;
  if (!before?.exists || !after?.exists) return;
  const fields = ["displayName", "flower", "avatarColor", "photoUrl"];
  if (fields.every((f) => before.get(f) === after.get(f))) return;
  const uid = event.params.uid;
  const chatsOfTheirs = (await chats().where("participants", "array-contains", uid).get()).docs;
  // Each in a transaction, so a chat closing meanwhile isn't handed the new name and picture. The
  // profile is read there too: after two quick changes, the first one's event can come last.
  await Promise.all(chatsOfTheirs.map((chat) => db().runTransaction(async (tx) => {
    const [fresh, now] = await tx.getAll(chat.ref, users().doc(uid));
    // A chat deleted meanwhile (its other person left Meadow) needs no update.
    if (!fresh?.exists || !now?.exists || fresh.get("closed") === true) return;
    const profile = profileOf(now);
    tx.update(chat.ref, {
      [`names.${uid}`]: profile.displayName,
      [`avatars.${uid}`]: { flower: profile.flower, color: profile.avatarColor, photo: profile.photoUrl },
    });
  }).catch((e) => logger.warn("Chat profile update failed", { chat: chat.id, error: String(e) }))));
  // Invites still waiting for an answer show the names and flower they were sent with.
  const [sent, got] = await Promise.all([
    invites().where("fromUid", "==", uid).where("status", "==", "pending").get(),
    invites().where("toUid", "==", uid).where("status", "==", "pending").get(),
  ]);
  if (sent.empty && got.empty) return;
  await db().runTransaction(async (tx) => {
    const now = await tx.get(users().doc(uid));
    if (!now.exists) return;
    const profile = profileOf(now);
    for (const invite of sent.docs) tx.update(invite.ref, { fromName: profile.displayName, fromFlower: profile.flower });
    for (const invite of got.docs) tx.update(invite.ref, { toName: profile.displayName });
  }).catch((e) => logger.warn("Invite profile update failed", { error: String(e) }));
});

/**
 * Profiles from before the name-card split kept settings and status on the public profile.
 * Moves them to the owner-only account. Safe to run again.
 */
const PRIVATE_FIELDS = [
  "friendCode", "strictMode", "emergencyUntil", "emergencyUses", "emergencyPackage", "offlineEmergencyAt", "lastAlertAt",
] as const;
const RETIRED_FIELDS = ["protection", "privacy", "lastHeartbeat", "staleNotified"] as const;

export async function migrateProfiles(limit = 200): Promise<number> {
  // Only documents that still have a friend code on the public profile are listed.
  const legacy = await users().orderBy("friendCode").limit(limit).get();
  for (const doc of legacy.docs) {
    const d = doc.data();
    const moved: Record<string, unknown> = {};
    for (const f of PRIVATE_FIELDS) if (d[f] !== undefined) moved[f] = d[f];
    const usage = d.privacy?.shareUsage !== false;
    moved.privacy = { shareLimits: true, shareTime: usage, shareApps: usage, shareProgress: false };
    moved.pendingRemovals = {};
    const batch = db().batch();
    batch.set(accountRef(doc.id), moved, { merge: true });
    batch.set(heartbeats().doc(doc.id), {
      at: d.lastHeartbeat ?? FieldValue.serverTimestamp(),
      staleNotified: d.staleNotified === true,
    }, { merge: true });
    batch.update(doc.ref, Object.fromEntries([...PRIVATE_FIELDS, ...RETIRED_FIELDS].map((f) => [f, FieldValue.delete()])));
    await batch.commit();
  }
  return legacy.size;
}

/**
 * Chats that older app versions wrote keep a copy of their latest message's words. Nothing reads
 * it, so it goes. Safe to run again.
 */
export async function clearChatPreviews(limit = 400): Promise<number> {
  // Only chats that still have the copy are listed.
  const legacy = await chats().orderBy("lastMessage").limit(limit).get();
  if (!legacy.empty) {
    const batch = db().batch();
    for (const doc of legacy.docs) batch.update(doc.ref, { lastMessage: FieldValue.delete() });
    await batch.commit();
  }
  return legacy.size;
}

/** Requests are short-lived: settle unanswered ones soon after they expire. */
export const expireRequests = onSchedule("every 5 minutes", async () => {
  const expired = await expireStaleRequests(Date.now());
  if (expired > 0) logger.info("Expired requests", { expired });
});

/** Hourly housekeeping: finish Bumblebee removals, delete unsent chat pictures and old chat previews, notice quiet phones. */
export async function housekeeping(now: number) {
  const migrated = await migrateProfiles();
  const chatPreviews = await clearChatPreviews();

  const removed = await finishDueRemovals(now);
  const unsentPictures = await sweepUnsentPictures(now);

  // Only phones not yet looked at, oldest first. Every one looked at is marked, even a garden
  // nobody looks after, so quiet phones that are never reported don't crowd out new ones. The
  // mark is cleared below once the phone checks in again.
  const cutoff = Timestamp.fromMillis(now - STALE_HEARTBEAT_MS);
  const quiet = await heartbeats().where("staleNotified", "==", false).where("at", "<", cutoff).limit(400).get();
  await inChunks(quiet.docs, async (doc) => {
    const [account, limits, profile] = await Promise.all([
      accountRef(doc.id).get(),
      users().doc(doc.id).collection("limits").limit(1).get(),
      users().doc(doc.id).get(),
    ]);
    await doc.ref.update({ staleNotified: true });
    const approverIds = accountOf(account).approverIds;
    if (approverIds.length === 0 || limits.empty || !profile.exists) return;
    await notify(approverIds, { type: "alert", uid: doc.id, ...pushes.quietPhone(profileOf(profile)) });
  });

  const back = await heartbeats().where("staleNotified", "==", true).where("at", ">=", cutoff).limit(400).get();
  if (!back.empty) {
    const batch = db().batch();
    for (const d of back.docs) batch.update(d.ref, { staleNotified: false });
    await batch.commit();
  }
  const done = { migrated, chatPreviews, removed, unsentPictures, quiet: quiet.size, recovered: back.size };
  logger.info("Hourly care done", done);
  return done;
}

export const hourlyCare = onSchedule({ schedule: "every 60 minutes", timeoutSeconds: 540 }, async () => {
  await housekeeping(Date.now());
});

/**
 * Emulator only, for integration tests: the emulators don't run schedules, so this runs the
 * scheduled jobs on demand, as if it were [now]. It doesn't exist in a deployed project.
 */
export const runSchedulesForTests = isEmulator()
  ? onCall(async (req) => {
    const now = typeof req.data?.now === "number" ? req.data.now : Date.now();
    return { expired: await expireStaleRequests(now), ...(await housekeeping(now)) };
  })
  : undefined;
