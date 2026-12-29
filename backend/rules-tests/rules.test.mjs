// Security rules tests. Run with `npm run test:rules` (starts the Firestore emulator).
import { after, before, beforeEach, describe, test } from "node:test";
import { readFileSync } from "node:fs";
import { assertFails, assertSucceeds, initializeTestEnvironment } from "@firebase/rules-unit-testing";
import { addDoc, collection, deleteDoc, deleteField, doc, getDoc, getDocs, serverTimestamp, setDoc, setLogLevel, Timestamp, updateDoc } from "firebase/firestore";

// Denied writes are what these tests expect; the SDK would log each one as a warning.
setLogLevel("error");

let env;

before(async () => {
  env = await initializeTestEnvironment({
    projectId: "demo-meadow",
    firestore: { rules: readFileSync(new URL("../firestore.rules", import.meta.url), "utf8") },
  });
});

after(async () => {
  await env.cleanup();
});

/** The public name card. */
const profile = (overrides = {}) => ({
  displayName: "Sam",
  flower: "🌼",
  avatarColor: "leaf",
  photoUrl: null,
  bio: "",
  ...overrides,
});

/** Everything owner-only. */
const account = (overrides = {}) => ({
  approverIds: [],
  approveeIds: [],
  pushIds: ["phone"],
  friendCode: "ABC234",
  strictMode: false,
  privacy: { shareLimits: false, shareTime: false, shareApps: false, shareProgress: false },
  pendingRemovals: {},
  ...overrides,
});

const limit = (daily, weekly = 0) => ({ packageName: "com.insta", appName: "Instagram", dailyMinutes: daily, weeklyMinutes: weekly });

/** sam is looked after by bee (and bee2); stranger has nothing to do with them. */
const EVERYTHING = { shareLimits: true, shareTime: true, shareApps: true, shareProgress: true };

async function seed({ samHasBee = true, privacy = EVERYTHING } = {}) {
  await env.clearFirestore();
  await env.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await setDoc(doc(db, "users/sam"), profile());
    await setDoc(doc(db, "users/sam/private/account"), account({ approverIds: samHasBee ? ["bee", "bee2"] : [], privacy }));
    for (const bee of ["bee", "bee2"]) {
      await setDoc(doc(db, `users/${bee}`), profile({ displayName: bee }));
      await setDoc(doc(db, `users/${bee}/private/account`), account({ approveeIds: samHasBee ? ["sam"] : [] }));
    }
    await setDoc(doc(db, "users/stranger"), profile({ displayName: "Stranger" }));
    await setDoc(doc(db, "users/stranger/private/account"), account());
    await setDoc(doc(db, "users/sam/usage/today"), { dayKey: "2026-10-12", totalMinutes: 42 });
    await setDoc(doc(db, "users/sam/appUsage/today"), { dayKey: "2026-10-12", apps: [] });
    await setDoc(doc(db, "users/sam/progress/current"), { weekChange: -10, calmerWeeks: 1, keptDays: 5, limitDays: 7 });
    await setDoc(doc(db, "users/sam/limits/com.insta"), limit(30, 300));
    await setDoc(doc(db, "users/sam/grants/g1"), { packageName: "com.insta", minutes: 15, dayKey: "2026-10-12" });
    await setDoc(doc(db, "requests/r1"), { requesterId: "sam", approverIds: ["bee", "bee2"], status: "pending" });
    await setDoc(doc(db, "users/bee/inbox/r1"), { requesterId: "sam", status: "pending" });
    await setDoc(doc(db, "heartbeats/sam"), { at: Timestamp.now(), staleNotified: false });
    await setDoc(doc(db, "chats/bee_sam"), { participants: ["bee", "sam"], names: {}, flowers: {} });
    await setDoc(doc(db, "inviteLinks/AbCdEfGh12345678"), { ownerUid: "sam" });
  });
}

const as = (uid) => env.authenticatedContext(uid).firestore();

describe("profiles", () => {
  beforeEach(() => seed());

  test("you, your Bumblebees and the people you look after can read a profile", async () => {
    await assertSucceeds(getDoc(doc(as("sam"), "users/sam")));
    await assertSucceeds(getDoc(doc(as("bee"), "users/sam")));
    await assertSucceeds(getDoc(doc(as("sam"), "users/bee")));
    await assertFails(getDoc(doc(as("stranger"), "users/sam")));
    await assertFails(getDoc(doc(env.unauthenticatedContext().firestore(), "users/sam")));
  });

  test("you can edit your name card within limits, and it holds nothing else", async () => {
    const me = doc(as("sam"), "users/sam");
    await assertSucceeds(updateDoc(me, { displayName: "Sammy", flower: "🐝", avatarColor: "honey", bio: "Growing calmer days" }));
    await assertSucceeds(updateDoc(me, { photoUrl: null }));
    await assertFails(updateDoc(me, { displayName: "" }));
    await assertFails(updateDoc(me, { bio: "x".repeat(81) }));
    // Settings and status can't be put where the circle could read them.
    for (const field of ["strictMode", "privacy", "protection", "lastHeartbeat", "friendCode", "emergencyUntil"]) {
      await assertFails(updateDoc(me, { [field]: true }));
    }
    await assertFails(updateDoc(doc(as("stranger"), "users/sam"), { displayName: "Hacked" }));
  });

  test("a photo can only be your own upload, so no other server learns when your circle sees it", async () => {
    const me = doc(as("sam"), "users/sam");
    // This project's default bucket, under either name Firebase gives it.
    const storage = "https://firebasestorage.googleapis.com/v0/b/demo-meadow.firebasestorage.app/o";
    await assertSucceeds(updateDoc(me, { photoUrl: `${storage}/avatars%2Fsam?alt=media&token=0a1b-2c3d#v=1760000000000` }));
    await assertSucceeds(updateDoc(me, { photoUrl: "https://firebasestorage.googleapis.com/v0/b/demo-meadow.appspot.com/o/avatars%2Fsam?alt=media" }));
    await assertSucceeds(updateDoc(me, { photoUrl: "http://10.0.2.2:9199/v0/b/demo-meadow.appspot.com/o/avatars%2Fsam?alt=media&token=1f" }));
    for (const url of [
      "https://example.com/a.jpg",
      // Another project's bucket would log every view for whoever owns it.
      "https://firebasestorage.googleapis.com/v0/b/evil-project.firebasestorage.app/o/avatars%2Fsam?alt=media",
      "https://firebasestorage.googleapis.com/v0/b/evil-project.appspot.com/o/avatars%2Fsam?alt=media",
      "https://firebasestorage.googleapis.com/v0/b/demo-meadow-evil.appspot.com/o/avatars%2Fsam?alt=media",
      "https://firebasestorage.googleapis.com/v0/b/evil.demo-meadow.appspot.com/o/avatars%2Fsam?alt=media",
      "https://firebasestorage.googleapis.com/v0/b/demo-meadow.evil.app/o/avatars%2Fsam?alt=media",
      "http://127.0.0.1:9199/v0/b/evil-project.appspot.com/o/avatars%2Fsam?alt=media",
      `${storage}/avatars%2Fbee?alt=media&token=0a1b`,
      `${storage}/exports%2Fsam%2Fmeadow-1.json?alt=media`,
      `https://firebasestorage.googleapis.com.evil.dev/v0/b/x/o/avatars%2Fsam?alt=media`,
      `http://192.168.1.20:9199/v0/b/x/o/avatars%2Fsam?alt=media`,
      `${storage}/avatars%2Fsam?alt=media&token=0a1b&callback=https://evil.dev`,
    ]) {
      await assertFails(updateDoc(me, { photoUrl: url }));
    }
  });

  test("profiles and Bumblebee lists are only created by the backend", async () => {
    await assertFails(setDoc(doc(as("new"), "users/new"), profile()));
    await assertFails(deleteDoc(doc(as("sam"), "users/sam")));
    await assertFails(updateDoc(doc(as("sam"), "users/sam/private/account"), { approverIds: [] }));
    await assertFails(updateDoc(doc(as("stranger"), "users/stranger/private/account"), { approveeIds: ["sam"] }));
    await assertFails(setDoc(doc(as("new"), "users/new/private/account"), account()));
  });

  test("who looks after whom stays private", async () => {
    await assertSucceeds(getDoc(doc(as("sam"), "users/sam/private/account")));
    await assertFails(getDoc(doc(as("bee"), "users/sam/private/account")));
    await assertFails(getDoc(doc(as("sam"), "users/bee/private/account")));
    // Bumblebees of the same person can't see each other.
    await assertFails(getDoc(doc(as("bee"), "users/bee2")));
  });

  test("you can update your own settings, nothing the backend keeps", async () => {
    const mine = doc(as("sam"), "users/sam/private/account");
    await assertSucceeds(updateDoc(mine, { pushIds: ["a", "b"], theme: "lavender", darkMode: "system" }));
    const choices = { shareLimits: true, shareTime: false, shareApps: true, shareProgress: false };
    await assertSucceeds(updateDoc(mine, { privacy: choices }));
    // The one choice from before they were split is gone.
    await assertFails(updateDoc(mine, { privacy: { shareUsage: false } }));
    await assertFails(updateDoc(mine, { privacy: { ...choices, sneaky: true } }));
    await assertFails(updateDoc(mine, { privacy: { ...choices, shareTime: "yes" } }));
    await assertFails(updateDoc(mine, { privacy: "everything" }));
    await assertFails(updateDoc(mine, { pushIds: Array.from({ length: 11 }, (_, i) => `t${i}`) }));
    for (const field of ["friendCode", "pendingRemovals", "emergencyUses", "lastAlertAt"]) {
      await assertFails(updateDoc(mine, { [field]: field === "friendCode" ? "MINE11" : { sneaky: 1 } }));
    }
    await assertFails(updateDoc(doc(as("bee"), "users/sam/private/account"), { pushIds: [] }));
  });

  test("strict mode goes on and off without asking anyone, and nobody else can see it", async () => {
    const mine = doc(as("sam"), "users/sam/private/account");
    await assertSucceeds(updateDoc(mine, { strictMode: true }));
    await assertSucceeds(updateDoc(mine, { strictMode: false }));
    await assertFails(updateDoc(mine, { strictMode: "off" }));
    await assertFails(getDoc(doc(as("bee"), "users/sam/private/account")));
  });

  test("an emergency unlock can be ended from the phone but never started or extended", async () => {
    const mine = doc(as("sam"), "users/sam/private/account");
    await assertSucceeds(updateDoc(mine, { emergencyUntil: serverTimestamp() }));
    const future = Timestamp.fromMillis(Date.now() + 60 * 60_000);
    await assertFails(updateDoc(mine, { emergencyUntil: future }));
    await assertFails(updateDoc(mine, { emergencyUses: [] }));
  });

  test("a heartbeat is always the present moment, and only the backend reads it", async () => {
    const sam = doc(as("sam"), "heartbeats/sam");
    await assertSucceeds(updateDoc(sam, { at: serverTimestamp() }));
    await assertFails(updateDoc(sam, { at: Timestamp.fromMillis(Date.UTC(2100, 0, 1)) }));
    await assertFails(updateDoc(sam, { at: serverTimestamp(), staleNotified: true }));
    await assertFails(getDoc(sam));
    await assertFails(getDoc(doc(as("bee"), "heartbeats/sam")));
    await assertFails(updateDoc(doc(as("bee"), "heartbeats/sam"), { at: serverTimestamp() }));
    await assertSucceeds(setDoc(doc(as("bee"), "heartbeats/bee"), { at: serverTimestamp(), staleNotified: false }));
    await assertFails(setDoc(doc(as("bee2"), "heartbeats/bee2"), { at: serverTimestamp(), staleNotified: true }));
  });
});

describe("limits", () => {
  test("tightening is always allowed", async () => {
    await seed();
    const ref = doc(as("sam"), "users/sam/limits/com.insta");
    await assertSucceeds(setDoc(ref, limit(20, 300)));
    await assertSucceeds(setDoc(ref, limit(20, 200)));
  });

  test("loosening or removing needs a Bumblebee's yes", async () => {
    await seed();
    const ref = doc(as("sam"), "users/sam/limits/com.insta");
    await assertFails(setDoc(ref, limit(45, 300)));
    await assertFails(setDoc(ref, limit(30, 0)));
    await assertFails(setDoc(ref, limit(0, 300)));
    await assertFails(deleteDoc(ref));
  });

  test("with Bumblebees an app keeps its name, so a request can't pass it off as another", async () => {
    await seed();
    const ref = doc(as("sam"), "users/sam/limits/com.insta");
    // Even a stricter (or unchanged) limit can't rename the app.
    await assertFails(setDoc(ref, { ...limit(20, 300), appName: "Calculator" }));
    await assertFails(setDoc(ref, { ...limit(30, 300), appName: "Calculator" }));
    await assertFails(updateDoc(ref, { appName: "Calculator" }));
    await assertSucceeds(setDoc(ref, limit(20, 300)));
  });

  test("limits hold nothing but the limit", async () => {
    await seed();
    const ref = doc(as("sam"), "users/sam/limits/com.insta");
    await assertSucceeds(setDoc(ref, { ...limit(20, 300), updatedAt: serverTimestamp() }));
    await assertFails(setDoc(ref, { ...limit(20, 300), label: "Calculator" }));
    await assertFails(updateDoc(ref, { label: "Calculator" }));
    const tok = doc(as("sam"), "users/sam/limits/com.tok");
    await assertFails(setDoc(tok, { ...limit(15), packageName: "com.tok", label: "Calculator" }));
    await assertSucceeds(setDoc(tok, { ...limit(15), packageName: "com.tok", createdAt: serverTimestamp(), updatedAt: serverTimestamp() }));
    await seed({ samHasBee: false });
    await assertFails(setDoc(ref, { ...limit(90, 0), label: "Calculator" }));
  });

  test("a limit can hold the plant chosen for it, which changes without a Bumblebee's yes", async () => {
    await seed();
    const ref = doc(as("sam"), "users/sam/limits/com.insta");
    await assertSucceeds(updateDoc(ref, { plant: 4 }));
    await assertSucceeds(updateDoc(ref, { plant: 0 }));
    await assertSucceeds(updateDoc(ref, { plant: deleteField() }));
    await assertSucceeds(setDoc(ref, { ...limit(30, 300), plant: 2 }));
    await assertFails(updateDoc(ref, { plant: 5 }));
    await assertFails(updateDoc(ref, { plant: -1 }));
    await assertFails(updateDoc(ref, { plant: 1.5 }));
    await assertFails(updateDoc(ref, { plant: "Cosmos" }));
    await assertFails(updateDoc(ref, { plant: null }));
    // A plant doesn't make a looser limit pass.
    await assertFails(setDoc(ref, { ...limit(45, 300), plant: 1 }));
    await assertSucceeds(setDoc(doc(as("sam"), "users/sam/limits/com.tok"), { ...limit(15), packageName: "com.tok", plant: 3 }));
  });

  test("without Bumblebees you can change anything", async () => {
    await seed({ samHasBee: false });
    const ref = doc(as("sam"), "users/sam/limits/com.insta");
    await assertSucceeds(setDoc(ref, { ...limit(30, 300), appName: "Insta" }));
    await assertSucceeds(setDoc(ref, limit(90, 0)));
    await assertSucceeds(deleteDoc(ref));
  });

  test("new limits must be valid and filed under their package", async () => {
    await seed();
    await assertSucceeds(setDoc(doc(as("sam"), "users/sam/limits/com.tok"), { ...limit(15), packageName: "com.tok" }));
    await assertFails(setDoc(doc(as("sam"), "users/sam/limits/com.tok"), { ...limit(0, 0), packageName: "com.tok" }));
    await assertFails(setDoc(doc(as("sam"), "users/sam/limits/com.tok"), limit(15)));
    await assertFails(setDoc(doc(as("bee"), "users/sam/limits/com.tok"), { ...limit(15), packageName: "com.tok" }));
  });

  test("a limit is filed under an app's package or a website's domain, nothing else", async () => {
    await seed();
    for (const ok of ["site:youtube.com", "site:m.youtube.com", "site:xn--bcher-kva.de"]) {
      await assertSucceeds(setDoc(doc(as("sam"), `users/sam/limits/${ok}`), { ...limit(15), packageName: ok }));
    }
    for (const bad of ["site:YouTube.com", "site:youtube", "site:-x.com", "site:you tube.com", "site:a..com", "web:youtube.com", "Maps app", `com.${"a".repeat(200)}`]) {
      await assertFails(setDoc(doc(as("sam"), `users/sam/limits/${bad}`), { ...limit(15), packageName: bad }));
    }
  });

  test("allowed hours can be set on a new limit, but with Bumblebees only change through the backend", async () => {
    await seed();
    const evenings = { 1: [{ from: 600, to: 1320 }] };
    await assertSucceeds(setDoc(doc(as("sam"), "users/sam/limits/com.tok"), { ...limit(0), packageName: "com.tok", schedule: evenings }));
    await assertFails(setDoc(doc(as("sam"), "users/sam/limits/com.tok"), { ...limit(0), packageName: "com.tok", schedule: { 9: [] } }));
    const ref = doc(as("sam"), "users/sam/limits/com.insta");
    await assertFails(setDoc(ref, { ...limit(30, 300), schedule: evenings }));
    await assertSucceeds(setDoc(doc(as("sam"), "users/sam/limits/com.tok"), { ...limit(10), packageName: "com.tok", schedule: evenings }));
    await seed({ samHasBee: false });
    await assertSucceeds(setDoc(ref, { ...limit(30, 300), schedule: evenings }));
  });

  test("days' own limits and caps can be set on a new limit, but with Bumblebees only change through the backend", async () => {
    await seed();
    const weekend = { 6: 120, 7: 120 };
    const caps = [{ days: [1, 2, 3, 4, 5], from: 600, to: 960, minutes: 30 }];
    const tok = doc(as("sam"), "users/sam/limits/com.tok");
    await assertSucceeds(setDoc(tok, { ...limit(0), packageName: "com.tok", dayMinutes: weekend }));
    await assertSucceeds(setDoc(doc(as("sam"), "users/sam/limits/com.yt"), { ...limit(0), packageName: "com.yt", caps }));
    await assertFails(setDoc(doc(as("sam"), "users/sam/limits/com.x"), { ...limit(0), packageName: "com.x", dayMinutes: { 9: 10 } }));
    await assertFails(setDoc(doc(as("sam"), "users/sam/limits/com.x"), { ...limit(0), packageName: "com.x", caps: Array(7).fill(caps[0]) }));
    await assertFails(setDoc(doc(as("sam"), "users/sam/limits/com.x"), { ...limit(0), packageName: "com.x", caps: "lots" }));
    // What Bumblebees' phones read is only ever well formed: no odd minutes, no stray caps.
    for (const dayMinutes of [{ 6: -5 }, { 6: 1441 }, { 6: "two hours" }, { 6: 1.5 }, { 6: { nested: true } }]) {
      await assertFails(setDoc(doc(as("sam"), "users/sam/limits/com.x"), { ...limit(0), packageName: "com.x", dayMinutes }));
    }
    for (const cap of [
      { ...caps[0], days: [] }, { ...caps[0], days: [0] }, { ...caps[0], days: [8] }, { ...caps[0], days: ["mon"] },
      { ...caps[0], from: 960, to: 600 }, { ...caps[0], to: 2041 }, { ...caps[0], from: 1440, to: 1500 }, { ...caps[0], from: -1 },
      { ...caps[0], minutes: 0 }, { ...caps[0], minutes: 360 }, { ...caps[0], minutes: "30" },
      { ...caps[0], note: "x".repeat(100_000) }, "a cap", null,
    ]) {
      await assertFails(setDoc(doc(as("sam"), "users/sam/limits/com.x"), { ...limit(0), packageName: "com.x", caps: [caps[0], cap] }));
    }
    await assertSucceeds(setDoc(doc(as("sam"), "users/sam/limits/com.x"), { ...limit(0), packageName: "com.x", caps: Array(6).fill(caps[0]) }));
    // A cap past midnight ends on the next day, and lasts up to a day.
    await assertSucceeds(setDoc(doc(as("sam"), "users/sam/limits/com.night"), { ...limit(0), packageName: "com.night", caps: [{ ...caps[0], from: 1320, to: 1560 }] }));
    // Rules can't compare them: with Bumblebees, any change to them goes through the backend.
    await assertFails(setDoc(tok, { ...limit(0), packageName: "com.tok", dayMinutes: { 6: 60, 7: 60 } }));
    await assertFails(setDoc(tok, { ...limit(0), packageName: "com.tok", dayMinutes: weekend, caps }));
    await assertFails(setDoc(doc(as("sam"), "users/sam/limits/com.insta"), { ...limit(30, 300), caps }));
    // A tighter everyday limit with them unchanged is fine.
    await assertSucceeds(setDoc(tok, { ...limit(20), packageName: "com.tok", dayMinutes: weekend }));
    await seed({ samHasBee: false });
    await assertSucceeds(setDoc(tok, { ...limit(20), packageName: "com.tok", dayMinutes: { 6: 0 }, caps }));
  });

  test("breaks come as a pair in their ranges, and with Bumblebees a phone saves only stricter ones (#215)", async () => {
    await seed();
    const breaks = (after, rest) => ({ breakAfterMinutes: after, breakMinutes: rest });
    // Breaks alone are a limit.
    await assertSucceeds(setDoc(doc(as("sam"), "users/sam/limits/com.tok"), { ...limit(0), packageName: "com.tok", ...breaks(30, 60) }));
    for (const bad of [{ breakAfterMinutes: 30 }, { breakMinutes: 60 }, breaks(0, 60), breaks(241, 60), breaks(30, 5), breaks(30, 481), breaks(30, "1h"), breaks(1.5, 60)]) {
      await assertFails(setDoc(doc(as("sam"), "users/sam/limits/com.x"), { ...limit(30), packageName: "com.x", ...bad }));
    }
    // Rules compare breaks, so a phone saves stricter ones itself, even with Bumblebees.
    const insta = doc(as("sam"), "users/sam/limits/com.insta");
    await assertSucceeds(setDoc(insta, { ...limit(30, 300), ...breaks(30, 60) }));
    await assertSucceeds(setDoc(insta, { ...limit(30, 300), ...breaks(20, 90) }));
    await assertFails(setDoc(insta, { ...limit(30, 300), ...breaks(45, 90) }), "a later break needs a yes");
    await assertFails(setDoc(insta, { ...limit(30, 300), ...breaks(20, 60) }), "a shorter break needs a yes");
    await assertFails(setDoc(insta, limit(30, 300)), "no breaks needs a yes");
    await seed({ samHasBee: false });
    await assertSucceeds(setDoc(insta, limit(30, 300)));
  });

  test("Bumblebees can see what's shared; strangers can't, and extra time stays private", async () => {
    await seed();
    await assertSucceeds(getDoc(doc(as("bee"), "users/sam/appUsage/today")));
    await assertSucceeds(getDoc(doc(as("bee"), "users/sam/progress/current")));
    await assertFails(getDoc(doc(as("stranger"), "users/sam/appUsage/today")));
    await assertFails(getDoc(doc(as("stranger"), "users/sam/progress/current")));
    await assertSucceeds(getDoc(doc(as("bee"), "users/sam/limits/com.insta")));
    await assertFails(getDoc(doc(as("bee"), "users/sam/grants/g1")));
    await assertSucceeds(getDoc(doc(as("sam"), "users/sam/grants/g1")));
    await assertSucceeds(getDoc(doc(as("bee"), "users/sam/usage/today")));
    await assertFails(getDoc(doc(as("stranger"), "users/sam/limits/com.insta")));
    await assertFails(getDoc(doc(as("stranger"), "users/sam/usage/today")));
  });

  // Each shared part, and the choice that keeps it private.
  const PARTS = [
    ["shareLimits", "users/sam/limits/com.insta"],
    ["shareTime", "users/sam/usage/today"],
    ["shareApps", "users/sam/appUsage/today"],
    ["shareProgress", "users/sam/progress/current"],
  ];

  test("each part is kept private on its own; the rest stay shared", async () => {
    for (const [choice, hidden] of PARTS) {
      await seed({ privacy: { ...EVERYTHING, [choice]: false } });
      for (const [other, path] of PARTS) {
        const read = getDoc(doc(as("bee"), path));
        await (other === choice ? assertFails(read) : assertSucceeds(read));
        await assertSucceeds(getDoc(doc(as("sam"), path)));
      }
      await assertFails(getDocs(collection(as("bee"), hidden.split("/").slice(0, -1).join("/"))));
    }
  });

  test("a choice never made shares nothing", async () => {
    await seed({ privacy: {} });
    for (const path of ["users/sam/limits/com.insta", "users/sam/usage/today", "users/sam/appUsage/today", "users/sam/progress/current"]) {
      await assertFails(getDoc(doc(as("bee"), path)));
      await assertSucceeds(getDoc(doc(as("sam"), path)));
    }
  });

  test("a part that isn't shared can't be put back, and can still be taken down", async () => {
    const copies = {
      shareTime: { dayKey: "2026-10-13", totalMinutes: 3 },
      shareApps: { dayKey: "2026-10-13", apps: [] },
      shareProgress: { weekChange: null, calmerWeeks: 0, keptDays: 0, limitDays: 0 },
    };
    const written = PARTS.filter(([choice]) => choice in copies);
    for (const [choice, path] of written) {
      await seed({ privacy: { ...EVERYTHING, [choice]: false } });
      const sam = as("sam");
      // Over what is there, and anew once it is taken down.
      await assertFails(setDoc(doc(sam, path), copies[choice]));
      await assertSucceeds(deleteDoc(doc(sam, path)));
      await assertFails(setDoc(doc(sam, path), copies[choice]));
      for (const [other, otherPath] of written) {
        if (other !== choice) await assertSucceeds(setDoc(doc(sam, otherPath), copies[other]));
      }
    }
  });

  test("only today's copy of time and top apps is kept; earlier days never leave the phone", async () => {
    await seed();
    const sam = as("sam");
    for (const part of ["usage", "appUsage"]) {
      const data = part === "usage" ? { dayKey: "2026-10-13", totalMinutes: 3 } : { dayKey: "2026-10-13", apps: [] };
      await assertFails(setDoc(doc(sam, `users/sam/${part}/2026-10-13`), data));
      await assertSucceeds(setDoc(doc(sam, `users/sam/${part}/today`), data));
    }
    await assertFails(setDoc(doc(sam, "users/sam/usage/today"), { dayKey: "2026-10-13", totalMinutes: 1441 }));
    await assertFails(setDoc(doc(sam, "users/sam/usage/today"), { dayKey: "2026-10-13", totalMinutes: -1 }));
    await assertFails(setDoc(doc(sam, "users/sam/usage/today"), { dayKey: "x".repeat(11), totalMinutes: 1 }));
  });

  test("each shared part holds only what it's for, and only its owner writes or removes it", async () => {
    await seed();
    const sam = as("sam");
    await assertSucceeds(setDoc(doc(sam, "users/sam/usage/today"), { dayKey: "2026-10-13", totalMinutes: 3, updatedAt: serverTimestamp() }));
    // Today's apps can't ride along with the total: they have a choice of their own.
    await assertFails(setDoc(doc(sam, "users/sam/usage/today"), { dayKey: "2026-10-13", totalMinutes: 3, apps: [] }));
    await assertFails(setDoc(doc(sam, "users/sam/usage/today"), { dayKey: "2026-10-13", totalMinutes: "3" }));
    const apps = Array.from({ length: 15 }, (_, i) => ({ packageName: `p${i}`, appName: "App", minutes: 1 }));
    await assertSucceeds(setDoc(doc(sam, "users/sam/appUsage/today"), { dayKey: "2026-10-13", apps, updatedAt: serverTimestamp() }));
    await assertFails(setDoc(doc(sam, "users/sam/appUsage/today"), { dayKey: "2026-10-13", apps: [...apps, apps[0]] }));
    await assertFails(setDoc(doc(sam, "users/sam/appUsage/today"), { dayKey: "2026-10-13", apps, totalMinutes: 3 }));
    const progress = { weekChange: null, calmerWeeks: 0, keptDays: 0, limitDays: 0, updatedAt: serverTimestamp() };
    await assertSucceeds(setDoc(doc(sam, "users/sam/progress/current"), progress));
    await assertFails(setDoc(doc(sam, "users/sam/progress/current"), { ...progress, totalMinutes: 3 }));
    await assertFails(setDoc(doc(sam, "users/sam/progress/current"), { ...progress, weekChange: "-10" }));
    await assertFails(setDoc(doc(sam, "users/sam/progress/other"), progress));
    for (const path of ["users/sam/usage/today", "users/sam/appUsage/today", "users/sam/progress/current"]) {
      await assertFails(deleteDoc(doc(as("bee"), path)));
      await assertSucceeds(deleteDoc(doc(sam, path)));
    }
  });

  test("extra time can't be granted from a phone", async () => {
    await seed();
    await assertFails(setDoc(doc(as("sam"), "users/sam/grants/mine"), { packageName: "com.insta", minutes: 600, dayKey: "2026-10-12" }));
    await assertFails(setDoc(doc(as("bee"), "users/sam/grants/mine"), { packageName: "com.insta", minutes: 600, dayKey: "2026-10-12" }));
  });

  test("the reasons of a grant are the backend's to write (#254)", async () => {
    await seed();
    await assertSucceeds(getDoc(doc(as("sam"), "users/sam/grants/g1")));
    await assertFails(updateDoc(doc(as("sam"), "users/sam/grants/g1"), { reasons: ["day", "week", "hours", "cap", "break"] }));
    await assertFails(setDoc(doc(as("sam"), "requests/x"), { requesterId: "sam", reasons: ["week"] }));
    await assertFails(updateDoc(doc(as("bee"), "users/bee/inbox/r1"), { reasons: ["week"] }));
  });
});

describe("limit presets", () => {
  beforeEach(() => seed());

  const preset = (overrides = {}) => ({ name: "No nights", limit: { dailyMinutes: 60, weeklyMinutes: 0 }, createdAt: serverTimestamp(), ...overrides });

  test("you save, read and delete your own presets; nobody else sees them, not even your Bumblebees", async () => {
    const ref = doc(as("sam"), "users/sam/presets/p0");
    await assertSucceeds(setDoc(ref, preset()));
    await assertSucceeds(getDoc(ref));
    await assertSucceeds(getDocs(collection(as("sam"), "users/sam/presets")));
    for (const uid of ["bee", "stranger"]) {
      await assertFails(getDoc(doc(as(uid), "users/sam/presets/p0")));
      await assertFails(setDoc(doc(as(uid), "users/sam/presets/p1"), preset()));
      await assertFails(deleteDoc(doc(as(uid), "users/sam/presets/p0")));
    }
    await assertSucceeds(deleteDoc(ref));
  });

  test("a preset doesn't change: it's deleted and saved again", async () => {
    const ref = doc(as("sam"), "users/sam/presets/p0");
    await assertSucceeds(setDoc(ref, preset()));
    await assertFails(updateDoc(ref, { name: "Nights off" }));
    await assertFails(setDoc(ref, preset({ name: "Nights off" })));
  });

  test("there are at most 20, in places p0 to p19", async () => {
    for (const id of ["p0", "p9", "p10", "p19"]) await assertSucceeds(setDoc(doc(as("sam"), `users/sam/presets/${id}`), preset()));
    for (const id of ["p20", "p01", "p-1", "x", "p1x", "p100"]) await assertFails(setDoc(doc(as("sam"), `users/sam/presets/${id}`), preset()));
  });

  test("a preset has a name of 1 to 30 letters and a limit with no app, and nothing else", async () => {
    const ref = doc(as("sam"), "users/sam/presets/p0");
    await assertFails(setDoc(ref, preset({ name: "" })));
    await assertFails(setDoc(ref, preset({ name: "x".repeat(31) })));
    await assertFails(setDoc(ref, preset({ name: 7 })));
    await assertFails(setDoc(ref, preset({ createdAt: Timestamp.fromMillis(Date.now() - 86_400_000) })));
    await assertFails(setDoc(ref, preset({ note: "hi" })));
    await assertFails(setDoc(ref, preset({ limit: { packageName: "com.insta", appName: "Instagram", dailyMinutes: 60, weeklyMinutes: 0 } })));
    await assertFails(setDoc(ref, preset({ limit: { dailyMinutes: 60, weeklyMinutes: 0, plant: 1 } })));
    // A limit that holds nothing back, or out of range.
    await assertFails(setDoc(ref, preset({ limit: { dailyMinutes: 0, weeklyMinutes: 0 } })));
    await assertFails(setDoc(ref, preset({ limit: { dailyMinutes: 0, weeklyMinutes: 0, caps: [] } })));
    await assertFails(setDoc(ref, preset({ limit: { dailyMinutes: 5000, weeklyMinutes: 0 } })));
    await assertFails(setDoc(ref, preset({ limit: { dailyMinutes: 30, weeklyMinutes: 0, breakAfterMinutes: 30 } })));
    const day = Array.from({ length: 7 }, (_, i) => ({ from: i * 60, to: i * 60 + 30 }));
    await assertFails(setDoc(ref, preset({ limit: { dailyMinutes: 0, weeklyMinutes: 0, schedule: { 1: day } } })));
    await assertSucceeds(setDoc(ref, preset({
      name: "x".repeat(30),
      limit: {
        dailyMinutes: 0, weeklyMinutes: 300, schedule: { 1: day.slice(0, 6) }, dayMinutes: { 6: 120 },
        caps: [{ days: [1, 2, 3, 4, 5], from: 1320, to: 1560, minutes: 30 }], breakAfterMinutes: 45, breakMinutes: 15,
      },
    })));
  });
});

describe("requests, invites and links", () => {
  beforeEach(() => seed());

  test("a request is read by the asker; each Bumblebee reads only their own copy", async () => {
    await assertSucceeds(getDoc(doc(as("sam"), "requests/r1")));
    // The full request lists every Bumblebee asked, so Bumblebees never read it.
    await assertFails(getDoc(doc(as("bee"), "requests/r1")));
    await assertFails(getDoc(doc(as("stranger"), "requests/r1")));
    await assertSucceeds(getDoc(doc(as("bee"), "users/bee/inbox/r1")));
    await assertFails(getDoc(doc(as("bee2"), "users/bee/inbox/r1")));
    await assertFails(getDoc(doc(as("sam"), "users/bee/inbox/r1")));
    await assertFails(updateDoc(doc(as("bee"), "users/bee/inbox/r1"), { status: "approved" }));
    await assertFails(updateDoc(doc(as("bee"), "requests/r1"), { status: "approved" }));
    await assertFails(updateDoc(doc(as("sam"), "requests/r1"), { status: "approved" }));
  });

  test("removals and rate limits are the backend's alone", async () => {
    await assertFails(getDoc(doc(as("sam"), "removals/sam_bee")));
    await assertFails(setDoc(doc(as("sam"), "removals/sam_bee"), { ownerUid: "sam", beeUid: "bee" }));
    await assertFails(getDoc(doc(as("sam"), "rateLimits/sam")));
    await assertFails(setDoc(doc(as("sam"), "rateLimits/sam"), {}));
  });

  test("a chat picture is noted by its sender before it's uploaded, and only the backend reads the note", async () => {
    const path = "chats/bee_sam/sam/abc12345.jpg";
    const note = (uid, at = serverTimestamp(), p = path) => setDoc(doc(as(uid), `chatUploads/${p.replaceAll("/", "~")}`), { path: p, at });
    await assertSucceeds(note("sam"));
    await assertSucceeds(note("sam", serverTimestamp(), "chats/bee_sam/sam/funny123.gif"));
    // Never read, changed or removed by anyone but the backend.
    await assertFails(getDoc(doc(as("sam"), `chatUploads/${path.replaceAll("/", "~")}`)));
    await assertFails(note("sam"));
    await assertFails(deleteDoc(doc(as("sam"), `chatUploads/${path.replaceAll("/", "~")}`)));
    // Only your own folder of a chat you're in, under its own name, at the server's time.
    await assertFails(note("bee", serverTimestamp(), "chats/bee_sam/sam/other123.jpg"));
    await assertFails(note("stranger", serverTimestamp(), "chats/bee_sam/stranger/abc12345.jpg"));
    await assertFails(note("sam", Timestamp.fromMillis(Date.now() - 2 * 60 * 60_000), "chats/bee_sam/sam/early123.jpg"));
    await assertFails(note("sam", serverTimestamp(), "chats/bee_sam/sam/page1234.html"));
    await assertFails(setDoc(doc(as("sam"), "chatUploads/chats~bee_sam~sam~wrong123.jpg"), { path: "chats/bee_sam/sam/named123.jpg", at: serverTimestamp() }));
    await assertFails(setDoc(doc(as("sam"), "chatUploads/chats~bee_sam~sam~extra123.jpg"), { path: "chats/bee_sam/sam/extra123.jpg", at: serverTimestamp(), sent: true }));
    // Nor a chat that's closed.
    await env.withSecurityRulesDisabled((ctx) => setDoc(doc(ctx.firestore(), "chats/lee_sam"), { participants: ["lee", "sam"], closed: true }));
    await assertFails(note("sam", serverTimestamp(), "chats/lee_sam/sam/abc12345.jpg"));
  });

  test("invite links, friend codes and the test outbox are hidden", async () => {
    await assertFails(getDoc(doc(as("sam"), "inviteLinks/AbCdEfGh12345678")));
    await assertFails(getDoc(doc(as("stranger"), "inviteLinks/AbCdEfGh12345678")));
    await assertFails(getDoc(doc(as("stranger"), "friendCodes/ABC234")));
    await assertFails(getDoc(doc(as("sam"), "_testOutbox/x")));
  });

  test("protection alerts carry no detail about which setting changed", async () => {
    const alerts = collection(as("sam"), "users/sam/alerts");
    await assertSucceeds(addDoc(alerts, { kind: "protection_off", createdAt: serverTimestamp() }));
    await assertFails(addDoc(alerts, { kind: "protection_off", lost: ["accessibility"], createdAt: serverTimestamp() }));
    await assertFails(addDoc(alerts, { kind: "anything", createdAt: serverTimestamp() }));
    await assertFails(addDoc(collection(as("bee"), "users/sam/alerts"), { kind: "protection_off", createdAt: serverTimestamp() }));
  });

  test("protection alerts are stamped now, and none come sooner than the backend would pass on", async () => {
    const alerts = collection(as("sam"), "users/sam/alerts");
    await assertFails(addDoc(alerts, { kind: "protection_off", createdAt: Timestamp.now() }));
    await assertFails(addDoc(alerts, { kind: "protection_off" }));
    const lastAlertAt = (ms) => env.withSecurityRulesDisabled((ctx) =>
      updateDoc(doc(ctx.firestore(), "users/sam/private/account"), { lastAlertAt: Timestamp.fromMillis(ms) }));
    await lastAlertAt(Date.now() - 30_000);
    await assertFails(addDoc(alerts, { kind: "protection_off", createdAt: serverTimestamp() }));
    await lastAlertAt(Date.now() - 3 * 60_000);
    await assertSucceeds(addDoc(alerts, { kind: "protection_off", createdAt: serverTimestamp() }));
  });
});

describe("chats", () => {
  beforeEach(() => seed());

  test("only the two people in a chat can read and write it", async () => {
    await assertSucceeds(getDoc(doc(as("sam"), "chats/bee_sam")));
    await assertFails(getDoc(doc(as("stranger"), "chats/bee_sam")));
    const message = { senderId: "sam", text: "Hi 🌼", kind: "text", createdAt: serverTimestamp() };
    await assertSucceeds(addDoc(collection(as("sam"), "chats/bee_sam/messages"), message));
    await assertFails(addDoc(collection(as("stranger"), "chats/bee_sam/messages"), { ...message, senderId: "stranger" }));
  });

  test("messages can't be spoofed or dressed up as system notes", async () => {
    const messages = collection(as("sam"), "chats/bee_sam/messages");
    await assertFails(addDoc(messages, { senderId: "bee", text: "Yes!", kind: "text", createdAt: serverTimestamp() }));
    await assertFails(addDoc(messages, { senderId: "sam", text: "🌸 Bee said yes", kind: "system", createdAt: serverTimestamp() }));
    await assertFails(addDoc(messages, { senderId: "sam", text: "", kind: "text", createdAt: serverTimestamp() }));
  });

  test("a photo message points at the sender's own file in this chat, and nothing else", async () => {
    const messages = collection(as("sam"), "chats/bee_sam/messages");
    const photo = { senderId: "sam", kind: "image", path: "chats/bee_sam/sam/abc12345.jpg", width: 800, height: 600, gif: false, createdAt: serverTimestamp() };
    await assertSucceeds(addDoc(messages, photo));
    await assertSucceeds(addDoc(messages, { ...photo, path: "chats/bee_sam/sam/abc12345.gif", gif: true }));
    // Someone else's file, another chat's, or anywhere else in Storage.
    for (const path of ["chats/bee_sam/bee/abc12345.jpg", "chats/other_sam/sam/abc12345.jpg", "avatars/bee", "chats/bee_sam/sam/../bee/x.jpg", "chats/bee_sam/sam/abc12345.html"]) {
      await assertFails(addDoc(messages, { ...photo, path }));
    }
    await assertFails(addDoc(messages, { ...photo, width: 0 }));
    await assertFails(addDoc(messages, { ...photo, height: 9000 }));
    await assertFails(addDoc(messages, { ...photo, text: "caption" }));
    await assertFails(addDoc(messages, { ...photo, senderId: "bee", path: "chats/bee_sam/bee/abc12345.jpg" }));
  });

  test("a limit card holds a whole, valid limit, shared or suggested, and nothing else", async () => {
    const messages = collection(as("sam"), "chats/bee_sam/messages");
    const limit = { packageName: "com.instagram.android", appName: "Instagram", dailyMinutes: 30, weeklyMinutes: 0 };
    const card = { senderId: "sam", kind: "limit", mode: "suggested", limit, createdAt: serverTimestamp() };
    await assertSucceeds(addDoc(messages, card));
    await assertSucceeds(addDoc(messages, { ...card, mode: "shared", limit: { ...limit, caps: [{ days: [1, 2, 3, 4, 5], from: 1020, to: 1320, minutes: 30 }] } }));
    await assertSucceeds(addDoc(messages, { ...card, limit: { ...limit, packageName: "site:youtube.com", appName: "youtube.com" } }));
    // Another kind, a limit that holds nothing back or is out of range, a bad app id, or extra fields.
    await assertFails(addDoc(messages, { ...card, mode: "approved" }));
    await assertFails(addDoc(messages, { ...card, limit: { ...limit, dailyMinutes: 0 } }));
    await assertFails(addDoc(messages, { ...card, limit: { ...limit, dailyMinutes: 5000 } }));
    await assertFails(addDoc(messages, { ...card, limit: { ...limit, packageName: "../x" } }));
    await assertFails(addDoc(messages, { ...card, limit: { ...limit, createdAt: serverTimestamp() } }));
    await assertFails(addDoc(messages, { ...card, limit: "Instagram, 30m" }));
    // Words for older app versions, but not many.
    await assertSucceeds(addDoc(messages, { ...card, text: "Suggested a limit for Instagram" }));
    await assertFails(addDoc(messages, { ...card, text: "x".repeat(201) }));
    // A card that holds nothing back, or allowed hours too long to be real.
    await assertFails(addDoc(messages, { ...card, limit: { ...limit, dailyMinutes: 0, caps: [] } }));
    await assertFails(addDoc(messages, { ...card, limit: { ...limit, dailyMinutes: 0, dayMinutes: { 6: 0 } } }));
    await assertSucceeds(addDoc(messages, { ...card, limit: { ...limit, dailyMinutes: 0, dayMinutes: { 6: 60 } } }));
    const day = Array.from({ length: 7 }, (_, i) => ({ from: i * 60, to: i * 60 + 30 }));
    await assertFails(addDoc(messages, { ...card, limit: { ...limit, schedule: { 1: day } } }));
    await assertSucceeds(addDoc(messages, { ...card, limit: { ...limit, schedule: { 1: day.slice(0, 6) } } }));
    await assertFails(addDoc(messages, { ...card, senderId: "bee" }));
    await assertFails(addDoc(collection(as("stranger"), "chats/bee_sam/messages"), { ...card, senderId: "stranger" }));
  });

  test("a preset card holds a name and a whole, valid limit with no app, and nothing else", async () => {
    const messages = collection(as("sam"), "chats/bee_sam/messages");
    const card = { senderId: "sam", kind: "limit", mode: "preset", name: "No nights", limit: { dailyMinutes: 60, weeklyMinutes: 0 }, createdAt: serverTimestamp() };
    await assertSucceeds(addDoc(messages, card));
    await assertSucceeds(addDoc(messages, { ...card, text: "Shared a limit preset: No nights" }));
    await assertFails(addDoc(messages, { ...card, text: "x".repeat(201) }));
    // No name, a long one, or a limit for an app, that holds nothing back, or with extra fields.
    await assertFails(addDoc(messages, { ...card, name: "" }));
    await assertFails(addDoc(messages, { ...card, name: "x".repeat(31) }));
    const { name: _name, ...nameless } = card;
    await assertFails(addDoc(messages, nameless));
    await assertFails(addDoc(messages, { ...card, limit: { packageName: "com.insta", appName: "Instagram", dailyMinutes: 60, weeklyMinutes: 0 } }));
    await assertFails(addDoc(messages, { ...card, limit: { dailyMinutes: 0, weeklyMinutes: 0 } }));
    await assertFails(addDoc(messages, { ...card, limit: { dailyMinutes: 60, weeklyMinutes: 0, createdAt: serverTimestamp() } }));
    await assertFails(addDoc(messages, { ...card, extra: true }));
    // A shared or suggested limit card has no name, and a preset card is only a preset.
    await assertFails(addDoc(messages, { ...card, mode: "shared" }));
    await assertFails(addDoc(messages, { ...card, mode: "suggested", limit: { packageName: "com.insta", appName: "Instagram", dailyMinutes: 60, weeklyMinutes: 0 } }));
    await assertFails(addDoc(messages, { ...card, senderId: "bee" }));
  });

  test("chat summaries only change in the allowed ways", async () => {
    const chat = doc(as("sam"), "chats/bee_sam");
    await assertSucceeds(updateDoc(chat, { lastMessage: "Hi", lastMessageAt: serverTimestamp(), lastSenderId: "sam" }));
    // The app sends no words, as the backend deletes any that older apps send.
    await env.withSecurityRulesDisabled((ctx) => updateDoc(doc(ctx.firestore(), "chats/bee_sam"), { lastMessage: deleteField() }));
    await assertSucceeds(updateDoc(chat, { lastMessageAt: serverTimestamp(), lastSenderId: "sam", "lastRead.sam": serverTimestamp() }));
    await assertFails(updateDoc(chat, { lastSenderId: "bee" }));
    await assertFails(updateDoc(chat, { participants: ["sam", "stranger"] }));
    await assertSucceeds(updateDoc(chat, { "lastRead.sam": serverTimestamp() }));
    // When I last read it is now, never a time or anything else made up.
    await assertFails(updateDoc(chat, { "lastRead.sam": Timestamp.fromMillis(Date.now() + 86_400_000) }));
    await assertFails(updateDoc(chat, { "lastRead.sam": "x".repeat(10_000) }));
  });

  test("once the two part ways, the chat is closed: read-only for them, still shut to everyone else", async () => {
    await env.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), "chats/bee_sam/messages/m1"), { senderId: "bee", text: "Hi", kind: "text", createdAt: Timestamp.now() });
      await updateDoc(doc(ctx.firestore(), "chats/bee_sam"), { closed: true });
    });
    const message = (sender) => ({ senderId: sender, text: "Still there?", kind: "text", createdAt: serverTimestamp() });
    for (const uid of ["sam", "bee"]) {
      await assertSucceeds(getDoc(doc(as(uid), "chats/bee_sam")));
      await assertSucceeds(getDoc(doc(as(uid), "chats/bee_sam/messages/m1")));
      await assertFails(addDoc(collection(as(uid), "chats/bee_sam/messages"), message(uid)));
      await assertFails(updateDoc(doc(as(uid), "chats/bee_sam"), { lastMessage: "Hi", lastMessageAt: serverTimestamp(), lastSenderId: uid }));
      await assertFails(updateDoc(doc(as(uid), "chats/bee_sam"), { [`lastRead.${uid}`]: serverTimestamp() }));
      await assertFails(updateDoc(doc(as(uid), "chats/bee_sam"), { closed: false }));
    }
    await assertFails(getDoc(doc(as("stranger"), "chats/bee_sam")));
    await assertFails(getDoc(doc(as("stranger"), "chats/bee_sam/messages/m1")));

    // Joining up again opens it.
    await env.withSecurityRulesDisabled((ctx) => updateDoc(doc(ctx.firestore(), "chats/bee_sam"), { closed: false }));
    await assertSucceeds(addDoc(collection(as("bee"), "chats/bee_sam/messages"), message("bee")));
  });

  test("each person puts only their own public key on a chat, and only a key (#256)", async () => {
    const key = "A".repeat(43) + "=";
    const chat = doc(as("sam"), "chats/bee_sam");
    await assertSucceeds(updateDoc(chat, { "publicKeys.sam": key }));
    // With a message's summary, as the app sends it.
    await assertSucceeds(updateDoc(chat, { lastMessageAt: serverTimestamp(), lastSenderId: "sam", "lastRead.sam": serverTimestamp(), "publicKeys.sam": "B".repeat(43) + "=" }));
    await assertFails(updateDoc(chat, { "publicKeys.bee": key }));
    await assertFails(updateDoc(chat, { "publicKeys.sam": "short" }));
    await assertFails(updateDoc(chat, { "publicKeys.sam": "!".repeat(43) + "=" }));
    await assertFails(updateDoc(chat, { publicKeys: { sam: key, bee: key } }));
  });

  test("encrypted words are stored as ciphertext and the two public keys, nothing else (#256)", async () => {
    const messages = collection(as("sam"), "chats/bee_sam/messages");
    const key = "A".repeat(43) + "=";
    const sealed = { senderId: "sam", kind: "text", sealed: "c2VhbGVk", from: key, to: "B".repeat(43) + "=", createdAt: serverTimestamp() };
    await assertSucceeds(addDoc(messages, sealed));
    await assertSucceeds(addDoc(messages, { ...sealed, sealed: "x".repeat(8200) }));
    await assertFails(addDoc(messages, { ...sealed, sealed: "x".repeat(8201) }));
    await assertFails(addDoc(messages, { ...sealed, sealed: "" }));
    // Words in plain text don't ride along.
    await assertFails(addDoc(messages, { ...sealed, text: "Hi" }));
    await assertFails(addDoc(messages, { ...sealed, from: "not a key" }));
    const { to: _to, ...noRecipient } = sealed;
    await assertFails(addDoc(messages, noRecipient));
    await assertFails(addDoc(messages, { ...sealed, kind: "system" }));
    await assertFails(addDoc(messages, { ...sealed, senderId: "bee" }));
  });

  test("an encrypted picture's message holds its key sealed, with the two public keys (#256)", async () => {
    const messages = collection(as("sam"), "chats/bee_sam/messages");
    const picture = { senderId: "sam", kind: "image", path: "chats/bee_sam/sam/photo1234.jpg", width: 640, height: 480, gif: false, createdAt: serverTimestamp() };
    const sealedKey = { sealed: "c2VhbGVk", from: "A".repeat(43) + "=", to: "B".repeat(43) + "=" };
    await assertSucceeds(addDoc(messages, picture));
    await assertSucceeds(addDoc(messages, { ...picture, ...sealedKey }));
    await assertFails(addDoc(messages, { ...picture, ...sealedKey, sealed: "x".repeat(201) }));
    await assertFails(addDoc(messages, { ...picture, ...sealedKey, to: "not a key" }));
    const { from: _from, ...noSender } = sealedKey;
    await assertFails(addDoc(messages, { ...picture, ...noSender }));
  });

  test("you can't put words in the other person's mouth or mark their messages read", async () => {
    await env.withSecurityRulesDisabled((ctx) =>
      updateDoc(doc(ctx.firestore(), "chats/bee_sam"), { lastMessage: "Hello", lastSenderId: "bee", lastMessageAt: Timestamp.now() }));
    const chat = doc(as("sam"), "chats/bee_sam");
    await assertFails(updateDoc(chat, { lastMessage: "Sure, take the whole day off" }));
    await assertFails(updateDoc(chat, { "lastRead.bee": serverTimestamp() }));
    await assertFails(updateDoc(chat, { lastMessage: "x".repeat(141), lastMessageAt: serverTimestamp(), lastSenderId: "sam" }));
    await assertFails(updateDoc(chat, { lastMessage: "Hi", lastMessageAt: Timestamp.fromMillis(Date.now() + 86_400_000), lastSenderId: "sam" }));
    const messages = collection(as("sam"), "chats/bee_sam/messages");
    await assertFails(addDoc(messages, { senderId: "sam", text: "Back-dated", kind: "text", createdAt: Timestamp.fromMillis(0) }));
  });
});
