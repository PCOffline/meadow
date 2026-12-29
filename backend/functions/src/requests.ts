import { type DocumentData, type DocumentReference, type DocumentSnapshot, FieldValue, type QueryDocumentSnapshot, Timestamp, type Transaction, type UpdateData } from "firebase-admin/firestore";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { logger } from "firebase-functions/v2";
import { inChunks } from "./chunks";
import { chatNotes, errors, pushes } from "./copy";
import { chats, consumeRates, db, inboxRef, loadPerson, notify, parse, postToChat, requests, requireAuth, users } from "./db";
import { chatIdFor, formatMinutes, type RequestType, type RestReason, storedAppName, summarize } from "./format";
import { BREAK_AFTER_MAX, BREAK_AFTER_MIN, BREAK_MAX, BREAK_MIN, type Cap, CapsSchema, type DayMinutes, DayMinutesSchema, isLimitStricter, normalize, normalizeCaps, normalizeDayMinutes, type Schedule, ScheduleSchema } from "./schedule";
import { ApplySuggestionInput, CreateRequestInput, DecideRequestInput, LimitCardSchema, RequestIdInput, SaveLimitInput } from "./schemas";

const MAX_PENDING = 10;
const REQUESTS_PER_HOUR = 10;
/** Asking about the same app again and again: at most this many an hour, whatever the answers. */
const REQUESTS_PER_APP_PER_HOUR = 3;
const HOUR_MS = 60 * 60_000;
/** An unanswered request stops counting after this long: the moment it was about has passed. */
export const REQUEST_TTL_MS = 30 * 60_000;

export type RequestStatus = "pending" | "approved" | "denied" | "cancelled" | "expired";

/**
 * The full request, readable only by the person who asked. It names every Bumblebee asked;
 * each Bumblebee gets their own inbox copy without that list, so they never learn who else
 * looks after the same person.
 */
export interface RequestDoc {
  requesterId: string;
  requesterName: string;
  type: RequestType;
  packageName: string | null;
  appName: string | null;
  minutes: number;
  dailyMinutes: number;
  weeklyMinutes: number;
  schedule: Schedule | null;
  /** Days with their own daily limit, and caps within hours; missing on older requests. */
  dayMinutes?: DayMinutes | null;
  caps?: Cap[] | null;
  /** Breaks (#215): missing on older requests. */
  breakAfterMinutes?: number | null;
  breakMinutes?: number | null;
  /**
   * A change's limit as it was when asked, so a Bumblebee sees what changes. Null for other
   * kinds of request; missing on older ones.
   */
  previous?: LimitShape | null;
  message: string;
  status: RequestStatus;
  approverIds: string[];
  /** Who answered. Missing until then, and once that Bumblebee has left Meadow. */
  decidedBy?: string;
  dayKey: string;
  /** Time already spent on the app today, and how much today allows, as the phone saw it. */
  usedMinutes: number | null;
  allowedMinutes: number | null;
  /**
   * For extra time (#254): why the app rests, the reason that ends last first. A yes raises only
   * these limits. Null for other requests and older ones, whose yes raises each limit.
   */
  reasons?: RestReason[] | null;
  /** For extra time in a cap: the cap's hours, in minutes of the day. Null otherwise. */
  capFrom?: number | null;
  capTo?: number | null;
  /**
   * For a time to come: the day it starts on and from which minute, on the asker's clock, the
   * moment that is (epoch millis), and the most use in it (null for all of it). It lasts [minutes],
   * and its breaks are the ones above. Null for other requests, and missing on older ones.
   */
  openDay?: string | null;
  openFrom?: number | null;
  startsAt?: number | null;
  totalMinutes?: number | null;
}

/** The reasons and cap hours a request for extra time keeps: each reason once, and a cap's hours only with a cap. */
export function askedReasons(input: { reasons?: RestReason[] | null; capFrom?: number | null; capTo?: number | null }) {
  const reasons = input.reasons ? [...new Set(input.reasons)] : null;
  const cap = reasons?.includes("cap") === true && input.capFrom != null && input.capTo != null && input.capTo > input.capFrom;
  return { reasons, capFrom: cap ? input.capFrom ?? null : null, capTo: cap ? input.capTo ?? null : null };
}

/**
 * Whether a pending request has outlived [REQUEST_TTL_MS]. One still being written isn't. One for a
 * time to come ([startsAt]) waits until that time starts instead.
 */
export function isStale(createdAt: Timestamp | undefined | null, now: number, startsAt?: number | null): boolean {
  if (startsAt != null) return now >= startsAt;
  return createdAt != null && now - createdAt.toMillis() >= REQUEST_TTL_MS;
}

/** The rate-limit key for requests about one app. Field paths can't hold dots. */
export function appRateKey(packageName: string | null): string {
  return `request:${(packageName ?? "none").replace(/[^A-Za-z0-9_]/g, "_")}`;
}

/** The phone's local date is within a day of the server's UTC date, whatever its time zone. */
export function isAroundToday(dayKey: string, now: number): boolean {
  const day = Date.parse(`${dayKey}T00:00:00Z`);
  const today = Math.floor(now / 86_400_000) * 86_400_000;
  return Number.isFinite(day) && Math.abs(day - today) <= 86_400_000;
}

/** How far ahead a time to come can start. */
const OPEN_AHEAD_DAYS = 7;
const DAY_MS = 24 * HOUR_MS;

/** A time to come, in minutes of its asker's clock since 1970: two of them can be compared. */
function openSpan(openDay: string, openFrom: number, minutes: number): { from: number; to: number } {
  const from = Date.parse(`${openDay}T00:00:00Z`) / 60_000 + openFrom;
  return { from, to: from + minutes };
}

/**
 * Why a time to come can't be asked for, or null: it has started, it starts too far ahead, or its
 * day and minute aren't the moment that `startsAt` says in any time zone.
 */
export function openProblem(r: { openDay: string; openFrom: number; startsAt: number }, now: number): string | null {
  const ahead = openSpan(r.openDay, r.openFrom, 0).from * 60_000 - r.startsAt;
  if (!(ahead >= -12 * HOUR_MS && ahead <= 14 * HOUR_MS)) return errors.badDate;
  if (r.startsAt <= now) return errors.openTooSoon;
  // An hour more, for a week in which the clocks change.
  return r.startsAt - now > OPEN_AHEAD_DAYS * DAY_MS + HOUR_MS ? errors.openTooFar : null;
}

/** Whether one of these grants already opens the app in a part of the time asked for. */
export function opensThen(grants: DocumentData[], r: { openDay: string; openFrom: number; minutes: number }): boolean {
  const asked = openSpan(r.openDay, r.openFrom, r.minutes);
  return grants.some((g) => {
    if (typeof g.openDay !== "string") return false;
    const open = openSpan(g.openDay, g.openFrom, g.openMinutes);
    return open.from < asked.to && asked.from < open.to;
  });
}

/** Who to ask: the chosen ones, which must all be the asker's Bumblebees, or all of them. */
export function pickApprovers(all: string[], chosen: string[] | null | undefined): string[] {
  if (!chosen) return [...all];
  const unique = [...new Set(chosen)];
  if (unique.some((uid) => !all.includes(uid))) throw new HttpsError("permission-denied", errors.notYourBumblebees);
  return unique;
}

/** What one Bumblebee's inbox holds about a request. */
function inboxCopy(id: string, r: RequestDoc, requesterFlower: string) {
  return {
    requestId: id,
    requesterId: r.requesterId,
    requesterName: r.requesterName,
    requesterFlower,
    type: r.type,
    packageName: r.packageName,
    appName: r.appName,
    minutes: r.minutes,
    dailyMinutes: r.dailyMinutes,
    weeklyMinutes: r.weeklyMinutes,
    schedule: r.schedule,
    dayMinutes: r.dayMinutes ?? null,
    caps: r.caps ?? null,
    breakAfterMinutes: r.breakAfterMinutes ?? null,
    breakMinutes: r.breakMinutes ?? null,
    previous: r.previous ?? null,
    message: r.message,
    status: r.status,
    dayKey: r.dayKey,
    usedMinutes: r.usedMinutes,
    allowedMinutes: r.allowedMinutes,
    reasons: r.reasons ?? null,
    capFrom: r.capFrom ?? null,
    capTo: r.capTo ?? null,
    openDay: r.openDay ?? null,
    openFrom: r.openFrom ?? null,
    startsAt: r.startsAt ?? null,
    totalMinutes: r.totalMinutes ?? null,
    myDecision: null,
    createdAt: FieldValue.serverTimestamp(),
  };
}

type Writer = { update(ref: DocumentReference, data: UpdateData<DocumentData>): unknown };

/**
 * Brings Bumblebees' inbox copies in line with the request; `decider` sees their own answer.
 * Pass only copies that exist: requests from before inboxes have none.
 */
export function updateInboxes(
  writer: Writer,
  id: string,
  approverIds: string[],
  status: RequestStatus,
  decider?: { uid: string; approve: boolean; grantedMinutes: number },
): void {
  for (const beeUid of approverIds) {
    const mine = decider?.uid === beeUid;
    writer.update(inboxRef(beeUid, id), {
      status,
      decidedAt: FieldValue.serverTimestamp(),
      // Others only learn that it was answered, never by whom.
      answeredByMe: mine,
      ...(mine ? { myDecision: decider.approve ? "yes" : "no", grantedMinutes: decider.grantedMinutes } : {}),
    });
  }
}

/** The Bumblebees among `approverIds` who hold an inbox copy of the request. */
export async function existingInboxes(tx: Transaction, requestId: string, approverIds: string[]): Promise<string[]> {
  if (approverIds.length === 0) return [];
  const snaps = await tx.getAll(...approverIds.map((b) => inboxRef(b, requestId)));
  return approverIds.filter((_, i) => snaps[i]?.exists === true);
}

export const createRequest = onCall(async (call) => {
  const uid = requireAuth(call);
  const input = parse(CreateRequestInput, call.data);
  if (!isAroundToday(input.dayKey, Date.now())) throw new HttpsError("invalid-argument", errors.badDate);
  const later = input.type === "open_later" ? input : null;
  const problem = later && openProblem(later, Date.now());
  if (problem) throw new HttpsError("invalid-argument", problem);
  const ref = requests().doc();

  const { doc, me } = await db().runTransaction(async (tx) => {
    const me = await loadPerson(uid, tx);
    if (me.account.approverIds.length === 0) throw new HttpsError("failed-precondition", errors.noBumblebees);
    const approverIds = pickApprovers(me.account.approverIds, input.approverIds);
    const commitRate = await consumeRates(tx, uid, [
      { key: "request", max: REQUESTS_PER_HOUR, windowMs: HOUR_MS },
      { key: appRateKey(input.packageName), max: REQUESTS_PER_APP_PER_HOUR, windowMs: HOUR_MS },
    ]);
    const limit = await tx.get(users().doc(uid).collection("limits").doc(input.packageName));
    if (!limit.exists) throw new HttpsError("failed-precondition", errors.noLimit);
    // Read in the same transaction as the rate counter, so a double tap can't slip in twice.
    const now = Date.now();
    const pending = (await tx.get(requests().where("requesterId", "==", uid).where("status", "==", "pending")))
      .docs.filter((d) => !isStale(d.get("createdAt"), now, d.get("startsAt")));
    if (pending.length >= MAX_PENDING) throw new HttpsError("resource-exhausted", errors.tooManyRequests);
    // One open question per app at a time, whatever kind. One for a time to come can wait for days,
    // so it counts on its own: it doesn't stop a question for now.
    if (pending.some((d) => (d.get("packageName") ?? null) === input.packageName && (d.get("type") === "open_later") === (later != null))) {
      throw new HttpsError("already-exists", errors.duplicateRequest);
    }
    if (later) {
      const grants = await tx.get(users().doc(uid).collection("grants").where("packageName", "==", later.packageName));
      if (opensThen(grants.docs.map((d) => d.data()), later)) throw new HttpsError("failed-precondition", errors.openAlready);
    }
    const breaks = input.type === "change_limit" || input.type === "open_later" ? input : null;

    const doc: RequestDoc = {
      requesterId: uid,
      requesterName: me.profile.displayName,
      type: input.type,
      packageName: input.packageName,
      // Bumblebees decide by this name, so it comes from the limit, never from the phone's say-so.
      appName: storedAppName(limit, input.packageName),
      minutes: input.type === "extra_time" || input.type === "open_later" ? input.minutes : 0,
      dailyMinutes: input.type === "change_limit" ? input.dailyMinutes : 0,
      weeklyMinutes: input.type === "change_limit" ? input.weeklyMinutes : 0,
      schedule: input.type === "change_limit" ? normalize(input.schedule) : null,
      dayMinutes: input.type === "change_limit" ? normalizeDayMinutes(input.dayMinutes) : null,
      caps: input.type === "change_limit" ? normalizeCaps(input.caps) : null,
      breakAfterMinutes: breaks?.breakAfterMinutes ?? null,
      breakMinutes: breaks?.breakMinutes ?? null,
      previous: input.type === "change_limit" ? previousLimit(limit.data() ?? {}) : null,
      message: input.message,
      status: "pending",
      approverIds,
      dayKey: input.dayKey,
      usedMinutes: input.usedMinutes ?? null,
      allowedMinutes: input.allowedMinutes ?? null,
      ...(input.type === "extra_time" ? askedReasons(input) : { reasons: null, capFrom: null, capTo: null }),
      openDay: later?.openDay ?? null,
      openFrom: later?.openFrom ?? null,
      startsAt: later?.startsAt ?? null,
      totalMinutes: later?.totalMinutes ?? null,
    };
    commitRate();
    tx.set(ref, { ...doc, createdAt: FieldValue.serverTimestamp() });
    for (const beeUid of approverIds) tx.set(inboxRef(beeUid, ref.id), inboxCopy(ref.id, doc, me.profile.flower));
    return { doc, me };
  });

  const summary = summarize(doc);
  await Promise.all(
    doc.approverIds.map((beeUid) =>
      postToChat(chatIdFor(uid, beeUid), { senderId: uid, kind: "request", text: chatNotes.request(me.profile, summary, usageLine(doc)), requestId: ref.id }),
    ),
  );
  await notify(doc.approverIds, {
    type: "request_new",
    requestId: ref.id,
    ...pushes.request(me.profile, summary, doc.message, usageLine(doc)),
  }, Math.max(0, later ? later.startsAt - Date.now() : REQUEST_TTL_MS));
  return { requestId: ref.id };
});

/** "Used 45m of 1h today", for the Bumblebee deciding. Null when the phone didn't say. */
export function usageLine(r: Pick<RequestDoc, "usedMinutes" | "allowedMinutes">): string | null {
  if (r.usedMinutes == null) return null;
  return r.allowedMinutes != null && r.allowedMinutes > 0
    ? `Used ${formatMinutes(r.usedMinutes)} of ${formatMinutes(r.allowedMinutes)} today.`
    : `Used ${formatMinutes(r.usedMinutes)} today.`;
}

/**
 * Settles pending requests that outlived [REQUEST_TTL_MS], for the asker and every Bumblebee.
 * Decisions on them are refused anyway; this keeps everyone's lists honest.
 */
export async function expireStaleRequests(now: number): Promise<number> {
  const old = requests()
    .where("status", "==", "pending")
    .where("createdAt", "<", Timestamp.fromMillis(now - REQUEST_TTL_MS))
    .orderBy("createdAt")
    .limit(400);
  // One for a time to come is old enough here, but waits until that time starts. Those that wait
  // stay in the list, so read on past them.
  const due: QueryDocumentSnapshot[] = [];
  let page = await old.get();
  while (!page.empty) {
    due.push(...page.docs.filter((d) => isStale(d.get("createdAt"), now, d.get("startsAt"))));
    if (page.size < 400) break;
    page = await old.startAfter(page.docs[page.size - 1]).get();
  }
  // Each request settles in its own transaction, touching only its own documents.
  await inChunks(due, (d) =>
    db().runTransaction(async (tx) => {
      const snap = await tx.get(d.ref);
      if (snap.get("status") !== "pending" || !isStale(snap.get("createdAt"), now, snap.get("startsAt"))) return;
      const inboxes = await existingInboxes(tx, d.id, (snap.get("approverIds") as string[] | undefined) ?? []);
      tx.update(d.ref, { status: "expired", decidedAt: FieldValue.serverTimestamp() });
      updateInboxes(tx, d.id, inboxes, "expired");
    }).catch((e) => logger.warn("Could not expire request", { id: d.id, error: String(e) })));
  return due.length;
}

/** An open question, and which of the Bumblebees asked hold a copy of it. */
export interface OpenQuestion {
  ref: DocumentReference;
  approverIds: string[];
  inboxes: string[];
}

/** The questions of `ownerUid` that wait for an answer from `beeUid`. */
export async function openQuestionsTo(tx: Transaction, ownerUid: string, beeUid: string): Promise<OpenQuestion[]> {
  const open = (await tx.get(requests().where("requesterId", "==", ownerUid).where("status", "==", "pending"))).docs
    .map((d) => ({ ref: d.ref, approverIds: (d.get("approverIds") as string[] | undefined) ?? [] }))
    .filter((q) => q.approverIds.includes(beeUid));
  return Promise.all(open.map(async (q) => ({ ...q, inboxes: await existingInboxes(tx, q.ref.id, q.approverIds) })));
}

/**
 * Takes a Bumblebee who left off the questions that wait for them. A question that nobody else
 * can answer expires, so that its asker can ask someone else at once.
 */
export function withdrawBumblebee(tx: Transaction, questions: OpenQuestion[], beeUid: string): void {
  for (const { ref, approverIds, inboxes } of questions) {
    const last = approverIds.every((id) => id === beeUid);
    tx.update(ref, { approverIds: FieldValue.arrayRemove(beeUid), ...(last ? { status: "expired", decidedAt: FieldValue.serverTimestamp() } : {}) });
    updateInboxes(tx, ref.id, inboxes.filter((id) => id === beeUid), "expired");
  }
}

/** The limit a change or removal request is about. Such requests always name an app. */
function limitOf(requesterRef: DocumentReference, r: RequestDoc): DocumentReference {
  if (r.packageName == null) throw new Error(`A ${r.type} request has no app`);
  return requesterRef.collection("limits").doc(r.packageName);
}

/** The most use in a time to come of [minutes]: a total that no longer fits in it holds nothing back. */
function totalWithin(r: RequestDoc, minutes: number): number | null {
  return r.totalMinutes != null && r.totalMinutes < minutes ? r.totalMinutes : null;
}

/** Applies an approved request. Runs inside the decision transaction. */
function applyApproval(tx: Transaction, requestId: string, r: RequestDoc, deciderUid: string, grantedMinutes: number): void {
  const requesterRef = users().doc(r.requesterId);
  switch (r.type) {
    case "open_later":
      tx.set(requesterRef.collection("grants").doc(requestId), {
        packageName: r.packageName,
        // No extra minutes: a version of the app that doesn't know times to come adds none.
        minutes: 0,
        // The day it starts on, so that the phone still reads it that day.
        dayKey: r.openDay,
        openDay: r.openDay,
        openFrom: r.openFrom,
        openMinutes: grantedMinutes,
        totalMinutes: totalWithin(r, grantedMinutes),
        breakAfterMinutes: r.breakAfterMinutes ?? null,
        breakMinutes: r.breakMinutes ?? null,
        requestId,
        grantedBy: deciderUid,
        createdAt: FieldValue.serverTimestamp(),
      });
      break;
    case "extra_time":
      tx.set(requesterRef.collection("grants").doc(requestId), {
        packageName: r.packageName,
        minutes: grantedMinutes,
        dayKey: r.dayKey,
        // The limits this yes raises (#254); none on older requests, whose yes raises each.
        reasons: r.reasons ?? null,
        capFrom: r.capFrom ?? null,
        capTo: r.capTo ?? null,
        requestId,
        grantedBy: deciderUid,
        createdAt: FieldValue.serverTimestamp(),
      });
      break;
    case "change_limit":
      tx.set(
        limitOf(requesterRef, r),
        {
          packageName: r.packageName,
          appName: r.appName,
          dailyMinutes: r.dailyMinutes,
          weeklyMinutes: r.weeklyMinutes,
          schedule: r.schedule ?? FieldValue.delete(),
          dayMinutes: r.dayMinutes ?? FieldValue.delete(),
          caps: r.caps ?? FieldValue.delete(),
          breakAfterMinutes: r.breakAfterMinutes ?? FieldValue.delete(),
          breakMinutes: r.breakMinutes ?? FieldValue.delete(),
          updatedAt: FieldValue.serverTimestamp(),
        },
        { merge: true },
      );
      break;
    case "remove_limit":
      tx.delete(limitOf(requesterRef, r));
      break;
    case "disable_strict_mode":
      // Old requests only: strict mode now turns off without asking.
      break;
  }
}

export const decideRequest = onCall(async (call) => {
  const uid = requireAuth(call);
  const { requestId, approve, note, minutes } = parse(DecideRequestInput, call.data);
  const requestRef = requests().doc(requestId);

  const result = await db().runTransaction(async (tx) => {
    const snap = await tx.get(requestRef);
    if (!snap.exists) throw new HttpsError("not-found", errors.requestGone);
    const r = snap.data() as RequestDoc;
    if (r.requesterId === uid) throw new HttpsError("permission-denied", errors.ownRequest);
    if (!r.approverIds.includes(uid)) throw new HttpsError("permission-denied", errors.notYourRequest);
    // The same answer again: its first reply was lost on the way, so this one says it worked.
    if (r.decidedBy === uid && r.status === (approve ? "approved" : "denied")) return "again" as const;
    // The first answer settles it for everyone asked.
    if (r.status !== "pending") throw new HttpsError("failed-precondition", errors.requestAnswered);

    const [requester, deciderPerson, inboxes] = await Promise.all([
      loadPerson(r.requesterId, tx), loadPerson(uid, tx), existingInboxes(tx, requestId, r.approverIds),
    ]);
    // Too late to answer: settle it as expired now rather than waiting for the sweep.
    if (isStale(snap.get("createdAt"), Date.now(), r.startsAt)) {
      tx.update(requestRef, { status: "expired", decidedAt: FieldValue.serverTimestamp() });
      updateInboxes(tx, requestId, inboxes, "expired");
      return null;
    }
    // Bumblebees who were removed or stepped down since the request was made can't answer it.
    if (!requester.account.approverIds.includes(uid)) throw new HttpsError("permission-denied", errors.noLongerBumblebee);
    const decider = deciderPerson.profile;

    // Extra time and a time to come can be given for less than asked.
    const timed = r.type === "extra_time" || r.type === "open_later";
    const granted = approve && timed && minutes ? Math.min(minutes, r.minutes) : r.minutes;
    const totalMinutes = r.type === "open_later" ? totalWithin(r, granted) : null;
    const status = approve ? "approved" : "denied";
    if (approve) applyApproval(tx, requestId, r, uid, granted);
    tx.update(requestRef, {
      status,
      decidedBy: uid,
      decidedByName: decider.displayName,
      decisionNote: note,
      decidedAt: FieldValue.serverTimestamp(),
      ...(timed && approve ? { minutes: granted, totalMinutes } : {}),
    });
    updateInboxes(tx, requestId, inboxes, status, { uid, approve, grantedMinutes: approve ? granted : 0 });
    return { r: { ...r, minutes: granted, totalMinutes }, decider };
  });
  if (!result) throw new HttpsError("failed-precondition", errors.requestExpired);
  if (result === "again") return { ok: true };
  const { r, decider } = result;

  const summary = summarize(r);
  await postToChat(chatIdFor(uid, r.requesterId), {
    senderId: uid,
    kind: "system",
    text: approve ? chatNotes.yes(decider, summary) : chatNotes.notToday(decider, summary),
  });
  await notify([r.requesterId], { type: "request_decided", requestId, ...pushes.decided(decider, approve, summary, note) });
  return { ok: true };
});

export const cancelRequest = onCall(async (call) => {
  const uid = requireAuth(call);
  const { requestId } = parse(RequestIdInput, call.data);
  const requestRef = requests().doc(requestId);
  await db().runTransaction(async (tx) => {
    const snap = await tx.get(requestRef);
    if (!snap.exists || snap.get("requesterId") !== uid) throw new HttpsError("not-found", errors.requestGone);
    if (snap.get("status") !== "pending") return;
    const inboxes = await existingInboxes(tx, requestId, (snap.get("approverIds") as string[] | undefined) ?? []);
    tx.update(requestRef, { status: "cancelled", decidedAt: FieldValue.serverTimestamp() });
    updateInboxes(tx, requestId, inboxes, "cancelled");
  });
  return { ok: true };
});

/**
 * Saves a limit whose allowed hours, own days or caps changed while the person has Bumblebees.
 * Phones write other limit changes themselves, but rules can't compare these, so this checks the
 * change only makes things stricter. Anything looser needs a request.
 */
export const saveLimit = onCall(async (call) => {
  const uid = requireAuth(call);
  const input = parse(SaveLimitInput, call.data);
  const ref = users().doc(uid).collection("limits").doc(input.packageName);
  await db().runTransaction(async (tx) => {
    const snap = await tx.get(ref);
    const old = snap.data();
    if (old && !isLimitStricter(storedLimit(old), shapeOf(input))) {
      const me = await loadPerson(uid, tx);
      if (me.account.approverIds.length > 0) throw new HttpsError("failed-precondition", errors.needsAYes);
    }
    writeLimit(tx, ref, snap, input);
  });
  return { ok: true };
});

type LimitInput = {
  packageName: string;
  appName?: string | null;
  dailyMinutes: number;
  weeklyMinutes: number;
  schedule?: unknown;
  dayMinutes?: unknown;
  caps?: unknown;
  breakAfterMinutes?: number | null;
  breakMinutes?: number | null;
};

/** [input] as `isLimitStricter` compares it. */
function shapeOf(input: LimitInput) {
  return {
    dailyMinutes: input.dailyMinutes,
    weeklyMinutes: input.weeklyMinutes,
    schedule: normalize(input.schedule as Schedule | null | undefined),
    dayMinutes: normalizeDayMinutes(input.dayMinutes as DayMinutes | null | undefined),
    caps: normalizeCaps(input.caps as Cap[] | null | undefined),
    breakAfterMinutes: input.breakAfterMinutes ?? null,
    breakMinutes: input.breakMinutes ?? null,
  };
}

/** A stored limit, read as the phone reads it: anything malformed holds nothing back. */
function storedLimit(old: DocumentData) {
  return {
    dailyMinutes: old.dailyMinutes ?? 0,
    weeklyMinutes: old.weeklyMinutes ?? 0,
    schedule: old.schedule ?? null,
    dayMinutes: DayMinutesSchema.safeParse(old.dayMinutes).data ?? null,
    caps: CapsSchema.safeParse(old.caps).data ?? null,
    ...storedBreaks(old),
  };
}

/** A stored limit's breaks, both or neither, as the phone reads them: anything malformed is none. */
function storedBreaks(old: DocumentData): { breakAfterMinutes: number | null; breakMinutes: number | null } {
  const after = old.breakAfterMinutes;
  const rest = old.breakMinutes;
  const ok = Number.isInteger(after) && after >= BREAK_AFTER_MIN && after <= BREAK_AFTER_MAX
    && Number.isInteger(rest) && rest >= BREAK_MIN && rest <= BREAK_MAX;
  return ok ? { breakAfterMinutes: after, breakMinutes: rest } : { breakAfterMinutes: null, breakMinutes: null };
}

/** Everything a limit holds back, as a request stores it. */
export type LimitShape = {
  dailyMinutes: number;
  weeklyMinutes: number;
  schedule: Schedule | null;
  dayMinutes: DayMinutes | null;
  caps: Cap[] | null;
  breakAfterMinutes: number | null;
  breakMinutes: number | null;
};

/**
 * A stored limit as a request keeps it, to show what a change changes. Anything malformed is
 * left out, as the phone reads it.
 */
export function previousLimit(old: DocumentData): LimitShape {
  const stored = storedLimit(old);
  return {
    dailyMinutes: typeof stored.dailyMinutes === "number" ? stored.dailyMinutes : 0,
    weeklyMinutes: typeof stored.weeklyMinutes === "number" ? stored.weeklyMinutes : 0,
    schedule: normalize(ScheduleSchema.safeParse(stored.schedule).data ?? null),
    dayMinutes: normalizeDayMinutes(stored.dayMinutes),
    caps: normalizeCaps(stored.caps),
    breakAfterMinutes: stored.breakAfterMinutes,
    breakMinutes: stored.breakMinutes,
  };
}

/** Writes [input] as the limit at [ref] (read as [snap]), in [tx]. */
function writeLimit(tx: Transaction, ref: DocumentReference, snap: DocumentSnapshot, input: LimitInput) {
  const shape = shapeOf(input);
  tx.set(ref, {
    packageName: input.packageName,
    // A limit keeps the name it was planted under; only a new one takes the phone's.
    appName: snap.exists ? storedAppName(snap, input.packageName) : input.appName || input.packageName,
    dailyMinutes: shape.dailyMinutes,
    weeklyMinutes: shape.weeklyMinutes,
    schedule: shape.schedule ?? FieldValue.delete(),
    dayMinutes: shape.dayMinutes ?? FieldValue.delete(),
    caps: shape.caps ?? FieldValue.delete(),
    breakAfterMinutes: shape.breakAfterMinutes ?? FieldValue.delete(),
    breakMinutes: shape.breakMinutes ?? FieldValue.delete(),
    updatedAt: FieldValue.serverTimestamp(),
    ...(snap.exists ? {} : { createdAt: FieldValue.serverTimestamp() }),
  }, { merge: true });
}

/** A suggestion can be applied for this long after it was sent: it is about the limit as it was then. */
export const SUGGESTION_TTL_MS = 7 * 24 * 60 * 60_000;

/**
 * Applies a limit one of the caller's Bumblebees suggested in their chat, as it was sent. The
 * Bumblebee's suggestion is the approval a change needs, so it applies even when looser. Like an
 * approval, it applies once, and only for [SUGGESTION_TTL_MS] after it was sent. Open questions
 * to change or remove the same limit are withdrawn, as what was applied settles them. Any other
 * suggestion goes through the phone's usual save, with the usual rules.
 */
export const applyLimitSuggestion = onCall(async (call) => {
  const uid = requireAuth(call);
  const input = parse(ApplySuggestionInput, call.data);
  const chatRef = chats().doc(input.chatId);
  const messageRef = chatRef.collection("messages").doc(input.messageId);
  const appliedRef = users().doc(uid).collection("appliedSuggestions").doc(`${input.chatId}_${input.messageId}`);
  await db().runTransaction(async (tx) => {
    const [chat, message, applied] = await Promise.all([tx.get(chatRef), tx.get(messageRef), tx.get(appliedRef)]);
    const participants = (chat.get("participants") as string[] | undefined) ?? [];
    const sender = message.get("senderId");
    const ok = chat.exists && message.exists && chat.get("closed") !== true && participants.includes(uid)
      && message.get("kind") === "limit" && message.get("mode") === "suggested"
      && typeof sender === "string" && sender !== uid && participants.includes(sender);
    if (!ok) throw new HttpsError("failed-precondition", errors.notASuggestion);
    if (applied.exists) throw new HttpsError("failed-precondition", errors.suggestionUsed);
    const sentAt = (message.get("createdAt") as Timestamp | undefined)?.toMillis() ?? 0;
    if (Date.now() - sentAt > SUGGESTION_TTL_MS) throw new HttpsError("failed-precondition", errors.suggestionOld);
    const limit = LimitCardSchema.safeParse(message.get("limit"));
    if (!limit.success) throw new HttpsError("failed-precondition", errors.notASuggestion);
    const me = await loadPerson(uid, tx);
    if (!me.account.approverIds.includes(sender)) throw new HttpsError("permission-denied", errors.notYourBumblebee);
    const ref = users().doc(uid).collection("limits").doc(limit.data.packageName);
    const snap = await tx.get(ref);
    // Other questions about this app's limit are settled by what was applied, so they're withdrawn.
    const open = (await tx.get(requests().where("requesterId", "==", uid).where("status", "==", "pending"))).docs
      .filter((d) => d.get("packageName") === limit.data.packageName && (d.get("type") === "change_limit" || d.get("type") === "remove_limit"));
    const inboxes = await Promise.all(open.map((d) => existingInboxes(tx, d.id, (d.get("approverIds") as string[] | undefined) ?? [])));
    writeLimit(tx, ref, snap, limit.data);
    open.forEach((d, i) => {
      tx.update(d.ref, { status: "cancelled", decidedAt: FieldValue.serverTimestamp() });
      updateInboxes(tx, d.id, inboxes[i] ?? [], "cancelled");
    });
    tx.set(appliedRef, { chatId: input.chatId, messageId: input.messageId, by: sender, at: FieldValue.serverTimestamp() });
  });
  return { ok: true };
});
