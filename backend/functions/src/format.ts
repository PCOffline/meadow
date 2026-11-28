import { randomInt } from "node:crypto";
import { chatMedia } from "./copy";
import { type Cap, type DayMinutes, describeBreaks, describeCaps, describeDayMinutes, describeSchedule, type Schedule } from "./schedule";

/** "disable_strict_mode" only appears on old requests: strict mode now turns off without asking. */
export type RequestType = "extra_time" | "change_limit" | "remove_limit" | "disable_strict_mode";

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
      return `${r.minutes} more minutes on ${app}`;
    case "change_limit":
      return `a new limit for ${app}: ${limitText(r.dailyMinutes, r.weeklyMinutes, r.schedule, r.dayMinutes, r.caps, r.breakAfterMinutes, r.breakMinutes)}`;
    case "remove_limit":
      return `removing the limit on ${app}`;
    case "disable_strict_mode":
      return "turning off strict mode";
  }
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

/** What a chat message's push says: its words, a picture, or which app a limit card is for. */
export function pushText(message: { kind?: unknown; gif?: unknown; text?: unknown; mode?: unknown; limit?: { appName?: unknown; packageName?: unknown } }): string {
  if (message.kind === "image") return message.gif === true ? chatMedia.gif : chatMedia.photo;
  if (message.kind === "limit") {
    const name = message.limit?.appName ?? message.limit?.packageName;
    const appName = typeof name === "string" ? name : "";
    return message.mode === "suggested" ? chatMedia.suggestedLimit(appName) : chatMedia.sharedLimit(appName);
  }
  return typeof message.text === "string" ? message.text : "";
}
