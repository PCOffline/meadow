import { test } from "node:test";
import assert from "node:assert/strict";
import {
  CreateRequestInput, DecideRequestInput, EmergencyInput, InviteByCodeInput, InviteIdInput, InviteTokenInput, ProfileInput, RemoveBumblebeeInput,
  isPackageName, RequestIdInput, SaveLimitInput, ApplySuggestionInput, LimitCardSchema,
} from "./schemas";

const firstError = (r: { success: boolean; error?: { issues: { message: string }[] } }) => r.error?.issues[0]?.message;

test("profiles trim names and fall back to a daisy", () => {
  const ok = ProfileInput.parse({ displayName: "  Sam  ", flower: "🦖" });
  assert.deepEqual(ok, { displayName: "Sam", flower: "🌼" });
  assert.equal(firstError(ProfileInput.safeParse({ displayName: "   " })), "Choose a name.");
});

test("friend codes are normalised", () => {
  assert.equal(InviteByCodeInput.parse({ friendCode: " ab12cd " }).friendCode, "AB12CD");
});

test("nothing a caller sends can become a different document path", () => {
  for (const bad of ["../../users/x", "a/b", ".", "..", "", " ", "x".repeat(129)]) {
    assert.ok(!RequestIdInput.safeParse({ requestId: bad }).success, bad);
    assert.ok(!InviteIdInput.safeParse({ inviteId: bad }).success, bad);
    assert.ok(!RemoveBumblebeeInput.safeParse({ approverUid: bad }).success, bad);
    assert.ok(!InviteByCodeInput.safeParse({ friendCode: `AB/${bad}CD` }).success, bad);
  }
  for (const bad of ["a/b", "../x", ".", "a..b", ".a", "a.", "com.app/../../x"]) {
    assert.equal(firstError(SaveLimitInput.safeParse({ packageName: bad, dailyMinutes: 30, weeklyMinutes: 0 })), "Which app is this for?", bad);
  }
  assert.ok(RequestIdInput.safeParse({ requestId: "Xy3_k-9AbCdEfGh12345" }).success);
  assert.ok(SaveLimitInput.safeParse({ packageName: "com.example.app_2", dailyMinutes: 30, weeklyMinutes: 0 }).success);
});

test("invite tokens must look right", () => {
  assert.ok(InviteTokenInput.safeParse({ token: "AbCdEfGh12345678" }).success);
  assert.ok(!InviteTokenInput.safeParse({ token: "short" }).success);
  assert.ok(!InviteTokenInput.safeParse({ token: "AbCdEfGh1234567/" }).success);
});

test("requests are checked per type", () => {
  const dayKey = "2026-10-12";
  assert.ok(CreateRequestInput.safeParse({ type: "extra_time", packageName: "a.b", minutes: 15, dayKey }).success);
  assert.ok(!CreateRequestInput.safeParse({ type: "extra_time", packageName: "a.b", minutes: 0, dayKey }).success);
  assert.equal(
    firstError(CreateRequestInput.safeParse({ type: "change_limit", packageName: "a.b", dailyMinutes: 0, weeklyMinutes: 0, dayKey })),
    "Set a daily or weekly limit.",
  );
  assert.equal(firstError(CreateRequestInput.safeParse({ type: "add_approver", dayKey })), "Meadow can't send this type of request.");
  assert.equal(firstError(CreateRequestInput.safeParse({ type: "remove_limit", packageName: "a.b", dayKey: "today" })), "Check the date.");
  // Extra fields from older clients are ignored rather than rejected.
  assert.ok(CreateRequestInput.safeParse({ type: "remove_limit", dayKey, packageName: "a.b", minutes: 0 }).success);
  // Strict mode turns off without asking now.
  assert.ok(!CreateRequestInput.safeParse({ type: "disable_strict_mode", dayKey }).success);
});

test("a request can name the Bumblebees to ask, and a new limit can be only hours", () => {
  const dayKey = "2026-10-12";
  assert.ok(CreateRequestInput.safeParse({ type: "extra_time", packageName: "a.b", minutes: 5, dayKey, approverIds: ["bee"] }).success);
  assert.equal(
    firstError(CreateRequestInput.safeParse({ type: "extra_time", packageName: "a.b", minutes: 5, dayKey, approverIds: [] })),
    "Choose one or more Bumblebees to ask.",
  );
  const evenings = { "1": [{ from: 600, to: 1320 }] };
  assert.ok(CreateRequestInput.safeParse({ type: "change_limit", packageName: "a.b", dailyMinutes: 0, weeklyMinutes: 0, schedule: evenings, dayKey }).success);
  assert.ok(!CreateRequestInput.safeParse({ type: "change_limit", packageName: "a.b", dailyMinutes: 30, weeklyMinutes: 0, schedule: { "9": [] }, dayKey }).success);
});

test("a limit can be only some days' own limits, or only a cap within hours", () => {
  const base = { packageName: "a.b", dailyMinutes: 0, weeklyMinutes: 0 };
  assert.ok(SaveLimitInput.safeParse({ ...base, dayMinutes: { "6": 120 } }).success);
  assert.equal(firstError(SaveLimitInput.safeParse({ ...base, dayMinutes: { "6": 0 } })), "Set a daily or weekly limit.", "no limit on one day is no limit");
  assert.ok(SaveLimitInput.safeParse({ ...base, caps: [{ days: [1], from: 600, to: 960, minutes: 30 }] }).success);
  assert.equal(firstError(SaveLimitInput.safeParse({ ...base, caps: [] })), "Set a daily or weekly limit.");
  assert.ok(SaveLimitInput.safeParse({ ...base, dailyMinutes: 30, dayMinutes: null, caps: null }).success);
  assert.ok(!SaveLimitInput.safeParse({ ...base, dailyMinutes: 30, caps: [{ days: [1], from: 600, to: 960, minutes: 400 }] }).success);
});

test("a request can say how the day stands", () => {
  const dayKey = "2026-10-12";
  const ask = { type: "extra_time", packageName: "a.b", minutes: 15, dayKey };
  const parsed = CreateRequestInput.parse({ ...ask, usedMinutes: 45, allowedMinutes: 60 });
  assert.equal(parsed.usedMinutes, 45);
  assert.equal(parsed.allowedMinutes, 60);
  assert.ok(CreateRequestInput.safeParse(ask).success, "older phones don't send it");
  assert.ok(!CreateRequestInput.safeParse({ ...ask, usedMinutes: -1 }).success);
  assert.ok(!CreateRequestInput.safeParse({ ...ask, usedMinutes: 2000 }).success);
});

test("a request for extra time can say why the app rests (#254)", () => {
  const ask = { type: "extra_time", packageName: "a.b", minutes: 15, dayKey: "2026-10-12" };
  const parsed = CreateRequestInput.parse({ ...ask, reasons: ["cap", "day"], capFrom: 840, capTo: 1080 });
  assert.ok(parsed.type === "extra_time");
  assert.deepEqual(parsed.reasons, ["cap", "day"]);
  assert.equal(parsed.capFrom, 840);
  assert.ok(CreateRequestInput.safeParse({ ...ask, capFrom: 1320, capTo: 1500 }).success, "a cap past midnight ends after 1440");
  assert.ok(!CreateRequestInput.safeParse({ ...ask, reasons: [] }).success);
  assert.ok(!CreateRequestInput.safeParse({ ...ask, reasons: ["lunch"] }).success);
  assert.ok(!CreateRequestInput.safeParse({ ...ask, capFrom: 1440 }).success);
  assert.ok(!CreateRequestInput.safeParse({ ...ask, capTo: 0 }).success);
});

test("decisions accept an optional smaller amount", () => {
  assert.equal(DecideRequestInput.parse({ requestId: "r1", approve: true }).note, "");
  assert.equal(DecideRequestInput.parse({ requestId: "r1", approve: true, minutes: null }).minutes, null);
  assert.ok(!DecideRequestInput.safeParse({ requestId: "r1", approve: "yes" }).success);
});

test("emergency unlocks need a real reason and a set length", () => {
  assert.ok(EmergencyInput.safeParse({ minutes: 30, reason: "Need maps to get home" }).success);
  // For one app or website, or every limit; never anything that isn't one.
  assert.ok(EmergencyInput.safeParse({ minutes: 30, reason: "Need maps to get home", packageName: "com.maps" }).success);
  assert.ok(EmergencyInput.safeParse({ minutes: 30, reason: "Need maps to get home", packageName: "site:maps.example.com" }).success);
  assert.ok(EmergencyInput.safeParse({ minutes: 30, reason: "Need maps to get home", packageName: null }).success);
  assert.equal(EmergencyInput.safeParse({ minutes: 30, reason: "Need maps to get home", packageName: "anything at all" }).success, false);
  assert.equal(firstError(EmergencyInput.safeParse({ minutes: 45, reason: "Need maps to get home" })), "Choose 15, 30 or 60 minutes.");
  assert.equal(firstError(EmergencyInput.safeParse({ minutes: 15, reason: "pls" })), "Write a short reason for the emergency.");
});

test("only package names are looked up as limits", () => {
  assert.ok(isPackageName("com.instagram.android"));
  for (const bad of ["", "com/instagram", "..", "com..insta", "Maps app"]) assert.equal(isPackageName(bad), false, bad);
});

test("a website is limited under its domain, in lower case, and nothing else passes for one", () => {
  for (const ok of ["site:youtube.com", "site:m.youtube.com", "site:xn--bcher-kva.de", "site:my-site.co.uk", "site:a1.io"]) {
    assert.ok(isPackageName(ok), ok);
  }
  const bad = [
    "site:", "site:youtube", "site:YouTube.com", "site:-bad.com", "site:bad-.com", "site:you tube.com", "site:youtube.com/",
    "site:youtube.com/watch", "site:https://youtube.com", "site:a..com", "site:.com", "site:youtube.com.", `site:${"a".repeat(64)}.com`,
    "site:youtube.com:443", "site:you_tube.com", "site:../x.com", "web:youtube.com",
  ];
  for (const b of bad) assert.equal(isPackageName(b), false, b);
  assert.equal(isPackageName(`site:${"a".repeat(60)}.${"b".repeat(60)}.${"c".repeat(60)}.com`), true);
  assert.equal(isPackageName(`site:${["a", "b", "c", "d"].map((l) => l.repeat(50)).join(".")}.com`), false, "over 200 characters");
});

test("a suggestion to apply names its chat and message", () => {
  assert.ok(ApplySuggestionInput.safeParse({ chatId: "a_b", messageId: "m1" }).success);
  assert.ok(!ApplySuggestionInput.safeParse({ chatId: "a/b", messageId: "m1" }).success);
  assert.ok(!ApplySuggestionInput.safeParse({ chatId: "a_b" }).success);
});

test("a limit card holds a whole limit that holds something back", () => {
  const card = { packageName: "com.instagram.android", appName: "Instagram", dailyMinutes: 30, weeklyMinutes: 0 };
  assert.ok(LimitCardSchema.safeParse(card).success);
  assert.ok(!LimitCardSchema.safeParse({ ...card, dailyMinutes: 0 }).success);
  assert.ok(!LimitCardSchema.safeParse({ ...card, packageName: "../x" }).success);
});

test("breaks come as a pair, within their ranges, and alone are a limit (#215)", () => {
  const base = { packageName: "a.b", dailyMinutes: 0, weeklyMinutes: 0 };
  assert.ok(SaveLimitInput.safeParse({ ...base, breakAfterMinutes: 30, breakMinutes: 60 }).success);
  assert.equal(firstError(SaveLimitInput.safeParse({ ...base, dailyMinutes: 30, breakAfterMinutes: 30 })), "Set both when a break comes and how long it lasts.");
  assert.equal(firstError(SaveLimitInput.safeParse({ ...base, dailyMinutes: 30, breakMinutes: 60 })), "Set both when a break comes and how long it lasts.");
  // Five minutes away doesn't end a use, so a break lasts 6 minutes or more.
  assert.ok(!SaveLimitInput.safeParse({ ...base, breakAfterMinutes: 30, breakMinutes: 5 }).success);
  assert.ok(!SaveLimitInput.safeParse({ ...base, breakAfterMinutes: 241, breakMinutes: 60 }).success);
  assert.ok(!SaveLimitInput.safeParse({ ...base, breakAfterMinutes: 0, breakMinutes: 60 }).success);
  assert.ok(!SaveLimitInput.safeParse({ ...base, breakAfterMinutes: 30, breakMinutes: 481 }).success);
  assert.ok(LimitCardSchema.safeParse({ ...base, breakAfterMinutes: 30, breakMinutes: 60 }).success);
});

test("a time to come is shorter than a day, and a total time is shorter than it", () => {
  const ask = { type: "open_later", packageName: "a.b", minutes: 180, dayKey: "2026-10-12", openDay: "2026-10-13", openFrom: 0, startsAt: 1_760_000_000_000 };
  const ok = (more: object) => CreateRequestInput.safeParse({ ...ask, ...more }).success;
  assert.ok(ok({}));
  assert.ok(ok({ minutes: 1439 }));
  assert.ok(!ok({ minutes: 1440 }));
  assert.ok(ok({ totalMinutes: 179, breakAfterMinutes: 30, breakMinutes: 15 }));
  assert.ok(!ok({ totalMinutes: 180 }));
  assert.ok(!ok({ breakAfterMinutes: 30 }), "breaks need both parts");
  assert.ok(!ok({ openFrom: 1440 }));
  assert.ok(!ok({ startsAt: undefined }));
});
