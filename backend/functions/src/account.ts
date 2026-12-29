/** Data rights: download everything Meadow holds about you, or delete it for good. */
import { getAuth } from "firebase-admin/auth";
import { type DocumentData, FieldValue, GrpcStatus, Timestamp } from "firebase-admin/firestore";
import { getStorage } from "firebase-admin/storage";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { logger } from "firebase-functions/v2";
import { errors, pushes } from "./copy";
import {
  accountRef, chats, consumeRate, db, deleteChatMedia, friendCodes, heartbeats, inboxRef, inviteLinks, invites, loadPerson, notify, rateLimits,
  removals, requests, requireAuth, requireRecentSignIn, users,
} from "./db";

const EXPORTS_PER_DAY = 5;
export const exportPath = (uid: string, at: number) => `exports/${uid}/meadow-${at}.json`;

/** Converts Firestore values (timestamps, nested maps) into plain JSON. */
function plain(value: unknown): unknown {
  if (value instanceof Timestamp) return value.toDate().toISOString();
  if (Array.isArray(value)) return value.map(plain);
  if (value && typeof value === "object") {
    return Object.fromEntries(Object.entries(value as DocumentData).map(([k, v]) => [k, plain(v)]));
  }
  return value;
}

const docs = async (query: FirebaseFirestore.Query) =>
  (await query.get()).docs.map((d) => Object.assign({ id: d.id }, plain(d.data())));

/**
 * Everything Meadow stores about the caller, as one JSON file in their private Storage folder.
 * A file rather than a reply, so a long history can't outgrow the response size limit. The
 * app downloads it and then deletes it.
 */
export const exportMyData = onCall({ timeoutSeconds: 120, memory: "512MiB" }, async (req) => {
  const uid = requireAuth(req);
  await db().runTransaction(async (tx) => (await consumeRate(tx, uid, "export", EXPORTS_PER_DAY, 24 * 60 * 60_000))());
  const userRef = users().doc(uid);
  // Every read is independent, so they all run at once.
  const conversationsOf = async () => Promise.all(
    (await chats().where("participants", "array-contains", uid).get()).docs.map(async (chat) => ({
      id: chat.id,
      with: (chat.get("participants") as string[]).filter((p) => p !== uid),
      messages: await docs(chat.ref.collection("messages").orderBy("createdAt")),
    })),
  );
  const [
    profile, account, limits, limitPresets, extraTime, sharedUsage, sharedTopApps, sharedProgress, emergencyUnlocks, requestsYouMade, requestsYouWereAsked,
    answers, appliedSuggestions, invitesYouSent, invitesYouGot, links, heartbeat, counters, signIn, conversations,
  ] = await Promise.all([
    userRef.get(),
    accountRef(uid).get(),
    docs(userRef.collection("limits")),
    docs(userRef.collection("presets")),
    docs(userRef.collection("grants")),
    docs(userRef.collection("usage")),
    docs(userRef.collection("appUsage")),
    docs(userRef.collection("progress")),
    docs(userRef.collection("emergencies")),
    docs(requests().where("requesterId", "==", uid)),
    docs(userRef.collection("inbox")),
    requests().where("decidedBy", "==", uid).get(),
    docs(userRef.collection("appliedSuggestions")),
    docs(invites().where("fromUid", "==", uid)),
    docs(invites().where("toUid", "==", uid)),
    inviteLinks().where("ownerUid", "==", uid).get(),
    heartbeats().doc(uid).get(),
    rateLimits().doc(uid).get(),
    getAuth().getUser(uid),
    conversationsOf(),
  ]);
  // Phone IDs are plumbing, not the person's data (fcmTokens: from app versions before pushIds).
  const { pushIds: _ids, fcmTokens: _tokens, ...accountData } = account.data() ?? {};
  const data = {
    exportedAt: new Date().toISOString(),
    profile: plain(profile.data() ?? {}),
    account: plain(accountData),
    signIn: { email: signIn.email ?? null, createdAt: signIn.metadata.creationTime, lastSignInAt: signIn.metadata.lastSignInTime },
    lastCheckIn: plain(heartbeat.get("at") ?? null),
    recentActions: plain(counters.data() ?? {}),
    limits,
    limitPresets,
    extraTime,
    sharedUsage,
    sharedTopApps,
    sharedProgress,
    emergencyUnlocks,
    requestsYouMade,
    requestsYouWereAsked,
    // The rest of such a request is its asker's: only the answer is yours.
    answersYouGave: answers.docs.map((d) => ({
      id: d.id, status: d.get("status"), note: d.get("decisionNote") ?? "", decidedAt: plain(d.get("decidedAt") ?? null),
    })),
    appliedSuggestions,
    invitesYouSent,
    invitesYouGot,
    // Not the links themselves: each still lets in whoever holds it. Nor who used them.
    inviteLinks: links.docs.map((d) => ({ createdAt: plain(d.get("createdAt") ?? null), expiresAt: plain(d.get("expiresAt") ?? null), used: d.get("usedBy") != null })),
    conversations,
  };
  const path = exportPath(uid, Date.now());
  const json = JSON.stringify(data, null, 2);
  // Each export has a path of its own, so "only if it doesn't exist yet" always holds. Saying so
  // makes the upload safe to repeat, and the library then retries a dropped connection (EPIPE,
  // reset) instead of failing the export. A 412 means an earlier attempt already landed.
  await getStorage().bucket().file(path)
    .save(json, { contentType: "application/json", resumable: false, preconditionOpts: { ifGenerationMatch: 0 } })
    .catch((e: { code?: number }) => {
      if (e.code !== 412) throw e;
    });
  return { path, bytes: Buffer.byteLength(json) };
});

/**
 * Deletes the caller's account and everything tied to it. The people directly affected (their
 * Bumblebees, and the friends they looked after) are told; no one else is. Needs a sign-in from
 * the last few minutes (see [requireRecentSignIn]).
 *
 * The profile, the private account and the sign-in go last. When a step before them fails, they
 * stay and the caller hears it, so that trying again finds everything that is left.
 */
export const deleteAccount = onCall({ timeoutSeconds: 300 }, async (req) => {
  const uid = requireAuth(req);
  requireRecentSignIn(req);
  const me = await loadPerson(uid).catch((e) => {
    // No profile: a deletion that got part of the way. Any other failure must not look like that.
    if (e instanceof HttpsError && e.code === "not-found") return null;
    throw e;
  });
  const userRef = users().doc(uid);
  const failed: string[] = [];
  const fail = (step: string) => (e: unknown) => {
    failed.push(step);
    logger.warn("Account deletion step failed", { uid, step, error: String(e) });
  };
  const stopIfUnfinished = () => {
    if (failed.length > 0) throw new HttpsError("failed-precondition", errors.deleteUnfinished);
  };

  // Links first, so nobody can join up with this account while it's being taken apart.
  const cleanup = db().bulkWriter();
  cleanup.onWriteError((error) => error.code !== GrpcStatus.NOT_FOUND && error.failedAttempts < 3);
  /** Waits for one write. A document someone else removed meanwhile is already as clean as it gets. */
  const write = (step: string, done: Promise<unknown>) =>
    void done.catch((e: { code?: number }) => (e.code === GrpcStatus.NOT_FOUND ? undefined : fail(step)(e)));
  for (const query of [
    inviteLinks().where("ownerUid", "==", uid),
    inviteLinks().where("usedBy", "==", uid),
    removals().where("ownerUid", "==", uid),
    removals().where("beeUid", "==", uid),
  ]) {
    for (const d of (await query.get()).docs) write("links", cleanup.delete(d.ref));
  }
  await cleanup.flush();

  for (const beeUid of me?.account.approverIds ?? []) {
    write("bumblebees", cleanup.update(accountRef(beeUid), { approveeIds: FieldValue.arrayRemove(uid) }));
  }
  for (const ownerUid of me?.account.approveeIds ?? []) {
    write("friends", cleanup.update(accountRef(ownerUid), {
      approverIds: FieldValue.arrayRemove(uid),
      [`pendingRemovals.${uid}`]: FieldValue.delete(),
    }));
  }
  await cleanup.flush();

  for (const d of (await requests().where("approverIds", "array-contains", uid).get()).docs) {
    // A question that only they could answer ends now, so that its asker can ask someone else.
    const last = d.get("status") === "pending" && (d.get("approverIds") as string[]).every((id) => id === uid);
    write("questions", cleanup.update(d.ref, {
      approverIds: FieldValue.arrayRemove(uid),
      ...(last ? { status: "expired", decidedAt: FieldValue.serverTimestamp() } : {}),
    }));
  }
  // Their answers stay with the friends who asked, without their name or words. These writes come
  // after those above to the same documents.
  await cleanup.flush();
  for (const d of (await requests().where("decidedBy", "==", uid).get()).docs) {
    write("answers", cleanup.update(d.ref, {
      decidedBy: FieldValue.delete(), decidedByName: FieldValue.delete(), decisionNote: FieldValue.delete(),
    }));
    const grant = users().doc(d.get("requesterId") as string).collection("grants").doc(d.id);
    write("answers", cleanup.update(grant, { grantedBy: FieldValue.delete() }));
  }
  // Their own requests, and every Bumblebee's copy of them.
  for (const d of (await requests().where("requesterId", "==", uid).get()).docs) {
    for (const beeUid of (d.get("approverIds") as string[] | undefined) ?? []) {
      write("requests", cleanup.delete(inboxRef(beeUid, d.id)));
    }
    write("requests", cleanup.delete(d.ref));
  }
  for (const query of [invites().where("fromUid", "==", uid), invites().where("toUid", "==", uid)]) {
    for (const d of (await query.get()).docs) write("invites", cleanup.delete(d.ref));
  }
  // The friend code lives on the account now, or on the profile for one not yet migrated.
  const code = (await accountRef(uid).get()).get("friendCode") ?? (await userRef.get()).get("friendCode");
  if (typeof code === "string" && code) write("friend code", cleanup.delete(friendCodes().doc(code)));
  write("heartbeat", cleanup.delete(heartbeats().doc(uid)));
  write("rate limits", cleanup.delete(rateLimits().doc(uid)));
  await cleanup.close();

  for (const chat of (await chats().where("participants", "array-contains", uid).get()).docs) {
    // The chat goes only after its pictures: trying again finds the pictures by it.
    if (await deleteChatMedia(chat.id)) await db().recursiveDelete(chat.ref).catch(fail("chats"));
    else failed.push("pictures");
  }
  await getStorage().bucket().file(`avatars/${uid}`).delete({ ignoreNotFound: true }).catch(fail("photo"));
  await getStorage().bucket().deleteFiles({ prefix: `exports/${uid}/` }).catch(fail("exports"));
  stopIfUnfinished();

  await db().recursiveDelete(userRef).catch(fail("profile"));
  stopIfUnfinished();
  // Told once it is true, and once only: a later try finds no profile.
  if (me) {
    await notify(me.account.approverIds, { type: "approver_left", ...pushes.gardenClosed(me.profile) });
    await notify(me.account.approveeIds, { type: "approver_left", ...pushes.bumblebeeLeftMeadow(me.profile) });
  }
  await getAuth().deleteUser(uid).catch((e: { code?: string }) => {
    if (e.code !== "auth/user-not-found") fail("sign-in")(e);
  });
  stopIfUnfinished();

  return { ok: true };
});
