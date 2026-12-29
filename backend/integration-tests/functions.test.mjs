// Cloud Functions integration tests: real callables and triggers on the Auth, Firestore,
// Functions and Storage emulators. Run with `npm run test:integration`.
//
// Pushes can't be delivered in the emulator, so `notify()` also records each one in
// `_testOutbox`, with the exact data sent in `sent`. That lets these tests check exactly who
// was told what, and that nobody else was.
import { after, before, describe, test } from "node:test";
import assert from "node:assert/strict";
import { initializeApp, deleteApp } from "firebase/app";
import { connectAuthEmulator, createUserWithEmailAndPassword, getAuth, signInAnonymously, signInWithEmailAndPassword } from "firebase/auth";
import { connectFunctionsEmulator, getFunctions, httpsCallable } from "firebase/functions";
import { arrayUnion, collection, deleteDoc, doc, getDoc, getDocs, query, setDoc, updateDoc, addDoc, serverTimestamp, Timestamp, where } from "firebase/firestore";
import { getBytes, getDownloadURL, ref as storageRef, uploadBytes } from "firebase/storage";
import { initializeTestEnvironment } from "@firebase/rules-unit-testing";
import { readFileSync } from "node:fs";

const PROJECT = "demo-meadow";
// The emulator serves the functions in the region set in functions/.env.
const REGION = readFileSync(new URL("../functions/.env", import.meta.url), "utf8").match(/^MEADOW_REGION=(.+)$/m)?.[1].trim();
if (!REGION) throw new Error("Set MEADOW_REGION in backend/functions/.env");
const apps = [];
let env;
let counter = 0;

before(async () => {
  env = await initializeTestEnvironment({ projectId: PROJECT });
});

after(async () => {
  await Promise.all(apps.map((a) => deleteApp(a)));
  await env.cleanup();
});

/** Reads and writes with security rules off, like the Admin SDK would. */
async function admin(fn) {
  // withSecurityRulesDisabled resolves to nothing, so the result is carried out by hand.
  let result;
  await env.withSecurityRulesDisabled(async (ctx) => {
    result = await fn(ctx.firestore());
  });
  return result;
}
const read = (path) => admin(async (db) => (await getDoc(doc(db, path))).data());
const friendCodeOf = async (p) => (await read(`users/${p.uid}/private/account`)).friendCode;
/**
 * Reads a Storage file with rules off. The Functions emulator's default bucket depends on the
 * firebase-tools version, so both default bucket names are tried.
 */
async function readFile(path) {
  let text;
  let lastError;
  await env.withSecurityRulesDisabled(async (ctx) => {
    for (const bucket of [`${PROJECT}.appspot.com`, `${PROJECT}.firebasestorage.app`]) {
      try {
        text = new TextDecoder().decode(await getBytes(storageRef(ctx.storage(`gs://${bucket}`), path)));
        return;
      } catch (e) {
        lastError = e;
      }
    }
  });
  if (text === undefined) throw lastError;
  return text;
}

const BUCKETS = [`${PROJECT}.appspot.com`, `${PROJECT}.firebasestorage.app`];

/**
 * Gives `uid` a profile photo, as the app does: uploaded to avatars/{uid}, with its download
 * link on the profile. Uploaded to both possible default buckets (see readFile); returns each
 * bucket's download token.
 */
async function uploadPhoto(uid) {
  const tokens = {};
  await env.withSecurityRulesDisabled(async (ctx) => {
    for (const bucket of BUCKETS) {
      const ref = storageRef(ctx.storage(`gs://${bucket}`), `avatars/${uid}`);
      await uploadBytes(ref, new Uint8Array([137, 80, 78, 71]), { contentType: "image/png" });
      const url = await getDownloadURL(ref);
      tokens[bucket] = new URL(url).searchParams.get("token");
      if (bucket === BUCKETS[0]) await updateDoc(doc(ctx.firestore(), `users/${uid}`), { photoUrl: `${url}#v=1` });
    }
  });
  return tokens;
}

/**
 * Every download token of `uid`'s photo, per bucket. Read straight from the Storage emulator,
 * since the SDK only ever shows the first one.
 */
async function photoTokens(uid) {
  const tokens = {};
  for (const bucket of BUCKETS) {
    const res = await fetch(`http://127.0.0.1:9199/v0/b/${bucket}/o/${encodeURIComponent(`avatars/${uid}`)}`, {
      headers: { Authorization: "Bearer owner" },
    });
    tokens[bucket] = res.ok ? String((await res.json()).downloadTokens ?? "").split(",") : [];
  }
  return tokens;
}

const tokenIn = (url) => new URL(url).searchParams.get("token");

/** A signed-in person with their own app instance, able to call functions. */
async function person(name, { anonymous = false, profile = true, flower = "🌼" } = {}) {
  const app = initializeApp({ projectId: PROJECT, apiKey: "fake-api-key" }, `${name}-${++counter}`);
  apps.push(app);
  const auth = getAuth(app);
  connectAuthEmulator(auth, "http://127.0.0.1:9099", { disableWarnings: true });
  const functions = getFunctions(app, REGION);
  connectFunctionsEmulator(functions, "127.0.0.1", 5001);
  const email = `${name.toLowerCase()}-${counter}-${Date.now()}@example.com`;
  const cred = anonymous ? await signInAnonymously(auth) : await createUserWithEmailAndPassword(auth, email, "petals-and-bees");
  const call = async (fn, data = {}) => (await httpsCallable(functions, fn)(data)).data;
  const me = { name, uid: cred.user.uid, email, auth, call };
  if (profile) await call("createProfile", { displayName: name, flower, termsVersion: 1 });
  return me;
}

/** Makes `bee` a Bumblebee of `owner` through a real invite link. */
async function link(owner, bee) {
  const { token } = await owner.call("createInviteLink");
  await bee.call("acceptInviteLink", { token });
}

/** Every push recorded for `uid`, optionally of one type. */
async function outbox(uid, type) {
  return admin(async (db) => {
    const filters = [where("to", "==", uid)];
    if (type) filters.push(where("type", "==", type));
    return (await getDocs(query(collection(db, "_testOutbox"), ...filters))).docs.map((d) => d.data());
  });
}

/** How many alerts were sent about `uid`, to anyone. */
async function alertsAbout(uid) {
  return admin(async (db) => (await getDocs(query(collection(db, "_testOutbox"), where("type", "==", "alert"), where("uid", "==", uid)))).size);
}

/** Waits for a background trigger to have its effect. */
async function eventually(check, { timeout = 15_000 } = {}) {
  const start = Date.now();
  for (;;) {
    try {
      return await check();
    } catch (e) {
      if (Date.now() - start > timeout) throw e;
      await new Promise((r) => setTimeout(r, 250));
    }
  }
}

async function rejects(promise, code, messagePart) {
  await assert.rejects(promise, (e) => {
    assert.equal(e.code, `functions/${code}`, e.message);
    if (messagePart) assert.match(e.message, messagePart);
    return true;
  });
}

const today = () => new Date().toISOString().slice(0, 10);

/**
 * Calls a function as `uid` with a hand-made sign-in token, to test claims a real sign-in
 * can't produce (such as one from an hour ago). The Functions emulator doesn't check signatures.
 */
async function callAs(fn, uid, { provider = "password", signedInAgoMs = 0 } = {}) {
  const now = Math.floor(Date.now() / 1000);
  const part = (o) => Buffer.from(JSON.stringify(o)).toString("base64url");
  const token = [part({ alg: "none", typ: "JWT" }), part({
    iss: `https://securetoken.google.com/${PROJECT}`, aud: PROJECT, sub: uid, user_id: uid, iat: now, exp: now + 3600,
    auth_time: now - Math.floor(signedInAgoMs / 1000), firebase: { sign_in_provider: provider, identities: {} },
  }), ""].join(".");
  const response = await fetch(`http://127.0.0.1:5001/${PROJECT}/${REGION}/${fn}`, {
    method: "POST",
    headers: { "Content-Type": "application/json", Authorization: `Bearer ${token}` },
    body: JSON.stringify({ data: {} }),
  });
  return { status: response.status, body: await response.json() };
}

describe("profiles", () => {
  test("createProfile writes a name card, a private account and a friend code", async () => {
    const sam = await person("Sam", { flower: "🐝" });
    const profile = await read(`users/${sam.uid}`);
    assert.equal(profile.displayName, "Sam");
    assert.equal(profile.flower, "🐝");
    // The public profile is only a name card.
    assert.deepEqual(Object.keys(profile).toSorted(), ["avatarColor", "bio", "createdAt", "displayName", "flower", "photoUrl"]);

    const account = await read(`users/${sam.uid}/private/account`);
    assert.deepEqual(account.approverIds, []);
    assert.equal(account.acceptedTerms.version, 1);
    assert.equal(account.strictMode, false);
    assert.deepEqual(account.privacy, { shareLimits: false, shareTime: false, shareApps: false, shareProgress: false });
    assert.deepEqual(await read(`friendCodes/${account.friendCode}`), { uid: sam.uid });
    assert.equal((await read(`heartbeats/${sam.uid}`)).staleNotified, false);
  });

  test("createProfile again only renames, keeping the friend code", async () => {
    const sam = await person("Sam");
    const code = await friendCodeOf(sam);
    await sam.call("createProfile", { displayName: "Samantha", flower: "🌷" });
    assert.equal((await read(`users/${sam.uid}`)).displayName, "Samantha");
    assert.equal(await friendCodeOf(sam), code);
  });

  test("names are required and unknown flowers fall back to a daisy", async () => {
    const sam = await person("Sam", { profile: false });
    await rejects(sam.call("createProfile", { displayName: "  " }), "invalid-argument");
    await sam.call("createProfile", { displayName: "Sam", flower: "<script>" });
    assert.equal((await read(`users/${sam.uid}`)).flower, "🌼");
  });

  test("calls without signing in are refused", async () => {
    const app = initializeApp({ projectId: PROJECT, apiKey: "fake-api-key" }, `nobody-${++counter}`);
    apps.push(app);
    const functions = getFunctions(app, REGION);
    connectFunctionsEmulator(functions, "127.0.0.1", 5001);
    await rejects(httpsCallable(functions, "createInviteLink")({}), "unauthenticated");
  });

  test("profile edits reach chat headers through the trigger", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    await admin((db) => updateDoc(doc(db, `users/${sam.uid}`), { displayName: "Sammy", flower: "🦔", avatarColor: "honey" }));
    const chatId = [sam.uid, bee.uid].toSorted().join("_");
    await eventually(async () => {
      const chat = await read(`chats/${chatId}`);
      assert.equal(chat.names[sam.uid], "Sammy");
      assert.equal(chat.avatars[sam.uid].flower, "🦔");
      assert.equal(chat.avatars[sam.uid].color, "honey");
    });
  });

  test("profile edits reach invites still waiting for an answer", async () => {
    const sam = await person("Sam");
    const ana = await person("Ana");
    await sam.call("sendInvite", { friendCode: await friendCodeOf(ana) });
    const [{ inviteId }] = await outbox(ana.uid, "invite");
    await admin((db) => updateDoc(doc(db, `users/${sam.uid}`), { displayName: "Sammy", flower: "🦔" }));
    await admin((db) => updateDoc(doc(db, `users/${ana.uid}`), { displayName: "Anna" }));
    await eventually(async () => {
      const invite = await read(`invites/${inviteId}`);
      assert.equal(invite.fromName, "Sammy");
      assert.equal(invite.fromFlower, "🦔");
      assert.equal(invite.toName, "Anna");
    });
  });
});

describe("invite links", () => {
  test("accepting a link makes a Bumblebee, opens a chat and tells only the owner", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    const { token, url, expiresAt } = await sam.call("createInviteLink");
    assert.match(token, /^[A-Za-z0-9]{16}$/);
    assert.ok(url.endsWith(`/i/${token}`));
    assert.ok(expiresAt > Date.now() + 6 * 24 * 3600_000);

    assert.deepEqual(await bee.call("previewInviteLink", { token }), { ownerName: "Sam", ownerFlower: "🌼", status: "ok" });
    assert.equal((await sam.call("previewInviteLink", { token })).status, "own");

    assert.deepEqual(await bee.call("acceptInviteLink", { token }), { ownerName: "Sam" });
    assert.deepEqual((await read(`users/${sam.uid}/private/account`)).approverIds, [bee.uid]);
    assert.deepEqual((await read(`users/${bee.uid}/private/account`)).approveeIds, [sam.uid]);
    const chat = await read(`chats/${[sam.uid, bee.uid].toSorted().join("_")}`);
    assert.deepEqual(chat.participants.toSorted(), [sam.uid, bee.uid].toSorted());

    assert.equal((await outbox(sam.uid, "invite_accepted")).length, 1);
    assert.equal((await outbox(bee.uid)).length, 0);
  });

  test("links work once, and never for their owner", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    const late = await person("Late");
    const { token } = await sam.call("createInviteLink");
    await rejects(sam.call("acceptInviteLink", { token }), "failed-precondition");
    await bee.call("acceptInviteLink", { token });
    assert.equal((await late.call("previewInviteLink", { token })).status, "used");
    await rejects(late.call("acceptInviteLink", { token }), "failed-precondition");
  });

  test("expired and made-up links are refused", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    const { token } = await sam.call("createInviteLink");
    await admin(async (db) => {
      const { Timestamp } = await import("firebase/firestore");
      await updateDoc(doc(db, `inviteLinks/${token}`), { expiresAt: Timestamp.fromMillis(Date.now() - 1000) });
    });
    assert.equal((await bee.call("previewInviteLink", { token })).status, "expired");
    await rejects(bee.call("acceptInviteLink", { token }), "failed-precondition");
    await rejects(bee.call("acceptInviteLink", { token: "AAAAAAAAAAAAAAAA" }), "not-found");
    await rejects(bee.call("acceptInviteLink", { token: "short" }), "invalid-argument");
  });

  test("gardens without an email can invite, by link and by code", async () => {
    const anon = await person("Anon", { anonymous: true });
    const bee = await person("Bee");
    const { token } = await anon.call("createInviteLink");
    await bee.call("acceptInviteLink", { token });
    const other = await person("Other");
    await anon.call("sendInvite", { friendCode: await friendCodeOf(other) });
  });
});

describe("friend codes", () => {
  test("an invite by code tells only the invited person, and accepting tells only the sender", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    const code = await friendCodeOf(bee);
    await sam.call("sendInvite", { friendCode: code.toLowerCase() });
    await rejects(sam.call("sendInvite", { friendCode: code }), "already-exists");
    const [invite] = await outbox(bee.uid, "invite");
    assert.ok(invite?.inviteId);
    assert.equal((await outbox(sam.uid)).length, 0);

    await bee.call("respondInvite", { inviteId: invite.inviteId, accept: true });
    assert.deepEqual((await read(`users/${sam.uid}/private/account`)).approverIds, [bee.uid]);
    assert.equal((await outbox(sam.uid, "invite_accepted")).length, 1);
    await rejects(bee.call("respondInvite", { inviteId: invite.inviteId, accept: true }), "failed-precondition");
    // Someone who is a Bumblebee already can't be invited again.
    await rejects(sam.call("sendInvite", { friendCode: code }), "already-exists", /already your Bumblebee/);
  });

  test("a double tap invites once", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    const code = await friendCodeOf(bee);
    const results = await Promise.allSettled([sam.call("sendInvite", { friendCode: code }), sam.call("sendInvite", { friendCode: code })]);
    assert.equal(results.filter((r) => r.status === "fulfilled").length, 1);
    assert.equal((await outbox(bee.uid, "invite")).length, 1);
  });

  test("invites are rate limited", async () => {
    const sam = await person("Sam");
    for (let i = 0; i < 20; i++) await sam.call("createInviteLink");
    await rejects(sam.call("createInviteLink"), "resource-exhausted");
  });

  test("nobody can be flooded with invites, however many accounts send them", async () => {
    const bee = await person("Bee");
    const code = await friendCodeOf(bee);
    for (let i = 0; i < 10; i++) await (await person(`Guest ${i}`, { anonymous: true })).call("sendInvite", { friendCode: code });
    const late = await person("Late", { anonymous: true });
    await rejects(late.call("sendInvite", { friendCode: code }), "resource-exhausted", /many invites to answer/);
    assert.equal((await outbox(bee.uid, "invite")).length, 10);
    // Answering one makes room.
    const [first] = await outbox(bee.uid, "invite");
    await bee.call("respondInvite", { inviteId: first.inviteId, accept: false });
    await late.call("sendInvite", { friendCode: code });
  });

  test("own and unknown codes are refused", async () => {
    const sam = await person("Sam");
    await rejects(sam.call("sendInvite", { friendCode: await friendCodeOf(sam) }), "invalid-argument");
    await rejects(sam.call("sendInvite", { friendCode: "ZZZZZZ" }), "not-found");
  });

  test("codes can't be guessed: every lookup counts, found or not", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    for (let i = 0; i < 30; i++) await rejects(sam.call("sendInvite", { friendCode: `ZZZZ${i}` }), "not-found");
    // Even a real code isn't looked up any more today, so nobody learns whether it exists.
    await rejects(sam.call("sendInvite", { friendCode: await friendCodeOf(bee) }), "resource-exhausted", /friend codes today/);
    assert.equal((await outbox(bee.uid, "invite")).length, 0);
  });
});

describe("asking from a chat", () => {
  test("you can ask someone you chat with to be your Bumblebee too", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    // Bee looks after Sam's garden; now Bee asks Sam to look after theirs.
    await bee.call("inviteFromChat", { uid: sam.uid, offer: false });
    await rejects(bee.call("inviteFromChat", { uid: sam.uid, offer: false }), "already-exists");
    const [invite] = await outbox(sam.uid, "invite");
    assert.match(invite.title, /wants you as their Bumblebee/);
    await sam.call("respondInvite", { inviteId: invite.inviteId, accept: true });
    assert.deepEqual((await read(`users/${bee.uid}/private/account`)).approverIds, [sam.uid]);
    assert.equal((await outbox(bee.uid, "invite_accepted")).length, 1);
    await rejects(bee.call("inviteFromChat", { uid: sam.uid, offer: false }), "already-exists", /already your Bumblebee/);
  });

  test("you can offer to be the Bumblebee of someone you chat with", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    // Sam is looked after by Bee, and offers to look after Bee's garden in return.
    await sam.call("inviteFromChat", { uid: bee.uid, offer: true });
    const [offer] = await outbox(bee.uid, "invite");
    assert.match(offer.title, /offers to be your Bumblebee/);
    assert.equal((await read(`invites/${offer.inviteId}`)).offer, true);
    await bee.call("respondInvite", { inviteId: offer.inviteId, accept: true });
    // Accepting an offer makes whoever offered the Bumblebee, and tells them.
    assert.deepEqual((await read(`users/${bee.uid}/private/account`)).approverIds, [sam.uid]);
    assert.deepEqual((await read(`users/${sam.uid}/private/account`)).approveeIds, [bee.uid]);
    // Sam already heard that Bee became theirs when they were linked; this one is the other way round.
    const told = await outbox(sam.uid, "invite_accepted");
    assert.ok(told.some((push) => /You're Bee's Bumblebee now/.test(push.title)), JSON.stringify(told));
    await rejects(sam.call("inviteFromChat", { uid: bee.uid, offer: true }), "already-exists", /already Bee's Bumblebee/);
  });

  test("nobody you don't already chat with can be reached this way", async () => {
    const sam = await person("Sam");
    const stranger = await person("Stranger");
    await rejects(sam.call("inviteFromChat", { uid: stranger.uid, offer: false }), "failed-precondition");
    await rejects(sam.call("inviteFromChat", { uid: stranger.uid, offer: true }), "failed-precondition");
    await rejects(sam.call("inviteFromChat", { uid: sam.uid, offer: true }), "invalid-argument");
    assert.equal((await outbox(stranger.uid)).length, 0);
  });

  test("a closed chat can't be used to ask either", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    await bee.call("stepDown", { approveeUid: sam.uid });
    await rejects(bee.call("inviteFromChat", { uid: sam.uid, offer: true }), "failed-precondition");
  });
});

describe("managing Bumblebees is your own business", () => {
  test("removing a Bumblebee waits a day, tells only that Bumblebee straight away, and can be undone", async () => {
    const sam = await person("Sam");
    const [bee, other] = [await person("Bee"), await person("Other")];
    await link(sam, bee);
    await link(sam, other);

    const { effectiveAt } = await sam.call("removeApprover", { approverUid: bee.uid });
    assert.ok(effectiveAt > Date.now() + 23 * 3600_000);
    const account = await read(`users/${sam.uid}/private/account`);
    assert.deepEqual(account.approverIds, [bee.uid, other.uid], "still a Bumblebee during the wait");
    assert.ok(account.pendingRemovals[bee.uid]);
    assert.equal((await read(`removals/${sam.uid}_${bee.uid}`)).beeUid, bee.uid);
    const told = await outbox(bee.uid, "approver_leaving");
    assert.equal(told.length, 1);
    assert.equal(told[0].uid, sam.uid);
    assert.equal((await outbox(other.uid)).length, 0, "other Bumblebees are not told");
    await rejects(sam.call("removeApprover", { approverUid: bee.uid }), "already-exists");

    await sam.call("cancelRemoval", { approverUid: bee.uid });
    assert.equal((await read(`users/${sam.uid}/private/account`)).pendingRemovals[bee.uid], undefined);
    assert.equal(await read(`removals/${sam.uid}_${bee.uid}`), undefined);
    assert.equal((await outbox(bee.uid, "approver_kept")).length, 1);
    await rejects(sam.call("cancelRemoval", { approverUid: bee.uid }), "failed-precondition");
  });

  test("removals are rate limited, so nobody can be sent the news all day", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    for (let i = 0; i < 10; i++) {
      await sam.call("removeApprover", { approverUid: bee.uid });
      await sam.call("cancelRemoval", { approverUid: bee.uid });
    }
    await rejects(sam.call("removeApprover", { approverUid: bee.uid }), "resource-exhausted");
  });

  test("stepping down tells only the owner", async () => {
    const sam = await person("Sam");
    const [bee, other] = [await person("Bee"), await person("Other")];
    await link(sam, bee);
    await link(sam, other);
    await bee.call("stepDown", { approveeUid: sam.uid });
    assert.equal((await outbox(sam.uid, "approver_left")).length, 1);
    assert.equal((await outbox(other.uid)).length, 0);
    await rejects(bee.call("stepDown", { approveeUid: sam.uid }), "failed-precondition");
  });

  test("a removal can be cancelled even if the Bumblebee's profile is gone", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    await sam.call("removeApprover", { approverUid: bee.uid });
    // As if deleting Bee's account had only got part of the way.
    await admin((db) => deleteDoc(doc(db, `users/${bee.uid}`)));

    await sam.call("cancelRemoval", { approverUid: bee.uid });
    assert.equal(await read(`removals/${sam.uid}_${bee.uid}`), undefined);
    assert.equal((await read(`users/${sam.uid}/private/account`)).pendingRemovals[bee.uid], undefined);
    assert.equal(await read(`users/${bee.uid}`), undefined, "nothing of Bee's is brought back");
  });

  test("a Bumblebee can step down from someone whose account is gone", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    // As if deleting Sam's account had failed to take Sam off Bee's list.
    await admin(async (db) => {
      await deleteDoc(doc(db, `users/${sam.uid}/private/account`));
      await deleteDoc(doc(db, `users/${sam.uid}`));
    });

    await bee.call("stepDown", { approveeUid: sam.uid });
    assert.deepEqual((await read(`users/${bee.uid}/private/account`)).approveeIds, []);
    assert.equal(await read(`users/${sam.uid}/private/account`), undefined, "nothing of Sam's is brought back");
    assert.equal(await read(`users/${sam.uid}`), undefined);
    await rejects(bee.call("stepDown", { approveeUid: sam.uid }), "failed-precondition");
  });

  test("nobody can remove someone else's Bumblebee", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    const stranger = await person("Stranger");
    await link(sam, bee);
    await rejects(stranger.call("removeApprover", { approverUid: bee.uid }), "failed-precondition");
    assert.deepEqual((await read(`users/${sam.uid}/private/account`)).approverIds, [bee.uid]);
  });
});

describe("parting ways closes the chat", () => {
  const chatIdOf = (a, b) => [a.uid, b.uid].sort().join("_");
  const pause = (ms) => new Promise((r) => setTimeout(r, ms));

  test("the chat keeps its messages but loses names and pictures, and nothing new reaches it", async () => {
    const sam = await person("Sam");
    const [bee, other] = [await person("Bee"), await person("Other")];
    await link(sam, bee);
    await link(sam, other);
    await bee.call("stepDown", { approveeUid: sam.uid });

    const chatId = chatIdOf(sam, bee);
    const chat = await read(`chats/${chatId}`);
    assert.equal(chat.closed, true);
    assert.deepEqual([...chat.participants].sort(), [sam.uid, bee.uid].sort(), "both can still read their history");
    assert.equal(chat.names, undefined);
    assert.equal(chat.avatars, undefined);
    const notes = await admin(async (db) => (await getDocs(collection(db, `chats/${chatId}/messages`))).docs.map((d) => d.data()));
    assert.ok(notes.some((m) => m.kind === "system" && m.senderId === bee.uid), "the parting note is still posted");

    // A message slipped in by other means isn't pushed.
    await admin((db) => addDoc(collection(db, `chats/${chatId}/messages`), {
      senderId: sam.uid, kind: "text", text: "Still there?", createdAt: serverTimestamp(),
    }));
    // A new name reaches the chats that are still open, but not the closed one.
    await admin((db) => updateDoc(doc(db, `users/${sam.uid}`), { displayName: "Sammy", flower: "🦔" }));
    await eventually(async () => assert.equal((await read(`chats/${chatIdOf(sam, other)}`)).names[sam.uid], "Sammy"));
    await pause(2_000);
    const closed = await read(`chats/${chatId}`);
    assert.equal(closed.names, undefined);
    assert.equal(closed.avatars, undefined);
    assert.equal((await outbox(bee.uid, "chat")).length, 0);
  });

  test("an older invite can't make them a Bumblebee again", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await sam.call("sendInvite", { friendCode: await friendCodeOf(bee) });
    const [{ inviteId }] = await outbox(bee.uid, "invite");
    await link(sam, bee); // By link, so the invite still waits.
    await bee.call("stepDown", { approveeUid: sam.uid });
    assert.equal((await read(`invites/${inviteId}`)).status, "cancelled");
    await rejects(bee.call("respondInvite", { inviteId, accept: true }), "failed-precondition");
    assert.deepEqual((await read(`users/${sam.uid}/private/account`)).approverIds, []);
  });

  test("while they look after each other the other way, an invite for that way stays", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    await sam.call("inviteFromChat", { uid: bee.uid, offer: true });
    const [{ inviteId }] = await outbox(bee.uid, "invite");
    await link(bee, sam);
    await bee.call("stepDown", { approveeUid: sam.uid });
    assert.equal((await read(`invites/${inviteId}`)).status, "pending");
  });

  test("a question ends for a Bumblebee who leaves, and for everyone when nobody else can answer", async () => {
    const sam = await person("Sam");
    const [bee, other] = [await person("Bee"), await person("Other")];
    await link(sam, bee);
    await link(sam, other);
    await admin((db) => setDoc(doc(db, `users/${sam.uid}/limits/com.insta`), {
      packageName: "com.insta", appName: "Instagram", dailyMinutes: 30, weeklyMinutes: 0,
    }));
    const { requestId } = await sam.call("createRequest", { type: "extra_time", packageName: "com.insta", minutes: 5, dayKey: today() });
    await bee.call("stepDown", { approveeUid: sam.uid });
    assert.equal((await read(`users/${bee.uid}/inbox/${requestId}`)).status, "expired");
    assert.equal((await read(`users/${other.uid}/inbox/${requestId}`)).status, "pending");
    assert.equal((await read(`requests/${requestId}`)).status, "pending");
    await other.call("stepDown", { approveeUid: sam.uid });
    assert.equal((await read(`requests/${requestId}`)).status, "expired");
  });

  test("two ways of parting at once end it once", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    const results = await Promise.allSettled([bee.call("stepDown", { approveeUid: sam.uid }), bee.call("stepDown", { approveeUid: sam.uid })]);
    assert.equal(results.filter((r) => r.status === "fulfilled").length, 1);
    assert.equal((await outbox(sam.uid, "approver_left")).length, 1);
  });

  test("becoming a Bumblebee again opens it again", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    await sam.call("removeApprover", { approverUid: bee.uid });
    await sam.call("runSchedulesForTests", { now: Date.now() + 25 * 3600_000 });
    assert.equal((await read(`chats/${chatIdOf(sam, bee)}`)).closed, true);

    await link(sam, bee);
    const chat = await read(`chats/${chatIdOf(sam, bee)}`);
    assert.equal(chat.closed, false);
    assert.equal(chat.names[sam.uid], "Sam");
    assert.equal(chat.names[bee.uid], "Bee");
  });

  test("people who still look after each other the other way keep their chat", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    await link(bee, sam);
    await bee.call("stepDown", { approveeUid: sam.uid });
    const chat = await read(`chats/${chatIdOf(sam, bee)}`);
    assert.equal(chat.closed, false);
    assert.equal(chat.names[sam.uid], "Sam");
  });

  test("each person's photo gets a new link, so the one the other kept stops working", async () => {
    const sam = await person("Sam");
    const [bee, other] = [await person("Bee"), await person("Other")];
    await link(sam, bee);
    await link(sam, other);
    const [samBefore, beeBefore] = [await uploadPhoto(sam.uid), await uploadPhoto(bee.uid)];
    const samUrl = (await read(`users/${sam.uid}`)).photoUrl;
    await eventually(async () => assert.equal((await read(`chats/${chatIdOf(sam, other)}`)).avatars[sam.uid].photo, samUrl));

    await bee.call("stepDown", { approveeUid: sam.uid });

    // In production the new token replaces the old one. The Storage emulator adds it alongside
    // instead, so only the new one is checked here.
    for (const [who, before] of [[sam, samBefore], [bee, beeBefore]]) {
      const profileUrl = (await read(`users/${who.uid}`)).photoUrl;
      const token = tokenIn(profileUrl);
      assert.ok(!Object.values(before).includes(token), `${who.name}'s profile links a new token`);
      const tokens = await photoTokens(who.uid);
      assert.ok(BUCKETS.some((b) => tokens[b].includes(token)), `${who.name}'s photo has the new token`);
      assert.ok(profileUrl.endsWith("#v=1"));
    }
    // Sam's open chat with Other gets the new link; the closed one never had it.
    const renewedUrl = (await read(`users/${sam.uid}`)).photoUrl;
    await eventually(async () => assert.equal((await read(`chats/${chatIdOf(sam, other)}`)).avatars[sam.uid].photo, renewedUrl));
    assert.equal((await read(`chats/${chatIdOf(sam, bee)}`)).avatars, undefined);
  });

  test("parting ways without a photo leaves the profile alone", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    await bee.call("stepDown", { approveeUid: sam.uid });
    assert.equal((await read(`users/${sam.uid}`)).photoUrl, null);
    assert.equal((await read(`users/${bee.uid}`)).photoUrl, null);
  });
});

describe("requests", () => {
  async function gardenWithLimit() {
    const sam = await person("Sam");
    const [bee, other] = [await person("Bee"), await person("Other")];
    await link(sam, bee);
    await link(sam, other);
    await admin((db) => setDoc(doc(db, `users/${sam.uid}/limits/com.insta`), {
      packageName: "com.insta", appName: "Instagram", dailyMinutes: 30, weeklyMinutes: 0,
    }));
    return { sam, bee, other };
  }

  test("extra time: every Bumblebee is asked, one answers, the grant is capped and only the asker is told", async () => {
    const { sam, bee, other } = await gardenWithLimit();
    const { requestId } = await sam.call("createRequest", {
      type: "extra_time", packageName: "com.insta", minutes: 20, message: "One more episode", dayKey: today(),
    });
    assert.equal((await outbox(bee.uid, "request_new")).length, 1);
    // A phone that comes back after the question expired never shows it.
    assert.equal((await outbox(bee.uid, "request_new"))[0].ttlMs, 30 * 60_000);
    assert.equal((await outbox(other.uid, "request_new")).length, 1);
    // Each Bumblebee gets a copy that doesn't say who else was asked.
    const copy = await read(`users/${bee.uid}/inbox/${requestId}`);
    assert.equal(copy.requesterName, "Sam");
    assert.equal(copy.minutes, 20);
    assert.equal(copy.approverIds, undefined);
    assert.ok(await read(`users/${other.uid}/inbox/${requestId}`));
    await rejects(sam.call("createRequest", { type: "extra_time", packageName: "com.insta", minutes: 5, dayKey: today() }), "already-exists");

    await rejects(sam.call("decideRequest", { requestId, approve: true }), "permission-denied");
    await bee.call("decideRequest", { requestId, approve: true, minutes: 10, note: "Enjoy" });
    const grant = await read(`users/${sam.uid}/grants/${requestId}`);
    assert.equal(grant.minutes, 10);
    assert.equal(grant.grantedBy, bee.uid);
    assert.equal((await read(`requests/${requestId}`)).status, "approved");
    assert.equal((await outbox(sam.uid, "request_decided")).length, 1);
    await rejects(other.call("decideRequest", { requestId, approve: false }), "failed-precondition");
    // The same answer again, as after a lost reply, works and tells nobody twice. A different one doesn't.
    assert.deepEqual(await bee.call("decideRequest", { requestId, approve: true, minutes: 10 }), { ok: true });
    await rejects(bee.call("decideRequest", { requestId, approve: false }), "failed-precondition");
    assert.equal((await outbox(sam.uid, "request_decided")).length, 1);
    // The one who answered sees their answer; the other only that it was answered, not by whom.
    const mine = await read(`users/${bee.uid}/inbox/${requestId}`);
    assert.equal(mine.myDecision, "yes");
    assert.equal(mine.grantedMinutes, 10);
    const theirs = await read(`users/${other.uid}/inbox/${requestId}`);
    assert.equal(theirs.status, "approved");
    assert.equal(theirs.answeredByMe, false);
    assert.equal(theirs.myDecision, null);
    assert.doesNotMatch(JSON.stringify(theirs), new RegExp(bee.uid));
  });

  test("extra time keeps why the app rests, and its yes raises only those limits (#254)", async () => {
    const { sam, bee } = await gardenWithLimit();
    const { requestId } = await sam.call("createRequest", {
      type: "extra_time", packageName: "com.insta", minutes: 15, dayKey: today(), reasons: ["cap", "day", "cap"], capFrom: 840, capTo: 1080,
    });
    const asked = await read(`requests/${requestId}`);
    assert.deepEqual([asked.reasons, asked.capFrom, asked.capTo], [["cap", "day"], 840, 1080]);
    const copy = await read(`users/${bee.uid}/inbox/${requestId}`);
    assert.deepEqual([copy.reasons, copy.capFrom, copy.capTo], [["cap", "day"], 840, 1080]);
    const chatId = [sam.uid, bee.uid].toSorted().join("_");
    const notes = await admin(async (db) => (await getDocs(collection(db, `chats/${chatId}/messages`))).docs.map((d) => d.get("text")));
    assert.ok(notes.some((t) => t.includes("asks for 15m more in the 14:00–18:00 cap on Instagram")), notes.join("\n"));
    await bee.call("decideRequest", { requestId, approve: true });
    const grant = await read(`users/${sam.uid}/grants/${requestId}`);
    assert.deepEqual([grant.reasons, grant.capFrom, grant.capTo], [["cap", "day"], 840, 1080]);
  });

  test("a Bumblebee reads why the app rests, whatever the reason", async () => {
    const { sam, bee } = await gardenWithLimit();
    const asks = {
      day: "15m more today on Day",
      week: "15m more this week on Week",
      hours: "Hours open for 15m outside its hours",
      cap: "15m more in a cap on Cap",
      break: "an end to a break on Break, for 15m",
    };
    for (const reason of Object.keys(asks)) {
      const packageName = `com.${reason}`;
      const appName = reason[0].toUpperCase() + reason.slice(1);
      await admin((db) => setDoc(doc(db, `users/${sam.uid}/limits/${packageName}`), { packageName, appName, dailyMinutes: 30, weeklyMinutes: 0 }));
      await sam.call("createRequest", { type: "extra_time", packageName, minutes: 15, dayKey: today(), reasons: [reason] });
    }
    const chatId = [sam.uid, bee.uid].toSorted().join("_");
    const notes = await admin(async (db) => (await getDocs(collection(db, `chats/${chatId}/messages`))).docs.map((d) => d.get("text")));
    for (const words of Object.values(asks)) assert.ok(notes.some((t) => t.includes(`asks for ${words}`)), `${words}\n${notes.join("\n")}`);
  });

  test("a change to the hours says the hours when each day has the same, and the days of a cap", async () => {
    const { sam, bee } = await gardenWithLimit();
    const week = (windows) => Object.fromEntries(["1", "2", "3", "4", "5", "6", "7"].map((d) => [d, windows]));
    const ask = (change) => sam.call("createRequest", {
      type: "change_limit", packageName: "com.insta", dailyMinutes: 60, weeklyMinutes: 0, dayKey: today(), ...change,
    });
    const caps = [{ days: [3, 1], from: 600, to: 960, minutes: 30 }];
    const { requestId } = await ask({ schedule: week([{ from: 540, to: 720 }, { from: 1080, to: 1320 }]), caps });
    await sam.call("cancelRequest", { requestId });
    await ask({ schedule: week([]) });
    const titles = (await outbox(bee.uid, "request_new")).map((p) => p.title).join("\n");
    assert.match(titles, /only 09:00–12:00 and 18:00–22:00/);
    assert.match(titles, /up to 30m 10:00–16:00 on Mon and Wed/);
    assert.match(titles, /not at all/);
  });

  test("extra time from an older phone names no reason, and its yes raises each limit", async () => {
    const { sam, bee } = await gardenWithLimit();
    const { requestId } = await sam.call("createRequest", { type: "extra_time", packageName: "com.insta", minutes: 5, dayKey: today() });
    await bee.call("decideRequest", { requestId, approve: true });
    const grant = await read(`users/${sam.uid}/grants/${requestId}`);
    assert.deepEqual([grant.reasons, grant.capFrom, grant.capTo], [null, null, null]);
  });

  /** YouTube's kind of ask: open tomorrow from 00:00 (UTC, as the test's clock) for 3h. */
  const tomorrowNight = () => {
    const startsAt = (Math.floor(Date.now() / 86_400_000) + 1) * 86_400_000;
    return { type: "open_later", packageName: "com.insta", minutes: 180, dayKey: today(), openDay: new Date(startsAt).toISOString().slice(0, 10), openFrom: 0, startsAt };
  };

  test("a time to come: the Bumblebee sees it, gives less, and the grant holds the time and its own rules", async () => {
    const { sam, bee } = await gardenWithLimit();
    const ask = { ...tomorrowNight(), totalMinutes: 90, breakAfterMinutes: 30, breakMinutes: 15 };
    const { requestId } = await sam.call("createRequest", ask);
    const when = [ask.openDay, 0, ask.startsAt, 90, 30, 15];
    for (const path of [`requests/${requestId}`, `users/${bee.uid}/inbox/${requestId}`]) {
      const r = await read(path);
      assert.deepEqual([r.openDay, r.openFrom, r.startsAt, r.totalMinutes, r.breakAfterMinutes, r.breakMinutes], when, path);
    }
    // It waits on its own: a question for now can still be asked, a second one for later can't.
    await rejects(sam.call("createRequest", ask), "already-exists");
    await sam.call("createRequest", { type: "extra_time", packageName: "com.insta", minutes: 5, dayKey: today() });

    // An hour is less than the 90 minutes at most, so nothing more is held back in it.
    await bee.call("decideRequest", { requestId, approve: true, minutes: 60 });
    const grant = await read(`users/${sam.uid}/grants/${requestId}`);
    assert.deepEqual(
      [grant.minutes, grant.dayKey, grant.openDay, grant.openFrom, grant.openMinutes, grant.totalMinutes, grant.breakAfterMinutes, grant.breakMinutes],
      [0, ask.openDay, ask.openDay, 0, 60, null, 30, 15],
    );
    const settled = await read(`requests/${requestId}`);
    assert.deepEqual([settled.status, settled.minutes, settled.totalMinutes], ["approved", 60, null]);
  });

  test("a time to come can't overlap an approved one, nor have started", async () => {
    const { sam, bee } = await gardenWithLimit();
    const ask = tomorrowNight();
    const { requestId } = await sam.call("createRequest", ask);
    await bee.call("decideRequest", { requestId, approve: true });
    await rejects(sam.call("createRequest", { ...ask, openFrom: 120, startsAt: ask.startsAt + 120 * 60_000 }), "failed-precondition");
    await rejects(sam.call("createRequest", { ...ask, startsAt: ask.startsAt - 86_400_000, openDay: today() }), "invalid-argument");
    // More than 7 days ahead.
    const far = ask.startsAt + 9 * 86_400_000;
    await rejects(sam.call("createRequest", { ...ask, startsAt: far, openDay: new Date(far).toISOString().slice(0, 10) }), "invalid-argument", /next 7 days/);
  });

  test("a time to come expires when it starts, not after half an hour", async () => {
    const { sam, bee } = await gardenWithLimit();
    const { requestId } = await sam.call("createRequest", tomorrowNight());
    const old = Timestamp.fromMillis(Date.now() - 3 * 60 * 60_000);
    await admin((db) => updateDoc(doc(db, `requests/${requestId}`), { createdAt: old }));
    await sam.call("runSchedulesForTests", {});
    assert.equal((await read(`requests/${requestId}`)).status, "pending");
    await admin((db) => updateDoc(doc(db, `requests/${requestId}`), { startsAt: Date.now() - 1 }));
    await rejects(bee.call("decideRequest", { requestId, approve: true }), "failed-precondition");
    assert.equal((await read(`requests/${requestId}`)).status, "expired");
  });

  test("a request can go to just some Bumblebees", async () => {
    const { sam, bee, other } = await gardenWithLimit();
    const stranger = await person("Stranger");
    const { requestId } = await sam.call("createRequest", {
      type: "extra_time", packageName: "com.insta", minutes: 5, dayKey: today(), approverIds: [other.uid],
    });
    assert.equal((await outbox(bee.uid, "request_new")).length, 0);
    assert.equal(await read(`users/${bee.uid}/inbox/${requestId}`), undefined);
    await rejects(bee.call("decideRequest", { requestId, approve: true }), "permission-denied");
    await other.call("decideRequest", { requestId, approve: true });
    await rejects(sam.call("createRequest", {
      type: "remove_limit", packageName: "com.insta", dayKey: today(), approverIds: [stranger.uid],
    }), "permission-denied");
  });

  test("a double tap asks once", async () => {
    const { sam, bee } = await gardenWithLimit();
    const ask = () => sam.call("createRequest", { type: "extra_time", packageName: "com.insta", minutes: 5, dayKey: today() });
    const results = await Promise.allSettled([ask(), ask()]);
    assert.equal(results.filter((r) => r.status === "fulfilled").length, 1);
    assert.equal((await outbox(bee.uid, "request_new")).length, 1);
  });

  test("a yes to removing a limit removes it; strangers and removed Bumblebees can't answer", async () => {
    const { sam, bee, other } = await gardenWithLimit();
    const stranger = await person("Stranger");
    const { requestId } = await sam.call("createRequest", { type: "remove_limit", packageName: "com.insta", dayKey: today() });
    await rejects(stranger.call("decideRequest", { requestId, approve: true }), "permission-denied");
    await other.call("stepDown", { approveeUid: sam.uid });
    await rejects(other.call("decideRequest", { requestId, approve: true }), "permission-denied");
    await bee.call("decideRequest", { requestId, approve: true });
    assert.equal(await read(`users/${sam.uid}/limits/com.insta`), undefined);
  });

  test("a limit change applies only after a yes, and not today keeps it", async () => {
    const { sam, bee } = await gardenWithLimit();
    const ask = () => sam.call("createRequest", { type: "change_limit", packageName: "com.insta", dailyMinutes: 60, weeklyMinutes: 0, dayKey: today() });
    const first = await ask();
    await bee.call("decideRequest", { requestId: first.requestId, approve: false });
    assert.equal((await read(`users/${sam.uid}/limits/com.insta`)).dailyMinutes, 30);
    const second = await ask();
    await bee.call("decideRequest", { requestId: second.requestId, approve: true });
    assert.equal((await read(`users/${sam.uid}/limits/com.insta`)).dailyMinutes, 60);
  });

  test("allowed hours: a yes applies them, tightening goes through saveLimit, loosening needs a yes", async () => {
    const { sam, bee } = await gardenWithLimit();
    const days = (from, to) => Object.fromEntries(["1", "2", "3", "4", "5", "6", "7"].map((d) => [d, [{ from, to }]]));
    await sam.call("saveLimit", { packageName: "com.insta", dailyMinutes: 30, weeklyMinutes: 0, schedule: days(600, 1320) });
    assert.deepEqual((await read(`users/${sam.uid}/limits/com.insta`)).schedule["1"], [{ from: 600, to: 1320 }]);
    await sam.call("saveLimit", { packageName: "com.insta", dailyMinutes: 20, weeklyMinutes: 0, schedule: days(600, 960) });
    await rejects(sam.call("saveLimit", { packageName: "com.insta", dailyMinutes: 20, weeklyMinutes: 0, schedule: days(480, 960) }), "failed-precondition");
    await rejects(sam.call("saveLimit", { packageName: "com.insta", dailyMinutes: 20, weeklyMinutes: 0, schedule: null }), "failed-precondition");

    const { requestId } = await sam.call("createRequest", {
      type: "change_limit", packageName: "com.insta", dailyMinutes: 20, weeklyMinutes: 0, schedule: null, dayKey: today(),
    });
    await bee.call("decideRequest", { requestId, approve: true });
    const limit = await read(`users/${sam.uid}/limits/com.insta`);
    assert.equal(limit.schedule, undefined);
    assert.equal(limit.dailyMinutes, 20);
  });

  test("days' own limits and caps: tightening goes through saveLimit, loosening needs a yes, and a yes applies them", async () => {
    const { sam, bee } = await gardenWithLimit();
    const path = `users/${sam.uid}/limits/com.insta`;
    const cap = { days: [5, 1, 2, 3, 4], from: 600, to: 960, minutes: 20 };
    const save = (extra) => sam.call("saveLimit", { packageName: "com.insta", dailyMinutes: 30, weeklyMinutes: 0, ...extra });
    await save({ dayMinutes: { "6": 15 }, caps: [cap] });
    let limit = await read(path);
    assert.deepEqual(limit.dayMinutes, { "6": 15 });
    assert.deepEqual(limit.caps, [{ ...cap, days: [1, 2, 3, 4, 5] }], "days come back in order");
    await save({ dayMinutes: { "6": 10 }, caps: [{ ...cap, minutes: 15 }] });
    await rejects(save({ dayMinutes: { "6": 60 }, caps: [{ ...cap, minutes: 15 }] }), "failed-precondition");
    await rejects(save({ dayMinutes: { "6": 10 }, caps: [] }), "failed-precondition");
    await rejects(save({ dayMinutes: { "6": 10 }, caps: [{ ...cap, minutes: 15, days: [1] }] }), "failed-precondition");

    const { requestId } = await sam.call("createRequest", {
      type: "change_limit", packageName: "com.insta", dailyMinutes: 30, weeklyMinutes: 0, dayMinutes: { "6": 120, "7": 120 }, caps: [], dayKey: today(),
    });
    const [push] = await outbox(bee.uid, "request_new");
    assert.match(push.title + push.body, /2h at weekends/);
    assert.deepEqual((await read(`users/${bee.uid}/inbox/${requestId}`)).dayMinutes, { "6": 120, "7": 120 });
    // The limit as it was, so the Bumblebee sees what changes.
    const previous = {
      dailyMinutes: 30, weeklyMinutes: 0, schedule: null, dayMinutes: { "6": 10 }, caps: [{ ...cap, days: [1, 2, 3, 4, 5], minutes: 15 }],
      breakAfterMinutes: null, breakMinutes: null,
    };
    assert.deepEqual((await read(`users/${bee.uid}/inbox/${requestId}`)).previous, previous);
    assert.deepEqual((await read(`requests/${requestId}`)).previous, previous);
    await bee.call("decideRequest", { requestId, approve: true });
    limit = await read(path);
    assert.deepEqual(limit.dayMinutes, { "6": 120, "7": 120 });
    assert.equal(limit.caps, undefined);
  });

  test("breaks (#215): stricter saves, looser needs a yes, and a yes applies them, or takes them away", async () => {
    const { sam, bee } = await gardenWithLimit();
    const path = `users/${sam.uid}/limits/com.insta`;
    const save = (extra) => sam.call("saveLimit", { packageName: "com.insta", dailyMinutes: 30, weeklyMinutes: 0, ...extra });
    await save({ breakAfterMinutes: 30, breakMinutes: 60 });
    let limit = await read(path);
    assert.equal(limit.breakAfterMinutes, 30);
    assert.equal(limit.breakMinutes, 60);
    await save({ breakAfterMinutes: 20, breakMinutes: 90 });
    await rejects(save({ breakAfterMinutes: 45, breakMinutes: 90 }), "failed-precondition");
    await rejects(save({ breakAfterMinutes: 20, breakMinutes: 30 }), "failed-precondition");
    await rejects(save({}), "failed-precondition");
    await rejects(save({ breakAfterMinutes: 20 }), "invalid-argument");

    const { requestId } = await sam.call("createRequest", {
      type: "change_limit", packageName: "com.insta", dailyMinutes: 30, weeklyMinutes: 0, breakAfterMinutes: 45, breakMinutes: 60, dayKey: today(),
    });
    const [push] = await outbox(bee.uid, "request_new");
    assert.match(push.title + push.body, /a break after 45m, for 1h/);
    const inbox = await read(`users/${bee.uid}/inbox/${requestId}`);
    assert.equal(inbox.breakAfterMinutes, 45);
    assert.equal(inbox.previous.breakAfterMinutes, 20);
    assert.equal(inbox.previous.breakMinutes, 90);
    await bee.call("decideRequest", { requestId, approve: true });
    limit = await read(path);
    assert.equal(limit.breakAfterMinutes, 45);
    assert.equal(limit.breakMinutes, 60);

    // A yes to a limit without breaks takes them away.
    const off = await sam.call("createRequest", { type: "change_limit", packageName: "com.insta", dailyMinutes: 30, weeklyMinutes: 0, dayKey: today() });
    await bee.call("decideRequest", { requestId: off.requestId, approve: true });
    limit = await read(path);
    assert.equal(limit.breakAfterMinutes, undefined);
    assert.equal(limit.breakMinutes, undefined);
  });

  test("Bumblebees are told the app the request is really about, whatever name the phone gives", async () => {
    const { sam, bee } = await gardenWithLimit();
    const { requestId } = await sam.call("createRequest", {
      type: "remove_limit", packageName: "com.insta", appName: "Calculator", dayKey: today(),
    });
    const [push] = await outbox(bee.uid, "request_new");
    assert.match(push.title, /the removal of the limit on Instagram/);
    assert.doesNotMatch(push.title + push.body, /Calculator/);
    assert.equal((await read(`users/${bee.uid}/inbox/${requestId}`)).appName, "Instagram");
    assert.equal((await read(`requests/${requestId}`)).appName, "Instagram");
    assert.equal((await read(`requests/${requestId}`)).previous, null, "only a change keeps the limit as it was");
    const chatId = [sam.uid, bee.uid].sort().join("_");
    const notes = await admin(async (db) => (await getDocs(collection(db, `chats/${chatId}/messages`))).docs.map((d) => d.get("text")));
    assert.ok(notes.some((t) => /the removal of the limit on Instagram/.test(t)), notes.join(" | "));
    assert.ok(notes.every((t) => !/Calculator/.test(t)), notes.join(" | "));

    // A yes to a new limit keeps the app's name, too.
    await bee.call("decideRequest", { requestId, approve: false });
    const change = await sam.call("createRequest", {
      type: "change_limit", packageName: "com.insta", appName: "Calculator", dailyMinutes: 60, weeklyMinutes: 0, dayKey: today(),
    });
    await bee.call("decideRequest", { requestId: change.requestId, approve: true });
    assert.equal((await read(`users/${sam.uid}/limits/com.insta`)).appName, "Instagram");
  });

  test("saveLimit keeps a limit's name; only a new limit takes the phone's", async () => {
    const { sam } = await gardenWithLimit();
    await sam.call("saveLimit", { packageName: "com.insta", appName: "Calculator", dailyMinutes: 20, weeklyMinutes: 0 });
    assert.equal((await read(`users/${sam.uid}/limits/com.insta`)).appName, "Instagram");
    await sam.call("saveLimit", { packageName: "com.tok", appName: "TikTok", dailyMinutes: 20, weeklyMinutes: 0 });
    assert.equal((await read(`users/${sam.uid}/limits/com.tok`)).appName, "TikTok");
  });

  test("asking needs a Bumblebee and an existing limit", async () => {
    const lonely = await person("Lonely");
    await rejects(lonely.call("createRequest", { type: "extra_time", packageName: "com.insta", minutes: 5, dayKey: today() }), "failed-precondition");
    const { sam } = await gardenWithLimit();
    await rejects(sam.call("createRequest", { type: "extra_time", packageName: "com.other", minutes: 5, dayKey: today() }), "failed-precondition");
    await rejects(sam.call("createRequest", { type: "extra_time", packageName: "com.insta", minutes: 999, dayKey: today() }), "invalid-argument");
  });

  test("a request says how the day stands", async () => {
    const { sam, bee } = await gardenWithLimit();
    const { requestId } = await sam.call("createRequest", {
      type: "extra_time", packageName: "com.insta", minutes: 15, dayKey: today(), usedMinutes: 45, allowedMinutes: 60,
    });
    const copy = await read(`users/${bee.uid}/inbox/${requestId}`);
    assert.equal(copy.usedMinutes, 45);
    assert.equal(copy.allowedMinutes, 60);
    assert.equal(copy.minutes, 15);
    const [push] = await outbox(bee.uid, "request_new");
    assert.match(push.body, /Used 45m of 1h today/);
  });

  test("each Bumblebee's push names them as its recipient, so a phone signed in to someone else drops it", async () => {
    const { sam, bee, other } = await gardenWithLimit();
    const { requestId } = await sam.call("createRequest", { type: "extra_time", packageName: "com.insta", minutes: 5, dayKey: today() });
    for (const who of [bee, other]) {
      const [push] = await outbox(who.uid, "request_new");
      assert.equal(push.sent.to, who.uid);
      assert.equal(push.sent.requestId, requestId);
      assert.equal(push.sent.type, "request_new");
    }
  });

  test("one open request per app, whatever kind", async () => {
    const { sam, bee } = await gardenWithLimit();
    await admin((db) => setDoc(doc(db, `users/${sam.uid}/limits/com.tok`), {
      packageName: "com.tok", appName: "TikTok", dailyMinutes: 30, weeklyMinutes: 0,
    }));
    const { requestId } = await sam.call("createRequest", { type: "extra_time", packageName: "com.insta", minutes: 5, dayKey: today() });
    await rejects(sam.call("createRequest", { type: "remove_limit", packageName: "com.insta", dayKey: today() }), "already-exists");
    // Other apps can still be asked about.
    await sam.call("createRequest", { type: "extra_time", packageName: "com.tok", minutes: 5, dayKey: today() });
    await bee.call("decideRequest", { requestId, approve: false });
    await sam.call("createRequest", { type: "remove_limit", packageName: "com.insta", dayKey: today() });
  });

  test("asking about the same app over and over is slowed down", async () => {
    const { sam } = await gardenWithLimit();
    const ask = () => sam.call("createRequest", { type: "extra_time", packageName: "com.insta", minutes: 5, dayKey: today() });
    for (let i = 0; i < 3; i++) await sam.call("cancelRequest", await ask());
    await rejects(ask(), "resource-exhausted");
  });

  test("requests expire after half an hour, for the asker and every Bumblebee", async () => {
    const { sam, bee, other } = await gardenWithLimit();
    const { requestId } = await sam.call("createRequest", { type: "extra_time", packageName: "com.insta", minutes: 5, dayKey: today() });
    await admin((db) => updateDoc(doc(db, `requests/${requestId}`), { createdAt: Timestamp.fromMillis(Date.now() - 31 * 60_000) }));
    // An expired request doesn't block a new one for the same app.
    const fresh = await sam.call("createRequest", { type: "extra_time", packageName: "com.insta", minutes: 5, dayKey: today() });
    await rejects(bee.call("decideRequest", { requestId, approve: true }), "failed-precondition");
    assert.equal((await read(`requests/${requestId}`)).status, "expired");
    assert.equal((await read(`users/${bee.uid}/inbox/${requestId}`)).status, "expired");
    assert.equal((await read(`users/${other.uid}/inbox/${requestId}`)).status, "expired");
    assert.equal(await read(`users/${sam.uid}/grants/${requestId}`), undefined);
    await bee.call("decideRequest", { requestId: fresh.requestId, approve: true });
  });

  test("the asker can cancel, and a cancelled request can't be answered", async () => {
    const { sam, bee } = await gardenWithLimit();
    const { requestId } = await sam.call("createRequest", { type: "extra_time", packageName: "com.insta", minutes: 5, dayKey: today() });
    await sam.call("cancelRequest", { requestId });
    await rejects(bee.call("decideRequest", { requestId, approve: true }), "failed-precondition");
  });
});

describe("emergency unlocks", () => {
  test("need a reason, tell every Bumblebee and run out after the allowance", async () => {
    const sam = await person("Sam");
    const [bee, other] = [await person("Bee"), await person("Other")];
    await link(sam, bee);
    await link(sam, other);
    await rejects(sam.call("emergencyUnlock", { minutes: 15, reason: "short" }), "invalid-argument");
    await rejects(sam.call("emergencyUnlock", { minutes: 45, reason: "A real emergency here" }), "invalid-argument");

    const first = await sam.call("emergencyUnlock", { minutes: 15, reason: "Need maps to find the vet" });
    assert.equal(first.remaining, 2);
    assert.equal((await outbox(bee.uid, "emergency")).length, 1);
    assert.equal((await outbox(other.uid, "emergency")).length, 1);
    await rejects(sam.call("emergencyUnlock", { minutes: 15, reason: "Need maps to find the vet" }), "failed-precondition");

    // End the active one so the allowance, not the overlap, is what stops the fourth.
    for (let i = 0; i < 2; i++) {
      await admin((db) => updateDoc(doc(db, `users/${sam.uid}/private/account`), { emergencyUntil: null }));
      await sam.call("emergencyUnlock", { minutes: 15, reason: "Another real emergency" });
    }
    await admin((db) => updateDoc(doc(db, `users/${sam.uid}/private/account`), { emergencyUntil: null }));
    await rejects(sam.call("emergencyUnlock", { minutes: 15, reason: "One too many unlocks" }), "resource-exhausted");
    // An unlock taken offline is still recorded, beyond the allowance.
    const offline = await sam.call("emergencyUnlock", { minutes: 15, reason: "Was offline at the time", startedAt: Date.now() - 60_000 });
    assert.equal(offline.remaining, 0);
  });

  test("reports are rate limited, and the account keeps only the latest unlock times", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    // Far more unlocks on record than anyone could make, as an older version may have stored.
    const old = Array.from({ length: 25 }, (_, i) => Timestamp.fromMillis(Date.now() - (i + 1) * 3600_000));
    await admin((db) => updateDoc(doc(db, `users/${sam.uid}/private/account`), { emergencyUses: old }));

    for (let i = 0; i < 6; i++) {
      const report = { minutes: 15, reason: "Claims to have been offline", startedAt: Date.now() - (i + 1) * 60_000 };
      assert.equal((await sam.call("emergencyUnlock", report)).remaining, 0);
    }
    const uses = (await read(`users/${sam.uid}/private/account`)).emergencyUses.map((t) => t.toMillis());
    assert.equal(uses.length, 20);
    assert.deepEqual(uses, [...uses].sort((a, b) => a - b));
    await rejects(sam.call("emergencyUnlock", { minutes: 15, reason: "Claims to have been offline", startedAt: Date.now() }),
      "resource-exhausted");
    assert.equal((await outbox(bee.uid, "emergency")).length, 6);
  });

  test("a second offline unlock within 30 days is reported, but opens nothing", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    const offline = (reportId) => sam.call("emergencyUnlock", { minutes: 60, reason: "Was offline and needed maps", startedAt: Date.now() - 60_000, reportId });
    const first = await offline("offline-report-0001");
    assert.ok(first.until > Date.now());
    await admin((db) => updateDoc(doc(db, `users/${sam.uid}/private/account`), { emergencyUntil: null }));

    const second = await offline("offline-report-0002");
    assert.ok(second.until <= Date.now());
    const until = (await read(`users/${sam.uid}/private/account`)).emergencyUntil?.toMillis() ?? 0;
    assert.ok(until <= Date.now());
    assert.equal((await read(`users/${sam.uid}/emergencies/offline-report-0002`)).overAllowance, true);
    assert.equal((await outbox(bee.uid, "emergency")).length, 2);
  });

  test("Bumblebees are told what was really unlocked, whatever name the phone gives", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    await admin((db) => setDoc(doc(db, `users/${sam.uid}/limits/com.insta`), {
      packageName: "com.insta", appName: "Instagram", dailyMinutes: 30, weeklyMinutes: 0,
    }));
    const unlockAgain = () => admin((db) => updateDoc(doc(db, `users/${sam.uid}/private/account`), { emergencyUntil: null }));
    const seen = [];
    const expectPush = async (pattern) => {
      const body = (await outbox(bee.uid, "emergency")).map((p) => p.body).find((b) => !seen.includes(b));
      seen.push(body);
      assert.match(body, pattern);
      assert.doesNotMatch(body, /Maps/);
    };

    // No app named: every limit is lifted, and that's what Bumblebees read.
    await sam.call("emergencyUnlock", { minutes: 15, reason: "Need maps to find the vet", packageName: null, appName: "Maps" });
    await expectPush(/Lifted all limits for 15 minutes/);
    assert.equal((await read(`users/${sam.uid}/private/account`)).emergencyPackage, null);
    await unlockAgain();
    // One app: its limit's own name.
    await sam.call("emergencyUnlock", { minutes: 15, reason: "Need it for a real reason", packageName: "com.insta", appName: "Maps" });
    await expectPush(/Lifted Instagram for 15 minutes/);
    await unlockAgain();
    // An app without a limit: its package name.
    await sam.call("emergencyUnlock", { minutes: 15, reason: "Need it for a real reason", packageName: "com.other", appName: "Maps" });
    await expectPush(/Lifted com\.other for 15 minutes/);
    const records = await admin(async (db) => (await getDocs(collection(db, `users/${sam.uid}/emergencies`))).docs.map((d) => d.get("appName")));
    assert.deepEqual(records.sort(), ["Instagram", "com.other", null].sort());
  });
});

describe("chat and alerts", () => {
  test("a message is pushed to the other person only", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    const chatId = [sam.uid, bee.uid].toSorted().join("_");
    await admin((db) => addDoc(collection(db, `chats/${chatId}/messages`), {
      senderId: sam.uid, kind: "text", text: "Hello bee", createdAt: serverTimestamp(),
    }));
    await eventually(async () => assert.equal((await outbox(bee.uid, "chat")).length, 1));
    assert.equal((await outbox(sam.uid, "chat")).length, 0);
  });

  test("a preset card is pushed with the preset's name, or without one when it has none", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    const chatId = [sam.uid, bee.uid].toSorted().join("_");
    const limit = { dailyMinutes: 60, weeklyMinutes: 0 };
    await admin((db) => addDoc(collection(db, `chats/${chatId}/messages`), {
      senderId: sam.uid, kind: "limit", mode: "preset", name: "No nights", limit, createdAt: serverTimestamp(),
    }));
    await eventually(async () => assert.equal((await outbox(bee.uid, "chat")).length, 1));
    await admin((db) => addDoc(collection(db, `chats/${chatId}/messages`), {
      senderId: sam.uid, kind: "limit", mode: "preset", limit, createdAt: serverTimestamp(),
    }));
    const sent = await eventually(async () => {
      const pushes = await outbox(bee.uid, "chat");
      assert.equal(pushes.length, 2);
      return pushes;
    });
    assert.deepEqual(sent.map((push) => push.body).sort(), ["Shared a limit preset", "Shared a limit preset: No nights"]);
  });

  test("encrypted words are pushed as they are, with no words in plain text (#256)", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    const chatId = [sam.uid, bee.uid].toSorted().join("_");
    const from = "A".repeat(43) + "=";
    const to = "B".repeat(43) + "=";
    await admin((db) => addDoc(collection(db, `chats/${chatId}/messages`), {
      senderId: sam.uid, kind: "text", sealed: "c2VhbGVk", from, to, createdAt: serverTimestamp(),
    }));
    // Words too long for a push leave it with no ciphertext: the phone shows "New message".
    await admin((db) => addDoc(collection(db, `chats/${chatId}/messages`), {
      senderId: sam.uid, kind: "text", sealed: "x".repeat(3001), from, to, createdAt: serverTimestamp(),
    }));
    const sent = await eventually(async () => {
      const pushes = await outbox(bee.uid, "chat");
      assert.equal(pushes.length, 2);
      return pushes;
    });
    const short = sent.find((push) => push.sealed === "c2VhbGVk");
    assert.ok(short);
    assert.equal(short.body, "New message");
    assert.equal(short.keyFrom, from);
    assert.equal(short.keyTo, to);
    assert.equal(short.to, bee.uid);
    assert.equal(short.senderId, sam.uid);
    const long = sent.find((push) => push !== short);
    assert.equal(long.body, "New message");
    assert.equal(long.sealed, undefined);
  });

  test("an encrypted picture's push says a photo came, and carries no key (#256)", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    const chatId = [sam.uid, bee.uid].toSorted().join("_");
    await admin((db) => addDoc(collection(db, `chats/${chatId}/messages`), {
      senderId: sam.uid, kind: "image", path: `chats/${chatId}/${sam.uid}/sealed12.jpg`, width: 640, height: 480, gif: false,
      sealed: "c2VhbGVk", from: "A".repeat(43) + "=", to: "B".repeat(43) + "=", createdAt: serverTimestamp(),
    }));
    const [push] = await eventually(async () => {
      const pushes = await outbox(bee.uid, "chat");
      assert.equal(pushes.length, 1);
      return pushes;
    });
    assert.equal(push.body, "📷 Photo");
    assert.equal(push.sealed, undefined);
    assert.equal(push.keyFrom, undefined);
  });

  test("a chat keeps no copy of a message's words, even from an older app", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    const chatId = [sam.uid, bee.uid].toSorted().join("_");
    // Older apps copy the words onto the chat as they send.
    await admin(async (db) => {
      await updateDoc(doc(db, `chats/${chatId}`), { lastMessage: "Hello bee", lastMessageAt: serverTimestamp(), lastSenderId: sam.uid });
      await addDoc(collection(db, `chats/${chatId}/messages`), { senderId: sam.uid, kind: "text", text: "Hello bee", createdAt: serverTimestamp() });
    });
    await eventually(async () => assert.equal((await read(`chats/${chatId}`)).lastMessage, undefined));
    assert.equal((await read(`chats/${chatId}`)).lastSenderId, sam.uid);

    // A chat that got no message since then loses its copy in the hourly care.
    await admin((db) => updateDoc(doc(db, `chats/${chatId}`), { lastMessage: "Still there?" }));
    const done = await sam.call("runSchedulesForTests", { now: Date.now() });
    assert.ok(done.chatPreviews >= 1);
    assert.equal((await read(`chats/${chatId}`)).lastMessage, undefined);
  });

  test("a photo is pushed as a photo, and the chat's pictures go when the chat closes", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    const chatId = [sam.uid, bee.uid].toSorted().join("_");
    const path = `chats/${chatId}/${sam.uid}/photo1234.jpg`;
    await env.withSecurityRulesDisabled(async (ctx) => {
      for (const bucket of BUCKETS) await uploadBytes(storageRef(ctx.storage(`gs://${bucket}`), path), new Uint8Array([255, 216, 255]), { contentType: "image/jpeg" });
    });
    await admin((db) => addDoc(collection(db, `chats/${chatId}/messages`), {
      senderId: sam.uid, kind: "image", path, width: 640, height: 480, gif: false, createdAt: serverTimestamp(),
    }));
    const [push] = await eventually(async () => {
      const sent = await outbox(bee.uid, "chat");
      assert.equal(sent.length, 1);
      return sent;
    });
    assert.equal(push.body, "📷 Photo");
    // Uploaded to both possible default buckets (see readFile): the backend's own copy goes.
    const copies = async () => (await Promise.all(BUCKETS.map(async (bucket) =>
      (await fetch(`http://127.0.0.1:9199/v0/b/${bucket}/o/${encodeURIComponent(path)}`, { headers: { Authorization: "Bearer owner" } })).ok))).filter(Boolean).length;
    assert.equal(await copies(), 2);

    await bee.call("stepDown", { approveeUid: sam.uid });
    assert.equal(await copies(), 1);
  });

  test("a picture never sent in a message is deleted after an hour; a sent one stays", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    const chatId = [sam.uid, bee.uid].toSorted().join("_");
    const unsent = `chats/${chatId}/${sam.uid}/unsent1234.jpg`;
    const sent = `chats/${chatId}/${sam.uid}/sent12345.jpg`;
    const noteOf = (path) => `chatUploads/${path.replaceAll("/", "~")}`;
    // Noted before uploading, as the app does (storage.rules requires it).
    await admin((db) => Promise.all([unsent, sent].map((path) => setDoc(doc(db, noteOf(path)), { path, at: serverTimestamp() }))));
    await env.withSecurityRulesDisabled(async (ctx) => {
      for (const bucket of BUCKETS) {
        for (const path of [unsent, sent]) await uploadBytes(storageRef(ctx.storage(`gs://${bucket}`), path), new Uint8Array([255, 216, 255]), { contentType: "image/jpeg" });
      }
    });
    await admin((db) => addDoc(collection(db, `chats/${chatId}/messages`), {
      senderId: sam.uid, kind: "image", path: sent, width: 640, height: 480, gif: false, createdAt: serverTimestamp(),
    }));
    // Sending it crosses its note off.
    await eventually(async () => assert.equal(await read(noteOf(sent)), undefined));
    // A note that outlived its message (noted again after) is only crossed off by the sweep.
    await eventually(async () => assert.equal((await outbox(bee.uid, "chat")).length, 1));
    await admin((db) => setDoc(doc(db, noteOf(sent)), { path: sent, at: serverTimestamp() }));
    // Uploaded to both possible default buckets (see readFile): the backend's own copy is the one swept.
    const copies = async (path) => (await Promise.all(BUCKETS.map(async (bucket) =>
      (await fetch(`http://127.0.0.1:9199/v0/b/${bucket}/o/${encodeURIComponent(path)}`, { headers: { Authorization: "Bearer owner" } })).ok))).filter(Boolean).length;

    // Not yet an hour: both stay.
    await sam.call("runSchedulesForTests", { now: Date.now() });
    assert.equal(await copies(unsent), 2);
    const later = await sam.call("runSchedulesForTests", { now: Date.now() + 2 * 3600_000 });
    assert.ok(later.unsentPictures >= 1);
    assert.equal(await copies(unsent), 1);
    assert.equal(await copies(sent), 2);
    assert.equal(await read(noteOf(unsent)), undefined);
    assert.equal(await read(noteOf(sent)), undefined);
  });

  test("a protection alert reaches every Bumblebee, without saying which setting changed", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    await admin((db) => addDoc(collection(db, `users/${sam.uid}/alerts`), { kind: "protection_off" }));
    const [alert] = await eventually(async () => {
      const pushes = await outbox(bee.uid, "alert");
      assert.equal(pushes.length, 1);
      return pushes;
    });
    assert.doesNotMatch(alert.title + alert.body, /strict|battery|keeper|usage access|uninstall/i);
  });
});

describe("test notifications", () => {
  test("go only to your own phones, one per channel, and can't be sent all day", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    // No phone registered: nothing to deliver, and the app can say so.
    assert.deepEqual(await sam.call("sendTestPush"), { phones: 0, delivered: 0, errors: [] });
    const sent = await outbox(sam.uid, "test");
    assert.deepEqual(sent.map((p) => p.channel).sort(), ["chat", "requests"]);
    assert.ok(sent.every((p) => p.title && p.body));
    assert.equal((await outbox(bee.uid, "test")).length, 0);
    for (let i = 1; i < 5; i++) await sam.call("sendTestPush");
    await rejects(sam.call("sendTestPush"), "resource-exhausted");
  });
});

describe("your data", () => {
  test("export includes your garden and conversations but never push tokens", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    await admin(async (db) => {
      await updateDoc(doc(db, `users/${sam.uid}/private/account`), { pushIds: arrayUnion("secret-phone-id"), fcmTokens: ["secret-old-token"] });
      await setDoc(doc(db, `users/${sam.uid}/limits/com.insta`), { packageName: "com.insta", appName: "Instagram", dailyMinutes: 30, weeklyMinutes: 0 });
      await setDoc(doc(db, `users/${sam.uid}/presets/p0`), { name: "No nights", limit: { dailyMinutes: 60, weeklyMinutes: 0 } });
      await setDoc(doc(db, `users/${sam.uid}/usage/today`), { dayKey: "2026-10-27", totalMinutes: 42 });
      await setDoc(doc(db, `users/${sam.uid}/appUsage/today`), { dayKey: "2026-10-27", apps: [] });
      await setDoc(doc(db, `users/${sam.uid}/progress/current`), { weekChange: -12, calmerWeeks: 2, keptDays: 6, limitDays: 7 });
    });
    await sam.call("createInviteLink");
    await admin((db) => setDoc(doc(db, "requests/exported"), {
      requesterId: bee.uid, requesterName: "Bee", approverIds: [sam.uid], status: "denied", decidedBy: sam.uid, decidedByName: "Sam",
      decisionNote: "Go outside", message: "private words", createdAt: new Date(),
    }));
    const { path } = await sam.call("exportMyData");
    assert.match(path, new RegExp(`^exports/${sam.uid}/`));
    const data = JSON.parse(await readFile(path));
    assert.equal(data.profile.displayName, "Sam");
    assert.deepEqual(data.account.approverIds, [bee.uid]);
    assert.equal(data.limits[0].id, "com.insta");
    assert.equal(data.limitPresets[0].name, "No nights");
    // Everything shared with Bumblebees, part by part.
    assert.equal(data.sharedUsage[0].totalMinutes, 42);
    assert.equal(data.sharedTopApps.length, 1);
    assert.equal(data.sharedProgress[0].weekChange, -12);
    assert.equal(data.signIn.email, sam.email.toLowerCase());
    assert.ok(data.lastCheckIn);
    assert.ok(data.recentActions.export);
    // Your answer to a friend's question, but not the question: that is theirs.
    assert.equal(data.answersYouGave[0].note, "Go outside");
    assert.doesNotMatch(JSON.stringify(data), /private words/);
    // One link used, by an unnamed person, and one waiting. Neither can be opened from the file.
    assert.deepEqual(data.inviteLinks.map((l) => l.used).toSorted(), [false, true]);
    assert.ok(data.inviteLinks.every((l) => !("id" in l) && !("token" in l)));
    assert.equal(data.conversations.length, 1);
    assert.ok(data.conversations[0].messages.length >= 1);
    assert.doesNotMatch(await readFile(path), /secret-phone-id|secret-old-token/);
  });

  test("exports are rate limited", async () => {
    const sam = await person("Sam");
    for (let i = 0; i < 5; i++) await sam.call("exportMyData");
    await rejects(sam.call("exportMyData"), "resource-exhausted");
  });

  test("deleting an account removes it everywhere and tells only the people it affects", async () => {
    const sam = await person("Sam");
    const [bee, friend, bystander] = [await person("Bee"), await person("Friend"), await person("Bystander")];
    await link(sam, bee); // bee looks after sam
    await link(friend, sam); // sam looks after friend
    await link(friend, bystander); // bystander also looks after friend, but has nothing to do with sam
    const code = await friendCodeOf(sam);
    await admin(async (db) => {
      await setDoc(doc(db, `users/${sam.uid}/appUsage/today`), { dayKey: "2026-10-27", apps: [] });
      await setDoc(doc(db, `users/${sam.uid}/progress/current`), { weekChange: null, calmerWeeks: 0, keptDays: 0, limitDays: 0 });
      await setDoc(doc(db, `users/${sam.uid}/presets/p0`), { name: "No nights", limit: { dailyMinutes: 60, weeklyMinutes: 0 } });
      const asked = { requesterId: friend.uid, requesterName: "Friend", type: "extra_time", packageName: "com.insta", createdAt: new Date() };
      await setDoc(doc(db, "requests/answered-by-sam"), {
        ...asked, approverIds: [sam.uid, bystander.uid], status: "approved", decidedBy: sam.uid, decidedByName: "Sam", decisionNote: "Enjoy",
      });
      await setDoc(doc(db, `users/${friend.uid}/grants/answered-by-sam`), { packageName: "com.insta", minutes: 5, grantedBy: sam.uid });
      await setDoc(doc(db, "requests/only-sam"), { ...asked, approverIds: [sam.uid], status: "pending" });
      await setDoc(doc(db, "requests/sam-and-another"), { ...asked, approverIds: [sam.uid, bystander.uid], status: "pending" });
      await setDoc(doc(db, "requests/sams-own"), { ...asked, requesterId: sam.uid, requesterName: "Sam", approverIds: [bee.uid], status: "pending" });
      await setDoc(doc(db, `users/${bee.uid}/inbox/sams-own`), { requesterId: sam.uid, requesterName: "Sam", status: "pending" });
    });

    await sam.call("deleteAccount");

    // The friend keeps the answer, without Sam's name, words or id.
    const answered = await read("requests/answered-by-sam");
    assert.equal(answered.status, "approved");
    assert.doesNotMatch(JSON.stringify(answered), new RegExp(`Sam|Enjoy|${sam.uid}`));
    assert.deepEqual(await read(`users/${friend.uid}/grants/answered-by-sam`), { packageName: "com.insta", minutes: 5 });
    assert.equal((await read("requests/only-sam")).status, "expired");
    assert.equal((await read("requests/sam-and-another")).status, "pending");
    // Sam's own question goes, and so does the copy that the Bumblebee has.
    assert.equal(await read("requests/sams-own"), undefined);
    assert.equal(await read(`users/${bee.uid}/inbox/sams-own`), undefined);

    assert.equal(await read(`users/${sam.uid}`), undefined);
    assert.equal(await read(`users/${sam.uid}/private/account`), undefined);
    assert.equal(await read(`friendCodes/${code}`), undefined);
    assert.equal(await read(`heartbeats/${sam.uid}`), undefined);
    assert.equal(await read(`users/${sam.uid}/appUsage/today`), undefined);
    assert.equal(await read(`users/${sam.uid}/progress/current`), undefined);
    assert.equal(await read(`users/${sam.uid}/presets/p0`), undefined);
    assert.equal(await read(`chats/${[sam.uid, bee.uid].toSorted().join("_")}`), undefined);
    assert.deepEqual((await read(`users/${bee.uid}/private/account`)).approveeIds, []);
    assert.deepEqual((await read(`users/${friend.uid}/private/account`)).approverIds, [bystander.uid]);

    assert.equal((await outbox(bee.uid, "approver_left")).length, 1);
    assert.equal((await outbox(friend.uid, "approver_left")).length, 1);
    assert.equal((await outbox(bystander.uid)).length, 0);
    await assert.rejects(signInWithEmailAndPassword(sam.auth, sam.email, "petals-and-bees"));
  });

  test("a deletion that can't finish says so, keeps the account and tells nobody; trying again finishes it", async () => {
    const [sam, bee] = [await person("Sam"), await person("Bee")];
    await link(sam, bee);
    // Firestore refuses each write to an id like this one, so the step for Bumblebees fails.
    await admin((db) => updateDoc(doc(db, `users/${sam.uid}/private/account`), { approverIds: [bee.uid, "__refused__"] }));
    await rejects(sam.call("deleteAccount"), "failed-precondition");
    assert.ok(await read(`users/${sam.uid}`));
    assert.equal((await outbox(bee.uid, "approver_left")).length, 0);

    await admin((db) => updateDoc(doc(db, `users/${sam.uid}/private/account`), { approverIds: [bee.uid] }));
    await sam.call("deleteAccount");
    assert.equal(await read(`users/${sam.uid}`), undefined);
    assert.equal((await outbox(bee.uid, "approver_left")).length, 1);
    await assert.rejects(signInWithEmailAndPassword(sam.auth, sam.email, "petals-and-bees"));
  });

  test("deleting an account needs a recent sign-in, so a stolen token alone can't do it", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    const stale = await callAs("deleteAccount", sam.uid, { signedInAgoMs: 60 * 60_000 });
    assert.equal(stale.status, 401);
    assert.equal(stale.body.error.status, "UNAUTHENTICATED");
    assert.match(stale.body.error.message, /sign in again/);
    assert.ok(await read(`users/${sam.uid}`));
    assert.deepEqual((await read(`users/${bee.uid}/private/account`)).approveeIds, [sam.uid]);
    assert.equal((await outbox(bee.uid, "approver_left")).length, 0);
    assert.equal((await callAs("deleteAccount", sam.uid, { signedInAgoMs: 60_000 })).status, 200);
    assert.equal(await read(`users/${sam.uid}`), undefined);
  });

  test("a garden without an email, which has no way to sign in again, can still be deleted", async () => {
    const anon = await person("Anon", { anonymous: true });
    assert.equal((await callAs("deleteAccount", anon.uid, { provider: "anonymous", signedInAgoMs: 24 * 3600_000 })).status, 200);
    assert.equal(await read(`users/${anon.uid}`), undefined);
  });
});

describe("scheduled jobs", () => {
  // The emulators don't run schedules; runSchedulesForTests (emulator only) runs them as if at `now`.
  const hours = (h) => Date.now() + h * 3600_000;
  const runSchedules = (who, now) => who.call("runSchedulesForTests", { now });

  test("a removal takes effect after its day, telling only the removed Bumblebee", async () => {
    const sam = await person("Sam");
    const [bee, other] = [await person("Bee"), await person("Other")];
    await link(sam, bee);
    await link(sam, other);
    await sam.call("removeApprover", { approverUid: bee.uid });
    await runSchedules(sam, hours(23));
    assert.ok((await read(`users/${sam.uid}/private/account`)).approverIds.includes(bee.uid), "not before the day is up");

    await runSchedules(sam, hours(25));
    const account = await read(`users/${sam.uid}/private/account`);
    assert.deepEqual(account.approverIds, [other.uid]);
    assert.equal(account.pendingRemovals?.[bee.uid], undefined);
    assert.ok(!(await read(`users/${bee.uid}/private/account`)).approveeIds.includes(sam.uid));
    assert.equal(await read(`removals/${sam.uid}_${bee.uid}`), undefined);
    assert.equal((await outbox(bee.uid, "approver_left")).length, 1);
    assert.equal((await outbox(other.uid)).length, 0, "other Bumblebees are never told");
  });

  test("a Bumblebee whose account was only partly deleted can still be removed", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    // As if deleting Bee's account had failed to take Bee off Sam's list.
    await admin(async (db) => {
      await deleteDoc(doc(db, `users/${bee.uid}/private/account`));
      await deleteDoc(doc(db, `users/${bee.uid}`));
    });

    await sam.call("removeApprover", { approverUid: bee.uid });
    await runSchedules(sam, hours(25));
    assert.deepEqual((await read(`users/${sam.uid}/private/account`)).approverIds, [], "Sam's garden isn't locked by a ghost");
    assert.equal(await read(`removals/${sam.uid}_${bee.uid}`), undefined);
    assert.equal(await read(`users/${bee.uid}/private/account`), undefined, "nothing of Bee's is brought back");
    assert.equal(await read(`users/${bee.uid}`), undefined);
  });

  test("a removal that fails for any other reason is kept for the next run", async () => {
    // A removal the backend can't read the people of fails every time, standing in for a
    // passing Firestore error.
    const id = `broken-${Date.now()}`;
    await admin((db) => setDoc(doc(db, `removals/${id}`), { ownerUid: 42, beeUid: 7, effectiveAt: Timestamp.fromMillis(Date.now() - 1000) }));
    const sam = await person("Sam");
    await runSchedules(sam, hours(1));
    assert.ok(await read(`removals/${id}`), "not dropped");
    await admin((db) => deleteDoc(doc(db, `removals/${id}`)));
  });

  test("a quiet phone is reported once, vaguely, and only to that garden's Bumblebees", async () => {
    const sam = await person("Sam");
    const [bee, stranger] = [await person("Bee"), await person("Stranger")];
    await link(sam, bee);
    await admin(async (db) => {
      await setDoc(doc(db, `users/${sam.uid}/limits/com.insta`), { packageName: "com.insta", appName: "Instagram", dailyMinutes: 30, weeklyMinutes: 0 });
      await setDoc(doc(db, `heartbeats/${sam.uid}`), { at: Timestamp.now(), staleNotified: false });
    });
    await runSchedules(sam, hours(5));
    assert.equal((await outbox(bee.uid, "alert")).length, 0, "a few quiet hours are normal");

    await runSchedules(sam, hours(7));
    const alerts = (await outbox(bee.uid, "alert")).filter((a) => a.uid === sam.uid);
    assert.equal(alerts.length, 1);
    assert.doesNotMatch(alerts[0].title + alerts[0].body, /strict|battery|keeper|usage access|uninstall|accessibility/i);
    assert.equal((await outbox(stranger.uid)).length, 0);

    await runSchedules(sam, hours(8));
    assert.equal((await outbox(bee.uid, "alert")).filter((a) => a.uid === sam.uid).length, 1, "reported once");

    // Back in touch: the next silence is reported again.
    await admin((db) => setDoc(doc(db, `heartbeats/${sam.uid}`), { at: Timestamp.fromMillis(hours(9)), staleNotified: true }));
    await runSchedules(sam, hours(10));
    assert.equal((await read(`heartbeats/${sam.uid}`)).staleNotified, false);
  });

  test("a garden without Bumblebees or limits raises no alarm, and stops being looked at", async () => {
    const sam = await person("Sam");
    await admin((db) => setDoc(doc(db, `heartbeats/${sam.uid}`), { at: Timestamp.now(), staleNotified: false }));
    await runSchedules(sam, hours(7));
    assert.equal(await alertsAbout(sam.uid), 0);
    // Marked as looked at, so it leaves the quiet list instead of coming back every hour.
    assert.equal((await read(`heartbeats/${sam.uid}`)).staleNotified, true);

    // Back in touch: it may be looked at again next time it goes quiet.
    await admin((db) => setDoc(doc(db, `heartbeats/${sam.uid}`), { at: Timestamp.fromMillis(hours(9)), staleNotified: true }));
    await runSchedules(sam, hours(10));
    assert.equal((await read(`heartbeats/${sam.uid}`)).staleNotified, false);
  });

  test("quiet phones nobody looks after don't crowd out a garden with Bumblebees", async () => {
    // Older than Sam's, so the oldest-first scan reaches them first: no Bumblebees, no limits,
    // or no profile at all (anyone signed in may write their own heartbeat).
    const [loner, unlimited] = [await person("Loner"), await person("Unlimited")];
    await link(unlimited, await person("Bee"));
    const nobody = `nobody-${Date.now()}`;
    const earlier = Timestamp.fromMillis(Date.now() - 3600_000);
    await admin(async (db) => {
      for (const uid of [loner.uid, unlimited.uid, nobody]) {
        await setDoc(doc(db, `heartbeats/${uid}`), { at: earlier, staleNotified: false });
      }
    });
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    await admin(async (db) => {
      await setDoc(doc(db, `users/${sam.uid}/limits/com.insta`), { packageName: "com.insta", appName: "Instagram", dailyMinutes: 30, weeklyMinutes: 0 });
      await setDoc(doc(db, `heartbeats/${sam.uid}`), { at: Timestamp.now(), staleNotified: false });
    });

    await runSchedules(sam, hours(7));
    for (const uid of [loner.uid, unlimited.uid, nobody]) {
      assert.equal((await read(`heartbeats/${uid}`)).staleNotified, true, `${uid} leaves the quiet list`);
      assert.equal(await alertsAbout(uid), 0);
    }
    assert.equal((await outbox(bee.uid, "alert")).filter((a) => a.uid === sam.uid).length, 1);
  });

  test("unanswered requests expire on schedule, even if nobody looks", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    await admin((db) => setDoc(doc(db, `users/${sam.uid}/limits/com.insta`), {
      packageName: "com.insta", appName: "Instagram", dailyMinutes: 30, weeklyMinutes: 0,
    }));
    const { requestId } = await sam.call("createRequest", { type: "extra_time", packageName: "com.insta", minutes: 5, dayKey: today() });
    await runSchedules(sam, Date.now() + 31 * 60_000);
    assert.equal((await read(`requests/${requestId}`)).status, "expired");
    assert.equal((await read(`users/${bee.uid}/inbox/${requestId}`)).status, "expired");
  });
});

describe("invites by code can be withdrawn", () => {
  test("only the sender can cancel, and a cancelled invite can't be accepted", async () => {
    const sam = await person("Sam");
    const [bee, other] = [await person("Bee"), await person("Other")];
    await sam.call("sendInvite", { friendCode: await friendCodeOf(bee) });
    const [invite] = await outbox(bee.uid, "invite");
    await rejects(other.call("cancelInvite", { inviteId: invite.inviteId }), "not-found");
    await rejects(bee.call("cancelInvite", { inviteId: invite.inviteId }), "not-found");
    await sam.call("cancelInvite", { inviteId: invite.inviteId });
    assert.equal((await read(`invites/${invite.inviteId}`)).status, "cancelled");
    await rejects(bee.call("respondInvite", { inviteId: invite.inviteId, accept: true }), "failed-precondition");
    assert.deepEqual((await read(`users/${sam.uid}/private/account`)).approverIds, []);
  });
});

describe("every callable is safe to call wrongly", () => {
  const CALLABLES = [
    "createProfile", "createInviteLink", "previewInviteLink", "acceptInviteLink", "sendInvite", "inviteFromChat", "respondInvite", "cancelInvite",
    "removeApprover", "cancelRemoval", "stepDown", "createRequest", "decideRequest", "cancelRequest", "saveLimit",
    "emergencyUnlock", "exportMyData", "deleteAccount", "sendTestPush", "applyLimitSuggestion",
  ];

  test("nothing works without signing in", async () => {
    const app = initializeApp({ projectId: PROJECT, apiKey: "fake-api-key" }, `signed-out-${++counter}`);
    apps.push(app);
    const functions = getFunctions(app, REGION);
    connectFunctionsEmulator(functions, "127.0.0.1", 5001);
    for (const fn of CALLABLES) {
      await rejects(httpsCallable(functions, fn)({}), "unauthenticated");
    }
  });

  test("junk input is refused politely, never with an internal error", async () => {
    const junk = [null, 42, "text", [], { approverUid: { $gt: "" } }, { requestId: "../../users/x", approve: "yes" },
      { requestId: "../../users/x" }, { inviteId: "a/b", accept: true }, { approverUid: "../x" }, { approveeUid: "." },
      { friendCode: "AB/CD" }, { token: "../../x" }, { packageName: "a/b", dailyMinutes: 10, weeklyMinutes: 0 },
      { type: "extra_time", packageName: "../x", minutes: 15, dayKey: "2026-10-13" }, { minutes: -1e9, type: "x".repeat(5000) }];
    const failures = [];
    for (const fn of CALLABLES.filter((f) => f !== "deleteAccount")) {
      const someone = await person(`Junk ${fn}`);
      for (const data of junk) {
        try {
          await someone.call(fn, data);
        } catch (e) {
          if (e.code === "functions/internal" || e.code === "functions/unknown") failures.push(`${fn}(${JSON.stringify(data).slice(0, 40)}): ${e.code} ${e.message}`);
        }
      }
    }
    assert.deepEqual(failures, []);
  });

  test("deleting an account twice is harmless", async () => {
    const sam = await person("Sam");
    await sam.call("deleteAccount");
    // The old sign-in still works for a moment; a second delete finds nothing and changes nothing.
    await sam.call("deleteAccount").catch((e) => assert.notEqual(e.code, "functions/internal"));
    assert.equal(await read(`users/${sam.uid}`), undefined);
    assert.equal(await read(`users/${sam.uid}/private/account`), undefined);
  });
});

describe("suggested limits", () => {
  const chatIdOf = (a, b) => [a.uid, b.uid].sort().join("_");
  const looser = { packageName: "com.insta", appName: "Instagram", dailyMinutes: 90, weeklyMinutes: 0 };

  /** Sam with an hour's limit on Instagram, Bee as Sam's Bumblebee, and Sam as Flower's Bumblebee. */
  async function circle() {
    const [sam, bee, flower] = [await person("Sam"), await person("Bee"), await person("Flower")];
    await link(sam, bee);
    await link(flower, sam);
    await admin((db) => setDoc(doc(db, `users/${sam.uid}/limits/com.insta`), { packageName: "com.insta", appName: "Instagram", dailyMinutes: 60, weeklyMinutes: 0 }));
    return { sam, bee, flower };
  }

  async function card(from, to, mode, limit) {
    const ref = await admin((db) => addDoc(collection(db, `chats/${chatIdOf(from, to)}/messages`), {
      senderId: from.uid, kind: "limit", mode, limit, createdAt: serverTimestamp(),
    }));
    return { chatId: chatIdOf(from, to), messageId: ref.id };
  }

  test("a Bumblebee's suggestion applies as sent, even looser, with no question", async () => {
    const { sam, bee } = await circle();
    await sam.call("applyLimitSuggestion", await card(bee, sam, "suggested", { ...looser, appName: "Insta (renamed)" }));
    const saved = await read(`users/${sam.uid}/limits/com.insta`);
    assert.equal(saved.dailyMinutes, 90);
    // The limit keeps the name it was planted under.
    assert.equal(saved.appName, "Instagram");
    const asked = await admin(async (db) => (await getDocs(query(collection(db, "requests"), where("requesterId", "==", sam.uid)))).size);
    assert.equal(asked, 0);
  });

  test("applying a suggestion withdraws my open questions about the same limit", async () => {
    const { sam, bee } = await circle();
    const { requestId } = await sam.call("createRequest", { type: "change_limit", packageName: "com.insta", dailyMinutes: 120, weeklyMinutes: 0, dayKey: today() });
    await admin((db) => setDoc(doc(db, `users/${sam.uid}/limits/com.tiktok`), { packageName: "com.tiktok", appName: "TikTok", dailyMinutes: 20, weeklyMinutes: 0 }));
    const other = await sam.call("createRequest", { type: "change_limit", packageName: "com.tiktok", dailyMinutes: 40, weeklyMinutes: 0, dayKey: today() });
    await sam.call("applyLimitSuggestion", await card(bee, sam, "suggested", looser));
    assert.equal((await read(`requests/${requestId}`)).status, "cancelled");
    assert.equal((await read(`users/${bee.uid}/inbox/${requestId}`)).status, "cancelled");
    // A question about another app stays open.
    assert.equal((await read(`requests/${other.requestId}`)).status, "pending");
  });

  test("a suggestion plants a limit for an app with none", async () => {
    const { sam, bee } = await circle();
    await sam.call("applyLimitSuggestion", await card(bee, sam, "suggested", { packageName: "com.tiktok", appName: "TikTok", dailyMinutes: 20, weeklyMinutes: 0 }));
    const saved = await read(`users/${sam.uid}/limits/com.tiktok`);
    assert.equal(saved.dailyMinutes, 20);
    assert.equal(saved.appName, "TikTok");
  });

  test("a suggestion from someone who isn't my Bumblebee can't skip the approval", async () => {
    const { sam, flower } = await circle();
    // Sam looks after Flower; Flower is not Sam's Bumblebee.
    await rejects(sam.call("applyLimitSuggestion", await card(flower, sam, "suggested", looser)), "permission-denied");
    assert.equal((await read(`users/${sam.uid}/limits/com.insta`)).dailyMinutes, 60);
  });

  test("only a suggestion sent to me, in my chat, applies", async () => {
    const { sam, bee } = await circle();
    const stranger = await person("Stranger");
    await rejects(sam.call("applyLimitSuggestion", await card(bee, sam, "shared", looser)), "failed-precondition");
    const mine = await card(sam, bee, "suggested", looser);
    // My own suggestion, and someone else's chat.
    await rejects(sam.call("applyLimitSuggestion", mine), "failed-precondition");
    await rejects(stranger.call("applyLimitSuggestion", await card(bee, sam, "suggested", looser)), "failed-precondition");
    await rejects(sam.call("applyLimitSuggestion", { chatId: mine.chatId, messageId: "missing" }), "failed-precondition");
    // A card that holds no limit.
    await rejects(sam.call("applyLimitSuggestion", await card(bee, sam, "suggested", { ...looser, dailyMinutes: 0 })), "failed-precondition");
    assert.equal((await read(`users/${sam.uid}/limits/com.insta`)).dailyMinutes, 60);
  });

  test("a limit card pushes which app it is for", async () => {
    const { sam, bee } = await circle();
    await card(bee, sam, "suggested", looser);
    await eventually(async () => assert.ok((await outbox(sam.uid, "chat")).some((p) => String(p.body).includes("Instagram"))));
  });

  test("the whole limit is saved as it was sent: hours, days and caps", async () => {
    const { sam, bee } = await circle();
    const full = {
      ...looser,
      schedule: { 1: [{ from: 540, to: 1260 }], 6: [{ from: 600, to: 1380 }] },
      dayMinutes: { 6: 120 },
      caps: [{ days: [1, 2, 3, 4, 5], from: 1020, to: 1320, minutes: 30 }],
    };
    await sam.call("applyLimitSuggestion", await card(bee, sam, "suggested", full));
    const saved = await read(`users/${sam.uid}/limits/com.insta`);
    assert.deepEqual(
      { dailyMinutes: saved.dailyMinutes, weeklyMinutes: saved.weeklyMinutes, schedule: saved.schedule, dayMinutes: saved.dayMinutes, caps: saved.caps },
      { dailyMinutes: 90, weeklyMinutes: 0, schedule: full.schedule, dayMinutes: full.dayMinutes, caps: full.caps },
    );
  });

  test("a suggestion is an approval once: it can't be applied again", async () => {
    const { sam, bee } = await circle();
    const sent = await card(bee, sam, "suggested", looser);
    await sam.call("applyLimitSuggestion", sent);
    // Sam tightens the limit again; the old suggestion can't undo that.
    await admin((db) => updateDoc(doc(db, `users/${sam.uid}/limits/com.insta`), { dailyMinutes: 30 }));
    await rejects(sam.call("applyLimitSuggestion", sent), "failed-precondition", /already applied/);
    assert.equal((await read(`users/${sam.uid}/limits/com.insta`)).dailyMinutes, 30);
  });

  test("a suggestion more than a week old no longer applies", async () => {
    const { sam, bee } = await circle();
    const ref = await admin((db) => addDoc(collection(db, `chats/${chatIdOf(bee, sam)}/messages`), {
      senderId: bee.uid, kind: "limit", mode: "suggested", limit: looser, createdAt: Timestamp.fromMillis(Date.now() - 8 * 24 * 60 * 60_000),
    }));
    await rejects(sam.call("applyLimitSuggestion", { chatId: chatIdOf(bee, sam), messageId: ref.id }), "failed-precondition", /week old/);
  });

  test("a closed chat, or someone who is no longer my Bumblebee, can't approve", async () => {
    const { sam, bee } = await circle();
    const closedCard = await card(bee, sam, "suggested", looser);
    await admin((db) => updateDoc(doc(db, `chats/${closedCard.chatId}`), { closed: true }));
    await rejects(sam.call("applyLimitSuggestion", closedCard), "failed-precondition");

    const other = await circle();
    const sent = await card(other.bee, other.sam, "suggested", looser);
    // Bee stops being Sam's Bumblebee, but the chat stays open.
    await admin((db) => updateDoc(doc(db, `users/${other.sam.uid}/private/account`), { approverIds: [] }));
    await rejects(other.sam.call("applyLimitSuggestion", sent), "permission-denied");
    assert.equal((await read(`users/${other.sam.uid}/limits/com.insta`)).dailyMinutes, 60);
  });
});

describe("cases the app meets less often", () => {
  async function gardenWithLimit() {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    await admin((db) => setDoc(doc(db, `users/${sam.uid}/limits/com.insta`), {
      packageName: "com.insta", appName: "Instagram", dailyMinutes: 30, weeklyMinutes: 0,
    }));
    return { sam, bee };
  }

  test("a request for a day far from today is refused", async () => {
    const { sam } = await gardenWithLimit();
    await rejects(sam.call("createRequest", { type: "extra_time", packageName: "com.insta", minutes: 5, dayKey: "2020-01-01" }), "invalid-argument");
  });

  test("ten open questions at once are the most", async () => {
    const { sam, bee } = await gardenWithLimit();
    await admin(async (db) => {
      for (let i = 0; i < 10; i++) {
        await addDoc(collection(db, "requests"), {
          requesterId: sam.uid, requesterName: "Sam", type: "extra_time", packageName: `com.app${i}`, appName: `App ${i}`,
          minutes: 5, message: "", status: "pending", approverIds: [bee.uid], dayKey: today(), createdAt: Timestamp.now(),
        });
      }
    });
    await rejects(sam.call("createRequest", { type: "extra_time", packageName: "com.insta", minutes: 5, dayKey: today() }), "resource-exhausted");
  });

  test("a limit change reads as people say it, with how the day stands", async () => {
    const { sam, bee } = await gardenWithLimit();
    await sam.call("createRequest", {
      type: "change_limit", packageName: "com.insta", dailyMinutes: 90, weeklyMinutes: 600,
      dayMinutes: { 6: 120, 7: 120 }, dayKey: today(), usedMinutes: 45,
    });
    const [push] = await outbox(bee.uid, "request_new");
    assert.match(push.title, /1h 30m a day/);
    assert.match(push.title, /2h at weekends/);
    assert.match(push.title, /10h a week/);
    // The phone didn't say what was allowed, so only the time used is told.
    assert.match(push.body, /Used 45m today\./);
  });

  test("answering a request that's gone says so, and cancelling an answered one changes nothing", async () => {
    const { sam, bee } = await gardenWithLimit();
    await rejects(bee.call("decideRequest", { requestId: "no-such-request", approve: true }), "not-found");

    const { requestId } = await sam.call("createRequest", { type: "extra_time", packageName: "com.insta", minutes: 5, dayKey: today() });
    await bee.call("decideRequest", { requestId, approve: true });
    assert.deepEqual(await sam.call("cancelRequest", { requestId }), { ok: true });
    assert.equal((await read(`requests/${requestId}`)).status, "approved");
    await rejects(bee.call("cancelRequest", { requestId }), "not-found");
  });

  test("a second protection alert soon after the first tells nobody again", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    await admin((db) => addDoc(collection(db, `users/${sam.uid}/alerts`), { kind: "protection_off" }));
    await eventually(async () => assert.equal((await outbox(bee.uid, "alert")).length, 1));
    await admin((db) => addDoc(collection(db, `users/${sam.uid}/alerts`), { kind: "protection_off" }));
    // The alert is deleted once the trigger has handled it.
    await eventually(async () => assert.equal(await admin(async (db) => (await getDocs(collection(db, `users/${sam.uid}/alerts`))).size), 0));
    assert.equal((await outbox(bee.uid, "alert")).length, 1);
  });

  test("a GIF is pushed as a GIF", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    const chatId = [sam.uid, bee.uid].toSorted().join("_");
    await admin((db) => addDoc(collection(db, `chats/${chatId}/messages`), {
      senderId: sam.uid, kind: "image", path: `chats/${chatId}/${sam.uid}/dance1234.gif`, width: 100, height: 100, gif: true, createdAt: serverTimestamp(),
    }));
    const [push] = await eventually(async () => {
      const sent = await outbox(bee.uid, "chat");
      assert.equal(sent.length, 1);
      return sent;
    });
    assert.equal(push.body, "GIF");
  });

  test("an invite link from someone I already look after says so, and can't be accepted", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    const { token } = await sam.call("createInviteLink");
    assert.equal((await bee.call("previewInviteLink", { token })).status, "already");
    await rejects(bee.call("acceptInviteLink", { token }), "already-exists");
    await rejects(bee.call("previewInviteLink", { token: "AbCdEfGh12345678" }), "not-found");
  });

  test("only the invited person can answer an invite", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    const stranger = await person("Stranger");
    await sam.call("sendInvite", { friendCode: await friendCodeOf(bee) });
    const [{ inviteId }] = await outbox(bee.uid, "invite");
    await rejects(stranger.call("respondInvite", { inviteId, accept: true }), "not-found");
    await bee.call("respondInvite", { inviteId, accept: true });
  });

  test("an offline unlock ended early stays ended, and a retried report counts once", async () => {
    const sam = await person("Sam");
    const bee = await person("Bee");
    await link(sam, bee);
    const startedAt = Date.now() - 10 * 60_000;
    const endedAt = startedAt + 5 * 60_000;
    const report = { minutes: 15, reason: "Was offline and needed maps", startedAt, endedAt, reportId: "offline-report-0001" };
    const first = await sam.call("emergencyUnlock", report);
    assert.equal(first.until, endedAt);
    const again = await sam.call("emergencyUnlock", report);
    assert.equal(again.remaining, 0);
    assert.equal((await outbox(bee.uid, "emergency")).length, 1);
    assert.equal((await read(`users/${sam.uid}/private/account`)).emergencyUntil.toMillis(), endedAt);
  });

  test("a late offline report leaves the unlock that is on now as it is", async () => {
    const sam = await person("Sam");
    const now = await sam.call("emergencyUnlock", { minutes: 30, reason: "Need maps to find the vet", packageName: "com.maps" });
    await sam.call("emergencyUnlock", {
      minutes: 15, reason: "Was offline and needed music", packageName: "com.music",
      startedAt: Date.now() - 5 * 60_000, reportId: "offline-report-0002",
    });
    const account = await read(`users/${sam.uid}/private/account`);
    assert.equal(account.emergencyPackage, "com.maps");
    assert.equal(account.emergencyUntil.toMillis(), now.until);
  });

  test("a profile from an older version moves its private fields to the account", async () => {
    const sam = await person("Sam");
    const heartbeat = Timestamp.fromMillis(Date.now() - 3600_000);
    // Older versions kept these on the public profile.
    await admin((db) => updateDoc(doc(db, `users/${sam.uid}`), {
      friendCode: "OLDCODE1", strictMode: true, privacy: { shareUsage: false }, lastHeartbeat: heartbeat, staleNotified: true,
    }));
    const done = await sam.call("runSchedulesForTests", { now: Date.now() });
    assert.ok(done.migrated >= 1);

    const profile = await read(`users/${sam.uid}`);
    for (const field of ["friendCode", "strictMode", "privacy", "lastHeartbeat", "staleNotified"]) assert.equal(profile[field], undefined, field);
    const account = await read(`users/${sam.uid}/private/account`);
    assert.equal(account.friendCode, "OLDCODE1");
    assert.equal(account.strictMode, true);
    assert.deepEqual(account.privacy, { shareLimits: true, shareTime: false, shareApps: false, shareProgress: false });
    assert.deepEqual(account.pendingRemovals, {});
    // The phone's last sign of life moves too. It's recent, so the same run counts the phone as back.
    const beat = await read(`heartbeats/${sam.uid}`);
    assert.equal(beat.at.toMillis(), heartbeat.toMillis());
    assert.equal(beat.staleNotified, false);
  });
});
