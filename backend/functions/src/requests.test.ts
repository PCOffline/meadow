import { test } from "node:test";
import assert from "node:assert/strict";
import { Timestamp } from "firebase-admin/firestore";
import { errors } from "./copy";
import { appRateKey, askedReasons, isAroundToday, isStale, openProblem, opensThen, pickApprovers, previousLimit, REQUEST_TTL_MS, usageLine } from "./requests";

test("a request keeps each reason once, and a cap's hours only with a cap (#254)", () => {
  assert.deepEqual(askedReasons({ reasons: ["week", "day", "week"] }), { reasons: ["week", "day"], capFrom: null, capTo: null });
  assert.deepEqual(askedReasons({ reasons: ["cap"], capFrom: 840, capTo: 1080 }), { reasons: ["cap"], capFrom: 840, capTo: 1080 });
  assert.deepEqual(askedReasons({ reasons: ["day"], capFrom: 840, capTo: 1080 }), { reasons: ["day"], capFrom: null, capTo: null });
  assert.deepEqual(askedReasons({ reasons: ["cap"], capFrom: 840 }), { reasons: ["cap"], capFrom: null, capTo: null });
  assert.deepEqual(askedReasons({ reasons: ["cap"], capFrom: 840, capTo: 840 }), { reasons: ["cap"], capFrom: null, capTo: null });
  // Older phones send none: a yes then raises each limit.
  assert.deepEqual(askedReasons({}), { reasons: null, capFrom: null, capTo: null });
});

test("requests are for today, give or take a time zone", () => {
  const now = Date.parse("2026-10-12T23:30:00Z");
  assert.ok(isAroundToday("2026-10-12", now));
  assert.ok(isAroundToday("2026-10-13", now), "a phone east of UTC is already on tomorrow");
  assert.ok(isAroundToday("2026-10-11", now), "a phone west of UTC is still on yesterday");
  assert.ok(!isAroundToday("2026-10-15", now));
  assert.ok(!isAroundToday("2027-01-01", now));
  assert.ok(!isAroundToday("2026-13-45", now));
});

test("a request goes to the chosen Bumblebees, which must be the asker's own", () => {
  assert.deepEqual(pickApprovers(["a", "b", "c"], null), ["a", "b", "c"]);
  assert.deepEqual(pickApprovers(["a", "b", "c"], ["b", "b"]), ["b"]);
  assert.throws(() => pickApprovers(["a", "b"], ["a", "stranger"]), /own Bumblebees/);
});

test("requests expire half an hour after they're sent", () => {
  const now = Date.parse("2026-10-12T12:00:00Z");
  assert.equal(REQUEST_TTL_MS, 30 * 60_000);
  assert.ok(!isStale(Timestamp.fromMillis(now - 29 * 60_000), now));
  assert.ok(isStale(Timestamp.fromMillis(now - 30 * 60_000), now));
  assert.ok(!isStale(null, now), "a request still being written isn't stale");
});

test("each app has its own request counter, with a key Firestore accepts", () => {
  assert.equal(appRateKey("com.instagram.android"), "request:com_instagram_android");
  assert.notEqual(appRateKey("com.a"), appRateKey("com.b"));
  assert.equal(appRateKey(null), "request:none");
});

test("Bumblebees see how the day stands", () => {
  assert.equal(usageLine({ usedMinutes: 45, allowedMinutes: 60 }), "Used 45m of 1h today.");
  assert.equal(usageLine({ usedMinutes: 90, allowedMinutes: 0 }), "Used 1h 30m today.");
  assert.equal(usageLine({ usedMinutes: null, allowedMinutes: 60 }), null);
});

test("previousLimit keeps a stored limit as a request shows it, and drops what's malformed", () => {
  assert.deepEqual(
    previousLimit({
      dailyMinutes: 30,
      weeklyMinutes: 180,
      schedule: { "6": [{ from: 720, to: 960 }, { from: 600, to: 720 }], "7": [] },
      dayMinutes: { "7": 60 },
      caps: [{ days: [5, 1], from: 600, to: 960, minutes: 20 }],
      breakAfterMinutes: 30,
      breakMinutes: 60,
      plant: 2,
    }),
    {
      dailyMinutes: 30,
      weeklyMinutes: 180,
      schedule: { "6": [{ from: 600, to: 960 }], "7": [] },
      dayMinutes: { "7": 60 },
      caps: [{ days: [1, 5], from: 600, to: 960, minutes: 20 }],
      breakAfterMinutes: 30,
      breakMinutes: 60,
    },
  );
  assert.deepEqual(
    previousLimit({ dailyMinutes: "lots", schedule: { "9": [] }, dayMinutes: { "1": -5 }, caps: "none", breakAfterMinutes: 30, breakMinutes: 2 }),
    { dailyMinutes: 0, weeklyMinutes: 0, schedule: null, dayMinutes: null, caps: null, breakAfterMinutes: null, breakMinutes: null },
  );
});

test("a request for a time to come waits until that time starts, however long that is", () => {
  const now = Date.parse("2026-10-12T21:40:00Z");
  const asked = Timestamp.fromMillis(now - 2 * REQUEST_TTL_MS);
  assert.equal(isStale(asked, now, now + 1), false);
  assert.equal(isStale(asked, now, now), true);
  assert.equal(isStale(Timestamp.fromMillis(now - 1), now, now), true, "also when it was asked a moment ago");
});

test("a time to come starts later, in the next 7 days, at a moment that its day and minute can be", () => {
  const now = Date.parse("2026-10-12T21:40:00Z");
  const at = (openDay: string, openFrom: number, startsAt: string) => openProblem({ openDay, openFrom, startsAt: Date.parse(startsAt) }, now);
  assert.equal(at("2026-10-13", 0, "2026-10-13T00:00:00Z"), null);
  assert.equal(at("2026-10-13", 0, "2026-10-12T22:00:00Z"), null, "two hours east of UTC");
  assert.equal(at("2026-10-12", 1300, "2026-10-12T21:40:00Z"), errors.openTooSoon);
  assert.equal(at("2026-10-19", 1300, "2026-10-19T21:40:00Z"), null);
  assert.equal(at("2026-10-21", 0, "2026-10-21T00:00:00Z"), errors.openTooFar);
  assert.equal(at("2026-10-15", 0, "2026-10-13T00:00:00Z"), errors.badDate, "no time zone is two days ahead");
  assert.equal(at("2026-13-45", 0, "2026-10-13T00:00:00Z"), errors.badDate);
});

test("a time to come can't overlap one that is already approved, also past midnight", () => {
  const grants = [{ minutes: 15, dayKey: "2026-10-13" }, { openDay: "2026-10-12", openFrom: 1380, openMinutes: 120 }];
  assert.equal(opensThen(grants, { openDay: "2026-10-13", openFrom: 30, minutes: 60 }), true);
  assert.equal(opensThen(grants, { openDay: "2026-10-13", openFrom: 60, minutes: 60 }), false, "one can start when the other ends");
  assert.equal(opensThen(grants, { openDay: "2026-10-12", openFrom: 1320, minutes: 60 }), false);
});
