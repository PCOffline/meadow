import { test } from "node:test";
import assert from "node:assert/strict";
import { chatIdFor, chatOfPicture, formatMinutes, uploadId, INVITE_TOKEN_LENGTH, inviteUrl, limitText, pushText, randomFriendCode, randomInviteToken, storedAppName, summarize, withPhotoToken } from "./format";

test("formats minutes like the app does", () => {
  assert.equal(formatMinutes(0), "0m");
  assert.equal(formatMinutes(45), "45m");
  assert.equal(formatMinutes(120), "2h");
  assert.equal(formatMinutes(90), "1h 30m");
});

test("describes limits", () => {
  assert.equal(limitText(30, 0), "30m a day");
  assert.equal(limitText(0, 300), "5h a week");
  assert.equal(limitText(30, 300), "30m a day and 5h a week");
  assert.equal(limitText(0, 0), "no limit");
  const evenings = Object.fromEntries(["1", "2", "3", "4", "5", "6", "7"].map((d) => [d, [{ from: 600, to: 1320 }]]));
  assert.equal(limitText(60, 0, evenings), "1h a day and only 10:00–22:00");
  assert.equal(limitText(30, 300, { "6": [] }), "30m a day, 5h a week and only at set hours");
  const caps = [{ days: [1, 2, 3, 4, 5], from: 600, to: 960, minutes: 30 }];
  assert.equal(limitText(30, 0, null, { "6": 120, "7": 120 }, caps), "30m a day, 2h at weekends and up to 30m 10:00–16:00 on weekdays");
});

test("summarizes each kind of request", () => {
  const base = { appName: "Instagram", minutes: 15, dailyMinutes: 20, weeklyMinutes: 0 };
  assert.equal(summarize({ ...base, type: "extra_time" }), "15 more minutes on Instagram");
  assert.equal(summarize({ ...base, type: "change_limit" }), "a new limit for Instagram: 20m a day");
  assert.equal(summarize({ ...base, type: "change_limit", dayMinutes: { "7": 0 } }), "a new limit for Instagram: 20m a day and no limit on Sun");
  assert.equal(summarize({ ...base, type: "remove_limit" }), "the removal of the limit on Instagram");
  assert.equal(summarize({ ...base, type: "disable_strict_mode" }), "turning off strict mode");
});

test("extra time says what it is for, by the reason the app rests (#254)", () => {
  const ask = { type: "extra_time" as const, appName: "YouTube", minutes: 15, dailyMinutes: 0, weeklyMinutes: 0 };
  assert.equal(summarize({ ...ask, reasons: ["day"] }), "15m more today on YouTube");
  assert.equal(summarize({ ...ask, reasons: ["week", "day"] }), "15m more this week on YouTube");
  assert.equal(summarize({ ...ask, reasons: ["hours"] }), "YouTube open for 15m outside its hours");
  assert.equal(summarize({ ...ask, reasons: ["cap"], capFrom: 840, capTo: 1080 }), "15m more in the 14:00–18:00 cap on YouTube");
  assert.equal(summarize({ ...ask, reasons: ["cap"], capFrom: 1320, capTo: 1500 }), "15m more in the 22:00–01:00 cap on YouTube");
  assert.equal(summarize({ ...ask, reasons: ["cap"] }), "15m more in a cap on YouTube");
  assert.equal(summarize({ ...ask, reasons: ["break"] }), "an end to a break on YouTube, for 15m");
  assert.equal(summarize({ ...ask, minutes: 60, reasons: ["day"] }), "1h more today on YouTube");
  // Older requests name no reason.
  assert.equal(summarize({ ...ask, reasons: null }), "15 more minutes on YouTube");
});

test("friend codes avoid look-alike characters", () => {
  for (let i = 0; i < 200; i++) assert.match(randomFriendCode(), /^[A-HJ-NP-Z2-9]{6}$/);
});

test("invite tokens are long and URL-safe", () => {
  const tokens = new Set(Array.from({ length: 200 }, randomInviteToken));
  assert.equal(tokens.size, 200);
  for (const t of tokens) assert.match(t, new RegExp(`^[A-Za-z0-9]{${INVITE_TOKEN_LENGTH}}$`));
  assert.equal(inviteUrl("meadow-test", "abc"), "https://meadow-test.web.app/i/abc");
});

test("chat ids don't depend on who starts", () => {
  assert.equal(chatIdFor("b", "a"), chatIdFor("a", "b"));
});

test("app names come from the stored limit, never from what the phone says", () => {
  const limit = (data: Record<string, unknown>) => ({ get: (field: string) => data[field] });
  assert.equal(storedAppName(limit({ appName: "Instagram" }), "com.instagram.android"), "Instagram");
  // No limit, or one without a usable name: the package name, which can't be dressed up.
  assert.equal(storedAppName(null, "com.instagram.android"), "com.instagram.android");
  assert.equal(storedAppName(limit({}), "com.instagram.android"), "com.instagram.android");
  assert.equal(storedAppName(limit({ appName: " " }), "com.instagram.android"), "com.instagram.android");
  assert.equal(storedAppName(limit({ appName: 42 }), "com.instagram.android"), "com.instagram.android");
});

test("a photo link gets a new token, keeping everything else", () => {
  const base = "https://firebasestorage.googleapis.com/v0/b/meadow.appspot.com/o/avatars%2Fsam?alt=media";
  assert.equal(withPhotoToken(`${base}&token=old-123#v=5`, "new-456"), `${base}&token=new-456#v=5`);
  assert.equal(withPhotoToken(`${base}&token=old-123`, "new-456"), `${base}&token=new-456`);
  assert.equal(withPhotoToken(base, "new-456"), base);
});

test("where a chat picture was sent, and the id of its note", () => {
  assert.equal(chatOfPicture("chats/a_b/a/photo1234.jpg"), "a_b");
  assert.equal(chatOfPicture("photo.jpg"), "");
  assert.equal(uploadId("chats/a_b/a/photo1234.jpg"), "chats~a_b~a~photo1234.jpg");
  // storage.rules looks the note up by a URL it doesn't escape, so the id must need no escaping.
  assert.equal(encodeURIComponent(uploadId("chats/a_b/a/photo1234.jpg")), uploadId("chats/a_b/a/photo1234.jpg"));
});

test("a chat push says the words, a picture, or which app a limit card is for", () => {
  assert.equal(pushText({ kind: "text", text: "Hi" }), "Hi");
  assert.equal(pushText({ kind: "text" }), "");
  assert.equal(pushText({ kind: "image", gif: true }), "GIF");
  assert.equal(pushText({ kind: "image" }), "📷 Photo");
  assert.equal(pushText({ kind: "limit", mode: "shared", limit: { appName: "Instagram" } }), "Shared a limit for Instagram");
  assert.equal(pushText({ kind: "limit", mode: "suggested", limit: { appName: "Instagram" } }), "Suggested a limit for Instagram");
  assert.equal(pushText({ kind: "limit", mode: "suggested", limit: { packageName: "com.instagram.android" } }), "Suggested a limit for com.instagram.android");
  assert.equal(pushText({ kind: "limit", mode: "shared" }), "Shared a limit");
  assert.equal(pushText({ kind: "limit", mode: "suggested" }), "Suggested a limit");
  assert.equal(pushText({ kind: "limit", mode: "preset", name: "No nights", limit: {} }), "Shared a limit preset: No nights");
  assert.equal(pushText({ kind: "limit", mode: "preset" }), "Shared a limit preset");
  // End-to-end encrypted words (#256): the phone opens them, the server never has them.
  assert.equal(pushText({ kind: "text", sealed: "c2VhbGVk" }), "New message");
});

test("a limit's breaks read as words, last in the list (#215)", () => {
  assert.equal(limitText(30, 0, null, null, null, 30, 60), "30m a day and a break after 30m, for 1h");
  assert.equal(limitText(0, 0, null, null, null, 45, 90), "a break after 45m, for 1h 30m");
  assert.equal(
    summarize({ type: "change_limit", appName: "Instagram", minutes: 0, dailyMinutes: 0, weeklyMinutes: 0, breakAfterMinutes: 30, breakMinutes: 60 }),
    "a new limit for Instagram: a break after 30m, for 1h",
  );
});

test("a time to come says when the app opens, and what it holds back in it", () => {
  const ask = { type: "open_later" as const, appName: "YouTube", minutes: 180, dailyMinutes: 0, weeklyMinutes: 0, openDay: "2026-10-14", openFrom: 0 };
  assert.equal(summarize(ask), "YouTube open Wed 00:00–03:00");
  assert.equal(summarize({ ...ask, openDay: "2026-10-18", openFrom: 1380, minutes: 120, totalMinutes: 60 }), "YouTube open Sun 23:00–01:00, for up to 1h");
  assert.equal(
    summarize({ ...ask, totalMinutes: 60, breakAfterMinutes: 30, breakMinutes: 15 }),
    "YouTube open Wed 00:00–03:00, for up to 1h, with a break after 30m, for 15m",
  );
});
