import { randomInt } from "node:crypto";
import { chatMedia } from "./copy";
import { type Cap, clock, type DayMinutes, describeBreaks, describeCaps, describeDayMinutes, describeSchedule, type Schedule, shortDayOf } from "./schedule";

/** "disable_strict_mode" only appears on old requests: strict mode now turns off without asking. */
export type RequestType = "extra_time" | "open_later" | "change_limit" | "remove_limit" | "disable_strict_mode";

/** Why an app rests (#254). Must match RestReason in the app's Models.kt. */
export const REST_REASONS = ["day", "week", "hours", "cap", "break"] as const;
export type RestReason = (typeof REST_REASONS)[number];

/** The parts of a request needed to describe it in words. */
export interface RequestSummary {
  type: RequestType;
  appName: string | null;
  minutes: number;
  dailyMinutes: number;
  weeklyMinutes: number;
  schedule?: Schedule | null;
  dayMinutes?: DayMinutes | null;
  caps?: Cap[] | null;
  breakAfterMinutes?: number | null;
  breakMinutes?: number | null;
  /** For extra time (#254): why the app rests, the reason that ends last first. Missing on older requests. */
  reasons?: RestReason[] | null;
  /** For extra time in a cap: the cap's hours, in minutes of the day. */
  capFrom?: number | null;
  capTo?: number | null;
  /** For a time to come: the day it starts on, and from which minute, on the asker's clock. It lasts [minutes]. */
  openDay?: string | null;
  openFrom?: number | null;
  /** For a time to come: the most use in it, or null for all of it. */
  totalMinutes?: number | null;
}

const CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
const TOKEN_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
export const INVITE_TOKEN_LENGTH = 16;

function randomString(alphabet: string, length: number): string {
  let out = "";
  for (let i = 0; i < length; i++) out += alphabet[randomInt(alphabet.length)];
  return out;
}

/** Short, unambiguous code people can read out loud (no 0/O, 1/I). */
export const randomFriendCode = (): string => randomString(CODE_ALPHABET, 6);

/** Unguessable token for invite links (~95 bits). */
export const randomInviteToken = (): string => randomString(TOKEN_ALPHABET, INVITE_TOKEN_LENGTH);

export const chatIdFor = (a: string, b: string): string => [a, b].toSorted().join("_");

/**
 * The same photo link with a new download token. A link without one (read through the Storage
 * rules instead) comes back unchanged.
 */
export function withPhotoToken(url: string, token: string): string {
  return url.replace(/([?&]token=)[^&#]*/, `$1${token}`);
}

export function inviteUrl(projectId: string, token: string): string {
  return `https://${projectId}.web.app/i/${token}`;
}

export function formatMinutes(minutes: number): string {
  if (minutes <= 0) return "0m";
  if (minutes < 60) return `${minutes}m`;
  if (minutes % 60 === 0) return `${minutes / 60}h`;
  return `${Math.floor(minutes / 60)}h ${minutes % 60}m`;
}

export function limitText(
  daily: number, weekly: number, schedule?: Schedule | null, dayMinutes?: DayMinutes | null, caps?: Cap[] | null,
  breakAfter?: number | null, breakMinutes?: number | null,
): string {
  const parts: string[] = [];
  if (daily > 0) parts.push(`${formatMinutes(daily)} a day`);
  parts.push(...describeDayMinutes(dayMinutes, formatMinutes));
  if (weekly > 0) parts.push(`${formatMinutes(weekly)} a week`);
  const hours = describeSchedule(schedule);
  if (hours) parts.push(hours);
  parts.push(...describeCaps(caps, formatMinutes));
  const breaks = describeBreaks(breakAfter, breakMinutes, formatMinutes);
  if (breaks) parts.push(breaks);
  // Joined by hand: a part can hold a comma ("a break after 30m, for 1h").
  if (parts.length === 0) return "no limit";
  const last = parts.pop() ?? "";
  return parts.length === 0 ? last : `${parts.join(", ")} and ${last}`;
}

/**
 * The name a stored limit was planted under, or the package name when there's none. Bumblebees
 * read it, so it never comes from what a phone says about a request or an unlock.
 */
export function storedAppName(limit: { get(field: string): unknown } | null, packageName: string): string {
  const name = limit?.get("appName");
  return typeof name === "string" && name.trim() !== "" ? name : packageName;
}

/** Lower-case phrase describing what was asked, e.g. "15 more minutes on Instagram". */
export function summarize(r: RequestSummary): string {
  const app = r.appName ?? "an app";
  switch (r.type) {
    case "extra_time":
      return extraTime(r, app);
    case "open_later":
      return openLater(r, app);
    case "change_limit":
      return `a new limit for ${app}: ${limitText(r.dailyMinutes, r.weeklyMinutes, r.schedule, r.dayMinutes, r.caps, r.breakAfterMinutes, r.breakMinutes)}`;
    case "remove_limit":
      return `the removal of the limit on ${app}`;
    case "disable_strict_mode":
      return "turning off strict mode";
  }
}

/** What extra time is for, by the reason the app rests (#254). Matches the app's request_extra_* strings. */
function extraTime(r: RequestSummary, app: string): string {
  const time = formatMinutes(r.minutes);
  switch (r.reasons?.[0]) {
    case "day":
      return `${time} more today on ${app}`;
    case "week":
      return `${time} more this week on ${app}`;
    case "hours":
      return `${app} open for ${time} outside its hours`;
    case "cap":
      return r.capFrom != null && r.capTo != null
        ? `${time} more in the ${clock(r.capFrom)}–${clock(r.capTo % 1440)} cap on ${app}`
        : `${time} more in a cap on ${app}`;
    case "break":
      return `an end to a break on ${app}, for ${time}`;
    case undefined:
      return `${r.minutes} more minutes on ${app}`;
  }
}

/** "YouTube open Wed 00:00–03:00, for up to 1h, with a break after 30m, for 15m". The app's card says the same on lines of its own. */
function openLater(r: RequestSummary, app: string): string {
  const from = r.openFrom ?? 0;
  const parts = [`${app} open ${shortDayOf(r.openDay ?? "")} ${clock(from)}–${clock((from + r.minutes) % 1440)}`];
  if (r.totalMinutes != null) parts.push(`for up to ${formatMinutes(r.totalMinutes)}`);
  const breaks = describeBreaks(r.breakAfterMinutes, r.breakMinutes, formatMinutes);
  if (breaks) parts.push(`with ${breaks}`);
  return parts.join(", ");
}

export function capitalize(s: string): string {
  return s.charAt(0).toUpperCase() + s.slice(1);
}

/**
 * The note of a chat picture at [path] (chatUploads): document ids can't hold "/". "~" stands in,
 * as it needs no escaping in a URL (the Storage emulator looks notes up without escaping them).
 */
export const uploadId = (path: string): string => path.replaceAll("/", "~");

/** The chat a picture at [path] was sent in. */
export const chatOfPicture = (path: string): string => path.split("/")[1] ?? "";

/** What a chat message's push says: its words, a picture, which app a limit card is for, or a preset's name. */
export function pushText(message: { kind?: unknown; gif?: unknown; text?: unknown; sealed?: unknown; mode?: unknown; name?: unknown; limit?: { appName?: unknown; packageName?: unknown } }): string {
  if (message.kind === "image") return message.gif === true ? chatMedia.gif : chatMedia.photo;
  if (message.kind === "limit" && message.mode === "preset") return chatMedia.sharedPreset(typeof message.name === "string" ? message.name : "");
  if (message.kind === "limit") {
    const name = message.limit?.appName ?? message.limit?.packageName;
    const appName = typeof name === "string" ? name : "";
    return message.mode === "suggested" ? chatMedia.suggestedLimit(appName) : chatMedia.sharedLimit(appName);
  }
  if (typeof message.sealed === "string") return chatMedia.sealed;
  return typeof message.text === "string" ? message.text : "";
}
